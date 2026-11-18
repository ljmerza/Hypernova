// The contract of the records piece: types only. Phones parse the wire shapes by these names.

export type SessionState = 'starting' | 'working' | 'needs_you' | 'idle' | 'error' | 'ended'
/** The tool call a turn is on. */
export type TurnStep = { tool: string; command: string | null; startedAt: number; running: number }
/** What a phone's working panel says of the turn under way. */
export type TurnNow = { waitedMs: number; waitingSince: number | null; tokens: number | null; step: TurnStep | null }
/** The shared terminal a session runs in, and how many have it open on the server and on phones. */
export type TermView = { id: string; mac: number; phone: number; unqueue?: true }
export type Permission = { tool: string | null; command: string | null; question: string; why: unknown }
/** A menu or dialog a session's terminal shows (read elsewhere). This module reads only `permission`. */
export type Menu = { id: string; permission: Permission | null; [k: string]: unknown }
export type Blocked = { kind: string; text: string; resetsAt: number | null; autoResumeAt: number | null; resume?: unknown }
/** An API error read into what it does (owned by the host). This module reads kind, text and resetsAt. */
export type Blocker = { kind: string | null; text: string; resetsAt: number | null; [k: string]: unknown }
export type LimitNotice = { kind: string; [k: string]: unknown }
export type QueuedPrompt = { id: string; text: string; files?: unknown[]; at: number; clientId: string | null }
export type TodoNow = { active: string | null; done: number; total: number }
/** One of the session's events (owned by the transcript reader). */
export type Ev = { id: string; kind: string; ts: number; [k: string]: unknown }
/** What the transcript reader tells the account, in the order it read them. */
export type AccountNote =
  | { kind: 'blocker'; at: number; blocker: Blocker }
  | { kind: 'healthy'; at: number; model: string }
  | { kind: 'login'; at: number }
  | { kind: 'notice'; at: number; notice: LimitNotice }
/** The parsed transcript a record carries (owned by the transcript reader). This module reads only these fields, and empties `account`. */
export type Parse = {
  events: Ev[]
  turnAt: number              // when the transcript shows the current turn starting (0: none)
  modelAt: number             // when the transcript last named the model
  account: AccountNote[]      // notes not yet taken: applyAccount takes them all
  blocker: { id: string; at: number; blocked: Blocked } | null   // what stops Claude now, as the transcript shows it
  [k: string]: unknown
}

/** A session as phones receive it. */
export type Session = {
  id: string
  title: string
  cwd: string
  projectName: string
  origin: 'hypernova' | 'terminal'
  state: SessionState
  providerId: string
  model: string | null
  effort: string | null
  permissionMode: string
  bypassAvailable: boolean
  createdAt: number
  lastActivityAt: number
  turnStartedAt: number | null
  turn?: TurnNow
  lastText: string | null
  activity: string | null
  todo: TodoNow | null
  pendingApprovalIds: string[]
  questionText?: string
  stoppedForAway: boolean
  contextPct: number | null
  costUsd: number | null
  queue: QueuedPrompt[]
  queued: number
  term: TermView | null
  menu: Menu | null
  loginScreen?: boolean
  agentsRunning: number
  shellsRunning?: number
  monitorsRunning?: number
  blocked: Blocked | null
  endedBy: 'mac_restart' | null
  browsable: boolean
  outsideProjects: boolean
  agent?: 'codex'
  switchedFrom?: string
  switchedTo?: string
  agentJob?: string
  agentRunning?: boolean
  agentOutdated?: { runs: string; installed: string }
  died?: { reason: string | null }
  blockedCalls: number
  question?: string | null
  held?: unknown[]
  queueEdit?: true
  removeLeavesOpen?: true
  /** The agent's own working word for the turn under way, without a trailing ellipsis (Change 2). */
  verb?: string
}

/**
 * The record: what the module stores of a session. The fields of Session that a record holds
 * (every one except those "made at view time" in the table under view()), plus the private ones
 * below. Other pieces read and change any of these through upsertSession, and read them on the
 * record object directly; the record object for a session stays the same object for as long as it
 * is held. You may keep more private state inside the record or beside it.
 */
export type Rec = Omit<Session, 'endedBy' | 'browsable' | 'outsideProjects' | 'switchedFrom' | 'switchedTo' | 'agentJob' | 'agentRunning' | 'died' | 'blockedCalls' | 'turnStartedAt' | 'verb'> & {
  turnStartedAt?: number | null
  verb?: string | null        // the working word; a patch's null takes it off (Change 2)
  transcriptPath: string      // private: where its transcript is
  parse: Parse | null         // private: its transcript as read so far (null until it is read)
  pid: number | null          // private: its Claude Code process
}

/** A connected client's feed. phone: a paired phone's (not the server's own admin feed). resync: sends it a whole fresh picture. */
export type Client = { send(s: string): void; phone?: boolean; resync?(): void }
export type Managed = { id: string; cwd: string; providerId: string; model: string | null; permissionMode: string; createdAt: number; title?: string; engine?: 'term' | 'sdk'; effort?: string; [k: string]: unknown }

