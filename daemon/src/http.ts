// Modified by Leonardo Merza, 2026. See NOTICE.
// The daemon's HTTP side, connected: the listeners and their gates (http/server.ts), pairing and the
// app's download (http/pairing.ts), sending to a session (http/send.ts), a session's other routes
// (http/sessions.ts), and the snapshot, settings and the rest (http/settings.ts). Those pieces were
// written from descriptions and are kept as they came; this file only hands each what it needs from
// the rest of the daemon and exports the names its callers import.
import { existsSync, statSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { API_PORT, LOCAL_PORT, SUPPORT, VERSION, claudeCached, claudeVersion, installedClaudeVersion, log, macName, randomToken, systemZone, tail } from './util.ts'
import * as store from './store.ts'
import * as hub from './hub.ts'
import * as lan from './lan.ts'
import * as tls from './tls.ts'
import * as terms from './terms.ts'
import * as runner from './runner.ts'
import * as codex from './codex-link.ts'
import { commitSwitch, previewSwitch, useShared } from './switch-link.ts'
import { linkOf } from './switch-book.ts'
import { undelete } from './deleted.ts'
import * as account from './account.ts'
import { handleHook, hookPathOk, installIntegration, integrationStatus, uninstallIntegration } from './hooks.ts'
import { createPreview, createProject, listProjects, sendFile, servePreview } from './services.ts'
import * as files from './files.ts'
import { qaPage, qaSave, qaShot, qaShotPath, qaState } from './qa.ts'
import * as attach from './attachments.ts'
import * as clientLogs from './client-logs.ts'
import * as agents from './agents.ts'
import { sessionMcp } from './agent-settings.ts'
import { sessionMcpAct, sessionMcpLive, sessionMcpTools } from './mcp-session.ts'
import { extrasRoute } from './agent-extras.ts'
import { startAgentUpdates, updateNotice, versionRoute } from './agent-update.ts'
import { mcpRoute } from './mcp-routes.ts'
import { changeSetting, settingsReply, undoChange } from './agent-settings-edit.ts'
import { changeFormSetting, settingsForm, undoFormChange } from './agent-settings-form.ts'
import { ledger, noteDecision, noteInbound } from './activity-link.ts'
import { periodFrom } from './activity/ledger.ts'
import { deferred, deferredView, editedText, sendNow, useDeferredOps } from './deferred-link.ts'
import { DeferredError } from './deferred/deferred.ts'
import { getBattery } from './battery.ts'
import { refreshUsage } from './usage-probe.ts'
import { changesOf, diffOf } from './changes.ts'
import { toolPath } from './normalize.ts'
import { startMode } from './start-modes.ts'
import { continueText, setAutoContinue, setLoginContinue, typeContinue } from './resume.ts'
import { blockedWire, dismissBlocked, retryBlocked } from './blocked.ts'
import { askAside, asideOf } from './aside.ts'
import { changeRule, isRuleChange } from './agent-rules.ts'
import { rulesForPhones, rulesInEffect } from './permission-rules.ts'
import { providerToWire } from './http/settings-wire.ts'
import { maskedRule } from './rule-text.ts'
import { readAlwaysChoice } from './always.ts'
import { checkBalance, hasBalance, providerSaved } from './balance.ts'
import { checkProvider } from './providers-check.ts'
import { claudeChoicesNow, claudeModelsNow, listModels } from './models.ts'
import { sessionUsage } from './session-usage.ts'
import { todosOf } from './todos.ts'
import { searchHistory } from './search.ts'
import { rewindTo } from './rewind.ts'
import { replacedOf, replacedSessions, wentOn } from './rewound.ts'
import { claudeSdk, sdkState } from './sdk.ts'
import { MACHINE, PLATFORM, RELEASES, UNAVAILABLE, bypassBlockedByRoot, has, unavailable } from './platform.ts'
import { editHeld, heldOf, hold, holdsIt, kickHeld, removeHeld, setHeldEditing, useHeldOps } from './held.ts'
import { clearedTo, noteCleared, unnoteCleared } from './cleared.ts'
import { rebuildingQueue, takeFromQueue } from './queue-edit.ts'
import { isImmediateCommand, listCommands, splitCommand, waitsInQueue } from './commands.ts'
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
import { groupedHex, openPairing } from './http/pairing.ts'
import { DEDUP_WINDOW_MS, openSending } from './http/send.ts'
import { openSessionRoutes } from './http/sessions.ts'
import { openSettings } from './http/settings.ts'
import { nameKeptIn } from './own-names.ts'

/** The pieces' records are the daemon's own under the pieces' narrower types. */
const as = <T>(v: unknown) => v as T
/** The store's provider refusals keep their codes (the hypernova command reads them); phones get the error.code rows' words. */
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
  apiPort: API_PORT,
  get machine() {
    return MACHINE
  },
  machineName: () => macName(),
  serverId: () => store.identity.id,
  version: VERSION,
  releasesUrl: RELEASES,
  apkPlaces: { own: join(SUPPORT, 'android', 'hypernova.apk'), bundled: join(here, '..', 'android', 'hypernova.apk'), devDir: join(here, '..', '..', 'dist') },
  env: (name) => process.env[name],
  randomToken: (bytes) => randomToken(bytes),
  knownSecret: (v) => knownSecret(v),
  // The pairing piece takes the listener's facts under its own names (the pairing link keeps its words).
  lanInfo: () => {
    const l = lan.lanInfo()
    return l ? { port: l.listenOn, addresses: l.ips, fingerprint: l.certHash } : null
  },
  serverFingerprint: () => tls.serverIdentity()?.fingerprint ?? null,
  advertised: () => lan.advertised(),
  pickLanAddress: (a) => lan.pickLanAddress(a),
  pairingAddresses: (a) => lan.pairingAddresses(a),
  lanOrigin: (a, port) => lan.lanOrigin(a, port),
  plainIp: (ip) => lan.plainIp(ip),
  pairAllowed: (ip) => lan.pairAllowed(ip),
  pairFailed: (ip) => lan.pairFailed(ip),
  listDevices: () => as(store.listDevices()),
  addDevice: (d, token) => store.addDevice(as(d), token),
  removeDevice: (id) => store.removeDevice(id),
  setDeviceCert: (id, fp, until) => store.setDeviceCert(id, fp, until),
  forgetDevice: (id) => servers.forgetDevice(id),
  certReplaced: (id, fp) => servers.certReplaced(id, fp),
  issueDeviceCert: (id, csr) => tls.issueDeviceCert(id, csr),
  // tls.ts names its refusals as the apps read them; the pairing piece asks by the reason itself.
  tlsRefusal: (e) => (e instanceof tls.TlsError ? { code: e.code === 'cert_request_wrong' ? 'bad_csr' : 'no_tls', message: e.message } : null),
  broadcast: (msg) => hub.broadcast(msg),
  sendFile: (req, res, f, download, name) => files.sendChecked(req, res, as(f), download, name),
  log: (...parts) => log(...parts),
  dbg: (area, event, fields) => debugLine(area as Tag, event, fields as Fields),
})

