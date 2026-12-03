/**
 * One transcript file, read incrementally: the first call reads from the start, later calls only
 * the bytes added since (at most MAX_READ per call). Counts what the file's replies used, each
 * message once, and (for the main transcript) the model and context of the last reply.
 */
import * as fs from 'node:fs'
import { turnCost, count } from './prices.ts'
import { factsFromText, LineScanner, type LineFacts } from './scanner.ts'
/** Token counts as the transcript names them (the wire names are mapped in `session.ts`). */
export type TokenCounts = { input: number; output: number; cacheRead: number; cacheWrite: number }

/** New bytes read from one file in one call. */
export const MAX_READ = 8 * 1024 * 1024
/** An unfinished line longer than this is handed to a LineScanner instead of being held. */
export const MAX_PENDING = 1024 * 1024
/** Message ids remembered per file (the spec asks for at least 32). */
export const MAX_MESSAGES = 256
/** Bytes at the start of the file kept to notice it was replaced in place. */
const HEAD = 1024

/** The model and context the main chain's lines give, read in order. */
type MainState = { model: string | null; used: number | null; replied: boolean }

/**
 * What one line does to the main chain's model and context: a counted reply (an assistant line with a
 * usage object, not `<synthetic>`, not a sidechain) sets the model (when it names one) and, when its
 * prompt is above 0, the context; a compaction empties the context.
 */
function applyMain(st: MainState, f: LineFacts | null): void {
  if (!f || f.isSidechain) return
  if (f.type === 'system') {
    if (f.subtype === 'compact_boundary') st.used = null
    return
  }
  if (f.type !== 'assistant' || f.model === '<synthetic>' || !f.usage) return
  st.replied = true
  if (f.model) st.model = f.model
  const u = f.usage
  const prompt = count(u.input_tokens) + count(u.cache_read_input_tokens) + count(u.cache_creation_input_tokens)
  if (prompt > 0) st.used = prompt
}

type Tallied = { input: number; output: number; cacheRead: number; cacheWrite: number; cost: number; unpriced: boolean; model: string | null }

function zero(): TokenCounts {
  return { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 }
}

export class TranscriptFile {
  readonly path: string
  /** The main transcript: sets the model and context. Agents' files don't. */
  readonly main: boolean

  // Where reading is.
  private dev = -1
  private ino = -1
  private offset = 0
  private head: Buffer | null = null
  private pending: Buffer | null = null
  private scanner: LineScanner | null = null
  private messages = new Map<string, Tallied>()

  // What has been counted.
  tokens: TokenCounts = zero()
  cost = 0
  /** Messages whose model has no known price. */
  unpriced = 0
  /** The model and context from the front reading (what has been read so far, in order). */
  private front: MainState = { model: null, used: null, replied: false }
  /**
   * While the main transcript isn't read to its end yet: the model and context its last MAX_READ
   * bytes give (the latest counted reply in the whole file). Null once caught up.
   */
  private endLook: MainState | null = null
  /** Modification time (ms) at the last read; 0 when missing. */
  mtimeMs = 0

  constructor(path: string, main: boolean) {
    this.path = path
    this.main = main
  }

  /** The model of the latest counted main-chain reply; null before any. */
  get model(): string | null {
    if (this.endLook?.replied) return this.endLook.model ?? this.front.model
    return this.front.model
  }

  /** The prompt of the latest counted main-chain reply; null when unknown (none yet, or a compaction since). */
  get used(): number | null {
    if (this.endLook) return this.endLook.replied ? this.endLook.used : null
    return this.front.used
  }

  /** Whether the file has been read to its end (as of the last call). */
  get caughtUp(): boolean {
    return this.endLook === null
  }

  /** Bytes kept between calls for an unfinished line. */
  heldBytes(): number {
    return (this.pending?.length ?? 0) + (this.scanner?.heldBytes() ?? 0)
  }

  /** Start over: as if the file had never been seen. */
  private reset(): void {
    this.dev = -1
    this.ino = -1
    this.offset = 0
    this.head = null
    this.pending = null
    this.scanner = null
    this.messages.clear()
    this.tokens = zero()
    this.cost = 0
    this.unpriced = 0
    this.front = { model: null, used: null, replied: false }
    this.endLook = null
    this.mtimeMs = 0
  }

  /** Read what was added. False (and everything forgotten) when the file is missing. */
  update(): boolean {
    let st: fs.Stats
    try {
      st = fs.statSync(this.path)
    } catch {
      this.reset()
      return false
    }
    if (!st.isFile()) { this.reset(); return false }
    if (st.dev !== this.dev || st.ino !== this.ino || st.size < this.offset) {
      this.reset()
      this.dev = st.dev
      this.ino = st.ino
    }
    this.mtimeMs = st.mtimeMs
    this.endLook = null
    if (st.size === this.offset) return true
    let fd: number
    try {
      fd = fs.openSync(this.path, 'r')
    } catch {
      this.reset()
      return false
    }
    try {
      if (this.offset > 0 && this.headChanged(fd)) {
        const { dev, ino } = this
        this.reset()
        this.dev = dev
        this.ino = ino
        this.mtimeMs = st.mtimeMs
      }
      const want = Math.min(st.size - this.offset, MAX_READ)
      if (want > 0) {
        const buf = Buffer.allocUnsafe(want)
        let got = 0
        while (got < want) {
          const n = fs.readSync(fd, buf, got, want - got, this.offset + got)
          if (n <= 0) break
          got += n
        }
        if (this.offset === 0) this.head = Buffer.from(buf.subarray(0, Math.min(HEAD, got)))
        this.offset += got
        this.consume(buf.subarray(0, got))
      }
      // Not read to the end yet: the model and context come from the file's end (CHANGE-2).
      if (this.main && this.offset < st.size) {
        // A failed end look forgets nothing counted: no reply seen there (context unknown this call).
        try { this.endLook = this.lookAtEnd(fd, st.size) } catch { this.endLook = { model: null, used: null, replied: false } }
      }
    } catch {
      // A read that failed part-way: forget the file; it is read again from the start next time.
      this.reset()
      return false
    } finally {
      fs.closeSync(fd)
    }
    return true
  }

