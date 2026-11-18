// Reading Claude Code's own `/status` screen (its Status tab): the rows as label and value, and the
// "System diagnostics" list. Only the screen's words are read here; what they mean is view.ts's.
//
// Measured on 2.1.326 and 2.1.327 (test/fixtures/status-screens): the tab line `Settings  Status  Config
// Usage  Stats`, then rows `Label:  value` with the values in one column and a long value carried on
// below in that column, then `System diagnostics` and one `⚠ text` per item, a long item carried on
// under its words. The tab ends at `←/→ to switch · Esc to close` (2.1.327) or `Esc to cancel` (2.1.326).
// The diagnostics come a moment after the rows, so a screen with no list may still be loading. A tab
// taller than the terminal has no closing line on the screen: it's read as far as it goes.

export type StatusRow = { label: string; value: string }

export type StatusScreen = {
  /** The Status tab is on the screen, its rows and its closing line. */
  ok: boolean
  rows: StatusRow[]
  /** Each `⚠` item under "System diagnostics", its carried-on lines joined; empty when there's none. */
  diagnostics: string[]
  /** "System diagnostics" is on the screen. */
  diagnosticsShown: boolean
  /** The tab's closing line isn't on the screen: it ran past the foot, and what's below wasn't seen. */
  cut: boolean
}

const TABS = /^\s*Settings\s+Status\s+Config\s+Usage\b/
const CLOSING = /(?:←\/→ to switch · )?Esc to (?:close|cancel)\s*$/
const ROW = /^(\s{1,6})([^\s:⚠][^:]{0,60}?):(\s+)(\S.*)$/
const DIAGNOSTICS = /^\s{1,6}System diagnostics\s*$/
const ITEM = /^(\s{1,8})⚠\s+(.*)$/

const NOTHING: StatusScreen = { ok: false, rows: [], diagnostics: [], diagnosticsShown: false, cut: false }

/** The Status tab of `/status` as [text] shows it, or `ok: false` when it isn't there (yet). */
export function readStatusScreen(text: string): StatusScreen {
  const lines = text.replace(/\r/g, '').split('\n').map((l) => l.replace(/\s+$/, ''))
  let top = -1
  for (let i = lines.length - 1; i >= 0; i--) {
    if (TABS.test(lines[i]!)) {
      top = i
      break
    }
  }
  if (top < 0) return NOTHING
  let end = -1
  for (let i = top + 1; i < lines.length; i++) {
    if (CLOSING.test(lines[i]!)) {
      end = i
      break
    }
  }
  // A tab taller than the screen runs off its foot: what's there is read, and said to be cut.
  const cut = end < 0
  if (cut) end = lines.length

  const rows: StatusRow[] = []
  const diagnostics: string[] = []
  let diagnosticsShown = false
  let valueAt = -1
  let inList = false
  let itemAt = -1
  // Where Claude Code wraps: a line that reaches it was cut inside a word (a path, an id), so the next goes on
  // with no space; one that stops short was wrapped between words.
  const body = lines.slice(top + 1, end)
  const edge = Math.max(0, ...body.map((l) => l.length))
  let previous = ''
  for (const line of body) {
    if (line.trim() === '') continue
    const before = previous
    previous = line
    const glue = before.length >= edge ? '' : ' '
    if (!inList && DIAGNOSTICS.test(line)) {
      inList = true
      diagnosticsShown = true
      continue
    }
    if (inList) {
      const item = ITEM.exec(line)
      if (item) {
        diagnostics.push(item[2]!.trim())
        itemAt = item[1]!.length
      } else if (diagnostics.length > 0 && indentOf(line) > itemAt) {
        diagnostics[diagnostics.length - 1] += glue + line.trim()
      }
      continue
    }
    const row = ROW.exec(line)
    const indent = indentOf(line)
    // A line that starts in the values' column carries the row above on.
    if (rows.length > 0 && valueAt > 0 && indent >= valueAt) {
      rows[rows.length - 1]!.value += glue + line.trim()
      continue
    }
    if (row) {
      valueAt = row[1]!.length + row[2]!.length + 1 + row[3]!.length
      rows.push({ label: row[2]!.trim(), value: row[4]!.trim() })
    }
  }
  if (rows.length === 0) return NOTHING
  return { ok: true, rows, diagnostics, diagnosticsShown, cut }
}

function indentOf(line: string): number {
  return line.length - line.trimStart().length
}

/** The row called [label], or null. */
export function rowValue(screen: StatusScreen, label: string): string | null {
  return screen.rows.find((r) => r.label === label)?.value ?? null
}
