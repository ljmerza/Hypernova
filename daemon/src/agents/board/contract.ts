// Types only: the fixed contract of the agents board.

import type { Shell, ShellStart, TaskEnd, Shells } from '../shells/contract.ts'

export type { Shell, ShellStart, TaskEnd, Shells }

export type AgentStatus = 'running' | 'done' | 'error' | 'stopped'
export type WorkflowPhase = { title: string; detail: string | null }

/** What a phone sees of one agent. Exactly these fields, plus `superseded` only when it's true. */
export type Agent = {
  id: string
  sessionId: string
  toolUseId: string | null
  parentAgentId: string | null
  workflowId: string | null
  phase: string | null
  label: string
  type: string
  model: string | null
  background: boolean
  status: AgentStatus
  activity: string | null
  startedAt: number
  endedAt: number | null
  lastActivityAt: number
  tokens: number | null
  toolUses: number | null
  result: string | null
  superseded?: true
}

/** What a phone sees of one workflow run. Exactly these fields. */
export type Workflow = {
  id: string
  sessionId: string
  toolUseId: string | null
  taskId: string | null
  name: string
  summary: string | null
  status: AgentStatus
  phases: WorkflowPhase[]
  agentCount: number
  done: number
  failed: number
  startedAt: number
  endedAt: number | null
  tokens: number | null
  toolUses: number | null
}

/** What the server's transcript reader found in a session's main transcript, in transcript order. */
export type AgentLink =
  | { kind: 'agent'; ts: number; toolUseId: string; agentId: string; label: string | null; type: string | null; model: string | null; background: boolean
      report: { result: string | null; tokens: number | null; toolUses: number | null; durationMs: number | null } | null }
  | { kind: 'workflow'; ts: number; toolUseId: string; runId: string | null; taskId: string | null; name: string | null; summary: string | null; phases: WorkflowPhase[] }
  | { kind: 'resume'; ts: number; agentId: string }
  | { kind: 'stop'; ts: number; taskId: string }
  | ({ kind: 'shell'; ts: number } & ShellStart)
  | { kind: 'failed'; ts: number; toolUseId: string }
  | ({ kind: 'end'; ts: number } & TaskEnd)

/** One of the server's session events; only tool events matter here. */
export type Ev = { id: string; kind: string; ts: number; status?: string; [k: string]: unknown }

/** The server's live record of a session. Fields change under you: read them when you need them. */
export type LiveSession = {
  id: string
  transcriptPath: string
  state: string
  lastActivityAt: number
  blocked: { kind: string } | null
  parse: { byId: Map<string, Ev> } | null
}

export type BoardMessage = { t: 'agent'; agent: Agent } | { t: 'workflow'; workflow: Workflow }

export type BoardHost = {
  getSession(id: string): LiveSession | undefined
  listSessions(): LiveSession[]
  ensureParsed(s: LiveSession): void
  setAgentsRunning(sessionId: string, n: number): void
  send(message: BoardMessage): void
  emitEvent(sessionId: string, eventId: string): void
  finishLauncher(ev: Ev, end: { status: 'completed' | 'failed' | 'stopped'; summary: null; durationMs: number | null }, at: number): boolean
  reportFromCall(name: unknown, input: unknown): string | null
  structuredAsText(v: unknown): string | null
  readTaskEnd(text: string): TaskEnd | null
  readWaitingWords(summary: string | null, note: string | null): boolean | null
  backgroundStart(name: string, input: Record<string, unknown>, toolUseId: string, structured: unknown, content: unknown, at: number): ShellStart | null
  callSummary(name: string, input: Record<string, unknown>): string
  mask(text: string): string
  shorten(text: string, max: number): string | null
  log(...parts: unknown[]): void
  now(): number
  timer(fn: () => void, ms: number): void
  shells: Shells
}

export type Board = {
  validAgentId(id: string): boolean
  applyLinks(sessionId: string, links: AgentLink[], quiet?: boolean): void
  hookActivity(sessionId: string, agentId: string, agentType: unknown, tool: string, summary: string): void
  hookSubagentStop(sessionId: string, agentId: string, last: unknown, tasks?: unknown): void
  hookToolDone(sessionId: string, agentId: string): void
  hookLaunched(sessionId: string, toolUseId: string, response: any): void
  launchedInBackground(sessionId: string, toolUseId: string): boolean
  hookStop(sessionId: string, tasks: unknown): void
  sdkTask(sessionId: string, message: any): void
  endSessionAgents(sessionId: string): void
  pollAgents(): void
  listAgents(sessionId: string): { agents: Agent[]; workflows: Workflow[]; shells: Shell[] }
  agentsRunning(sessionId: string): number
  backgroundRunning(sessionId: string): boolean
  agentLabel(sessionId: string, agentId: string): string | null
  agentOnBoard(sessionId: string, agentId: string): { workflowId: string | null; status: AgentStatus; startedAt: number } | null
  quiet(): boolean
}
