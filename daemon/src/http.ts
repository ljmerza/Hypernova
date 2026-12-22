// The daemon's HTTP side, connected: the listeners and their gates (http/server.ts), pairing and the
// app's download (http/pairing.ts), sending to a session (http/send.ts), a session's other routes
// (http/sessions.ts), and the snapshot, settings and the rest (http/settings.ts). Those pieces were
// written from descriptions and are kept as they came; this file only hands each what it needs from
// the rest of the daemon and exports the names its callers import.
import { existsSync, statSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { HOME, LOOPBACK_PORT, CLI_PORT, STATE_DIR, CLAUDE_DIR, APP_RELEASE, knownClaude, claudeRelease, installedClaudeVersion, log, computerName, freshToken, localZone, tail } from './util.ts'
import * as store from './store.ts'
import * as hub from './hub.ts'
import * as lan from './lan.ts'
import * as tls from './tls.ts'
import * as terms from './terms.ts'
import * as runner from './runner.ts'
import * as codex from './codex-link.ts'
import { commitMove, dryRunMove, swapShared } from './switch-link.ts'
import { hopOf } from './switch-book.ts'
import { undelete } from './deleted.ts'
import * as account from './account.ts'
import { onHookCall, hookSecretOk, setupIntegration, hookSetupStatus, removeIntegration } from './hooks.ts'
import { openPeek, createWorkspace, listWorkspaces, serveDocument, servePeek } from './services.ts'
import * as files from './files.ts'
import { qaHtml, qaStore, qaPicture, qaPicturePath, qaNow } from './qa.ts'
import * as attach from './attachments.ts'
import * as clientLogs from './client-logs.ts'
import * as agents from './agents.ts'
import { sessionMcp, claudeConfigFile, codexHome } from './agent-settings.ts'
import { sessionMcpAct, sessionMcpLive, sessionMcpTools } from './mcp-session.ts'
import { extrasRoute } from './agent-extras.ts'
import { startAgentUpdates, updateNotice, versionRoute } from './agent-update.ts'
import { openFollowDefault } from './follow-default.ts'
import { openSpeech } from './speech.ts'
import { speechEngine } from './speech/engine.ts'
import { speechFiles } from './speech/files.ts'
import { mcpRoute } from './mcp-routes.ts'
import { changeSetting, settingsReply, undoChange } from './agent-settings-edit.ts'
import { changeFormSetting, settingsForm, undoFormChange } from './agent-settings-form.ts'
import { ledger, noteDecision, noteInbound } from './activity-link.ts'
import { periodFrom } from './activity/ledger.ts'
import { deferred, deferredView, editedText, sendNow, useDeferredOps } from './deferred-link.ts'
import { DeferredError } from './deferred/deferred.ts'
import { getPower } from './battery.ts'
import { refreshAllowance } from './usage-probe.ts'
import { editsOf, patchOf } from './changes.ts'
import { toolTarget } from './normalize.ts'
import { startMode } from './start-modes.ts'
import { continueText, setKeepGoing, setLoginContinue, typeCarryOn } from './resume.ts'
import { blockedWire, dismissBlocked, retryBlocked } from './blocked.ts'
import { askAside, asideOf } from './aside.ts'
import { changeRule, isRuleChange } from './agent-rules.ts'
import { rulesForPhones, rulesInEffect } from './permission-rules.ts'
import { providerToWire } from './http/settings-wire.ts'
import { maskedRule } from './rule-text.ts'
import { readAlwaysChoice } from './always.ts'
import { askBalance, canAskCredit, backendSaved } from './balance.ts'
import { checkBackend } from './providers-check.ts'
import { claudeChoicesNow, claudeModelsNow, claudeSetDefault, listLlms } from './models.ts'
import { chatSpend } from './session-usage.ts'
import { tasksOf } from './todos.ts'
import { searchHistory } from './search.ts'
import { backtrackTo } from './rewind.ts'
import * as iso from './iso/sessions.ts'
import { isolatedChatRoute, isolatedStartRoute } from './iso/route.ts'
import { dropRetiredSettings, isolatedSetupRoute, localNetworkOn } from './iso/setup.ts'
import { isolatedChecksRoute } from './iso/checks.ts'
import { isolatedReviewRoute } from './iso/review-route.ts'
import { openLogins } from './logins/core.ts'
import { accountsRoute } from './logins/route.ts'
import { isolatedQueueRoute } from './iso/queue-route.ts'
import { commandStatus, isolatedCommandRoute, startWouldGo } from './iso/command.ts'
import { isSessionStart, startAnswer } from './iso/note.ts'
import { sentBack } from './iso/instead.ts'
import { refuseIsolatedHere } from './iso/here.ts'
import { recordedImage } from './iso/image.ts'
import { RUNS_DIR } from './iso/paths.ts'
import { hasToken } from './iso/token.ts'
import { Refusal, answer, type Exchange } from './http/kit.ts'
import { replacedOf, replacedSessions, wentOn } from './rewound.ts'
import { loadSdk, sdkPresence } from './sdk.ts'
import { MACHINE, THIS_OS, DOWNLOAD_PAGE, MISSING_HERE, bypassRefusedForRoot, has, missingError } from './platform.ts'
import { editHeld, forgetRename, heldOf, hold, holdRename, holdsIt, kickHeld, removeHeld, setHeldEditing, useHeldOps } from './held.ts'
import { clearedTo, noteCleared, unnoteCleared } from './cleared.ts'
import { rebuildingQueue, takeFromQueue } from './queue-edit.ts'
import { isImmediateCommand, listShortcuts, refreshShortcuts, splitCommand, waitsInQueue } from './commands.ts'
import { typeAsking } from './model-confirm.ts'
import { keepDefaultAround } from './keep-default.ts'
import { agentJobCommand, ranAsJob, setClaudeAgents } from './claude-agents.ts'
import { checkReleaseNow } from './releases.ts'
import { setAutoUpdate, updateView } from './server-update.ts'
// Under other names: the pieces call them with fixed words (debug-log.test.ts reads the pieces' calls).
import { DEBUG_HOURS, dbg as debugLine, dbgError as debugError, debugOn, debugView, onDebugChange, setDebug, type Tag } from './debug-log.ts'
import type { Fields } from './debug-scrub.ts'
import { knownSecret } from './debug-scrub.ts'
import { openServers, wsTiming } from './http/server.ts'
import { openDoor } from './legacy-door.ts'
import { postIn, postsOut } from './posts.ts'

/** The share link's refusals from services.ts, under their codes on the wire. */
const PREVIEW_CODES: Record<string, string> = { outside_projects: 'beyond_workspaces', not_found: 'nothing_there', secret_file: 'private_file' }

/** The debug log's state as the apps read it (the overview's `computer.tracing`, ServerDebug rows). */
const tracingOf = (v: { on: boolean; until: number | null }) => ({ engaged: v.on, endTime: v.until })

/** The wire's version (GET /api/health's wireVersion, the Protocol header): 2 since the names changed. The legacy door's GET /v1/health still says 1. */
const WIRE_VERSION = 2
import { statusRoute } from './claude-status.ts'
import { spacedHex, openPairing } from './http/pairing.ts'
import { RESEND_GUARD_MS, openSending } from './http/send.ts'
import { trustWorkspace } from './folder-trust.ts'
import { openSessionRoutes } from './http/sessions.ts'
import { openSettings } from './http/settings.ts'
import { nameKeptIn, ownState } from './own-names.ts'

/** The pieces' records are the daemon's own under the pieces' narrower types. */
const as = <T>(v: unknown) => v as T
/** The store's provider refusals keep their codes (the nebrio command reads them); phones get the error.code rows' words. */
const PROVIDER_CAUSE: Record<string, string> = { bad_kind: 'unknown_category', bad_name: 'handle_wrong', bad_url: 'address_wrong', insecure_url: 'address_not_safe', no_provider: 'backend_missing', bad_key_format: 'key_shape_wrong', missing_url: 'endpoint_missing' }
function providerCause<T>(f: () => T): T {
  try {
    return f()
  } catch (e) {
    const code = (e as { code?: unknown }).code
    if (typeof code === 'string' && Object.hasOwn(PROVIDER_CAUSE, code)) (e as { code: string }).code = PROVIDER_CAUSE[code]!
    throw e
  }
}
/** A model choice with its price in the send piece's names (the models piece gives the wire's, promptRate and replyRate). */
const sendPrice = <T extends { cost?: unknown }>(o: T): T => {
  const c = o.cost as { promptRate?: number; replyRate?: number; input?: number; output?: number } | null | undefined
  return c ? { ...o, cost: { input: c.promptRate ?? c.input, output: c.replyRate ?? c.output } } : o
}
const here = dirname(fileURLToPath(import.meta.url))
const isDir = (p: string) => {
  try {
    return statSync(p).isDirectory()
  } catch {
    return false
  }
}

// ── Pairing, the device certificate, the app's download ─────────────────
const pairing = openPairing({
  now: () => Date.now(),
  apiPort: LOOPBACK_PORT,
  get machine() {
    return MACHINE
  },
  machineName: () => computerName(),
  serverId: () => store.identity.id,
  version: APP_RELEASE,
  releasesUrl: DOWNLOAD_PAGE,
  apkPlaces: { own: join(STATE_DIR, 'android', 'nebrio.apk'), bundled: join(here, '..', 'android', 'nebrio.apk'), devDir: join(here, '..', '..', 'dist') },
  env: (name) => process.env[name],
  randomToken: (bytes) => freshToken(bytes),
  knownSecret: (v) => knownSecret(v),
  // The pairing piece takes the listener's facts under its own names (the pairing link keeps its words).
  lanInfo: () => {
    const l = lan.localnetInfo()
    return l ? { port: l.listenOn, addresses: l.ips, fingerprint: l.certHash } : null
  },
  serverFingerprint: () => tls.serverKeys()?.fingerprint ?? null,
  advertised: () => lan.advertised(),
  pickLanAddress: (a) => lan.pickLocalnetAddress(a),
  pairingAddresses: (a) => lan.pairingAddresses(a),
  lanOrigin: (a, port) => lan.lanOrigin(a, port),
  plainIp: (ip) => lan.bareIp(ip),
  pairAllowed: (ip) => lan.enrolAllowed(ip),
  pairFailed: (ip) => lan.enrolFailed(ip),
  listDevices: () => as(store.listPhones()),
  addDevice: (d, token) => store.storePhone(as(d), token),
  removeDevice: (id) => store.removePhone(id),
  setDeviceCert: (id, fp, until) => store.setPhoneCredential(id, fp, until),
  forgetDevice: (id) => servers.forgetDevice(id),
  certReplaced: (id, fp) => servers.certReplaced(id, fp),
  issueDeviceCert: (id, csr) => tls.issuePhoneCredential(id, csr),
  // tls.ts names its refusals as the apps read them; the pairing piece asks by the reason itself.
  tlsRefusal: (e) => (e instanceof tls.CertFault ? { code: e.code === 'cert_request_wrong' ? 'bad_csr' : 'no_tls', message: e.message } : null),
  broadcast: (msg) => hub.fanOut(msg),
  sendFile: (req, res, f, download, name) => files.serveChecked(req, res, as(f), download, name),
  log: (...parts) => log(...parts),
  dbg: (area, event, fields) => debugLine(area as Tag, event, fields as Fields),
})

// ── The snapshot, settings, agents, providers, account, files, the local API's own ──
const settingsPiece = openSettings({
  now: () => Date.now(),
  get machine() {
    return MACHINE
  },
  apiPort: LOOPBACK_PORT,
  version: APP_RELEASE,
  get home() {
    return process.env.HOME ?? ''
  },
  serverId: () => store.identity.id,
  machineName: () => computerName(),
  claudeVersion: () => claudeRelease(),
  claudeInstalledVersion: () => installedClaudeVersion(),
  claudeFound: () => knownClaude(),
  sdkState: () => sdkPresence(),
  hooksInstalled: () => hookSetupStatus().hooks.installed,
  timeZone: () => localZone(),
  battery: () => getPower(),
  platform: THIS_OS,
  unavailable: MISSING_HERE,
  has: (feature) => has(as(feature)),
  unavailableRefusal: (feature) => missingError(as(feature)),
  get settings() {
    return store.settings
  },
  saveSettings: () => store.storeSettings(),
  usage: () => hub.getAllowance(),
  listSessions: () => hub.listChats(),
  replacedSessions: () => replacedSessions(),
  pendingApprovals: () => hub.pendingPermits(),
  listProjects: () => listWorkspaces(),
  createProject: (name, git) => createWorkspace(name, git),
  listProviders: () => as(store.listBackends()),
  account: () => account.getIdentity(),
  lanInfo: () => lan.localnetInfo(),
  hasDeviceCert: (deviceId) => store.hasPhoneCredential(store.getPhone(deviceId)),
  appInfo: () => pairing.appInfo(),
  filesState: () => files.browseSetting(),
  updateView: () => updateView(),
  debugView: () => tracingOf(debugView()),
  codexState: () => codex.codexSummary(),
  claudeStartMode: () => startMode('claude'),
  updateNotice: (agent, version) => updateNotice(agent, version),
  listDevices: () => store.listPhones(),
  clientCount: () => hub.audienceSize(),
  apkInfo: () => pairing.apkInfo(),
  downloadTarget: (base) => pairing.downloadTarget(base),
  integrationStatus: () => hookSetupStatus(),
  installIntegration: () => setupIntegration(),
  uninstallIntegration: () => removeIntegration(),
  broadcast: (msg) => hub.fanOut(msg),
  log: (...parts) => log(...parts),
  dbg: (area, event, fields) => debugLine(area as Tag, event, fields as Fields),
  codexInstalled: () => codex.codexExecutable().ok,
  setCodexEnabled: (on) => void codex.switchCodex(on),
  sendCodexState: () => void codex.announceCodex(),
  setClaudeAgents: (on) => void setClaudeAgents(on),
  setLoginContinue: (on) => void setLoginContinue(on),
  setBrowseOutside: (on) => void files.setBeyondAllowed(on),
  setAutoUpdate: (on) => void setAutoUpdate(on),
  checkReleaseNow: () => checkReleaseNow(),
  setLanAccess: (on) => lan.setLocalnetAccess(on),
  debugHours: DEBUG_HOURS,
  setDebug: (on, hours, by) => tracingOf(setDebug(on, hours, by)),
  onDebugChange: (f) => onDebugChange(f),
  startAgentUpdates: (onChange, daily, notice) => startAgentUpdates(onChange, daily, notice),
  refreshCodexAccount: () => codex.refreshCodexIdentity(),
  codexModels: (fresh) => codex.codexLlms(fresh),
  refreshUsage: () => refreshAllowance(),
  activityPeriod: (text) => periodFrom(text),
  activityReport: (period) => ledger().report(as(period)),
  searchHistory: (query, stop) => searchHistory(query, stop),
  claudeModelsNow: () => claudeModelsNow(),
  claudeChoicesNow: () => claudeChoicesNow(),
  settingsReply: (models, claudeModels, claudeChoices) => settingsReply(as(models), {}, as(claudeModels), as(claudeChoices)),
  isRuleChange: (body) => isRuleChange(as(body)),
  changeRule: (body) => as(changeRule(as(body))),
  changeSetting: (body, models) => as(changeSetting(body, as(models))),
  undoChange: (body) => as(undoChange(body)),
  settingsForm: (agent, models) => settingsForm(agent, as(models)),
  changeFormSetting: (body, models) => as(changeFormSetting(body, as(models))),
  undoFormChange: (body) => as(undoFormChange(body)),
  versionRoute: (path, method, url, res, json, deps) => versionRoute(path, method, url, res, json, deps),
  mcpRoute: (path, method, url, res, json, deps) => mcpRoute(path, method, url, res, json, deps),
  extrasRoute: (path, method, url, res, json, deps) => extrasRoute(path, method, url, res, json, deps),
  listModels: (provider) => listLlms(provider),
  listCommands: (folder) => listShortcuts(folder),
  allowedPath: (p) => files.openablePath(p),
  exists: (p) => existsSync(p),
  editProvider: (body, id) => as(providerCause(() => store.editBackend(body, id))),
  deleteProvider: (id) => store.deleteBackend(id),
  findProvider: (id) => as(store.findBackend(id)),
  cleanBaseUrl: (raw) => providerCause(() => store.cleanBaseUrl(raw)),
  cleanKey: (raw) => providerCause(() => store.cleanKey(raw) ?? null),
  openRouterUrl: store.OPENROUTER_URL,
  checkProvider: (o) => as(checkBackend(as(o))),
  hasBalance: (p) => canAskCredit(as(p)),
  checkBalance: (id, now) => as(askBalance(id, now)),
  providerSaved: (id, newKey) => backendSaved(id, newKey),
  clearProviderStatus: (id) => account.clearBackendStatus(id),
  noteProviderRemoved: (id) => account.noteBackendRemoved(id),
  providerKeyRefused: (id, text) => account.backendKeyRefused(id, text),
  requestCheck: () => account.askSigninCheck(),
  // The settings piece asks in its own words; the account (account.ts) takes the wire's place and way.
  startLogin: (where, o) => (account.startSignin as (w: string, x: object) => unknown)(where === 'mac' ? 'computer' : 'handset', { ...o, method: o.method === 'console' ? 'console' : 'plan_signin' }),
  cancelLogin: () => account.cancelSignin(),
  sendLoginCode: (code) => account.submitSigninCode(code),
  maxAttachment: attach.MAX_ATTACHMENT,
  saveAttachment: (name, body) => attach.saveEnclosure(name, body),
  maxClientLog: clientLogs.MAX_CLIENT_LOG,
  isClientLogType: (type) => clientLogs.isClientLogType(type),
  takeClientLogSlot: (deviceId) => clientLogs.takeClientLogSlot(deviceId),
  saveClientLog: async (deviceId, body) => {
    const l = await clientLogs.saveClientLog(deviceId, body)
    return { location: l.path, handle: l.name, byteCount: l.size, moment: l.at }
  },
  listDir: (p) => files.readFolder(p),
  listFolders: (p, hidden) => files.listFolders(p, hidden),
  downloadMax: files.DOWNLOAD_MAX,
  fileFor: (p, max) => files.documentFor(p, max),
  sendChecked: (req, res, f, download) => files.serveChecked(req, res, as(f), download),
  // services.ts takes the share link's body and gives its answer under its own names: the wire's are made here.
  createPreview: (body, base) => {
    const b = (body ?? {}) as { location?: string; listenOn?: number }
    try {
      return { link: openPeek({ path: b.location, port: b.listenOn }, base).url }
    } catch (e) {
      const err = e as { code?: string }
      if (typeof err.code === 'string' && err.code in PREVIEW_CODES) err.code = PREVIEW_CODES[err.code]
      throw e
    }
  },
})

// ── Sending to a session, starting one, its model, effort and provider ──
const sending = openSending({
  now: () => Date.now(),
  get machine() {
    return MACHINE
  },
  // An isolated start never runs as a `claude agents` job or through the SDK: always a shared terminal, in its container.
  claudeAgentsOn: () => !iso.startArmed() && !iso.isolatedSendOn() && store.settings.claudeAgents === true,
  exists: (p) => existsSync(p),
  isDir: (p) => isDir(p),
  getSession: (id) => as(hub.getChat(id)),
  sessionView: (id) => hub.listChats().find((s) => s.ref === id),
  upsertSession: (id, patch) => void hub.upsertChat(id, as(patch)),
  pendingApproval: (id) => hub.pendingPermits().some((a) => a.chatRef === id),
  isLiveTerminal: (id) => hub.isLiveTty(id),
  isRestarting: (id) => hub.comingBack(id),
  markRestarting: (id, pid, ms) => hub.flagRestart(id, pid, ms),
  clearRestarting: (id) => hub.unflagRestart(id),
  resolveSession: (id) => hub.settleChatPermits(id),
  endSessionAgents: (id) => agents.endChatWorkers(id),
  noteEffortSet: (id) => hub.noteEffortSet(id),
  // The sending piece makes its notices in the wire's names; the reader keeps events in its own (posts.ts).
  putEvent: (id, ev) => hub.putPost(id, as(postIn(ev))),
  switchedTo: (id) => hopOf(id).to ?? null,
  undelete: (id) => undelete(id),
  isSdk: (id) => store.runsInSdk(id),
  isCodex: (id) => codex.codexKnows(id),
  getManaged: (id) => as(store.managedFor(id)),
  saveManaged: (m) => store.storeManaged(as(m)),
  setManagedProvider: (id, providerId) => store.setManagedBackend(id, providerId),
  needSdk: async () => void (await loadSdk()),
  runPrompt: (id, text, clientId) => {
    // The backstop: an isolated session never runs on this machine through the SDK, however it got here.
    if (iso.isIsolated(id)) throw new Refusal(409, 'isolated_unsupported', 'An isolated session runs only in its container.')
    return runner.deliverPrompt(id, text, undefined, clientId)
  },
  createRun: (o) => (iso.startArmed() || iso.isIsolated(o.forkFrom) ? terms.createSharedChat(o) : runner.createChat(as(o))),
  runIsBusy: (id) => runner.busyNow(id),
  setRunEffort: (id, effort) => runner.setEffort(id, as(effort)),
  prepareFork: (id, cwd, providerId, title) => {
    if (iso.isIsolated(id)) throw new Refusal(409, 'isolated_unsupported', 'An isolated session can’t be forked to run outside its container.')
    return runner.readyFork(id, cwd, providerId, as(title))
  },
  sharedTerminalsAvailable: () => terms.sharedTtysReady(),
  // An isolated session's hooks come over its own socket, so the server's hooks in ~/.claude aren't needed for it.
  hooksInstalled: () => iso.startArmed() || iso.isolatedSendOn() || hookSetupStatus().hooks.installed,
  termOf: (id) => terms.ttyOf(id),
  attachDrifted: (term, id) => terms.attachDrifted(term, id),
  agentJobOf: (id) => hub.agentJobOf(id),
  attachAgentsTerm: (id, cwd, job) => terms.attachAgentsTerm(id, cwd, job),
  ranAsJob: (path) => ranAsJob(path),
  createSharedTerminal: (o) => terms.createSharedChat(follow.start(o)),
  createAgentsJob: (o) => terms.createAgentsSession(o),
  typeInto: (term, text, replace, clientId) => terms.enterText(term, text, replace, clientId),
  pressKeys: (term, keys) => void terms.pushKeys(term, keys),
  typeContinue: (io, text) => typeCarryOn(as(io), text),
  continueText: (id) => continueText(id),
  typeAsking: (term, kind, command, confirm) => (kind === 'model' ? keepDefaultAround(command, () => typeAsking(term, kind, command, confirm)) : typeAsking(term, kind, command, confirm)),
  endTermAndWait: (term) => terms.endTtyAndWait(term),
  termChildPid: (term) => terms.ttyChildPid(term),
  scanTerms: () => terms.scanTtys(),
  promptCodex: (id, text, clientId) => codex.askCodex(id, text, clientId),
  resumeCodex: (id) => codex.resumeCodex(id),
  codexModels: () => as(codex.codexLlms()),
  setCodexModel: (id, model, effort) => codex.setCodexLlm(id, model, effort),
  isCodexMode: (mode) => codex.isCodexSandbox(mode),
  codexInstalled: () => codex.codexExecutable().ok,
  claudeHere: () => settingsPiece.claudeHere(),
  createCodexSession: (o) => codex.createCodexChat(as(o)),
  // The send piece reads a provider in the wire's names (providerToWire drops any key), and a model's price in its
  // own (input, output), as its host type has it.
  findProvider: (id) => as(providerToWire(store.findBackend(id))),
  getProvider: (id) => as(providerToWire(store.getBackend(id))),
  listModels: async (providerId) => (await listLlms(providerId)).map((list) => ({ ...list, llms: list.llms.map(sendPrice) })) as never,
  isClaudeEffort: (v): v is string => store.isClaudeEffort(v),
  bypassBlockedByRoot: () => bypassRefusedForRoot(),
  allowedPath: (p) => files.openablePath(p),
  folderOpens: (p) => files.folderReachable(p),
  // A folder Claude Code hasn't trusted: answered Yes for the person who confirmed it (folder-trust.ts).
  trustWorkspace: (folder) => trustWorkspace(folder),
  createProject: (name, git) => ({ path: createWorkspace(name, git).location }),
  attachDir: attach.ENCLOSURE_DIR,
  attachmentFile: (p) => !!attach.enclosurePath(p),
  withAttachments: (text, list) => attach.withEnclosures(text, list),
  hold: (id, text, clientId) => hold(id, text, clientId),
  heldCount: (id) => heldOf(id).length,
  rebuildingQueue: (id) => rebuildingQueue(id),
  kickHeld: (id) => kickHeld(id),
  isImmediateCommand: (text) => isImmediateCommand(text),
  waitsInQueue: (text) => waitsInQueue(text),
  splitCommand: (text) => splitCommand(text),
  clearedTo: (id) => clearedTo(id),
  noteCleared: (id) => noteCleared(id),
  unnoteCleared: (id) => unnoteCleared(id),
  wentOn: (id) => wentOn(id),
  noteInbound: (call, via) => noteInbound({ deviceId: call.deviceId, local: call.admin }, via),
})

/** The menu up in an isolated session's terminal: on its record (terms.ts, watchDialogs), or still only on its screen while an app's ask for the same is open. */
const isolatedMenu = async (id: string) => {
  const s = hub.getChat(id)
  if (!s?.tty || s.dialog) return s?.dialog ?? null
  return hub.pendingPermits().some((p) => p.chatRef === id) ? terms.menuShown(s.tty.ref) : null
}
/** Picks [choice] (from 0) in that terminal, only if [menu] is still the one on its screen (the answer reads the screen again first). */
const isolatedPick = async (id: string, menu: string, choice: number) => {
  const term = hub.getChat(id)?.tty?.ref
  return !!term && (await terms.pickInDialog(term, menu, { choice })).ok
}

// ── Voice typing through this server (speech.ts) ──
const speechPrefs = () => store.settings as { speechAt?: unknown }
const speechOwn = speechFiles({ dir: join(STATE_DIR, 'speech'), log })
const speech = openSpeech({
  files: speechOwn,
  engine: speechEngine({ home: speechOwn.home, log }),
  at: () => { const a = speechPrefs().speechAt; return typeof a === 'string' && a ? a : null },
  setAt: (at) => {
    if (at === null) delete speechPrefs().speechAt
    else speechPrefs().speechAt = at
    store.storeSettings()
  },
  log,
})

// ── Sessions on Default, restarted on the newest default (follow-default.ts) ──
/** What the owner's Default is on the subscription: their own saved one, null where that's Claude Code's; and the model it runs. */
const defaultOf = (list: Awaited<ReturnType<typeof listLlms>>[number]['llms']) => {
  const own = list.find((o) => o.setTo === null)?.llm ?? null
  const set = claudeSetDefault(list)
  return !set || set.llm === own ? { value: null, llm: own } : { value: set.setTo, llm: set.llm }
}
const followPrefs = () => store.settings as { followDefaultLlm?: boolean }
const follow = openFollowDefault({
  isOn: () => followPrefs().followDefaultLlm === true,
  setOn: (on) => {
    if ((followPrefs().followDefaultLlm === true) === on) return
    followPrefs().followDefaultLlm = on
    store.storeSettings()
    log('sessions on Default follow it when restarted:', on ? 'on' : 'off')
  },
  jobsDir: join(CLAUDE_DIR, 'jobs'),
  session: (id) => {
    const s = hub.getChat(id)
    return s ? { llm: s.llm ?? null, transcriptPath: s.transcriptPath ?? null, backendRef: s.backendRef ?? null } : null
  },
  isCodex: (id) => codex.codexKnows(id),
  startedOn: (id) => {
    const m = store.managedFor(id)
    return m ? m.model ?? null : undefined
  },
  sessionOfJob: (job) => hub.listChats().find((s) => hub.agentJobOf(s.ref) === job)?.ref ?? null,
  target: async () => {
    // Asked afresh: the list kept can be from before the update. No answer: the model isn't known, only what to pass.
    const heard = await refreshShortcuts(HOME).then(() => true, () => false)
    const to = defaultOf((await listLlms('anthropic'))[0]?.llms ?? [])
    return heard ? to : { ...to, llm: null }
  },
  switchJob: async (id, value) => {
    const s = hub.getChat(id)
    const job = hub.agentJobOf(id)
    if (!s || !job) throw new Error('its job is gone')
    let term = terms.ttyOf(id)
    if (!term || terms.attachDrifted(term, id)) term = await terms.attachAgentsTerm(id, s.workFolder, job)
    await sending.setSessionModel(id, { llm: value, okToSwitch: true }, term ?? null, true)
  },
  sleep: (ms) => new Promise((done) => setTimeout(done, ms)),
  log,
})

// ── A session's other routes ─────────────────────────────────────────────
const sessionRoutes = openSessionRoutes({
  get machine() {
    return MACHINE
  },
  claudeAgentsOn: () => store.settings.claudeAgents === true,
  log: (...parts) => log(...parts),
  broadcast: (msg) => hub.fanOut(msg),
  getSession: (id) => as(hub.getChat(id)),
  listSessions: () => as(hub.listChats()),
  sessionView: (id) => hub.listChats().find((s) => s.ref === id),
  upsertSession: (id, patch) => void hub.upsertChat(id, as(patch)),
  // The routes get a session's events in the wire's names (posts.ts); the reader keeps its own.
  events: (rec) => as(postsOut(hub.readerFor(as(rec)).events)),
  tail: (text, max) => tail(text, max),
  pendingApproval: (id) => hub.pendingPermits().some((a) => a.chatRef === id),
  isLiveTerminal: (id) => hub.isLiveTty(id),
  isSdk: (id) => store.runsInSdk(id),
  isCodex: (id) => codex.codexKnows(id),
  isCodexMode: (mode) => codex.isCodexSandbox(mode),
  getManagedModel: (id) => store.managedFor(id)?.model ?? null,
  removeFromHome: (id, pid, leaveOpen) => hub.removeFromHome(id, pid, leaveOpen),
  backgroundRunning: (id) => agents.detachedRunning(id),
  termOf: (id) => terms.ttyOf(id),
  attachDrifted: (term, id) => terms.attachDrifted(term, id),
  agentJobOf: (id) => hub.agentJobOf(id),
  attachAgentsTerm: (id, cwd, job) => terms.attachAgentsTerm(id, cwd, job),
  endTermAndWait: (term) => terms.endTtyAndWait(term),
  agentJobCommand: (verb, job) => (verb === 'respawn' ? follow.respawnJob(job, () => agentJobCommand(verb, job)) : agentJobCommand(verb, job)),
  pressKeys: (term, keys) => void terms.pushKeys(term, keys),
  answerMenu: (term, menuId, pick) => terms.pickInDialog(term, menuId, pick),
  switchTermMode: (term, mode) => terms.changeTtyMode(term, mode),
  terminalTicket: (term, deviceId) => terms.ttyTicket(term, deviceId),
  openOnComputer: (term) => terms.openOnComputer(term),
  interruptRun: (id) => runner.halt(id),
  setRunMode: (id, mode) => runner.changeMode(id, as(mode)),
  ensureCodexHistory: (id) => codex.loadCodexPast(id),
  // Where Codex's new name is kept, in the wire's words: codex stays, nebrio is this_app (the rename answer's rows).
  renameCodex: async (id, name) => nameKeptIn(await codex.renameCodex(id, name)),
  interruptCodex: (id) => codex.haltCodex(id),
  removeCodex: (id) => codex.removeCodex(id),
  openCodexTerminal: (id) => terms.openCodexTty(id),
  setCodexMode: (id, mode) => codex.setCodexSandbox(id, as(mode)),
  codexSessionUsage: (rec) => codex.codexChatSpend(as(rec)),
  promptSession: (id, text, o) => sending.promptSession(id, text, o),
  // A rename waits in the held line (held.ts) behind anything held, or while the prompt isn't free by the held
  // prompts' own rule; not where only a terminal Nebrio doesn't hold is missing: the sending piece refuses that.
  renameWaits: (id) => {
    const ready = sending.heldReady(id, '/rename')
    if (ready === 'ended') return false
    if (heldOf(id).length > 0) return true
    return ready === 'wait' && (terms.ttyOf(id) != null || hub.agentJobOf(id) != null)
  },
  holdRename: (id, name) => holdRename(id, name),
  renamed: (id, name) => {
    hub.upsertChat(id, { heading: name })
    forgetRename(id)
  },
  restartShared: (id) => follow.restartTerminal(id, () => sending.restartShared(id)),
  // The routes hand over a scheduled start in the store's names; the sending piece checks it in the wire's.
  checkScheduledStart: (ns, confirmed) => {
    if (ns === null || typeof ns !== 'object') return sending.checkScheduledStart(ns, confirmed)
    const r = sending.checkScheduledStart({ directory: ns.folder, engine: ns.agent, askMode: ns.permissionMode, heading: ns.title }, confirmed)
    return r !== null && typeof r === 'object' ? { folder: r.directory, agent: r.engine, permissionMode: r.askMode, title: r.heading } : r
  },
  // A scheduled message's files come as uploads (the later routes' rows), as a prompt's do: the sending piece reads them so.
  attachedFiles: (body, known) => sending.attachedFiles(body, known),
  continuesIn: (id) => sending.continuesIn(id),
  tooLate: (id) => sending.tooLate(id),
  sharedTerminals: () => sending.sharedTerminals(),
  sessionMcp: (cwd) => sessionMcp(cwd),
  sessionMcpLive: (id, o) => sessionMcpLive(id, o),
  sessionMcpTools: (id, name) => sessionMcpTools(id, name),
  sessionMcpAct: (id, action, name) => as(sessionMcpAct(id, action, name)),
  listAgents: (id) => agents.listWorkers(id),
  validAgentId: (id) => agents.validWorkerId(id),
  agentEvents: (id, agentId, limit, after) => {
    const r = agents.workerPosts(id, agentId, limit, after) as { posts?: unknown } | null
    return r && r.posts !== undefined ? { ...r, posts: postsOut(r.posts) } : r
  },
  // The usage piece reads a session in the server's own names.
  sessionUsage: (rec) => chatSpend({ id: rec.ref, transcriptPath: rec.transcriptPath, providerId: rec.backendRef ?? 'anthropic', model: rec.llm ?? null }),
  todosOf: (events) => tasksOf(as((events as unknown[]).map(postIn))),
  rewindTo: (rec, eventId, shared) => backtrackTo(as(rec), eventId, shared),
  changesOf: (cwd, wrote, all) => editsOf(cwd, wrote, all),
  diffOf: (cwd, path) => patchOf(cwd, path),
  toolPath: (name, input) => toolTarget(name ?? '', as(input)) ?? null,
  previewSwitch: (id, to, context) => dryRunMove(id, to, as(context)),
  commitSwitch: (id, body) => commitMove(id, body),
  setAutoContinue: (id, on) => setKeepGoing(id, on),
  blockedList: (id) => blockedWire(id),
  retryBlocked: (id, blockedId, send) => retryBlocked(id, blockedId, send),
  dismissBlocked: (id, blockedId) => dismissBlocked(id, blockedId),
  asideOf: (id) => asideOf(id),
  askAside: (id, question) => askAside(id, question),
  sessionRules: (id) => [...hub.sessionAllowedTools(id), ...hub.sessionAlwaysRules(id)],
  rulesInEffect: (cwd, session) => as(rulesForPhones(rulesInEffect(cwd, session))),
  maskRule: (rule) => maskedRule(rule).shown,
  allowSeveral: (id, askIds, by) => {
    const r = hub.allowSeveral(id, askIds, by)
    return r ? { granted: r.allowed, vanished: r.gone } : null
  },
  readAlwaysChoice: (body) => readAlwaysChoice(body),
  answerApproval: (id, ans, by) => hub.settlePermit(id, as(ans), by),
  noteDecision: (call) => noteDecision({ deviceId: call.deviceId, local: call.admin }),
  holdsIt: (id, heldId) => holdsIt(id, heldId),
  editHeld: (id, heldId, text) => editHeld(id, heldId, text),
  setHeldEditing: (id, heldId, on) => setHeldEditing(id, heldId, on),
  removeHeld: (id, heldId) => removeHeld(id, heldId),
  takeFromQueue: (id, queueId, mode) => as(takeFromQueue(id, queueId, mode)),
  deferred: () => as(deferred()),
  deferredView: (item) => as(deferredView(as(item))),
  editedText: (item, text, list) => editedText(as(item), text, list),
  sendNow: (id) => as(sendNow(id)),
  withAttachments: (text, list) => attach.withEnclosures(text, list),
  deferredRefusal: (e) => (e instanceof DeferredError ? { code: e.code, message: e.message } : null),
})

// ── The legacy door: what the apps of protocol 1 are told (legacy-door.ts) ──
const door = openDoor({
  serverId: () => store.identity.id,
  machineName: () => computerName(),
  machine: MACHINE,
  version: APP_RELEASE,
  platform: THIS_OS,
  appInfo: () => pairing.appInfo(),
  pingMs: () => wsTiming.pingMs,
})

// ── Saved accounts (docs/PROTOCOL.md, "Saved accounts") ───────────────────
// Claude Code's and Codex's sign-ins kept under the server's own data, and the live one swapped for another. A running session of an
// engine is any session of it that hasn't ended or failed, isolated ones apart: their sign-in is their own token, not this one.
const savedLogins = openLogins({
  dir: join(STATE_DIR, 'logins'),
  places: { claudeDir: CLAUDE_DIR, claudeConfig: claudeConfigFile(), codexHome: codexHome() },
  platform: process.platform,
  env: process.env,
  installed: (engine) => (engine === 'claude' ? knownClaude() !== null : codex.codexExecutable().ok),
  running: (engine) => hub.listChatRecs().filter((r) => hub.isCodexChat(r) === (engine === 'codex') && !iso.isIsolated(r.ref) && !['ended', 'error'].includes(ownState(r.condition) ?? '')).length,
  now: () => Date.now(),
  log: (...parts) => log(...parts),
})

// ── The listeners ────────────────────────────────────────────────────────
/** One of the server's own one-off runs, or a `claude -p` or Agent SDK run it didn't start: nobody there to ask or agree. */
const isNobodys = (id: string): boolean => hub.isQuietChat(id) || hub.headlessHook(id)

const servers = openServers({
  apiPort: LOOPBACK_PORT,
  localPort: CLI_PORT,
  protocol: WIRE_VERSION,
  get machine() {
    return MACHINE
  },
  machineName: () => computerName(),
  get adminToken() {
    return store.ownerToken
  },
  deviceForToken: (token) => store.phoneForToken(token),
  lanDevice: (socket) => {
    const d = lan.localnetPhone(socket)
    return d ? { id: d.id, certFingerprint: d.certFingerprint ?? '' } : null
  },
  startLan: (onRequest, onUpgrade) => lan.startLocalnet(onRequest, onUpgrade),
  stopLan: () => lan.stopLocalnet(),
  sessionExists: (id) => !!hub.getChat(id),
  wasReplaced: (id) => !!replacedOf(id),
  replacement: (id) => wentOn(id),
  openRoutes: [pairing.open],
  pairedRoutes: [pairing.paired, settingsPiece.routes, statusRoute, isolatedStartRoute({ next: sending.routes, on: () => isolatedOn(), localNetwork: () => localNetworkOn() }), isolatedChatRoute({ next: [sending.routes, sessionRoutes] }), isolatedSetupRoute, follow.route, speech.route, isolatedQueueRoute, isolatedChecksRoute({ running: (id) => iso.liveRuns().some((r) => r.ids.includes(id)) }), accountsRoute(savedLogins), isolatedReviewRoute({ running: (id) => iso.liveRuns().some((r) => r.ids.includes(id)), placeFor: iso.gitPlaceFor, folderOf: (id) => hub.getChat(id)?.workFolder ?? null, log }), sending.routes, sessionRoutes],
  localRoutes: [pairing.local, settingsPiece.local, isolatedCommandRoute({
    next: sending.routes,
    // Only ever typed into the session's own terminal, in its container.
    send: (id, text) => iso.duringIsolatedSend(() => sending.promptSession(id, text, { noFork: true, typeOnly: true })),
    condition: (id) => hub.getChat(id)?.condition ?? null,
    isSession: (id) => !!hub.getChat(id),
    menu: isolatedMenu,
    pick: isolatedPick,
    log: (...parts) => log(...parts),
  }), isolatedLocalRoute],
  servePreview: (req, res, token, rest, setCookie) => servePeek(req, res, token, rest, setCookie),
  hookPathOk: (path) => hookSecretOk(path),
  // A session's start is only answered, with the isolated sessions' note or nothing: no record is made or moved by it.
  // A sub-agent sent to an isolated session (iso/instead.ts) is recorded as any tool call, and then answered with the deny.
  handleHook: async (ev, req, res) => {
    if (isSessionStart(ev)) return startAnswer({ isIsolated: iso.isIsolated, isNobodys, log }, ev)
    const back = sentBack({
      isIsolated: iso.isIsolated, isNobodys, canStart: startWouldGo, log,
      isCodex: (id) => { const r = hub.getChat(id); return !!r && hub.isCodexChat(r) },
    }, ev)
    const answered = await onHookCall(ev, req, res)
    return back ?? answered
  },
  qaPage: () => qaHtml(),
  qaState: () => qaNow(),
  qaSave: (body) => qaStore(body),
  qaShot: (target, bytes, type) => qaPicture(target, bytes, type),
  qaShotPath: (name) => qaPicturePath(name),
  sendFile: (res, path) => serveDocument(res, path),
  appInfo: () => pairing.appInfo(),
  legacy: (call) => door.legacy(call),
  legacyFeed: (ws, device, admin) => door.legacyFeed(ws, device, admin),
  legacyRefusal: () => door.legacyRefusal(),
  snapshot: (deviceId) => settingsPiece.snapshot(deviceId),
  addClient: (c) => hub.joinClient(c),
  redeemTicket: (ticket) => terms.cashTicket(ticket),
  speech: (ws) => speech.live(ws),
  relayPhone: (term, ws, cols, rows) => terms.bridgePhone(term, ws, cols, rows),
  started: () => {
    settingsPiece.start()
    return pairing.watchApp()
  },
  log: (...parts) => log(...parts),
  debugOn: () => debugOn(),
  dbg: (area, event, fields) => debugLine(area as Tag, event, fields as Fields),
  dbgError: (area, event, err, fields) => debugError(area as Tag, event, err, fields as Fields),
  exit: (code) => process.exit(code),
})

// What a session's held prompts, a scheduled message and switching agents borrow from sending.
swapShared(() => sending.sharedTerminals())
// A pending rename once typed: the session takes the name at once, as the rename route does for one typed now.
useHeldOps({ ...sending.heldOps, renamed: (id, name) => void hub.upsertChat(id, { heading: name }) })
useDeferredOps(sending.deferredOps)
hub.tapFanOut((msg) => sending.onBroadcast(msg))

// ── The names the daemon and its tests import ────────────────────────────
/** Starts the listeners (the local-network one too); the function returned closes them. */
export function openListeners(): () => Promise<void> {
  const started = servers.start()
  // Isolated sessions: what outlived a restart is taken back or swept, then the runs are followed.
  connectIsolated(started)
  // Only where isolated sessions are on or have run: no docker command otherwise.
  if (isolatedOn() || existsSync(RUNS_DIR)) setTimeout(() => {
    void iso.adoptOrSweep().then(
      (r) => (r.adopted + r.swept > 0 ? log('isolated sessions at start: taken back', r.adopted, 'swept', r.swept) : undefined),
      (e) => log('isolated sweep failed', e instanceof Error ? e.message : e),
    )
  }, 3000).unref()
  iso.startTicking()
  return async () => {
    iso.stopTicking()
    await started.close()
  }
}

/** What isolated sessions need of the rest of the server (iso/sessions.ts). */
function connectIsolated(started: { apiPort: number; localPort: number }): void {
  dropRetiredSettings()
  iso.connectIso({
    knownSession: (id) => !!hub.getChat(id),
    handleHook: (ev, req, res) => onHookCall(ev, req, res),
    update: (id, patch) => void hub.upsertChat(id, as(patch)),
    condition: (id) => hub.getChat(id)?.condition ?? null,
    heading: (id) => hub.getChat(id)?.heading ?? null,
    hasPending: (id) => hub.pendingPermits().some((a) => a.chatRef === id),
    held: (id) => !!terms.ttyOf(id),
    setting: (name) => (store.settings as Record<string, unknown>)[name],
    // What this server listens on now: its API, its local API and its local route (the bound port; a port given to
    // NEBRIO_ADVERTISE belongs to another machine).
    ownPorts: () => {
      const ports = [started.apiPort, started.localPort]
      if (lan.LOCALNET_PORT > 0) ports.push(lan.LOCALNET_PORT)
      const info = lan.localnetInfo()
      if (info && lan.advertised()?.port == null) ports.push(info.listenOn)
      return ports
    },
    log: (...parts) => log(...parts),
    say: (id, content) => {
      if (hub.getChat(id)) hub.notice(id, content, 'warn')
    },
    // Only ever typed into the session's own terminal, in its container: the same as the command's `tell`.
    tell: (id, text) => iso.duringIsolatedSend(() => sending.promptSession(id, text, { noFork: true, typeOnly: true })),
    // What the server reads of Claude Code's one-time questions and answers for a run nobody reads along with (iso/notice.ts).
    menu: isolatedMenu,
    pick: isolatedPick,
    notify: (content) => hub.fanOut({ topic: 'notice.raised', notice: { ref: `no_${crypto.randomUUID()}`, routineRef: null, executionRef: null, handle: 'Isolated session', content, toward: 'handset', moment: Date.now(), checkFirst: null } }),
    // Its time is nearly up: the paired devices hear it once, with the warning typed into the session (iso/sessions.ts, warnOf).
    ending: (id, endBy) => hub.fanOut({ topic: 'isolated.ending', chatRef: id, endBy, moment: Date.now() }),
  })
}

/** The server setting that lets isolated sessions start (off unless the owner turns it on). */
const isolatedOn = (): boolean => (store.settings as Record<string, unknown>).isolated === true

/** The local API's `isolated` routes, for the `nebrio isolated` command (admin token only). */
async function isolatedLocalRoute(call: Exchange): Promise<boolean> {
  if (call.path !== '/api/isolated') return false
  if (!call.admin) throw new Refusal(401, 'admin_only', 'Only the server’s own command can do this.')
  refuseIsolatedHere()
  if (call.method === 'GET') {
    answer(call.res, 200, isolatedStatus())
    return true
  }
  if (call.method !== 'POST') return false
  const b = await call.body()
  if (b?.isOn !== true && b?.isOn !== false) throw new Refusal(400, 'bad_body', 'isOn is true or false.')
  ;(store.settings as Record<string, unknown>).isolated = b.isOn
  store.storeSettings()
  answer(call.res, 200, isolatedStatus())
  return true
}

function isolatedStatus(): Record<string, unknown> {
  return { isOn: isolatedOn(), hasImage: !!recordedImage(), hasToken: hasToken(), runCount: iso.liveRuns().length, ...commandStatus() }
}
export { wsTiming, spacedHex as groupedHex, RESEND_GUARD_MS as DEDUP_WINDOW_MS }
export const { startPairing: startEnrolment, cancelPairing: cancelEnrolment, downloadUrl: appUrl, downloadTarget: appTarget, appInfo: appFacts, announceApp, apkInfo: apkFacts } = pairing
export const { claudeHere: claudeOnServer, sendClaudeStartMode } = settingsPiece
export const { promptSession: promptChat, promptOrHold, heldReady, dedupSend: deliverOnce, moveSession: moveChat, setSessionModel: setChatLlm } = sending
