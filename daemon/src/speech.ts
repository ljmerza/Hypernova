// Voice typing through this server (docs/PROTOCOL.md, "Speech"). An app sends the microphone's sound over a socket and gets
// the words back while the owner still talks. A speech recogniser already on this machine does the reading, when there's one
// that speaks the Wyoming protocol (`speechAt` in settings.json says where, if it's elsewhere). Else the server's own does
// (speech/engine.ts), once the owner had it downloaded (speech/files.ts).
//
// The recogniser reads a whole piece of sound at a time, and the more it's given the better it knows the words, and the
// longer it takes. So a take is read twice over. Quickly, for the words on the screen: only what was said since the last
// short pause, again and again as it grows. And with care, for the words that stay: the whole piece at each real pause,
// which puts right what the quick readings had wrong. A piece ends at a pause once it's long enough, and its words are
// then settled: a long take costs no more than a short one. No quick reading's words are ever the take's.
// The sound and the words are never logged and never written to disk.
import { connect, type Socket } from 'node:net'
import type { RawData, WebSocket } from 'ws'
import { answer, Refusal, type Exchange, type Route } from './http/kit.ts'
import type { SpeechEngine } from './speech/engine.ts'
import type { SpeechFiles } from './speech/files.ts'

export const SPEECH_PATH = '/api/speech'
export const SPEECH_LIVE = '/api/speech/live'
export const SPEECH_MODEL = '/api/speech/model'
/** Where Wyoming's recognisers listen unless told otherwise. */
export const SPEECH_AT = '127.0.0.1:10300'

/** The sound an app sends: 16-bit little-endian, one channel. */
export const RATE = 16_000
const BYTES_PER_MS = (RATE * 2) / 1000
const FRAME_MS = 20
const FRAME = FRAME_MS * BYTES_PER_MS

export const speechLimits = {
  /** The least new sound worth another quick reading. */
  everyMs: 200,
  /** What quick readings start after: a short pause once this long, or the quietest moment by [quickLongestMs]. */
  quickMs: 4_000,
  quickLongestMs: 8_000,
  quickPauseMs: 240,
  /** A piece this long ends at its next pause; one with no pause ends at its quietest moment by [longestMs]. */
  settleMs: 15_000,
  longestMs: 28_000,
  pauseMs: 500,
  takeMs: 15 * 60_000,
  /** Nothing heard from the app for this long: it's gone. */
  idleMs: 30_000,
  readMs: 20_000,
  askMs: 1_500,
  takes: 4,
}

export type SpeechDeps = {
  /** `host:port` as kept, or null for [SPEECH_AT]. */
  at(): string | null
  setAt(at: string | null): void
  files: Pick<SpeechFiles, 'ready' | 'state' | 'start' | 'remove'>
  engine: Pick<SpeechEngine, 'warm' | 'read' | 'stop'>
  log(...parts: unknown[]): void
}

/** `host:port`, or null when it isn't one. */
export function addressOf(text: string): { host: string; port: number } | null {
  const m = /^(?:\[([0-9A-Fa-f:.]+)\]|([A-Za-z0-9_.-]+)):([0-9]{1,5})$/.exec(text)
  const port = m ? Number(m[3]) : 0
  return m && port >= 1 && port <= 65535 ? { host: (m[1] ?? m[2])!, port } : null
}

// ───────────────────────────────────────────────────────────── Wyoming

/** One message: a JSON line saying how much data and payload follow it. */
export function wyoming(type: string, data?: object, payload?: Buffer): Buffer {
  const d = data ? Buffer.from(JSON.stringify(data)) : Buffer.alloc(0)
  const head: Record<string, unknown> = { type, version: '1.5.2' }
  if (d.length) head.data_length = d.length
  if (payload?.length) head.payload_length = payload.length
  return Buffer.concat([Buffer.from(JSON.stringify(head) + '\n'), d, payload ?? Buffer.alloc(0)])
}

