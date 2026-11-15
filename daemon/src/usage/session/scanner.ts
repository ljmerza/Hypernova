/**
 * What one transcript line says, for this module's purposes, and two ways to find out:
 * `factsFromText` (JSON.parse, for lines small enough to hold) and `LineScanner`, a resumable
 * byte-level JSON scanner for lines too large to hold, which keeps only bounded state
 * (the nesting stack, short keys, and the few small values it is looking for).
 */

export type LineFacts = {
  type: string | null
  subtype: string | null
  isSidechain: boolean
  forked: boolean
  msgId: string | null
  model: string | null
  usage: Record<string, unknown> | null
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

/** The facts of a parsed line; null when the line isn't a JSON object. */
export function factsFromObject(o: unknown): LineFacts | null {
  if (!isObject(o)) return null
  const m = isObject(o.message) ? o.message : null
  return {
    type: typeof o.type === 'string' ? o.type : null,
    subtype: typeof o.subtype === 'string' ? o.subtype : null,
    isSidechain: o.isSidechain === true,
    forked: o.forkedFrom !== undefined && o.forkedFrom !== null,
    msgId: m && typeof m.id === 'string' ? m.id : null,
    model: m && typeof m.model === 'string' ? m.model : null,
    usage: m && isObject(m.usage) ? m.usage : null,
  }
}

export function factsFromText(text: string): LineFacts | null {
  let o: unknown
  try { o = JSON.parse(text) } catch { return null }
  return factsFromObject(o)
}

// Scanner states.
const VALUE = 0, OBJ_FIRST = 1, OBJ_KEY = 2, COLON = 3, AFTER = 4, ARR_FIRST = 5, STR = 6, LIT = 7, BAD = 8
// What a value is for.
const T_NONE = 0, T_TYPE = 1, T_SUBTYPE = 2, T_SIDE = 3, T_FORK = 4, T_MESSAGE = 5, T_ID = 6, T_MODEL = 7, T_USAGE = 8

const MAX_KEY = 256          // bytes of a key kept; longer keys never match
const MAX_STR = 4096         // bytes of a wanted string value kept; longer ones count as absent
const MAX_LIT = 512          // characters of a number/true/false/null
const MAX_CAPTURE = 64 * 1024 // bytes of the raw `message.usage` object
const MAX_DEPTH = 4096
const LONG_KEY = '\u0000long'
const LITERAL = /^(?:true|false|null|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?)$/

type Frame = { arr: boolean; key: string | null }

export class LineScanner {
  private stack: Frame[] = []
  private state = VALUE
  private rootIsObject = false
  // The string being read.
  private strKey = false
  private strEsc = false
  private strBuf: number[] | null = null
  private strOver = false
  private strTarget = T_NONE
  // The literal being read.
  private lit = ''
  private litTarget = T_NONE
  // The raw bytes of `message.usage`, while inside it.
  private cap: number[] | null = null
  private capDepth = -1
  private facts: LineFacts = {
    type: null, subtype: null, isSidechain: false, forked: false, msgId: null, model: null, usage: null,
  }

  /** Bytes of state kept (an upper bound, for tests of boundedness). */
  heldBytes(): number {
    return (this.strBuf?.length ?? 0) + (this.cap?.length ?? 0) + this.lit.length + this.stack.length * 64
  }

  feed(b: Uint8Array, start = 0, end = b.length): void {
    for (let i = start; i < end; i++) {
      if (this.state === BAD) return
      // Fast path through the body of a string nobody wants (most of a big line).
      if (this.state === STR && this.strBuf === null && this.cap === null && !this.strEsc) {
        let j = i
        while (j < end) {
          const c = b[j]!
          if (c === 0x22 || c === 0x5c || c < 0x20) break
          j++
        }
        if (j === end) return
        i = j
      }
      const c = b[i]!
      if (this.cap !== null) {
        this.cap.push(c)
        if (this.cap.length > MAX_CAPTURE) this.cap = null
      }
      this.step(c)
    }
  }

  /** The line has ended: its facts, or null when it wasn't a JSON object. */
  finish(): LineFacts | null {
    if (this.state === LIT) this.finishLit()
    if (this.state !== AFTER || this.stack.length !== 0 || !this.rootIsObject) return null
    return this.facts
  }

  private step(c: number): void {
    for (;;) {
      switch (this.state) {
        case STR: return this.stepString(c)
        case LIT:
          if (isLitChar(c)) {
            this.lit += String.fromCharCode(c)
            if (this.lit.length > MAX_LIT) this.state = BAD
            return
          }
          this.finishLit()
          continue // the byte that ended the literal is read again
        case VALUE: return this.startValue(c)
        case ARR_FIRST:
          if (isWs(c)) return
          if (c === 0x5d) return this.close(true)
          this.state = VALUE
          continue
        case OBJ_FIRST:
        case OBJ_KEY:
          if (isWs(c)) return
          if (c === 0x7d && this.state === OBJ_FIRST) return this.close(false)
          if (c === 0x22) return this.startString(true, T_NONE)
          this.state = BAD
          return
        case COLON:
          if (isWs(c)) return
          this.state = c === 0x3a ? VALUE : BAD
          return
        case AFTER: {
          if (isWs(c)) return
          const top = this.stack[this.stack.length - 1]
          if (!top) { this.state = BAD; return }
          if (c === 0x2c) { this.state = top.arr ? VALUE : OBJ_KEY; return }
          if (c === 0x7d && !top.arr) return this.close(false)
          if (c === 0x5d && top.arr) return this.close(true)
          this.state = BAD
          return
        }
        default: return
      }
    }
  }

  private target(): number {
    const s = this.stack
    if (s.length === 1 && !s[0]!.arr) {
      switch (s[0]!.key) {
        case 'type': return T_TYPE
        case 'subtype': return T_SUBTYPE
        case 'isSidechain': return T_SIDE
        case 'forkedFrom': return T_FORK
        case 'message': return T_MESSAGE
      }
    } else if (s.length === 2 && !s[0]!.arr && s[0]!.key === 'message' && !s[1]!.arr) {
      switch (s[1]!.key) {
        case 'id': return T_ID
        case 'model': return T_MODEL
        case 'usage': return T_USAGE
      }
    }
    return T_NONE
  }

  private startValue(c: number): void {
    if (isWs(c)) return
    const t = this.target()
    const f = this.facts
    // A later duplicate key replaces the earlier value, as JSON.parse does.
    switch (t) {
      case T_TYPE: f.type = null; break
      case T_SUBTYPE: f.subtype = null; break
      case T_SIDE: f.isSidechain = false; break
      case T_FORK: f.forked = !(c === 0x6e) /* null */; break
      case T_MESSAGE: f.msgId = null; f.model = null; f.usage = null; break
      case T_ID: f.msgId = null; break
      case T_MODEL: f.model = null; break
      case T_USAGE: f.usage = null; break
    }
    if (c === 0x7b || c === 0x5b) {
      if (this.stack.length === 0) this.rootIsObject = c === 0x7b
      if (this.stack.length >= MAX_DEPTH) { this.state = BAD; return }
      if (t === T_USAGE && c === 0x7b) { this.cap = [c]; this.capDepth = this.stack.length }
      this.stack.push({ arr: c === 0x5b, key: null })
      this.state = c === 0x7b ? OBJ_FIRST : ARR_FIRST
      return
    }
    if (c === 0x22) return this.startString(false, t)
    if (c === 0x2d || (c >= 0x30 && c <= 0x39) || c === 0x74 || c === 0x66 || c === 0x6e) {
      this.lit = String.fromCharCode(c)
      this.litTarget = t
      this.state = LIT
      return
    }
    this.state = BAD
  }

  private startString(isKey: boolean, t: number): void {
    this.strKey = isKey
    this.strEsc = false
    this.strOver = false
    this.strTarget = t
    const wanted = isKey || t === T_TYPE || t === T_SUBTYPE || t === T_ID || t === T_MODEL
    this.strBuf = wanted ? [] : null
    this.state = STR
  }

  private stepString(c: number): void {
    if (this.strEsc) {
      this.strEsc = false
    } else if (c === 0x5c) {
      this.strEsc = true
    } else if (c === 0x22) {
      return this.endString()
    } else if (c < 0x20) {
      this.state = BAD
      return
    }
    const buf = this.strBuf
    if (buf !== null && !this.strOver) {
      buf.push(c)
      if (buf.length > (this.strKey ? MAX_KEY : MAX_STR)) { this.strOver = true; buf.length = 0 }
    }
  }

  private endString(): void {
    let value: string | null = null
    if (this.strBuf !== null && !this.strOver) {
      try {
        value = JSON.parse('"' + Buffer.from(this.strBuf).toString('utf8') + '"') as string
      } catch {
        this.state = BAD
        return
      }
    }
    this.strBuf = null
    if (this.strKey) {
      const top = this.stack[this.stack.length - 1]!
      top.key = this.strOver ? LONG_KEY : value
      this.state = COLON
      return
    }
    if (this.stack.length === 0) { this.state = BAD; return } // a line that is only a string
    const f = this.facts
    switch (this.strTarget) {
      case T_TYPE: f.type = value; break
      case T_SUBTYPE: f.subtype = value; break
      case T_ID: f.msgId = value; break
      case T_MODEL: f.model = value; break
    }
    this.endValue()
  }

  private finishLit(): void {
    if (!LITERAL.test(this.lit) || this.stack.length === 0) { this.state = BAD; return }
    if (this.litTarget === T_SIDE) this.facts.isSidechain = this.lit === 'true'
    this.lit = ''
    this.endValue()
  }

  private close(arr: boolean): void {
    const top = this.stack.pop()
    if (!top || top.arr !== arr) { this.state = BAD; return }
    this.endValue()
  }

  private endValue(): void {
    if (this.cap !== null && this.stack.length === this.capDepth) {
      try {
        const u: unknown = JSON.parse(Buffer.from(this.cap).toString('utf8'))
        if (isObject(u)) this.facts.usage = u
      } catch { /* not counted */ }
      this.cap = null
      this.capDepth = -1
    } else if (this.capDepth >= 0 && this.cap === null && this.stack.length === this.capDepth) {
      this.capDepth = -1 // the usage object was too large to keep: no usage
    }
    this.state = AFTER
  }
}

function isWs(c: number): boolean {
  return c === 0x20 || c === 0x09 || c === 0x0a || c === 0x0d
}

function isLitChar(c: number): boolean {
  return (c >= 0x30 && c <= 0x39) || (c >= 0x61 && c <= 0x7a) || (c >= 0x41 && c <= 0x5a) ||
    c === 0x2d || c === 0x2b || c === 0x2e
}
