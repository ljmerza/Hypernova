// The server's snapshot, settings, agents, providers, account, files and the local API's own routes.
import type { IncomingMessage, ServerResponse } from 'node:http'
import { Refusal, answer, publicBase } from './kit.ts'
import type { Call, Route } from './kit.ts'
import { obj, given, within, kb } from './settings-util.ts'
import { providerRoutes, providerViews, background } from './settings-providers.ts'
import { appOfferToWire } from './settings-wire.ts'

type Agent = 'claude' | 'codex'
type Json = (res: ServerResponse, status: number, body: unknown) => void
/** What an agent's settings function answers (another piece's answer, in the wire's names). */
type Changed = { altered?: boolean; engine: string; field: string; [k: string]: unknown }
type Undone = { engine: string; field: string; [k: string]: unknown }
export type Provider = { id: string; name: string; kind: 'anthropic' | 'openrouter' | 'custom'; builtIn?: boolean; baseUrl?: string | null; apiKey?: string | null; [k: string]: unknown }
export type ProviderView = { id: string; balance?: { remaining?: number | null; error: string | null; [k: string]: unknown } | null; [k: string]: unknown }
export type ProviderSaved = { provider: Provider; keyChanged: boolean; addressChanged: boolean; keyDropped: boolean }
/** A key check's verdict, as the wire shows it (`ProviderCheck`). */
export type ProviderCheck = { condition: string; content: string; llms: unknown; credit: unknown; verifiedTime: number; [k: string]: unknown }