/** Sends [out] and answers the data of the first [want] message to come back. */
function askWyoming(at: string, out: Buffer[], want: string, ms: number, signal?: AbortSignal): Promise<any> {
  const to = addressOf(at)
  if (!to) return Promise.reject(new Error('its address is wrong'))
  return new Promise((resolve, reject) => {
    const s: Socket = connect(to)
    let got = Buffer.alloc(0)
    let over = false
    const end = (err: Error | null, data?: unknown) => {
      if (over) return
      over = true
      clearTimeout(clock)
      signal?.removeEventListener('abort', stop)
      s.destroy()
      err ? reject(err) : resolve(data)
    }
    const stop = () => end(new Error('stopped'))
    const clock = setTimeout(() => end(new Error('it took too long')), ms)
    if (signal?.aborted) return stop()
    signal?.addEventListener('abort', stop)
    s.on('error', (e) => end(e))
    s.on('close', () => end(new Error('it hung up')))
    s.on('connect', () => { for (const b of out) s.write(b) })
    s.on('data', (b: Buffer) => {
      got = Buffer.concat([got, b])
      if (got.length > 4 * 1024 * 1024) return end(new Error('it answered too much'))
      for (;;) {
        const nl = got.indexOf(10)
        if (nl < 0) return
        let head: any
        try { head = JSON.parse(got.subarray(0, nl).toString('utf8')) } catch { return end(new Error("it doesn't speak Wyoming")) }
        const dl = Number(head?.data_length ?? 0)
        const pl = Number(head?.payload_length ?? 0)
        if (!(dl >= 0 && pl >= 0)) return end(new Error("it doesn't speak Wyoming"))
        const whole = nl + 1 + dl + pl
        if (got.length < whole) return
        if (head.type === want) {
          let data = head.data ?? {}
          try { if (dl) data = { ...data, ...JSON.parse(got.subarray(nl + 1, nl + 1 + dl).toString('utf8')) } } catch { return end(new Error("it doesn't speak Wyoming")) }
          return end(null, data)
        }
        got = got.subarray(whole)
      }
    })
  })
}

/** The words in [pcm]. */
export async function readSpeech(at: string, pcm: Buffer, signal?: AbortSignal): Promise<string> {
  const format = { rate: RATE, width: 2, channels: 1 }
  const out = [wyoming('transcribe', {}), wyoming('audio-start', format)]
  for (let i = 0; i < pcm.length; i += 32_000) out.push(wyoming('audio-chunk', format, pcm.subarray(i, i + 32_000)))
  out.push(wyoming('audio-stop'))
  const said = await askWyoming(at, out, 'transcript', speechLimits.readMs, signal)
  return typeof said?.text === 'string' ? said.text.replace(/\s+/g, ' ').trim() : ''
}

/** Whether a recogniser answers at [at]. */
export async function speechReady(at: string): Promise<boolean> {
  try {
    const info = await askWyoming(at, [wyoming('describe')], 'info', speechLimits.askMs)
    return Array.isArray(info?.asr) && info.asr.length > 0
  } catch {
    return false
  }
}

// ───────────────────────────────────────────────────────────── A take

/** How loud each 20 ms of [pcm] is (root mean square, 0 to 32767). */
export function loudness(pcm: Buffer): number[] {
  const out: number[] = []
  for (let at = 0; at + FRAME <= pcm.length; at += FRAME) {
    let sum = 0
    for (let i = at; i < at + FRAME; i += 2) sum += pcm.readInt16LE(i) ** 2
    out.push(Math.sqrt(sum / (FRAME / 2)))
  }
  return out
}

/** Quiet is measured against the piece itself: a room's hum isn't a voice, and a soft voice isn't a pause. */
function quietLine(loud: number[]): number {
  const s = [...loud].sort((a, b) => a - b)
  const floor = s[Math.floor(s.length * 0.1)] ?? 0
  const voice = s[Math.floor(s.length * 0.9)] ?? 0
  return Math.max(60, floor + (voice - floor) * 0.15)
}

type Cut = { settleMs: number; longestMs: number; pauseMs: number }

/** Where a piece this long is cut, in bytes: the middle of its last pause, else (once it's [Cut.longestMs]) its quietest moment; null to let it grow. */
export function cutAt(pcm: Buffer, by: Cut = speechLimits): number | null {
  if (pcm.length < by.settleMs * BYTES_PER_MS) return null
  const loud = loudness(pcm)
  const line = quietLine(loud)
  const need = by.pauseMs / FRAME_MS
  // Not in its first third: what's left before the cut has to be worth reading by itself.
  const first = Math.floor(loud.length / 3)
  for (let end = loud.length; end > first; end--) {
    if (loud[end - 1]! >= line) continue
    let start = end
    while (start > first && loud[start - 1]! < line) start--
    if (end - start >= need) return Math.floor((start + end) / 2) * FRAME
    end = start + 1
  }
  if (pcm.length < by.longestMs * BYTES_PER_MS) return null
  const span = 10
  let best = first
  let least = Infinity
  for (let i = first; i + span <= loud.length; i++) {
    let sum = 0
    for (let k = i; k < i + span; k++) sum += loud[k]!
    if (sum < least) { least = sum; best = i + span / 2 }
  }
  return best * FRAME
}

/** Whether [pcm] ends in a pause: the voice stopped at least [speechLimits.pauseMs] ago. */
export function endsQuiet(pcm: Buffer): boolean {
  const loud = loudness(pcm)
  const need = speechLimits.pauseMs / FRAME_MS
  if (loud.length <= need) return false
  const line = quietLine(loud)
  return loud.slice(-need).every((l) => l < line) && loud.some((l) => l >= line)
}

