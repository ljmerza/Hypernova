// Claude Code's page for auto mode without its safety check, on a shared terminal's screen (docs/PROTOCOL.md, the
// session's dialog route, "Auto mode's page"). In auto mode behind a provider or a gateway, the first call that needs the
// check can open it, and the turn waits there:
//
//   ────────────────────────────────────────────────
//     Auto mode can't check actions in this session
//
//     Auto mode's safety check runs on the server. Your requests go through openrouter.ai, and the check isn't …
//     …
//     enter to stay in auto mode · shift+tab to leave for accept edits mode and stop · esc to cancel
//
// It has no list of choices, only keys, so the menu reader finds nothing, and no hook fires: the phones heard nothing
// while the session waited. In a small window the page keeps its top and loses its last lines, the keys among them, so
// it's known by its first two paragraphs. Recorded on 2.1.346 (test/fixtures/auto-check-screens); the keys do the same
// where their line isn't drawn.
import { createHash } from 'node:crypto'
import { locateBox } from '../termkeep/screen.ts'

/** The two answers the phones get. Claude Code's third, accept edits, isn't offered: it runs `rm` and the like unasked. */
const STAY = 0
const STOP = 1
const LABELS = ['Stay, ask me each time', 'Stop this turn']

const RULE = /^ *[─▔]{8}/
const HEADING = /^Auto mode can.t check actions in this session$/
const SECOND = /^Auto mode.s safety check runs on\b/
/** Where the page turns to accept edits, which the phones aren't offered, and to settings on a computer. */
const REST = /^(?:Or you can leave for|To fix this,|enter to stay\b)/

/** The same on every showing, as a menu's is: `appearTime` tells two showings apart. */
export const AUTO_CHECK_REF: string = createHash('sha1').update(JSON.stringify(['auto-check', ...LABELS])).digest('hex').slice(0, 12)

export type AutoCheckPage = { heading: string; text: string[]; labels: string[] }

/** The page, when [lines] show it: its heading and what it says of the check, in its own words, and the two answers. */
export function readAutoCheck(lines: string[]): AutoCheckPage | null {
  if (locateBox(lines)) return null
  let top = lines.length - 1
  while (top >= 0 && !RULE.test(lines[top]!)) top--
  if (top < 0) return null
  const paragraphs: string[] = []
  let open = false
  for (const line of lines.slice(top + 1)) {
    const words = line.trim().replace(/\s{2,}/g, ' ')
    if (words === '') open = false
    else if (open) paragraphs[paragraphs.length - 1] += ' ' + words
    else {
      paragraphs.push(words)
      open = true
    }
  }
  if (!HEADING.test(paragraphs[0] ?? '') || !SECOND.test(paragraphs[1] ?? '')) return null
  const end = paragraphs.findIndex((p, i) => i > 0 && REST.test(p))
  return { heading: paragraphs[0]!, text: paragraphs.slice(1, end < 0 ? undefined : end), labels: [...LABELS] }
}

/**
 * A pick of [ref] as the keys that make it. The page's answers aren't rows to move between: staying is Enter, the
 * first, where the cursor is said to be; stopping is Esc. Any other menu's pick stays as it is.
 */
export function autoCheckPick<P extends { selection?: number; backOut?: boolean }>(ref: string, pick: P): P {
  if (ref !== AUTO_CHECK_REF || pick.backOut || pick.selection !== STOP) return pick
  const { selection: _row, ...rest } = pick
  return { ...rest, backOut: true } as P
}

export const AUTO_CHECK_CARET: number = STAY
