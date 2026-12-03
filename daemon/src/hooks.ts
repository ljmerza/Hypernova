// Claude Code's hooks for sessions started in a terminal, and the reversible integration installer
// (docs/PROTOCOL.md, "Hooks" and "Approvals"), under the names the rest of the daemon uses. The
// events, the approvals and the installer are in hooks/, written from a description and kept as
// they came; this file only connects them to the hub, the agents, the store and the terminals.
import { join } from 'node:path'
import { userInfo } from 'node:os'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { CLAUDE_DIR, HOME, LOCAL_PORT, SUPPORT, claudeCached, installedClaudeVersion, log, readJson, writeJson, writeText } from './util.ts'
import { HN_BIN, watchHandedBack } from './terms.ts'
import { MAC_PATH_LINE, ON_MAC, PLATFORM, shellRc } from './platform.ts'
import { hookSecret, isSdk, isSubscription, settings } from './store.ts'
import { dbg } from './debug-log.ts'
import { onCodexChange, onCodexEnabled } from './codex-link.ts'
import {
  blockSession,
  emitEvent,
  ensureParsed,
  finalRead,
  putEvent,
  forgetSessionAllowed,
  getSession,
  hasPairedDevice,
  isRestarting,
  mainActive,
  mainEnded,
  mainStopped,
  requestApproval,
  resolveByToolUse,
  resolveSession,
  sessionAllowedTools,
  sessionAlwaysRules,
  sessionRule,
  setState,
  settleHandBack,
  startTool,
  toolRunning,
  upsertSession,
} from './hub.ts'
import { answerOut, askIn, conditionOf, ownState, patchIn, type OwnAsk } from './own-names.ts'
import { applyToolResult, isLauncher, toolSummary } from './normalize.ts'
import { agentLabel, endSessionAgents, hookActivity, hookLaunched, hookStop, hookSubagentStop, hookToolDone } from './agents.ts'
import { attachmentReadInput, readsAttachment } from './attachments.ts'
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
import { atLeast } from './claude-status/view.ts'

/** The first Claude Code that knows the Interrupt hook; older ones open a warning dialog at start for a settings file naming it. */
export const INTERRUPT_SINCE = '2.1.335'
/** How often the daemon checks that the Interrupt hook matches the installed Claude Code (an update or a downgrade). */
const INTERRUPT_CHECK_MS = 60_000

const events = openHookEvents({
  log,
  trace: ({ hook, session, tool }) => dbg('hook', 'received', { hook: hook as never, session, tool: tool as never }),
  // Off Home (deleted.ts) it's ignored, but for a new prompt typed into the claude that was left running in a
  // terminal Hypernova doesn't hold: that brings it back.
  ignoredSession: (id, hook) => isSdk(id) || !!replacedOf(id) || (!!deletedOf(id) && !(hook === 'UserPromptSubmit' && wakeOpen(id))),
  findSession: (id) => {
    const r = getSession(id)
    // The hooks piece keeps the server's own names and state words; the record has the wire's.
    return r ? { state: ownState(r.condition) ?? r.condition, cwd: r.workFolder, transcriptPath: r.transcriptPath ?? null, permissionMode: r.askMode ?? null, providerId: r.backendRef } : null
  },
  changeSession: (id, fields) => void upsertSession(id, patchIn(fields)),
  loadSession: (id) => {
    const r = getSession(id)
    if (r) ensureParsed(r)
  },
  readFinalLines: finalRead,
  setSessionState: (id, state, words) => setState(id, conditionOf(state), words),
  restartingNow: (id) => isRestarting(id),
  blockAndKeep: (id, reading, at) => blockSession(id, reading, at),
  mainBusy: (id) => mainActive(id),
  mainEndedTurn: mainStopped,
  mainGone: mainEnded,
  endBackground: endSessionAgents,
  turnEnded: hookStop,
  // Claude Code 2.1.335's Interrupt: the stopped turn's line says who stopped it (halted.ts).
  turnInterrupted: (id, source) =>
    markHalted(
      {
        catchUp: finalRead,
        events: (sid) => getSession(sid)?.parse?.events ?? null,
        putEvent,
        emitEvent,
      },
      id,
      haltedByOf(source),
    ),
  clearedNote: (id) => noteCleared(id),
  startToolRow: startTool,
  toolIsRunning: toolRunning,
  finishToolRow: (id, toolUseId, failed, errorText, response) => {
    const t = getSession(id)?.parse?.byId.get(toolUseId)
    if (t && t.kind === 'tool' && t.status === 'running') {
      applyToolResult(t, { is_error: failed, content: errorText }, response, Date.now())
      emitEvent(id, t.id)
    }
  },
  resolveAsksForTool: resolveByToolUse,
  toolWords: toolSummary,
  isLaunchTool: isLauncher,
  launched: hookLaunched,
  isAttachmentRead: readsAttachment,
  attachmentInput: attachmentReadInput,
  agentActivity: hookActivity,
  agentToolDone: hookToolDone,
  agentEnded: hookSubagentStop,
  agentName: agentLabel,
  settleHandedBack: (id, match) => settleHandBack(id, (a) => match({ agentId: a.agentId ?? null })),
  // The main agent's turn moved on (a prompt, its Stop), or the whole session ended: the log says which.
  settleAsks: (id, mainAgentOnly) => resolveSession(id, mainAgentOnly, mainAgentOnly ? 'turn_moved_on' : 'session_ended'),
  forgetAllowedTools: forgetSessionAllowed,
  noteRefused: noteBlocked,
  anyPairedDevice: hasPairedDevice,
  askClients: async (ask, toolUseId, signal) => answerOut(await requestApproval(askIn(ask as OwnAsk), toolUseId, signal)),
  handBackWatch: (id) => void watchHandedBack(id),
  rulesInSuggestions: suggestedRules,
  scopeOfSuggestions: suggestedScope,
  alwaysPermissionUpdates: (suggestions, choice) => alwaysUpdates(suggestions, choice as AlwaysChoice | undefined),
  sessionUpdates: sessionRule,
  // Why a hook's ask asked (IDEAS PA7): Claude Code's offer to add a folder, else the daemon's reading of the session's rules in effect.
  whyAsked: (id, tool, input, suggestions) => {
    const r = getSession(id)
    if (!r) return null
    return whyFromSuggestions(suggestions) ?? whyFromRules(tool, input, r.askMode ?? null, r.workFolder, rulesInEffect(r.workFolder, { allow: [...new Set([...sessionAllowedTools(id), ...sessionAlwaysRules(id)])] }), HOME)
  },
  isBuiltInProvider: (id) => isSubscription(id),
})

