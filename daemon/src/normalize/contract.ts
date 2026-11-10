// Types only: Part A of the specification.

export type Attachment = { path: string; name: string; mime: string | null; size: number }

export type Diff = { path: string; added: number; removed: number; hunks: { oldStart: number; oldLines: number; newStart: number; newLines: number; lines: string[] }[] }

export type Command = { name: string; args: string; kind: 'local' | 'prompt' | 'skill' | 'bash' }
export type Unsent = { reason: 'returned' | 'dropped'; prompts: { text: string; clientId: string | null }[] }

export type BlockKind = 'limit' | 'model' | 'no_credit' | 'logged_out' | 'no_subscription' | 'on_hold' | 'provider' | 'signed_in'

export type Ev =
  | { id: string; kind: 'user'; ts: number; text: string; files?: Attachment[]; command?: Command; clientId?: string }
  | { id: string; kind: 'assistant'; ts: number; text: string; streaming: boolean }
  | { id: string; kind: 'thinking'; ts: number; chars: number }
  | {
      id: string; kind: 'tool'; ts: number; toolUseId: string; name: string; summary: string
      input: Record<string, unknown>
      status: 'running' | 'done' | 'error'
      output: string | null; exitCode: number | null; durationMs: number | null; diff: Diff | null; path: string | null
    }
  | { id: string; kind: 'approval'; ts: number; approvalId: string; summary: string; resolution: null | 'allow' | 'deny' | 'timeout' | 'terminal' }
  | { id: string; kind: 'result'; ts: number; ok: boolean; durationMs: number; costUsd: number | null; turns: number; error: string | null }
  | { id: string; kind: 'notice'; ts: number; text: string; tone: 'info' | 'warn' | 'error'; command?: string; unsent?: Unsent; blocker?: BlockKind }

export type ToolEv = Extract<Ev, { kind: 'tool' }>

export type QueuedPrompt = { id: string; text: string; files?: Attachment[]; at: number; clientId: string | null }

export type WorkflowPhase = { title: string; detail: string | null }

export type TaskStatus = 'completed' | 'failed' | 'killed' | 'stopped'

export type TaskEnd = {
  taskId: string
  toolUseId: string | null
  status: TaskStatus
  summary: string | null
  result: string | null
  tokens: number | null
  toolUses: number | null
  durationMs: number | null
  agentCount: number | null
  agentsError: number | null
  waiting: boolean | null
}

export type ShellStart = {
  taskId: string
  toolUseId: string | null
  monitor: boolean
  command: string | null
  description: string | null
  until: number
  output: string | null
}

export type AgentLink =
  | { kind: 'agent'; ts: number; toolUseId: string; agentId: string; label: string | null; type: string | null; model: string | null; background: boolean; report: { result: string | null; tokens: number | null; toolUses: number | null; durationMs: number | null } | null }
  | { kind: 'workflow'; ts: number; toolUseId: string; runId: string | null; taskId: string | null; name: string | null; summary: string | null; phases: WorkflowPhase[] }
  | { kind: 'resume'; ts: number; agentId: string }
  | { kind: 'stop'; ts: number; taskId: string }
  | ({ kind: 'shell'; ts: number } & ShellStart)
  | { kind: 'failed'; ts: number; toolUseId: string }
  | ({ kind: 'end'; ts: number } & TaskEnd)

export type UserText =
  | { kind: 'prompt'; text: string }
  | { kind: 'command'; command: Command }
  | { kind: 'output'; text: string; tone: 'info' | 'error' }

export type QueueEntry = { id: string; content: string; at: number; clientId: string | null; bash?: boolean; lent?: boolean }
export type Claim = { clientId: string; bash: boolean; text: string }

export type LimitNotice =
  | { kind: 'armed'; autoResumeAt: number | null; text: string }
  | { kind: 'cancelled'; text: string }
  | { kind: 'off'; why: 'setting' | 'far' | 'repeated' | 'exited'; text: string }
  | { kind: 'ready'; why: 'slept' | 'dropped'; text: string }
  | { kind: 'reset'; text: string }

export type ClassifiedError = { kind: BlockKind | null; tone: 'warn' | 'error'; text: string; resetsAt: number | null }
export type Blocked = { kind: BlockKind; text: string; resetsAt: number | null; autoResumeAt: number | null; resume?: unknown }

