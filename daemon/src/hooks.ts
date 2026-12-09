// Claude Code's hooks for sessions started in a terminal, and the reversible integration installer
// (docs/PROTOCOL.md, "Hooks" and "Approvals"), under the names the rest of the daemon uses. The
// events, the approvals and the installer are in hooks/, written from a description and kept as
// they came; this file only connects them to the hub, the agents, the store and the terminals.
import { join } from 'node:path'
import { userInfo } from 'node:os'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { CLAUDE_DIR, HOME, CLI_PORT, STATE_DIR, knownClaude, installedClaudeVersion, log, loadJson, storeJson, storeText } from './util.ts'
import { HN_PATH, watchHandedBack } from './terms.ts'
import { MAC_PATH_LINE, ON_COMPUTER, THIS_OS, startupFile } from './platform.ts'
import { hookKey, runsInSdk, paysByPlan, settings } from './store.ts'
import { dbg } from './debug-log.ts'
import { whenCodexLinks, whenCodexOn } from './codex-link.ts'
import {
  stallChat,
  emitPost,
  readerFor,
  lastRead,
  putPost,
  forgetChatAllowed,
  getChat,
  hasEnrolledPhone,
  headlessHook,
  comingBack,
  topActive,
  topEnded,
  topStopped,
  requestPermit,
  settleByToolUse,
  settleChatPermits,
  sessionAllowedTools,
  sessionAlwaysRules,
  chatRule,
  setCondition,
  settleHandBack,
  openTool,
  toolBusy,
  upsertChat,
} from './hub.ts'
import { answerOut, askIn, conditionOf, ownState, patchIn, type OwnAsk } from './own-names.ts'
import { takeToolOutput, startsWorkers, toolLine } from './normalize.ts'
import { workerLabel, endChatWorkers, sawWorkerActivity, sawWorkerStart, sawTurnEnd, sawSubagentEnd, sawToolFinish } from './agents.ts'
import { enclosureReadInput, readsEnclosure } from './attachments.ts'
import { noteCleared } from './cleared.ts'
import { noteBlocked } from './blocked.ts'
import { alwaysUpdates, suggestedRules, suggestedScope, type AlwaysChoice } from './always.ts'
import { rulesInEffect } from './permission-rules.ts'
import { replacedOf } from './rewound.ts'
import { deletedOf, wakeOpen } from './deleted.ts'
import { whyFromRules, whyFromSuggestions } from './why.ts'
import { openHookEvents } from './hooks/events.ts'
import { openIntegration } from './hooks/integration.ts'
import { haltedByOf, markHalted } from './halted.ts'
import { notOlderThan } from './claude-status/view.ts'

/** The first Claude Code that knows the Interrupt hook; older ones open a warning dialog at start for a settings file naming it. */
export const INTERRUPT_SINCE = '2.1.335'
/** How often the daemon checks that the Interrupt hook matches the installed Claude Code (an update or a downgrade). */
const INTERRUPT_CHECK_MS = 60_000

const events = openHookEvents({
  log,
  trace: ({ hook, session, tool }) => dbg('hook', 'received', { hook: hook as never, session, tool: tool as never }),
  // Off Home (deleted.ts) it's ignored, but for a new prompt typed into the claude that was left running in a
  // terminal Hypernova doesn't hold: that brings it back. A `claude -p` or Agent SDK run the server didn't start is
  // ignored too (headless.ts): its hooks get `{}`, so it runs as if Hypernova weren't there.
  ignoredSession: (id, hook) =>
    runsInSdk(id) || !!replacedOf(id) || (!!deletedOf(id) && !(hook === 'UserPromptSubmit' && wakeOpen(id))) || headlessHook(id),
  findSession: (id) => {
    const r = getChat(id)
    // The hooks piece keeps the server's own names and state words; the record has the wire's.
    return r ? { state: ownState(r.condition) ?? r.condition, cwd: r.workFolder, transcriptPath: r.transcriptPath ?? null, permissionMode: r.askMode ?? null, providerId: r.backendRef } : null
  },
  changeSession: (id, fields) => void upsertChat(id, patchIn(fields)),
  loadSession: (id) => {
    const r = getChat(id)
    if (r) readerFor(r)
  },
  readFinalLines: lastRead,
  setSessionState: (id, state, words) => setCondition(id, conditionOf(state), words),
  restartingNow: (id) => comingBack(id),
  blockAndKeep: (id, reading, at) => stallChat(id, reading, at),
  mainBusy: (id) => topActive(id),
  mainEndedTurn: topStopped,
  mainGone: topEnded,
  endBackground: endChatWorkers,
  turnEnded: sawTurnEnd,
  // Claude Code 2.1.335's Interrupt: the stopped turn's line says who stopped it (halted.ts).
  turnInterrupted: (id, source) =>
    markHalted(
      {
        catchUp: lastRead,
        events: (sid) => getChat(sid)?.parse?.events ?? null,
        putEvent: putPost,
        emitEvent: emitPost,
      },
      id,
      haltedByOf(source),
    ),
  clearedNote: (id) => noteCleared(id),
  startToolRow: openTool,
  toolIsRunning: toolBusy,
  finishToolRow: (id, toolUseId, failed, errorText, response) => {
    const t = getChat(id)?.parse?.byId.get(toolUseId)
    if (t && t.kind === 'tool' && t.status === 'running') {
      takeToolOutput(t, { is_error: failed, content: errorText }, response, Date.now())
      emitPost(id, t.id)
    }
  },
  resolveAsksForTool: settleByToolUse,
  toolWords: toolLine,
  isLaunchTool: startsWorkers,
  launched: sawWorkerStart,
  isAttachmentRead: readsEnclosure,
  attachmentInput: enclosureReadInput,
  agentActivity: sawWorkerActivity,
  agentToolDone: sawToolFinish,
  agentEnded: sawSubagentEnd,
  agentName: workerLabel,
  settleHandedBack: (id, match) => settleHandBack(id, (a) => match({ agentId: a.agentId ?? null })),
  // The main agent's turn moved on (a prompt, its Stop), or the whole session ended: the log says which.
  settleAsks: (id, mainAgentOnly) => settleChatPermits(id, mainAgentOnly, mainAgentOnly ? 'turn_moved_on' : 'session_ended'),
  forgetAllowedTools: forgetChatAllowed,
  noteRefused: noteBlocked,
  anyPairedDevice: hasEnrolledPhone,
  askClients: async (ask, toolUseId, signal) => answerOut(await requestPermit(askIn(ask as OwnAsk), toolUseId, signal)),
  handBackWatch: (id) => void watchHandedBack(id),
  rulesInSuggestions: suggestedRules,
  scopeOfSuggestions: suggestedScope,
  alwaysPermissionUpdates: (suggestions, choice) => alwaysUpdates(suggestions, choice as AlwaysChoice | undefined),
  sessionUpdates: chatRule,
  // Why a hook's ask asked (IDEAS PA7): Claude Code's offer to add a folder, else the daemon's reading of the session's rules in effect.
  whyAsked: (id, tool, input, suggestions) => {
    const r = getChat(id)
    if (!r) return null
    return whyFromSuggestions(suggestions) ?? whyFromRules(tool, input, r.askMode ?? null, r.workFolder, rulesInEffect(r.workFolder, { allow: [...new Set([...sessionAllowedTools(id), ...sessionAlwaysRules(id)])] }), HOME)
  },
  isBuiltInProvider: (id) => paysByPlan(id),
})

