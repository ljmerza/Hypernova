// The contract of the records piece: types only. Phones parse the wire shapes by these names.

export type ChatState = 'launching' | 'busy' | 'your_turn' | 'resting' | 'broke' | 'over'
/** The tool call a turn is on. */
export type TurnStep = { function: string; invocation: string | null; launchTime: number; inFlight: number }
/** What a phone's working panel says of the turn under way. */
export type TurnNow = { waitedMs: number; waitingSince: number | null; units: number | null; currentTool: TurnStep | null }
/** The shared terminal a session runs in, and how many have it open on the server and on phones. */
export type TtyView = { ref: string; computerCols: number; handsetCols: number; unqueue?: true }
export type Permission = { function: string | null; invocation: string | null; inquiry: string; because: unknown }
/** A menu or dialog a session's terminal shows (read elsewhere). This module reads only `permission`. */
export type Dialog = { ref: string; permission: Permission | null; [k: string]: unknown }
/** Why Claude can't reply, as a session carries it (`heldUp`). */
export type HoldUp = { cause: string; content: string; refillTime: number | null; wakeTime: number | null; pickUp?: unknown }
/** An API error read into what it does (owned by the host; not sent as it is, so it keeps its names). This module reads kind, text and resetsAt. */
export type Obstacle = { kind: string | null; text: string; resetsAt: number | null; [k: string]: unknown }
export type CapAlert = { kind: string; [k: string]: unknown }
export type UpcomingPrompt = { ref: string; content: string; documents?: unknown[]; moment: number; sendRef: string | null }
export type TodoNow = { ongoing: string | null; finishedCount: number; count: number }
/** One of the session's events (owned by the transcript reader), in the reader's own names (Change 4: not the wire's). */
export type Post = { id: string; kind: string; ts: number; [k: string]: unknown }
/** What the transcript reader tells the account, in the order it read them. */
export type IdentityNote =
  | { kind: 'blocker'; at: number; blocker: Obstacle }
  | { kind: 'healthy'; at: number; model: string }
  | { kind: 'login'; at: number }
  | { kind: 'notice'; at: number; notice: CapAlert }
/** The parsed transcript a record carries (owned by the transcript reader). This module reads only these fields, and empties `account`. */
export type Parse = {
  events: Post[]
  turnAt: number              // when the transcript shows the current turn starting (0: none)
  modelAt: number             // when the transcript last named the model
  account: IdentityNote[]      // notes not yet taken: applyAccount takes them all
  blocker: { id: string; at: number; blocked: HoldUp } | null   // what stops Claude now, as the transcript shows it
  [k: string]: unknown
}

/** A session as phones receive it (the wire's `chat`). */
export type Chat = {
  ref: string
  heading: string
  workFolder: string
  workspaceName: string
  startedIn: 'this_app' | 'tty'
  condition: ChatState
  backendRef: string
  llm: string | null
  depth: string | null
  askMode: string
  canSkipAsking: boolean
  madeTime: number
  recentTime: number
  roundLaunchTime: number | null
  round?: TurnNow
  latestWords: string | null
  busyWith: string | null
  todo: TodoNow | null
  openPermitRefs: string[]
  inquiryWords?: string
  pausedAway: boolean
  contextUsedPercent: number | null
  dollars: number | null
  upcoming: UpcomingPrompt[]
  waitingCount: number
  tty: TtyView | null
  dialog: Dialog | null
  loginScreen?: boolean
  busyWorkerCount: number
  shellsRunning?: number
  monitorsRunning?: number
  heldUp: HoldUp | null
  closedBy: 'computer_restart' | null
  canOpenFolder: boolean
  beyondWorkspaces: boolean
  engine?: 'codex'
  movedFrom?: string
  movedTo?: string
  runsAsJob?: string
  engineBusy?: boolean
  engineOutdated?: { tally: string; present: string }
  died?: { cause: string | null }
  blockedCalls: number
  inquiry?: string | null
  parked?: unknown[]
  upcomingEdit?: true
  removeLeavesOpen?: true
  /** The agent's own working word for the turn under way, without a trailing ellipsis (Change 2). */
  verb?: string
  /** How many pull requests wait for the person's review: a whole number, 1 or more; absent otherwise (Change 6). */
  reviewPrCount?: number
}

