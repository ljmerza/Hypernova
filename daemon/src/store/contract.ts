// Types only. The contract between the saved-state store and the rest of the server.

export type StoreHost = {
  dir: string                                   // the server's state folder; it may not exist yet
  home: string                                  // the person's home folder
  machine: string                               // the word for this computer in messages: "Mac" or "server"
  readJson<T>(path: string, fallback: T): T     // a missing or unparsable file gives the fallback
  writeJson(path: string, value: unknown): void // whole and atomic, mode 0600, the folder made if needed; may throw
  readText(path: string): string | null         // null when missing or unreadable
  writeText(path: string, text: string): void   // whole and atomic, mode 0600, the folder made if needed; may throw
  exists(path: string): boolean
  now?(): number                                // epoch ms; Date.now() when absent
}

export type Device = {
  id: string; name: string; model: string; createdAt: number; lastSeenAt: number
  tokenHash: string                              // lowercase hex SHA-256 of the device's bearer token (UTF-8)
  appVersion?: string; client?: string           // client: which app paired (absent for the phone app)
  certFingerprint?: string                       // lowercase hex SHA-256 of its active device certificate
  certExpiresAt?: number                         // when that certificate runs out, epoch ms
  installId?: string                             // the app install that paired
}

export type ProviderKind = 'anthropic' | 'openrouter' | 'custom'
export type ProviderModels = { default?: string; opus?: string; sonnet?: string; haiku?: string }
export type ProviderRecord = {
  id: string; name: string; kind: ProviderKind
  baseUrl: string | null; apiKey: string | null
  models: ProviderModels
  builtIn: boolean
  removed?: boolean                              // only on the stand-in for a deleted provider; never saved
}

export type Settings = {
  projectsRoot: string
  terminalApp?: string | null
  lanAccess?: boolean
  claudeAgents?: boolean
  browseOutsideProjects?: boolean
  codex?: boolean
  releaseCheck?: boolean
  autoUpdate?: boolean
  debugUntil?: number
  loginContinue?: boolean
}

export type ManagedSession = {
  id: string; cwd: string; providerId: string; model: string | null; permissionMode: string; createdAt: number
  title?: string
  engine?: 'sdk' | 'term'                        // absent means 'sdk' (older files)
  forkFrom?: string; providerAt?: number; providerFrom?: string
  context?: string
  effort?: string | null
  approvedMcpOnly?: boolean
}

export type ProviderStatus = { state: 'no_credit' | 'bad_key' | 'limited' | 'down'; text: string; since: number; resetsAt: number | null; budget: boolean }
export type ProviderBalance = { remaining: number | null; usedToday: number | null; freeLeft: number | null; freeLimit: number | null; checkedAt: number; error: null | 'bad_key' | 'unreachable' }
export type ProviderView = Omit<ProviderRecord, 'apiKey'> & { hasKey: boolean; status: ProviderStatus | null; balance: ProviderBalance | null }
export type ProviderSaved = { provider: ProviderRecord; keyDropped: boolean; addressChanged: boolean; keyChanged: boolean }
export type ProviderInput = Partial<ProviderRecord> & { name?: string; kind?: ProviderKind }

export type Store = {
  identity: { id: string } & Record<string, unknown>
  adminToken: string
  hookSecret: string
  // devices
  listDevices(): Omit<Device, 'tokenHash'>[]
  addDevice(d: Omit<Device, 'tokenHash'>, token: string): Device
  deviceForToken(token: string): Device | null
  getDevice(id: string): Device | null
  deviceForCert(fingerprint: string): Device | null
  setDeviceCert(id: string, fingerprint: string, expiresAt: number): boolean
  hasDeviceCert(d: Device | null): boolean
  removeDevice(id: string): boolean
  // providers
  getProvider(id: string | undefined | null): ProviderRecord
  findProvider(id: string): ProviderRecord | null
  isSubscription(id: string | undefined | null): boolean
  providerRemoved(id: string | undefined | null): boolean
  useProvider(id: string | undefined | null): ProviderRecord
  providerStatusSource(f: (id: string) => ProviderStatus | null): void
  providerBalanceSource(f: (id: string) => ProviderBalance | null): void
  listProviders(): ProviderView[]
  editProvider(input: ProviderInput, id?: string): ProviderSaved
  saveProvider(input: ProviderInput, id?: string): ProviderRecord
  deleteProvider(id: string): boolean
  // settings
  settings: Settings
  saveSettings(): void
  // sessions the server runs itself
  managedSessions(): ManagedSession[]
  isSdk(id: string): boolean
  getManaged(id: string): ManagedSession | undefined
  saveManaged(m: ManagedSession): void
  setManagedProvider(id: string, providerId: string): ManagedSession | null
}
