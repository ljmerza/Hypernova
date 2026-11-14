// Types only: the records, the host and what openTranscripts gives back.

import type {
  AgentLink, Claim, Ev, QueueEntry, QueuedPrompt, ToolEv, TranscriptState,
} from '../../normalize/contract.ts'

export type {
  AgentLink, Attachment, Claim, Ev, QueueEntry, QueuedPrompt, TakenPrompt, ToolEv, TranscriptState,
} from '../../normalize/contract.ts'

export type Rec = {
  id: string
  title: string                   // "New session" until something names it
  cwd: string
  origin: 'hypernova' | 'terminal'
  state: 'starting' | 'working' | 'needs_you' | 'idle' | 'error' | 'ended'
  providerId: string
  model: string | null
  lastText: string | null
  lastActivityAt: number
  createdAt: number
  queue: QueuedPrompt[]           // what phones see of Claude Code's queue
  queued: number                  // queue.length
  term: { id: string } | null     // the shared terminal it runs in, when it does
  agent?: 'codex'                 // run by Codex: no transcript of Claude's to read
  transcriptPath: string
  parse: TranscriptState | null   // this module's reading of its transcript; null until read
  pid: number | null              // its Claude Code process, when known
  [k: string]: unknown
}

export type ManagedSession = {
  id: string
  cwd: string
  createdAt: number
  engine?: 'term' | 'sdk'
  providerAt?: number
  providerFrom?: string
}

export type TranscriptsHost = {
  // ── Records (the record keeper)
  getSession(id: string): Rec | undefined
  listSessionRecs(): Rec[]
  upsertSession(id: string, patch: Partial<Rec>): Rec
  quietly<T>(f: () => T): T
  resyncClients(): void
  broadcast(msg: object): void
  refreshTurn(r: Rec): void
  refreshTodo(r: Rec): void
  noteToolStart(id: string, toolUseId: string, at: number): void
  modelFromTranscript(r: Rec, model: string | null): string | null
  applyAccount(r: Rec): void
  // ── The given reader's functions (work/given/normalize)
  newParseState(): TranscriptState
  feedLine(st: TranscriptState, line: unknown): void
  flushAbsorbed(st: TranscriptState, before: number): string[]
  queueNow(st: TranscriptState): QueueEntry[]
  queueView(entries: QueueEntry[]): QueuedPrompt[]
  squash(text: string): string
  fallbackTitle(st: TranscriptState): string | null
  newToolEvent(id: string, name: string, input: Record<string, unknown>, ts: number): ToolEv
  isLauncher(toolName: string): boolean
  // ── The rest of the server
  registryBusy(pid: number | null): boolean
  sawToolResult(id: string, ev: ToolEv): void
  toolResultSeen(toolUseId: string): void
  applyLinks(id: string, links: AgentLink[], quiet: boolean): void
  launchedInBackground(id: string, toolUseId: string): boolean
  mainActive(id: string, at: number): void
  isSdk(id: string): boolean
  isSubscription(providerId: string): boolean
  managed(id: string): ManagedSession | undefined
  managedSessions(): Array<{ id: string; cwd: string; createdAt: number; engine?: 'term' | 'sdk' }>
  isReplaced(id: string): boolean
  isDeleted(id: string): boolean
  isHiddenCwd(cwd: string | null): boolean
  offeredByResume(path: string): boolean
  startAfterBoot(lastActivity: (id: string) => number | undefined, termSessions: () => string[]): void
  namingTitle(title: string | null): string | null
  trimText(s: string | null | undefined, max: number): string | null
  keepEnd(s: string): string
  isTodoTool(toolName: string): boolean
  claudeDir(): string
  tasksDir(): string
  log(...parts: unknown[]): void
}

export type Transcripts = {
  ensureParsed(r: Rec): TranscriptState
  eventsFor(id: string, limit?: number): Ev[]
  putEvent(id: string, ev: Ev): void
  emitEvent(id: string, eventId: string): void
  notice(id: string, text: string, tone?: 'info' | 'warn' | 'error'): void
  dropEvent(id: string, eventId: string): void
  readQueueNow(id: string): void
  finalRead(id: string): void
  seedFrom(id: string, parentId: string): void
  loadHistory(id: string, events: Ev[]): void
  pollTranscripts(): void
  toolRunning(id: string): boolean
  startTool(id: string, toolUseId: string, name: string, input: Record<string, unknown>): ToolEv
  notePaste(termId: string, clientId: string, text: string): void
  forgetPaste(termId: string, clientId: string, afterMs?: number): void
  keepTyped(termId: string, clientId: string, ms: number): void
  claimPaste(termId: string | null | undefined, content: string | null, ts?: number): Claim | null
  claimRewritten(termId: string | null | undefined, ts: number): Claim | null
  discover(): void
  discoverOlder(): Promise<number>
  hasTranscript(r: Rec): boolean
  carryClearedTitle(from: string, to: string): void
}