/** The owner's shell startup file (platform.ts): ~/.zshrc for zsh, ~/.bashrc for bash on Linux; null for another shell. */
const RC = (() => {
  try {
    return shellRc(PLATFORM, userInfo().shell, process.env, HOME)
  } catch {
    return null
  }
})()

const integration = openIntegration({
  settingsFile: join(CLAUDE_DIR, 'settings.json'),
  loopbackHookPrefix: `http://127.0.0.1:${LOCAL_PORT}/hooks/`,
  hookSecret,
  supportDir: SUPPORT,
  home: HOME,
  onMac: ON_MAC,
  shellKind: RC?.kind ?? null,
  rcPath: RC?.path ?? join(process.env.ZDOTDIR ?? HOME, '.zshrc'),
  rcName: RC?.name ?? '~/.zshrc',
  hnPath: HN_BIN,
  macPathLine: MAC_PATH_LINE,
  codexOn: () => !!settings.codex,
  claudeFound: () => !!claudeCached(),
  // The installed Claude Code's version, from its file's name or `--version`: null when there's none or it can't be read.
  interruptKnown: () => {
    const version = installedClaudeVersion()
    return version === null ? null : atLeast(version, INTERRUPT_SINCE)
  },
  // A development daemon on its own state folder leaves the owner's settings and shell alone.
  get devCopy() {
    return !!process.env.HYPERNOVA_SUPPORT
  },
  log,
  readJsonOr: readJson,
  writeJsonAtomic: writeJson,
  writeTextAtomic: writeText,
})

// Codex turned on or off: its `codex` function comes or goes with it.
onCodexChange(() => integration.refreshShellBlock())
onCodexEnabled(() => integration.codexTurnedOn())

export function handleHook(ev: any, _req: IncomingMessage, res: ServerResponse): Promise<object> {
  // If Claude Code drops the hook (the terminal answered, or Esc), the response closes early.
  return events.handle(ev, (f) => res.on('close', () => {
    if (!res.writableEnded) f()
  }))
}

/** The hooks' route, its secret compared in constant time (anything on the machine can try it). */
export const hookPathOk = (path: string) => integration.secretPathMatches(path)
export const integrationStatus = () => integration.status()
export const installIntegration = () => integration.install()
export const uninstallIntegration = () => integration.uninstall()
export const refreshShell = () => integration.refreshShellBlock()
export const addOptionalHooks = () => integration.addMissingHooks()
export const healHooks = () => integration.healStaleSecret()
/** The Interrupt hook kept in step with the installed Claude Code: now, then every minute (a development copy never touches it). */
export const syncInterruptHook = () => integration.syncInterrupt()
let interruptWatch: NodeJS.Timeout | null = null
export const refreshHooks = () => {
  integration.atStart()
  if (interruptWatch === null) {
    interruptWatch = setInterval(syncInterruptHook, INTERRUPT_CHECK_MS)
    interruptWatch.unref()
  }
}
