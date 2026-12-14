// Shared terminals (docs/PROTOCOL.md, "Shared terminals"), under the names the rest of the daemon
// uses for them. The keeper, its wire format and the screen reader are termkeep/, written from a
// description and kept as they came; this file only connects them.
export {
  FRAME_BYTES as DATA,
  FRAME_JSON as MSG,
  FrameReader as Frames,
  packFrame as frame,
  packJson as msg,
  termsDir as TERMS,
  socketPathOf as sockPath,
  metaPathOf as metaPath,
  codexBridgePathOf as codexProxyPath,
  freshKeeperId as newTermId,
  startKeeper as spawnHolder,
  agentEnv as sessionEnv,
  codexTuiArgsFor as codexTuiArgs,
  agentBusy as registryBusy,
  type PeerKind as Role,
  type TtyApp as TerminalApp,
  type KeeperSpec as HolderSpec,
  type KeeperMeta as TermMeta,
  type KeeperState as TermState,
} from './termkeep/wire.ts'
export {
  locateBox as boxLines,
  boxWords as boxText,
  typedFromRow as typedOf,
  splitForTyping as pasteParts,
  looksBusy as isWorking,
  readSpinner as spinnerOf,
  readMode as modeOf,
  signingIn as loginScreen,
  type DialogChoice as MenuOption,
  type Steps,
} from './termkeep/screen.ts'
import { readMenu, type Dialog as ReadMenu } from './termkeep/screen.ts'
import { readChecklist, type Checklist } from './term/checklist.ts'
import { AUTO_CHECK_CARET, AUTO_CHECK_REF, readAutoCheck, type AutoCheckPage } from './term/auto-check.ts'
import { whyFromDialog, type Why } from './why.ts'

/** A permission dialog as a session's `dialog.permission` carries it, under the wire's names. */
export type Permission = { function: string | null; invocation: string | null; inquiry: string; because: Why | null }
/** A menu's option on the wire; `ticked` only on a checklist's rows. */
export type MenuChoice = { caption: string; subline: string | null; selected: boolean; ticked?: boolean }
/**
 * A menu or dialog as a session's `dialog` carries it, under the wire's names (the Session.menu rows); the screen
 * reader (termkeep/screen.ts, term/checklist.ts) keeps its own. [appearTime]: when this showing of it came up on the
 * session (terms.ts, watchMenus), the same while it stays; absent from a menu just read off a screen. A
 * notification's answer names it, so one from an earlier showing of the same words is refused
 * (docs/PROTOCOL.md, the session's dialog route).
 */
export type Dialog = {
  ref: string
  heading: string | null
  mainText: string[]
  alternatives: MenuChoice[]
  caret: number
  beyondShown: boolean
  backOut: boolean
  /** The footer's second way to pick, by key (the Session.menu.alt rows): what pressing Enter would do, the key, its words. */
  alternate: { submitKey: string; field: string; caption: string } | null
  permission: Permission | null
  pages: { captions: string[]; repliedTo: boolean[] } | null
  submit: number | null
  appearTime?: number
}

/** A menu as the screen reader gives it, under the wire's names. */
function wireMenu(m: Checklist | ReadMenu, submit: number | null): Dialog {
  const p = m.permission
  return {
    ref: m.id,
    heading: m.title,
    mainText: m.body,
    alternatives: m.options.map((o) => ({ caption: o.label, subline: o.detail, selected: o.current, ...('checked' in o && o.checked !== undefined ? { ticked: o.checked } : {}) })),
    caret: m.cursor,
    beyondShown: m.more,
    backOut: m.cancel,
    alternate: m.alt ? { submitKey: m.alt.enter, field: m.alt.key, caption: m.alt.label } : null,
    permission: p ? { function: p.tool, invocation: p.command, inquiry: p.question, because: (p.why as Why | null) ?? null } : null,
    pages: m.steps ? { captions: m.steps.labels, repliedTo: m.steps.answered } : null,
    submit,
  }
}

/** Auto mode's page without its safety check (term/auto-check.ts) as a menu of two answers. */
const autoCheckMenu = (page: AutoCheckPage): Dialog => ({
  ref: AUTO_CHECK_REF,
  heading: page.heading,
  mainText: page.text,
  alternatives: page.labels.map((caption) => ({ caption, subline: null, selected: false })),
  caret: AUTO_CHECK_CARET,
  beyondShown: false,
  // Esc is what "Stop this turn" presses: no second button for it.
  backOut: false,
  alternate: null,
  permission: null,
  pages: null,
  submit: null,
})

/** A rule with a session's name at its end ("──── my job ─"): Claude Code draws it for a named session. */
const NAME_RULE = /^ *─{8,} +\S(?:.*\S)? +─+$/

/**
 * [lines] without the name's rule when it's the screen's last line with words. A named session (every
 * `claude agents` job) draws it under a dialog, and the screen reader takes a rule under a menu with no
 * footer (AskUserQuestion's "Review your answers") for the prompt box's, and reads no menu (owner, 2026-12-07).
 */
function withoutNameRule(lines: string[]): string[] {
  let last = lines.length - 1
  while (last >= 0 && (typeof lines[last] !== 'string' || lines[last]!.trim() === '')) last--
  if (last < 0 || !NAME_RULE.test(lines[last]!.trimEnd())) return lines
  const out = [...lines]
  out[last] = ''
  return out
}

/**
 * A menu or dialog on a screen of plain lines; a permission dialog's reason read with why.ts. A checklist
 * (term/checklist.ts) has its rows' ticks and its submit item; any other menu has `submit: null`.
 */
export const dialogOf = (shown: string[]): Dialog | null => {
  if (!Array.isArray(shown)) return null
  const lines = withoutNameRule(shown)
  const explain = (p: string[]) => whyFromDialog(p)
  const checklist = readChecklist(lines, explain)
  if (checklist) return wireMenu(checklist, checklist.submit)
  const menu = readMenu(lines, explain)
  if (menu) return wireMenu(menu, null)
  const page = readAutoCheck(lines)
  return page ? autoCheckMenu(page) : null
}
