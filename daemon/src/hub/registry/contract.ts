// The fixed contract between this module and the rest of the server.

/** A session's state, in the wire's words (`error` has no row in the rename table: kept). */
export type ChatState = 'launching' | 'busy' | 'your_turn' | 'resting' | 'error' | 'over'

/** A job as `claude agents` lists it. */
export type AgentJob = {
  id: string
  sessionId: string
  cwd: string
  name?: string | null
  state?: string | null
  startedAt?: number | null
  pid?: number | null
}

/** The record, as far as this module reads it (the record keeper owns it; fields change under you).
 *  Its session fields carry the wire's names (the `Session` rows); `pid` is private and keeps its name. */
export type ChatRecord = {
  ref: string
  heading: string // "New session" until something names it
  workFolder: string
  startedIn: 'this_app' | 'tty'
  condition: ChatState
  busyWith: string | null
  recentTime: number
  roundLaunchTime?: number | null
  inquiry?: string | null
  tty: { ref: string } | null // a shared terminal the server holds shows it
  dialog: { permission: unknown | null } | null // a menu its terminal shows; permission: Claude Code's own permission dialog
  engine?: 'codex'
  pid: number | null
  [k: string]: unknown
}

export type JobSeen = { job: string; sessionId: string; state: string; reason: string | null; respawning: boolean }
export type JobDeath = { job: string; sessionId: string; reason: string | null; at: number }

/** What the person's "Remove from list" left, and what a rewind's replacement left. */
export type RemovalMark = { at: number; pid: number | null; open?: true }
export type ReplacedMark = { at: number; pid: number | null }

export type RegistryHost = {
  // ── Records (the record keeper)
  getSession(id: string): ChatRecord | undefined
  listSessionRecs(): ChatRecord[]
  /** Creates the record when not held (heading "New session", condition "resting"…), sets the patch's fields, sends phones the session when what they see changed; returns the record. */
  upsertSession(id: string, patch: Record<string, unknown>): ChatRecord
  /** Send phones the session now, changed or not. */
  resend(id: string): void
  /** Drop the record and tell phones ({t: "session.removed", id, replacedBy?}); false when none was held. */
  removeRecord(id: string, replacedBy?: string): boolean
  /** Open in a terminal the server doesn't hold (a live claude, no shared terminal, no job, not Codex, not SDK). */
  inForeignTerminal(r: ChatRecord): boolean
  // ── Transcripts
  ensureParsed(r: ChatRecord): void
  hasTranscript(r: ChatRecord): boolean
  carryClearedTitle(from: string, to: string): void
  // ── Approvals
  hasPending(id: string): boolean
  resolveSession(id: string, mainOnly: boolean, why: string): void
  forgetSessionAllowed(id: string): void
  carryAllowed(from: string, to: string): void
  // ── Agents and background commands
  backgroundRunning(id: string): boolean
  endSessionAgents(id: string): void
  noteProcess(id: string, startedAt: unknown): void
  // ── The rest of the server
  isSdk(id: string): boolean
  headlessRun(id: string, entrypoint: unknown): boolean // a headless run the server didn't start: it is never a session
  managed(id: string): object | undefined
  claudeAgentsOn(): boolean
  removalOf(id: string): RemovalMark | null
  setRemoval(id: string, pid: number | null, at: number, open: boolean): void
  clearRemoval(id: string): void
  replacedOf(id: string): ReplacedMark | null
  setReplaced(id: string, by: string, pid: number | null): void
  bringBack(id: string): void
  /** The process [pid] (started at [startedAt]) is the one the mark stopped, or older than the mark. */
  stoppedProcess(mark: { at: number; pid: number | null }, pid: unknown, startedAt: unknown): boolean
  fromBeforeBoot(startedAt: unknown): boolean
  noteOpen(ids: string[]): string[]
  runsAgain(id: string): void
  isHiddenCwd(cwd: string | null | undefined): boolean
  signedOut(): boolean
  jobEnd(job: string): { state: string; reason: string | null; respawning: boolean } | null
  seeJobs(jobs: JobSeen[]): JobDeath[]
  linkCleared(from: string, to: string): boolean
  moveHeld(from: string, to: string): void
  forgetBlocked(id: string): void
  outdatedClaude(runs: unknown, installed: string | null): { runs: string; installed: string } | undefined
  installedClaudeVersion(): string | null
  /**
   * How many of a job's pull requests wait for the person's review, by Claude Code's own rule: 0 when none do, or when
   * the job isn't in that section. [state] is the job's state file as read (an object); [status] the `status` of its
   * process's registry entry ("busy", "waiting", "idle"…), or null when it has no live process.
   */
  reviewOf(state: Record<string, unknown>, status: string | null): number
  claudeDir(): string
  transcriptPathFor(cwd: string, id: string): string
  trimText(s: string | null | undefined, max: number): string | null
  processAlive(pid: number): boolean
  broadcast(msg: object): void
  dbg(area: string, event: string, fields?: Record<string, unknown>): void
  log(...parts: unknown[]): void
}

export type Registry = {
  pollRegistry(): void
  applyAgentList(list: AgentJob[]): void
  agentJobOf(id: string): string | null
  sessionOfAgentJob(job: string): string | null
  agentJobState(job: string): { state: string | null; sessionId: string | null } | null
  noteAgentJob(id: string, job: string): void
  agentStopped(id: string): boolean
  jobDied(id: string): { reason: string | null } | null
  forgetSession(id: string): void
  removeFromHome(id: string, pid: number | null, open?: boolean): void
  replaceSession(id: string, by: string, pid: number | null): void
  markRestarting(id: string, pid: number | null, ms: number): void
  clearRestarting(id: string): void
  isRestarting(id: string, now?: number): boolean
  mainStopped(id: string): void
  mainActive(id: string, at?: number): void
  mainEnded(id: string): void
  mainIsIdle(id: string): boolean
}
