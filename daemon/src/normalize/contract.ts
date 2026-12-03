export type Enclosure = { path: string; name: string; mime: string | null; size: number }
export type Patch = { path: string; added: number; removed: number; hunks: { oldStart: number; oldLines: number; newStart: number; newLines: number; lines: string[] }[] }
export type Shortcut = { name: string; args: string; kind: 'local' | 'prompt' | 'skill' | 'bash' }
export type Returned = { reason: 'returned' | 'dropped'; prompts: { text: string; clientId: string | null }[] }
export type BlockKind = 'limit' | 'model' | 'no_credit' | 'logged_out' | 'no_subscription' | 'on_hold' | 'provider' | 'signed_in'
export type HaltedBy = 'person' | 'other_chat' | 'claude_code' | 'unclear'

export type Post =
  | { id: string; kind: 'user'; ts: number; text: string; files?: Enclosure[]; command?: Shortcut; clientId?: string }
  | { id: string; kind: 'assistant'; ts: number; text: string; streaming: boolean }
  | { id: string; kind: 'thinking'; ts: number; chars: number }
  | {
      id: string; kind: 'tool'; ts: number; toolUseId: string; name: string; summary: string
      input: Record<string, unknown>
      status: 'running' | 'done' | 'error'
      output: string | null; exitCode: number | null; durationMs: number | null; diff: Patch | null; path: string | null
    }
  | { id: string; kind: 'approval'; ts: number; approvalId: string; summary: string; resolution: null | 'allow' | 'deny' | 'timeout' | 'terminal' }
  | { id: string; kind: 'result'; ts: number; ok: boolean; durationMs: number; costUsd: number | null; turns: number; error: string | null }
  | { id: string; kind: 'notice'; ts: number; text: string; tone: 'info' | 'warn' | 'error'; command?: string; unsent?: Returned; blocker?: BlockKind; haltedBy?: HaltedBy }
export type ToolPost = Extract<Post, { kind: 'tool' }>

export type UpcomingPrompt = { id: string; text: string; files?: Enclosure[]; at: number; clientId: string | null }
export type PipelineStage = { title: string; detail: string | null }
export type TaskOutcome = 'completed' | 'failed' | 'killed' | 'stopped'
export type TaskFinish = {
  taskId: string; toolUseId: string | null; status: TaskOutcome; summary: string | null; result: string | null
  tokens: number | null; toolUses: number | null; durationMs: number | null; agentCount: number | null; agentsError: number | null; waiting: boolean | null
}
export type ShellStart = { taskId: string; toolUseId: string | null; monitor: boolean; command: string | null; description: string | null; until: number; output: string | null }
export type WorkerLink =
  | { kind: 'agent'; ts: number; toolUseId: string; agentId: string; label: string | null; type: string | null; model: string | null; background: boolean; report: { result: string | null; tokens: number | null; toolUses: number | null; durationMs: number | null } | null }
  | { kind: 'workflow'; ts: number; toolUseId: string; runId: string | null; taskId: string | null; name: string | null; summary: string | null; phases: PipelineStage[] }
  | { kind: 'resume'; ts: number; agentId: string }
  | { kind: 'stop'; ts: number; taskId: string }
  | ({ kind: 'shell'; ts: number } & ShellStart)
  | { kind: 'failed'; ts: number; toolUseId: string }
  | ({ kind: 'end'; ts: number } & TaskFinish)
export type TypedByUser =
  | { kind: 'prompt'; text: string }
  | { kind: 'command'; command: Shortcut }
  | { kind: 'output'; text: string; tone: 'info' | 'error' }
export type UpcomingEntry = { id: string; content: string; at: number; clientId: string | null; bash?: boolean; lent?: boolean }
export type OwnedText = { clientId: string; bash: boolean; text: string }
export type CapAlert =
  | { kind: 'armed'; autoResumeAt: number | null; text: string }
  | { kind: 'cancelled'; text: string }
  | { kind: 'off'; why: 'setting' | 'far' | 'repeated' | 'exited'; text: string }
  | { kind: 'ready'; why: 'slept' | 'dropped'; text: string }
  | { kind: 'reset'; text: string }
