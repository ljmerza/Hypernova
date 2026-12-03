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

export type PhoneRecord = {
  id: string; name: string; model: string; createdAt: number; lastSeenAt: number
  tokenHash: string                              // lowercase hex SHA-256 of the device's bearer token (UTF-8)
  appVersion?: string; client?: string           // client: which app paired (absent for the phone app)
  certFingerprint?: string                       // lowercase hex SHA-256 of its active device certificate
  certExpiresAt?: number                         // when that certificate runs out, epoch ms
  installId?: string                             // the app install that paired
}

export type BackendKind = 'anthropic' | 'openrouter' | 'custom'
export type ProviderModels = { default?: string; opus?: string; sonnet?: string; haiku?: string }
export type BackendRecord = {
  id: string; name: string; kind: BackendKind
  baseUrl: string | null; apiKey: string | null
  models: ProviderModels
  builtIn: boolean
  removed?: boolean                              // only on the stand-in for a deleted provider; never saved
}

export type Prefs = {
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

export type ManagedChat = {
  id: string; cwd: string; providerId: string; model: string | null; permissionMode: string; createdAt: number
  title?: string
  engine?: 'sdk' | 'term'                        // absent means 'sdk' (older files)
  forkFrom?: string; providerAt?: number; providerFrom?: string
  context?: string
  effort?: string | null
  approvedMcpOnly?: boolean
}

export type BackendStatus = { state: 'no_credit' | 'bad_key' | 'limited' | 'down'; text: string; since: number; resetsAt: number | null; budget: boolean }
export type BackendBalance = { remaining: number | null; usedToday: number | null; freeLeft: number | null; freeLimit: number | null; checkedAt: number; error: null | 'bad_key' | 'unreachable' }
export type ProviderView = Omit<BackendRecord, 'apiKey'> & { hasKey: boolean; status: BackendStatus | null; balance: BackendBalance | null }
export type BackendStored = { provider: BackendRecord; keyDropped: boolean; addressChanged: boolean; keyChanged: boolean }
export type ProviderInput = Partial<BackendRecord> & { name?: string; kind?: BackendKind }

export type Store = {
  identity: { id: string } & Record<string, unknown>
  adminToken: string
  hookSecret: string
  // devices
  listDevices(): Omit<PhoneRecord, 'tokenHash'>[]
  addDevice(d: Omit<PhoneRecord, 'tokenHash'>, token: string): PhoneRecord
  deviceForToken(token: string): PhoneRecord | null
  getDevice(id: string): PhoneRecord | null
  deviceForCert(fingerprint: string): PhoneRecord | null
  setDeviceCert(id: string, fingerprint: string, expiresAt: number): boolean
  hasDeviceCert(d: PhoneRecord | null): boolean
  removeDevice(id: string): boolean
  // providers
  getProvider(id: string | undefined | null): BackendRecord
  findProvider(id: string): BackendRecord | null
  isSubscription(id: string | undefined | null): boolean
  providerRemoved(id: string | undefined | null): boolean
  useProvider(id: string | undefined | null): BackendRecord
  providerStatusSource(f: (id: string) => BackendStatus | null): void
  providerBalanceSource(f: (id: string) => BackendBalance | null): void
  listProviders(): ProviderView[]
  editProvider(input: ProviderInput, id?: string): BackendStored
  saveProvider(input: ProviderInput, id?: string): BackendRecord
  deleteProvider(id: string): boolean
  // settings
  settings: Prefs
  saveSettings(): void
  // sessions the server runs itself
  managedSessions(): ManagedChat[]
  isSdk(id: string): boolean
  getManaged(id: string): ManagedChat | undefined
  saveManaged(m: ManagedChat): void
  setManagedProvider(id: string, providerId: string): ManagedChat | null
}
