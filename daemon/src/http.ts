// Modified by Leonardo Merza, 2026. See NOTICE.
// Two HTTP servers on loopback: the phone API (phones reach the same routes through the LAN
// listener, lan.ts) and the local API for the `hypernova` command, Claude Code hooks and the testing checklist.
import { isImmediateCommand, listCommands, splitCommand, waitsInQueue } from './commands.ts'
import { createServer, type IncomingMessage, type ServerResponse } from 'node:http'
import { existsSync, statSync, readdirSync, readFileSync } from 'node:fs'
import { join, dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { WebSocketServer } from 'ws'
import { createHash } from 'node:crypto'
import { API_PORT, LOCAL_PORT, PROTOCOL, SUPPORT, VERSION, claudeCached, claudeVersion, findClaude, installedClaudeVersion, log, macName, randomToken, readJson, sha256, safeEqual, systemZone, tail } from './util.ts'
import type { Ev } from './normalize.ts'
import { adminToken, addDevice, deviceForToken, deleteProvider, editProvider, cleanBaseUrl, cleanKey, findProvider, getDevice, hasDeviceCert, identity, isSdk, listDevices, listProviders, removeDevice, setDeviceCert, settings, getManaged, saveManaged, saveSettings, setManagedProvider, OPENROUTER_URL, type ProviderSaved, getProvider, isClaudeEffort } from './store.ts'
import { advertised, lanDevice, lanInfo, lanOrigin, pairAllowed, pairFailed, pairingAddresses, pickLanAddress, plainIp, setLanAccess, startLan, stopLan } from './lan.ts'
import { TlsError, issueDeviceCert, serverIdentity } from './tls.ts'
import { addClient, agentJobOf, answerApproval, removeFromHome, broadcast, clearRestarting, resolveSession, clientCount, getSession, getUsage, isLiveTerminal, isRestarting, listSessions, markRestarting, noteEffortSet, pendingApprovals, upsertSession, ensureParsed } from './hub.ts'
import { createSession, interrupt, isRunning, prepareFork, sendPrompt, setEffort, setMode } from './runner.ts'
import { answerMenu, attachAgentsTerm, attachDrifted, createAgentsSession, createSharedSession, endTermAndWait, openCodexTerminal, openOnMac, pressKeys, redeemTicket, relayPhone, scanTerms, sharedTerminalsAvailable, switchTermMode, termChildPid, terminalTicket, termOf, typeInto } from './terms.ts'
import { typeAsking, type AskKind, type AskTyped } from './model-confirm.ts'
import { agentJobCommand, ranAsJob, setClaudeAgents } from './claude-agents.ts'
import { codexBinary, setCodexEnabled } from './codex-link.ts'
import { codexModels, codexSessionUsage, codexState, refreshCodexAccount, sendCodex } from './codex-link.ts'
import { isCodex, isCodexMode } from './codex-link.ts'
import { createCodexSession, ensureCodexHistory, interruptCodex, promptCodex, removeCodex, renameCodex, resumeCodex, setCodexMode, setCodexModel } from './codex-link.ts'
import { SwitchError, commitSwitch, previewSwitch, useShared } from './switch-link.ts'
import { linkOf } from './switch-book.ts'
import { undelete } from './deleted.ts'
import { cancelLogin, clearProviderStatus, getAccount, noteProviderRemoved, providerKeyRefused, requestCheck, sendLoginCode, startLogin } from './account.ts'
import { handleHook, hookPathOk, installIntegration, integrationStatus, uninstallIntegration } from './hooks.ts'
import { createPreview, createProject, listProjects, sendFile, servePreview } from './services.ts'
import { DOWNLOAD_MAX, allowedPath, fileFor, filesState, folderOpens, listDir, listFolders, sendChecked, setBrowseOutside } from './files.ts'
import { qaPage, qaSave, qaShot, qaShotPath, qaState } from './qa.ts'
import { ATTACH_DIR, MAX_ATTACHMENT, attachmentFile, saveAttachment, withAttachments } from './attachments.ts'
import { MAX_CLIENT_LOG, isClientLogType, saveClientLog, takeClientLogSlot } from './client-logs.ts'
import { agentEvents, backgroundRunning, endSessionAgents, listAgents, validAgentId } from './agents.ts'
import { sessionMcp } from './agent-settings.ts'
import { sessionMcpAct, sessionMcpLive, sessionMcpTools } from './mcp-session.ts'
import { extrasRoute } from './agent-extras.ts'
import { startAgentUpdates, updateNotice, versionRoute } from './agent-update.ts'
import { mcpRoute } from './mcp-routes.ts'
import { changeSetting, settingsReply, undoChange, type ModelList } from './agent-settings-edit.ts'
import { changeFormSetting, settingsForm, undoFormChange } from './agent-settings-form.ts'
import { ledger, noteDecision, noteInbound } from './activity-link.ts'
import { periodFrom } from './activity/ledger.ts'
import { deferred, deferredView, editedText, sendNow, useDeferredOps } from './deferred-link.ts'
import { DeferredError } from './deferred/deferred.ts'
import { getBattery } from './battery.ts'
import { refreshUsage } from './usage-probe.ts'
import { ChangeError, changesOf, diffOf } from './changes.ts'
import { toolPath } from './normalize.ts'
import { startMode } from './start-modes.ts'
import { ResumeError, continueText, setAutoContinue, setLoginContinue, typeContinue } from './resume.ts'
import { BlockedError, blockedList, dismissBlocked, retryBlocked } from './blocked.ts'
import { AsideError, askAside, asideOf } from './aside.ts'
import { changeRule, isRuleChange } from './agent-rules.ts'
import { rulesInEffect } from './permission-rules.ts'
import { maskedRule } from './rule-text.ts'
import { allowSeveral, sessionAllowedTools, sessionAlwaysRules } from './hub.ts'
import { AlwaysError, readAlwaysChoice, type AlwaysChoice } from './always.ts'
import { checkBalance, hasBalance, providerSaved } from './balance.ts'
import { checkProvider, type ProviderCheck } from './providers-check.ts'
import { claudeChoicesNow, claudeModelsNow, listModels } from './models.ts'
import { sessionUsage } from './session-usage.ts'
import { todosOf } from './todos.ts'
import { searchHistory } from './search.ts'
import { RewindError, rewindTo } from './rewind.ts'
import { replacedOf, replacedSessions, wentOn } from './rewound.ts'
import { SdkMissingError, claudeSdk, sdkState } from './sdk.ts'
import { MACHINE, PLATFORM, RELEASES, UNAVAILABLE, bypassBlockedByRoot, has, unavailable } from './platform.ts'
import { randomUUID } from 'node:crypto'
import { putEvent, tapBroadcast } from './hub.ts'
import { editHeld, heldOf, hold, holdsIt, kickHeld, removeHeld, setHeldEditing, useHeldOps, type HeldReady } from './held.ts'
import { clearedTo, noteCleared, unnoteCleared } from './cleared.ts'
import { rebuildingQueue, takeFromQueue } from './queue-edit.ts'
import { checkReleaseNow } from './releases.ts'
import { setAutoUpdate, updateView } from './server-update.ts'
import { DEBUG_HOURS, dbg, dbgError, debugOn, debugView, onDebugChange, setDebug } from './debug-log.ts'
import { knownSecret } from './debug-scrub.ts'

/**
 * `lan`: came in on the LAN listener (lan.ts), where the admin token counts for nothing and pairing
 * is limited.
 */
type Ctx = { req: IncomingMessage; res: ServerResponse; url: URL; local: boolean; deviceId: string | null; lan: boolean }
class HttpError extends Error {
  status: number
  code: string
  /** More fields for the error object (say, the text that's in the way). */
  extra?: Record<string, unknown>
  constructor(status: number, code: string, message: string, extra?: Record<string, unknown>) {
    super(message)
    this.status = status
    this.code = code
    this.extra = extra
  }
}

/** What only Claude Code sessions do (rewind, providers, auto-continue, terminal menus): docs/PROTOCOL.md, "Codex". */
const notForCodex = () => new HttpError(409, 'unsupported_for_agent', 'Codex sessions can’t do this.')
/**
 * Before a prompt goes to a session the daemon runs itself: Claude Code's SDK must be here (sdk.ts),
 * else 409 `sdk_missing`, said before anything is made or queued.
 */
async function needSdk(): Promise<void> {
  try {
    await claudeSdk()
  } catch (e) {
    if (e instanceof SdkMissingError) throw new HttpError(e.status, e.code, e.message)
    throw e
  }
}

function json(res: ServerResponse, status: number, body: unknown): void {
  const s = JSON.stringify(body)
  res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' })
  res.end(s)
}

async function readBody(req: IncomingMessage, limit = 2 * 1024 * 1024): Promise<Buffer> {
  const chunks: Buffer[] = []
  let size = 0
  for await (const c of req) {
    size += c.length
    if (size > limit) throw new HttpError(413, 'too_large', 'That is too large.')
    chunks.push(c as Buffer)
  }
  return Buffer.concat(chunks)
}
/**
 * Codex's models for the agents' settings, or null when they can't be had soon: Codex off, not
 * connected, or slow. Then its Model row stays view-only rather than holding the whole reply up.
 */
async function settingsModels(): Promise<ModelList> {
  let timer: NodeJS.Timeout | undefined
  const late = new Promise<null>((resolve) => {
    timer = setTimeout(() => resolve(null), 3000)
  })
  try {
    return await Promise.race([codexModels().catch(() => null), late])
  } finally {
    clearTimeout(timer)
  }
}

/** Each agent's models for its settings: Claude Code's `/model` list (never waits), Codex's as above. */
const agentModels = async (agent: 'claude' | 'codex'): Promise<ModelList> => (agent === 'claude' ? claudeChoicesNow() : settingsModels())

/** A setting changed: the other phones look again, and the pickers' idea of Codex's own default follows. */
function afterSettingChange(agent: string, key: string): void {
  broadcast({ t: 'agent_settings', agent })
  sendStartMode(agent)
  if (agent === 'codex' && (key === 'model' || key === 'model_reasoning_effort')) void codexModels(true).catch(() => {})
}

async function readJsonBody(req: IncomingMessage): Promise<any> {
  const b = await readBody(req)
  if (!b.length) return {}
  try {
    return JSON.parse(b.toString('utf8'))
  } catch {
    throw new HttpError(400, 'bad_json', 'That request was not valid JSON.')
  }
}

/**
 * A session's events as asked: the last `limit`; with `output=<n>`, tool outputs cut to their last
 * n characters (a build log's head is rarely what matters).
 */
function eventsView(rec: Parameters<typeof ensureParsed>[0], q: URLSearchParams): Ev[] {
  const all = ensureParsed(rec).events
  let events = all.slice(-Number(q.get('limit') ?? 300))
  const cut = Number(q.get('output'))
  if (q.has('output') && Number.isFinite(cut)) {
    const n = Math.min(64 * 1024, Math.max(256, Math.round(cut)))
    events = events.map((e) => (e.kind === 'tool' && e.output && e.output.length > n ? { ...e, output: tail(e.output, n) } : e))
  }
  return events
}

/**
 * The files a prompt carries (paths from POST /v1/attachments), checked to be ours. [known]: paths
 * already accepted (a waiting message's): one of those removed since can stay in the list, so the
 * others can still be removed one at a time.
 */
function attachments(b: any, known: readonly string[] = []): string[] {
  if (b?.attachments == null) return []
  if (!Array.isArray(b.attachments) || b.attachments.length > 10) throw new HttpError(400, 'bad_attachments', 'Attach up to 10 files.')
  return b.attachments.map((p: unknown) => {
    // The path as uploaded (not its real path), so the chat recognizes it in the transcript.
    const path = typeof p === 'string' ? resolve(p) : ''
    if (!known.includes(path) && (!path.startsWith(ATTACH_DIR + '/') || !attachmentFile(path))) throw new HttpError(410, 'attachment_gone', `An attached file is no longer on the ${MACHINE}. Attach it again.`)
    return path
  })
}

// ── Pairing codes (single use, 10 minutes) ───────────────────────────────
const pairCodes = new Map<string, number>()
/**
 * A code the Mac stopped showing (the Pair page closed, or a fresh code replaced it): it stops
 * pairing at once instead of at its expiry. With no code, every live code. Returns how many ended.
 */
export function cancelPairing(code?: string | null): number {
  if (code) return pairCodes.delete(sha256(String(code))) ? 1 : 0
  const n = pairCodes.size
  pairCodes.clear()
  return n
}

export async function startPairing(dev = false) {
  const code = randomToken(16)
  const expiresAt = Date.now() + 10 * 60_000
  pairCodes.set(sha256(code), expiresAt)
  knownSecret(code)
  dbg('pair', 'code-shown', { dev })
  // Local only (docs/PROTOCOL.md, "Pairing"): everything points at this computer on its own
  // network, the LAN listener at the address a phone's browser is sent to (lan.ts), reached on the
  // same Wi-Fi or over the owner's VPN into that network. Nothing public is named.
  const origin = dev ? null : pairOrigin()
  // `u`: the listener itself, so each computer's pairing has its own base URL (the app tells its
  // computers' routes apart by it); the emulator's address only for a development build (`dev`) or
  // with no listener to name.
  const base = origin ?? BASE_URL
  const lanQuery = pairQuery()
  const params = `v=1&u=${encodeURIComponent(base)}&c=${code}&n=${encodeURIComponent(macName())}${lanQuery}`
  // The app's own link (Paste link, adb).
  const appLink = `hypernova://pair?${params}`
  // This computer's own pairing page on the listener: what the QR code and the printed link carry.
  // A phone camera opens an https link in the browser (never a custom scheme), the browser warns
  // once about the computer's own certificate, and the page hands over to the app (an intent://
  // link, falling back to this computer's download page); pasted into the app, it pairs as is.
  const webLink = `${origin ?? base}/pair?c=${code}&n=${encodeURIComponent(macName())}${lanQuery}`
  // Without the listener no browser could open the page: the app link, which Paste link takes.
  const link = origin ? webLink : appLink
  return { code, link, appLink, webLink, expiresAt, url: base, download: downloadUrl(BASE_URL) }
}

/** The listener at the address a phone's browser is sent to (`https://<address>:<port>`), or null while it's off or has no address. */
function pairOrigin(): string | null {
  const lan = lanInfo()
  const at = lan && pickLanAddress(pairingAddresses(lan.addresses))
  return lan && at ? lanOrigin(at, lan.port) : null
}

/**
 * The listener as a pairing link names it, read here and now: `fp` whenever the daemon has its
 * certificate, `lan` (pairingAddresses) and `lp` while the listener is on.
 */
function pairQuery(): string {
  const lan = lanInfo()
  const fp = lan?.fingerprint ?? serverIdentity()?.fingerprint
  return (fp ? `&fp=${fp}` : '') + (lan ? `&lan=${pairingAddresses(lan.addresses).map(encodeURIComponent).join(',')}&lp=${lan.port}` : '')
}

/**
 * The emulator's address for this computer: a development build's `u` (the debug build allows
 * cleartext to 10.0.2.2 only), and the base URL a download link is worked out from.
 */
const BASE_URL = `http://10.0.2.2:${API_PORT}`

/**
 * Where a phone gets the app: the local network's listener at its Wi-Fi address (the browser warns
 * about this computer's own certificate once).
 */
export function downloadUrl(base: string): string {
  return downloadTarget(base).url
}
/**
 * The download URL; `local`: this daemon's own LAN listener (bundled APK), as opposed to a published
 * release or the base URL's page; `trusted`: a browser can check the page's certificate (false only
 * for the listener's own address, whose certificate is self-signed).
 */
export function downloadTarget(base: string): { url: string; local: boolean; trusted: boolean } {
  // A published build (a release URL the owner sets) beats anything of ours: it needs no certificate warning.
  if (process.env.HYPERNOVA_APK_URL) return { url: process.env.HYPERNOVA_APK_URL, local: false, trusted: true }
  const lan = lanInfo()
  // The listener whenever the base is the emulator's plain-http address, which no phone on the
  // Wi-Fi can open.
  const a = !base.startsWith('https://') && lan ? pickLanAddress(lan.addresses) : null
  if (a) return { url: `https://${a.includes(':') ? `[${a}]` : a}:${lan!.port}/download/android`, local: true, trusted: false }
  // An https base's page; a plain-http one (the emulator's address) can't be checked.
  return { url: `${base}/download/android`, local: false, trusted: base.startsWith('https://') }
}
/**
 * A pairing over the listener that was turned away, in the log (a phone that "can't pair" then
 * shows up there, with where it came from): at most one line every 10 s, so a peer on the network
 * can't fill the log.
 */
let pairRefusedAt = 0
function pairRefused(source: string, why: string): void {
  const now = Date.now()
  dbg('pair', 'refused', { ip: source, reason: why.replace(/\s+/g, '_') })
  if (now - pairRefusedAt < 10_000) return
  pairRefusedAt = now
  log(`pairing from ${source} refused: ${why}`)
}

/** Whether [code] is a pairing code being shown now (unused, not expired). */
function liveCode(code: string): boolean {
  pairingOpen() // forgets expired codes
  return !!code && pairCodes.has(sha256(code))
}
/** Any pairing code still live: when none is, the LAN listener's /v1/pair has nothing to compare and says so. */
function pairingOpen(): boolean {
  const now = Date.now()
  for (const [k, exp] of pairCodes) if (exp < now) pairCodes.delete(k)
  return pairCodes.size > 0
}
/**
 * What the pairing page's app link carries besides the code: the daemon's own listener, read here
 * and now (never relayed from the page's query, which anyone can write), and only for a code that
 * is live: without one the page says nothing about this computer, so the page alone leaks nothing.
 */
async function pairPageExtras(code: string): Promise<string> {
  pairingOpen() // forgets expired codes
  if (!code || !pairCodes.has(sha256(code))) return ''
  return pairQuery()
}

// ── Snapshot ─────────────────────────────────────────────────────────────
/** The LAN listener as this device sees it: with whether it holds a device certificate that hasn't run out (never the admin token). */
function lanSnapshot(deviceId: string | null) {
  const lan = lanInfo()
  return lan && { ...lan, deviceCert: !!deviceId && hasDeviceCert(getDevice(deviceId)) }
}
/**
 * Claude Code is on this computer: found where it's usually installed, or its hooks are in (its
 * own lookup can miss a Claude Code only an interactive shell finds). Absence is what makes Codex
 * lead, so it must be sure. Looked at again at most once a minute.
 */
let claudeSeen: { at: number; here: boolean } | null = null
export function claudeHere(): boolean {
  if (!claudeSeen || Date.now() - claudeSeen.at > 60_000) {
    let here = !!claudeCached()
    if (!here) {
      try {
        here = integrationStatus().hooks.installed
      } catch {}
    }
    claudeSeen = { at: Date.now(), here }
  }
  return claudeSeen.here
}

/**
 * Claude Code as the snapshot, `POST /v1/claude` and `{t:"claude"}` say it: here or not, its
 * version, its SDK, and `agents`: sessions live in `claude agents` (settings.claudeAgents).
 */
/** Sessions on this server that aren't over, for the confirm before an update. */
const liveSessionsOf = (agent: 'claude' | 'codex') => listSessions().filter((s) => (s.agent === 'codex') === (agent === 'codex') && s.state !== 'ended').length
/** An agent's update ended: its version on every phone's cards, and any screen on it reads again. */
function afterAgentUpdate(agent: 'claude' | 'codex'): void {
  noticeChanged(agent)
  broadcast({ t: 'agent_settings', agent })
}
/**
 * An agent's update notice changed (a check, the daily look, an update starting or ending): its state goes to every client.
 * Codex's own announce only sends when Codex itself changed, so it's sent here as it is now.
 */
function noticeChanged(agent: 'claude' | 'codex'): void {
  if (agent === 'claude') broadcast({ t: 'claude', claude: claudeState() })
  else broadcast({ t: 'codex', codex: codexState() })
}
/** The Claude Code installed now, following its own updates, for the notice: what a newer version is newer than. */
const claudeNow = () => installedClaudeVersion() ?? claudeVersion()
const claudeState = () => ({ available: claudeHere(), version: claudeVersion(), sdk: sdkState().installed, agents: settings.claudeAgents === true, loginContinue: settings.loginContinue !== false, startMode: startMode('claude'), update: updateNotice('claude', claudeNow()) })

/** What clients last heard new Claude Code sessions open on. */
let claudeModeHeard = ''
/** The file's mode moved, by a row, the JSON tab, a terminal's `/config` or a hand edit: every client's form follows. main.ts asks every few seconds. */
export function sendClaudeStartMode(): void {
  const mode = startMode('claude')
  if (mode === claudeModeHeard) return
  claudeModeHeard = mode
  broadcast({ t: 'claude', claude: claudeState() })
}
/** As soon as a change here is saved, rather than at the next look. */
function sendStartMode(agent: string): void {
  if (agent === 'claude') sendClaudeStartMode()
  else sendCodex()
}
/** An app from before the agent's own setting was the one (v0.27.0) changing the row it still has: the setting went, so nothing's saved, and it says where. */
const startModeMoved = (where: string) => new HttpError(400, 'start_mode_moved', `New sessions now start in ${where}, in this agent’s settings. Update the app.`)

function snapshot(deviceId: string | null) {
  return {
    mac: {
      id: identity.id, name: macName(), daemonVersion: VERSION, claudeVersion: claudeVersion(), projectsRoot: settings.projectsRoot, app: appInfo(), battery: getBattery(), tz: systemZone(),
      // Settings → Browse outside projects (files.ts).
      files: filesState(),
      // The server updating itself (server-update.ts): the setting, whether it can here, the last one.
      update: updateView(),
      // The server's debug log (debug-log.ts): on until when. The lines themselves never leave.
      debug: debugView(),
      // The server's system, and the Mac features it lacks with the reason to show (platform.ts):
      // empty on a Mac; on Linux the battery, opening a window.
      platform: PLATFORM, unavailable: UNAVAILABLE,
    },
    usage: getUsage(),
    sessions: listSessions(),
    // Sessions a rewind replaced and what they are now, for a phone that was away (rewound.ts).
    replaced: replacedSessions(),
    approvals: pendingApprovals(),
    projects: listProjects(),
    providers: listProviders(),
    account: getAccount(),
    // The local route (lan.ts): null while the listener is off.
    lan: lanSnapshot(deviceId),
    // The agents (docs/PROTOCOL.md, "Codex"): Claude Code here or not, and Codex (null: not installed).
    // `sdk`: Claude Code's SDK is here (sdk.ts); without it what the daemon runs through it answers `sdk_missing`.
    claude: claudeState(),
    codex: codexState(),
  }
}

function baseUrlOf(req: IncomingMessage): string {
  const host = req.headers['x-forwarded-host'] ?? req.headers.host ?? `127.0.0.1:${API_PORT}`
  // The LAN listener speaks TLS itself; a proxy in front says so in X-Forwarded-Proto.
  const tls = !!(req.socket as { encrypted?: boolean }).encrypted
  const proto = req.headers['x-forwarded-proto'] ?? (tls ? 'https' : 'http')
  return `${proto}://${host}`
}

const QA_KEY = sha256('qa:' + adminToken).slice(0, 32)

/** Each asker's latest History search: an older one still running stops (GET /v1/history/search). */
const searchSeq = new Map<string, number>()

/**
 * A route about a session a rewind replaced is about the session that replaced it (rewound.ts): a
 * reply from a notification, a prompt a phone kept while the Mac was away, another phone's screen.
 */
function followReplaced(path: string): string {
  const s = /^\/v1\/sessions\/([\w-]+)(\/.*)?$/.exec(path)
  return s && !getSession(s[1]!) && replacedOf(s[1]!) ? `/v1/sessions/${wentOn(s[1]!)}${s[2] ?? ''}` : path
}

// ── The phone API (also usable locally with the admin token) ────────────
async function api(c: Ctx): Promise<void> {
  const { req, res, url } = c
  const m = req.method ?? 'GET'
  const path = m === 'DELETE' ? url.pathname : followReplaced(url.pathname)

  if (path === '/v1/health') return json(res, 200, { ok: true, protocol: PROTOCOL, name: macName() })
  if (path === '/v1/pair' && m === 'POST') {
    const b = (await readJsonBody(req)) ?? {}
    const source = plainIp(req.socket.remoteAddress)
    if (c.lan) {
      // Anyone on the Wi-Fi can reach this: closed with no code to compare, and few tries each (lan.ts).
      if (!pairingOpen()) {
        pairRefused(source, 'no code is being shown')
        throw new HttpError(403, 'pairing_closed', `No pairing code is being shown on the ${MACHINE}.`)
      }
      const gate = pairAllowed(source)
      if (!gate.ok) {
        pairRefused(source, 'too many wrong codes')
        throw new HttpError(429, 'too_many_tries', 'Too many wrong codes from this device. Try again later.', { retryAfterSeconds: gate.retryAfterSeconds })
      }
    }
    for (const [k, exp] of pairCodes) if (exp < Date.now()) pairCodes.delete(k)
    const h = sha256(String(b.code ?? ''))
    const exp = pairCodes.get(h)
    if (!exp || exp < Date.now()) {
      if (c.lan) {
        pairFailed(source)
        pairRefused(source, 'a wrong or used code')
      }
      throw new HttpError(403, 'code_expired', `This pairing code has expired or was already used. Show a new one on your ${MACHINE}.`)
    }
    pairCodes.delete(h)
    const token = randomToken(32)
    const deviceId = randomToken(8)
    // Which app paired, so the Mac's device list can say so.
    const client = typeof b.client === 'string' && /^[a-z][a-z0-9-]{0,23}$/.test(b.client) ? b.client : undefined
    const appVersion = typeof b.appVersion === 'string' ? b.appVersion.slice(0, 40) : undefined
    // The same install of the app pairing again (its token lost, the app's data cleared, a new
    // code scanned): it takes its old place rather than add a twin to the device list. Its old
    // token and feeds end.
    const installId = typeof b.installId === 'string' && /^[\w-]{8,64}$/.test(b.installId) ? b.installId : undefined
    const before = installId ? listDevices().filter((d) => d.installId === installId && (d.client ?? null) === (client ?? null)) : []
    for (const d of before) {
      removeDevice(d.id)
      dropDevice(d.id)
    }
    addDevice({ id: deviceId, name: String(b.deviceName ?? 'Phone').slice(0, 60), model: String(b.model ?? '').slice(0, 60), createdAt: Date.now(), lastSeenAt: Date.now(), appVersion, ...(client ? { client } : {}), ...(installId ? { installId } : {}) }, token)
    log('paired', b.deviceName, b.model, client ?? '', before.length ? `(in place of ${before.length})` : '')
    dbg('pair', 'paired', { device: deviceId, client, replaced: before.length, via: c.lan ? 'lan' : 'api' })
    broadcast({ t: 'devices' })
    return json(res, 200, { token, deviceId, mac: { id: identity.id, name: macName() } })
  }
  // A page first (a bare APK link just starts a download, which looks like nothing happened).
  if (path === '/download/android') return appPage(res)
  if (path === '/download/android/Hypernova.apk') return serveApk(req, res)
  if (path === '/pair' && m === 'GET') {
    const code = url.searchParams.get('c') ?? ''
    // On the listener at an address (what the QR code opens): only for a code being shown, and the
    // app is handed the address the browser came in on, read from the socket (never a header the
    // request writes), so the page and its download link stay on this computer. Behind a published
    // port (HYPERNOVA_ADVERTISE, the owner's own setting), the address the owner gave instead.
    if (c.lan) {
      if (!liveCode(code)) throw new HttpError(404, 'not_found', 'Unknown endpoint.')
      const here = advertised()?.address ?? req.socket.localAddress
      const port = lanInfo()?.port
      if (!here || !port) throw new HttpError(404, 'not_found', 'Unknown endpoint.')
      return pairPage(res, lanOrigin(here, port), code, url.searchParams.get('n') ?? macName(), await pairPageExtras(code))
    }
    return pairPage(res, baseUrlOf(req), code, url.searchParams.get('n') ?? macName(), await pairPageExtras(code))
  }
  if (path === '/qa' || path.startsWith('/qa/')) return qa(c, false)
  const p = /^\/p\/([\w-]+)\/?(.*)$/.exec(path)
  if (p) {
    if (servePreview(req, res, p[1]!, (p[2] ?? '') + url.search, true)) return
    throw new HttpError(404, 'preview_expired', 'This preview link has expired. Open it again from the app.')
  }

  // Everything below needs a paired device (or the admin token).
  if (!c.local && !c.deviceId) {
    // Absolute asset paths requested by a previewed page carry the preview cookie.
    const ck = /(?:^|;\s*)hn_preview=([\w-]+)/.exec(req.headers.cookie ?? '')
    if (ck && !path.startsWith('/v1/') && servePreview(req, res, ck[1]!, path.slice(1) + url.search, false)) return
    throw new HttpError(401, 'unauthorized', `This phone is not paired with this ${MACHINE}.`)
  }

  if (path === '/v1/snapshot') return json(res, 200, snapshot(c.deviceId))
  // This phone's certificate for the LAN listener's mutual TLS (tls.ts), from its own key's request.
  if (path === '/v1/device/cert' && m === 'POST') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can ask for a device certificate.')
    const b = await readJsonBody(req)
    try {
      const issued = issueDeviceCert(c.deviceId, String(b?.csr ?? ''))
      setDeviceCert(c.deviceId, issued.certFingerprint, issued.expiresAt)
      dropOldCert(c.deviceId, issued.certFingerprint)
      log('device certificate issued', c.deviceId)
      dbg('pair', 'cert-issued', { device: c.deviceId, fp: issued.certFingerprint })
      return json(res, 200, { cert: issued.cert.toString('base64'), ca: issued.ca.toString('base64'), fingerprint: issued.fingerprint })
    } catch (e) {
      if (e instanceof TlsError) throw new HttpError(e.code === 'no_tls' ? 503 : 400, e.code, e.message)
      throw e
    }
  }
  if (path === '/v1/usage') return json(res, 200, getUsage())
  // Codex (codex-link.ts): its state, a fresh look at its account and limits, its models.
  if (path === '/v1/codex' && m === 'GET') return json(res, 200, { codex: codexState() })
  // Codex on or off for Hypernova from the phone (Settings → Agents & providers).
  if (path === '/v1/codex' && m === 'POST') {
    const b = await readJsonBody(req)
    if (typeof b?.enabled !== 'boolean') {
      if (b?.startMode !== undefined) throw startModeMoved('Sandbox')
      throw new HttpError(400, 'bad_value', 'Say enabled: true or false.')
    }
    if (b.enabled && !codexBinary().ok) throw new HttpError(409, 'no_codex', 'Codex isn’t installed on this computer, or it’s too old for Hypernova.')
    setCodexEnabled(b.enabled)
    return json(res, 200, { codex: codexState() })
  }
  // Sessions in `claude agents` on or off from the phone (Settings → Agents & providers → Claude Code):
  // taken at once, said to every phone.
  // So is carrying on by itself after signing in again (resume.ts; Settings → the server's page).
  if (path === '/v1/claude' && m === 'POST') {
    const b = await readJsonBody(req)
    if (typeof b?.agents !== 'boolean' && typeof b?.loginContinue !== 'boolean') {
      // An app from v0.27.0 moving its old setting: there's nowhere to move it, and nothing's written to the agent's
      // file, so it's taken as done, or the app would try again at every snapshot. Its old value then goes.
      if (b?.moveStartMode !== undefined) return json(res, 200, { claude: claudeState() })
      if (b?.startMode !== undefined) throw startModeMoved('Starting permission mode')
      throw new HttpError(400, 'bad_value', 'Say agents or loginContinue: true or false.')
    }
    if (typeof b.agents === 'boolean') setClaudeAgents(b.agents)
    if (typeof b.loginContinue === 'boolean') setLoginContinue(b.loginContinue)
    const claude = claudeState()
    broadcast({ t: 'claude', claude })
    return json(res, 200, { claude })
  }
  if (path === '/v1/codex/refresh' && m === 'POST') return json(res, 200, { codex: await refreshCodexAccount() })
  if (path === '/v1/codex/models' && m === 'GET') return json(res, 200, { models: await codexModels(url.searchParams.get('fresh') === '1') })
  // A fresh look at the per-model weeks on Claude Code's /usage screen (usage-probe.ts): waits for it.
  if (path === '/v1/usage/refresh' && m === 'POST') return json(res, 200, { usage: await refreshUsage() })
  // Browse outside projects (files.ts): sessions' folders in the home folder, read-only. The phone
  // confirms before it turns it on.
  if (path === '/v1/mac/files' && m === 'GET') return json(res, 200, { files: filesState() })
  if (path === '/v1/mac/files' && m === 'POST') {
    const b = await readJsonBody(req)
    if (typeof b?.browseOutsideProjects !== 'boolean') throw new HttpError(400, 'bad_value', 'Say browseOutsideProjects: true or false.')
    setBrowseOutside(b.browseOutsideProjects)
    return json(res, 200, { files: filesState() })
  }
  // The server updating itself (server-update.ts): Settings → the server → Update this server
  // automatically. Turned on, a look at the releases now; every phone hears {t:"update"}.
  if (path === '/v1/mac/update' && m === 'GET') return json(res, 200, { update: updateView() })
  if (path === '/v1/mac/update' && m === 'POST') {
    const b = await readJsonBody(req)
    if (typeof b?.autoUpdate !== 'boolean') throw new HttpError(400, 'bad_value', 'Say autoUpdate: true or false.')
    setAutoUpdate(b.autoUpdate)
    if (b.autoUpdate) checkReleaseNow()
    const update = updateView()
    broadcast({ t: 'update', update })
    return json(res, 200, { update })
  }
  // The server's debug log (debug-log.ts): Settings → the server. The switch and when it ends: no route
  // sends its lines anywhere. Every phone hears {t:"debug"}, from onDebugChange.
  if (path === '/v1/mac/debug' && m === 'GET') return json(res, 200, { debug: debugView() })
  if (path === '/v1/mac/debug' && m === 'POST') {
    const b = await readJsonBody(req)
    if (typeof b?.on !== 'boolean') throw new HttpError(400, 'bad_value', 'Say on: true or false.')
    return json(res, 200, { debug: setDebug(b.on, DEBUG_HOURS, c.deviceId ?? 'cli') })
  }
  if (path === '/v2/activity' && m === 'GET') {
    const period = periodFrom(url.searchParams.get('period'))
    if (!period) throw new HttpError(400, 'bad_period', 'Ask for day, week, month, year or lifetime.')
    return json(res, 200, await ledger().report(period))
  }
  if (path === '/v2/deferred' || path.startsWith('/v2/deferred/')) return await deferredRoutes(req, res, url, path, m)
  if (path === '/v1/history/search' && m === 'GET') {
    // Full-text search for History (search.ts): the words inside the conversations.
    const q = url.searchParams.get('q') ?? ''
    if (q.trim().length < 2 || q.length > 200) throw new HttpError(400, 'bad_query', 'Ask for 2 to 200 characters.')
    // A newer search from the same phone (the next keystroke) ends this one, as does the phone hanging up.
    const asker = c.deviceId ?? 'mac'
    const mine = (searchSeq.get(asker) ?? 0) + 1
    searchSeq.set(asker, mine)
    let gone = false
    res.once('close', () => (gone = true))
    return json(res, 200, await searchHistory(q, () => gone || searchSeq.get(asker) !== mine))
  }
  if (path === '/v1/projects' && m === 'GET') return json(res, 200, { projects: listProjects(), root: settings.projectsRoot })
  if (path === '/v1/projects' && m === 'POST') {
    const b = await readJsonBody(req)
    return json(res, 200, { project: createProject(String(b.name ?? ''), b.git !== false) })
  }
  if (path === '/v1/providers' && m === 'GET') return json(res, 200, { providers: listProviders() })
  // The fixed list of Claude Code's and Codex's user-level settings, for a paired phone (agent-settings.ts),
  // and the shorter list a phone may change, one key at a time (agent-settings-edit.ts).
  if (path === '/v1/agents/settings' && m === 'GET') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can read these.')
    return json(res, 200, await settingsReply(await settingsModels(), {}, claudeModelsNow(), claudeChoicesNow()))
  }
  if (path === '/v1/agents/settings' && m === 'PUT') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can change these.')
    const b = await readJsonBody(req)
    // One of the permission rules, or one key of the fixed list: the same file, the same writer.
    const r = isRuleChange(b) ? changeRule(b) : await changeSetting(b, agentModels)
    if (r.changed) afterSettingChange(r.agent, r.key)
    return json(res, 200, r)
  }
  if (path === '/v1/agents/settings/undo' && m === 'POST') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can change these.')
    const r = undoChange(await readJsonBody(req))
    afterSettingChange(r.agent, r.key)
    return json(res, 200, r)
  }
  // Every one of the agents' settings as a form, from their own schemas (agent-settings-form.ts). Its own route: 142 rows' words
  // don't ride along each time the list screens read the short list.
  if (path === '/v1/agents/settings/form' && m === 'GET') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can read these.')
    const agent = url.searchParams.get('agent')
    if (agent !== 'claude' && agent !== 'codex') throw new HttpError(400, 'bad_agent', 'That isn’t an agent with settings here.')
    return json(res, 200, await settingsForm(agent, agentModels))
  }
  if (path === '/v1/agents/settings/form' && m === 'PUT') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can change these.')
    const r = await changeFormSetting(await readJsonBody(req), agentModels)
    if (r.changed) afterSettingChange(r.agent, r.key)
    return json(res, 200, r)
  }
  if (path === '/v1/agents/settings/form/undo' && m === 'POST') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can change these.')
    const r = undoFormChange(await readJsonBody(req))
    afterSettingChange(r.agent, r.key)
    return json(res, 200, r)
  }
  // An agent's version, to see, check and update (agent-update.ts), for a paired phone.
  if (path === '/v1/agents/version' || path.startsWith('/v1/agents/version/')) {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can read these.')
    const deps = { body: () => readJsonBody(req), running: liveSessionsOf }
    if (await versionRoute(path, m, url, res, json, deps)) return dbg('plugin', 'route', { method: m, route: path, agent: url.searchParams.get('agent'), status: res.statusCode })
  }
  // An agent's MCP servers, to see and manage (mcp-routes.ts), for a paired phone.
  if (path === '/v1/agents/mcp' || path.startsWith('/v1/agents/mcp/') || path === '/v1/agents/plugins' || path.startsWith('/v1/agents/plugins/') || path === '/v1/agents/skills' || path === '/v1/agents/env' || path.startsWith('/v1/agents/env/') || path === '/v1/agents/raw' || path === '/v1/agents/raw/undo' || path === '/v1/agents/rules') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can read these.')
    const deps = {
      folders: () => [...listProjects().map((p) => p.path), ...listSessions().flatMap((s) => (s.cwd ? [s.cwd] : []))],
      body: () => readJsonBody(req),
      changed: (agent: 'claude' | 'codex') => {
        broadcast({ t: 'agent_settings', agent })
        sendStartMode(agent)
      },
    }
    const area = path.startsWith('/v1/agents/mcp') ? 'mcp' : 'plugin'
    if (await mcpRoute(path, m, url, res, json, deps)) return dbg(area, 'route', { method: m, route: path, agent: url.searchParams.get('agent'), status: res.statusCode })
    if (await extrasRoute(path, m, url, res, json, deps)) return dbg(area, 'route', { method: m, route: path, agent: url.searchParams.get('agent'), status: res.statusCode })
  }
  // The models each provider offers, for the new-session sheet (models.ts): Claude Code's own list,
  // OpenRouter's catalogue, the providers' settings.
  if (path === '/v1/models' && m === 'GET') return json(res, 200, { providers: await listModels(url.searchParams.get('provider')) })
  if (path === '/v1/commands' && m === 'GET') {
    // The "/" list: Claude Code's commands and skills in a project.
    const p = url.searchParams.get('project') ?? ''
    const full = (p && (allowedPath(p) ?? (existsSync(p) ? p : null))) || process.env.HOME || '/'
    return json(res, 200, { commands: await listCommands(full) })
  }
  if (path === '/v1/providers' && m === 'POST') {
    const b = await readJsonBody(req)
    const saved = editProvider(b ?? {})
    return json(res, 200, await afterSave(saved))
  }
  // An address and a key checked without saving them (providers-check.ts): the editors' Check.
  // [id]: an existing provider whose saved key is used when none is sent, only at its own host.
  if (path === '/v1/providers/check' && m === 'POST') {
    const b = (await readJsonBody(req)) ?? {}
    const kind = b.kind ?? (typeof b.id === 'string' ? findProvider(b.id)?.kind : undefined)
    if (kind !== 'openrouter' && kind !== 'custom') throw new HttpError(400, 'bad_kind', 'Choose OpenRouter or Custom.')
    const saved = typeof b.id === 'string' ? findProvider(b.id) : null
    if (typeof b.id === 'string' && !saved) throw new HttpError(404, 'no_provider', `That provider isn’t set up on this ${MACHINE}.`)
    const raw = typeof b.baseUrl === 'string' && b.baseUrl.trim() ? b.baseUrl : (saved?.baseUrl ?? (kind === 'openrouter' ? OPENROUTER_URL : null))
    if (!raw) throw new HttpError(400, 'missing_url', 'A custom provider needs a base URL.')
    const baseUrl = cleanBaseUrl(raw)
    const host = (u: string | null | undefined) => {
      try {
        return u ? new URL(u).host.toLowerCase() : null
      } catch {
        return null
      }
    }
    const sameHost = !!saved?.baseUrl && host(saved.baseUrl) === host(baseUrl)
    const apiKey = cleanKey(b.apiKey) ?? (sameHost ? saved!.apiKey : null)
    return json(res, 200, { check: await checkProvider({ kind, name: typeof b.name === 'string' ? b.name : saved?.name, baseUrl, apiKey }) })
  }
  // What's left on a provider's key, read now (balance.ts): Settings opening, the Check button.
  const check = /^\/v1\/providers\/([\w-]+)\/check$/.exec(path)
  if (check && m === 'POST') {
    if (!hasBalance(findProvider(check[1]!))) throw new HttpError(409, 'no_balance', 'This provider has no balance to read.')
    await checkBalance(check[1]!, true)
    return json(res, 200, { provider: listProviders().find((x) => x.id === check[1]) })
  }
  const prov = /^\/v1\/providers\/([\w-]+)$/.exec(path)
  if (prov && m === 'PUT') {
    const b = await readJsonBody(req)
    const saved = editProvider(b ?? {}, prov[1])
    // A new key, address or models: whatever went wrong with the old ones is for the next session to say.
    clearProviderStatus(prov[1]!)
    return json(res, 200, await afterSave(saved))
  }
  if (prov && m === 'DELETE') {
    if (!findProvider(prov[1]!)) throw new HttpError(404, 'no_provider', `That provider isn’t set up on this ${MACHINE}.`)
    if (!deleteProvider(prov[1]!)) throw new HttpError(400, 'cannot_delete', 'This provider can’t be deleted.')
    clearProviderStatus(prov[1]!)
    // Sessions that would start on it again (SDK turns, resumes) now say it was removed.
    noteProviderRemoved(prov[1]!)
    void providerSaved(prov[1]!, false)
    broadcast({ t: 'providers', providers: listProviders() })
    return json(res, 200, { ok: true })
  }
  // The Claude account (docs/PROTOCOL.md, "Account"): check it now, sign in again from the phone.
  if (path === '/v1/account/check' && m === 'POST') return json(res, 200, { account: await requestCheck() })
  if (path === '/v1/account/login' && m === 'POST') {
    const b = await readJsonBody(req)
    const where = b?.where === 'mac' ? 'mac' : b?.where === 'phone' || b?.where == null ? 'phone' : null
    if (!where) throw new HttpError(400, 'bad_where', `Sign in on the phone or on the ${MACHINE}.`)
    // Signing in "on the Mac" opens a terminal window there; a Linux server has no screen for one.
    if (where === 'mac' && !has('openWindow')) throw unavailable('openWindow')
    if (b?.method != null && b.method !== 'subscription' && b.method !== 'console') throw new HttpError(400, 'bad_method', 'Sign in with the subscription or the Console.')
    return json(res, 200, { account: startLogin(where, { method: b?.method ?? 'subscription', again: b?.again === true }) })
  }
  if (path === '/v1/account/login' && m === 'DELETE') {
    cancelLogin()
    return json(res, 200, { ok: true })
  }
  if (path === '/v1/account/login/code' && m === 'POST') {
    // The code is a live credential: it goes to the sign-in's screen and nowhere else, never a log.
    const b = await readJsonBody(req)
    await sendLoginCode(b?.code)
    return json(res, 200, { ok: true })
  }
  if (path === '/v1/sessions' && m === 'POST') {
    const b = await readJsonBody(req)
    const id = await startNewSession(b, attachments(b))
    noteInbound(c, b.via)
    return json(res, 200, { session: listSessions().find((s) => s.id === id) })
  }
  // The MCP servers set up for a session's folder, from an allow-list (agent-settings.ts), for a paired phone.
  const mc = /^\/v1\/sessions\/([\w-]+)\/mcp$/.exec(path)
  if (mc && m === 'GET') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can read these.')
    const rec = getSession(mc[1]!)
    if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    if (isCodex(rec.id)) throw new HttpError(409, 'not_claude', 'Codex keeps its MCP servers elsewhere.')
    return json(res, 200, await sessionMcp(rec.cwd))
  }
  // A session's own MCP connections, and what can be done to them, for a paired phone (mcp-session.ts).
  const ml = /^\/v1\/sessions\/([\w-]+)\/mcp\/live(\/tools)?$/.exec(path)
  if (ml) {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired phone can read these.')
    if (m === 'GET') return json(res, 200, ml[2] ? await sessionMcpTools(ml[1]!, url.searchParams.get('name') ?? '') : await sessionMcpLive(ml[1]!, { fresh: url.searchParams.get('fresh') === '1' }))
    if (m === 'POST' && !ml[2]) {
      const b = await readJsonBody(req)
      const acted = await sessionMcpAct(ml[1]!, b?.action, b?.name)
      broadcast({ t: 'agent_settings', agent: acted.reply.agent })
      return json(res, 200, acted)
    }
  }
  // The agents a session's main agent started, and one agent's own transcript (read-only).
  const ag = /^\/v1\/sessions\/([\w-]+)\/agents(?:\/([^/]+)\/events)?$/.exec(path)
  if (ag && m === 'GET') {
    const [, id, agentId] = ag
    if (!getSession(id!)) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    if (agentId === undefined) return json(res, 200, listAgents(id!))
    // The id names a file: only an agent's own shape gets near the disk.
    if (!validAgentId(agentId)) throw new HttpError(400, 'bad_agent', 'That isn’t an agent of this session.')
    const limit = Math.min(1000, Math.max(1, Number(url.searchParams.get('limit') ?? 200) || 200))
    // A phone following a running agent asks only for what changed since its last answer.
    const got = agentEvents(id!, agentId, limit, url.searchParams.get('after'))
    if (!got) throw new HttpError(404, 'no_agent', `That agent’s transcript isn’t on the ${MACHINE}.`)
    return json(res, 200, got)
  }
  // The chat's own: the usage strip (session-usage.ts), Claude's to-do list (todos.ts) and
  // "Rewind to here" (rewind.ts).
  const cq = /^\/v1\/sessions\/([\w-]+)\/(usage|todos|rewind)$/.exec(path)
  if (cq) {
    const rec = getSession(cq[1]!)
    if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    // The 1M window: the model it asked for says so ("opus[1m]"), which its replies' ids don't.
    const asked = [rec.model, getManaged(rec.id)?.model].find((x) => /\[1m\]/i.test(x ?? '')) ?? rec.model
    if (cq[2] === 'usage' && m === 'GET') return json(res, 200, { usage: isCodex(rec.id) ? codexSessionUsage(rec) : sessionUsage({ ...rec, model: asked }) })
    if (cq[2] === 'todos' && m === 'GET') return json(res, 200, todosOf(ensureParsed(rec).events) ?? { todos: [], updatedAt: null })
    if (cq[2] === 'rewind' && m === 'POST') {
      if (isCodex(rec.id)) throw notForCodex()
      const b = await readJsonBody(req)
      if (typeof b?.eventId !== 'string' || !b.eventId) throw new HttpError(400, 'no_message', 'Say which message to go back to.')
      try {
        return json(res, 200, await rewindTo(rec, b.eventId, await shared()))
      } catch (e) {
        if (e instanceof RewindError) throw new HttpError(e.status, e.code, e.message)
        throw e
      }
    }
    throw new HttpError(405, 'method', 'That isn’t how this is asked for.')
  }
  // What the session changed in its folder: the files with +/- and one file's diff (changes.ts).
  const ch = /^\/v1\/sessions\/([\w-]+)\/changes(\/diff)?$/.exec(path)
  if (ch && m === 'GET') {
    const rec = getSession(ch[1]!)
    if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    try {
      if (ch[2]) return json(res, 200, await diffOf(rec.cwd, url.searchParams.get('path') ?? ''))
      // Files this session's own edit tools wrote (Bash edits can't be told from the outside).
      const wrote: string[] = []
      for (const e of ensureParsed(rec).events) {
        if (e.kind !== 'tool' || e.name === 'Read') continue
        const p = toolPath(e.name, e.input)
        if (p) wrote.push(resolve(rec.cwd, p))
      }
      return json(res, 200, { changes: await changesOf(rec.cwd, wrote, url.searchParams.get('all') === '1') })
    } catch (e) {
      if (e instanceof ChangeError) throw new HttpError(e.status, e.code, e.message)
      throw e
    }
  }
  // Switching agents (switch-link.ts): what would be carried over, then the switch itself.
  const sw = /^\/v1\/sessions\/([\w-]+)\/switch(\/preview)?$/.exec(path)
  if (sw && m === 'POST') {
    const b = (await readJsonBody(req)) ?? {}
    try {
      if (sw[2]) {
        if (b.to !== 'claude' && b.to !== 'codex') throw new HttpError(400, 'bad_agent', 'Switch to claude or codex.')
        const choice = b.context ?? 'recent'
        if (!['recent', 'all', 'none'].includes(choice)) throw new HttpError(400, 'bad_context', 'Carry over recent, all or none.')
        return json(res, 200, await previewSwitch(sw[1]!, b.to, choice))
      }
      return json(res, 200, { session: await commitSwitch(sw[1]!, b) })
    } catch (e) {
      if (e instanceof SwitchError) throw new HttpError(e.status, e.code, e.message, e.extra)
      throw e
    }
  }
  // Carrying on by itself after a limit, turned on or off (resume.ts).
  const ac = /^\/v1\/sessions\/([\w-]+)\/auto-continue$/.exec(path)
  if (ac && m === 'POST') {
    if (isCodex(ac[1]!)) throw notForCodex()
    const b = await readJsonBody(req)
    if (typeof b?.on !== 'boolean') throw new HttpError(400, 'bad_on', 'Say on: true or false.')
    try {
      await setAutoContinue(ac[1]!, b.on)
    } catch (e) {
      if (e instanceof ResumeError) throw new HttpError(e.status, e.code, e.message, e.extra)
      throw e
    }
    return json(res, 200, { session: listSessions().find((x) => x.id === ac[1]) })
  }
  // Its Blocked tab (docs/PROTOCOL.md, "Blocked calls"; blocked.ts): calls refused without the owner,
  // Allow & retry (his approval typed in, the prompt route's own way, never a fork) and Dismiss.
  const bl = /^\/v1\/sessions\/([\w-]+)\/blocked(?:\/([\w-]+)(\/retry)?)?$/.exec(path)
  if (bl && ((!bl[2] && m === 'GET') || (bl[3] && m === 'POST') || (bl[2] && !bl[3] && m === 'DELETE'))) {
    const [, id, bid, retry] = bl
    if (!getSession(id!)) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    if (!bid) return json(res, 200, { blocked: blockedList(id!) })
    try {
      if (retry) {
        const r = await retryBlocked(id!, bid, (sid, text) => promptSession(sid, text, { noFork: true }))
        return json(res, 200, { session: listSessions().find((x) => x.id === r.id), queued: r.queued, blocked: blockedList(id!) })
      }
    } catch (e) {
      if (e instanceof BlockedError) throw new HttpError(e.status, e.code, e.message)
      throw e
    }
    if (!dismissBlocked(id!, bid)) throw new HttpError(404, 'no_blocked', 'That call isn’t blocked any more.')
    return json(res, 200, { blocked: blockedList(id!) })
  }
  // Every job on an older Claude Code restarted at once (docs/PROTOCOL.md, "Session menu"): `claude
  // respawn <job>` for each session with agentOutdated, one after another, never `claude respawn
  // --all` (it restarts the current ones too). Each one's attach holder ends first, as for one.
  // `ids`: only those of them (the ones the phone asked about).
  if (path === '/v1/jobs/respawn' && m === 'POST') {
    if (settings.claudeAgents !== true) throw new HttpError(409, 'not_agents', 'Sessions don’t run in claude agents on this computer.')
    const ids = (await readJsonBody(req))?.ids
    const only = Array.isArray(ids) ? new Set(ids.filter((x): x is string => typeof x === 'string')) : null
    const results: { id: string; job: string; ok: boolean; said: string }[] = []
    for (const s of listSessions()) {
      const job = s.agentOutdated && (!only || only.has(s.id)) ? agentJobOf(s.id) : null
      if (!job) continue
      const tid = termOf(s.id)
      if (tid) await endTermAndWait(tid)
      const r = await agentJobCommand('respawn', job)
      if (r.ok) upsertSession(s.id, { agentOutdated: undefined })
      results.push({ id: s.id, job, ok: r.ok, said: r.said })
    }
    return json(res, 200, { results })
  }
  // Resuming with no prompt (docs/PROTOCOL.md, "History"): as /resume does, the conversation runs again,
  // no turn, and it's back on Home.
  const rs = /^\/v1\/sessions\/([\w-]+)\/resume$/.exec(path)
  if (rs && m === 'POST') return json(res, 200, await resumeWithoutPrompt(rs[1]!))
  // The Home card's long-press menu (docs/PROTOCOL.md, "Session menu"): rename it (Claude Code's
  // /rename, typed in, so it shows in `claude agents` and the transcript keeps it), and for a
  // `claude agents` job, stop it or take it out of there, or restart it on the installed Claude Code
  // (`claude respawn`, for a job on an older one: session.agentOutdated). A Codex session: rename
  // and stop over Codex's app-server (codex-link.ts). DELETE takes any of them off Home: the
  // conversation stays, in History (deleted.ts).
  const menu = /^\/v1\/sessions\/([\w-]+)(?:\/(rename|stop|respawn|restart))?$/.exec(path)
  if (menu && ((menu[2] && m === 'POST') || (!menu[2] && m === 'DELETE'))) {
    const [, id, action] = menu
    const rec = getSession(id!)
    if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    const job = settings.claudeAgents === true ? agentJobOf(id!) : null
    if (action === 'rename') {
      const name = String((await readJsonBody(req))?.name ?? '').replace(/\s+/g, ' ').trim().slice(0, 80)
      if (!name) throw new HttpError(400, 'bad_name', 'Give it a name.')
      // Codex names its own threads (thread/name/set), terminal or not.
      if (isCodex(id!)) {
        const kept = await renameCodex(id!, name)
        return json(res, 200, { session: listSessions().find((x) => x.id === id), kept })
      }
      if (isSdk(id!)) throw new HttpError(409, 'no_terminal', 'Only a session in a terminal can be renamed.')
      // An ended session that isn't a claude agents job would be resumed just to be renamed: not that.
      if (!job && !termOf(id!) && !isLiveTerminal(id!)) throw new HttpError(409, 'not_open', 'Only an open session can be renamed.')
      // Never a fork: a session open in a terminal Hypernova doesn't hold is a 409.
      await promptSession(id!, `/rename ${name}`, { noFork: true })
      upsertSession(id!, { title: name })
      return json(res, 200, { session: listSessions().find((x) => x.id === id) })
    }
    // Codex: Stop is its turn's interrupt; DELETE ends its shared terminal (the `codex` TUI on that
    // thread) and any turn, and the thread stays in Codex. Restart is claude agents' only.
    if (isCodex(id!) && action !== 'respawn' && action !== 'restart') {
      if (action === 'stop') {
        await interruptCodex(id!)
        return json(res, 200, { session: listSessions().find((x) => x.id === id) })
      }
      const tid = termOf(id!)
      if (tid) await endTermAndWait(tid)
      await removeCodex(id!)
      return json(res, 200, { ok: true, session: listSessions().find((x) => x.id === id) })
    }
    // Off Home, for a session that is no job: one at rest, whatever made it. Its shared terminal closes
    // first. A terminal Hypernova doesn't hold is left open, its claude untouched (nothing is signalled):
    // the session goes to History, and comes back when that claude works again (owner, 2026-11-10).
    if (!job && !action) {
      if (!['idle', 'ended', 'error'].includes(rec.state) || backgroundRunning(id!) || (rec.monitorsRunning ?? 0) > 0) throw new HttpError(409, 'at_work', 'It’s still at work. Remove it once it has finished.')
      const pid = rec.pid
      const tid = termOf(id!)
      if (tid && !(await endTermAndWait(tid))) throw new HttpError(409, 'terminal_open', 'Its terminal didn’t close. Try again, or close it on the server.')
      removeFromHome(id!, pid, !tid && isLiveTerminal(id!))
      return json(res, 200, { ok: true, session: listSessions().find((x) => x.id === id) })
    }
    // Restart Session (a shared terminal; a job below): the same conversation in a new claude, so its
    // MCP servers and settings load afresh. Nothing can restart a terminal it doesn't hold, and a
    // session with nothing running loads them with its next prompt anyway.
    if (action === 'restart' && !job) {
      if (isCodex(id!)) throw new HttpError(409, 'not_agents', 'A Codex session can’t be restarted here.')
      if (isRestarting(id!)) throw new HttpError(409, 'busy', 'This session is restarting right now. Try again in a moment.')
      const tid = termOf(id!)
      if (!tid) {
        if (isLiveTerminal(id!)) throw new HttpError(409, 'terminal_open', 'It’s open in a terminal Hypernova doesn’t hold. Restart it there.')
        throw new HttpError(409, 'not_open', 'Nothing is running for this session: it loads its MCP servers with its next prompt.')
      }
      // What it was asked goes with the old claude; what the turn had done is in its transcript.
      resolveSession(id!)
      const mode = RESTART_MODES.has(rec.permissionMode) ? rec.permissionMode : undefined
      const model = resumeModels.get(id!) ?? getManaged(id!)?.model ?? undefined
      await restartInTerminal(rec, tid, () => createSharedSession({ cwd: rec.cwd, resume: id!, ...(mode ? { permissionMode: mode } : {}), ...(model ? { model } : {}) }))
      resumeModels.delete(id!)
      return json(res, 200, { session: listSessions().find((x) => x.id === id) })
    }
    if (!job) throw new HttpError(409, 'not_agents', 'Only a session in claude agents can be stopped or restarted here.')
    // Its holder (`claude attach`) goes first: it only watched, and would hold the job open.
    const pid = rec.pid
    const tid = termOf(id!)
    if (tid) await endTermAndWait(tid)
    const r = await agentJobCommand(action === 'stop' ? 'stop' : action === 'respawn' || action === 'restart' ? 'respawn' : 'rm', job)
    if (!r.ok) throw new HttpError(409, 'agents_refused', r.said || 'claude agents didn’t do it.')
    // Restarted on the installed Claude Code: the next registry read has its new process.
    if (action === 'respawn' || action === 'restart') upsertSession(id!, { agentOutdated: undefined })
    if (action) return json(res, 200, { session: listSessions().find((x) => x.id === id) })
    // `claude rm` stopped it and took it from `claude agents`; its transcript stays, for History.
    removeFromHome(id!, pid)
    return json(res, 200, { ok: true, session: listSessions().find((x) => x.id === id) })
  }
  // A side question (docs/PROTOCOL.md, "Side questions"; aside.ts): Claude Code's /btw, typed in
  // at once (never held), its answer read off the terminal's screen and asked for with GET.
  const bt = /^\/v1\/sessions\/([\w-]+)\/btw$/.exec(path)
  if (bt && (m === 'GET' || m === 'POST')) {
    const id = bt[1]!
    if (!getSession(id)) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    if (m === 'GET') return json(res, 200, { aside: asideOf(id) })
    try {
      return json(res, 200, { aside: await askAside(id, String((await readJsonBody(req))?.question ?? '')) })
    } catch (e) {
      if (e instanceof AsideError) throw new HttpError(e.status, e.code, e.message, e.extra)
      throw e
    }
  }
  // The Claude Code permission rules in effect, read-only (docs/PROTOCOL.md, "Rules in effect";
  // permission-rules.ts): only the permissions lists of the fixed settings files for the session's
  // own folder, plus the rules Hypernova gave it ("this session" answers).
  const pr = /^\/v1\/sessions\/([\w-]+)\/permissions$/.exec(path)
  if (pr && m === 'GET') {
    const rec = getSession(pr[1]!)
    if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    if (isCodex(rec.id)) throw notForCodex()
    const managed = getManaged(rec.id)
    const own = [...sessionAllowedTools(rec.id), ...sessionAlwaysRules(rec.id)]
    const effect = rulesInEffect(rec.cwd, { allow: [...new Set(own)] })
    // A rule can hold a secret, and secrets never reach a phone.
    const shown = (rules: string[]) => rules.map((r) => maskedRule(r).shown)
    return json(res, 200, { permissions: { ...effect, sources: effect.sources.map((f) => ({ ...f, allow: shown(f.allow), ask: shown(f.ask), deny: shown(f.deny) })) } })
  }
  // "Allow these N" (docs/PROTOCOL.md, "Approvals"; IDEAS PA6): several of one session's asks
  // allowed with one answer, each as its own Allow. Never a deny, never another session's.
  const al = /^\/v1\/sessions\/([\w-]+)\/allow$/.exec(path)
  if (al && m === 'POST') {
    const id = al[1]!
    if (!getSession(id)) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    const b = await readJsonBody(req)
    const ids: unknown = b?.ids
    if (!Array.isArray(ids) || ids.length === 0 || ids.length > 50 || !ids.every((x) => typeof x === 'string' && /^[\w-]{1,64}$/.test(x))) {
      throw new HttpError(400, 'bad_ids', 'Name the asks to allow.')
    }
    const r = allowSeveral(id, ids as string[], c.local ? 'mac' : 'phone')
    if (!r) throw new HttpError(400, 'bad_ids', 'Only this session’s commands can be allowed together.')
    for (const _ of r.allowed) noteDecision(c)
    return json(res, 200, r)
  }
  // Fork: a held prompt's new words, or taken back (docs/PROTOCOL.md, "Held prompts").
  const hp = /^\/v1\/sessions\/([\w-]+)\/held\/([\w-]+)$/.exec(path)
  if (hp && (m === 'PUT' || m === 'DELETE')) {
    const [, asked, heldId] = hp
    if (!getSession(asked!)) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    // /clear took the line on to the next session (cleared.ts).
    const id = holdsIt(asked!, heldId!) ? asked! : goesOnIn(asked!)
    let done: 'ok' | 'gone' | 'sending'
    if (m === 'PUT') {
      const b = await readJsonBody(req)
      if (typeof b?.editing === 'boolean' && b.text === undefined) done = setHeldEditing(id, heldId!, b.editing)
      else {
        const text = String(b?.text ?? '').trim()
        if (!text) throw new HttpError(400, 'empty', 'Write something first.')
        done = editHeld(id, heldId!, text)
      }
    } else done = removeHeld(id, heldId!)
    if (done === 'gone') {
      tooLate(id)
      throw new HttpError(404, 'no_held', 'That message isn’t held any more: it was sent or removed.')
    }
    if (done === 'sending') {
      tooLate(id)
      throw new HttpError(409, 'sending', 'That message is being sent right now.')
    }
    return json(res, 200, { session: listSessions().find((x) => x.id === id) })
  }
  // One entry of the session's queue: removed, or taken out to be edited (queue-edit.ts).
  const qp = /^\/v1\/sessions\/([\w-]+)\/queue\/([\w:%-]+)(\/edit)?$/.exec(path)
  if (qp && ((m === 'DELETE' && !qp[3]) || (m === 'POST' && qp[3]))) {
    const [, asked, queueId] = qp
    if (!getSession(asked!)) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    const id = goesOnIn(asked!)
    const r = await takeFromQueue(id, decodeURIComponent(queueId!), qp[3] ? 'edit' : 'remove')
    if (!r.ok) {
      if (r.code === 'gone') {
        tooLate(id)
        throw new HttpError(404, 'no_queued', 'That message isn’t queued any more: Claude has it.')
      }
      if (r.code === 'typing') throw new HttpError(409, 'typing', `There’s unsent text in this session’s terminal on the ${MACHINE}. Send or clear it there first.`, r.pending ? { pending: r.pending } : undefined)
      if (r.code === 'waiting') throw new HttpError(409, 'waiting', 'Claude is showing something in the terminal (a question or a menu). Answer it first.')
      if (r.code === 'unreadable') throw new HttpError(409, 'queue_unreadable', 'Claude Code’s queue holds a message whose words it didn’t log, so it can’t be taken apart here. Open the terminal to change it.')
      if (r.code === 'no_terminal') throw new HttpError(409, 'no_terminal', 'This session isn’t running in a shared terminal.')
      throw new HttpError(409, 'terminal_busy', 'The terminal didn’t answer. Try again in a moment.')
    }
    return json(res, 200, { session: listSessions().find((x) => x.id === id), ...(r.heldId ? { heldId: r.heldId, text: r.text ?? '' } : {}) })
  }
  const s = /^\/v1\/sessions\/([\w-]+)\/(events|prompt|interrupt|continue|mode|effort|terminal|open|menu|provider|model)$/.exec(path)
  if (s) {
    const [, id, action] = s
    const rec = getSession(id!)
    if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
    let tid = termOf(id!)
    // A `claude agents` session gets a shared terminal when one is needed: `claude attach` (terms.ts).
    // Its mode, effort and model, a stopped or finished job's too (attach wakes it, as a prompt does).
    const agentsJob = settings.claudeAgents === true && (!tid || attachDrifted(tid, id!)) && (['terminal', 'interrupt', 'menu'].includes(action!) ? isLiveTerminal(id!) : action === 'mode' || action === 'effort' || action === 'model') ? agentJobOf(id!) : null
    if (agentsJob) tid = await attachAgentsTerm(id!, rec.cwd, agentsJob)
    const noTerm = () => new HttpError(409, 'no_terminal', 'This session isn’t running in a shared terminal.')
    const codex = isCodex(id!)
    if (codex && (action === 'provider' || action === 'menu')) throw notForCodex()
    // A Codex session's history is Codex's own: read once, when it's first opened.
    if (action === 'events' && codex) await ensureCodexHistory(id!)
    if (action === 'events') return json(res, 200, { events: eventsView(rec, url.searchParams) })
    if (action === 'model') {
      if (m !== 'POST') throw new HttpError(405, 'method', 'Change the model with POST.')
      return json(res, 200, await setSessionModel(id!, await readJsonBody(req), tid, !!agentsJob))
    }
    if (action === 'effort') {
      if (m !== 'POST') throw new HttpError(405, 'method', 'Change the effort with POST.')
      // Codex's effort goes with its model (the model route).
      if (codex) throw notForCodex()
      const b = await readJsonBody(req)
      return json(res, 200, await setSessionEffort(id!, b?.effort, tid, !!agentsJob, b?.confirmSwitch === true))
    }
    if (action === 'provider') {
      if (m !== 'POST') throw new HttpError(405, 'method', 'Switch providers with POST.')
      const b = await readJsonBody(req)
      const r = await moveSession(id!, typeof b?.providerId === 'string' ? b.providerId : '')
      return json(res, 200, { session: listSessions().find((x) => x.id === r.id), forked: r.forked })
    }
    if (action === 'terminal') {
      // A Codex session without one gets one: `codex resume` in a new shared terminal.
      const t = codex ? await openCodexTerminal(id!) : tid
      if (!t) throw noTerm()
      return json(res, 200, { termId: t, url: `/v1/terms/${t}/ws?ticket=${terminalTicket(t, c.deviceId)}` })
    }
    if (action === 'open') {
      const t = codex ? await openCodexTerminal(id!) : tid
      if (!t) throw noTerm()
      return json(res, 200, await openOnMac(t))
    }
    if (action === 'interrupt') {
      // Codex stops over its app-server, terminal or not.
      if (codex) await interruptCodex(id!)
      else if (tid) pressKeys(tid, '\x1b')
      else if (isSdk(id!)) await interrupt(id!)
      else throw new HttpError(409, 'terminal_session', `This session runs in a terminal on your ${MACHINE}. Press Esc there to stop it.`)
      return json(res, 200, { ok: true })
    }
    if (action === 'menu') {
      // An option of the menu its terminal shows (session.menu), or Esc.
      if (!tid) throw noTerm()
      const b = await readJsonBody(req)
      // A question form's tabs: one back or on (`move`), or straight to one (`step`).
      const move = b.move === -1 || b.move === 1 ? (b.move as -1 | 1) : undefined
      const step = Number.isInteger(b.step) && b.step >= 0 && b.step <= 20 ? Number(b.step) : undefined
      if ((b.move !== undefined && move === undefined) || (b.step !== undefined && step === undefined)) throw new HttpError(400, 'bad_step', 'move is -1 or 1; step is a tab’s number from 0.')
      // A notification names the showing it was posted for (menu.shownAt): an earlier showing of the
      // same words, or a menu no longer on the session, is not this one. Without it, as before.
      if (b.shownAt !== undefined && (rec.menu?.id !== String(b.menuId ?? '') || rec.menu?.shownAt !== b.shownAt)) throw new HttpError(409, 'menu_gone', 'That menu isn’t in the terminal any more.')
      const r = await answerMenu(tid, String(b.menuId ?? ''), { choice: Number.isInteger(b.choice) ? Number(b.choice) : undefined, alt: b.alt === true, cancel: b.cancel === true, move, step })
      if (!r.ok) {
        if (r.reason === 'menu_gone') throw new HttpError(409, 'menu_gone', 'That menu isn’t in the terminal any more.')
        throw new HttpError(409, 'menu_moved', 'The terminal didn’t take that answer. Open it to check.')
      }
      return json(res, 200, { ok: true })
    }
    if (action === 'mode' && codex) {
      const b = await readJsonBody(req)
      if (!isCodexMode(b.permissionMode)) throw new HttpError(400, 'bad_mode', 'Codex runs read-only or workspace-write.')
      const applies = setCodexMode(id!, b.permissionMode)
      return json(res, 200, { session: listSessions().find((x) => x.id === id), applies })
    }
    if (action === 'mode') {
      const b = await readJsonBody(req)
      const mode = String(b.permissionMode ?? 'default')
      if (!['default', 'acceptEdits', 'plan', 'auto', 'bypassPermissions'].includes(mode)) throw new HttpError(400, 'bad_mode', 'That isn’t a permission mode.')
      // Why, in the log: a client may not get to show it. Only the code and the modes, no words of the session's.
      const refused = (code: string, words: string) => {
        log('mode change refused', id!.slice(0, 8), mode, code)
        return new HttpError(409, code, words)
      }
      // A `claude agents` job whose `claude attach` didn't open, or a holder showing another job or
      // the agent list: Shift+Tab there would change another session's mode.
      if (agentsJob && !tid) throw refused('terminal_busy', 'The background session didn’t open. Try again in a moment.')
      if (tid && attachDrifted(tid, id!)) throw refused('terminal_busy', 'The terminal shows another session. Try again in a moment.')
      if (tid) {
        // Bypass in a terminal that wasn't started with it allowed: Shift+Tab never gets there, so
        // don't press it (the phone knows beforehand from session.bypassAvailable).
        if (mode === 'bypassPermissions' && getSession(id!)?.bypassAvailable === false) throw refused('mode_unavailable', 'This session wasn’t started with “bypass permissions”, so it can’t switch to it.')
        // A shared terminal: the holder presses Shift+Tab until Claude Code shows the mode.
        const r = await switchTermMode(tid, mode)
        if (!r.ok) {
          if (r.reason === 'no_input') throw refused('waiting', 'Claude is showing something in the terminal. Answer it first, then change the mode.')
          if (r.reason === 'unavailable') throw refused('mode_unavailable', mode === 'bypassPermissions' ? 'This session wasn’t started with “bypass permissions”, so it can’t switch to it.' : 'This session can’t switch to that mode.')
          throw refused('terminal_busy', 'The terminal didn’t answer. Try again in a moment.')
        }
        upsertSession(id!, { permissionMode: r.mode ?? mode })
        return json(res, 200, { session: listSessions().find((x) => x.id === id) })
      }
      if (!isSdk(id!)) throw refused('terminal_mode', 'Change the mode in the terminal: Shift+Tab cycles through them.')
      const applies = await setMode(id!, mode)
      // "next_turn": a turn is running and the mode starts with the next one.
      return json(res, 200, { session: listSessions().find((x) => x.id === id), applies })
    }
    // Continue after the 10-minute away stop, or (`reason: "limit"`) after a limit the session didn't
    // carry on from by itself: its ready card goes once the turn starts.
    const afterLimit = action === 'continue' && (await readJsonBody(req))?.reason === 'limit'
    if (afterLimit && codex) throw notForCodex()
    const b = action === 'continue' ? { text: afterLimit ? continueText(id!) : "I'm back. Please continue where you left off." } : await readJsonBody(req)
    const files = attachments(b)
    if (!String(b.text ?? '').trim() && !files.length) throw new HttpError(400, 'empty', 'Write something first.')
    const text = withAttachments(String(b.text ?? '').trim(), files)
    // The phone's name for this send: the queue entry and the event it becomes carry it back.
    const clientId = typeof b.clientId === 'string' && /^[\w-]{1,64}$/.test(b.clientId) ? b.clientId : undefined
    // The same clientId for the same session within the window is one send: an answer that got lost
    // on the way (a phone sending again when the Mac came back) doesn't type the prompt twice.
    // Fork: `hold: true` (the phone app): held while Claude waits on the owner, not refused (held.ts).
    const holdIt = action === 'prompt' && b.hold === true && b.replace !== true
    const r = await dedupSend(id!, clientId, () => {
      if (action !== 'prompt') return promptSession(id!, text, { afterLimit, clientId })
      // Still on the session /clear left behind: the conversation goes on in the emptied one (cleared.ts).
      const at = goesOnIn(id!)
      // A command with no use for words, and a message after it in the same send: each its own turn.
      const parts = files.length ? null : splitCommand(text)
      if (parts) return commandThenWords(at, parts, clientId, b.replace === true)
      if (holdIt && isClear(text.trim())) return clearThenFollow(at, text.trim(), clientId)
      return holdIt ? promptOrHold(at, text, clientId) : promptSession(at, text, { replace: b.replace === true, clientId })
    })
    if (action === 'prompt') noteInbound(c, b.via)
    return json(res, 200, { session: listSessions().find((x) => x.id === r.id), ...(r.forked === undefined ? {} : { forked: r.forked }), queued: r.queued, ...('heldId' in r && r.heldId ? { held: true, heldId: r.heldId } : {}) })
  }
  const ap = /^\/v1\/approvals\/([\w-]+)$/.exec(path)
  if (ap && m === 'POST') {
    const b = await readJsonBody(req)
    if (!['allow', 'deny', 'always', 'session'].includes(b?.decision)) throw new HttpError(400, 'bad_decision', 'Answer with allow, deny, always or session.')
    const decision = b.decision as 'allow' | 'deny' | 'always' | 'session'
    // An Always may say where its rule goes and what it is (always.ts): checked before anything is answered.
    let always: AlwaysChoice | undefined
    if (decision === 'always') {
      try {
        always = readAlwaysChoice(b)
      } catch (e) {
        if (e instanceof AlwaysError) throw new HttpError(400, e.code, e.message)
        throw e
      }
    }
    const ok = answerApproval(ap[1]!, { decision, message: b.message, answers: b.answers, ...(always ? { always } : {}) }, c.local ? 'mac' : 'phone')
    if (!ok) throw new HttpError(409, 'resolved', 'This was already answered.')
    noteDecision(c)
    return json(res, 200, { ok: true })
  }
  if (path === '/v1/attachments' && m === 'POST') {
    if (Number(req.headers['content-length'] ?? 0) > MAX_ATTACHMENT) throw new HttpError(413, 'too_large', 'That file is too big to attach (30 MB at most).')
    const a = await saveAttachment(url.searchParams.get('name') || 'file', req)
    log('attachment', a.name, `${Math.round(a.size / 1024)} KB`)
    return json(res, 200, { attachment: a })
  }
  // A client's debug log, sent on purpose: kept as text for this server's owner, one way (client-logs.ts).
  if (path === '/v1/client-logs' && m === 'POST') {
    if (!c.deviceId) throw new HttpError(401, 'unauthorized', 'Only a paired device can send its log.')
    if (!isClientLogType(req.headers['content-type'])) throw new HttpError(415, 'not_text', 'A log is plain text.')
    if (Number(req.headers['content-length'] ?? 0) > MAX_CLIENT_LOG) throw new HttpError(413, 'too_large', 'That log is too big (6 MB at most).')
    takeClientLogSlot(c.deviceId)
    const saved = await saveClientLog(c.deviceId, req)
    log('client log saved', c.deviceId, `${Math.round(saved.size / 1024)} KB`)
    return json(res, 200, { log: saved })
  }
  // Files (files.ts): a folder's entries, and a file to view or (`download=1`) to save, streamed,
  // with ranges. Errors carry codes the phone acts on (docs/PROTOCOL.md, "Files").
  if (path === '/v1/files' && m === 'GET') return json(res, 200, await listDir(url.searchParams.get('path') || settings.projectsRoot))
  // The new-session sheet's folder picker: a folder's own folders, names only (files.ts listFolders).
  if (path === '/v1/folders' && m === 'GET') return json(res, 200, await listFolders(url.searchParams.get('path'), url.searchParams.get('hidden') === '1'))
  if (path === '/v1/file' && (m === 'GET' || m === 'HEAD')) {
    const download = url.searchParams.get('download') === '1'
    const f = await fileFor(url.searchParams.get('path') ?? '', download ? DOWNLOAD_MAX : null)
    return sendChecked(req, res, f, download)
  }
  if (path === '/v1/preview' && m === 'POST') {
    const b = await readJsonBody(req)
    try {
      return json(res, 200, createPreview(b, c.local ? `http://127.0.0.1:${API_PORT}` : baseUrlOf(req)))
    } catch (e: any) {
      throw new HttpError(e.status ?? 400, e.code ?? 'preview', e.message, e.extra)
    }
  }
  if (path === '/v1/qa') return json(res, 200, { url: `${c.local ? `http://127.0.0.1:${LOCAL_PORT}` : baseUrlOf(req)}/qa?k=${QA_KEY}` })
  if (path === '/v1/devices/me' && m === 'DELETE') {
    if (c.deviceId) {
      removeDevice(c.deviceId)
      dropDevice(c.deviceId)
    }
    return json(res, 200, { ok: true })
  }
  throw new HttpError(404, 'not_found', 'Unknown endpoint.')
}

/** The pairing page: hands [base] (the app's `u`) and the code over to the app; its download links are on [base] too. */
function pairPage(res: ServerResponse, base: string, code: string, name: string, lanQuery = ''): void {
  const esc = (x: string) => x.replace(/[&<>"']/g, (ch) => `&#${ch.charCodeAt(0)};`)
  const appLink = `hypernova://pair?v=1&u=${encodeURIComponent(base)}&c=${encodeURIComponent(code)}&n=${encodeURIComponent(name)}${lanQuery}`
  const intent = `intent://pair?v=1&u=${encodeURIComponent(base)}&c=${encodeURIComponent(code)}&n=${encodeURIComponent(name)}${lanQuery}#Intent;scheme=hypernova;package=com.prudnikweb.hypernova;S.browser_fallback_url=${encodeURIComponent(base + '/download/android')};end`
  res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' })
  res.end(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover"><title>Pair with Hypernova</title>
<style>:root{color-scheme:dark}body{margin:0;min-height:100vh;background:#14110E;color:#F5F2EB;font:500 16px/24px system-ui,sans-serif;display:flex;align-items:center;justify-content:center}
main{max-width:420px;padding:32px 24px}.wm{font-weight:200;font-size:22px;color:#B5B0A6}.wm b{color:#7FFFA0;font-weight:200}h1{font-size:28px;line-height:32px;letter-spacing:-.02em;margin:20px 0 8px}
p{color:#B5B0A6;margin:0 0 24px}a.b{display:block;text-align:center;text-decoration:none;font-weight:600;border-radius:999px;padding:15px 20px;margin:10px 0}
.p{background:#7FFFA0;color:#14110E}.g{color:#B5B0A6;box-shadow:inset 0 0 0 1px #2C2823}small{display:block;color:#7A7468;margin-top:18px;font-size:13px;line-height:19px}</style></head>
<body><main><div class="wm">hypernova<b>/</b></div><h1>Pair with ${esc(name)}.</h1><p>Open Hypernova on this phone to finish pairing.</p>
<a class="b p" href="${esc(intent)}">Open Hypernova</a><a class="b g" href="${esc(base)}/download/android">Get the app first</a>
<small>If nothing happens, install the app with the second button, then scan the code again.</small></main>
<script>if (/Android/.test(navigator.userAgent)) setTimeout(function(){ location.href = ${JSON.stringify(intent)} }, 300); else document.querySelector('.p').href = ${JSON.stringify(appLink)}</script></body></html>`)
}

/** The Android app this Mac hands out: its own copy, the one bundled with the daemon, or a dev build. */
function findApk(): string | null {
  const here = dirname(fileURLToPath(import.meta.url))
  const candidates = [join(SUPPORT, 'android', 'hypernova.apk'), join(here, '..', 'android', 'hypernova.apk')]
  const dist = join(here, '..', '..', 'dist')
  // HYPERNOVA_NO_DEV_APK: tests that need "no APK here" whatever a checkout's dist/ holds.
  if (!process.env.HYPERNOVA_NO_DEV_APK) try {
    for (const f of readdirSync(dist).filter((x) => x.endsWith('.apk')).sort((a, b) => statSync(join(dist, b)).mtimeMs - statSync(join(dist, a)).mtimeMs)) candidates.push(join(dist, f))
  } catch {}
  return candidates.find((p) => existsSync(p)) ?? null
}

/**
 * The Android app this Mac hands out: its version (the build writes `<apk>.json` next to it),
 * so the phone can tell when there's a newer one.
 */
export function appInfo(): { versionCode: number; versionName: string } | null {
  const apk = findApk()
  if (!apk) return null
  const meta = readJson<{ versionCode?: number; versionName?: string } | null>(apk.replace(/\.apk$/, '.json'), null)
  return typeof meta?.versionCode === 'number' ? { versionCode: meta.versionCode, versionName: String(meta.versionName ?? '') } : null
}

/**
 * The offer the phones last heard (the snapshot's `mac.app`, then `{t:"app"}`), as JSON. Set when
 * the servers start, so only a change is said.
 */
let saidApp: string | null = null
/**
 * The APK handed out changed (a GitHub release fetched, an admin's APK, a dev build, removed): every
 * connected client hears `{t:"app", app}` (null: none any more), without reconnecting. Looked at
 * every few seconds by the servers, and at once after a release is fetched (releases.ts).
 */
export function announceApp(): void {
  const app = appInfo()
  const s = JSON.stringify(app)
  if (s === saidApp) return
  saidApp = s
  broadcast({ t: 'app', app })
}

/**
 * The bundled APK's SHA-256 (hex), computed once per file and remembered by its path, size and
 * time: the download page shows it, and the Mac shows the same next to its "Get the app" code, so
 * a download over the local network (a self-signed certificate the browser can't check) can be
 * compared by eye with what the Mac says.
 */
let apkDigest: { key: string; sha256: string } | null = null
export function apkInfo(): { sha256: string; size: number; versionCode: number | null; versionName: string | null } | null {
  const apk = findApk()
  if (!apk) return null
  const s = statSync(apk)
  const key = `${apk}:${s.size}:${s.mtimeMs}`
  if (apkDigest?.key !== key) apkDigest = { key, sha256: createHash('sha256').update(readFileSync(apk)).digest('hex') }
  const info = appInfo()
  return { sha256: apkDigest.sha256, size: s.size, versionCode: info?.versionCode ?? null, versionName: info?.versionName ?? null }
}
/** "ab12 cd34 …": a checksum in groups of four, easier to compare by eye. */
export const groupedHex = (hex: string): string => hex.replace(/(.{4})/g, '$1 ').trim()

/**
 * "Get Hypernova for Android": what it is, a Download button, its checksum, and how to install it.
 * The browser can't check this computer's own certificate, so the page says to compare the checksum.
 */
function appPage(res: ServerResponse): void {
  const apk = findApk()
  const s = apk ? statSync(apk) : null
  const built = s ? new Date(s.mtimeMs).toLocaleString('en-GB', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : ''
  const info = appInfo()
  const digest = s ? apkInfo()?.sha256 : null
  const body = s
    ? `<p>Version ${info ? `${info.versionName} (${info.versionCode})` : VERSION} · ${built} · ${(s.size / 1048576).toFixed(1)} MB</p>
<a class="b p" href="/download/android/Hypernova.apk" download="Hypernova.apk">Download the app</a>
<p class="sum">SHA-256 of the file<br>${groupedHex(digest ?? '')}</p>
<small class="warn">Opened over your own Wi‑Fi, your browser can't vouch for this page (the computer's certificate is its own), so the checksum above must be the one shown next to the code on your computer. If it isn't, don't install.</small>
<ol><li>Tap <b>Download the app</b>. If your browser asks whether to keep the file, keep it.</li>
<li>Open it from the notification, or from Files → Downloads.</li>
<li>Tap <b>Install</b>, or <b>Update</b> if Hypernova is already on this phone. The first time, Android asks to let your browser install apps: allow it, then go back.</li></ol>
<small>Updating keeps your pairing and settings.</small>`
    : `<p>The Android app isn’t on this computer. Get the APK (<b>hypernova-client-v…-android.apk</b>) from <a href="${RELEASES}">Hypernova’s latest release</a>.</p>`
  res.writeHead(s ? 200 : 404, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' })
  res.end(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover"><title>Get Hypernova</title>
<style>:root{color-scheme:dark}body{margin:0;min-height:100vh;background:#14110E;color:#F5F2EB;font:500 16px/24px system-ui,sans-serif;display:flex;align-items:center;justify-content:center}
main{box-sizing:border-box;width:100%;max-width:440px;padding:32px 24px}.wm{font-weight:200;font-size:22px;color:#B5B0A6}.wm b{color:#7FFFA0;font-weight:200}h1{font-size:28px;line-height:32px;letter-spacing:-.02em;margin:20px 0 8px}
p{color:#B5B0A6;margin:0 0 24px;font-family:ui-monospace,monospace;font-size:13px}a.b{display:block;text-align:center;text-decoration:none;font-weight:600;border-radius:999px;padding:15px 20px;margin:10px 0 26px}
.p{background:#7FFFA0;color:#14110E}ol{color:#B5B0A6;padding-left:20px;margin:0}li{margin:0 0 12px}li b{color:#F5F2EB;font-weight:600}small{display:block;color:#7A7468;margin-top:18px;font-size:13px;line-height:19px}
.sum{font-size:12px;line-height:18px;word-break:break-all;margin:-14px 0 12px}.warn{margin:0 0 22px;color:#E8B341}</style></head>
<body><main><div class="wm">hypernova<b>/</b></div><h1>Get Hypernova for Android.</h1>${body}</main></body></html>`)
}

/** The APK (48 MB), with ranges: a download cut off on a phone's network carries on. */
async function serveApk(req: IncomingMessage, res: ServerResponse): Promise<void> {
  const apk = findApk()
  if (!apk) return json(res, 404, { error: { code: 'no_apk', message: `The Android app isn’t on this computer: get hypernova-client-<tag>-android.apk from ${RELEASES}` } })
  const s = statSync(apk)
  return sendChecked(req, res, { full: apk, size: s.size, mtime: s.mtimeMs, mime: 'application/vnd.android.package-archive' }, true, 'Hypernova.apk')
}

/**
 * The testing checklist: its page and the routes the page calls. Each needs its key (`k`, from
 * `GET /v1/qa`, which the page passes on to its own requests) or the admin token. [macPort]: on
 * the local API's port, where the bare page can be opened in a browser: that gets sent on to the page
 * with its key, so a site in the browser can't reach the routes that change anything.
 */
async function qa(c: Ctx, macPort: boolean): Promise<void> {
  const { req, res, url } = c
  const sub = url.pathname.replace(/^\/qa\/?/, '')
  const host = String(req.headers.host ?? '')
  const origin = req.headers.origin
  // The LAN listener lets only a certified device this far (a browser has neither the pin nor the
  // device certificate, rebound domain or not), and its host is the Mac's address. Anything else
  // must name loopback, so a page on a rebound domain can't dodge the host check.
  const okHost = c.lan || /^(127\.0\.0\.1|localhost)(:\d+)?$/.test(host)
  const okOrigin = !origin || origin === 'null' ? true : (() => {
    try {
      return new URL(origin).host === host
    } catch {
      return false
    }
  })()
  if (!okHost || !okOrigin) throw new HttpError(403, 'forbidden', 'Open the checklist from Hypernova.')
  if (!c.local && !safeEqual(url.searchParams.get('k') ?? '', QA_KEY)) {
    // Opened by hand (Sec-Fetch-Site "none"; a reload is "same-origin"; a
    // browser too old to say sends none): never when another site sent the browser here. That
    // site couldn't read the page anyway, as the host check holds off a rebound domain.
    const site = req.headers['sec-fetch-site']
    if (macPort && !sub && req.method === 'GET' && (site === undefined || site === 'none' || site === 'same-origin')) {
      res.writeHead(302, { location: `/qa?k=${QA_KEY}`, 'cache-control': 'no-store', 'referrer-policy': 'no-referrer' })
      return void res.end()
    }
    throw new HttpError(401, 'unauthorized', 'Open the checklist from the Hypernova app.')
  }
  if (sub === 'save' && !String(req.headers['content-type'] ?? '').includes('application/json')) throw new HttpError(415, 'json_only', 'Send JSON.')
  if (!sub) {
    res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' })
    return void res.end(qaPage())
  }
  if (sub === 'state') return json(res, 200, qaState())
  if (sub === 'save' && req.method === 'POST') return json(res, 200, qaSave(await readJsonBody(req)))
  if (sub === 'shot' && req.method === 'POST') {
    const bytes = await readBody(req, 25 * 1024 * 1024)
    return json(res, 200, { name: qaShot(url.searchParams.get('target') ?? 'misc', bytes, String(req.headers['content-type'] ?? 'image/png')) })
  }
  const shot = /^shot\/([\w.-]+)$/.exec(sub)
  if (shot) {
    const p = qaShotPath(shot[1]!)
    if (!p) throw new HttpError(404, 'not_found', 'No such screenshot.')
    return sendFile(res, p)
  }
  throw new HttpError(404, 'not_found', 'Unknown endpoint.')
}

/** Phone sessions run in shared terminals when this Mac can (and hooks bring their approvals to the phone). */
function isDir(p: string): boolean {
  try {
    return statSync(p).isDirectory()
  } catch {
    return false
  }
}

async function shared(): Promise<boolean> {
  return (await sharedTerminalsAvailable()) && integrationStatus().hooks.installed
}
useShared(shared)

/** How long a send's clientId is remembered (the offline queue sends again after a dropped answer). */
export const DEDUP_WINDOW_MS = 10 * 60_000
const recentSends = new Map<string, { at: number; done: Promise<{ id: string; queued: boolean; forked?: boolean }> }>()

/**
 * Runs [send] once per ([sessionId], [clientId]) within [DEDUP_WINDOW_MS]: a repeat gets the first
 * send's answer (or waits for it) and sends nothing. A send that failed is forgotten, so it can be
 * tried again. No clientId: no dedup.
 */
export async function dedupSend<T extends { id: string; queued: boolean; forked?: boolean }>(sessionId: string, clientId: string | undefined, send: () => Promise<T>, now: () => number = Date.now): Promise<T> {
  if (!clientId) return send()
  const t = now()
  for (const [k, v] of recentSends) if (t - v.at > DEDUP_WINDOW_MS) recentSends.delete(k)
  const key = `${sessionId}/${clientId}`
  const seen = recentSends.get(key)
  if (seen) return seen.done as Promise<T>
  const done = send()
  recentSends.set(key, { at: t, done })
  try {
    return await done
  } catch (e) {
    if (recentSends.get(key)?.done === done) recentSends.delete(key)
    throw e
  }
}

/**
 * Send [text] to session [id] the way `POST /v1/sessions/{id}/prompt` does (also its `continue`): typed into its shared terminal, queued in the SDK
 * runner, or, with neither, a fork of a session open elsewhere or a resume of one that ended (a
 * `claude agents` job again if it was one, typed into through `claude attach`).
 * Returns where it went (a fork's id), whether it waits in the queue, and (fork or resume) whether
 * it forked. Throws the route's errors: 404 `no_session`, 409 `needs_answer`, `waiting`, `typing`
 * (with `pending`), `starting`, `not_seen`, `not_sent`, `terminal_busy`; with [noFork], 409
 * `no_terminal` rather than a fork (what the daemon sends by itself never copies a session open in a plain terminal).
 */
export async function promptSession(id: string, text: string, o: { afterLimit?: boolean; replace?: boolean; clientId?: string; noFork?: boolean; typeOnly?: boolean } = {}): Promise<{ id: string; queued: boolean; forked?: boolean }> {
  const rec = getSession(id)
  if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
  // A conversation that switched agents goes on in its new session (switch-link.ts).
  const moved = linkOf(id).to
  if (moved) throw new HttpError(409, 'switched', 'This conversation went on in another session. Write there.', { to: moved })
  // Writing is what resumes one from History: said now if it can't, and it stays there.
  if (!isCodex(id) && rec.state === 'ended' && !existsSync(rec.cwd)) throw folderGone(rec.cwd)
  // Written to after the owner took it off Home: it's back (deleted.ts).
  undelete(id)
  // Codex takes prompts over its app-server, whether or not a terminal shows the session.
  if (isCodex(id)) {
    upsertSession(id, { stoppedForAway: false })
    return { id, queued: (await promptCodex(id, text, o.clientId)).queued }
  }
  let tid = termOf(id)
  // A `claude agents` session: typed in through `claude attach` (the same conversation), never
  // forked; a stopped or finished job too (attach wakes it, as answering it in `claude agents` does).
  // A holder that drifted to another job (attachDrifted) is replaced by attachAgentsTerm.
  let job = settings.claudeAgents === true && (!tid || attachDrifted(tid, id)) ? agentJobOf(id) : null
  // One that ended and was a job (`claude rm` took it off `claude agents`) comes back as a job: started
  // as `…/resume` starts one, its words typed in through `claude attach` below. A held prompt never resumes.
  if (!tid && !job && !o.typeOnly && rec.state === 'ended' && !isSdk(id) && mayRunAsJob(id, rec) && (await shared()) && (await ranAsJob(rec.transcriptPath))) {
    const at = await resumeAsJob(id, rec)
    // Claude Code says it runs somewhere already: its copy, as a fork of a session open elsewhere.
    if (at !== id) return { ...(await promptSession(at, text, o)), forked: true }
    job = agentJobOf(id)
  }
  if (job) {
    if (pendingApprovals().some((a) => a.sessionId === id)) throw new HttpError(409, 'needs_answer', 'Claude is waiting for your answer above. Answer it first.')
    tid = await attachAgentsTerm(id, rec.cwd, job)
    if (!tid) throw new HttpError(409, 'terminal_busy', 'The background session didn’t open. Try again in a moment.')
  }
  if (tid) {
    // Typed into the live terminal, only into Claude Code's empty input box (never a dialog).
    // While Claude works, Claude Code queues it: `queued` says so.
    if (pendingApprovals().some((a) => a.sessionId === id)) throw new HttpError(409, 'needs_answer', 'Claude is waiting for your answer above. Answer it first.')
    const type = (t: string) => typeInto(tid, t, o.replace === true, o.clientId)
    // After a limit, Claude Code's own "continue" in the box gives way (resume.ts).
    const r = o.afterLimit ? await typeContinue({ type, keys: (d) => void pressKeys(tid, d), sleep: (ms) => new Promise((ok) => setTimeout(ok, ms)) }, text) : await type(text)
    if (!r.ok) {
      const why: Record<string, [string, string]> = {
        no_input: ['waiting', 'Claude is showing something in the terminal (a question or a menu). Open the terminal to answer it.'],
        busy_input: ['typing', `There’s unsent text in this session’s terminal on the ${MACHINE}. Send or clear it there first.`],
        not_started: ['starting', 'The session is still starting. Try again in a moment.'],
        not_seen: ['not_seen', 'Your message is in the terminal’s input box but wasn’t sent. Open the terminal to check it.'],
        not_sent: ['not_sent', 'Your message is in the terminal’s input box but wasn’t sent. Open the terminal to send it.'],
        unreachable: ['terminal_busy', 'The terminal didn’t answer. Try again in a moment.'],
      }
      const [code, message] = why[r.reason ?? 'unreachable'] ?? why.unreachable!
      // Unsent text in the way: the phone shows it and can replace it.
      throw new HttpError(409, code, message, r.reason === 'busy_input' && r.text ? { pending: r.text } : undefined)
    }
    upsertSession(id, { stoppedForAway: false })
    return { id, queued: r.queued === true }
  }
  if (isSdk(id)) {
    await needSdk()
    upsertSession(id, { stoppedForAway: false })
    return { id, queued: sendPrompt(id, text, undefined, o.clientId) }
  }
  // Fork: a held prompt only ever goes into a terminal or the daemon's own run, never into a fork or a resume (held.ts).
  if (o.typeOnly) throw new HttpError(409, 'no_terminal', 'This session isn’t running in a shared terminal.')
  // A session with no shared terminal: fork it while it's open somewhere else, continue it in place once it has ended.
  const live = isLiveTerminal(id)
  if (live && o.noFork) throw new HttpError(409, 'no_terminal', 'This session runs in a terminal Hypernova doesn’t hold.')
  const useShared = await shared()
  if (!useShared) await needSdk()
  upsertSession(id, { stoppedForAway: false })
  const newId = live
    ? useShared
      ? createSharedSession({ cwd: rec.cwd, prompt: text, forkFrom: id })
      : createSession({ cwd: rec.cwd, prompt: text, forkFrom: id })
    : useShared
      ? createSharedSession({ cwd: rec.cwd, prompt: text, resume: id, ...(resumeModels.get(id) ? { model: resumeModels.get(id) } : {}) })
      : (adoptTerminal(id, rec.cwd, resumeModels.get(id)), sendPrompt(id, text, undefined, o.clientId), id)
  if (!live) resumeModels.delete(id)
  return { id: newId, queued: false, forked: live }
}

/** An ended session can't resume: the folder it ran in has gone (`claude rm` takes a job's worktree with it). */
const folderGone = (cwd: string) => new HttpError(409, 'folder_gone', `The folder it ran in is gone from the ${MACHINE}: ${cwd}`)

/** Sessions can be `claude agents` jobs here, and this one can be: not on another provider, whose environment is the holder's to give, nor one that carries a switch's context; and `--resume` needs its transcript. */
function mayRunAsJob(id: string, rec: NonNullable<ReturnType<typeof getSession>>): boolean {
  const provider = getManaged(id)?.providerId ?? rec.providerId
  return settings.claudeAgents === true && (provider == null || provider === 'anthropic') && !getManaged(id)?.context && existsSync(rec.transcriptPath)
}

/** An ended conversation goes on as a `claude agents` job, with no prompt, as /resume in the agent view: `claude --bg --resume <id> --name <its title>`. Returns the session it runs as (a copy's id when Claude Code says it runs somewhere already). */
async function resumeAsJob(id: string, rec: NonNullable<ReturnType<typeof getSession>>): Promise<string> {
  const model = resumeModels.get(id) ?? getManaged(id)?.model ?? undefined
  const mode = RESTART_MODES.has(rec.permissionMode) ? rec.permissionMode : undefined
  const effort = isClaudeEffort(rec.effort) ? rec.effort : undefined
  const at = await createAgentsSession({ cwd: rec.cwd, resume: id, ...(rec.title && rec.title !== 'New session' ? { name: rec.title } : {}), ...(model ? { model } : {}), ...(mode ? { permissionMode: mode } : {}), ...(effort ? { effort } : {}) })
  resumeModels.delete(id)
  return at
}

/**
 * `POST /v1/sessions/{id}/resume`, for a client that resumes with no prompt (the Android app resumes by a prompt, promptSession): the ended conversation runs again under its own id,
 * with no prompt, so no turn and nothing spent, and shows on Home; as /resume in the agent view, a
 * `claude agents` job with settings.claudeAgents (not on another provider, whose environment is the
 * holder's to give, nor one that carries a switch's context), else in a new shared terminal, or with no
 * shared terminals the daemon's own at its next prompt. Never for a session that's running already or
 * that went on in another one (the chat says where): those just answer. 409 `folder_gone` when the
 * folder it ran in has gone (`claude rm` takes a job's worktree with it), and it stays in History.
 */
async function resumeWithoutPrompt(id: string): Promise<{ session: ReturnType<typeof listSessions>[number] | undefined; forked: boolean }> {
  const rec = getSession(id)
  if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
  const answer = (at = id, forked = false) => ({ session: listSessions().find((x) => x.id === at), forked })
  if (linkOf(id).to) return answer()
  if (isCodex(id)) {
    await resumeCodex(id)
    return answer()
  }
  if (rec.state !== 'ended') {
    undelete(id)
    return answer()
  }
  if (isSdk(id)) {
    undelete(id)
    upsertSession(id, { state: 'idle', activity: null, lastActivityAt: Date.now() })
    return answer()
  }
  if (!existsSync(rec.cwd)) throw folderGone(rec.cwd)
  undelete(id)
  const useShared = await shared()
  if (!useShared) {
    await needSdk()
    adoptTerminal(id, rec.cwd, resumeModels.get(id))
    resumeModels.delete(id)
    upsertSession(id, { state: 'idle', activity: null, lastActivityAt: Date.now() })
    return answer()
  }
  const model = resumeModels.get(id) ?? getManaged(id)?.model ?? undefined
  const mode = RESTART_MODES.has(rec.permissionMode) ? rec.permissionMode : undefined
  const at = mayRunAsJob(id, rec)
    ? await resumeAsJob(id, rec)
    : createSharedSession({ cwd: rec.cwd, resume: id, ...(model ? { model } : {}), ...(mode ? { permissionMode: mode } : {}) })
  resumeModels.delete(id)
  return answer(at, at !== id)
}

/**
 * A provider was added or changed: a new key or address is checked at once and the answer waits
 * for it (8 s at most) so the editor can say "Key works", "refused this key" or "nothing answers
 * there" (docs/PROTOCOL.md, "Providers": `check`, null when nothing new needed one). OpenRouter's
 * check is its balance read (balance.ts); a refused key shows on the provider as well.
 */
async function afterSave(saved: ProviderSaved): Promise<{ provider: unknown; check: ProviderCheck | null; keyDropped: boolean }> {
  const p = saved.provider
  let verdict: ProviderCheck | null = null
  if (!p.builtIn && (saved.keyChanged || saved.addressChanged)) {
    if (hasBalance(p)) {
      await providerSaved(p.id, true)
      const bal = listProviders().find((x) => x.id === p.id)?.balance ?? null
      const state = bal?.error === 'bad_key' ? 'bad_key' : bal && bal.error === null ? 'ok' : 'unreachable'
      verdict = { state, text: state === 'ok' ? (bal?.remaining != null ? `Key works. $${bal.remaining.toFixed(2)} left.` : 'Key works.') : state === 'bad_key' ? `${p.name} refused this key.` : `Saved. Couldn’t reach ${p.name} to check the key.`, models: null, balance: bal, checkedAt: Date.now() }
    } else if (p.kind === 'custom' && p.baseUrl) {
      verdict = await checkProvider({ kind: p.kind, name: p.name, baseUrl: p.baseUrl, apiKey: p.apiKey })
      if (verdict.state === 'bad_key') providerKeyRefused(p.id, verdict.text)
    }
  }
  broadcast({ t: 'providers', providers: listProviders() })
  return { provider: listProviders().find((x) => x.id === p.id), check: verdict, keyDropped: saved.keyDropped }
}

/**
 * Move session [id] to provider [providerId], as `POST /v1/sessions/{id}/provider`. Returns the
 * session it goes on in and whether that's a fork. 404 `no_session`, `no_provider`; 409 `busy`,
 * `same_provider`, `terminal_busy`.
 */
export async function moveSession(id: string, providerId: string): Promise<{ id: string; forked: boolean }> {
  const rec = getSession(id)
  if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
  if (isCodex(id)) throw notForCodex()
  const p = providerId ? findProvider(providerId) : null
  if (!p) throw new HttpError(404, 'no_provider', `That provider isn’t set up on this ${MACHINE}.`)
  // A move still under way (its old claude closing, the new one starting): one at a time, or a
  // second restart would close the terminal the first just opened.
  if (isRestarting(id)) throw new HttpError(409, 'busy', 'This session is moving to another provider right now. Try again in a moment.')
  if (p.id === rec.providerId) throw new HttpError(409, 'same_provider', 'This session already runs on that provider.')
  // A session a limit stopped may show Claude Code's own dialog about it (what to do about the
  // limit): that waits on nothing another provider can't do. An approval still does.
  const limitDialog = rec.state === 'needs_you' && !!rec.blocked && !pendingApprovals().some((a) => a.sessionId === id)
  if (rec.state === 'working' || (rec.state === 'needs_you' && !limitDialog) || rec.state === 'starting' || isRunning(id)) throw new HttpError(409, 'busy', 'Claude is still at work in this session. Try again once it stops.')
  const tid = termOf(id)
  return switchProvider(rec, p.id, tid)
}

/** A model the owner chose for an ended session, for when it resumes (a session the daemon doesn't run otherwise has no record to keep it in). */
const resumeModels = new Map<string, string | null>()

/**
 * Session [id]'s model, as `POST /v1/sessions/{id}/model {model, confirmPaid?}`: one of
 * `GET /v1/models`' for its provider (`null` or "default": the provider's default). Shown at once.
 * A shared terminal [tid] gets `/model <value>` typed (Claude Code takes it while Claude works, from
 * its next request; a `claude agents` job's through `claude attach`, [agentsJob], as the effort
 * route; never into a holder that shows another session); a session the daemon runs takes it from
 * its next turn; an ended one when it resumes. A terminal Hypernova doesn't hold can't be typed
 * into. Nothing is recorded that wasn't applied. On a provider other than the subscription (it
 * costs money) only with `confirmPaid: true`. Where Claude Code asks "Switch model?" first
 * (model-confirm.ts), it's answered "No, go back" at once and refused with 409 `confirm_switch`
 * and Claude Code's own words; `confirmSwitch: true` answers Yes, and only then is it recorded.
 */
export async function setSessionModel(id: string, b: any, tid: string | null = termOf(id), agentsJob = false): Promise<{ model: string | null; session: ReturnType<typeof listSessions>[number] | undefined; applies: 'now' | 'next_turn' }> {
  const rec = getSession(id)
  if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
  const raw = b?.model
  const want = raw === null || raw === 'default' ? null : typeof raw === 'string' && raw.trim() ? raw.trim() : undefined
  if (want === undefined) throw new HttpError(400, 'unknown_model', 'Say which model: one from the list, or null for the default.')
  if (isCodex(id)) {
    // One of Codex's own (GET /v1/codex/models), with an effort it offers; null: its default.
    const list = await codexModels()
    const opt = want === null ? list.find((o) => o.isDefault) : list.find((o) => o.value === want)
    if (!opt) throw new HttpError(400, 'unknown_model', 'Codex doesn’t offer that model here.')
    const effort = typeof b?.effort === 'string' && b.effort ? b.effort : undefined
    if (effort && !opt.efforts.includes(effort)) throw new HttpError(400, 'unknown_effort', `${opt.name} doesn’t offer that reasoning effort.`)
    const applies = setCodexModel(id, opt.value, effort)
    return { model: opt.value, session: listSessions().find((x) => x.id === id), applies }
  }
  const provider = getProvider(rec.providerId)
  const list = (await listModels(provider.id))[0]
  const opt = list?.models.find((o) => (want === null ? o.value === null : o.value === want || o.model === want))
  if (!opt) throw new HttpError(400, 'unknown_model', `${provider.name} doesn’t offer that model here.`)
  const free = !!opt.price && opt.price.input === 0 && opt.price.output === 0
  if (provider.kind !== 'anthropic' && !free && b?.confirmPaid !== true && b?.paid !== true) {
    throw new HttpError(409, 'confirm_paid', `This session runs on ${provider.name}, which costs money. Confirm to switch its model.`)
  }
  // What Claude Code takes, and what the session shows (the id when the list knows it).
  const value = opt.value
  const shown = opt.model ?? opt.value
  const busy = (reason: string, message: string, extra?: Record<string, unknown>) => new HttpError(409, 'busy', message, { reason, ...(extra ?? {}) })
  const keep = () => {
    const m = getManaged(id)
    if (m && m.model !== value) saveManaged({ ...m, model: value })
  }
  let applies: 'now' | 'next_turn'
  // A `claude agents` job whose `claude attach` didn't open, or a holder showing another job or the
  // agent list: /model there would change another session's model.
  if (agentsJob && !tid) throw busy('terminal_busy', 'The background session didn’t open. Try again in a moment.')
  if (tid && attachDrifted(tid, id)) throw busy('terminal_busy', 'The terminal shows another session. Try again in a moment.')
  if (tid) {
    if (pendingApprovals().some((a) => a.sessionId === id)) throw busy('needs_answer', 'Claude is waiting for your answer. Answer it first, then change the model.')
    const t = await typeAsking(tid, 'model', `/model ${value ?? 'default'}`, b?.confirmSwitch === true)
    const r = t.typed
    if (!r.ok) {
      if (r.reason === 'no_input') throw busy('waiting', 'Claude is showing something in the terminal (a question or a menu). Answer it first, then change the model.')
      if (r.reason === 'busy_input') throw busy('typing', `There’s unsent text in this session’s terminal on the ${MACHINE}. Send or clear it there first.`, r.text ? { pending: r.text } : undefined)
      if (r.reason === 'not_started') throw busy('starting', 'The session is still starting. Try again in a moment.')
      throw busy('terminal_busy', 'The terminal didn’t answer. Try again in a moment.')
    }
    // Claude Code asked "Switch model?". Nothing is recorded unless it was answered Yes and has closed.
    askedRefusal('model', t, b?.confirmSwitch === true)
    keep()
    applies = rec.state === 'working' || rec.state === 'starting' ? 'next_turn' : 'now'
  } else if (isSdk(id)) {
    keep()
    applies = isRunning(id) ? 'next_turn' : 'now'
  } else if (isLiveTerminal(id)) {
    throw new HttpError(409, 'terminal_model', `This session runs in a terminal Hypernova doesn’t hold. Type /model there on the ${MACHINE}.`)
  } else {
    // Ended: it runs on this model once it resumes.
    keep()
    resumeModels.set(id, value)
    applies = 'next_turn'
  }
  upsertSession(id, { model: shown })
  return { model: shown, session: listSessions().find((x) => x.id === id), applies }
}

/** The words for Claude Code's question about each change, in its refusals. */
const ASKED_WORDS: Record<AskKind, { about: string; thing: string; before: string }> = {
  model: { about: 'switching models', thing: 'model', before: 'switching' },
  effort: { about: 'changing the effort level', thing: 'effort', before: 'changing the effort' },
}

/**
 * Where Claude Code asked about a [kind] change typed into its terminal ([t], model-confirm.ts), why nothing is recorded:
 * the dialog stayed up, someone at the computer answered first, or Yes didn't take ([confirmed]); unconfirmed, 409
 * `confirm_switch` with Claude Code's own title and warning for the phone to ask with, and its words in the message for
 * an older one. Nothing when it didn't ask or took Yes.
 */
function askedRefusal(kind: AskKind, t: AskTyped, confirmed: boolean): void {
  if (!t.asked) return
  const w = ASKED_WORDS[kind]
  const busy = (reason: string, message: string) => new HttpError(409, 'busy', message, { reason })
  if (t.stuck) throw busy('waiting', `Claude Code’s question about ${w.about} didn’t close. Answer it in the terminal.`)
  if (t.answered === null) throw busy('terminal_busy', `Claude Code’s question about ${w.about} was answered in the terminal first. The ${w.thing} shows what it did in a moment.`)
  if (t.answered === 'no' && confirmed) throw busy('terminal_busy', `Claude Code’s question about ${w.about} didn’t take Yes, so the ${w.thing} stays as it was. Try again in a moment.`)
  if (t.answered === 'no') {
    const words = t.asked.warning.map((p) => (/[.!?…]$/.test(p) ? p : `${p}.`)).join(' ')
    throw new HttpError(409, 'confirm_switch', `Claude Code asked before ${w.before}, and the ${w.thing} stays as it was: ${t.asked.title} ${words}`, { title: t.asked.title, warning: t.asked.warning })
  }
}

/**
 * Session [id]'s reasoning effort, as `POST /v1/sessions/{id}/effort {effort}`: one of Claude Code's
 * levels. Its shared terminal [tid] gets `/effort <level>` typed, as the model route types `/model`
 * (a `claude agents` job's through `claude attach`, [agentsJob]; never into a holder that shows
 * another session); a session the daemon runs takes it from its next turn. A terminal Hypernova
 * doesn't hold, or an ended session, can't take it from here. Shown at once; Claude Code's status
 * line has the last word (hub.ts, noteStatusEffort). Where Claude Code asks "Change effort level?"
 * first (model-confirm.ts), as the model route: answered "No, go back" at once and refused with 409
 * `confirm_switch` and its own words; [confirm] (`confirmSwitch: true`) answers Yes, and only then is
 * it recorded.
 */
async function setSessionEffort(id: string, raw: unknown, tid: string | null, agentsJob: boolean, confirm = false): Promise<{ effort: string; session: ReturnType<typeof listSessions>[number] | undefined; applies: 'now' | 'next_turn' }> {
  const rec = getSession(id)
  if (!rec) throw new HttpError(404, 'no_session', 'That session no longer exists.')
  if (!isClaudeEffort(raw)) throw new HttpError(400, 'unknown_effort', 'Claude Code’s effort is low, medium, high, xhigh or max.')
  const effort = raw
  const busy = (reason: string, message: string, extra?: Record<string, unknown>) => new HttpError(409, 'busy', message, { reason, ...(extra ?? {}) })
  let applies: 'now' | 'next_turn'
  // A `claude agents` job whose `claude attach` didn't open, or a holder showing another job or the
  // agent list: /effort there would change another session's effort.
  if (agentsJob && !tid) throw busy('terminal_busy', 'The background session didn’t open. Try again in a moment.')
  if (tid && attachDrifted(tid, id)) throw busy('terminal_busy', 'The terminal shows another session. Try again in a moment.')
  if (tid) {
    if (pendingApprovals().some((a) => a.sessionId === id)) throw busy('needs_answer', 'Claude is waiting for your answer. Answer it first, then change the effort.')
    const t = await typeAsking(tid, 'effort', `/effort ${effort}`, confirm)
    const r = t.typed
    if (!r.ok) {
      if (r.reason === 'no_input') throw busy('waiting', 'Claude is showing something in the terminal (a question or a menu). Answer it first, then change the effort.')
      if (r.reason === 'busy_input') throw busy('typing', `There’s unsent text in this session’s terminal on the ${MACHINE}. Send or clear it there first.`, r.text ? { pending: r.text } : undefined)
      if (r.reason === 'not_started') throw busy('starting', 'The session is still starting. Try again in a moment.')
      throw busy('terminal_busy', 'The terminal didn’t answer. Try again in a moment.')
    }
    // Claude Code asked "Change effort level?". Nothing is recorded unless it was answered Yes and has closed.
    askedRefusal('effort', t, confirm)
    const m = getManaged(id)
    if (m && m.effort !== effort) saveManaged({ ...m, effort })
    applies = rec.state === 'working' || rec.state === 'starting' ? 'next_turn' : 'now'
    upsertSession(id, { effort })
  } else if (isSdk(id)) {
    applies = setEffort(id, effort)
  } else if (isLiveTerminal(id)) {
    throw new HttpError(409, 'terminal_effort', `This session runs in a terminal Hypernova doesn’t hold. Type /effort there on the ${MACHINE}.`)
  } else throw new HttpError(409, 'not_open', 'Only an open session’s effort can be changed.')
  noteEffortSet(id)
  return { effort, session: listSessions().find((x) => x.id === id), applies }
}

/** A shared terminal Hypernova started for this session itself (the phone's), which it may restart. */
const heldHere = (rec: NonNullable<ReturnType<typeof getSession>>) => rec.origin === 'hypernova' && getManaged(rec.id)?.engine === 'term'

/** What's refused about a folder as New session refuses it: it must be there. Null: it's fine. */
function folderRefusal(path: unknown): HttpError | null {
  const cwd = typeof path === 'string' && path ? path : null
  if (!cwd) return new HttpError(400, 'no_project', 'Pick a project for the session.')
  const full = allowedPath(cwd) ?? (existsSync(cwd) ? cwd : null)
  // A path in the projects folder passes allowedPath whether or not it's there (a typed one, a
  // folder deleted since): it has to be a folder that exists, or Claude Code can't start in it.
  return !full || !isDir(full) ? new HttpError(400, 'bad_project', 'That project folder doesn’t exist.') : null
}

/**
 * New session, what the route and a scheduled message's start (below) share: which agent, the same folder and mode
 * checks, in a shared terminal or as a `claude agents` job or through the SDK. Returns the session's id.
 */
async function startNewSession(b: any, files: string[], o: { title?: string | null; mcpArgs?: string[]; approvedMcpOnly?: boolean } = {}): Promise<string> {
  // Which agent: Claude Code (none, or "claude"), or Codex (codex-link.ts).
  if (b.agent != null && b.agent !== 'claude' && b.agent !== 'codex') throw new HttpError(400, 'bad_agent', 'Pick Claude or Codex.')
  // No agent named: Claude Code, or Codex on a computer without it.
  const codex = b.agent === 'codex' || (b.agent == null && !claudeHere() && codexBinary().ok)
  if (!String(b.prompt ?? '').trim() && !files.length) throw new HttpError(400, 'no_prompt', `Write what you want ${codex ? 'Codex' : 'Claude'} to do.`)
  let cwd = b.projectPath as string | undefined
  if (b.newProject?.name) cwd = createProject(String(b.newProject.name), b.newProject.git !== false).path
  const refused = folderRefusal(cwd)
  if (refused) throw refused
  const full = (allowedPath(cwd!) ?? cwd)!
  // A folder macOS guards (Documents, Desktop, iCloud Drive, an external disk) from the service:
  // said now, not as a session stalled on a dialog on the Mac while its owner is away.
  const opens = await folderOpens(full)
  if (opens) throw new HttpError(409, opens.code, opens.message)
  const title = o.title ?? undefined
  if (codex) {
    const mode = b.permissionMode ?? 'read-only'
    if (!isCodexMode(mode)) throw new HttpError(400, 'bad_mode', 'Codex runs read-only or workspace-write.')
    const clientId = typeof b.clientId === 'string' && /^[\w-]{1,64}$/.test(b.clientId) ? b.clientId : undefined
    const text = (v: unknown) => (typeof v === 'string' && v.trim() ? v.trim() : null)
    return await createCodexSession({ cwd: full, prompt: withAttachments(String(b.prompt ?? ''), files), clientId, model: text(b.model), effort: text(b.effort), mode, ...(title ? { title } : {}) })
  }
  // Claude Code won't run bypass mode as root (it would exit at once): said now, with the way out.
  if (b.permissionMode === 'bypassPermissions' && bypassBlockedByRoot()) throw new HttpError(409, 'bypass_root', 'Claude Code won’t skip permissions as root. Run Hypernova as a normal user (see docs/LINUX.md), or pick another mode.')
  // Claude Code's reasoning effort for this session (`--effort`); none: its own default.
  const effort = b.effort == null || b.effort === '' ? null : b.effort
  if (effort !== null && !isClaudeEffort(effort)) throw new HttpError(400, 'unknown_effort', 'Claude Code’s effort is low, medium, high, xhigh or max.')
  const opts = { cwd: full, providerId: b.providerId, model: b.model, permissionMode: b.permissionMode, effort, prompt: withAttachments(String(b.prompt ?? ''), files), ...(title ? { title } : {}) }
  const inTerminal = await shared()
  if (!inTerminal) await needSdk()
  // settings.claudeAgents: in Claude Code's background daemon, so it shows in `claude agents`
  // (on the subscription only: another provider's environment is the holder's to give).
  const agents = inTerminal && settings.claudeAgents === true && (b.providerId == null || b.providerId === 'anthropic')
  const held = { ...(o.mcpArgs ? { extraArgs: o.mcpArgs } : {}) }
  return agents ? await createAgentsSession({ ...opts, ...held }) : inTerminal ? createSharedSession({ ...opts, ...held }) : createSession({ ...opts, ...(o.approvedMcpOnly ? { approvedMcpOnly: true } : {}) })
}

/** The modes a scheduled new session may name (null: the agent's own default, worked out when it goes). Bypass needs the same explicit yes the server wants for anything else that loosens permissions. */
const CLAUDE_START_MODES = ['default', 'acceptEdits', 'plan', 'auto', 'bypassPermissions']
function checkedNewSession(ns: any, confirmed: boolean): any {
  // What isn't the right shape is the store's to refuse.
  if (!ns || typeof ns !== 'object' || typeof ns.folder !== 'string') return ns
  const mode = ns.permissionMode
  if (mode != null) {
    if (ns.agent === 'codex' ? !isCodexMode(mode) : !CLAUDE_START_MODES.includes(mode)) throw new HttpError(400, 'bad_mode', 'That isn’t a permission mode this can start in.')
    if (mode === 'bypassPermissions') {
      if (!confirmed) throw new HttpError(403, 'confirm_run', 'Starting this on its own in Bypass, with nobody watching, needs your confirmation. Confirm it first.')
      if (bypassBlockedByRoot()) throw new HttpError(409, 'bypass_root', 'Claude Code won’t skip permissions as root. Run Hypernova as a normal user (see docs/LINUX.md), or pick another mode.')
    }
  }
  const refused = folderRefusal(ns.folder)
  if (refused) throw refused
  return { ...ns, folder: allowedPath(ns.folder) ?? ns.folder }
}

// A waiting message's refusals, each its own status and plain words (deferred-link.ts).
const DEFERRED_REFUSALS: Record<string, [number, string]> = {
  bad_target: [400, 'Name the session it’s for, or a folder to start one in.'],
  bad_text: [400, 'Write the message: 1 to 100,000 characters.'],
  bad_when: [400, 'That isn’t a time or condition it can wait for.'],
  in_the_past: [400, 'That time has already passed.'],
  too_many: [409, 'Too many messages are waiting already. Cancel some first.'],
  in_flight: [409, 'That message is being sent right now.'],
  not_found: [404, 'That message isn’t waiting any more.'],
}

async function deferredRoutes(req: IncomingMessage, res: ServerResponse, url: URL, path: string, m: string | undefined): Promise<void> {
  const store = deferred()
  try {
    if (path === '/v2/deferred' && m === 'GET') return json(res, 200, { items: store.list(url.searchParams.get('session') ?? undefined).map(deferredView), paused: store.paused() })
    if (path === '/v2/deferred' && m === 'POST') {
      const b = await readJsonBody(req)
      if (b?.newSession == null && (typeof b?.sessionId !== 'string' || !b.sessionId)) throw new HttpError(400, 'bad_session', 'Name the session it’s for.')
      const newSession = b.newSession != null ? checkedNewSession(b.newSession, b.confirmRun === true) : undefined
      const files = attachments(b)
      // The words as they'd go, the store refusing what can't (no words and no files, a text that isn't one).
      const text = files.length && (b.text == null || typeof b.text === 'string') ? withAttachments(String(b.text ?? '').trim(), files) : b.text
      return json(res, 200, { item: deferredView(store.add({ ...(b.sessionId != null ? { sessionId: b.sessionId } : {}), ...(newSession != null ? { newSession } : {}), text, when: b.when })) })
    }
    if (path === '/v2/deferred/paused' && m === 'POST') {
      const b = await readJsonBody(req)
      if (typeof b?.paused !== 'boolean') throw new HttpError(400, 'bad_value', 'Say paused: true or false.')
      store.pauseAll(b.paused)
      return json(res, 200, { paused: store.paused() })
    }
    const one = /^\/v2\/deferred\/([\w-]+)(?:\/(retry|send-now))?$/.exec(path)
    if (one && !one[2] && m === 'PUT') {
      const b = await readJsonBody(req)
      const item = store.list().find((i) => i.id === one[1])
      if (!item) throw new DeferredError('not_found')
      const files = b?.attachments != null ? attachments(b, deferredView(item).files.map((f) => f.path)) : undefined
      const text = b?.text !== undefined || files ? { text: editedText(item, b?.text, files) as string } : {}
      const newSession = b?.newSession !== undefined ? { newSession: checkedNewSession(b.newSession, b.confirmRun === true) } : {}
      return json(res, 200, { item: deferredView(store.edit(item.id, { ...text, ...(b?.when !== undefined ? { when: b.when } : {}), ...newSession })) })
    }
    if (one && !one[2] && m === 'DELETE') {
      if (!store.cancel(one[1]!)) throw new DeferredError('not_found')
      return json(res, 200, { ok: true })
    }
    if (one && one[2] === 'retry' && m === 'POST') return json(res, 200, { item: deferredView(store.retry(one[1]!)) })
    if (one && one[2] === 'send-now' && m === 'POST') return json(res, 200, { item: deferredView(sendNow(one[1]!)) })
  } catch (e) {
    if (e instanceof DeferredError) {
      const [status, words] = DEFERRED_REFUSALS[e.code] ?? [400, e.message]
      throw new HttpError(status, e.code, words)
    }
    throw e
  }
  throw new HttpError(404, 'not_found', 'Unknown endpoint.')
}

// A waiting message goes the way a client's own message does, and never forks a session open elsewhere.
useDeferredOps({
  current: (id) => goesOnIn(wentOn(id)),
  send: (id, text) => promptSession(goesOnIn(wentOn(id)), text, { noFork: true }),
  start: (o) => startNewSession({ agent: o.agent, projectPath: o.folder, permissionMode: o.permissionMode, prompt: o.prompt }, [], { title: o.title, ...(o.mcpArgs ? { mcpArgs: o.mcpArgs } : {}), approvedMcpOnly: true }),
})

// ── Fork: held prompts (held.ts; docs/PROTOCOL.md, "Held prompts") ──────────
/**
 * A prompt from the phone app (`hold: true`): sent as [promptSession] sends it, or, when Claude
 * waits on the owner (`needs_answer`: an approval, a question or a plan; `waiting`: a dialog or
 * menu instead of the input box), held for the session and typed in once the box is back. Behind
 * prompts already held for an open session, it's held too, so they go in order.
 */
export async function promptOrHold(id: string, text: string, clientId?: string): Promise<{ id: string; queued: boolean; forked?: boolean; heldId?: string }> {
  // One of Claude Code's commands it runs at once (/btw, /status…): never held, behind other held
  // prompts or a dialog, as the side-question route never holds /btw. Typed now, or the route's 409.
  if (isImmediateCommand(text)) return await promptSession(id, text, { clientId })
  const held = () => ({ id, queued: true, heldId: hold(id, text, clientId ?? null).id })
  if (rebuildingQueue(id) || (heldOf(id).length && heldReady(id) !== 'ended')) return held()
  // Claude at work: a command waits here, not in Claude Code's queue, and so does whatever follows one,
  // or a message would overtake it there.
  const r = getSession(id)
  if (r && r.state !== 'ended' && claudeCodeQueues(id) && waitsHere(r, text)) return held()
  try {
    return await promptSession(id, text, { clientId })
  } catch (e) {
    if (e instanceof HttpError && (e.code === 'needs_answer' || e.code === 'waiting')) return held()
    throw e
  }
}

/**
 * Whether session [id]'s input box could be back: nothing waits on the owner there (no approval,
 * no menu, not needs_you) and it isn't starting, and it has a terminal Hypernova holds, or is a
 * `claude agents` job `claude attach` reaches. Typing then says for sure (`no_input` otherwise).
 * [prompt], when it's that prompt's turn: it may have to wait for the turn or a command ([waitsHere]).
 * A session the daemon runs itself, or Codex, has a line of its own that takes it at any time.
 */
export function heldReady(id: string, prompt?: string): HeldReady {
  const r = getSession(id)
  if (!r || r.state === 'ended') return 'ended'
  if (pendingApprovals().some((a) => a.sessionId === id)) return 'wait'
  // Waiting on a question in words (a `claude agents` job, `question`): its box is open, the reply goes.
  if (r.menu || (r.state === 'needs_you' && !r.question) || r.state === 'starting') return 'wait'
  if (!claudeCodeQueues(id)) return 'ready'
  if (!termOf(id) && !(settings.claudeAgents === true && agentJobOf(id))) return 'wait'
  if (rebuildingQueue(id)) return 'wait'
  if (prompt !== undefined && waitsHere(r, prompt)) return 'wait'
  return 'ready'
}

/** Prompts for [id] go through Claude Code's own queue: not the daemon's own runs, nor Codex. */
const claudeCodeQueues = (id: string) => !isCodex(id) && !isSdk(id)

/**
 * [text] can't go into Claude Code's queue now: a command while Claude works or anything waits there
 * (it would run after whatever is typed behind it), or anything behind a command already there.
 */
function waitsHere(r: { state: string; queue: { text: string }[] }, text: string): boolean {
  if (r.queue.some((q) => waitsInQueue(q.text))) return true
  return waitsInQueue(text) && (r.state === 'working' || r.queue.length > 0)
}

/** The owner's choice about a waiting message came too late: the chat says so, on every client. */
function tooLate(id: string): void {
  putEvent(id, { id: `n:${randomUUID()}`, kind: 'notice', ts: Date.now(), text: 'That message had already gone to Claude, so it wasn’t changed.', tone: 'info' })
}

/** Where a prompt to [id] goes: the emptied conversation, if the owner cleared [id] not long ago. */
function goesOnIn(id: string): string {
  const to = clearedTo(id)
  if (to === id) return id
  const next = getSession(to)
  return getSession(id)?.state === 'ended' && next && next.state !== 'ended' ? to : id
}

const isClear = (command: string) => /^\/(clear|reset|new)$/.test(command)

/** /clear alone. Once it has run, the answer names the session the terminal moved to, so a client goes there too. Waiting behind a turn, it hasn't moved yet. */
async function clearThenFollow(id: string, command: string, clientId: string | undefined) {
  // Noted before it's typed: the terminal can be on the next session before the typing returns, and with no
  // SessionEnd hook to say so (hooks off), the move would then never be taken for /clear's.
  noteCleared(id)
  let first: Awaited<ReturnType<typeof promptOrHold>>
  try {
    first = await promptOrHold(id, command, clientId)
  } catch (e) {
    unnoteCleared(id)
    throw e
  }
  if (first.queued || ('heldId' in first && first.heldId)) return first
  noteCleared(first.id)
  for (let i = 0; i < 80 && clearedTo(first.id) === first.id; i++) {
    await new Promise((ok) => setTimeout(ok, 100))
    scanTerms()
  }
  return { ...first, id: clearedTo(first.id) }
}

/**
 * "/clear read this" as a client sent it: the command, then the words as a message of their own. Held
 * for now, the words are held behind it. Otherwise, after /clear, the words go once its terminal has moved
 * on, so the answer can name the session they went on in. What can't take them now holds them: the
 * command has run, so they're not given back to be sent with it again.
 */
async function commandThenWords(id: string, parts: { command: string; words: string }, clientId: string | undefined, replace: boolean): Promise<{ id: string; queued: boolean; forked?: boolean; heldId?: string }> {
  const first = replace ? await promptSession(id, parts.command, { replace: true }) : await promptOrHold(id, parts.command)
  if ('heldId' in first && first.heldId) return { id, queued: true, heldId: hold(id, parts.words, clientId ?? null).id }
  let at = first.id
  if (isClear(parts.command)) {
    noteCleared(at)
    for (let i = 0; i < 80 && clearedTo(at) === at; i++) {
      await new Promise((ok) => setTimeout(ok, 100))
      scanTerms()
    }
    const to = clearedTo(at)
    // Not seen moving: held, it follows when the terminal does, or comes back with a notice. Never typed where it might resume the old one.
    if (to === at && !termOf(at)) return { id: at, queued: true, heldId: hold(at, parts.words, clientId ?? null).id }
    at = to
  }
  try {
    return { ...(await promptOrHold(at, parts.words, clientId)), ...(first.forked ? { forked: true } : {}) }
  } catch (e) {
    if (e instanceof HttpError && e.code !== 'switched') return { id: at, queued: true, heldId: hold(at, parts.words, clientId ?? null).id }
    throw e
  }
}

useHeldOps({
  ready: heldReady,
  async send(id, prompt, clientId) {
    await promptSession(id, prompt, { clientId: clientId ?? undefined, noFork: true, typeOnly: true })
  },
  changed: (id) => void (getSession(id) && upsertSession(id, {})),
  unsent: (id, u) => putEvent(id, { id: `n:${randomUUID()}`, kind: 'notice', ts: Date.now(), text: u.text, tone: u.reason === 'returned' ? 'warn' : 'info', unsent: { reason: u.reason, prompts: u.prompts } }),
})
// What may bring a session's input box back: an ask answered, its state or its menu changing.
tapBroadcast((msg: any) => {
  if (msg.t === 'approval.resolved') kickHeld(msg.sessionId)
  else if (msg.t === 'session') kickHeld(msg.session?.id)
})

/** After a restart onto another provider, how long the old claude's end is still expected (its hook, its registry entry). */
const RESTART_GRACE_MS = 15_000

/** The modes a restarted terminal is given back; never bypass (owner, 2026-10-30: no bypass for agents). */
const RESTART_MODES = new Set(['default', 'manual', 'acceptEdits', 'auto', 'plan', 'dontAsk'])

/**
 * Session [rec]'s shared terminal [tid] closes and [start] opens the conversation in a new one (the
 * same id: `--resume` keeps it unless told to fork). Its id once started.
 */
async function restartInTerminal(rec: NonNullable<ReturnType<typeof getSession>>, tid: string, start: () => string): Promise<string> {
  const id = rec.id
  // Its claude process is about to go on purpose: while the terminal closes, its exit, its
  // SessionEnd hook (it gets SIGHUP) and its registry entry mustn't read as the session ending.
  // A terminal that stays open is the session's again, found by the next poll.
  const old = rec.pid ?? termChildPid(tid)
  // A minute: longer than closing the terminal can take (6 s at most).
  markRestarting(id, old, 60_000)
  upsertSession(id, { pid: null })
  if (!(await endTermAndWait(tid))) {
    clearRestarting(id)
    throw new HttpError(409, 'terminal_busy', 'The session’s terminal didn’t close. Try again in a moment.')
  }
  // Agents and workflows the old process ran in the background went with it.
  endSessionAgents(id)
  let started: string
  try {
    started = start()
  } catch (e) {
    // The old claude is gone and no new one came: the session has ended (it resumes from the
    // phone like any other), and nothing it says on its way out is passed over any more.
    clearRestarting(id)
    upsertSession(id, { state: 'ended', activity: null })
    throw e
  }
  // The old process's last word (its SessionEnd hook) may still be on its way.
  markRestarting(id, old, RESTART_GRACE_MS)
  return started
}

/**
 * Continue session [rec]'s conversation on another provider (docs/PROTOCOL.md, "Account"). An SDK
 * session takes it with its next prompt. A phone-started shared terminal (idle) restarts on the
 * same conversation with the new provider's environment, which it only reads at start. One
 * started in a Mac terminal, or one still open in a terminal Hypernova doesn't hold, forks: the
 * new session is the one to use. One that has ended resumes on the new provider.
 */
async function switchProvider(rec: NonNullable<ReturnType<typeof getSession>>, providerId: string, tid: string | null): Promise<{ id: string; forked: boolean }> {
  const id = rec.id
  if (isSdk(id)) {
    setManagedProvider(id, providerId)
    upsertSession(id, { providerId, model: null, blocked: null })
    return { id, forked: false }
  }
  if (tid && heldHere(rec)) return { id: await restartInTerminal(rec, tid, () => createSharedSession({ cwd: rec.cwd, resume: id, providerId })), forked: false }
  if (tid || isLiveTerminal(id)) {
    const newId = (await shared()) ? createSharedSession({ cwd: rec.cwd, forkFrom: id, providerId, title: rec.title }) : prepareFork(id, rec.cwd, providerId, rec.title)
    return { id: newId, forked: true }
  }
  if (await shared()) return { id: createSharedSession({ cwd: rec.cwd, resume: id, providerId }), forked: false }
  adoptTerminal(id, rec.cwd)
  setManagedProvider(id, providerId)
  upsertSession(id, { providerId, model: null, blocked: null })
  return { id, forked: false }
}

/** Adopt an ended terminal session so Hypernova can continue it in place. */
function adoptTerminal(id: string, cwd: string, model?: string | null): void {
  if (getManaged(id)) return
  // The effort it last ran at goes on with it (the SDK's option, each query), not Claude Code's default.
  const effort = getSession(id)?.effort
  saveManaged({ id, cwd, providerId: 'anthropic', model: model ?? null, permissionMode: 'default', createdAt: Date.now(), ...(isClaudeEffort(effort) ? { effort } : {}) })
  upsertSession(id, { origin: 'hypernova' })
}

// ── Local API ─────────────────────────────────────────────────────────────
async function local(c: Ctx): Promise<void> {
  const { req, res, url } = c
  const path = url.pathname
  const m = req.method ?? 'GET'
  if (path.startsWith('/hooks/')) {
    if (!hookPathOk(path) || m !== 'POST') throw new HttpError(404, 'not_found', 'Unknown hook.')
    const ev = await readJsonBody(req)
    return json(res, 200, await handleHook(ev, req, res))
  }
  if (path === '/qa' || path.startsWith('/qa/')) return qa(c, true)
  if (path === '/v1/health') return json(res, 200, { ok: true, protocol: PROTOCOL, name: macName() })
  const auth = String(req.headers.authorization ?? '')
  if (!safeEqual(auth, `Bearer ${adminToken}`)) throw new HttpError(401, 'unauthorized', 'Missing the admin token.')
  if (path === '/local/status') {
    const integ = integrationStatus()
    const dl = downloadTarget(BASE_URL)
    return json(res, 200, {
      daemonVersion: VERSION,
      apiPort: API_PORT,
      claude: { path: claudeCached(), version: claudeVersion(), sdk: sdkState() },
      // Codex as a second agent: installed, on, connected, signed in (null when it isn't installed).
      codex: codexState(),
      ...integ,
      devices: listDevices(),
      connectedClients: clientCount(),
      sessions: listSessions().filter((s) => s.state !== 'ended'),
      approvals: pendingApprovals(),
      usage: getUsage(),
      projectsRoot: settings.projectsRoot,
      // Browse outside projects (files.ts): the Mac's Settings shows the same switch as the phone.
      files: filesState(),
      // The server updating itself (server-update.ts; `hypernova auto-update`).
      update: updateView(),
      account: getAccount(),
      // The local route (lan.ts).
      lan: lanSnapshot(null),
      // Where a phone gets the app right now (the base URL's page, or the local network's), and the APK's checksum to compare.
      downloadUrl: dl.url,
      // true only for this daemon's own LAN listener (bundled APK)…
      downloadLocal: dl.local,
      // …and false when that is its address with the self-signed certificate: then the checksum below is the one to compare.
      downloadTrusted: dl.trusted,
      apk: apkInfo(),
    })
  }
  if (path === '/local/pair/start' && m === 'POST') return json(res, 200, await startPairing(url.searchParams.has('dev')))
  if (path === '/local/pair/cancel' && m === 'POST') {
    const b = await readJsonBody(req)
    return json(res, 200, { ok: true, cancelled: cancelPairing(typeof b?.code === 'string' ? b.code : null) })
  }
  if (path === '/local/integration/install' && m === 'POST') return json(res, 200, installIntegration())
  if (path === '/local/integration/uninstall' && m === 'POST') return json(res, 200, uninstallIntegration())
  if (path === '/local/devices') return json(res, 200, { devices: listDevices() })
  const dev = /^\/local\/devices\/([\w-]+)$/.exec(path)
  if (dev && m === 'DELETE') {
    const ok = removeDevice(dev[1]!)
    dropDevice(dev[1]!)
    return json(res, 200, { ok })
  }
  if (path === '/local/settings' && m === 'POST') {
    const b = await readJsonBody(req)
    // The server's debug log (debug-log.ts; `hypernova debug`): refused before anything else changes.
    const debugHours = b.debugHours ?? DEBUG_HOURS
    if (typeof debugHours !== 'number' || !(debugHours > 0) || debugHours > DEBUG_HOURS) throw new HttpError(400, 'bad_value', `Say debugHours: more than 0, up to ${DEBUG_HOURS}.`)
    if (typeof b.debugLog === 'boolean') setDebug(b.debugLog, debugHours)
    if (b.projectsRoot && existsSync(b.projectsRoot)) settings.projectsRoot = b.projectsRoot
    // The app's GitHub releases (releases.ts): turned on, a look now.
    if (typeof b.releaseCheck === 'boolean') settings.releaseCheck = b.releaseCheck
    saveSettings()
    if (b.releaseCheck === true) checkReleaseNow()
    // The server updating itself (server-update.ts): turned on, a look now; every phone hears it.
    if (typeof b.autoUpdate === 'boolean') {
      setAutoUpdate(b.autoUpdate)
      if (b.autoUpdate) checkReleaseNow()
      broadcast({ t: 'update', update: updateView() })
    }
    // Browse outside projects (files.ts): every phone hears of it, with the sessions it opens or closes.
    if (typeof b.browseOutsideProjects === 'boolean') setBrowseOutside(b.browseOutsideProjects)
    // Codex for Hypernova (codex-link.ts): connects, and the shell's `codex` function comes with it.
    if (typeof b.codex === 'boolean') setCodexEnabled(b.codex)
    // The LAN listener starts or stops at once (lan.ts).
    if (typeof b.lanAccess === 'boolean') setLanAccess(b.lanAccess)
    // Sessions in `claude agents` (claude-agents.ts): `hypernova setup` turns it on; every phone hears it.
    if (typeof b.claudeAgents === 'boolean') setClaudeAgents(b.claudeAgents)
    if (typeof b.loginContinue === 'boolean') setLoginContinue(b.loginContinue)
    if (typeof b.claudeAgents === 'boolean' || typeof b.loginContinue === 'boolean') broadcast({ t: 'claude', claude: claudeState() })
    return json(res, 200, settings)
  }
  return api({ ...c, local: true })
}

/**
 * On the LAN listener (lan.ts), what a connection without a certified device may still reach: a
 * health check, pairing, and the certificate route itself (a bearer token is the way to a first
 * certificate).
 */
function openOnLan(method: string, path: string): boolean {
  // The download page and the APK: a phone gets the app here; and the pairing page the QR code
  // opens, for a code being shown (checked by the route). No OPTIONS reaches a route.
  if (method === 'GET' && (path === '/download/android' || path === '/download/android/Hypernova.apk' || path === '/pair')) return true
  return (method === 'GET' && path === '/v1/health') || (method === 'POST' && (path === '/v1/pair' || path === '/v1/device/cert'))
}

/** A request's line when it's over: its route and how it went, never its query, its headers or its body (debug-scrub.ts). */
function noteRequest(c: Ctx, isLocal: boolean, admin: boolean): void {
  const { req, res, url, deviceId, lan } = c
  const t0 = performance.now()
  const sock = req.socket
  const wrote = sock.bytesWritten
  res.once('close', () => {
    dbg('http', 'request', { via: lan ? 'lan' : isLocal ? 'local' : 'api', method: req.method, route: url.pathname, status: res.statusCode, ms: Math.round(performance.now() - t0), device: deviceId, admin: admin || undefined, in: Number(req.headers['content-length']) || 0, out: sock.bytesWritten - wrote, done: res.writableFinished ? undefined : false })
  })
}

/** A feed's type, from the head of its JSON: it's never parsed for this, and nothing else of it is read. */
const wsType = (s: string): string => /^\{"t":"([\w-]{1,40})"/.exec(s.slice(0, 50))?.[1] ?? 'other'

function handler(isLocal: boolean, lan = false) {
  return async (req: IncomingMessage, res: ServerResponse) => {
    const url = new URL(req.url ?? '/', 'http://x')
    // Requests through a proxy carry X-Forwarded-For; only direct loopback is "local".
    const direct = !lan && !req.headers['x-forwarded-for']
    const auth = String(req.headers.authorization ?? '')
    const token = auth.startsWith('Bearer ') ? auth.slice(7) : ''
    const device = token ? deviceForToken(token) : null
    const adminLocal = direct && token !== '' && safeEqual(token, adminToken)
    const c: Ctx = { req, res, url, local: adminLocal, deviceId: device?.id ?? null, lan }
    if (debugOn()) noteRequest(c, isLocal, !!adminLocal)
    try {
      if (lan) {
        // On the local network OPTIONS never reaches a route, whose handlers don't look at the
        // method (a preview, the download page).
        if (req.method === 'OPTIONS') throw new HttpError(404, 'not_found', 'Unknown endpoint.')
        // Mutual TLS: the phone's device certificate names it; the bearer token must agree.
        const certified = lanDevice(req.socket)
        if (!certified && !openOnLan(req.method ?? 'GET', url.pathname)) throw new HttpError(401, 'device_cert_required', 'This route needs your device certificate on the local network.')
        if (certified && device && certified.id !== device.id) throw new HttpError(401, 'wrong_device', 'That token belongs to another device.')
      }
      if (isLocal) await local(c)
      else await api(c)
    } catch (e: any) {
      const status = e instanceof HttpError ? e.status : typeof e?.status === 'number' ? e.status : 500
      // 501 is a feature this machine doesn't have (platform.ts): an answer, not a fault to log.
      if (status >= 500 && status !== 501) {
        log('http error', req.method, url.pathname, e)
        dbgError('http', 'error', e, { method: req.method, route: url.pathname, status })
      }
      // A refusal before the body was all read (an attachment past 30 MB): this connection is closed
      // after the answer, so a phone's next request never waits behind the rest of that body.
      if (!req.complete && !res.headersSent) res.setHeader('connection', 'close')
      if (!res.headersSent) json(res, status, { error: { code: e.code ?? 'error', message: e.message ?? 'Something went wrong.', ...(e.extra ?? {}) } })
      else res.end()
    }
  }
}

/** How often a live-feed socket hears `{"t":"ping"}` (the phone declares a silent one dead after 70 s). Tests lower it. */
export const wsTiming = { pingMs: 25_000 }

// Open sockets per paired phone, so forgetting a phone cuts it off at once (its live terminal too),
// and the device certificate each one came in with over the LAN listener.
const byDevice = new Map<string, Set<import('ws').WebSocket>>()
const certOf = new WeakMap<import('ws').WebSocket, string>()
function track(device: string | null, ws: import('ws').WebSocket, cert?: string): void {
  if (!device) return
  let set = byDevice.get(device)
  if (!set) byDevice.set(device, (set = new Set()))
  set.add(ws)
  if (cert) certOf.set(ws, cert)
  ws.on('close', () => set.delete(ws))
}
function dropDevice(device: string): void {
  for (const ws of byDevice.get(device) ?? []) ws.close(4001, 'unpaired')
  byDevice.delete(device)
}
/** A new device certificate: the sockets opened with an older one close (the app comes back with the new one). */
function dropOldCert(device: string, fingerprint: string): void {
  for (const ws of byDevice.get(device) ?? []) {
    const cert = certOf.get(ws)
    if (cert && cert !== fingerprint) ws.close(4002, 'certificate replaced')
  }
}

/** Start the servers (the LAN listener too, lan.ts); the returned function closes them (for tests). */
export function startServers(): () => Promise<void> {
  // A 30 MB attachment over a slow link can take a while: 15 minutes for a whole request.
  const apiServer = createServer({ requestTimeout: 15 * 60_000 }, handler(false))
  const wss = new WebSocketServer({ noServer: true, perMessageDeflate: true })
  // `lan`: on the LAN listener, only a connection with a certified device gets a socket at all.
  const onUpgrade = (lan: boolean) => (req: IncomingMessage, socket: import('node:stream').Duplex, head: Buffer) => {
    const url = new URL(req.url ?? '/', 'http://x')
    const certified = lan ? lanDevice(socket) : null
    if (lan && !certified) {
      dbg('ws', 'refused', { route: url.pathname, reason: 'no-device-cert', via: 'lan' })
      socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n')
      socket.destroy()
      return
    }
    // A phone's terminal view: a single-use ticket from POST /v1/sessions/<id>/terminal.
    const tm = /^\/v1\/terms\/([\w-]+)\/ws$/.exec(url.pathname)
    if (tm) {
      const t = redeemTicket(url.searchParams.get('ticket') ?? '')
      // Over the LAN, the ticket must be the certified device's own.
      if (!t || t.term !== tm[1] || (certified && t.device !== certified.id)) {
        dbg('ws', 'refused', { route: url.pathname, reason: 'bad-ticket', via: lan ? 'lan' : 'api' })
        socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n')
        socket.destroy()
        return
      }
      wss.handleUpgrade(req, socket, head, (ws) => {
        track(t.device, ws, certified?.certFingerprint)
        // Keys and screens go through here: how much, once, when it closes.
        if (debugOn()) {
          const t0 = performance.now()
          dbg('ws', 'open', { kind: 'terminal', term: t.term, device: t.device, via: lan ? 'lan' : 'api' })
          ws.on('close', (code, reason) => dbg('ws', 'close', { kind: 'terminal', term: t.term, device: t.device, code, reason: reason.toString('utf8').replace(/\s+/g, '_'), ms: Math.round(performance.now() - t0), in: (socket as import('node:net').Socket).bytesRead, out: (socket as import('node:net').Socket).bytesWritten }))
        }
        relayPhone(t.term, ws, Number(url.searchParams.get('cols')) || 60, Number(url.searchParams.get('rows')) || 30)
      })
      return
    }
    const auth = String(req.headers.authorization ?? '')
    const token = auth.startsWith('Bearer ') ? auth.slice(7) : (url.searchParams.get('token') ?? '')
    const direct = !lan && !req.headers['x-forwarded-for']
    let device = token ? deviceForToken(token) : null
    // The certificate and the token must be one device's.
    if (certified && device && certified.id !== device.id) device = null
    const admin = !device && direct && !!token && safeEqual(token, adminToken)
    const keep = (ws: import('ws').WebSocket) => track(device?.id ?? null, ws, certified?.certFingerprint)
    const ok = url.pathname === '/v1/ws' && token && (device || admin)
    if (!ok) {
      dbg('ws', 'refused', { route: url.pathname, reason: 'not-paired', via: lan ? 'lan' : 'api' })
      socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n')
      socket.destroy()
      return
    }
    wss.handleUpgrade(req, socket, head, (ws) => {
      keep(ws)
      const sendSnapshot = () => {
        if (ws.readyState !== ws.OPEN) return
        const s = JSON.stringify({ t: 'snapshot', snapshot: snapshot(device?.id ?? null) })
        dbg('ws', 'out', { device: device?.id, type: 'snapshot', size: s.length })
        ws.send(s)
      }
      const remove = addClient({
        send: (s) => {
          if (ws.readyState !== ws.OPEN) return
          if (debugOn()) dbg('ws', 'out', { device: device?.id, type: wsType(s), size: s.length })
          ws.send(s)
        },
        phone: !!device,
        ...(device ? { resync: () => void sendSnapshot() } : {}),
      })
      const t0 = performance.now()
      dbg('ws', 'open', { kind: 'feed', device: device?.id, admin: admin || undefined, via: lan ? 'lan' : 'api' })
      sendSnapshot()
      const ping = setInterval(() => ws.readyState === ws.OPEN && ws.send('{"t":"ping"}'), wsTiming.pingMs)
      ws.on('close', (code, reason) => {
        clearInterval(ping)
        remove()
        dbg('ws', 'close', { kind: 'feed', device: device?.id, code, reason: reason.toString('utf8').replace(/\s+/g, '_'), ms: Math.round(performance.now() - t0) })
      })
      ws.on('error', () => {})
      ws.on('message', (d: Buffer) => {
        if (debugOn()) dbg('ws', 'in', { device: device?.id, type: wsType(d.toString('utf8', 0, 50)), size: d.length })
      })
    })
  }
  apiServer.on('upgrade', onUpgrade(false))
  apiServer.listen(API_PORT, '127.0.0.1', () => log(`api on 127.0.0.1:${API_PORT}`))
  // The same API over HTTPS on the local network, when the setting allows (lan.ts).
  startLan(handler(false, true), onUpgrade(true))
  const localServer = createServer(handler(true))
  localServer.listen(LOCAL_PORT, '127.0.0.1', () => log(`local api on 127.0.0.1:${LOCAL_PORT}`))
  apiServer.on('error', (e) => {
    log('api server error', e)
    process.exit(1)
  })
  localServer.on('error', (e) => {
    log('local server error', e)
    process.exit(1)
  })
  // The debug log turned on or off, from anywhere, or run out: every client hears (debug-log.ts).
  onDebugChange(() => broadcast({ t: 'debug', debug: debugView() }))
  // An agent's update left running by the last daemon finishes here (agent-update.ts).
  // The daily look for a newer Claude Code or Codex starts its clock: the first well after the start (docs/DECISIONS.md, "A daily look for a newer agent").
  startAgentUpdates(afterAgentUpdate, { codexOn: () => settings.codex === true, versionNow: (agent) => (agent === 'claude' ? claudeNow() : codexState()?.version ?? null) }, noticeChanged)
  // The APK handed out, as the snapshot says it now; a change later reaches every client as {t:"app"}.
  saidApp = JSON.stringify(appInfo())
  const appWatch = setInterval(announceApp, 5000)
  appWatch.unref()
  return async () => {
    clearInterval(appWatch)
    for (const ws of wss.clients) ws.terminate()
    apiServer.closeAllConnections()
    localServer.closeAllConnections()
    await Promise.all([new Promise((r) => apiServer.close(r)), new Promise((r) => localServer.close(r)), stopLan()])
  }
}
