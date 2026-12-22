// speech.ts on its own: the Wyoming messages, where a long take is cut, and the socket's words, against a stand-in recogniser.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { createServer, type AddressInfo, type Server, type Socket } from 'node:net'
import { EventEmitter } from 'node:events'
import { addressOf, cutAt, join, openSpeech, openTake, RATE, readSpeech, SPEECH_AT, speechLimits, speechReady, wyoming } from '../src/speech.ts'

const open: Server[] = []
after(() => { for (const s of open) s.close() })

/** [ms] of a tone at [level]; 0 is silence. */
const sound = (ms: number, level: number) => {
  const b = Buffer.alloc((RATE * 2 * ms) / 1000)
  for (let i = 0; i < b.length / 2; i++) b.writeInt16LE(Math.round(Math.sin(i / 5) * level), i * 2)
  return b
}
const voice = (ms: number) => sound(ms, 8000)
const hush = (ms: number) => sound(ms, 20)
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))
const until = async (what: string, is: () => boolean) => { for (let i = 0; i < 400; i++) { if (is()) return; await sleep(5) } assert.fail(what) }

/** A Wyoming recogniser saying how many ms it was given; [say] can say something else, null hangs up. */
async function recogniser(say: (ms: number, nth: number) => string | null = (ms) => `heard ${ms}`) {
  let nth = 0
  const server = createServer((s: Socket) => {
    let got = Buffer.alloc(0)
    let bytes = 0
    s.on('error', () => {})
    s.on('data', (b: Buffer) => {
      got = Buffer.concat([got, b])
      for (;;) {
        const nl = got.indexOf(10)
        if (nl < 0) return
        const h = JSON.parse(got.subarray(0, nl).toString())
        const whole = nl + 1 + (h.data_length ?? 0) + (h.payload_length ?? 0)
        if (got.length < whole) return
        got = got.subarray(whole)
        if (h.type === 'describe') s.write(wyoming('info', { asr: [{ name: 'stand-in' }] }))
        if (h.type === 'audio-chunk') bytes += h.payload_length
        if (h.type === 'audio-stop') {
          const words = say(bytes / 32, nth++)
          // In two halves, as a network may.
          const out = words === null ? null : wyoming('transcript', { text: words })
          if (out) { s.write(out.subarray(0, 9)); setTimeout(() => s.write(out.subarray(9)), 2) } else s.destroy()
        }
      }
    })
  })
  open.push(server)
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r))
  return `127.0.0.1:${(server.address() as AddressInfo).port}`
}

class Ws extends EventEmitter {
  OPEN = 1
  readyState = 1
  sent: any[] = []
  send(t: string) { this.sent.push(JSON.parse(t)) }
  close() { if (this.readyState === 1) { this.readyState = 3; this.emit('close', 1000, Buffer.alloc(0)) } }
  terminate() { this.close() }
  sound(b: Buffer) { this.emit('message', b, true) }
  done() { this.emit('message', Buffer.from('{"topic":"speech.done"}'), false) }
  of(topic: string) { return this.sent.filter((m) => m.topic === topic) }
}
const server = (at: string | null) => {
  const logged: string[] = []
  let kept = at
  return { logged, kept: () => kept, s: openSpeech({ at: () => kept, setAt: (a) => { kept = a }, log: (...p) => void logged.push(p.join(' ')) }) }
}

test('an address is host:port', () => {
  assert.deepEqual(addressOf('127.0.0.1:10300'), { host: '127.0.0.1', port: 10300 })
  assert.deepEqual(addressOf('[::1]:10300'), { host: '::1', port: 10300 })
  for (const bad of ['', 'box', 'box:0', 'box:70000', 'http://box:1', 'a b:1', 'box:1/x']) assert.equal(addressOf(bad), null, bad)
})

test('the whole piece is sent and its words come back, spaces tidied', async () => {
  const at = await recogniser((ms) => `  Fix   it, ${ms}. `)
  assert.equal(await readSpeech(at, voice(2500)), 'Fix it, 2500.')
  assert.equal(await speechReady(at), true)
})

test('no recogniser, or something else there, is not ready', async () => {
  assert.equal(await speechReady('127.0.0.1:1'), false)
  const other = createServer((s) => { s.on('error', () => {}); s.write('SSH-2.0-x\n') })
  open.push(other)
  await new Promise<void>((r) => other.listen(0, '127.0.0.1', r))
  assert.equal(await speechReady(`127.0.0.1:${(other.address() as AddressInfo).port}`), false)
})

test('a piece is cut only once it is long, in the middle of its last pause, else at its quietest moment', () => {
  assert.equal(cutAt(Buffer.concat([voice(5000), hush(1000), voice(5000)])), null)
  const paused = cutAt(Buffer.concat([voice(6000), hush(800), voice(4000), hush(1000), voice(5000)]))!
  assert.ok(Math.abs(paused / 32 - 11_300) <= 40, `${paused / 32}`)
  // A breath isn't a pause, until the piece can't grow any more.
  assert.equal(cutAt(Buffer.concat([voice(12_000), hush(200), voice(6000)])), null)
  const forced = cutAt(Buffer.concat([voice(18_000), hush(220), voice(10_500)]))!
  assert.ok(Math.abs(forced / 32 - 18_110) <= 60, `${forced / 32}`)
  assert.equal(forced % 2, 0)
})

