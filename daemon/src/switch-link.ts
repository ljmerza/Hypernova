// Switching agents (docs/PROTOCOL.md, "Switching agents"), connected to this daemon. codex/switchover.ts
// was written from a description; this file says where it reaches sessions and terminals.
import { ensureParsed, getSession, isLiveTerminal, listSessions, pendingApprovals, upsertSession } from './hub.ts'
import { createSession } from './runner.ts'
import { createSharedSession, moveTerm, openCodexTerminal, startedTerm, stopTerm, termOf, useCodexHolders, waitForTerm } from './terms.ts'
import { addLink, chainBefore, linkOf } from './switch-book.ts'
import { projectNameOf } from './util.ts'
import { codexBinary, createCodexSession, ensureCodexHistory, followTerminal, isCodex, isCodexMode, leave } from './codex-link.ts'
import { openSwitching, type Agent } from './codex/switchover.ts'
import type { SwitchHost } from './codex/contract.ts'
import { ownView, patchIn, readableView } from './own-names.ts'

export { SwitchRefused as SwitchError, framedContext as framed, CARRY_RECENT as RECENT, CARRY_MAX_BYTES as MAX_CONTEXT } from './codex/switchover.ts'
export type { Agent }

// A shared terminal running Codex's TUI reports its thread (terms.ts): this piece takes it on. It's
// here, not in codex-link.ts, because the terminal code uses codex-link.ts and a cycle would run this too early.
useCodexHolders({ follow: followTerminal })

/** Phone sessions run in shared terminals when this computer can (http.ts). */
let sharedNow: () => Promise<boolean> = async () => false
export const useShared = (f: () => Promise<boolean>) => {
  sharedNow = f
}

const host: SwitchHost = {
  // The piece keeps the server's own names for a session's fields and states; the record has the wire's (own-names.ts).
  session: (id) => ownView(getSession(id)) as ReturnType<SwitchHost['session']>,
  chatEvents: (id) => ensureParsed(getSession(id)!).events,
  updateSession: (id, patch) => void upsertSession(id, patchIn(patch as Record<string, unknown>)),
  // The piece finds a session here by its id and terminal, and answers the switch with the one it found, as it is.
  sessionsView: () => listSessions().map((s) => readableView(s)) as unknown as ReturnType<SwitchHost['sessionsView']>,
  hasWaitingAsk: (id) => pendingApprovals().some((a) => a.chatRef === id),
  runsInForeignTerminal: (id) => isLiveTerminal(id) && !termOf(id),
  terminalOf: termOf,
  projectName: projectNameOf,
  startClaude: async (o) => ((await sharedNow()) ? createSharedSession(o) : createSession(o)),
  openCodexTerminal,
  terminalJustStarted: startedTerm,
  waitForTerminal: waitForTerm,
  moveTerminal: moveTerm,
  stopTerminal: (id) => stopTerm(id, null),
  links: { linkOf, addLink, chainBefore },
  codex: {
    knows: isCodex,
    loadHistory: ensureCodexHistory,
    usable: () => codexBinary().ok,
    isOfferedMode: isCodexMode,
    startConversation: createCodexSession,
    stopFollowing: leave,
  },
}

const switching = openSwitching(host)
export const previewSwitch = switching.preview
export const commitSwitch = switching.commit