export type SettingsHost = {
  now(): number
  machine: string
  apiPort: number
  version: string
  home: string
  serverId(): string
  machineName(): string
  claudeVersion(): string | null
  claudeInstalledVersion(): string | null
  claudeFound(): string | null
  sdkState(): { installed: boolean; [k: string]: unknown }
  hooksInstalled(): boolean
  timeZone(): string
  battery(): unknown
  platform: string
  unavailable: unknown
  has(feature: string): boolean
  unavailableRefusal(feature: string): Error
  settings: { projectsRoot: string; claudeAgents?: boolean; loginContinue?: boolean; releaseCheck?: boolean; codex?: boolean; [k: string]: unknown }
  saveSettings(): void
  usage(): unknown
  listSessions(): { ref: string; engine?: string; condition: string; workFolder?: string; [k: string]: unknown }[]
  replacedSessions(): unknown
  pendingApprovals(): unknown[]
  listProjects(): { location: string; [k: string]: unknown }[]
  createProject(name: string, git: boolean): unknown
  listProviders(): ProviderView[]
  account(): unknown
  lanInfo(): { listenOn: number; ips: string[]; certHash: string } | null
  hasDeviceCert(deviceId: string): boolean
  appInfo(): unknown
  filesState(): unknown
  updateView(): unknown
  debugView(): unknown
  codexState(): { release?: string | null; [k: string]: unknown } | null
  claudeStartMode(): string
  updateNotice(agent: Agent, version: string | null): unknown
  listDevices(): unknown[]
  clientCount(): number
  apkInfo(): unknown
  downloadTarget(base: string): { url: string; local: boolean; trusted: boolean }
  integrationStatus(): Record<string, unknown>
  installIntegration(): unknown
  uninstallIntegration(): unknown
  broadcast(msg: object): void
  log(...parts: unknown[]): void
  dbg(area: string, event: string, fields: Record<string, unknown>): void
  codexInstalled(): boolean
  setCodexEnabled(on: boolean): void
  sendCodexState(): void
  setClaudeAgents(on: boolean): void
  setLoginContinue(on: boolean): void
  setBrowseOutside(on: boolean): void
  setAutoUpdate(on: boolean): void
  checkReleaseNow(): void
  setLanAccess(on: boolean): void
  debugHours: number
  setDebug(on: boolean, hours: number, by?: string): unknown
  onDebugChange(f: () => void): void
  startAgentUpdates(onChange: (agent: Agent) => void, daily: { codexOn: () => boolean; versionNow: (agent: Agent) => string | null }, notice: (agent: Agent) => void): void
  refreshCodexAccount(): Promise<unknown>
  codexModels(fresh?: boolean): Promise<unknown>
  refreshUsage(): Promise<unknown>
  activityPeriod(text: string | null): unknown | null
  activityReport(period: unknown): Promise<unknown>
  searchHistory(query: string, stop: () => boolean): Promise<unknown>
  claudeModelsNow(): unknown
  claudeChoicesNow(): unknown
  settingsReply(models: unknown, claudeModels: unknown, claudeChoices: unknown): Promise<unknown>
  isRuleChange(body: unknown): boolean
  changeRule(body: unknown): Changed
  changeSetting(body: unknown, models: (agent: Agent) => Promise<unknown>): Promise<Changed>
  undoChange(body: unknown): Undone
  settingsForm(agent: Agent, models: (agent: Agent) => Promise<unknown>): Promise<unknown>
  changeFormSetting(body: unknown, models: (agent: Agent) => Promise<unknown>): Promise<Changed>
  undoFormChange(body: unknown): Undone
  versionRoute(path: string, method: string, url: URL, res: ServerResponse, json: Json, deps: { body: () => Promise<any>; running: (agent: Agent) => number }): Promise<boolean>
  mcpRoute(path: string, method: string, url: URL, res: ServerResponse, json: Json, deps: { folders: () => string[]; body: () => Promise<any>; changed: (agent: Agent) => void }): Promise<boolean>
  extrasRoute(path: string, method: string, url: URL, res: ServerResponse, json: Json, deps: { folders: () => string[]; body: () => Promise<any>; changed: (agent: Agent) => void }): Promise<boolean>
  listModels(provider: string | null): Promise<unknown>
  listCommands(folder: string): Promise<unknown>
  allowedPath(p: string): string | null
  exists(p: string): boolean
  editProvider(body: any, id?: string): ProviderSaved
  deleteProvider(id: string): boolean
  findProvider(id: string): Provider | null
  cleanBaseUrl(raw: string): string
  cleanKey(raw: unknown): string | null
  openRouterUrl: string
  checkProvider(o: { kind: string; name?: string | null; baseUrl: string; apiKey: string | null }): Promise<ProviderCheck>
  hasBalance(p: Provider | null): boolean
  checkBalance(id: string, now: boolean): Promise<void>
  providerSaved(id: string, newKey: boolean): Promise<void>
  clearProviderStatus(id: string): void
  noteProviderRemoved(id: string): void
  providerKeyRefused(id: string, text: string): void
  requestCheck(): Promise<unknown>
  startLogin(where: 'phone' | 'mac', o: { method: string; again: boolean }): unknown
  cancelLogin(): void
  sendLoginCode(code: unknown): Promise<void>
  maxAttachment: number
  saveAttachment(name: string, body: AsyncIterable<Buffer>): Promise<{ handle: string; byteCount: number; [k: string]: unknown }>
  maxClientLog: number
  isClientLogType(contentType: string | undefined): boolean
  takeClientLogSlot(deviceId: string): void
  saveClientLog(deviceId: string, body: AsyncIterable<Buffer>): Promise<{ byteCount: number; [k: string]: unknown }>
  listDir(path: string): Promise<unknown>
  listFolders(path: string | null, hidden: boolean): Promise<unknown>
  downloadMax: number
  fileFor(path: string, max: number | null): Promise<unknown>
  sendChecked(req: IncomingMessage, res: ServerResponse, f: unknown, download: boolean): Promise<void>
  createPreview(body: any, base: string): unknown
}

export type SettingsPiece = {
  routes: Route
  local: Route
  snapshot(deviceId: string | null): object
  claudeState(): object
  claudeHere(): boolean
  /** Called every few seconds by the server: when the mode new Claude Code sessions start in moved, every client hears. */
  sendClaudeStartMode(): void
  /** When the listeners are up: the debug log's changes and agent updates start being told. */
  start(): void
}

/** How long `claudeHere()` keeps its answer. */
export const CLAUDE_HERE_MS = 60_000
/** How long the settings wait for Codex's models. */
export const CODEX_MODELS_WAIT_MS = 3_000

const READ_WORDS = 'Only a paired phone can read these.'
const CHANGE_WORDS = 'Only a paired phone can change these.'
const CODEX_MODEL_KEYS = new Set(['model', 'model_reasoning_effort'])
/** A session's state once it has ended (`Session.state` `ended` on the wire now). */
const ENDED = 'over'

