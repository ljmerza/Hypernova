// Codex (docs/PROTOCOL.md, "Codex"), connected to this daemon under the names the rest of it uses.
// The piece itself is codex/, written from a description and kept as it came; this file only says
// where it reaches the hub, the settings, the ledger and the system, and opens it.
import { HOME, STATE_DIR, APP_RELEASE, log, loadJson, tail, clipText, storeJson } from './util.ts'
import { storeSettings, settings } from './store.ts'
import { fanOut, emitPost, readerFor, forgetSession, getChat, loadPast, noteThreadOutput, notice, putPost, removeFromHome, requestPermit, settleChatPermits, setCondition, upsertChat } from './hub.ts'
import { answerOut, askIn, conditionOf, ownView, patchIn } from './own-names.ts'
import { hideSecrets, newToolPost, titleFromPrompt, upcomingView, toolLine, droppedPrompts, userPost, type Ev, type QueueEntry } from './normalize.ts'
import { splitEnclosures, withEnclosures } from './attachments.ts'
import { deletedOf, undelete } from './deleted.ts'
import { ledger } from './activity-link.ts'
import { startMode } from './start-modes.ts'
import { withNewName } from './old-name.ts'
import { THIS_OS, underWindows, userShell, onDriveMount, npmBinDirs } from './platform.ts'
import { dbg, exitOf } from './debug-log.ts'
import { flagsOf, subOf, type Fields } from './debug-scrub.ts'
import { openCodex, type Codex } from './codex/core.ts'
import type { CodexHost, CodexView, ThreadRecord } from './codex/contract.ts'
import { updateNotice } from './agent-update.ts'

/** Codex's state with `upgrade`: a newer version the last check found (docs/PROTOCOL.md, "Codex"). */
const withNotice = (s: CodexView | null) => (s ? { ...s, upgrade: updateNotice('codex', s.release) } : s)

export { FLOOR_VERSION as CODEX_MIN, CHECKED_VERSION as CODEX_CHECKED, versionAtLeast as atLeast } from './codex/install.ts'
export { CodexRefused as CodexError } from './codex/core.ts'

const host: CodexHost = {
  stateDir: STATE_DIR,
  homeDir: HOME,
  appVersion: APP_RELEASE,
  platform: THIS_OS,
  readJsonFile: (path, fallback) => withNewName(loadJson(path, fallback)),
  writeJsonFile: (path, value) => storeJson(path, value),
  clip: clipText,
  keepTail: (text) => tail(text),
  maskSecrets: hideSecrets,
  // The piece names a prompt's files as the transcript reader does (path, name, mime).
  splitPrompt: (text) => {
    const { text: rest, files } = splitEnclosures(text)
    return { text: rest, files: files.map((f) => ({ name: f.handle, path: f.location, mime: f.mediaType })) }
  },
  joinFiles: withEnclosures,
  toolRow: newToolPost,
  userRow: userPost,
  toolLine: toolLine,
  titleOfPrompt: titleFromPrompt,
  queueRows: (items) => upcomingView(items as QueueEntry[]),
  unsentOf: (items) => droppedPrompts(items as QueueEntry[]),
  // The piece keeps the server's own names for a session's fields and states; the record has the wire's (own-names.ts).
  session: (id) => ownView(getChat(id)) as ReturnType<CodexHost['session']>,
  updateSession: (id, patch) => ownView(upsertChat(id, patchIn(patch))) as unknown as ReturnType<CodexHost['updateSession']>,
  setState: (id, state, activity) => setCondition(id, conditionOf(state), activity),
  chatOf: (id) => readerFor(getChat(id)!) as ReturnType<CodexHost['chatOf']>,
  putEvent: (id, ev) => putPost(id, ev as Ev),
  resendEvent: emitPost,
  setHistory: (id, events) => loadPast(id, events as Ev[]),
  addNotice: notice,
  noteOutputTokens: noteThreadOutput,
  forgetSession,
  takeOffHome: (id) => removeFromHome(id, null),
  bringBackOntoHome: undelete,
  isOffHome: (id) => !!deletedOf(id),
  // Codex's state as clients hear it carries the update notice (withNotice), which the piece itself doesn't know of.
  broadcast: (message) => fanOut((message as { topic?: unknown }).topic === 'codex.changed' ? { ...message, codex: withNotice((message as { codex: CodexView | null }).codex) } : message),
  askOwner: async (card, toolUseId, signal) => answerOut(await requestPermit(askIn(card), toolUseId, signal)),
  settleAsksOf: (id) => settleChatPermits(id),
  isCodexOn: () => settings.codex === true,
  setCodexOn: (on) => {
    settings.codex = on
    storeSettings()
  },
  startMode: () => startMode('codex'),
  activity: {
    noteCodexTurn: (turn) => ledger().noteCodexTurn(turn),
    noteCodexUsage: (usage) => ledger().noteCodexUsage(usage),
    noteCodexBaseline: (baseline) => ledger().noteCodexBaseline(baseline),
  },
  packageManagerDirs: npmBinDirs,
  underWsl: () => underWindows(),
  onWindowsDrive: onDriveMount,
  loginShell: () => userShell(THIS_OS),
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

export type CodexSandbox = 'read-only' | 'workspace-write'
export type CodexConversation = ThreadRecord

export const codexExecutable = codex.check
export const locateCodex = codex.locate
export const codexOnline = codex.liveLink
export const rpc = codex.needLink
export const codexPipe = codex.socketInUse
export const codexLinked = codex.isLinked
export const whenCodexLinks = codex.onConnectionChange
export const whenCodexOn = codex.onTurnedOn
export const beginCodex = codex.startLink
export const switchCodex = codex.setEnabled
export const codexKnows = codex.knows
export const codexRecordOf = codex.record
export const codexRecords = codex.records
export const storeCodexRecord = codex.saveRecord
export const removeThread = codex.dropRecord
export const isCodexSandbox = (m: unknown): m is CodexSandbox => codex.isOfferedMode(m)
export const reviveCodex = codex.restoreOnBoot
export const createCodexChat = codex.startConversation
export const askCodex = codex.sendPrompt
export const takeCodexQueued = codex.takeFromQueue
export const haltCodex = codex.stopTurn
export const setCodexLlm = codex.setModelFor
export const setCodexSandbox = codex.setSandboxFor
export const renameCodex = codex.renameThread
export const removeCodex = codex.removeFromList
export const resumeCodex = codex.bringBack
export const loadCodexPast = codex.loadHistory
export const leave = codex.stopFollowing
export const followTty = codex.followTerminal
export const codexSummary = () => withNotice(codex.describe())
export const announceCodex = codex.announce
export const codexHeartbeat = codex.everyFewSeconds
export const refreshCodexIdentity = codex.refreshAccount
export const codexLlms = codex.listModels
export const codexChatSpend = codex.usageStrip
export const codexForTests = codex.forTests
