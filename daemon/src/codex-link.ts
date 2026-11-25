// Codex (docs/PROTOCOL.md, "Codex"), connected to this daemon under the names the rest of it uses.
// The piece itself is codex/, written from a description and kept as it came; this file only says
// where it reaches the hub, the settings, the ledger and the system, and opens it.
import { HOME, SUPPORT, VERSION, log, readJson, tail, trimText, writeJson } from './util.ts'
import { saveSettings, settings } from './store.ts'
import { broadcast, emitEvent, ensureParsed, forgetSession, getSession, loadHistory, noteThreadOutput, notice, putEvent, removeFromHome, requestApproval, resolveSession, setState, upsertSession } from './hub.ts'
import { answerOut, askIn, conditionOf, ownView, patchIn } from './own-names.ts'
import { maskSecrets, newToolEvent, promptTitle, queueView, toolSummary, unsentPrompts, userEvent, type Ev, type QueueEntry } from './normalize.ts'
import { splitAttachments, withAttachments } from './attachments.ts'
import { deletedOf, undelete } from './deleted.ts'
import { ledger } from './activity-link.ts'
import { startMode } from './start-modes.ts'
import { PLATFORM, isWsl, loginShell, onWindowsDrive, packageBinDirs } from './platform.ts'
import { dbg, exitOf } from './debug-log.ts'
import { flagsOf, subOf, type Fields } from './debug-scrub.ts'
import { openCodex, type Codex } from './codex/core.ts'
import type { CodexHost, State, ThreadRecord } from './codex/contract.ts'
import { updateNotice } from './agent-update.ts'

/** Codex's state with `upgrade`: a newer version the last check found (docs/PROTOCOL.md, "Codex"). */
const withNotice = (s: State | null) => (s ? { ...s, upgrade: updateNotice('codex', s.release) } : s)

export { FLOOR_VERSION as CODEX_MIN, CHECKED_VERSION as CODEX_CHECKED, versionAtLeast as atLeast } from './codex/install.ts'
export { CodexRefused as CodexError } from './codex/core.ts'

const host: CodexHost = {
  stateDir: SUPPORT,
  homeDir: HOME,
  appVersion: VERSION,
  platform: PLATFORM,
  readJsonFile: readJson,
  writeJsonFile: (path, value) => writeJson(path, value),
  clip: trimText,
  keepTail: (text) => tail(text),
  maskSecrets,
  // The piece names a prompt's files as the transcript reader does (path, name, mime).
  splitPrompt: (text) => {
    const { text: rest, files } = splitAttachments(text)
    return { text: rest, files: files.map((f) => ({ name: f.handle, path: f.location, mime: f.mediaType })) }
  },
  joinFiles: withAttachments,
  toolRow: newToolEvent,
  userRow: userEvent,
  toolLine: toolSummary,
  titleOfPrompt: promptTitle,
  queueRows: (items) => queueView(items as QueueEntry[]),
  unsentOf: (items) => unsentPrompts(items as QueueEntry[]),
  // The piece keeps the server's own names for a session's fields and states; the record has the wire's (own-names.ts).
  session: (id) => ownView(getSession(id)) as ReturnType<CodexHost['session']>,
  updateSession: (id, patch) => ownView(upsertSession(id, patchIn(patch))) as unknown as ReturnType<CodexHost['updateSession']>,
  setState: (id, state, activity) => setState(id, conditionOf(state), activity),
  chatOf: (id) => ensureParsed(getSession(id)!) as ReturnType<CodexHost['chatOf']>,
  putEvent: (id, ev) => putEvent(id, ev as Ev),
  resendEvent: emitEvent,
  setHistory: (id, events) => loadHistory(id, events as Ev[]),
  addNotice: notice,
  noteOutputTokens: noteThreadOutput,
  forgetSession,
  takeOffHome: (id) => removeFromHome(id, null),
  bringBackOntoHome: undelete,
  isOffHome: (id) => !!deletedOf(id),
  // Codex's state as clients hear it carries the update notice (withNotice), which the piece itself doesn't know of.
  broadcast: (message) => broadcast((message as { topic?: unknown }).topic === 'codex.changed' ? { ...message, codex: withNotice((message as { codex: State | null }).codex) } : message),
  askOwner: async (card, toolUseId, signal) => answerOut(await requestApproval(askIn(card), toolUseId, signal)),
  settleAsksOf: (id) => resolveSession(id),
  isCodexOn: () => settings.codex === true,
  setCodexOn: (on) => {
    settings.codex = on
    saveSettings()
  },
  startMode: () => startMode('codex'),
  activity: {
    noteCodexTurn: (turn) => ledger().noteCodexTurn(turn),
    noteCodexUsage: (usage) => ledger().noteCodexUsage(usage),
    noteCodexBaseline: (baseline) => ledger().noteCodexBaseline(baseline),
  },
  packageManagerDirs: packageBinDirs,
  underWsl: () => isWsl(),
  onWindowsDrive,
  loginShell: () => loginShell(PLATFORM),
  log,
  // Each event a fixed word, as the debug log requires (debug-log.test.ts).
  trace: (_area, event, fields) => {
    if (event === 'exit') dbg('proc', 'exit', fields as Fields)
    else if (event === 'codex-connected') dbg('proc', 'codex-connected', fields as Fields)
    else if (event === 'codex-disconnected') dbg('proc', 'codex-disconnected', fields as Fields)
  },
  describeExit: exitOf,
  describeArgs: (args) => ({ sub: subOf(args), flags: flagsOf(args) as unknown as string[] }),
}

const codex: Codex = openCodex(host)

export type CodexMode = 'read-only' | 'workspace-write'
export type CodexThread = ThreadRecord

export const codexBinary = codex.check
export const findCodex = codex.locate
export const connected = codex.liveLink
export const rpc = codex.needLink
export const codexSocketPath = codex.socketInUse
export const codexConnected = codex.isLinked
export const onCodexChange = codex.onConnectionChange
export const onCodexEnabled = codex.onTurnedOn
export const startCodex = codex.startLink
export const setCodexEnabled = codex.setEnabled
export const isCodex = codex.knows
export const getThread = codex.record
export const listThreads = codex.records
export const saveThread = codex.saveRecord
export const removeThread = codex.dropRecord
export const isCodexMode = (m: unknown): m is CodexMode => codex.isOfferedMode(m)
export const restoreCodex = codex.restoreOnBoot
export const createCodexSession = codex.startConversation
export const promptCodex = codex.sendPrompt
export const takeCodexQueued = codex.takeFromQueue
export const interruptCodex = codex.stopTurn
export const setCodexModel = codex.setModelFor
export const setCodexMode = codex.setSandboxFor
export const renameCodex = codex.renameThread
export const removeCodex = codex.removeFromList
export const resumeCodex = codex.bringBack
export const ensureCodexHistory = codex.loadHistory
export const leave = codex.stopFollowing
export const followTerminal = codex.followTerminal
export const codexState = () => withNotice(codex.describe())
export const sendCodex = codex.announce
export const tickCodex = codex.everyFewSeconds
export const refreshCodexAccount = codex.refreshAccount
export const codexModels = codex.listModels
export const codexSessionUsage = codex.usageStrip
export const codexForTests = codex.forTests
