// Claude Code's "Switch model?" and "Change effort level?" dialogs on a shared terminal's screen (docs/PROTOCOL.md, "A
// session's model" and "A session's effort"): one dialog of Claude Code's, drawn for either. Claude Code 2.1.321 shows
// it after `/model <name>` or `/effort <level>` while the conversation's prompt cache may still be warm (a reply within
// the cache's lifetime, output since the last time the owner agreed, a change the next request would see), and for a
// model when a PreModelSwitch hook asks. The effort's shows only on a model whose effort isn't per turn (measured: Opus
// 4.6 and Sonnet 4.6 ask, Opus, Sonnet and Haiku 5.5 don't). "1. Yes, switch to …" changes it, "2. No, go back" (or Esc)
// keeps what it had. It draws no footer and no light rule above it, so the menu reader (termkeep/screen.ts) doesn't read
// it as a menu.
import { drawnForTyping, menusQuiet, pushKeys, ttyScreen, enterText, type Typed } from './terms.ts'

/** The dialog as read: its title, Claude Code's own warning (one entry per paragraph, wrapped lines joined), its options and which the cursor is on. */
export type SwitchDialog = { title: string; warning: string[]; options: string[]; cursor: number }

/** What's being changed, which picks the dialog's title and the command typed for it. */
export type AskKind = 'model' | 'effort'

const ASKS: Record<AskKind, { title: RegExp; typed: RegExp }> = {
  model: { title: /^\s*Switch model\?\s*$/, typed: /^\s*❯\s*\/model\b/ },
  effort: { title: /^\s*Change effort level\?\s*$/, typed: /^\s*❯\s*\/effort\b/ },
}
const OPTION = /^\s*(❯\s*)?(\d+)\.\s+(\S.*?)\s*$/
const DIVIDER = /^\s*─{8}/

/** [kind]'s dialog ("Switch model?" or "Change effort level?") at the bottom of a screen of plain lines, or null when it isn't showing. */
export function switchDialogOf(lines: string[], kind: AskKind = 'model'): SwitchDialog | null {
  if (!Array.isArray(lines)) return null
  const TITLE = ASKS[kind].title
  const L = lines.map((l) => (typeof l === 'string' ? l : ''))
  let t = -1
  for (let i = L.length - 1; i >= 0; i--) {
    if (TITLE.test(L[i]!)) {
      t = i
      break
    }
  }
  if (t < 0) return null
  // An input box under it: it's old text above the box, not a dialog that's up.
  if (L.slice(t + 1).some((l) => DIVIDER.test(l))) return null
  let o = -1
  for (let i = t + 1; i < L.length; i++) {
    const m = OPTION.exec(L[i]!)
    if (m && m[2] === '1') {
      o = i
      break
    }
  }
  if (o < 0) return null
  // Paragraphs, blank lines between them; a wrapped line goes on its paragraph.
  const warning: string[] = []
  let para: string[] = []
  const flush = () => {
    if (para.length) warning.push(para.join(' '))
    para = []
  }
  for (const l of L.slice(t + 1, o)) {
    if (!l.trim()) flush()
    else para.push(l.trim().replace(/\s{2,}/g, ' '))
  }
  flush()
  // The options in order; an indented line under one is the rest of its label.
  const options: string[] = []
  let cursor = -1
  for (let i = o; i < L.length; i++) {
    const l = L[i]!
    const m = OPTION.exec(l)
    if (m && Number(m[2]) === options.length + 1) {
      if (m[1]) cursor = options.length
      options.push(m[3]!)
    } else if (l.trim() && options.length) options[options.length - 1] += ' ' + l.trim()
  }
  if (options.length < 2 || cursor < 0 || !/^yes\b/i.test(options[0]!) || !options.some((x) => /^no\b/i.test(x))) return null
  return { title: L[t]!.trim(), warning, options, cursor }
}

/**
 * What typing a `/model` or an `/effort` came to ([typeAsking]): not typed (`typed.ok` false, the holder's reason);
 * typed with no dialog (`asked` null); or the dialog showed and was [answered] Yes or No, or went before it was answered
 * (null, someone at the computer was quicker), or stayed up after the answer ([stuck]).
 */
