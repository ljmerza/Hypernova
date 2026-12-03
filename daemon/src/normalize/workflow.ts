// Reading a Workflow call's script: its name and its phases.
import type { PipelineStage } from './contract.ts'
import { isObj } from './text.ts'

/** A string literal starting at `i` (a quote): its value and the index after it, or null. */
export function literalAt(s: string, i: number): { value: string; end: number } | null {
  const q = s[i]
  if (q !== "'" && q !== '"' && q !== '`') return null
  let v = ''
  let k = i + 1
  while (k < s.length) {
    const c = s[k]
    if (c === '\\') {
      if (k + 1 >= s.length) return null
      v += s[k + 1]
      k += 2
    } else if (c === q) {
      return { value: v, end: k + 1 }
    } else {
      v += c
      k++
    }
  }
  return null
}

/** Each `word` key in `s` from `from` on: where the key starts and where its value starts. */
function* keys(s: string, word: string, from = 0, to = s.length): Generator<{ at: number; value: number }> {
  const re = new RegExp(`(?<![A-Za-z0-9_$])${word}\\s*:\\s*`, 'g')
  re.lastIndex = from
  for (;;) {
    const m = re.exec(s)
    if (!m || m.index >= to) return
    yield { at: m.index, value: m.index + m[0].length }
  }
}

function keyLiteral(s: string, word: string, from = 0, to = s.length): string | null {
  for (const k of keys(s, word, from, to)) {
    const lit = literalAt(s, k.value)
    return lit && lit.end <= to ? lit.value : null
  }
  return null
}

export function nameOfWorkflow(input: Record<string, unknown>): string {
  if (!isObj(input)) return 'workflow'
  if (typeof input.script === 'string') {
    const v = keyLiteral(input.script.slice(0, 8000), 'name')
    if (v !== null && v.trim() !== '') return v.trim().slice(0, 80)
  }
  if (typeof input.name === 'string' && input.name.trim() !== '') return input.name.trim()
  if (typeof input.scriptPath === 'string' && input.scriptPath !== '') {
    const p = input.scriptPath
    const base = p.slice(p.lastIndexOf('/') + 1)
    const dot = base.lastIndexOf('.')
    return dot >= 0 && dot < base.length - 1 ? base.slice(0, dot) : base
  }
  return 'workflow'
}

/** The index after the `]` matching the `[` at `open`, skipping string literals; -1 when none. */
function matchingBracket(s: string, open: number): number {
  let depth = 0
  let k = open
  while (k < s.length) {
    const c = s[k]
    if (c === "'" || c === '"' || c === '`') {
      const lit = literalAt(s, k)
      if (!lit) return -1
      k = lit.end
      continue
    }
    if (c === '[') depth++
    else if (c === ']') {
      depth--
      if (depth === 0) return k
    }
    k++
  }
  return -1
}

/** The first `}` at or after `from` that isn't inside a string literal, or `to`. */
function objectEnd(s: string, from: number, to: number): number {
  let k = from
  while (k < to) {
    const c = s[k]
    if (c === "'" || c === '"' || c === '`') {
      const lit = literalAt(s, k)
      if (!lit || lit.end > to) return to
      k = lit.end
      continue
    }
    if (c === '}') return k
    k++
  }
  return to
}

export function phasesOfWorkflow(script: unknown): PipelineStage[] {
  if (typeof script !== 'string') return []
  const s = script.slice(0, 20000)
  let bodyStart = -1
  let bodyEnd = -1
  for (const k of keys(s, 'phases')) {
    if (s[k.value] !== '[') continue
    const close = matchingBracket(s, k.value)
    if (close < 0) return []
    bodyStart = k.value + 1
    bodyEnd = close
    break
  }
  if (bodyStart < 0) return []
  const out: PipelineStage[] = []
  for (const k of keys(s, 'title', bodyStart, bodyEnd)) {
    if (out.length >= 20) break
    const lit = literalAt(s, k.value)
    if (!lit || lit.end > bodyEnd) continue
    const title = lit.value.trim()
    if (title === '') continue
    const brace = s.lastIndexOf('{', k.at)
    const from = brace >= bodyStart ? brace : bodyStart
    const to = objectEnd(s, lit.end, bodyEnd)
    const d = keyLiteral(s, 'detail', from, to)
    const detail = d === null || d.trim() === '' ? null : d.trim().slice(0, 200)
    out.push({ title: title.slice(0, 60), detail })
  }
  return out
}