// ── The snapshot, settings, agents, providers, account, files, the local API's own ──
const settingsPiece = openSettings({
  now: () => Date.now(),
  get machine() {
    return MACHINE
  },
  apiPort: API_PORT,
  version: VERSION,
  get home() {
    return process.env.HOME ?? ''
  },
  serverId: () => store.identity.id,
  machineName: () => macName(),
  claudeVersion: () => claudeVersion(),
  claudeInstalledVersion: () => installedClaudeVersion(),
  claudeFound: () => claudeCached(),
  sdkState: () => sdkState(),
  hooksInstalled: () => integrationStatus().hooks.installed,
  timeZone: () => systemZone(),
  battery: () => getBattery(),
  platform: PLATFORM,
  unavailable: UNAVAILABLE,
  has: (feature) => has(as(feature)),
  unavailableRefusal: (feature) => unavailable(as(feature)),
  get settings() {
    return store.settings
  },
  saveSettings: () => store.saveSettings(),
  usage: () => hub.getUsage(),
  listSessions: () => hub.listSessions(),
  replacedSessions: () => replacedSessions(),
  pendingApprovals: () => hub.pendingApprovals(),
  listProjects: () => listProjects(),
  createProject: (name, git) => createProject(name, git),
  listProviders: () => as(store.listProviders()),
  account: () => account.getAccount(),
  lanInfo: () => lan.lanInfo(),
  hasDeviceCert: (deviceId) => store.hasDeviceCert(store.getDevice(deviceId)),
  appInfo: () => pairing.appInfo(),
  filesState: () => files.filesState(),
  updateView: () => updateView(),
  debugView: () => tracingOf(debugView()),
  codexState: () => codex.codexState(),
  claudeStartMode: () => startMode('claude'),
  updateNotice: (agent, version) => updateNotice(agent, version),
  listDevices: () => store.listDevices(),
  clientCount: () => hub.clientCount(),
  apkInfo: () => pairing.apkInfo(),
  downloadTarget: (base) => pairing.downloadTarget(base),
  integrationStatus: () => integrationStatus(),
  installIntegration: () => installIntegration(),
  uninstallIntegration: () => uninstallIntegration(),
  broadcast: (msg) => hub.broadcast(msg),
  log: (...parts) => log(...parts),
  dbg: (area, event, fields) => debugLine(area as Tag, event, fields as Fields),
  codexInstalled: () => codex.codexBinary().ok,
  setCodexEnabled: (on) => void codex.setCodexEnabled(on),
  sendCodexState: () => void codex.sendCodex(),
  setClaudeAgents: (on) => void setClaudeAgents(on),
  setLoginContinue: (on) => void setLoginContinue(on),
  setBrowseOutside: (on) => void files.setBrowseOutside(on),
  setAutoUpdate: (on) => void setAutoUpdate(on),
  checkReleaseNow: () => checkReleaseNow(),
  setLanAccess: (on) => lan.setLanAccess(on),
  debugHours: DEBUG_HOURS,
  setDebug: (on, hours, by) => tracingOf(setDebug(on, hours, by)),
  onDebugChange: (f) => onDebugChange(f),
  startAgentUpdates: (onChange, daily, notice) => startAgentUpdates(onChange, daily, notice),
  refreshCodexAccount: () => codex.refreshCodexAccount(),
  codexModels: (fresh) => codex.codexModels(fresh),
  refreshUsage: () => refreshUsage(),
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
  listModels: (provider) => listModels(provider),
  listCommands: (folder) => listCommands(folder),
  allowedPath: (p) => files.allowedPath(p),
  exists: (p) => existsSync(p),
  editProvider: (body, id) => as(providerCause(() => store.editProvider(body, id))),
  deleteProvider: (id) => store.deleteProvider(id),
  findProvider: (id) => as(store.findProvider(id)),
  cleanBaseUrl: (raw) => providerCause(() => store.cleanBaseUrl(raw)),
  cleanKey: (raw) => providerCause(() => store.cleanKey(raw) ?? null),
  openRouterUrl: store.OPENROUTER_URL,
  checkProvider: (o) => as(checkProvider(as(o))),
  hasBalance: (p) => hasBalance(as(p)),
  checkBalance: (id, now) => as(checkBalance(id, now)),
  providerSaved: (id, newKey) => providerSaved(id, newKey),
  clearProviderStatus: (id) => account.clearProviderStatus(id),
  noteProviderRemoved: (id) => account.noteProviderRemoved(id),
  providerKeyRefused: (id, text) => account.providerKeyRefused(id, text),
  requestCheck: () => account.requestCheck(),
  // The settings piece asks in its own words; the account (account.ts) takes the wire's place and way.
  startLogin: (where, o) => (account.startLogin as (w: string, x: object) => unknown)(where === 'mac' ? 'computer' : 'handset', { ...o, method: o.method === 'console' ? 'console' : 'plan_signin' }),
  cancelLogin: () => account.cancelLogin(),
  sendLoginCode: (code) => account.sendLoginCode(code),
  maxAttachment: attach.MAX_ATTACHMENT,
  saveAttachment: (name, body) => attach.saveAttachment(name, body),
  maxClientLog: clientLogs.MAX_CLIENT_LOG,
  isClientLogType: (type) => clientLogs.isClientLogType(type),
  takeClientLogSlot: (deviceId) => clientLogs.takeClientLogSlot(deviceId),
  saveClientLog: async (deviceId, body) => {
    const l = await clientLogs.saveClientLog(deviceId, body)
    return { location: l.path, handle: l.name, byteCount: l.size, moment: l.at }
  },
  listDir: (p) => files.listDir(p),
  listFolders: (p, hidden) => files.listFolders(p, hidden),
  downloadMax: files.DOWNLOAD_MAX,
  fileFor: (p, max) => files.fileFor(p, max),
  sendChecked: (req, res, f, download) => files.sendChecked(req, res, as(f), download),
  // services.ts takes the share link's body and gives its answer under its own names: the wire's are made here.
  createPreview: (body, base) => {
    const b = (body ?? {}) as { location?: string; listenOn?: number }
    try {
      return { link: createPreview({ path: b.location, port: b.listenOn }, base).url }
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
  claudeAgentsOn: () => store.settings.claudeAgents === true,
  exists: (p) => existsSync(p),
  isDir: (p) => isDir(p),
  getSession: (id) => as(hub.getSession(id)),
  sessionView: (id) => hub.listSessions().find((s) => s.ref === id),
  upsertSession: (id, patch) => void hub.upsertSession(id, as(patch)),
  pendingApproval: (id) => hub.pendingApprovals().some((a) => a.chatRef === id),
  isLiveTerminal: (id) => hub.isLiveTerminal(id),
  isRestarting: (id) => hub.isRestarting(id),
  markRestarting: (id, pid, ms) => hub.markRestarting(id, pid, ms),
  clearRestarting: (id) => hub.clearRestarting(id),
  resolveSession: (id) => hub.resolveSession(id),
  endSessionAgents: (id) => agents.endSessionAgents(id),
  noteEffortSet: (id) => hub.noteEffortSet(id),
  // The sending piece makes its notices in the wire's names; the reader keeps events in its own (posts.ts).
  putEvent: (id, ev) => hub.putEvent(id, as(postIn(ev))),
  switchedTo: (id) => linkOf(id).to ?? null,
  undelete: (id) => undelete(id),
  isSdk: (id) => store.isSdk(id),
  isCodex: (id) => codex.isCodex(id),
  getManaged: (id) => as(store.getManaged(id)),
  saveManaged: (m) => store.saveManaged(as(m)),
  setManagedProvider: (id, providerId) => store.setManagedProvider(id, providerId),
  needSdk: async () => void (await claudeSdk()),
  runPrompt: (id, text, clientId) => runner.sendPrompt(id, text, undefined, clientId),
  createRun: (o) => runner.createSession(as(o)),
  runIsBusy: (id) => runner.isRunning(id),
  setRunEffort: (id, effort) => runner.setEffort(id, as(effort)),
  prepareFork: (id, cwd, providerId, title) => runner.prepareFork(id, cwd, providerId, as(title)),
  sharedTerminalsAvailable: () => terms.sharedTerminalsAvailable(),
  hooksInstalled: () => integrationStatus().hooks.installed,
  termOf: (id) => terms.termOf(id),
  attachDrifted: (term, id) => terms.attachDrifted(term, id),
  agentJobOf: (id) => hub.agentJobOf(id),
  attachAgentsTerm: (id, cwd, job) => terms.attachAgentsTerm(id, cwd, job),
  ranAsJob: (path) => ranAsJob(path),
  createSharedTerminal: (o) => terms.createSharedSession(o),
  createAgentsJob: (o) => terms.createAgentsSession(o),
  typeInto: (term, text, replace, clientId) => terms.typeInto(term, text, replace, clientId),
  pressKeys: (term, keys) => void terms.pressKeys(term, keys),
  typeContinue: (io, text) => typeContinue(as(io), text),
  continueText: (id) => continueText(id),
  typeAsking: (term, kind, command, confirm) => (kind === 'model' ? keepDefaultAround(command, () => typeAsking(term, kind, command, confirm)) : typeAsking(term, kind, command, confirm)),
  endTermAndWait: (term) => terms.endTermAndWait(term),
  termChildPid: (term) => terms.termChildPid(term),
  scanTerms: () => terms.scanTerms(),
  promptCodex: (id, text, clientId) => codex.promptCodex(id, text, clientId),
  resumeCodex: (id) => codex.resumeCodex(id),
  codexModels: () => as(codex.codexModels()),
  setCodexModel: (id, model, effort) => codex.setCodexModel(id, model, effort),
  isCodexMode: (mode) => codex.isCodexMode(mode),
  codexInstalled: () => codex.codexBinary().ok,
  claudeHere: () => settingsPiece.claudeHere(),
  createCodexSession: (o) => codex.createCodexSession(as(o)),
  // The send piece reads a provider in the wire's names (providerToWire drops any key), and a model's price in its
  // own (input, output), as its host type has it.
  findProvider: (id) => as(providerToWire(store.findProvider(id))),
  getProvider: (id) => as(providerToWire(store.getProvider(id))),
  listModels: async (providerId) => (await listModels(providerId)).map((list) => ({ ...list, llms: list.llms.map(sendPrice) })) as never,
  isClaudeEffort: (v): v is string => store.isClaudeEffort(v),
  bypassBlockedByRoot: () => bypassBlockedByRoot(),
  allowedPath: (p) => files.allowedPath(p),
  folderOpens: (p) => files.folderOpens(p),
  createProject: (name, git) => ({ path: createProject(name, git).location }),
  attachDir: attach.ATTACH_DIR,
  attachmentFile: (p) => !!attach.attachmentFile(p),
  withAttachments: (text, list) => attach.withAttachments(text, list),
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

// ── A session's other routes ─────────────────────────────────────────────
const sessionRoutes = openSessionRoutes({
  get machine() {
    return MACHINE
  },
  claudeAgentsOn: () => store.settings.claudeAgents === true,
  log: (...parts) => log(...parts),
  broadcast: (msg) => hub.broadcast(msg),
  getSession: (id) => as(hub.getSession(id)),
  listSessions: () => as(hub.listSessions()),
  sessionView: (id) => hub.listSessions().find((s) => s.ref === id),
  upsertSession: (id, patch) => void hub.upsertSession(id, as(patch)),
  // The routes get a session's events in the wire's names (posts.ts); the reader keeps its own.
  events: (rec) => as(postsOut(hub.ensureParsed(as(rec)).events)),
  tail: (text, max) => tail(text, max),
  pendingApproval: (id) => hub.pendingApprovals().some((a) => a.chatRef === id),
  isLiveTerminal: (id) => hub.isLiveTerminal(id),
  isSdk: (id) => store.isSdk(id),
  isCodex: (id) => codex.isCodex(id),
  isCodexMode: (mode) => codex.isCodexMode(mode),
  getManagedModel: (id) => store.getManaged(id)?.model ?? null,
  removeFromHome: (id, pid, leaveOpen) => hub.removeFromHome(id, pid, leaveOpen),
  backgroundRunning: (id) => agents.backgroundRunning(id),
  termOf: (id) => terms.termOf(id),
  attachDrifted: (term, id) => terms.attachDrifted(term, id),
  agentJobOf: (id) => hub.agentJobOf(id),
  attachAgentsTerm: (id, cwd, job) => terms.attachAgentsTerm(id, cwd, job),
  endTermAndWait: (term) => terms.endTermAndWait(term),
  agentJobCommand: (verb, job) => agentJobCommand(verb, job),
  pressKeys: (term, keys) => void terms.pressKeys(term, keys),
  answerMenu: (term, menuId, pick) => terms.answerMenu(term, menuId, pick),
  switchTermMode: (term, mode) => terms.switchTermMode(term, mode),
  terminalTicket: (term, deviceId) => terms.terminalTicket(term, deviceId),
  openOnComputer: (term) => terms.openOnMac(term),
  interruptRun: (id) => runner.interrupt(id),
  setRunMode: (id, mode) => runner.setMode(id, as(mode)),
  ensureCodexHistory: (id) => codex.ensureCodexHistory(id),
  // Where Codex's new name is kept, in the wire's words: codex stays, hypernova is this_app (the rename answer's rows).
  renameCodex: async (id, name) => nameKeptIn(await codex.renameCodex(id, name)),
  interruptCodex: (id) => codex.interruptCodex(id),
  removeCodex: (id) => codex.removeCodex(id),
  openCodexTerminal: (id) => terms.openCodexTerminal(id),
  setCodexMode: (id, mode) => codex.setCodexMode(id, as(mode)),
  codexSessionUsage: (rec) => codex.codexSessionUsage(as(rec)),
  promptSession: (id, text, o) => sending.promptSession(id, text, o),
  restartShared: (id) => sending.restartShared(id),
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
  listAgents: (id) => agents.listAgents(id),
  validAgentId: (id) => agents.validAgentId(id),
  agentEvents: (id, agentId, limit, after) => {
    const r = agents.agentEvents(id, agentId, limit, after) as { posts?: unknown } | null
    return r && r.posts !== undefined ? { ...r, posts: postsOut(r.posts) } : r
  },
  // The usage piece reads a session in the server's own names.
  sessionUsage: (rec) => sessionUsage({ id: rec.ref, transcriptPath: rec.transcriptPath, providerId: rec.backendRef ?? 'anthropic', model: rec.llm ?? null }),
  todosOf: (events) => todosOf(as((events as unknown[]).map(postIn))),
  rewindTo: (rec, eventId, shared) => rewindTo(as(rec), eventId, shared),
  changesOf: (cwd, wrote, all) => changesOf(cwd, wrote, all),
  diffOf: (cwd, path) => diffOf(cwd, path),
  toolPath: (name, input) => toolPath(name ?? '', as(input)) ?? null,
  previewSwitch: (id, to, context) => previewSwitch(id, to, as(context)),
  commitSwitch: (id, body) => commitSwitch(id, body),
  setAutoContinue: (id, on) => setAutoContinue(id, on),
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
  answerApproval: (id, ans, by) => hub.answerApproval(id, as(ans), by),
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
  withAttachments: (text, list) => attach.withAttachments(text, list),
  deferredRefusal: (e) => (e instanceof DeferredError ? { code: e.code, message: e.message } : null),
})

// ── The legacy door: what the apps of protocol 1 are told (legacy-door.ts) ──
const door = openDoor({
  serverId: () => store.identity.id,
  machineName: () => macName(),
  machine: MACHINE,
  version: VERSION,
  platform: PLATFORM,
  appInfo: () => pairing.appInfo(),
  pingMs: () => wsTiming.pingMs,
})

// ── The listeners ────────────────────────────────────────────────────────
const servers = openServers({
  apiPort: API_PORT,
  localPort: LOCAL_PORT,
  protocol: WIRE_VERSION,
  get machine() {
    return MACHINE
  },
  machineName: () => macName(),
  get adminToken() {
    return store.adminToken
  },
  deviceForToken: (token) => store.deviceForToken(token),
  lanDevice: (socket) => {
    const d = lan.lanDevice(socket)
    return d ? { id: d.id, certFingerprint: d.certFingerprint ?? '' } : null
  },
  startLan: (onRequest, onUpgrade) => lan.startLan(onRequest, onUpgrade),
  stopLan: () => lan.stopLan(),
  sessionExists: (id) => !!hub.getSession(id),
  wasReplaced: (id) => !!replacedOf(id),
  replacement: (id) => wentOn(id),
  openRoutes: [pairing.open],
  pairedRoutes: [pairing.paired, settingsPiece.routes, statusRoute, sending.routes, sessionRoutes],
  localRoutes: [pairing.local, settingsPiece.local],
  servePreview: (req, res, token, rest, setCookie) => servePreview(req, res, token, rest, setCookie),
  hookPathOk: (path) => hookPathOk(path),
  handleHook: (ev, req, res) => handleHook(ev, req, res),
  qaPage: () => qaPage(),
  qaState: () => qaState(),
  qaSave: (body) => qaSave(body),
  qaShot: (target, bytes, type) => qaShot(target, bytes, type),
  qaShotPath: (name) => qaShotPath(name),
  sendFile: (res, path) => sendFile(res, path),
  appInfo: () => pairing.appInfo(),
  legacy: (call) => door.legacy(call),
  legacyFeed: (ws, device, admin) => door.legacyFeed(ws, device, admin),
  legacyRefusal: () => door.legacyRefusal(),
  snapshot: (deviceId) => settingsPiece.snapshot(deviceId),
  addClient: (c) => hub.addClient(c),
  redeemTicket: (ticket) => terms.redeemTicket(ticket),
  relayPhone: (term, ws, cols, rows) => terms.relayPhone(term, ws, cols, rows),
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
useShared(() => sending.sharedTerminals())
useHeldOps(sending.heldOps)
useDeferredOps(sending.deferredOps)
hub.tapBroadcast((msg) => sending.onBroadcast(msg))

// ── The names the daemon and its tests import ────────────────────────────
/** Starts the listeners (the local-network one too); the function returned closes them. */
export function startServers(): () => Promise<void> {
  const started = servers.start()
  return () => started.close()
}
export { wsTiming, groupedHex, DEDUP_WINDOW_MS }
export const { startPairing, cancelPairing, downloadUrl, downloadTarget, appInfo, announceApp, apkInfo } = pairing
export const { claudeHere, sendClaudeStartMode } = settingsPiece
export const { promptSession, promptOrHold, heldReady, dedupSend, moveSession, setSessionModel } = sending
