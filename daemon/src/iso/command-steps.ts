// What an isolated session does, as short steps for `hypernova isolated watch` (docs/PROTOCOL.md, "From the server's
// command"): what it's asked, what it says, each tool call and each failure, its helpers' too. Read from the server's own
// copy of its transcripts (made through the guard, iso/guard.ts), never from a file the session can write, by the same
// reader the chats use. Everything in it is the session's word: it's made plain ([plainWords]) before it leaves here.
import { closeSync, fstatSync, openSync } from 'node:fs'
import { join } from 'node:path'
import { freshReadState, maskCommandLine, readOneLine, toolLine, type Ev, type ReadState, type ToolEv } from '../normalize.ts'
import { stripColour } from '../normalize/text.ts'
import { maskText } from '../mcp-view.ts'
import { LINE_MAX, readAt, splitCapped } from './guard.ts'

/** The most of one step's words that leave the server (the command cuts its plain lines shorter still). */
export const WORDS_MAX = 2000
/** The most of a finished turn's last words, shown whole (a `report`). */
export const REPORT_MAX = 20_000
/** The most steps of one session that are kept; past it, one more says so. */
export const STEPS_MAX = 20_000
/** How much of a text is looked at past the most that's shown of it: enough that a secret at the cut is masked whole. */
const LOOKED_PAST = 14_000
const MASK = '•••'

/** An escape's whole string (a title, a link, a clipboard write), which stripColour takes only in part, and a C1 one. */
const ESCAPE_STRING = /(?:\x1b[\]PX^_]|[\x9d\x90\x98\x9e\x9f])[^\x07\x1b\x9c]*(?:\x07|\x1b\\|\x9c)?/g
const C1_CODES = /\x9b[0-?]*[ -/]*[@-~]/g
const SPACES = /[\s\x85\u2028\u2029]+/g
/** Control, invisible and direction characters, and halves of a pair. */
const UNSEEN = /[\p{Cc}\p{Cf}\p{Co}\p{Cs}]/gu

/** The start of [text], enough for [max] characters of it: no escape, control (but the line ends and tabs) or invisible character, every secret the server can tell masked ([known]: exact ones). */
function cleaned(text: string, max: number, known: readonly string[]): string {
  let t = stripColour(text.slice(0, max + LOOKED_PAST).replace(ESCAPE_STRING, '').replace(C1_CODES, ''))
  // Invisible characters go first, so none can split a secret; the line ends stay for the masking, which reads them.
  t = t.replace(/\r\n?|[\v\f\x85\u2028\u2029]/g, '\n').replace(UNSEEN, (c) => (c === '\n' || c === '\t' ? c : ''))
  for (const k of known) if (k.length >= 8) t = t.split(k).join(MASK)
  return maskText(maskCommandLine(t))
}

/** [text] cleaned, on one line, cut to [max]. */
export function plainWords(text: string, o: { max?: number; known?: readonly string[] } = {}): string {
  const max = o.max ?? WORDS_MAX
  const t = cleaned(text, max, o.known ?? []).replace(SPACES, ' ').trim()
  const chars = [...t]
  return chars.length > max || text.length > max + LOOKED_PAST ? `${chars.slice(0, max - 1).join('')}…` : t
}

/** [text] cleaned, its lines kept, cut to [max] characters in all; [isCut] when it was longer. */
export function plainLines(text: string, o: { max?: number; known?: readonly string[] } = {}): { lines: string[]; isCut: boolean } {
  const max = o.max ?? REPORT_MAX
  const t = cleaned(text, max, o.known ?? []).replace(/[^\S\n]/g, ' ').replace(/ +$/gm, '').replace(/\n{3,}/g, '\n\n').replace(/^\n+|\n+$/g, '')
  const chars = [...t]
  const isCut = chars.length > max || text.length > max + LOOKED_PAST
  const shown = isCut ? `${chars.slice(0, max - 1).join('')}…` : t
  return { lines: shown === '' ? [] : shown.split('\n'), isCut }
}

/**
 * One step. [key]: its own for good, the same after the server restarts. [step]: `asked` (a message to it), `says`, `tool` (a call),
 * `failed` (that call failed), `problem` (an error or a warning of Claude Code's), `report` (its turn is done, and this is all of
 * what it said last, a `says` before: [lines], [isCut] past REPORT_MAX), `warned` (the server told it its time is nearly up) and `settled` (the server answered a one-time question of Claude Code's that nobody did: its own steps, not
 * the session's). [content] is always one line. [helper]: the helper that did it.
 */
