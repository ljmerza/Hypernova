// Types only: every shape and host the three pieces share.

export type ProviderKind = 'anthropic' | 'openrouter' | 'custom'
export type ProviderRecord = {
  id: string; name: string; kind: ProviderKind
  baseUrl: string | null; apiKey: string | null
  models: { default?: string; opus?: string; sonnet?: string; haiku?: string }
  builtIn: boolean                       // true only for the subscription
}
export type ProviderStatus = { state: 'no_credit' | 'bad_key' | 'limited' | 'down'; text: string; since: number; resetsAt: number | null; budget: boolean }
export type ProviderBalance = { leftOver: number | null; spentToday: number | null; freeRemaining: number | null; freeCap: number | null; verifiedTime: number; trouble: null | 'key_refused' | 'no_route' }

export type CheckState = 'fine' | 'key_refused' | 'credit_out' | 'capped' | 'nothing_there' | 'no_route'
export type ProviderCheck = { condition: CheckState; content: string; llms: string[] | null; credit: ProviderBalance | null; verifiedTime: number }

export type ModelSlot = 'default' | 'opus' | 'sonnet' | 'haiku'
export type ModelOption = {
  setTo: string | null      // what a new session takes as its model (null: the provider's default, no model given)
  llm: string | null        // the id it runs, when known
  about: string | null
  windowTokens: number | null    // its context window in tokens
  cost: { promptRate: number; replyRate: number } | null   // dollars per million tokens
  earlierVersions: boolean  // an earlier version, listed after the current ones
  seat: ModelSlot | null    // which of the provider's settings names it
  handle: string
}
export type SetDefault = { setTo: string; llm: string | null; handle: string }
export type ModelList = {
  backendRef: string
  comesFrom: 'claude' | 'stock' | 'openrouter' | 'config_file'
  llms: ModelOption[]
  verifiedTime: number | null
  trouble: null | 'no_route'
  setDefault?: SetDefault | null   // the subscription's list only
}

/** Every request the modules make, as the global fetch takes it. */
export type Fetch = (url: URL, init: RequestInit) => Promise<Response>

// ---- Balances ----

export type BalanceHost = {
  findProvider(id: string): ProviderRecord | null
  listProviders(): { id: string }[]
  /** `{baseUrl}/v1/<path>` for a valid http(s) address with no user name or password, else null. */
  providerUrl(baseUrl: string, path: 'key' | 'models'): URL | null
  /** The sessions now: their state ('working', 'idle', …) and provider. */
  listSessions(): { state: string; providerId: string }[]
  providerStatus(id: string): ProviderStatus | null
  clearProviderStatus(id: string): void
  /** The provider refused its key: the host records a 'bad_key' status with these words. */
  providerKeyRefused(id: string, text: string, at: number): void
  /** Tell clients the providers changed (they read each provider's balance through balanceOf). */
  publishProviders(): void
  fetch: Fetch
  log(...parts: unknown[]): void
}
export type Balances = {
  hasBalance(p: ProviderRecord | null | undefined): boolean
  keyUrl(baseUrl: string): URL | null
  checkBalance(id: string, asked?: boolean, now?: number): Promise<ProviderBalance | null>
  noteNoCredit(id: string, budget?: boolean): void
  providerSaved(id: string, newKey: boolean): Promise<void>
  balanceOf(id: string): ProviderBalance | null
  /** The timers: the once-a-minute sweep, and the first reads 5 s after start. Call once. */
  start(): void
}

// ---- The key check ----

export type CheckHost = { fetch: Fetch; log(...parts: unknown[]): void }
export type CheckInput = { kind: ProviderKind; name?: string | null; baseUrl: string; apiKey: string | null }
export type ProviderChecker = { checkProvider(o: CheckInput, now?: number): Promise<ProviderCheck> }

// ---- Model lists ----

export type ModelsHost = {
  /** Every provider, the subscription first, in the order a phone lists them. */
  listProviders(): ProviderRecord[]
  providerUrl(baseUrl: string, path: 'key' | 'models'): URL | null
  /** What the server knows of a Claude model id: its everyday name and usual context window; null for one it doesn't know. */
  modelInfo(model: string | null | undefined): { name: string; window: number } | null
  /**
   * Asks Claude Code (through its SDK, no prompt, nothing reaches a model) for its model list. When Claude Code answers,
   * the host calls `noteClaudeModels` with the list itself; this promise only says the ask is over. May reject.
   */
  askClaude(): Promise<unknown>
  /** The `model` value in Claude Code's user settings, read again each call: whatever is saved there (any JSON value), or undefined when none is set or the file can't be read. */
  savedClaudeModel(): unknown
  fetch: Fetch
  log(...parts: unknown[]): void
}
export type Models = {
  listModels(only?: string | null): Promise<ModelList[]>
  noteClaudeModels(list: unknown, now?: number): void
  claudeModelsNow(): { model: string; name: string }[]
  claudeChoicesNow(): { value: string; name: string }[]
  claudeSetDefault(list: readonly ModelOption[]): SetDefault | null
  catalogueUrl(baseUrl: string): URL | null
  forgetModelLists(): void
  fromClaude(list: unknown): ModelOption[]
}