export type AskTyped = { typed: Typed; asked: SwitchDialog | null; answered?: 'yes' | 'no' | null; stuck?: boolean }

/** How long the screen is watched for the dialog after the command went in, at most (it shows within a frame or two). */
const WATCH_MS = 1500
/** How long the dialog has to close once answered. */
const CLOSE_MS = 3000
const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms))
const linesOf = async (tid: string): Promise<string[]> => (await ttyScreen(tid))?.text.split('\n') ?? []
const typedLines = (L: string[], typed: RegExp) => L.filter((l) => typed.test(l)).length
/** Claude Code has answered the command ([typed] finds its line) typed after [before] of them were on the screen: its ⎿ line under the newest. */
function settled(L: string[], typed: RegExp, before: number): boolean {
  if (typedLines(L, typed) <= before) return false
  let at = -1
  for (let i = L.length - 1; i >= 0 && at < 0; i--) if (typed.test(L[i]!)) at = i
  return L.slice(at + 1).some((l) => /^\s*⎿/.test(l))
}

/**
 * Type [command] (`/model <value>` or `/effort <level>`, as [kind] says) into shared terminal [tid] and watch its screen
 * for Claude Code's question about it ("Switch model?", "Change effort level?"): answered at once, "No, go back" unless
 * [confirm], so the terminal is never left waiting on it, then read again until it has closed. The daemon's menu watch
 * leaves the terminal alone meanwhile (it would put the dialog on the session).
 */
export async function typeAsking(tid: string, kind: AskKind, command: string, confirm: boolean): Promise<AskTyped> {
  const { typed: line } = ASKS[kind]
  const dialog = (L: string[]) => switchDialogOf(L, kind)
  menusQuiet.add(tid)
  try {
    // Counted on a screen drawn for this terminal's size, as what comes after it will be.
    await drawnForTyping(tid)
    const before = typedLines(await linesOf(tid), line)
    const typed = await enterText(tid, command)
    if (!typed.ok) return { typed, asked: null }
    let asked: SwitchDialog | null = null
    for (const t0 = Date.now(); Date.now() - t0 < WATCH_MS; await sleep(100)) {
      const L = await linesOf(tid)
      asked = dialog(L)
      if (asked || settled(L, line, before)) break
    }
    if (!asked) return { typed, asked: null }
    const answered = await answer(tid, asked, confirm, dialog)
    if (!answered) return { typed, asked, answered: null }
    for (const t0 = Date.now(); Date.now() - t0 < CLOSE_MS; await sleep(100)) {
      if (!dialog(await linesOf(tid))) return { typed, asked, answered }
    }
    return { typed, asked, answered, stuck: true }
  } finally {
    menusQuiet.delete(tid)
  }
}

/**
 * Answer the dialog [d] (read again with [dialog]) as a person would: arrows to "Yes, switch to …" ([yes]) or "No, go back", checking where the
 * cursor landed, then Enter. What it answered: null when the dialog went first. A cursor that won't get there gets
 * Esc, the dialog's own cancel, which is No either way: never a dialog left up.
 */
async function answer(tid: string, d: SwitchDialog, yes: boolean, dialog: (L: string[]) => SwitchDialog | null): Promise<'yes' | 'no' | null> {
  const want = yes ? 0 : d.options.findIndex((o) => /^no\b/i.test(o))
  let now = d
  for (let step = 0; step < 4 && now.cursor !== want; step++) {
    for (let k = Math.abs(want - now.cursor); k > 0; k--) {
      pushKeys(tid, want > now.cursor ? '\x1b[B' : '\x1b[A')
      await sleep(35)
    }
    await sleep(150)
    const again = dialog(await linesOf(tid))
    if (!again) return null
    now = again
  }
  if (now.cursor === want) {
    pushKeys(tid, '\r')
    return yes ? 'yes' : 'no'
  }
  pushKeys(tid, '\x1b')
  return 'no'
}
