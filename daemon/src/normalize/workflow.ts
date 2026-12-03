// A Workflow call's script, read without running it: the workflow's name and its phases.
import type { PipelineStage } from './contract.ts'
import { isObj } from './text.ts'

const NAME_WINDOW = 8000
const WORKFLOW_TITLE_CHARS = 80
const PHASES_WINDOW = 20000
const PHASES_MAX = 20
const TITLE_MAX = 60
const DETAIL_MAX = 200
const QUOTES = new Set(["'", '"', '`'])

/** The string literal whose opening quote is at `i`: its value and the index after its closing quote. */
export function literalAt(s: string, i: number): { value: string; end: number } | null {
  const quote = s.charAt(i)
  if (!QUOTES.has(quote)) return null
  const parts: string[] = []
  for (let k = i + 1; k < s.length; k++) {
    const c = s.charAt(k)
    if (c === quote) return { value: parts.join(''), end: k + 1 }
    if (c === '\\') {
      k++
      if (k >= s.length) break
      parts.push(s.charAt(k))
    } else {
      parts.push(c)
    }
  }
  return null
}

/** Where the values of every `word` key start, for keys beginning in [lo, hi). */
function valueStarts(s: string, word: string, lo: number, hi: number): number[] {
  const pattern = new RegExp(`(?<![\\w$])${word}\\s*:\\s*`, 'y')
  const found: number[] = []
  for (let at = s.indexOf(word, lo); at >= 0 && at < hi; at = s.indexOf(word, at + 1)) {
    pattern.lastIndex = at
    const m = pattern.exec(s)
    if (m) found.push(at + m[0].length)
  }
  return found
}

/** The value of the first `word` key in [lo, hi) when it is a string literal closing by `hi`; else null. */
function firstKeyValue(s: string, word: string, lo: number, hi: number): string | null {
  const [start] = valueStarts(s, word, lo, hi)
  if (start === undefined) return null
  const lit = literalAt(s, start)
  return lit !== null && lit.end <= hi ? lit.value : null
}

/**
 * Walks `s` from `from` to `to`, stepping over string literals, and gives the index where `stop`
 * says so; `fail` when a literal doesn't close in time, `to` when the walk runs out.
 */
function walk(s: string, from: number, to: number, stop: (c: string, k: number) => boolean, fail: number): number {
  let k = from
  while (k < to) {
    const c = s.charAt(k)
    if (QUOTES.has(c)) {
      const lit = literalAt(s, k)
      if (lit === null || lit.end > to) return fail
      k = lit.end
    } else {
      if (stop(c, k)) return k
      k++
    }
  }
  return to
}

function fileStem(path: string): string {
  const file = path.slice(path.lastIndexOf('/') + 1)
  const dot = file.lastIndexOf('.')
  if (dot < 0 || dot === file.length - 1) return file
  return file.slice(0, dot)
}

export function nameOfWorkflow(input: Record<string, unknown>): string {
  if (!isObj(input)) return 'workflow'
  const { script, name, scriptPath } = input
  if (typeof script === 'string') {
    const head = script.slice(0, NAME_WINDOW)
    const fromScript = (firstKeyValue(head, 'name', 0, head.length) ?? '').trim()
    if (fromScript !== '') return fromScript.slice(0, WORKFLOW_TITLE_CHARS)
  }
  if (typeof name === 'string' && name.trim() !== '') return name.trim()
  if (typeof scriptPath === 'string' && scriptPath !== '') return fileStem(scriptPath)
  return 'workflow'
}

/** The `[ … ]` of the first `phases` key whose value is an array: [after `[`, at `]`], or null. */
function phasesBody(s: string): [number, number] | null {
  const open = valueStarts(s, 'phases', 0, s.length).find(v => s.charAt(v) === '[')
  if (open === undefined) return null
  let depth = 0
  const close = walk(s, open, s.length, c => {
    if (c === '[') depth++
    else if (c === ']') depth--
    return depth === 0
  }, -1)
  return close < 0 || close >= s.length ? null : [open + 1, close]
}

export function phasesOfWorkflow(script: unknown): PipelineStage[] {
  if (typeof script !== 'string') return []
  const s = script.slice(0, PHASES_WINDOW)
  const body = phasesBody(s)
  if (body === null) return []
  const [lo, hi] = body
  const phases: PipelineStage[] = []
  for (const start of valueStarts(s, 'title', lo, hi)) {
    if (phases.length === PHASES_MAX) break
    const lit = literalAt(s, start)
    if (lit === null || lit.end > hi) continue
    const title = lit.value.trim()
    if (title === '') continue
    const keyAt = s.lastIndexOf('title', start)
    const objStart = Math.max(s.lastIndexOf('{', keyAt), lo)
    const objEnd = walk(s, lit.end, hi, c => c === '}', hi)
    const detail = (firstKeyValue(s, 'detail', objStart, objEnd) ?? '').trim()
    phases.push({ title: title.slice(0, TITLE_MAX), detail: detail === '' ? null : detail.slice(0, DETAIL_MAX) })
  }
  return phases
}
