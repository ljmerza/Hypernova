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
/** The most steps of one session that are kept; past it, one more says so. */
export const STEPS_MAX = 20_000
/** How much of a text is looked at: enough that a secret at the cut is masked whole. */
const LOOKED_AT = 16_000
const MASK = '•••'

/** An escape's whole string (a title, a link, a clipboard write), which stripColour takes only in part, and a C1 one. */
const ESCAPE_STRING = /(?:\x1b[\]PX^_]|[\x9d\x90\x98\x9e\x9f])[^\x07\x1b\x9c]*(?:\x07|\x1b\\|\x9c)?/g
const C1_CODES = /\x9b[0-?]*[ -/]*[@-~]/g
const SPACES = /[\s\x85\u2028\u2029]+/g
/** Control, invisible and direction characters, and halves of a pair. */
const UNSEEN = /[\p{Cc}\p{Cf}\p{Co}\p{Cs}]/gu

/** [text] on one line: no escape, control or invisible character, every secret the server can tell masked ([known]: exact ones), cut to [max]. */
export function plainWords(text: string, o: { max?: number; known?: readonly string[] } = {}): string {
  const max = o.max ?? WORDS_MAX
  const isLong = text.length > LOOKED_AT
  let t = stripColour(text.slice(0, LOOKED_AT).replace(ESCAPE_STRING, '').replace(C1_CODES, ''))
  // Invisible characters go first, so none can split a secret; the line ends stay for the masking, which reads them.
  t = t.replace(/\r\n?|[\v\f\x85\u2028\u2029]/g, '\n').replace(UNSEEN, (c) => (c === '\n' || c === '\t' ? c : ''))
  for (const k of o.known ?? []) if (k.length >= 8) t = t.split(k).join(MASK)
  t = maskText(maskCommandLine(t)).replace(SPACES, ' ').trim()
  const chars = [...t]
  return chars.length > max || isLong ? `${chars.slice(0, max - 1).join('')}…` : t
}

/**
 * One step. [key]: its own for good, the same after the server restarts. [step]: `asked` (a message to it), `says`, `tool` (a call),
 * `failed` (that call failed), `problem` (an error or a warning of Claude Code's). [helper]: the helper that did it.
 */
export type Step = { key: string; step: 'asked' | 'says' | 'tool' | 'failed' | 'problem'; time: number; content: string; tool?: string; helper?: string }

type Followed = { at: number; st: ReadState; seen: Set<string>; said: Map<string, string>; count: number }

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
      if (!f) this.#followed.set(file, (f = { at: 0, st: freshReadState(HELPER_FILE.test(file)), seen: new Set(), said: new Map(), count: 0 }))
      const size = Math.min(fstatSync(fd).size, this.#o.upTo?.(file) ?? Infinity)
      if (size <= f.at) return
      const data = readAt(fd, f.at, Math.min(size - f.at, LINE_MAX + 1))
      const { lines, rest } = splitCapped(data)
      f.at += data.length - rest.length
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
  }

  #take(file: string, f: Followed, ev: Ev): void {
    const before = f.said.get(ev.id)
    const add = (step: Step['step'], content: string, tool?: string): void => this.#add(file, f, { step, content, tool, time: ev.ts })
    switch (ev.kind) {
      case 'user':
      case 'assistant': {
        if (before === ev.text || ev.text.trim() === '') return
        f.said.set(ev.id, ev.text)
        add(ev.kind === 'user' ? 'asked' : 'says', before !== undefined && ev.text.startsWith(before) ? ev.text.slice(before.length) : ev.text)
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

  #add(file: string, f: Followed, s: { step: Step['step']; content: string; tool?: string; time: number }): void {
    if (this.steps.length > STEPS_MAX) return
    const now = Date.now()
    const helper = HELPER_FILE.exec(file)?.[1]
    const time = Number.isFinite(s.time) && s.time >= this.#o.since && s.time <= now ? s.time : now
    if (this.steps.length === STEPS_MAX) {
      this.steps.push({ key: 'no-more', step: 'problem', time, content: `It has done more than ${STEPS_MAX} things: no more of them are shown here. It goes on until it ends or is stopped.` })
      return
    }
    this.steps.push({
      key: `${file.slice(file.indexOf('/') + 1)}:${f.count++}`, step: s.step, time, content: plainWords(s.content, { known: this.#o.known }),
      ...(s.tool === undefined ? {} : { tool: plainWords(s.tool, { max: 80, known: this.#o.known }) }),
      ...(helper === undefined ? {} : { helper }),
    })
  }
}
