// Reading Claude Code's limit notices off its screen (Part B / A3).
import type { ScreenReaders } from './contract.ts'

const ARMED = [
  'continuing automatically',
  'Usage limit reached · continuing automatically',
  'Usage limit reached again · continuing automatically',
  'Claude Code will continue automatically',
]
const ENDED = [
  'Automatic continue cancelled',
  'Automatic continue was turned off',
  'Automatic continue stopped',
  'Automatic continue did not run',
  'Usage limit reset',
  'Usage limit available again',
  'Usage limit has reset',
]

function escape(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}
function starter(phrases: string[]): RegExp {
  return new RegExp('^(?:' + phrases.map(escape).join('|') + ')(?![\\p{L}\\p{N}_])', 'iu')
}
const ARMED_RE = starter(ARMED)
const ENDED_RE = starter(ENDED)

/** Strip leading non-letters (bullets, ⎿), then trim. */
export function cleanLine(line: string): string {
  return line.replace(/^[^\p{L}]+/u, '').trim()
}

/** The time phrase of an armed line, or null. */
export function armedTime(line: string): string | null {
  const m = /automatically(?![\p{L}\p{N}_])/iu.exec(line)
  if (!m) return null
  let rest = line.slice(m.index + m[0].length)
  const at = /^ at(?![\p{L}\p{N}_])/iu.exec(rest)
  if (at) rest = rest.slice(at[0].length)
  const cut = /( · |\.(?=\s|$))/u.exec(rest)
  if (cut) rest = rest.slice(0, cut.index)
  rest = rest.trim()
  return rest === '' ? null : rest
}

export function isArmedLine(line: string): boolean {
  return ARMED_RE.test(cleanLine(line))
}
export function isEndedLine(line: string): boolean {
  return ENDED_RE.test(cleanLine(line))
}

export function readLimitLines(lines: string[], readers: ScreenReaders): { armed: boolean; time: string | null; count: number } {
  const box = readers.findBox(lines)
  const scan = box ? lines.slice(0, box.top) : lines
  let armed = false
  let time: string | null = null
  let count = 0
  for (const raw of scan) {
    const line = cleanLine(raw)
    if (ARMED_RE.test(line)) {
      armed = true
      count += 1
      time = armedTime(line)
    } else if (ENDED_RE.test(line)) {
      armed = false
      time = null
    }
  }
  return { armed, time, count }
}
