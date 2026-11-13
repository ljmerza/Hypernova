// Types only: the fixed contract of the background-commands module.

export type ShellStatus = 'running' | 'done' | 'error' | 'stopped' | 'unknown'

/** What a phone sees of one background command. Exactly these fields. */
export type Shell = {
  id: string
  sessionId: string
  toolUseId: string | null
  kind: 'shell' | 'monitor'
  command: string | null
  description: string | null
  status: ShellStatus
  startedAt: number
  endedAt: number | null
  exitCode: number | null
}

/** A command that started, as the server read it from a call and its result. */
export type ShellStart = {
  taskId: string
  toolUseId: string | null
  monitor: boolean
  command: string | null
  description: string | null
  until: number
  output: string | null
}

/** Claude Code's notification that a task ended, as the server read it. */
export type TaskEnd = {
  taskId: string
  toolUseId: string | null
  status: string
  summary: string | null
  result: string | null
  tokens: number | null
  toolUses: number | null
  durationMs: number | null
  agentCount: number | null
  agentsError: number | null
  waiting: boolean | null
}

export type ShellMessage = { t: 'shell'; shell: Shell }

export type ShellCounts = { shellsRunning: number | undefined; monitorsRunning: number | undefined }

export type ShellsHost = {
  sessionState(sessionId: string): string | null
  setCounts(sessionId: string, counts: ShellCounts): void
  send(message: ShellMessage): void
  quiet(): boolean
  mask(text: string): string
  shorten(text: string, max: number): string | null
  now(): number
  timer(fn: () => void, ms: number): void
}

export type Shells = {
  started(sessionId: string, start: ShellStart, at: number): void
  notified(sessionId: string, end: TaskEnd, at: number): void
  stopped(sessionId: string, taskId: string, at: number): void
  ended(sessionId: string, taskId: string, status: 'done' | 'error' | 'stopped', at: number): void
  listed(sessionId: string, tasks: unknown, now: number): void
  settle(sessionId: string, live: boolean): void
  gone(sessionId: string): void
  noteProcess(sessionId: string, startedAt: unknown): void
  recount(sessionId: string): void
  list(sessionId: string): Shell[]
  running(sessionId: string): number
}