export type ClassifiedError = { kind: BlockKind | null; tone: 'warn' | 'error'; text: string; resetsAt: number | null }
export type HoldUp = { kind: BlockKind; text: string; resetsAt: number | null; autoResumeAt: number | null; resume?: unknown }
export type IdentityNote =
  | { kind: 'blocker'; at: number; blocker: ClassifiedError }
  | { kind: 'healthy'; at: number; model: string }
  | { kind: 'login'; at: number }
  | { kind: 'notice'; at: number; notice: CapAlert }
export type TakenPrompt = { clientId: string | null; content: string; entry: UpcomingEntry | null; ts: number; seenAt: number }
export type TranscriptState = {
  events: Post[]
  byId: Map<string, Post>
  changed: Set<string>
  dropped: string[]
  title: string | null
  firstPrompt: string | null
  lastText: string | null
  model: string | null
  modelAt: number
  queue: UpcomingEntry[]
  queueChanged: boolean
  popCatch?: UpcomingEntry[] | null
  absorbed: Map<string, TakenPrompt>
  claim: ((content: string | null, ts: number) => OwnedText | null) | null
  claimRewritten: ((ts: number) => OwnedText | null) | null
  links: WorkerLink[]
  turnAt: number
  builtIn: boolean
  movedAt: number
  builtInBefore: boolean
  blocker: { id: string; at: number; blocked: HoldUp } | null
  account: IdentityNote[]
}
export type ReaderPorts = {
  now(): number
  keepEnd(s: string, max?: number): string
  shorten(s: string | null | undefined, max: number): string | null
  splitFiles(text: string): { text: string; files: Enclosure[] }
  continuationKind(text: string): 'limit' | 'manual' | 'login' | 'login_manual' | null
  classifyError(e: { error?: unknown; apiError?: unknown; status?: unknown; text?: unknown; rateLimitInfo?: unknown; transient?: unknown; builtIn: boolean; at: number }): ClassifiedError
  classifyLimitLine(text: string, at: number): CapAlert | null
  cleanWords(text: unknown, max: number): string
}
export type TranscriptReader = {
  callSummary(name: string, input: Record<string, unknown>): string
  mcpHint(input: Record<string, unknown>): string | null
  rowSummary(name: string, input: Record<string, unknown>): string
  nameOfWorkflow(input: Record<string, unknown>): string
  phasesOfWorkflow(script: unknown): PipelineStage[]
  pathOfCall(name: string, input: Record<string, unknown>): string | null
  shrinkInput(input: Record<string, unknown>): Record<string, unknown>
  makeToolEvent(id: string, name: string, input: Record<string, unknown>, ts: number): ToolPost
  agentStarters: Set<string>
  startsAgents(name: string): boolean
  recordResult(ev: ToolPost, block: any, structured: any, ts: number): void
  readWaitingWords(summary: string | null, note: string | null): boolean | null
  readTaskEnd(text: unknown): TaskFinish | null
  linksFromResult(ev: ToolPost | undefined, toolUseId: string, structured: any, ts: number, script?: unknown, content?: unknown): WorkerLink[]
  backgroundStart(name: string, input: Record<string, unknown> | undefined, toolUseId: string | null, structured: any, content: unknown, ts: number): ShellStart | null
  finishLauncher(ev: ToolPost, end: Pick<TaskFinish, 'status' | 'summary' | 'durationMs'>, ts: number): boolean
  unwrapPasted(s: string): string
  readUserContent(content: unknown): TypedByUser | null
  commandAsTyped(c: Shortcut): string
  commandInPrompt(text: string, builtin: (name: string) => boolean | null): Shortcut | null
  promptEvent(id: string, ts: number, prompt: string): Post
  titleOfPrompt(prompt: string): string
  openState(agentFile?: boolean): TranscriptState
  reportFromCall(name: string, input: any): string | null
  structuredAsText(v: unknown): string | null
  derivedTitle(st: TranscriptState): string | null
  modelNamedIn(text: string): string | null
  compareKey(s: string): string
  visibleQueue(st: TranscriptState): UpcomingEntry[]
  queueForClients(entries: UpcomingEntry[]): UpcomingPrompt[]
  unsentList(entries: UpcomingEntry[]): Returned['prompts']
  unsentWords(reason: Returned['reason'], n: number): string
  releaseHeld(st: TranscriptState, before: number): string[]
  readLine(st: TranscriptState, line: any): void
  tokensThisTurn(st: TranscriptState): number
  readReplyBlock(st: TranscriptState, msgId: string, block: any, ts: number, streaming: boolean): void
  readWhole(text: string, agentFile?: boolean): TranscriptState
}
