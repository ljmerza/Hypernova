// Types only: the shapes the server's side of the holders exchanges with the server.
import type { KeeperMeta, KeeperState, TtyApp } from '../../termkeep/wire.ts'

export type { KeeperMeta, KeeperState, TtyApp as TerminalApp }

/** A session's terminal, under the wire's `Session.term` names (`ref`, `computerCols`, `handsetCols`, `unqueue`). */
export type SessionTerm = { ref: string; computerCols: number; handsetCols: number; unqueue?: true }

/** The server's live record of a session, as far as this module reads it (the wire's `Session` names). */
export type SessionRec = {
  ref: string
  tty: SessionTerm | null
  canSkipAsking?: boolean
  [k: string]: unknown
}

export type HoldersHost = {
  /** Claude Code's own folder (its session registry is `<claudeDir>/sessions/<pid>.json`). */
  claudeDir(): string
  /** The user's home folder. */
  homeDir(): string
  /** Claude Code's program, or null when it isn't installed. */
  findClaude(): string | null
  /** What the server's messages call this computer: "server" or "Mac". */
  machineWord(): string
  /** The terminal app the person uses, as a setting (null when unknown), and saving a new one. */
  terminalApp(): string | null
  setTerminalApp(app: string): void
  /** A time from before the machine last booted (so a pid in a meta file from then is someone else's now). */
  fromBeforeBoot(epochMs: number): boolean
  /** A folder whose sessions nobody should see (the server's own probes). */
  isHidden(cwd: string): boolean
  /** The environment the default provider gives Claude Code (added to a sign-in's environment). */
  defaultProviderEnv(): Record<string, string>
  /** Loads the pseudo-terminal library (node-pty); rejects when it can't. */
  loadPty(): Promise<unknown>

  /** Sessions. */
  getSession(id: string): SessionRec | undefined
  listSessions(): SessionRec[]
  /** Creates the session when it isn't known; changes only the fields given. */
  upsertSession(id: string, patch: Record<string, unknown>): SessionRec
  /** The session runs through the server's own SDK runner (not in a terminal). */
  isSdk(id: string): boolean
  /** `/clear` (or `/resume`) in a terminal moved it from session [from] to [to]: true when the server takes that as one conversation going on. */
  linkCleared(from: string, to: string): boolean
  /** What waited for [from] (prompts held for later) moves to [to]. */
  moveHeld(from: string, to: string): void
  /** The card keeps [from]'s title on [to] until [to] has one of its own. */
  carryClearedTitle(from: string, to: string): void

  /** Codex. */
  codexBinary(): string | null
  codexSocket(): string | null
  /** Resolves once the server's connection to Codex is up (rejects when it can't be). */
  codexReady(): Promise<void>
  /** A Codex conversation the server knows: its folder and whether Codex has written it down yet. */
  codexThread(id: string): { cwd: string; started: boolean } | null
  /** An error the server's routes answer with: HTTP [status], [code], [message]. */
  codexError(status: number, code: string, message: string): Error

  /** The server's log: one line, the parts joined by spaces (an Error as its stack). */
  log(...parts: unknown[]): void
  /** The debug log, while it's on: a started program's record; call the result with its exit code when it ends. Null while the debug log is off. */
  debugProc(file: string, args: readonly string[], fields: Record<string, unknown>): ((exit: number | null) => void) | null
  /** The debug log: a holder ended that wasn't noted with debugProc. */
  debugExit(termId: string, exit: number | null): void
}

export type KeysSent = {
  ok: boolean
  reason?: 'not_started' | 'no_input' | 'busy_input' | 'not_seen' | 'not_sent' | 'unavailable' | 'unreachable' | 'menu_gone' | 'menu_moved'
  text?: string                 // busy_input: what's already in the box
  mode?: string | null          // a mode switch: the mode shown now
  queued?: boolean              // a prompt Claude Code queued rather than started a turn with
}