/** Whether nothing was said after [from], a place in a pause. Strict: anything over the pause's own hush counts as said. */
export function stillQuiet(pcm: Buffer, from: number): boolean {
  const pause = loudness(pcm.subarray(Math.max(0, from - speechLimits.pauseMs * BYTES_PER_MS), from)).sort((a, b) => a - b)
  const line = Math.max(60, (pause[pause.length >> 1] ?? 0) * 2)
  // The last part of a frame is looked at too.
  const rest = pcm.subarray(from)
  return loudness(Buffer.concat([rest, Buffer.alloc((FRAME - (rest.length % FRAME)) % FRAME)])).every((l) => l < line)
}

/** Two pieces' words together. A piece cut in the middle of a sentence is given a full stop by the recogniser: it goes when the next one carries on in lower case. */
export const join = (a: string, b: string) => (a && b ? `${/^\p{Ll}/u.test(b) ? a.replace(/(?<!\.)\.$/, '') : a} ${b}` : a || b)

/**
 * One take: [hear] what the microphone gives, [finish] when the owner's done. [say] gets the settled words and the ones
 * that may still change; the finished words come from [finish]. [fail] is told when two readings in a row failed.
 */
export function openTake(read: (pcm: Buffer, signal: AbortSignal) => Promise<string>, say: (firm: string, tentative: string) => void, fail: (e: Error) => void = () => {}) {
  const gone = new AbortController()
  let parts: Buffer[] = []
  let size = 0
  let total = 0
  let readSize = 0
  let firm = ''
  let tentative = ''
  /** The words of the piece up to [quickAt], which quick readings go on from. */
  let soft = ''
  let quickAt = 0
  /** The last careful reading of the whole piece: it ends in a pause. */
  let whole: { words: string; size: number } | null = null
  let busy: Promise<void> | null = null
  let ending = false
  let faults = 0

  const piece = () => {
    if (parts.length > 1) parts = [Buffer.concat(parts)]
    return parts[0] ?? Buffer.alloc(0)
  }

  async function step(): Promise<void> {
    const pcm = piece()
    const cut = cutAt(pcm)
    if (cut !== null) {
      const words = await read(pcm.subarray(0, cut), gone.signal)
      const rest = piece().subarray(cut)
      // A copy: the piece that's settled can be let go of.
      parts = [Buffer.from(rest)]
      size = rest.length
      firm = join(firm, words)
      soft = ''
      quickAt = 0
      whole = null
      readSize = 0
      tentative = ''
      // What was said since is read at once, and shown with it: words on the screen don't go and come back.
      if (size >= speechLimits.everyMs * BYTES_PER_MS) return
    } else if (whole && stillQuiet(pcm, whole.size)) {
      readSize = pcm.length
      return
    } else if (endsQuiet(pcm)) {
      readSize = pcm.length
      soft = await read(pcm, gone.signal)
      quickAt = pcm.length
      whole = { words: soft, size: pcm.length }
      tentative = soft
    } else {
      readSize = pcm.length
      const since = pcm.subarray(quickAt)
      const by = { settleMs: speechLimits.quickMs, longestMs: speechLimits.quickLongestMs, pauseMs: speechLimits.quickPauseMs }
      const at = cutAt(since, by)
      if (at !== null) {
        soft = join(soft, await read(since.subarray(0, at), gone.signal))
        quickAt += at
        readSize = quickAt
        if (since.length - at >= speechLimits.everyMs * BYTES_PER_MS) return
        tentative = soft
      } else tentative = join(soft, await read(since, gone.signal))
    }
    if (!gone.signal.aborted && !ending) say(tentative ? join(firm, tentative).slice(0, -tentative.length).trimEnd() : firm, tentative)
  }

  function next(): void {
    if (busy || ending || faults > 1 || gone.signal.aborted) return
    if (size - readSize < speechLimits.everyMs * BYTES_PER_MS) return
    busy = step().then(() => { faults = 0 }, (e) => {
      readSize = 0 // The same sound again, at once.
      if (++faults > 1 && !ending && !gone.signal.aborted) fail(e as Error)
    }).then(() => { busy = null; next() })
  }

  return {
    /** False once the take is longer than one may be. */
    hear(pcm: Buffer): boolean {
      if (ending || gone.signal.aborted) return true
      if (total + pcm.length > speechLimits.takeMs * BYTES_PER_MS) return false
      parts.push(pcm)
      size += pcm.length
      total += pcm.length
      next()
      return true
    },
    /** Every word of the take, from careful readings only. One that failed on the way is tried once more here, on the same sound. */
    async finish(): Promise<string> {
      ending = true
      await busy
      const pcm = piece()
      if (pcm.length === 0) return firm
      const words = whole && stillQuiet(pcm, whole.size) ? whole.words : await read(pcm, gone.signal)
      return join(firm, words)
    },
    drop(): void { gone.abort(); parts = [] },
  }
}