export type AccountNote =
  | { kind: 'blocker'; at: number; blocker: ClassifiedError }
  | { kind: 'healthy'; at: number; model: string }
  | { kind: 'login'; at: number }
  | { kind: 'notice'; at: number; notice: LimitNotice }

// A prompt that one of the session's records took out of the queue before it was logged (see Part G).
export type TakenPrompt = { clientId: string | null; content: string; entry: QueueEntry | null; ts: number; seenAt: number }

// The reading of one transcript. Other parts of the server read and set exactly these fields.
export type TranscriptState = {
  events: Ev[]
  byId: Map<string, Ev>
  changed: Set<string>
  // Change 3: ids of events a rewind took out of the conversation, in the order they stood in events.
  dropped: string[]
  title: string | null
  firstPrompt: string | null
  lastText: string | null
  model: string | null
  modelAt: number
  queue: QueueEntry[]
  queueChanged: boolean
  popCatch?: QueueEntry[] | null
  absorbed: Map<string, TakenPrompt>
  claim: ((content: string | null, ts: number) => Claim | null) | null
  claimRewritten: ((ts: number) => Claim | null) | null
  links: AgentLink[]
  turnAt: number
  builtIn: boolean
  movedAt: number
  builtInBefore: boolean
  blocker: { id: string; at: number; blocked: Blocked } | null
  account: AccountNote[]
}

export type ReaderPorts = {
  now(): number
  keepEnd(s: string, max?: number): string
  shorten(s: string | null | undefined, max: number): string | null
  splitFiles(text: string): { text: string; files: Attachment[] }
  continuationKind(text: string): 'limit' | 'manual' | 'login' | 'login_manual' | null
  classifyError(e: { error?: unknown; apiError?: unknown; status?: unknown; text?: unknown; rateLimitInfo?: unknown; transient?: unknown; builtIn: boolean; at: number }): ClassifiedError
  classifyLimitLine(text: string, at: number): LimitNotice | null
  cleanWords(text: unknown, max: number): string
}

export type TranscriptReader = {
  callSummary(name: string, input: Record<string, unknown>): string
  mcpHint(input: Record<string, unknown>): string | null
  rowSummary(name: string, input: Record<string, unknown>): string
  nameOfWorkflow(input: Record<string, unknown>): string
  phasesOfWorkflow(script: unknown): WorkflowPhase[]
  pathOfCall(name: string, input: Record<string, unknown>): string | null
  shrinkInput(input: Record<string, unknown>): Record<string, unknown>
  makeToolEvent(id: string, name: string, input: Record<string, unknown>, ts: number): ToolEv
  agentStarters: Set<string>
  startsAgents(name: string): boolean
  recordResult(ev: ToolEv, block: any, structured: any, ts: number): void
  readWaitingWords(summary: string | null, note: string | null): boolean | null
  readTaskEnd(text: unknown): TaskEnd | null
  linksFromResult(ev: ToolEv | undefined, toolUseId: string, structured: any, ts: number, script?: unknown, content?: unknown): AgentLink[]
  backgroundStart(name: string, input: Record<string, unknown> | undefined, toolUseId: string | null, structured: any, content: unknown, ts: number): ShellStart | null
  finishLauncher(ev: ToolEv, end: Pick<TaskEnd, 'status' | 'summary' | 'durationMs'>, ts: number): boolean
  unwrapPasted(s: string): string
  readUserContent(content: unknown): UserText | null
  commandAsTyped(c: Command): string
  commandInPrompt(text: string, builtin: (name: string) => boolean | null): Command | null
  promptEvent(id: string, ts: number, prompt: string): Ev
  titleOfPrompt(prompt: string): string
  openState(agentFile?: boolean): TranscriptState
  reportFromCall(name: string, input: any): string | null
  structuredAsText(v: unknown): string | null
  derivedTitle(st: TranscriptState): string | null
  modelNamedIn(text: string): string | null
  compareKey(s: string): string
  visibleQueue(st: TranscriptState): QueueEntry[]
  queueForClients(entries: QueueEntry[]): QueuedPrompt[]
  unsentList(entries: QueueEntry[]): Unsent['prompts']
  unsentWords(reason: Unsent['reason'], n: number): string
  releaseHeld(st: TranscriptState, before: number): string[]
  readLine(st: TranscriptState, line: any): void
  tokensThisTurn(st: TranscriptState): number
  readReplyBlock(st: TranscriptState, msgId: string, block: any, ts: number, streaming: boolean): void
  readWhole(text: string, agentFile?: boolean): TranscriptState
}