export type Step = {
  key: string; step: 'asked' | 'says' | 'tool' | 'failed' | 'problem' | 'report' | 'warned' | 'settled'; time: number; content: string
  tool?: string; helper?: string; lines?: string[]; isCut?: true
}

/** [last]: what it said last in this turn and the number of that step, until it's reported. [isBehind]: there's more of the file than was read. */
type Followed = {
  at: number; st: ReadState; seen: Set<string>; said: Map<string, string>; count: number
  last: { ref: string; step: number; time: number } | null; isBehind: boolean
}

const HELPER_FILE = /\/subagents\/(?:agent-)?([A-Za-z0-9._-]{1,64})\.jsonl$/

/** A call in words: the whole command, the whole path, or what the chats say of any other tool. */
function callWords(ev: ToolEv): string {
  const i = ev.input ?? {}
  if (typeof i.command === 'string') return i.command
  for (const k of ['file_path', 'notebook_path']) if (typeof i[k] === 'string') return i[k] as string
  if (ev.name === 'AskUserQuestion' && Array.isArray(i.questions)) return i.questions.map((q: any) => String(q?.question ?? '')).join(' ')
  const line = toolLine(ev.name, i)
  return line === ev.name ? '' : line
}

/** Follows the copies of one run's transcripts and turns what's new in them into steps. */
export class StepReader {
  readonly steps: Step[] = []
  /** How many ends of a turn were read, and whether one is the last thing the session itself did. */
  turnsRead = 0
  isAtTurnEnd = false
  #followed = new Map<string, Followed>()
  #o: { root: string; files: () => string[]; upTo?: (file: string) => number | null; known: readonly string[]; since: number }

  /**
   * [root]: the folder of the server's copies, [files] the ones to follow now (paths under it), [upTo] how far into one (null: all
   * there is), [known] secrets to take out wherever they turn up, [since] the run's start: a time before it is the session's invention.
   */
  constructor(o: { root: string; files: () => string[]; upTo?: (file: string) => number | null; known: readonly string[]; since: number }) {
    this.#o = o
  }

  /** The steps that are new since the last read: at most one long read of each file. */
  read(): Step[] {
    const from = this.steps.length
    for (const file of this.#o.files()) {
      if (this.steps.length > STEPS_MAX) break
      this.#readFile(file)
    }
    return this.steps.slice(from)
  }