/** The owner's shell startup file (platform.ts): ~/.zshrc for zsh, ~/.bashrc for bash on Linux; null for another shell. */
const SHELL_STARTUP = (() => {
  try {
    return startupFile(THIS_OS, userInfo().shell, process.env, HOME)
  } catch {
    return null
  }
})()

const integration = openIntegration({
  settingsFile: join(CLAUDE_DIR, 'settings.json'),
  loopbackHookPrefix: `http://127.0.0.1:${CLI_PORT}/hooks/`,
  hookSecret: hookKey,
  supportDir: STATE_DIR,
  home: HOME,
  onMac: ON_COMPUTER,
  shellKind: SHELL_STARTUP?.kind ?? null,
  rcPath: SHELL_STARTUP?.path ?? join(process.env.ZDOTDIR ?? HOME, '.zshrc'),
  rcName: SHELL_STARTUP?.name ?? '~/.zshrc',
  hnPath: HN_PATH,
  macPathLine: MAC_PATH_LINE,
  codexOn: () => !!settings.codex,
  claudeFound: () => !!knownClaude(),
  // The installed Claude Code's version, from its file's name or `--version`: null when there's none or it can't be read.
  interruptKnown: () => {
    const version = installedClaudeVersion()
    return version === null ? null : notOlderThan(version, INTERRUPT_SINCE)
  },
  // A development daemon on its own state folder leaves the owner's settings and shell alone.
  get devCopy() {
    return !!process.env.HYPERNOVA_SUPPORT
  },
  log,
  readJsonOr: loadJson,
  writeJsonAtomic: storeJson,
  writeTextAtomic: storeText,
})

// Codex turned on or off: its `codex` function comes or goes with it.
whenCodexLinks(() => integration.refreshShellBlock())
whenCodexOn(() => integration.codexTurnedOn())

export function onHookCall(ev: any, _req: IncomingMessage, res: ServerResponse): Promise<object> {
  // The socket closes before we answer when Claude Code gives up on the hook: answered in the terminal, or Esc.
  return events.handle(ev, (f) => res.on('close', () => {
    if (!res.writableEnded) f()
  }))
}

/** Checks the hook path's secret without leaking timing, since any local process can call this route. */
export const hookSecretOk = (path: string) => integration.secretPathMatches(path)
export const hookSetupStatus = () => integration.status()
export const setupIntegration = () => integration.install()
export const removeIntegration = () => integration.uninstall()
export const rewriteShellBlock = () => integration.refreshShellBlock()
export const fillHookGaps = () => integration.addMissingHooks()
export const mendHooks = () => integration.healStaleSecret()
/** The Interrupt hook kept in step with the installed Claude Code: now, then every minute (a development copy never touches it). */
export const syncInterruptHook = () => integration.syncInterrupt()
let interruptWatch: NodeJS.Timeout | null = null
export const renewHooks = () => {
  integration.atStart()
  if (interruptWatch === null) {
    interruptWatch = setInterval(syncInterruptHook, INTERRUPT_CHECK_MS)
    interruptWatch.unref()
  }
}
