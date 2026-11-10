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
  type Role,
  type TerminalApp,
  type KeeperSpec as HolderSpec,
  type KeeperMeta as TermMeta,
  type KeeperState as TermState,
} from './termkeep/wire.ts'
export {
  findBox as boxLines,
  boxWords as boxText,
  typedFromRow as typedOf,
  splitForTyping as pasteParts,
  looksBusy as isWorking,
  readSpinner as spinnerOf,
  readMode as modeOf,
  signingIn as loginScreen,
  type MenuOption,
  type Steps,
} from './termkeep/screen.ts'
import { readMenu, type Menu as ReadMenu, type Permission as ReadPermission } from './termkeep/screen.ts'
import { readChecklist, type Checklist } from './term/checklist.ts'
import { whyFromDialog, type Why } from './why.ts'

export type Permission = Omit<ReadPermission, 'why'> & { why: Why | null }
/**
 * [shownAt]: when this showing of it came up on the session (terms.ts, watchMenus), the same while
 * it stays; absent from a menu just read off a screen. A notification's answer names it, so one
 * from an earlier showing of the same words is refused (docs/PROTOCOL.md, POST /v1/sessions/{id}/menu).
 */
export type Menu = Omit<Checklist, 'permission'> & { permission: Permission | null; shownAt?: number }

/**
 * A menu or dialog on a screen of plain lines; a permission dialog's reason read with why.ts. A checklist
 * (term/checklist.ts) has its rows' ticks and its submit item; any other menu has `submit: null`.
 */
export const menuOf = (lines: string[]): Menu | null => {
  const explain = (p: string[]) => whyFromDialog(p)
  const checklist = readChecklist(lines, explain)
  if (checklist) return checklist as Menu
  const menu = readMenu(lines, explain)
  return menu ? ({ ...menu, submit: null } as Menu) : null
}