  /** Every step there is now. */
  readAll(): Step[] {
    for (;;) {
      const before = this.#read()
      this.read()
      if (this.#read() === before) return this.steps
    }
  }

  /** A step of the server's own (not read from a file), after those there are. It has the key it's given: the same whenever it's added. */
  note(s: Step): void {
    if (this.steps.length > STEPS_MAX) return
    this.steps.push(s)
  }

  /** Whether there's more than what was read. */
  get isBehind(): boolean {
    return this.steps.length <= STEPS_MAX && [...this.#followed.values()].some((f) => f.isBehind)
  }

  /** For a turn that's over without its end in the transcript: what it said last is its report, if it did nothing after. */
  closeTurn(): void {
    for (const [file, f] of this.#followed) if (f.last?.step === f.count - 1) this.#report(file, f)
  }

  #read = (): number => [...this.#followed.values()].reduce((n, f) => n + f.at, 0)

  #readFile(file: string): void {
    let fd: number
    try {
      fd = openSync(join(this.#o.root, file), 'r')
    } catch {
      return
    }
    try {
      let f = this.#followed.get(file)
      if (!f) this.#followed.set(file, (f = { at: 0, st: freshReadState(HELPER_FILE.test(file)), seen: new Set(), said: new Map(), count: 0, last: null, isBehind: false }))
      const size = Math.min(fstatSync(fd).size, this.#o.upTo?.(file) ?? Infinity)
      if (size <= f.at) return
      const data = readAt(fd, f.at, Math.min(size - f.at, LINE_MAX + 1))
      const { lines, rest } = splitCapped(data)
      f.at += data.length - rest.length
      f.isBehind = f.at < size
      for (const line of lines) {
        if (this.steps.length > STEPS_MAX) return
        this.#readLine(file, f, line.toString('utf8'))
      }
    } finally {
      closeSync(fd)
    }
  }

  #readLine(file: string, f: Followed, text: string): void {
    let line: unknown
    try {
      line = JSON.parse(text)
    } catch {
      return
    }
    f.st.changed.clear()
    readOneLine(f.st, line)
    // The reader adds at the end, and names the ones it changed.
    const now: Ev[] = []
    for (let i = f.st.events.length - 1; i >= 0 && !f.seen.has(f.st.events[i].id); i--) now.unshift(f.st.events[i])
    for (const ev of now) f.seen.add(ev.id)
    for (const id of f.st.changed) {
      const ev = f.st.byId.get(id)
      if (ev && !now.includes(ev)) now.push(ev)
    }
    for (const ev of now) this.#take(file, f, ev)
    const { type, subtype, isSidechain } = (line ?? {}) as Record<string, unknown>
    if (isSidechain || HELPER_FILE.test(file)) return
    // Claude Code writes this as the last thing of a turn, after its Stop hooks: its Stop hook, and its own word that it's idle, come
    // before the turn's last words are in the file (measured on 2.1.348: about 0.1 s).
    if (type === 'system' && subtype === 'turn_duration') {
      this.turnsRead++
      this.isAtTurnEnd = true
      this.#report(file, f)
    } else if (type === 'user' || type === 'assistant') this.isAtTurnEnd = false
  }

  /** What it said last in this turn, whole, once. Its key is the `says` step's own, so it's the same whenever the turn's end is seen. */
  #report(file: string, f: Followed): void {
    const { last } = f
    f.last = null
    const text = last && f.said.get(last.ref)
    if (!text) return
    const { lines, isCut } = plainLines(text, { known: this.#o.known })
    if (lines.length > 0) this.#add(file, `${last.step}:report`, { step: 'report', content: text, time: last.time, lines, ...(isCut ? { isCut } : {}) })
  }

  #take(file: string, f: Followed, ev: Ev): void {
    const before = f.said.get(ev.id)
    const add = (step: Step['step'], content: string, tool?: string): void => this.#add(file, `${f.count++}`, { step, content, tool, time: ev.ts })
    switch (ev.kind) {
      case 'user':
      case 'assistant': {
        if (before === ev.text || ev.text.trim() === '') return
        f.said.set(ev.id, ev.text)
        add(ev.kind === 'user' ? 'asked' : 'says', before !== undefined && ev.text.startsWith(before) ? ev.text.slice(before.length) : ev.text)
        if (!HELPER_FILE.test(file)) f.last = ev.kind === 'user' ? null : { ref: ev.id, step: f.count - 1, time: ev.ts }
        return
      }
      case 'tool': {
        if (before === undefined) {
          f.said.set(ev.id, 'called')
          add('tool', callWords(ev), ev.name)
        }
        if (ev.status !== 'error' || f.said.get(ev.id) === 'failed') return
        f.said.set(ev.id, 'failed')
        add('failed', ev.output ?? '', ev.name)
        return
      }
      case 'notice':
        if (ev.tone === 'info' || before !== undefined) return
        f.said.set(ev.id, ev.text)
        add('problem', ev.text)
        return
      case 'result':
        if (ev.ok || before !== undefined) return
        f.said.set(ev.id, 'failed')
        add('problem', ev.error ?? 'The turn ended with an error.')
    }
  }

  #add(file: string, number: string, s: Pick<Step, 'step' | 'content' | 'tool' | 'time' | 'lines' | 'isCut'>): void {
    if (this.steps.length > STEPS_MAX) return
    const now = Date.now()
    const helper = HELPER_FILE.exec(file)?.[1]
    const time = Number.isFinite(s.time) && s.time >= this.#o.since && s.time <= now ? s.time : now
    if (this.steps.length === STEPS_MAX) {
      this.steps.push({ key: 'no-more', step: 'problem', time, content: `It has done more than ${STEPS_MAX} things: no more of them are shown here. It goes on until it ends or is stopped.` })
      return
    }
    this.steps.push({
      key: `${file.slice(file.indexOf('/') + 1)}:${number}`, step: s.step, time, content: plainWords(s.content, { known: this.#o.known }),
      ...(s.tool === undefined ? {} : { tool: plainWords(s.tool, { max: 80, known: this.#o.known }) }),
      ...(helper === undefined ? {} : { helper }),
      ...(s.lines === undefined ? {} : { lines: s.lines }), ...(s.isCut ? { isCut: s.isCut } : {}),
    })
  }
}