  /**
   * The model and context of the file's last MAX_READ bytes: only whole lines (the first may be cut
   * and is skipped unless it starts right after a newline; an unfinished last line is ignored).
   * Nothing is kept but the result.
   */
  private lookAtEnd(fd: number, size: number): MainState {
    const st: MainState = { model: null, used: null, replied: false }
    const start = Math.max(0, size - MAX_READ)
    const from = start > 0 ? start - 1 : 0 // one byte more, to see whether `start` begins a line
    const want = size - from
    const buf = Buffer.allocUnsafe(want)
    let got = 0
    while (got < want) {
      const n = fs.readSync(fd, buf, got, want - got, from + got)
      if (n <= 0) break
      got += n
    }
    let pos = 0
    if (start > 0) {
      const nl = buf.indexOf(0x0a)
      if (nl < 0 || nl >= got) return st
      pos = nl + 1
    }
    for (;;) {
      const nl = buf.indexOf(0x0a, pos)
      if (nl < 0 || nl >= got) break
      if (nl > pos) applyMain(st, factsFromText(buf.toString('utf8', pos, nl)))
      pos = nl + 1
    }
    return st
  }

  /** Whether the bytes the file started with are no longer there (replaced in place). */
  private headChanged(fd: number): boolean {
    const n = Math.min(HEAD, this.offset)
    const cur = Buffer.alloc(n)
    const got = fs.readSync(fd, cur, 0, n, 0)
    const now = cur.subarray(0, got)
    if (this.head && !now.subarray(0, this.head.length).equals(this.head)) return true
    this.head = Buffer.from(now)
    return false
  }

  private consume(buf: Buffer): void {
    let start = 0
    if (this.scanner) {
      const nl = buf.indexOf(0x0a)
      if (nl < 0) { this.scanner.feed(buf); return }
      this.scanner.feed(buf, 0, nl)
      const facts = this.scanner.finish()
      this.scanner = null
      this.line(facts)
      start = nl + 1
    } else if (this.pending) {
      const nl = buf.indexOf(0x0a)
      if (nl < 0) {
        if (this.pending.length + buf.length > MAX_PENDING) {
          this.scanner = new LineScanner()
          this.scanner.feed(this.pending)
          this.scanner.feed(buf)
          this.pending = null
        } else {
          this.pending = Buffer.concat([this.pending, buf])
        }
        return
      }
      const whole = Buffer.concat([this.pending, buf.subarray(0, nl)])
      this.pending = null
      this.line(factsFromText(whole.toString('utf8')))
      start = nl + 1
    }
    for (;;) {
      const nl = buf.indexOf(0x0a, start)
      if (nl < 0) break
      if (nl > start) this.line(factsFromText(buf.toString('utf8', start, nl)))
      start = nl + 1
    }
    if (start < buf.length) {
      const rest = buf.subarray(start)
      if (rest.length > MAX_PENDING) {
        this.scanner = new LineScanner()
        this.scanner.feed(rest)
      } else {
        this.pending = Buffer.from(rest) // a copy: the read buffer isn't kept
      }
    }
  }

  private line(f: LineFacts | null): void {
    if (!f) return
    if (this.main) applyMain(this.front, f)
    if (f.type === 'system') return
    if (f.type !== 'assistant' || f.model === '<synthetic>') return
    const u = f.usage
    const now = {
      input: count(u?.input_tokens),
      output: count(u?.output_tokens),
      cacheRead: count(u?.cache_read_input_tokens),
      cacheWrite: count(u?.cache_creation_input_tokens),
    }
    // Only a counted line (one with a usage object) counts, and sets the model and context (CHANGE-1, applyMain).
    if (!u) return

    let seen: Tallied | undefined
    if (f.msgId !== null) {
      seen = this.messages.get(f.msgId)
      if (seen) this.messages.delete(f.msgId) // re-inserted below: most recent last
    }
    if (!seen) seen = { input: 0, output: 0, cacheRead: 0, cacheWrite: 0, cost: 0, unpriced: false, model: null }
    if (f.model) seen.model = f.model
    if (f.msgId !== null) {
      this.messages.set(f.msgId, seen)
      if (this.messages.size > MAX_MESSAGES) this.messages.delete(this.messages.keys().next().value!)
    }

    // Only the growth over the most seen so far for this message counts.
    const add = zero()
    for (const k of ['input', 'output', 'cacheRead', 'cacheWrite'] as const) {
      add[k] = Math.max(0, now[k] - seen[k])
      seen[k] = Math.max(seen[k], now[k])
    }
    const cost = turnCost(seen.model, u)
    let addCost = 0
    let addUnpriced = 0
    if (cost === null) {
      if (!seen.unpriced) { seen.unpriced = true; addUnpriced = 1 }
    } else {
      addCost = Math.max(0, cost - seen.cost)
      seen.cost = Math.max(seen.cost, cost)
    }
    // A fork's inherited lines were the parent's spend: remembered, never counted.
    if (f.forked) return
    this.tokens.input += add.input
    this.tokens.output += add.output
    this.tokens.cacheRead += add.cacheRead
    this.tokens.cacheWrite += add.cacheWrite
    this.cost += addCost
    this.unpriced += addUnpriced
  }
}