export type HolderInfo = {
  meta: KeeperMeta              // as last read from its meta file
  state: KeeperState | null     // as last said on the control connection; null before its first hello
  caps: string[]                // from its hello; [] when it sent none
  connected: boolean            // the control connection is open
}

export type LoginMethod = 'subscription' | 'console'

/** What a phone's terminal page looks like to this module (a `ws` WebSocket fits it). */
export type PhoneSocket = {
  readonly OPEN: number
  readonly readyState: number
  readonly bufferedAmount: number
  send(data: string | Buffer, opts?: { binary?: boolean }): void
  close(code?: number, reason?: string): void
  on(event: 'message', f: (data: Buffer | ArrayBuffer | Buffer[], isBinary: boolean) => void): unknown
  on(event: 'close' | 'error', f: (...a: any[]) => void): unknown
}

export type CodexFollower = { follow(sessionId: string, cwd: string, origin: 'terminal' | 'hypernova'): Promise<boolean> }

export type Origin = 'terminal' | 'hypernova'

export type StartHolderOptions = {
  file: string
  cwd: string
  args: string[]
  env: Record<string, string>
  cols: number
  rows: number
  origin: Origin
  sessionId: string | null
  autoTrust: boolean
}

export type StartTermSessionOptions = {
  sessionId: string
  cwd: string
  args: string[]
  env?: Record<string, string>
  origin: Origin
}

export type StartCodexTermOptions = {
  sessionId: string | null
  cwd: string
  args: string[]
  origin: Origin
  autoTrust: boolean
  env?: Record<string, string>
}

export type RegistryEntry = { sessionId?: string; status?: string; name?: string; [k: string]: unknown }

export type Holders = {
  // Finding holders
  scan(): void
  ensure(id: string): void
  waitFor(id: string, ms?: number): Promise<boolean>
  has(id: string): boolean
  ids(): string[]
  info(id: string): HolderInfo | null
  title(id: string): string
  alive(id: string, pid: number | null): boolean
  onExit(id: string, f: (code: number | null, text: string | null) => void): void

  // Sessions and linking
  sessionOf(id: string): string | null
  link(): void
  useCodexFollower(f: CodexFollower): void
  termOf(sessionId: string): string | null
  childPid(id: string): number | null
  bypassAllowed(args: string[] | undefined): boolean
  registry(pid: number | null | undefined): RegistryEntry | null

  // Talking to a holder
  screen(id: string): Promise<string | null>
  termScreen(id: string): Promise<{ text: string; cols: number } | null>
  request(id: string, msg: Record<string, unknown>): Promise<KeysSent>
  pressKeys(id: string, data: string): boolean
  endTerm(id: string): boolean
  moveTerm(from: string, to: string | null, text?: string): boolean
  stopTerm(id: string, pid: number | null): void
  endTermAndWait(id: string, ms?: number): Promise<boolean>

  // Starting holders
  startHolder(o: StartHolderOptions): { id: string; pid: number | null }
  startTermSession(o: StartTermSessionOptions): string
  startLoginTerm(method: LoginMethod): { termId: string; pid: number | null }
  endLoginTerms(): void
  startCodexTerm(o: StartCodexTermOptions): string
  openCodexTerminal(sessionId: string): Promise<string>
  sharedTerminalsAvailable(): Promise<boolean>

  // Phones
  terminalTicket(termId: string, device: string | null): string
  redeemTicket(ticket: string): { term: string; device: string | null } | null
  relayPhone(termId: string, ws: PhoneSocket, cols: number, rows: number): void
  isScroll(data: unknown): boolean
  /**
   * Makes the agent of a `claude attach` holder draw for [size] (default: the holder's size from its
   * state; 100 by 34 when it has none). True once done; false when it couldn't be or didn't apply.
   */
  redrawFor(termId: string, size?: { cols: number; rows: number }): Promise<boolean>
}
