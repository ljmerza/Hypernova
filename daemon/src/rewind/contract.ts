// Types only: what rewind reads, what its host does for it, and what it answers.

/** What rewind reads of a session the daemon knows. */
export type RewindSession = {
  id: string                 // Claude Code's session id
  cwd: string                // its folder
  transcriptPath: string     // its transcript file
  title: string
  providerId: string         // which provider it runs on ('anthropic' is the built-in one)
  model: string | null       // the model it last ran on, as the card shows it
  effort: string | null
  permissionMode: string
  createdAt: number
  costUsd: number | null
  pid: number | null         // its Claude Code process, when one is known to run it
  state: string              // 'starting' | 'working' | 'needs_you' | 'idle' | 'ended' | …
}

/** An attached file of a message, as the server's events hold it (today's names). */
export type RewindFile = { path: string; name: string; mime: string | null; size: number }

/** An attached file as clients see it (`Attachment`, Change 1's names), in this order. */
export type RewindDocument = { location: string; handle: string; mediaType: string | null; byteCount: number }

/** A person's message among the session's events. */
export type RewindEvent = { id: string; kind: string; text?: string; files?: RewindFile[] }

/** The daemon's own record of a session it started itself (passed to saveManaged as given). */
export type ManagedRecord = {
  id: string; cwd: string; providerId: string; model: string | null; permissionMode: string; createdAt: number
  title?: string
  engine?: 'term'            // present only when the session goes on in a shared terminal
  context?: string           // words carried over from a switch of agents
  effort?: string | null
}

/** The new session's record for the daemon's list (passed to addSession as given). */
export type NewSessionFields = {
  cwd: string; transcriptPath: string; origin: 'hypernova'; state: 'idle'; title: string; providerId: string
  model: string | null; effort: string | null; permissionMode: string; createdAt: number; lastActivityAt: number; costUsd: number | null
}

/** The SDK's forkSession, as rewind calls it. */
export type ForkSession = (
  sessionId: string,
  options: { dir: string; upToMessageId: string; title: string },
) => Promise<{ sessionId: string }>

export type RewindHost = {
  // ── reading
  /** The session's events as the daemon has read them, in order (person's messages are kind 'user'). */
  eventsOf(s: RewindSession): readonly RewindEvent[]
  /** The person's messages in a transcript's text, in order, each with the id Claude Code's own
   *  reading gives it (its entry's uuid) and its words. */
  messagesIn(transcript: string): { id: string; text: string }[]
  /** Whether two messages' words are the same message (compared as the daemon compares them). */
  sameWords(a: string, b: string): boolean
  /** Where Claude Code keeps the transcript of session [id] started in folder [cwd]. */
  transcriptPathFor(cwd: string, id: string): string
  // ── the copy
  /** The SDK's forkSession. Rejects with an error carrying a numeric `status` and a string `code`
   *  (409 'sdk_missing') while the SDK isn't installed. */
  loadFork(): Promise<ForkSession>
  /** The daemon's own record of a session it started, or null. */
  managedOf(id: string): { model: string | null; context?: string } | null
  /** Whether provider [id] is the built-in one, whose model names are Claude Code's. */
  isBuiltInProvider(id: string): boolean
  saveManaged(record: ManagedRecord): void
  /** Adds the new session to the daemon's list and reads its transcript. */
  addSession(id: string, fields: NewSessionFields): void
  /** The session [id] as clients see it (the answer's `chat`). */
  viewOf(id: string): unknown
  // ── what runs the original
  /** The id of the shared terminal the daemon holds for it, or null. */
  termOf(id: string): string | null
  /** The process id of the program running in held terminal [termId], or null. */
  terminalPid(termId: string): number | null
  /** Its background job's id when it runs as a job, or null (the host already knows whether jobs are on). */
  jobOf(id: string): string | null
  /** Whether the daemon runs it itself through the SDK. */
  runsItself(id: string): boolean
  /** Whether it is open in a terminal on the server that the daemon doesn't hold. */
  openElsewhere(id: string): boolean
  /** Ends the held terminal and waits for it: false when it didn't close. */
  endTerm(termId: string): Promise<boolean>
  /** Asks the job to stop: ok false, with what was said, when it didn't. */
  stopJob(job: string): Promise<{ ok: boolean; said: string }>
  /** Interrupts the turn of a session the daemon runs itself. */
  interrupt(id: string): Promise<void>
  // ── replacing it
  /** Where it was switched from (another agent's conversation), or null. */
  linkedFrom(id: string): string | null
  addLink(from: string, to: string): void
  /** Answers everything that waits on it (its open questions to the person). */
  answerAsks(id: string): void
  /** Ends what its background agents were doing. */
  endAgents(id: string): void
  /** Hides it for good: [to] replaces it on every list, [pid] the process that was stopped. */
  replace(id: string, to: string, pid: number | null): void
  // ── the rest
  /** The daemon's everyday log: one line made of the parts. */
  log(...parts: unknown[]): void
  /** The clock (default Date.now). */
  now?(): number
  /** How long the stop may take, in ms (default 20,000; tests may make it shorter). */
  stopLimitMs?: number
}

/** What rewind answers, in the protocol's names (Change 1), in this order. */
export type RewindResult = { chat: unknown; content: string; documents: RewindDocument[]; originalStays: string | null }

export type Rewinder = {
  /** Rewind [s] to just before its message [eventId]. [shared]: this server runs a phone's sessions in
   *  shared terminals, so the copy goes on in one once it gets a prompt. */
  rewindTo(s: RewindSession, eventId: string, shared: boolean): Promise<RewindResult>
}
