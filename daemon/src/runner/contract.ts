// Types only: the contract between the server (the host) and the session runner.

/** One of the server's session events. The server owns their full shapes; this piece reads only what's named. */
export type Post = { id: string; kind: string; ts: number; [k: string]: unknown }
/** A session's event list and index, owned by the server; this piece may add to both (streaming text). */
export type Parsed = { events: Post[]; byId: Map<string, Post> }
/** The server's live record of a session; fields change under you (read them when you need them). */
export type LiveSession = { transcriptPath: string; model?: string | null; permissionMode?: string | null; activity?: string | null; costUsd?: number | null }
export type Managed = {
  id: string; cwd: string; providerId: string; model: string | null; permissionMode: string; createdAt: number
  title?: string; engine?: 'sdk' | 'term'; forkFrom?: string; providerAt?: number; providerFrom?: string
  context?: string; effort?: string | null; approvedMcpOnly?: boolean
}
export type Provider = { id: string; kind: 'anthropic' | 'openrouter' | 'custom'; removed?: boolean; [k: string]: unknown }
export type UpcomingEntry = { id: string; content: string; at: number; clientId: string | null; [k: string]: unknown }
export type Obstacle = { kind: string | null; tone: 'warn' | 'error'; text: string; [k: string]: unknown }
export type ApiErrorFacts = { error: string; text?: string; status?: number | null; rateLimitInfo?: unknown; builtIn: boolean; at: number }
export type Bucket = { pct: number; resetsAt: number }
export type Ruling = { decision: 'allow' | 'deny' | 'always' | 'session' | 'timeout' | 'terminal' | string; message?: string; answers?: Record<string, string>; always?: unknown }
export type Ask = {
  sessionId: string; kind: 'tool' | 'question' | 'plan'; toolName: string; summary: string; input: Record<string, unknown>
  reason: string | null; canAlways: boolean; alwaysRules: string[]; alwaysScope: unknown; why: unknown
  questions: unknown[] | null; plan: string | null; agentId: string | null; agentLabel: string | null
}
export type PermissionResult =
  | { behavior: 'allow'; updatedInput: Record<string, unknown>; updatedPermissions?: unknown[] }
  | { behavior: 'deny'; message: string }
/** What the SDK hands the permission callback (only what's used). */
export type AskOptions = {
  signal?: AbortSignal; suggestions?: unknown[]; agentID?: string; toolUseID?: string
  title?: string; decisionReason?: string; decisionReasonType?: string; blockedPath?: string; matchedAskRule?: unknown
  [k: string]: unknown
}
export type QueryOptions = {
  cwd: string
  resume?: string; forkSession?: boolean; sessionId?: string
  extraArgs?: Record<string, string | null>
  model?: string
  effort?: string
  permissionMode: string
  systemPrompt?: { type: 'preset'; preset: 'claude_code'; append: string }
  allowDangerouslySkipPermissions: boolean
  settingSources: ('user' | 'project' | 'local')[]
  includePartialMessages: boolean
  env: Record<string, string>
  pathToClaudeCodeExecutable: string
  abortController: AbortController
  stderr: (data: string) => void
  canUseTool: (toolName: string, input: Record<string, unknown>, opts: AskOptions) => Promise<PermissionResult>
}
/** A running SDK query: an async stream of messages plus controls. The real one has more methods; keep them (see runningQuery). */
export type SdkQuery = AsyncIterable<unknown> & { interrupt(): Promise<void>; setPermissionMode(mode: string): Promise<void> }
export type QueryFn = (args: { prompt: string; options: QueryOptions }) => SdkQuery
export type NewSession = {
  cwd: string; providerId?: string; model?: string | null; permissionMode?: string; effort?: string | null
  prompt?: string; forkFrom?: string; title?: string; context?: string; approvedMcpOnly?: boolean
}