test('a hum in the room is still a pause', () => {
  const at = cutAt(Buffer.concat([voice(12_000), sound(900, 700), voice(4000)]))!
  assert.ok(Math.abs(at / 32 - 12_450) <= 40, `${at / 32}`)
})

test('words come while talking, and the last ones cover every sound', async () => {
  const { s, logged } = server(await recogniser())
  const ws = new Ws()
  s.live(ws as any)
  assert.deepEqual(ws.sent, [{ topic: 'speech.ready' }])
  const all = voice(1000)
  // Odd lengths: a sample split between two messages.
  ws.sound(all.subarray(0, 15_001)); ws.sound(all.subarray(15_001))
  await until('live words', () => ws.of('speech.words').length > 0)
  assert.equal(ws.of('speech.words')[0].firm, '')
  ws.sound(voice(100))
  ws.done()
  await until('the end', () => ws.of('speech.over').length === 1)
  assert.deepEqual(ws.of('speech.over'), [{ topic: 'speech.over', words: 'heard 1100' }])
  assert.equal(ws.readyState, 3)
  assert.deepEqual(logged, [])
})

test('a long take settles at its pauses and every sound is read once in the end', async () => {
  const read: number[] = []
  const said: string[] = []
  const take = openTake(async (pcm) => { read.push(pcm.length / 32); return `[${pcm.length / 32}]` }, (firm, soft) => void said.push(`${firm}|${soft}`))
  for (let i = 0; i < 5; i++) for (const b of [voice(4000), voice(4000), hush(1000)]) { take.hear(b); await sleep(3) }
  take.hear(voice(500))
  const words = await take.finish()
  const lengths = [...words.matchAll(/\[(\d+)\]/g)].map((m) => Number(m[1]))
  assert.ok(lengths.length >= 2, words)
  assert.equal(lengths.reduce((a, b) => a + b, 0), 45_500)
  assert.ok(Math.max(...read) <= speechLimits.longestMs + 9000, `${read}`)
  assert.ok(said.some((l) => l.startsWith('[')), 'settled words were shown')
})

test("a full stop the cut made goes when the sentence carries on", () => {
  assert.equal(join('its tax information.', 'and their org'), 'its tax information and their org')
  assert.equal(join('Fix it.', 'Then push.'), 'Fix it. Then push.')
  assert.equal(join('Is it done?', 'no'), 'Is it done? no')
  assert.equal(join('Well...', 'maybe'), 'Well... maybe')
  assert.equal(join('', 'one'), 'one')
  assert.equal(join('one.', ''), 'one.')
})

test('one failed reading is made up for; two in a row are said at once', async () => {
  const once = server(await recogniser((ms, nth) => (nth === 0 ? null : `heard ${ms}`)))
  const a = new Ws()
  once.s.live(a as any)
  a.sound(voice(600))
  await sleep(60)
  a.done()
  await until('the end', () => a.of('speech.over').length === 1)
  assert.equal(a.of('speech.over')[0].words, 'heard 600')

  const never = server('127.0.0.1:1')
  const b = new Ws()
  never.s.live(b as any)
  b.sound(voice(600))
  await until('it failed', () => b.of('speech.failed').length === 1)
  assert.equal(b.of('speech.failed')[0].cause, 'speech_unavailable')
  assert.equal(b.of('speech.over').length, 0)
  assert.equal(never.logged.length, 1)
})

test('nothing said ends with no words and asks nothing', async () => {
  let asked = 0
  const { s } = server(await recogniser(() => { asked++; return 'x' }))
  const ws = new Ws()
  s.live(ws as any)
  ws.done()
  await until('the end', () => ws.of('speech.over').length === 1)
  assert.equal(ws.of('speech.over')[0].words, '')
  assert.equal(asked, 0)
})

test('only so many listen at once, and one that leaves makes room', async () => {
  const { s } = server(await recogniser())
  const all = Array.from({ length: speechLimits.takes }, () => { const w = new Ws(); s.live(w as any); return w })
  const late = new Ws()
  s.live(late as any)
  assert.equal(late.sent[0].cause, 'occupied')
  all[0]!.close()
  const next = new Ws()
  s.live(next as any)
  assert.deepEqual(next.sent, [{ topic: 'speech.ready' }])
  for (const w of [...all, next]) w.close()
})

test('the address is read, set and refused', async () => {
  const at = await recogniser()
  const { s, kept } = server(null)
  const ask = async (method: string, body?: unknown) => {
    let out: any
    const res = { writeHead() { return res }, setHeader() {}, getHeader() {}, end(t: any) { out = JSON.parse(String(t)) } }
    const took = await s.route({ path: '/api/speech', method, body: async () => body, res, req: { headers: {} } } as any)
    return took ? out : null
  }
  assert.equal((await ask('GET')).at, SPEECH_AT)
  assert.deepEqual(await ask('PUT', { at }), { at, isReady: true })
  assert.equal(kept(), at)
  await assert.rejects(ask('PUT', { at: 'http://box' }), (e: any) => e.code === 'setting_wrong')
  await assert.rejects(ask('PUT', {}), (e: any) => e.code === 'setting_wrong')
  await ask('PUT', { at: null })
  assert.equal(kept(), null)
  assert.equal(await ask('DELETE'), null)
})