/** What carrying on after a limit (another piece) hears, and what it adds to a session's `blocked`. */
export type ResumeHooks = {
  blocked(id: string, b: Blocked | null, at: number): void
  replied(id: string, at: number): void
  noticed(id: string, n: LimitNotice, at: number): void
  view(s: Session): Blocked | null
}

export type RecordsHost = {
  // ── Places and names
  claudeDir(): string                       // Claude Code's own folder
  home(): string                            // the home folder: a record made with no cwd gets this one
  projectSlug(cwd: string): string          // the folder name Claude Code files a cwd's transcripts under
  projectNameOf(cwd: string): string        // a cwd's name as phones show it
  // ── What the rest of the server knows of a session
  managed(id: string): Managed | undefined  // a session the server started itself (saved on disk)
  isSdk(id: string): boolean                // run by the server through Claude Code's SDK
  isSubscription(providerId: string): boolean // on the person's own Claude subscription (not another provider)
  bypassBlockedByRoot(): boolean            // the server runs as root, where bypass can't be offered
  clearedFrom(id: string): string | null    // the session /clear emptied into this one, when it did so lately
  isDeleted(id: string): boolean            // the person took it off Home ("Remove from list")
  isReplaced(id: string): boolean           // a rewind's copy took its place
  cutByRestart(id: string): boolean         // a restart of the machine cut it short, recently
  runsAgain(id: string): void               // tell the restart keeper it runs again
  folderView(cwd: string): { browsable: boolean; outsideProjects: boolean }
  switchLink(id: string): { from?: string; to?: string }   // switched agents: where from and to
  blockedCount(id: string): number          // calls refused without the person, not yet dismissed
  heldView(id: string): { held?: unknown[] } // prompts held for it; {} when none
  agentJobOf(id: string): string | null     // its `claude agents` job, when it is one
  jobDied(id: string): { reason: string | null } | null  // a job Claude Code marked failed
  pendingApprovalIds(id: string): string[]  // its approvals waiting on the person, in the order they opened
  sessionEnded(id: string): void            // tell the approvals piece the session ended
  backgroundRunning(id: string): boolean    // agents or commands it started still run in the background
  launchedInBackground(id: string, toolUseId: string): boolean  // that call launched work in the background
  isLauncher(toolName: string): boolean     // a tool that starts agents or workflows
  maskSecrets(text: string): string         // keys and tokens out of a command
  turnOutput(parse: Parse): number          // tokens the main agent wrote this turn, by the transcript
  todoNow(events: Ev[]): TodoNow | null     // Claude's to-do list in short
  questionWords(text: string | null): string | null
  // ── The account
  noteBlocker(b: Blocker, o: { at: number; sessionId: string | null; providerId: string }): void
  noteHealthy(providerId: string, at: number, model: string): void
  noteLogin(at: number): void
  noteLimitNotice(n: LimitNotice, at: number): void
  stillBlocks(b: Blocked, providerId: string, at: number): boolean  // still true now (its reset not passed, the account not working again)
  // ── Logs
  dbg(area: string, event: string, fields?: Record<string, unknown>): void
  log(...parts: unknown[]): void
}

export type Records = {
  // Clients
  addClient(c: Client): () => void
  tapBroadcast(f: (msg: object) => void): void
  broadcast(msg: object): void
  clientCount(): number
  phoneCount(): number
  resyncClients(): void
  // Records
  transcriptPathFor(cwd: string, id: string): string
  getSession(id: string): Rec | undefined
  listSessionRecs(): Rec[]
  listSessions(): Session[]
  view(r: Rec): Session
  upsertSession(id: string, patch: Partial<Rec>): Rec
  quietly<T>(f: () => T): T
  resend(id: string): void
  removeRecord(id: string, replacedBy?: string): boolean
  setState(id: string, state: SessionState, activity?: string | null): void
  isLiveTerminal(id: string): boolean
  inForeignTerminal(r: Rec): boolean
  projectsFromSessions(): Map<string, { lastActivityAt: number; count: number }>
  anythingWorking(): boolean
  // The turn
  noteToolStart(id: string, toolUseId: string, at: number): void
  refreshTurn(r: Rec): void
  refreshTodo(r: Rec): void
  noteScreenTokens(id: string, tokens: number, seconds?: number | null): void
  noteThreadOutput(id: string, total: number, last: number): void
  // Model and effort
  sameModel(a: string | null | undefined, b: string | null | undefined): boolean
  modelFromTranscript(r: Rec, model: string | null): string | null
  noteStatusModel(id: string, model: unknown, at: number): void
  noteEffortSet(id: string, at?: number): void
  noteStatusEffort(id: string, level: unknown, at: number): void
  // What stops Claude
  applyAccount(r: Rec): void
  setBlocked(id: string, b: Blocked | null, at?: number): void
  reviewBlocked(): void
  blockSession(id: string, b: Blocker, at?: number): void
  sessionHealthy(id: string, at: number, model: string): void
  resumeWith(h: ResumeHooks): void
}