export type RunnerHost = {
  // The machine
  machine: string
  baseEnv(): Record<string, string | undefined>
  findClaude(): string | null
  exists(path: string): boolean
  bypassBlockedByRoot(): boolean
  log(...parts: unknown[]): void
  traceTurn(program: string, fields: { via: 'sdk'; session: string; mode: string; prompt: string }): (exitCode: number) => void
  loadQuery(): Promise<QueryFn>
  // Saved records
  getManaged(id: string): Managed | undefined
  saveManaged(m: Managed): void
  getProvider(id: string | null | undefined): Provider
  useProvider(id: string | null | undefined): Provider
  providerEnv(p: Provider): Record<string, string>
  removedText: string
  // The live sessions
  getSession(id: string): LiveSession | undefined
  upsertSession(id: string, patch: Record<string, unknown>): void
  setState(id: string, state: 'starting' | 'idle' | 'working' | 'error', activity?: string | null): void
  ensureParsed(s: LiveSession): Parsed
  putEvent(id: string, ev: Post): void
  emitEvent(id: string, eventId: string): void
  /** Takes an event out of the session's chat and tells clients it's gone. */
  dropEvent(id: string, eventId: string): void
  notice(id: string, text: string, tone: 'info' | 'warn' | 'error'): void
  seedFrom(id: string, parentId: string): void
  blockSession(id: string, b: Obstacle): void
  setBlocked(id: string, b: { kind: string; text: string; resetsAt: number | null; autoResumeAt: number | null }, at: number): void
  sessionHealthy(id: string, at: number, model: string): void
  offerUsage(five: Bucket | null, seven: Bucket | null, at: number): void
  /** How full session `id`'s context is, as a whole percent from 0 to 100 (the window is the host's, from the model). */
  contextPct(id: string, model: string | null, used: number): number
  startTool(id: string, toolUseId: string, name: string, input: Record<string, unknown>): { summary: string }
  sdkTask(id: string, message: unknown): void
  agentLabel(id: string, agentId: string): string | null
  applyLinks(id: string, links: unknown[]): void
  // Reading what Claude Code says
  trimText(text: string | null | undefined, max: number): string | null
  promptTitle(prompt: string): string
  userEvent(eventId: string, ts: number, prompt: string): Post
  typedCommand(text: string): unknown
  queueView(entries: UpcomingEntry[]): unknown[]
  unsentPrompts(entries: UpcomingEntry[]): unknown
  toolSummary(name: string, input: Record<string, unknown>): string
  feedAssistantBlock(p: Parsed, messageId: string, block: unknown, ts: number): void
  applyToolResult(ev: Post, block: unknown, toolUseResult: unknown, ts: number): void
  resultLinks(ev: Post, toolUseId: string, toolUseResult: unknown, ts: number, script: string | undefined, content: unknown): unknown[]
  isLauncher(toolName: string): boolean
  classifyApiError(facts: ApiErrorFacts): Obstacle
  cleanText(text: string, max: number): string
  // Asking the person
  awayMessage: string
  requestApproval(ask: Ask, toolUseId: string | null, signal: AbortSignal | undefined, away: 'never'): Promise<Ruling>
  readsAttachment(toolName: string, input: Record<string, unknown>): boolean
  attachmentReadInput(id: string, input: Record<string, unknown>): Record<string, unknown> | null
  suggestedRules(suggestions: unknown): string[]
  suggestedScope(suggestions: unknown): unknown
  alwaysUpdates(suggestions: unknown, choice: unknown): unknown[]
  sessionRule(toolName: string): unknown[]
  sessionAllowedTools(id: string): string[]
  sessionAlwaysRules(id: string): string[]
  whyFromSdk(opts: AskOptions): unknown | null
  whyFromSuggestions(suggestions: unknown): unknown | null
  whyFromRules(toolName: string, input: Record<string, unknown>, mode: string | null, cwd: string, rules: unknown): unknown
  rulesInEffect(cwd: string, own: { allow: string[] }): unknown
  approvedMcp(cwd: string): Promise<{ settings: string; strict: boolean }>
}

export type Runner = {
  childEnv(extra: Record<string, string>): Record<string, string>
  createSession(opts: NewSession): string
  prepareFork(parentId: string, cwd: string, providerId: string, title?: string): string
  sendPrompt(id: string, text: string, forkFrom?: string, clientId?: string): boolean
  takeQueued(id: string, queueId: string, behind: boolean): UpcomingEntry[] | null
  interrupt(id: string): Promise<void>
  setMode(id: string, mode: string): Promise<'now' | 'next_turn'>
  setEffort(id: string, effort: string): 'now' | 'next_turn'
  isRunning(id: string): boolean
  runningQuery(id: string): SdkQuery | null
  sdkAwayRule(): 'never'
  testTurn(id: string, q: { setPermissionMode(mode: string): Promise<void> } | null): void
}