/**
 * The record: what the module stores of a session. The fields of Session that a record holds
 * (every one except those "made at view time" in the table under view()), plus the private ones
 * below. Other pieces read and change any of these through upsertSession, and read them on the
 * record object directly; the record object for a session stays the same object for as long as it
 * is held. You may keep more private state inside the record or beside it.
 * Change 3: the session fields carry the wire's names; the private ones keep theirs.
 */
export type ChatRecord = Omit<Chat, 'closedBy' | 'canOpenFolder' | 'beyondWorkspaces' | 'movedFrom' | 'movedTo' | 'runsAsJob' | 'engineBusy' | 'died' | 'blockedCalls' | 'roundLaunchTime' | 'verb'> & {
  roundLaunchTime?: number | null
  verb?: string | null        // the working word; a patch's null takes it off (Change 2)
  transcriptPath: string      // private: where its transcript is
  parse: Parse | null         // private: its transcript as read so far (null until it is read)
  pid: number | null          // private: its Claude Code process
}

/** A connected client's feed. phone: a paired phone's (not the server's own admin feed). resync: sends it a whole fresh picture. */
export type Subscriber = { send(s: string): void; phone?: boolean; resync?(): void }
/** The server's own saved record of a session it started (sessions.json on disk): it keeps its names (Change 3). */
export type Managed = { id: string; cwd: string; providerId: string; model: string | null; permissionMode: string; createdAt: number; title?: string; engine?: 'term' | 'sdk'; effort?: string; [k: string]: unknown }

/** What carrying on after a limit (another piece) hears, and what it adds to a session's `blocked`. */
export type CarryOnHooks = {
  blocked(id: string, b: HoldUp | null, at: number): void
  replied(id: string, at: number): void
  noticed(id: string, n: CapAlert, at: number): void
  view(s: Chat): HoldUp | null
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
  todoNow(events: Post[]): TodoNow | null     // Claude's to-do list in short
  questionWords(text: string | null): string | null
  // ── The account
  noteBlocker(b: Obstacle, o: { at: number; sessionId: string | null; providerId: string }): void
  noteHealthy(providerId: string, at: number, model: string): void
  noteLogin(at: number): void
  noteLimitNotice(n: CapAlert, at: number): void
  stillBlocks(b: HoldUp, providerId: string, at: number): boolean  // still true now (its reset not passed, the account not working again)
  // ── Logs
  dbg(area: string, event: string, fields?: Record<string, unknown>): void
  log(...parts: unknown[]): void
}

export type Records = {
  // Clients
  addClient(c: Subscriber): () => void
  tapBroadcast(f: (msg: object) => void): void
  broadcast(msg: object): void
  clientCount(): number
  phoneCount(): number
  resyncClients(): void
  // Records
  transcriptPathFor(cwd: string, id: string): string
  getSession(id: string): ChatRecord | undefined
  listSessionRecs(): ChatRecord[]
  listSessions(): Chat[]
  view(r: ChatRecord): Chat
  upsertSession(id: string, patch: Partial<ChatRecord>): ChatRecord
  quietly<T>(f: () => T): T
  resend(id: string): void
  removeRecord(id: string, replacedBy?: string): boolean
  setState(id: string, state: ChatState, activity?: string | null): void
  isLiveTerminal(id: string): boolean
  inForeignTerminal(r: ChatRecord): boolean
  projectsFromSessions(): Map<string, { lastActivityAt: number; count: number }>
  anythingWorking(): boolean
  // The turn
  noteToolStart(id: string, toolUseId: string, at: number): void
  refreshTurn(r: ChatRecord): void
  refreshTodo(r: ChatRecord): void
  noteScreenTokens(id: string, tokens: number, seconds?: number | null): void
  noteThreadOutput(id: string, total: number, last: number): void
  // Model and effort
  sameModel(a: string | null | undefined, b: string | null | undefined): boolean
  modelFromTranscript(r: ChatRecord, model: string | null): string | null
  noteStatusModel(id: string, model: unknown, at: number): void
  noteEffortSet(id: string, at?: number): void
  noteStatusEffort(id: string, level: unknown, at: number): void
  // What stops Claude
  applyAccount(r: ChatRecord): void
  setBlocked(id: string, b: HoldUp | null, at?: number): void
  reviewBlocked(): void
  blockSession(id: string, b: Obstacle, at?: number): void
  sessionHealthy(id: string, at: number, model: string): void
  resumeWith(h: CarryOnHooks): void
}
