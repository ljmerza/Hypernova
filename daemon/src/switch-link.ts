// Switching agents (docs/PROTOCOL.md, "Switching agents"), connected to this daemon. codex/switchover.ts
// was written from a description; this file says where it reaches sessions and terminals.
import { readerFor, getChat, isLiveTty, listChats, pendingPermits, upsertChat } from './hub.ts'
import { createChat } from './runner.ts'
import { createSharedChat, moveTty, openCodexTty, startedTty, stopTty, ttyOf, swapCodexHolders, awaitTty } from './terms.ts'
import { addHop, hopsBefore, hopOf } from './switch-book.ts'
import { workspaceNameOf } from './util.ts'
import { codexExecutable, createCodexChat, loadCodexPast, followTty, codexKnows, isCodexSandbox, leave } from './codex-link.ts'
import { openSwitching, SwitchRefused, type EngineKind } from './codex/switchover.ts'
import { isIsolated } from './iso/sessions.ts'
import type { SwitchHost } from './codex/contract.ts'
import { ownView, patchIn, readableView } from './own-names.ts'

export { SwitchRefused as SwitchError, framedContext as framed, CARRY_RECENT as RECENT, CARRY_MAX_BYTES as MAX_CONTEXT } from './codex/switchover.ts'
export type { EngineKind as Agent }

// A shared terminal running Codex's TUI reports its thread (terms.ts): this piece takes it on. It's
// here, not in codex-link.ts, because the terminal code uses codex-link.ts and a cycle would run this too early.
swapCodexHolders({ follow: followTty })

/** Phone sessions run in shared terminals when this computer can (http.ts). */
let sharedCheck: () => Promise<boolean> = async () => false
export const swapShared = (f: () => Promise<boolean>) => {
  sharedCheck = f
}

const host: SwitchHost = {
  // The piece keeps the server's own names for a session's fields and states; the record has the wire's (own-names.ts).
  session: (id) => ownView(getChat(id)) as ReturnType<SwitchHost['session']>,
  chatEvents: (id) => readerFor(getChat(id)!).events,
  updateSession: (id, patch) => void upsertChat(id, patchIn(patch as Record<string, unknown>)),
  // The piece finds a session here by its id and terminal, and answers the switch with the one it found, as it is.
  sessionsView: () => listChats().map((s) => readableView(s)) as unknown as ReturnType<SwitchHost['sessionsView']>,
  hasWaitingAsk: (id) => pendingPermits().some((a) => a.chatRef === id),
  runsInForeignTerminal: (id) => isLiveTty(id) && !ttyOf(id),
  terminalOf: ttyOf,
  projectName: workspaceNameOf,
  startClaude: async (o) => ((await sharedCheck()) ? createSharedChat(o) : createChat(o)),
  openCodexTerminal: openCodexTty,
  terminalJustStarted: startedTty,
  waitForTerminal: awaitTty,
  moveTerminal: moveTty,
  stopTerminal: (id) => stopTty(id, null),
  links: { linkOf: hopOf, addLink: addHop, chainBefore: hopsBefore },
  codex: {
    knows: codexKnows,
    loadHistory: loadCodexPast,
    usable: () => codexExecutable().ok,
    isOfferedMode: isCodexSandbox,
    startConversation: createCodexChat,
    stopFollowing: leave,
  },
}

const mover = openSwitching(host)
/** An isolated session stays in its container: it isn't switched to another agent (iso/sessions.ts). */
function notIsolated(id: string): void {
  if (isIsolated(id)) throw new SwitchRefused(409, 'isolated_unsupported', 'An isolated session can’t switch agents.')
}
export const dryRunMove: typeof mover.preview = async (id, to, choice) => {
  notIsolated(id)
  return mover.preview(id, to, choice)
}
export const commitMove: typeof mover.commit = (id, body) => {
  try {
    notIsolated(id)
  } catch (e) {
    return Promise.reject(e)
  }
  return mover.commit(id, body)
}
