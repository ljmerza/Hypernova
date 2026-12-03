// Claude Code's checklists on a shared terminal's screen (docs/PROTOCOL.md, "Session", `menu`): a menu whose
// rows carry a tick box, "[✔] name" or "[ ] name", with a submit item of its own under them. Two in Claude
// Code 2.1.321, read off its real screens (test/fixtures/checklist-screens):
//
//     3 new MCP servers found in this project          Which checks should run before release?
//     Select any you wish to enable.
//   ❯ [✔] alpha                                      ❯ 1. [✔] Unit tests
//     [✔] bravo                                               The fast ones
//     [ ] charlie                                       2. [ ] Type something
//        Enable selected                                   Submit            ("Next" before the last question)
//   Space to select · Esc to reject all              ────────────────
//                                                       3. Chat about this
//
// Enter or Space on a row ticks or unticks it, Enter on the submit item submits, ↑ from the first row goes to
// the last row, never to the submit item. The submit item sits left of the rows' words, so the screen
// reader in termkeep/ (kept as it came) reads it as the last row's subtitle, and with the cursor on it
// reads no menu at all. This reads the rows, their ticks and the submit item; the rest (title, body,
// footer, the question form's tabs) is still termkeep's reading.
import { createHash } from 'node:crypto'
import { locateBox, readMenu, type Dialog } from '../termkeep/screen.ts'

/** An option; [checked] only on a checklist's row: whether its box is ticked on the screen. */
export type CheckOption = { label: string; detail: string | null; current: boolean; checked?: boolean }
/** A menu with its checklist read: [submit] is the option that submits it, null on any other menu. */
export type Checklist = Omit<Dialog, 'options'> & { options: CheckOption[]; submit: number | null }

const CURSOR_LINE = /^(\s*)❯ +\S/
const CURSOR_GLYPHS = '❯›↑↓ '
const CHECKBOX_LINE = /^(\d+[.)] +)?\[([ ✔✓])\](?: (.*))?$/
const NUMBERED = /^(\d+)[.)] +(.*)$/
const DIVIDER = /^\s*─{8}/
const MORE_LINE = /^(?:…\s*\+\d+|[↓↑]?\s*\d+ more\b)/

type Shape = { mark: string; at: number; text: string }
type ChecklistLine = { line: number; text: string; labelAt: number; checked?: boolean; submit?: true; conts: string[] }

/** Claude Code's checklist on [lines], or null when they show none (a single pick, or no menu). */
export function readChecklist(lines: string[], explain?: (paragraphs: string[]) => unknown): Checklist | null {
  if (!Array.isArray(lines)) return null
  const L = lines.map((l) => (typeof l === 'string' ? l : ''))
  if (locateBox(L)) return null
  let c = -1
  let m = 0
  for (let i = L.length - 1; i >= 0; i--) {
    const x = CURSOR_LINE.exec(L[i]!)
    if (x) {
      c = i
      m = x[1]!.length
      break
    }
  }
  if (c < 0) return null

  // A line of the menu: the cursor's margin blank, a mark (or a space) at it, words after.
  const shape = (line: string): Shape | null => {
    if (line.length <= m + 1 || line.slice(0, m).trim() !== '' || !CURSOR_GLYPHS.includes(line[m]!)) return null
    const rest = line.slice(m + 1)
    const lead = /^ */.exec(rest)![0].length
    if (lead === rest.length) return null
    return { mark: line[m]!, at: m + 1 + lead, text: rest.slice(lead).trimEnd() }
  }
  // The menu's lines around the cursor; a numbered row after a rule (AskUserQuestion's "Chat about this") too.
  let a = c
  while (a > 0 && shape(L[a - 1]!)) a--
  let z = c
  for (;;) {
    if (z + 1 < L.length && shape(L[z + 1]!)) {
      z++
      continue
    }
    let j = z + 1
    while (j < z + 3 && j < L.length && (L[j]!.trim() === '' || DIVIDER.test(L[j]!))) j++
    const next = j > z + 1 && j < L.length ? shape(L[j]!) : null
    if (next && NUMBERED.test(next.text)) {
      z = j
      continue
    }
    break
  }

  // The rows: the first box sets the column options start at.
  let t = -1
  for (let k = a; k <= z && t < 0; k++) {
    const s = shape(L[k]!)
    if (s && CHECKBOX_LINE.test(s.text)) t = s.at
  }
  if (t < 0) return null
  const entries: ChecklistLine[] = []
  let more = false
  let submit: number | null = null
  for (let k = a; k <= z; k++) {
    const s = shape(L[k]!)
    if (!s) continue
    if (s.mark === '↑' || s.mark === '↓') more = true
    if (MORE_LINE.test(s.text)) {
      more = true
      continue
    }
    const prev = entries[entries.length - 1]
    if (s.at === t) {
      const box = CHECKBOX_LINE.exec(s.text)
      const n = box ? null : NUMBERED.exec(s.text)
      const text = box ? (box[3] ?? '') : n ? n[2]! : s.text
      entries.push({ line: k, text, labelAt: t + s.text.length - text.length, conts: [], ...(box ? { checked: box[2] !== ' ' } : {}) })
    } else if (s.at > t && prev) {
      // Left of the rows' words, right after a row with a box: the submit item. Under the words: a subtitle.
      if (submit === null && prev.checked !== undefined && s.at < prev.labelAt) {
        submit = entries.length
        entries.push({ line: k, text: s.text, labelAt: s.at, conts: [], submit: true })
      } else prev.conts.push(s.text.trim())
    }
  }
  const boxes = entries.filter((e) => e.checked !== undefined).length
  const cursor = entries.findIndex((e) => e.line === c)
  if (cursor < 0 || !(boxes >= 2 || (boxes >= 1 && submit !== null))) return null

  // Title, body, footer and tabs as termkeep reads them, with the cursor put on a row it can read.
  const seen = [...L]
  if (entries[cursor]!.submit) {
    const row = entries.find((e) => e.checked !== undefined)!
    const at = (line: string, ch: string) => line.slice(0, m) + ch + line.slice(m + 1)
    seen[c] = at(seen[c]!, ' ')
    seen[row.line] = at(seen[row.line]!, '❯')
  }
  const base = readMenu(seen, explain)
  if (!base || base.permission) return null

  const options: CheckOption[] = entries.map((e) => {
    const parts = e.text.trim().split(/\s{2,}/).filter((p) => p !== '')
    const detail = [...parts.slice(1), ...e.conts]
    return { label: parts[0] ?? '', detail: detail.length > 0 ? detail.join(' ') : null, current: false, ...(e.checked !== undefined ? { checked: e.checked } : {}) }
  })
  // A tick doesn't change which menu it is: the id is the title and the rows' words, as termkeep's is.
  const id = createHash('sha1')
    .update(JSON.stringify([base.title, options.map((o) => o.label)]))
    .digest('hex')
    .slice(0, 12)
  return { ...base, id, options, cursor, more: more || base.more, submit }
}
