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
export type Menu = Omit<Checklist, 'permission'> & { permission: Permission | null }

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
