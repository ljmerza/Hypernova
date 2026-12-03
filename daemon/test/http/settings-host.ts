// A stand-in host for the settings piece's tests. It starts no process and touches no file:
// every function records its call and answers from plain data the test can change.
// What the other pieces give is in the wire's names (sessions, projects, Codex's state, …); the providers
// keep the store's names and the app offer the release note's, as the real host does.
import type { SettingsHost, Provider, ProviderView } from '../../src/http/settings.ts'
import { Refusal } from '../../src/http/kit.ts'

export type Logged = { name: string; args: unknown[] }

export type Stand = {
  host: SettingsHost
  calls: Logged[]
  /** The arguments of every call to `name`, in order. */
  of(name: string): unknown[][]
  called(name: string): boolean
  broadcasts(): any[]
  /** Everything ever given to log and dbg, as one text. */
  logText(): string
  clock: { t: number }
  providers: Provider[]
  views: Map<string, Partial<ProviderView>>
}

export function standIn(over: Partial<Record<keyof SettingsHost, unknown>> = {}): Stand {
  const calls: Logged[] = []
  const clock = { t: 1_000_000 }
  const providers: Provider[] = [
    { id: 'anthropic', name: 'Anthropic', kind: 'anthropic', builtIn: true, baseUrl: null, apiKey: null },
    { id: 'or1', name: 'OpenRouter', kind: 'openrouter', baseUrl: 'https://openrouter.ai/api', apiKey: 'sk-or-SAVED-SECRET' },
    { id: 'c1', name: 'My Gateway', kind: 'custom', baseUrl: 'https://api.example.com/v1', apiKey: 'sk-custom-SAVED-SECRET' },
  ]
  const views = new Map<string, Partial<ProviderView>>()
  const settings: SettingsHost['settings'] = { projectsRoot: '/projects', claudeAgents: false, codex: false }
  const sessions = [
    { ref: 's1', engine: 'claude', condition: 'busy', workFolder: '/projects/a' },
    { ref: 's2', engine: 'codex', condition: 'resting', workFolder: '/elsewhere' },
    { ref: 's3', condition: 'over' },
    { ref: 's4', engine: 'codex', condition: 'over', workFolder: '/gone' },
  ]

  const base: Record<string, unknown> = {
    now: () => clock.t,
    machine: 'Mac',
    apiPort: 4321,
    version: '9.9.9',
    home: '/Users/someone',
    serverId: () => 'srv-1',
    machineName: () => 'Studio',
    claudeVersion: () => '2.0.1',
    claudeInstalledVersion: () => '2.0.2',
    claudeFound: () => '/usr/local/bin/stand-in-agent',
    sdkState: () => ({ installed: true, version: '1.0' }),
    hooksInstalled: () => true,
    timeZone: () => 'Europe/Paris',
    battery: () => ({ level: 0.5 }),
    platform: 'darwin',
    unavailable: { showWindow: 'no screen' },
    has: () => true,
    unavailableRefusal: (f: string) => new Refusal(501, 'feature_missing', `This computer can’t ${f}.`),
    settings,
    saveSettings: () => {},
    usage: () => ({ today: 1 }),
    listSessions: () => sessions,
    replacedSessions: () => ({ old: 'new' }),
    pendingApprovals: () => [{ ref: 'a1' }],
    listProjects: () => [{ location: '/projects/a' }, { location: '/projects/b' }],
    createProject: (name: string, git: boolean) => ({ name, git }),
    listProviders: (): ProviderView[] => providers.map((p) => ({ id: p.id, name: p.name, kind: p.kind, hasKey: !!p.apiKey, ...(views.get(p.id) ?? {}) })),
    account: () => ({ signedIn: true }),
    lanInfo: () => ({ listenOn: 4443, ips: ['192.168.1.2'], certHash: 'ab:cd' }),
    hasDeviceCert: () => true,
    appInfo: () => ({ versionCode: 4200, versionName: '0.42.0' }),
    filesState: () => ({ openBeyondWorkspaces: false }),
    updateView: () => ({ automatic: true }),
    debugView: () => ({ engaged: false }),
    codexState: () => ({ isOn: false, release: '0.50.0' }),
    claudeStartMode: () => 'default',
    updateNotice: (agent: string, version: string | null) => ({ agent, version }),
    listDevices: () => [{ id: 'd1' }],
    clientCount: () => 2,
    apkInfo: () => ({ apk: 'x' }),
    downloadTarget: (b: string) => ({ url: `${b}/app.apk`, local: true, trusted: false }),
    integrationStatus: () => ({ hooks: { installed: true }, statusLine: { on: true }, shell: { on: false } }),
    installIntegration: () => ({ installed: true }),
    uninstallIntegration: () => ({ installed: false }),
    broadcast: () => {},
    log: () => {},
    dbg: () => {},
    codexInstalled: () => true,
    setCodexEnabled: () => {},
    sendCodexState: () => {},
    setClaudeAgents: () => {},
    setLoginContinue: () => {},
    setBrowseOutside: () => {},
    setAutoUpdate: () => {},
    checkReleaseNow: () => {},
    setLanAccess: () => {},
    debugHours: 24,
    setDebug: (on: boolean, hours: number, by?: string) => ({ engaged: on, hours, by }),
    onDebugChange: () => {},
    startAgentUpdates: () => {},
    refreshCodexAccount: async () => ({ refreshed: true }),
    codexModels: async (fresh?: boolean) => ({ list: ['gpt'], fresh: fresh === true }),
    refreshUsage: async () => ({ fresh: true }),
    activityPeriod: (t: string | null) => (t && ['day', 'week', 'month', 'year', 'lifetime'].includes(t) ? { period: t } : null),
    activityReport: async (p: unknown) => ({ report: p }),
    searchHistory: async (q: string) => ({ results: [q] }),
    claudeModelsNow: () => ['opus'],
    claudeChoicesNow: () => ['choices'],
    settingsReply: async (m: unknown, cm: unknown, cc: unknown) => ({ codexModels: m, claudeModels: cm, claudeChoices: cc }),
    isRuleChange: (b: any) => b && b.policy !== undefined,
    changeRule: (b: any) => ({ altered: true, engine: b.engine ?? 'claude', field: 'permissions' }),
    changeSetting: async (b: any) => ({ altered: b.same !== true, engine: b.engine ?? 'claude', field: b.field ?? 'theme' }),
    undoChange: (b: any) => ({ engine: b.engine ?? 'claude', field: b.field ?? 'theme', undone: true }),
    settingsForm: async (agent: string) => ({ form: agent }),
    changeFormSetting: async (b: any) => ({ altered: b.same !== true, engine: b.engine ?? 'codex', field: b.field ?? 'model' }),
    undoFormChange: (b: any) => ({ engine: b.engine ?? 'codex', field: b.field ?? 'model', undone: true }),
    versionRoute: async () => false,
    mcpRoute: async () => false,
    extrasRoute: async () => false,
    listModels: async (p: string | null) => [{ provider: p }],
    listCommands: async (folder: string) => [{ folder }],
    allowedPath: (p: string) => (p.startsWith('/projects/') ? p : null),
    exists: (p: string) => p === '/exists' || p === '/new-root',
    editProvider: (body: any, id?: string) => {
      const p = id ? providers.find((x) => x.id === id) : undefined
      if (id && !p) throw new Refusal(404, 'backend_missing', 'That provider isn’t set up on this Mac.')
      const provider: Provider = p ?? { id: body.id ?? 'new1', name: body.name ?? 'New', kind: body.kind ?? 'custom', baseUrl: body.baseUrl ?? null, apiKey: body.apiKey ?? null }
      if (!p) providers.push(provider)
      return { provider, keyChanged: body.keyChanged === true, addressChanged: body.addressChanged === true, keyDropped: body.keyDropped === true }
    },
    deleteProvider: (id: string) => {
      const i = providers.findIndex((p) => p.id === id)
      if (i < 0 || providers[i]!.builtIn) return false
      providers.splice(i, 1)
      return true
    },
    findProvider: (id: string) => providers.find((p) => p.id === id) ?? null,
    cleanBaseUrl: (raw: string) => {
      if (!/^https?:\/\//i.test(raw.trim())) throw new Refusal(400, 'bad_url', 'That isn’t an address.')
      return raw.trim().replace(/\/+$/, '')
    },
    cleanKey: (raw: unknown) => (typeof raw === 'string' && raw.trim() !== '' ? raw.trim() : null),
    openRouterUrl: 'https://openrouter.ai/api',
    checkProvider: async (o: any) => ({ condition: 'fine', content: 'Fine.', llms: [], credit: null, verifiedTime: 5, echo: { kind: o.kind, name: o.name, baseUrl: o.baseUrl, hasKey: o.apiKey !== null } }),
    hasBalance: (p: Provider | null) => p !== null && p.kind === 'openrouter',
    checkBalance: async () => {},
    providerSaved: async () => {},
    clearProviderStatus: () => {},
    noteProviderRemoved: () => {},
    providerKeyRefused: () => {},
    requestCheck: async () => ({ checked: true }),
    startLogin: (where: string, o: unknown) => ({ where, o }),
    cancelLogin: () => {},
    sendLoginCode: async () => {},
    maxAttachment: 1000,
    saveAttachment: async (name: string, body: AsyncIterable<Buffer>) => {
      let size = 0
      for await (const c of body) size += c.length
      return { handle: name, byteCount: size }
    },
    maxClientLog: 500,
    isClientLogType: (t: string | undefined) => typeof t === 'string' && t.startsWith('text/plain'),
    takeClientLogSlot: () => {},
    saveClientLog: async (_id: string, body: AsyncIterable<Buffer>) => {
      let size = 0
      for await (const c of body) size += c.length
      return { byteCount: size }
    },
    listDir: async (p: string) => ({ dir: p }),
    listFolders: async (p: string | null, hidden: boolean) => ({ path: p, hidden }),
    downloadMax: 777,
    fileFor: async (p: string, max: number | null) => ({ p, max }),
    sendChecked: async (_req: unknown, res: any, f: unknown, download: boolean) => {
      res.statusCode = 200
      res.setHeader('content-type', 'application/json')
      res.end(JSON.stringify({ f, download }))
    },
    createPreview: (body: any, b: string) => ({ preview: body?.port ?? null, base: b }),
  }

  const merged: Record<string, unknown> = { ...base, ...over }
  const host: Record<string, unknown> = {}
  for (const [key, value] of Object.entries(merged)) {
    if (typeof value === 'function') {
      const f = value as (...a: unknown[]) => unknown
      host[key] = (...args: unknown[]) => {
        calls.push({ name: key, args })
        return f(...args)
      }
    } else {
      host[key] = value
    }
  }

  const of = (name: string) => calls.filter((c) => c.name === name).map((c) => c.args)
  return {
    host: host as unknown as SettingsHost,
    calls,
    of,
    called: (name) => calls.some((c) => c.name === name),
    broadcasts: () => of('broadcast').map((a) => a[0]),
    logText: () => JSON.stringify([...of('log'), ...of('dbg')]),
    clock,
    providers,
    views,
  }
}