// ───────────────────────────────────────────────────────────── The server's side

export function openSpeech(deps: SpeechDeps) {
  const at = () => deps.at() ?? SPEECH_AT
  let takes = 0

  type Reader = (pcm: Buffer, signal: AbortSignal) => Promise<string>
  /** What reads now: the recogniser that's here already, else the server's own, else nothing. */
  async function reader(): Promise<{ by: 'other' | 'own'; read: Reader } | null> {
    const to = at()
    if (await speechReady(to)) return { by: 'other', read: (pcm, signal) => readSpeech(to, pcm, signal) }
    return deps.files.ready() ? { by: 'own', read: (pcm, signal) => deps.engine.read(pcm, signal) } : null
  }

  const route: Route = async (call: Exchange) => {
    if (call.path === SPEECH_MODEL && call.method === 'PUT') {
      const wanted = ((await call.body()) as { isWanted?: unknown } | null)?.isWanted
      if (typeof wanted !== 'boolean') throw new Refusal(400, 'setting_wrong', 'That setting is either on or off.')
      if (wanted) {
        const why = deps.files.state().cannot
        if (why) throw new Refusal(409, 'speech_cannot', why)
        deps.files.start()
      } else {
        deps.engine.stop()
        await deps.files.remove()
      }
    } else if (call.path !== SPEECH_PATH) return false
    else if (call.method === 'PUT') {
      const body = (await call.body()) as { at?: unknown } | null
      const to = body?.at
      if (to !== null && (typeof to !== 'string' || to.length > 200 || !addressOf(to))) throw new Refusal(400, 'setting_wrong', 'Give the address as host:port.')
      deps.setAt(to === SPEECH_AT ? null : to)
    } else if (call.method !== 'GET') return false
    const by = (await reader())?.by ?? null
    answer(call.res, 200, { at: at(), isReady: by !== null, by, model: deps.files.state() })
    return true
  }

  /** A socket of [SPEECH_LIVE]: sound in, `{"topic":"speech.done"}` at the end; words out. */
  function live(ws: WebSocket): void {
    const tell = (o: object) => { if (ws.readyState === ws.OPEN) ws.send(JSON.stringify(o), () => {}) }
    const fail = (cause: string, message: string) => { tell({ topic: 'speech.failed', cause, message }); ws.close(1000) }
    if (takes >= speechLimits.takes) return fail('occupied', 'This server is already listening to others.')
    takes++
    const broke = (e: unknown) => {
      over = true
      if (ws.readyState !== ws.OPEN) return
      deps.log('speech: a take failed:', (e as Error)?.message ?? e)
      fail('speech_unavailable', "The speech recogniser on this server didn't answer.")
    }
    // Found once a take, and again when a reading failed: the one that was here may have gone, and the server's own can go on.
    let found = reader()
    void found.then((f) => {
      if (over || f?.by === 'other') return
      if (f) deps.engine.warm()
      else broke(new Error('there is no recogniser here'))
    })
    const read: Reader = async (pcm, signal) => {
      const f = await found
      if (!f) throw new Error('there is no recogniser here')
      try {
        return await f.read(pcm, signal)
      } catch (e) {
        found = reader()
        throw e
      }
    }
    const take = openTake(read, (firm, tentative) => tell({ topic: 'speech.words', firm, tentative }), broke)
    let odd = Buffer.alloc(0)
    let over = false
    let quiet = setTimeout(() => ws.terminate(), speechLimits.idleMs)
    ws.on('close', () => { takes--; clearTimeout(quiet); take.drop() })

    async function finish(): Promise<void> {
      over = true
      try {
        const words = await take.finish()
        tell({ topic: 'speech.over', words })
        ws.close(1000)
      } catch (e) {
        broke(e)
      }
    }

    ws.on('message', (data: RawData, isBinary: boolean) => {
      if (over) return
      quiet.refresh()
      const b = Array.isArray(data) ? Buffer.concat(data) : Buffer.isBuffer(data) ? data : Buffer.from(data)
      if (!isBinary) {
        let topic: unknown
        try { topic = JSON.parse(b.toString('utf8'))?.topic } catch { /* not ours */ }
        if (topic === 'speech.done') void finish()
        return
      }
      // A sample can be split between two messages.
      const all = odd.length ? Buffer.concat([odd, b]) : b
      const even = all.length & ~1
      odd = Buffer.from(all.subarray(even))
      if (!take.hear(all.subarray(0, even))) void finish()
    })
    tell({ topic: 'speech.ready' })
  }

  return { route, live }
}