function badValue(words: string): Refusal {
  return new Refusal(400, 'setting_wrong', words)
}

function startModeMoved(where: 'Sandbox' | 'Starting permission mode'): Refusal {
  return new Refusal(400, 'start_mode_moved', `New sessions now start in ${where}, in this agent’s settings. Update the app.`)
}

/** Device only: without a paired device (the admin token included), 401 and nothing else happens. */
function deviceOnly(call: Call, words: string): string {
  if (typeof call.deviceId !== 'string' || call.deviceId === '') throw new Refusal(401, 'not_signed', words)
  return call.deviceId
}

/** A declared `content-length`, or null when there is none to read. */
function declaredLength(req: IncomingMessage): number | null {
  const raw = req.headers['content-length']
  if (raw === undefined) return null
  const n = Number(raw)
  return Number.isFinite(n) ? n : null
}

/** A refusal for a body that is too big; the connection is closed after it, since the body is never read. */
function tooBig(res: ServerResponse, words: string): Refusal {
  try {
    if (!res.headersSent) res.setHeader('connection', 'close')
  } catch {
    // headers already gone: nothing to add
  }
  return new Refusal(413, 'oversized', words)
}

/** The MCP servers' routes (`/v1/agents/mcp` before). */
const MCP = '/api/engines/tool-servers'

function isModuleRoute(path: string): boolean {
  const exact = [MCP, '/api/engines/extensions', '/api/engines/abilities', '/api/engines/env-vars', '/api/engines/settings-file', '/api/engines/settings-file/revert', '/api/engines/rule-lists']
  if (exact.includes(path)) return true
  return [`${MCP}/`, '/api/engines/extensions/', '/api/engines/env-vars/'].some((p) => path.startsWith(p))
}

