// Claude Code's "Switch model?" dialog on a shared terminal's screen (docs/PROTOCOL.md, "A session's model"). Claude
// Code 2.1.321 shows it after `/model <name>` while the conversation's prompt cache may still be warm (a reply within
// the cache's lifetime, output since the last time the owner agreed, another model than the last reply's), and when a
// PreModelSwitch hook asks; "1. Yes, switch to …" switches, "2. No, go back" (or Esc) keeps the model it had. It draws
// no footer and no light rule above it, so the menu reader (termkeep/screen.ts) doesn't read it as a menu.
import { menusQuiet, pressKeys, termScreen, typeInto, type Typed } from './terms.ts'

/** The dialog as read: its title, Claude Code's own warning (one entry per paragraph, wrapped lines joined), its options and which the cursor is on. */
export type SwitchDialog = { title: string; warning: string[]; options: string[]; cursor: number }

const TITLE = /^\s*Switch model\?\s*$/
const OPTION = /^\s*(❯\s*)?(\d+)\.\s+(\S.*?)\s*$/
const RULE = /^\s*─{8}/

/** The "Switch model?" dialog at the bottom of a screen of plain lines, or null when it isn't showing. */
export function switchDialogOf(lines: string[]): SwitchDialog | null {
  if (!Array.isArray(lines)) return null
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
  if (L.slice(t + 1).some((l) => RULE.test(l))) return null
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
 * What typing a `/model` came to ([typeModel]): not typed (`typed.ok` false, the holder's reason); typed with no
 * dialog (`asked` null); or the dialog showed and was [answered] Yes or No, or went before it was answered (null,
 * someone at the computer was quicker), or stayed up after the answer ([stuck]).
 */
export type ModelTyped = { typed: Typed; asked: SwitchDialog | null; answered?: 'yes' | 'no' | null; stuck?: boolean }

/** How long the screen is watched for the dialog after `/model` went in, at most (it shows within a frame or two). */
const WATCH_MS = 1500
/** How long the dialog has to close once answered. */
const CLOSE_MS = 3000
const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms))
const linesOf = async (tid: string): Promise<string[]> => (await termScreen(tid))?.text.split('\n') ?? []
const MODEL_LINE = /^\s*❯\s*\/model\b/
const modelLines = (L: string[]) => L.filter((l) => MODEL_LINE.test(l)).length
/** Claude Code has answered the `/model` typed after [before] of them were on the screen: its ⎿ line under the newest. */
function settled(L: string[], before: number): boolean {
  if (modelLines(L) <= before) return false
  let at = -1
  for (let i = L.length - 1; i >= 0 && at < 0; i--) if (MODEL_LINE.test(L[i]!)) at = i
  return L.slice(at + 1).some((l) => /^\s*⎿/.test(l))
}

/**
 * Type [command] (`/model <value>`) into shared terminal [tid] and watch its screen for Claude Code's "Switch model?":
 * answered at once, "No, go back" unless [confirm], so the terminal is never left waiting on it, then read again until
 * it has closed. The daemon's menu watch leaves the terminal alone meanwhile (it would put the dialog on the session).
 */
export async function typeModel(tid: string, command: string, confirm: boolean): Promise<ModelTyped> {
  menusQuiet.add(tid)
  try {
    const before = modelLines(await linesOf(tid))
    const typed = await typeInto(tid, command)
    if (!typed.ok) return { typed, asked: null }
    let asked: SwitchDialog | null = null
    for (const t0 = Date.now(); Date.now() - t0 < WATCH_MS; await sleep(100)) {
      const L = await linesOf(tid)
      asked = switchDialogOf(L)
      if (asked || settled(L, before)) break
    }
    if (!asked) return { typed, asked: null }
    const answered = await answer(tid, asked, confirm)
    if (!answered) return { typed, asked, answered: null }
    for (const t0 = Date.now(); Date.now() - t0 < CLOSE_MS; await sleep(100)) {
      if (!switchDialogOf(await linesOf(tid))) return { typed, asked, answered }
    }
    return { typed, asked, answered, stuck: true }
  } finally {
    menusQuiet.delete(tid)
  }
}

/**
 * Answer the dialog [d] as a person would: arrows to "Yes, switch to …" ([yes]) or "No, go back", checking where the
 * cursor landed, then Enter. What it answered: null when the dialog went first. A cursor that won't get there gets
 * Esc, the dialog's own cancel, which is No either way: never a dialog left up.
 */
async function answer(tid: string, d: SwitchDialog, yes: boolean): Promise<'yes' | 'no' | null> {
  const want = yes ? 0 : d.options.findIndex((o) => /^no\b/i.test(o))
  let now = d
  for (let step = 0; step < 4 && now.cursor !== want; step++) {
    for (let k = Math.abs(want - now.cursor); k > 0; k--) {
      pressKeys(tid, want > now.cursor ? '\x1b[B' : '\x1b[A')
      await sleep(35)
    }
    await sleep(150)
    const again = switchDialogOf(await linesOf(tid))
    if (!again) return null
    now = again
  }
  if (now.cursor === want) {
    pressKeys(tid, '\r')
    return yes ? 'yes' : 'no'
  }
  pressKeys(tid, '\x1b')
  return 'no'
}
