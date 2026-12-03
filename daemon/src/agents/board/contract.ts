// Types only: the fixed contract of the agents board.

import type { DetachedRun, ShellStart, TaskFinish, Shells } from '../shells/contract.ts'

export type { DetachedRun as Shell, ShellStart, TaskFinish as TaskEnd, Shells }

export type WorkerStatus = 'running' | 'done' | 'error' | 'stopped'
export type PipelineStage = { title: string; detail: string | null }

/** The status words clients see (Change 2), for agents and workflows alike. */
export type WireStatus = 'in_flight' | 'finished' | 'broke' | 'halted'

/** One phase of a workflow as clients see it (Change 2). */
export type WorkflowStage = { heading: string; subline: string | null }

/** What a phone sees of one agent. Exactly these fields, in this order, plus `outdated` only when it's true. */
export type Worker = {
  ref: string
  chatRef: string
  callRef: string | null
  parentWorkerRef: string | null
  pipelineRef: string | null
  stage: string | null
  caption: string
  variety: string
  llm: string | null
  detached: boolean
  progress: WireStatus
  busyWith: string | null
  launchTime: number
  closeTime: number | null
  recentTime: number
  units: number | null
  callCount: number | null
  finalWords: string | null
  outdated?: true
}

/** What a phone sees of one workflow run. Exactly these fields, in this order. */
export type Pipeline = {
  ref: string
  chatRef: string
  callRef: string | null
  backgroundRef: string | null
  handle: string
  gist: string | null
  progress: WireStatus
  stages: WorkflowStage[]
  workerCount: number
  finishedCount: number
  brokeCount: number
  launchTime: number
  closeTime: number | null
  units: number | null
  callCount: number | null
}

/** What the server's transcript reader found in a session's main transcript, in transcript order. */
export type WorkerLink =
  | { kind: 'agent'; ts: number; toolUseId: string; agentId: string; label: string | null; type: string | null; model: string | null; background: boolean
      report: { result: string | null; tokens: number | null; toolUses: number | null; durationMs: number | null } | null }
  | { kind: 'workflow'; ts: number; toolUseId: string; runId: string | null; taskId: string | null; name: string | null; summary: string | null; phases: PipelineStage[] }
  | { kind: 'resume'; ts: number; agentId: string }
  | { kind: 'stop'; ts: number; taskId: string }
  | ({ kind: 'shell'; ts: number } & ShellStart)
  | { kind: 'failed'; ts: number; toolUseId: string }
  | ({ kind: 'end'; ts: number } & TaskFinish)

/** One of the server's session events; only tool events matter here. */
export type Post = { id: string; kind: string; ts: number; status?: string; [k: string]: unknown }

/** The server's live record of a session. Fields change under you: read them when you need them. */
export type LiveSession = {
  id: string
  transcriptPath: string
  state: string
  lastActivityAt: number
  blocked: { kind: string } | null
  parse: { byId: Map<string, Post> } | null
}

export type BoardMessage = { topic: 'worker.changed'; worker: Worker } | { topic: 'pipeline.changed'; pipeline: Pipeline }

export type BoardHost = {
  getSession(id: string): LiveSession | undefined
  listSessions(): LiveSession[]
  ensureParsed(s: LiveSession): void
  setAgentsRunning(sessionId: string, n: number): void
  send(message: BoardMessage): void
  emitEvent(sessionId: string, eventId: string): void
  finishLauncher(ev: Post, end: { status: 'completed' | 'failed' | 'stopped'; summary: null; durationMs: number | null }, at: number): boolean
  reportFromCall(name: unknown, input: unknown): string | null
  structuredAsText(v: unknown): string | null
  readTaskEnd(text: string): TaskFinish | null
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

export type Roster = {
  validAgentId(id: string): boolean
  applyLinks(sessionId: string, links: WorkerLink[], quiet?: boolean): void
  hookActivity(sessionId: string, agentId: string, agentType: unknown, tool: string, summary: string): void
  hookSubagentStop(sessionId: string, agentId: string, last: unknown, tasks?: unknown): void
  hookToolDone(sessionId: string, agentId: string): void
  hookLaunched(sessionId: string, toolUseId: string, response: any): void
  launchedInBackground(sessionId: string, toolUseId: string): boolean
  hookStop(sessionId: string, tasks: unknown): void
  sdkTask(sessionId: string, message: any): void
  endSessionAgents(sessionId: string): void
  pollAgents(): void
  listAgents(sessionId: string): { workers: Worker[]; pipelines: Pipeline[]; processes: DetachedRun[] }
  agentsRunning(sessionId: string): number
  backgroundRunning(sessionId: string): boolean
  agentLabel(sessionId: string, agentId: string): string | null
  agentOnBoard(sessionId: string, agentId: string): { workflowId: string | null; status: WorkerStatus; startedAt: number } | null
  quiet(): boolean
}