export function openSettings(host: SettingsHost): SettingsPiece {
  // Nothing of the host is read here: the server's modules load in a circle.
  let here: { value: boolean; at: number } | null = null
  let toldStartMode: { mode: string } | null = null
  /** The newest search of each asker. */
  const searches = new Map<string, number>()
  let searchCount = 0

  // ---- Claude Code's state ----

  function claudeHere(): boolean {
    const now = host.now()
    if (here !== null && now - here.at < CLAUDE_HERE_MS && now >= here.at) return here.value
    let value: boolean
    const found = host.claudeFound()
    if (typeof found === 'string' && found !== '') value = true
    else {
      try {
        value = host.hooksInstalled() === true
      } catch {
        value = false
      }
    }
    here = { value, at: now }
    return value
  }

  function claudeState(): object {
    const settings = host.settings
    return {
      present: claudeHere(),
      release: host.claudeVersion(),
      hasAgentKit: host.sdkState().installed,
      asJobs: settings.claudeAgents === true,
      loginContinue: settings.loginContinue !== false,
      startMode: host.claudeStartMode(),
      upgrade: host.updateNotice('claude', host.claudeInstalledVersion() ?? host.claudeVersion()),
    }
  }

  function sendClaudeStartMode(): void {
    const mode = host.claudeStartMode()
    if (toldStartMode !== null && toldStartMode.mode === mode) return
    toldStartMode = { mode }
    host.broadcast({ topic: 'claude.changed', claude: claudeState() })
  }

  /** A notice told: every client hears the agent's state. */
  function tell(agent: Agent): void {
    if (agent === 'claude') host.broadcast({ topic: 'claude.changed', claude: claudeState() })
    else host.broadcast({ topic: 'codex.changed', codex: host.codexState() })
  }

  function tellStartMode(agent: string): void {
    if (agent === 'claude') sendClaudeStartMode()
    else host.sendCodexState()
  }

  /** A module said an agent's settings changed. */
  function moduleChanged(agent: string): void {
    host.broadcast({ topic: 'preferences.changed', engine: agent })
    tellStartMode(agent)
  }

  /** A setting changed through an agent's settings route. */
  function settingChanged(agent: string, key: string): void {
    moduleChanged(agent)
    if (agent === 'codex' && CODEX_MODEL_KEYS.has(key)) background(() => host.codexModels(true))
  }

  function codexModelsForSettings(): Promise<unknown> {
    return within(() => host.codexModels(), CODEX_MODELS_WAIT_MS)
  }

  /** An agent's models for the settings' functions. */
  function modelsFor(agent: Agent): Promise<unknown> {
    if (agent === 'claude') return Promise.resolve(host.claudeChoicesNow())
    return codexModelsForSettings()
  }

  function running(agent: Agent): number {
    return host.listSessions().filter((s) => (s.engine === 'codex' ? 'codex' : 'claude') === agent && s.condition !== ENDED).length
  }

  function folders(): string[] {
    const out: string[] = host.listProjects().map((p) => p.location)
    for (const s of host.listSessions()) {
      const cwd: unknown = s.workFolder
      if (typeof cwd === 'string' && cwd !== '') out.push(cwd)
    }
    return out
  }

  // ---- The snapshot ----

  /**
   * The overview's local-network block: a device certificate only for a device that holds one; never without
   * a device. `lanInfo()` is in the wire's names already; the flag is named by whoever reads it
   * (`hasDeviceCertificate` in the overview, `deviceCert` in `/local/status`, which keeps its names).
   */
  function lanFor(deviceId: string | null, flag: 'hasDeviceCertificate' | 'deviceCert'): object | null {
    const lan = host.lanInfo()
    if (lan === null || lan === undefined) return null
    const device = typeof deviceId === 'string' && deviceId !== ''
    return { ...lan, [flag]: device ? host.hasDeviceCert(deviceId) === true : false }
  }

  function snapshot(deviceId: string | null): object {
    const settings = host.settings
    return {
      computer: {
        ref: host.serverId(),
        handle: host.machineName(),
        release: host.version,
        claudeRelease: host.claudeVersion(),
        workspacesBase: settings.projectsRoot,
        latestApk: appOfferToWire(host.appInfo()),
        power: host.battery(),
        timeZone: host.timeZone(),
        browsing: host.filesState(),
        upgrade: host.updateView(),
        tracing: host.debugView(),
        os: host.platform,
        missingFeatures: host.unavailable,
      },
      allowance: host.usage(),
      chats: host.listSessions(),
      supersededBy: host.replacedSessions(),
      permits: host.pendingApprovals(),
      workspaces: host.listProjects(),
      backends: providerViews(host),
      identity: host.account(),
      localNet: lanFor(deviceId, 'hasDeviceCertificate'),
      claude: claudeState(),
      codex: host.codexState(),
    }
  }

  function start(): void {
    host.onDebugChange(() => host.broadcast({ topic: 'tracing.changed', tracing: host.debugView() }))
    host.startAgentUpdates(
      (agent) => {
        tell(agent)
        host.broadcast({ topic: 'preferences.changed', engine: agent })
      },
      {
        codexOn: () => host.settings.codex === true,
        versionNow: (agent) => (agent === 'claude' ? (host.claudeInstalledVersion() ?? host.claudeVersion()) : (host.codexState()?.release ?? null)),
      },
      (agent) => tell(agent),
    )
  }

  // ---- Routes ----

  async function stateRoutes(call: Call): Promise<boolean> {
    const { path, method, res } = call
    switch (path) {
      case '/api/overview':
        answer(res, 200, snapshot(call.admin ? null : call.deviceId))
        return true
      case '/api/allowance':
        answer(res, 200, host.usage())
        return true
      case '/api/codex-engine':
        if (method === 'GET') {
          answer(res, 200, { codex: host.codexState() })
          return true
        }
        if (method === 'POST') {
          const body = obj(await call.body())
          if (typeof body.isOn !== 'boolean') {
            if (given(body.startMode)) throw startModeMoved('Sandbox')
            throw badValue('Say enabled: true or false.')
          }
          if (body.isOn && !host.codexInstalled()) throw new Refusal(409, 'codex_missing', 'Codex isn’t installed on this computer, or it’s too old for Hypernova.')
          host.setCodexEnabled(body.isOn)
          answer(res, 200, { codex: host.codexState() })
          return true
        }
        return false
      case '/api/claude-engine': {
        if (method !== 'POST') return false
        const body = obj(await call.body())
        const agents = typeof body.asJobs === 'boolean'
        const loginContinue = typeof body.loginContinue === 'boolean'
        if (!agents && !loginContinue) {
          if (given(body.moveStartMode)) {
            answer(res, 200, { claude: claudeState() })
            return true
          }
          if (given(body.startMode)) throw startModeMoved('Starting permission mode')
          throw badValue('Say agents or loginContinue: true or false.')
        }
        if (agents) host.setClaudeAgents(body.asJobs)
        if (loginContinue) host.setLoginContinue(body.loginContinue)
        const claude = claudeState()
        host.broadcast({ topic: 'claude.changed', claude })
        answer(res, 200, { claude })
        return true
      }
      case '/api/codex-engine/recheck':
        if (method !== 'POST') return false
        answer(res, 200, { codex: await host.refreshCodexAccount() })
        return true
      case '/api/codex-engine/llms':
        if (method !== 'GET') return false
        answer(res, 200, { llms: await host.codexModels(call.url.searchParams.get('recheck') === '1') })
        return true
      case '/api/allowance/recheck':
        if (method !== 'POST') return false
        answer(res, 200, { allowance: await host.refreshUsage() })
        return true
      case '/api/computer/browsing':
        if (method === 'GET') {
          // The table names this answer's key `documents` (the POST's `browsing`).
          answer(res, 200, { documents: host.filesState() })
          return true
        }
        if (method === 'POST') {
          const body = obj(await call.body())
          if (typeof body.openBeyondWorkspaces !== 'boolean') throw badValue('Say browseOutsideProjects: true or false.')
          host.setBrowseOutside(body.openBeyondWorkspaces)
          answer(res, 200, { browsing: host.filesState() })
          return true
        }
        return false
      case '/api/computer/upgrade':
        if (method === 'GET') {
          answer(res, 200, { upgrade: host.updateView() })
          return true
        }
        if (method === 'POST') {
          const body = obj(await call.body())
          if (typeof body.selfUpgrade !== 'boolean') throw badValue('Say autoUpdate: true or false.')
          host.setAutoUpdate(body.selfUpgrade)
          if (body.selfUpgrade) host.checkReleaseNow()
          const upgrade = host.updateView()
          host.broadcast({ topic: 'upgrade.changed', upgrade })
          answer(res, 200, { upgrade })
          return true
        }
        return false
      case '/api/computer/tracing':
        if (method === 'GET') {
          answer(res, 200, { tracing: host.debugView() })
          return true
        }
        if (method === 'POST') {
          const body = obj(await call.body())
          if (typeof body.engaged !== 'boolean') throw badValue('Say on: true or false.')
          answer(res, 200, { tracing: host.setDebug(body.engaged, host.debugHours, call.deviceId ?? 'cli') })
          return true
        }
        return false
    }
    return false
  }

  async function historySearch(call: Call): Promise<void> {
    const q = (call.url.searchParams.get('find') ?? '').trim()
    const length = [...q].length
    if (length < 2 || length > 200) throw new Refusal(400, 'bad_query', 'Ask for 2 to 200 characters.')
    const asker = call.deviceId !== null && call.deviceId !== '' ? `device:${call.deviceId}` : 'mac'
    const mine = ++searchCount
    searches.set(asker, mine)
    let gone = false
    const hangUp = () => {
      if (!call.res.writableFinished) gone = true
    }
    // The response closing before it was written is the asker hanging up.
    call.res.on('close', hangUp)
    if (call.res.destroyed) gone = true
    try {
      const result = await host.searchHistory(q, () => gone || searches.get(asker) !== mine)
      if (!call.res.destroyed && !call.res.writableEnded) answer(call.res, 200, result)
    } finally {
      call.res.off('close', hangUp)
      if (searches.get(asker) === mine) searches.delete(asker)
    }
  }

  async function workRoutes(call: Call): Promise<boolean> {
    const { path, method, res, url } = call
    if (path === '/api/stats' && method === 'GET') {
      const period = host.activityPeriod(url.searchParams.get('span'))
      if (period === null || period === undefined) throw new Refusal(400, 'bad_period', 'Ask for day, week, month, year or lifetime.')
      answer(res, 200, await host.activityReport(period))
      return true
    }
    if (path === '/api/past/find' && method === 'GET') {
      await historySearch(call)
      return true
    }
    if (path === '/api/workspaces') {
      if (method === 'GET') {
        answer(res, 200, { workspaces: host.listProjects(), topFolder: host.settings.projectsRoot })
        return true
      }
      if (method === 'POST') {
        const body = obj(await call.body())
        const name = typeof body.handle === 'string' ? body.handle : given(body.handle) ? String(body.handle) : ''
        answer(res, 200, { workspace: await host.createProject(name, body.isRepo !== false) })
        return true
      }
      return false
    }
    if (path === '/api/llms' && method === 'GET') {
      answer(res, 200, { backends: await host.listModels(url.searchParams.get('backend')) })
      return true
    }
    if (path === '/api/shortcuts' && method === 'GET') {
      const project = url.searchParams.get('workspace')
      let folder: string | null = null
      if (project !== null && project !== '') {
        folder = host.allowedPath(project)
        if (folder === null && host.exists(project)) folder = project
      }
      if (folder === null || folder === '') folder = host.home || '/'
      answer(res, 200, { shortcuts: await host.listCommands(folder) })
      return true
    }
    return false
  }

  async function agentRoutes(call: Call): Promise<boolean> {
    const { path, method, res, url } = call
    const json: Json = answer
    if (path === '/api/engines/preferences') {
      if (method === 'GET') {
        deviceOnly(call, READ_WORDS)
        answer(res, 200, await host.settingsReply(await codexModelsForSettings(), host.claudeModelsNow(), host.claudeChoicesNow()))
        return true
      }
      if (method === 'PUT') {
        deviceOnly(call, CHANGE_WORDS)
        const body = await call.body()
        const result = host.isRuleChange(body) ? host.changeRule(body) : await host.changeSetting(body, modelsFor)
        if (result.altered) settingChanged(result.engine, result.field)
        answer(res, 200, result)
        return true
      }
      return false
    }
    if (path === '/api/engines/preferences/revert' && method === 'POST') {
      deviceOnly(call, CHANGE_WORDS)
      const result = host.undoChange(await call.body())
      settingChanged(result.engine, result.field)
      answer(res, 200, result)
      return true
    }
    if (path === '/api/engines/preferences/all-fields') {
      if (method === 'GET') {
        deviceOnly(call, READ_WORDS)
        // The table has no row for this query parameter: it keeps its name (NOTES.md, "Not in the table").
        const agent = url.searchParams.get('agent')
        if (agent !== 'claude' && agent !== 'codex') throw new Refusal(400, 'unknown_engine', 'That isn’t an agent with settings here.')
        answer(res, 200, await host.settingsForm(agent, modelsFor))
        return true
      }
      if (method === 'PUT') {
        deviceOnly(call, CHANGE_WORDS)
        const result = await host.changeFormSetting(await call.body(), modelsFor)
        if (result.altered) settingChanged(result.engine, result.field)
        answer(res, 200, result)
        return true
      }
      return false
    }
    if (path === '/api/engines/preferences/all-fields/revert' && method === 'POST') {
      deviceOnly(call, CHANGE_WORDS)
      const result = host.undoFormChange(await call.body())
      settingChanged(result.engine, result.field)
      answer(res, 200, result)
      return true
    }
    if (path === '/api/engines/release' || path.startsWith('/api/engines/release/')) {
      deviceOnly(call, READ_WORDS)
      const answered = await host.versionRoute(path, method, url, res, json, { body: () => call.body(), running })
      if (!answered) return false
      host.dbg('plugin', 'route', { method, route: path, agent: url.searchParams.get('engine'), status: res.statusCode })
      return true
    }
    if (isModuleRoute(path)) {
      deviceOnly(call, READ_WORDS)
      const deps = { folders, body: () => call.body(), changed: (agent: Agent) => moduleChanged(agent) }
      const answered = (await host.mcpRoute(path, method, url, res, json, deps)) || (await host.extrasRoute(path, method, url, res, json, deps))
      if (!answered) return false
      const area = path === MCP || path.startsWith(`${MCP}/`) ? 'mcp' : 'plugin'
      host.dbg(area, 'route', { method, route: path, agent: url.searchParams.get('engine'), status: res.statusCode })
      return true
    }
    return false
  }

  async function accountRoutes(call: Call): Promise<boolean> {
    const { path, method, res } = call
    if (path === '/api/identity/verify' && method === 'POST') {
      answer(res, 200, { identity: await host.requestCheck() })
      return true
    }
    if (path === '/api/identity/signin') {
      if (method === 'POST') {
        const body = obj(await call.body())
        // The wire's words (`handset`, `computer`; `plan_signin`, `console`) made the host's.
        const said = given(body.place) ? body.place : 'handset'
        if (said !== 'handset' && said !== 'computer') throw new Refusal(400, 'place_wrong', `Sign in on the phone or on the ${host.machine}.`)
        const where = said === 'computer' ? 'mac' : 'phone'
        if (where === 'mac' && !host.has('openWindow')) throw host.unavailableRefusal('openWindow')
        const way = body.signinWay
        if (given(way) && way !== 'plan_signin' && way !== 'console') throw new Refusal(400, 'bad_method', 'Sign in with the subscription or the Console.')
        const method = way === 'console' ? 'console' : 'subscription'
        answer(res, 200, { identity: host.startLogin(where, { method, again: body.anew === true }) })
        return true
      }
      if (method === 'DELETE') {
        host.cancelLogin()
        answer(res, 200, { success: true })
        return true
      }
      return false
    }
    if (path === '/api/identity/signin/passcode' && method === 'POST') {
      // The code is a live credential: it goes to sendLoginCode and nowhere else.
      const body = obj(await call.body())
      await host.sendLoginCode(body.passcode)
      answer(res, 200, { success: true })
      return true
    }
    return false
  }

  async function fileRoutes(call: Call): Promise<boolean> {
    const { path, method, res, req, url } = call
    if (path === '/api/uploads' && method === 'POST') {
      const length = declaredLength(req)
      if (length !== null && length > host.maxAttachment) throw tooBig(res, 'That file is too big to attach (30 MB at most).')
      const name = url.searchParams.get('handle') || 'file'
      const upload = await host.saveAttachment(name, req)
      host.log('attachment', upload.handle, kb(upload.byteCount))
      answer(res, 200, { upload })
      return true
    }
    if (path === '/api/phone-logs' && method === 'POST') {
      const deviceId = deviceOnly(call, 'Only a paired device can send its log.')
      if (!host.isClientLogType(req.headers['content-type'])) throw new Refusal(415, 'binary_file', 'A log is plain text.')
      const length = declaredLength(req)
      if (length !== null && length > host.maxClientLog) throw tooBig(res, 'That log is too big (6 MB at most).')
      host.takeClientLogSlot(deviceId)
      const journal = await host.saveClientLog(deviceId, req)
      host.log('client log saved', deviceId, kb(journal.byteCount))
      answer(res, 200, { journal })
      return true
    }
    if (path === '/api/listing' && method === 'GET') {
      answer(res, 200, await host.listDir(url.searchParams.get('location') || host.settings.projectsRoot))
      return true
    }
    if (path === '/api/directories' && method === 'GET') {
      answer(res, 200, await host.listFolders(url.searchParams.get('location'), url.searchParams.get('dotfiles') === '1'))
      return true
    }
    if (path === '/api/document' && (method === 'GET' || method === 'HEAD')) {
      const download = url.searchParams.get('asFile') === '1'
      const f = await host.fileFor(url.searchParams.get('location') ?? '', download ? host.downloadMax : null)
      await host.sendChecked(req, res, f, download)
      return true
    }
    if (path === '/api/share-link' && method === 'POST') {
      const body = await call.body()
      const base = call.admin ? `http://127.0.0.1:${host.apiPort}` : publicBase(req, host.apiPort)
      let preview: unknown
      try {
        preview = await host.createPreview(body, base)
      } catch (e) {
        const err = (e ?? {}) as { status?: unknown; code?: unknown; message?: unknown; extra?: unknown }
        const status = typeof err.status === 'number' ? err.status : 400
        const code = typeof err.code === 'string' && err.code !== '' ? err.code : 'share_link_refused'
        const message = typeof err.message === 'string' ? err.message : String(e)
        const extra = err.extra !== null && typeof err.extra === 'object' ? (err.extra as Record<string, unknown>) : undefined
        throw new Refusal(status, code, message, extra)
      }
      answer(res, 200, preview)
      return true
    }
    return false
  }

  const routes: Route = async (call) =>
    (await stateRoutes(call)) ||
    (await workRoutes(call)) ||
    (await agentRoutes(call)) ||
    (await providerRoutes(call, host)) ||
    (await accountRoutes(call)) ||
    (await fileRoutes(call))

  // ---- The local API's own ----

  function status(): object {
    const settings = host.settings
    const target = host.downloadTarget(`http://10.0.2.2:${host.apiPort}`)
    return {
      daemonVersion: host.version,
      apiPort: host.apiPort,
      claude: { path: host.claudeFound(), version: host.claudeVersion(), sdk: host.sdkState() },
      codex: host.codexState(),
      ...host.integrationStatus(),
      devices: host.listDevices(),
      connectedClients: host.clientCount(),
      sessions: host.listSessions().filter((s) => s.condition !== ENDED),
      approvals: host.pendingApprovals(),
      usage: host.usage(),
      projectsRoot: settings.projectsRoot,
      files: host.filesState(),
      update: host.updateView(),
      account: host.account(),
      lan: lanFor(null, 'deviceCert'),
      downloadUrl: target.url,
      downloadLocal: target.local,
      downloadTrusted: target.trusted,
      apk: host.apkInfo(),
    }
  }

  async function localSettings(call: Call): Promise<void> {
    const body = obj(await call.body())
    const most = host.debugHours
    // 1. checked before anything changes
    const hours = body.debugHours === undefined ? most : body.debugHours
    if (typeof hours !== 'number' || !Number.isFinite(hours) || !(hours > 0) || hours > most) {
      // A kept path: its code stays as it was.
      throw new Refusal(400, 'bad_value', `Say debugHours: more than 0, up to ${most}.`)
    }
    // 2.
    if (typeof body.debugLog === 'boolean') host.setDebug(body.debugLog, hours)
    // 3.
    const settings = host.settings
    if (typeof body.projectsRoot === 'string' && body.projectsRoot !== '' && host.exists(body.projectsRoot)) settings.projectsRoot = body.projectsRoot
    // 4.
    if (typeof body.releaseCheck === 'boolean') settings.releaseCheck = body.releaseCheck
    // 5.
    host.saveSettings()
    if (body.releaseCheck === true) host.checkReleaseNow()
    // 6.
    if (typeof body.autoUpdate === 'boolean') {
      host.setAutoUpdate(body.autoUpdate)
      if (body.autoUpdate) host.checkReleaseNow()
      host.broadcast({ topic: 'upgrade.changed', upgrade: host.updateView() })
    }
    // 7.
    if (typeof body.browseOutsideProjects === 'boolean') host.setBrowseOutside(body.browseOutsideProjects)
    if (typeof body.codex === 'boolean') host.setCodexEnabled(body.codex)
    if (typeof body.lanAccess === 'boolean') host.setLanAccess(body.lanAccess)
    if (typeof body.claudeAgents === 'boolean') host.setClaudeAgents(body.claudeAgents)
    if (typeof body.loginContinue === 'boolean') host.setLoginContinue(body.loginContinue)
    if (typeof body.claudeAgents === 'boolean' || typeof body.loginContinue === 'boolean') host.broadcast({ topic: 'claude.changed', claude: claudeState() })
    // 8.
    answer(call.res, 200, host.settings)
  }

  const local: Route = async (call) => {
    const { path, method, res } = call
    if (path === '/local/status') {
      answer(res, 200, status())
      return true
    }
    if (path === '/local/integration/install' && method === 'POST') {
      answer(res, 200, await host.installIntegration())
      return true
    }
    if (path === '/local/integration/uninstall' && method === 'POST') {
      answer(res, 200, await host.uninstallIntegration())
      return true
    }
    if (path === '/local/settings' && method === 'POST') {
      await localSettings(call)
      return true
    }
    return false
  }

  return { routes, local, snapshot, claudeHere, claudeState, sendClaudeStartMode, start }
}
