// Types only: the records, the host and what openTranscripts gives back.

import type {
  WorkerLink, OwnedText, Post, UpcomingEntry, UpcomingPrompt, ToolPost, TranscriptState,
} from '../../normalize/contract.ts'

export type {
  WorkerLink as AgentLink, Enclosure as Attachment, OwnedText as Claim, Post as Ev, UpcomingEntry as QueueEntry, UpcomingPrompt as QueuedPrompt, TakenPrompt, ToolPost as ToolEv, TranscriptState,
} from '../../normalize/contract.ts'

// Change 2: a record is the session phones receive, so its fields take the wire's Session names
// (old names in the comments). The private fields (transcriptPath, parse, pid) keep theirs.
export type ChatRecord = {
  ref: string                     // id
  heading: string                 // title: "New session" until something names it
  workFolder: string              // cwd
  startedIn: 'this_app' | 'tty'   // origin: 'hypernova' | 'terminal'
  // state: 'starting' | 'working' | 'needs_you' | 'idle' | 'error' | 'ended' ('error' has no row: kept)
  condition: 'launching' | 'busy' | 'your_turn' | 'resting' | 'error' | 'over'
  backendRef: string              // providerId
  llm: string | null              // model
  latestWords: string | null      // lastText
  recentTime: number              // lastActivityAt
  madeTime: number                // createdAt
  upcoming: UpcomingPrompt[]        // queue: what phones see of Claude Code's queue
  waitingCount: number            // queued: upcoming.length
  tty: { ref: string } | null     // term: the shared terminal it runs in, when it does
  engine?: 'codex'                // agent: run by Codex, no transcript of Claude's to read
  transcriptPath: string
  parse: TranscriptState | null   // this module's reading of its transcript; null until read
  pid: number | null              // its Claude Code process, when known
  [k: string]: unknown
}

// The server's own saved record (sessions.json on disk): keeps its names (Change 2).
export type ManagedChat = {
  id: string
  cwd: string
  createdAt: number
  engine?: 'term' | 'sdk'
  providerAt?: number
  providerFrom?: string
}

export type TranscriptsHost = {
  // ── Records (the record keeper)
  getSession(id: string): ChatRecord | undefined
  listSessionRecs(): ChatRecord[]
  upsertSession(id: string, patch: Partial<ChatRecord>): ChatRecord
  quietly<T>(f: () => T): T
  resyncClients(): void
  broadcast(msg: object): void
  refreshTurn(r: ChatRecord): void
  refreshTodo(r: ChatRecord): void
  noteToolStart(id: string, toolUseId: string, at: number): void
  modelFromTranscript(r: ChatRecord, model: string | null): string | null
  applyAccount(r: ChatRecord): void
  // ── The given reader's functions (work/given/normalize)
  newParseState(): TranscriptState
  feedLine(st: TranscriptState, line: unknown): void
  flushAbsorbed(st: TranscriptState, before: number): string[]
  queueNow(st: TranscriptState): UpcomingEntry[]
  queueView(entries: UpcomingEntry[]): UpcomingPrompt[]
  squash(text: string): string
  fallbackTitle(st: TranscriptState): string | null
  newToolEvent(id: string, name: string, input: Record<string, unknown>, ts: number): ToolPost
  isLauncher(toolName: string): boolean
  // ── The rest of the server
  registryBusy(pid: number | null): boolean
  sawToolResult(id: string, ev: ToolPost): void
  toolResultSeen(toolUseId: string): void
  applyLinks(id: string, links: WorkerLink[], quiet: boolean): void
  launchedInBackground(id: string, toolUseId: string): boolean
  mainActive(id: string, at: number): void
  isSdk(id: string): boolean
  isSubscription(providerId: string): boolean
  managed(id: string): ManagedChat | undefined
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
  // The wire's shape of an event (the live feed's post), the host's own (Change 3).
  postOut(ev: Post): unknown
  // A headless run the server didn't start (by its transcript): it is never a session (Change 5).
  headlessTranscript(id: string, path: string): boolean
}

export type Transcripts = {
  ensureParsed(r: ChatRecord): TranscriptState
  eventsFor(id: string, limit?: number): Post[]
  putEvent(id: string, ev: Post): void
  emitEvent(id: string, eventId: string): void
  notice(id: string, text: string, tone?: 'info' | 'warn' | 'error'): void
  dropEvent(id: string, eventId: string): void
  readQueueNow(id: string): void
  finalRead(id: string): void
  seedFrom(id: string, parentId: string): void
  loadHistory(id: string, events: Post[]): void
  pollTranscripts(): void
  toolRunning(id: string): boolean
  startTool(id: string, toolUseId: string, name: string, input: Record<string, unknown>): ToolPost
  notePaste(termId: string, clientId: string, text: string): void
  forgetPaste(termId: string, clientId: string, afterMs?: number): void
  keepTyped(termId: string, clientId: string, ms: number): void
  claimPaste(termId: string | null | undefined, content: string | null, ts?: number): OwnedText | null
  claimRewritten(termId: string | null | undefined, ts: number): OwnedText | null
  discover(): void
  discoverOlder(): Promise<number>
  hasTranscript(r: ChatRecord): boolean
  carryClearedTitle(from: string, to: string): void
}
