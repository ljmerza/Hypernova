// Types only: the fixed contract of the background-commands module.

/** A command's status as clients see it (Change 2: the new words). */
export type ShellStatus = 'in_flight' | 'finished' | 'broke' | 'halted' | 'unclear'

/** A command's kind as clients see it (Change 2: `shell` is now `process`). */
export type ShellKind = 'process' | 'monitor'

/** What a phone sees of one background command. Exactly these fields, in this order. */
export type DetachedRun = {
  ref: string                   // Claude Code's task id ("b…")
  chatRef: string               // the session id
  callRef: string | null        // the call that started it (its tool use id), when one is known
  category: ShellKind
  invocation: string | null     // its command's first line, masked, 300 characters at most
  about: string | null          // its description, masked, 120 characters at most
  progress: ShellStatus
  launchTime: number            // epoch ms
  closeTime: number | null
  exitStatus: number | null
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
export type TaskFinish = {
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

/** The message to the phones (Change 2: was `{ t: 'shell', shell }`). */
export type ShellMessage = { topic: 'process.changed'; process: DetachedRun }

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
  notified(sessionId: string, end: TaskFinish, at: number): void
  stopped(sessionId: string, taskId: string, at: number): void
  ended(sessionId: string, taskId: string, status: 'done' | 'error' | 'stopped', at: number): void
  listed(sessionId: string, tasks: unknown, now: number): void
  settle(sessionId: string, live: boolean): void
  gone(sessionId: string): void
  noteProcess(sessionId: string, startedAt: unknown): void
  recount(sessionId: string): void
  list(sessionId: string): DetachedRun[]
  running(sessionId: string): number
}
