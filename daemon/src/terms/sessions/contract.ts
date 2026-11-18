// Types only: the shapes the session-level module exchanges with the server.
import type { Holders, Typed, HolderInfo, RegistryEntry } from '../holders/contract.ts'

export type { Holders, Typed, HolderInfo, RegistryEntry }

export type MenuOption = { label: string; detail: string | null; current: boolean; checked?: boolean }
export type Permission = { tool: string | null; command: string | null; question: string; why: unknown | null }
/** A menu or dialog read off a screen (the host's readMenu), as the phone receives it on the session. */
export type Menu = {
  id: string                    // the same menu keeps its id; a tick on a checklist doesn't change it
  title: string | null
  body: string[]
  options: MenuOption[]
  cursor: number                // the option Enter picks now
  more: boolean                 // the list scrolls past what the screen shows
  cancel: boolean
  alt: { enter: string; key: string; label: string } | null   // the footer's second way to pick, by key
  permission: Permission | null // Claude Code's own permission dialog
  steps: { labels: string[]; answered: boolean[] } | null      // a question form's tabs
  submit: number | null         // a checklist's submit item; null on any other menu
  shownAt?: number              // when this showing came up on the session
}

/** The server's live record of a session, as far as this module reads it. Fields change under you. */
export type LiveSession = {
  id: string
  cwd: string
  state: 'starting' | 'idle' | 'working' | 'needs_you' | 'error' | 'ended' | string
  origin: 'terminal' | 'hypernova'
  term: { id: string; mac: number; phone: number; unqueue?: true } | null
  pid: number | null            // its Claude Code process (registry), when known
  menu: Menu | null
  loginScreen?: boolean
  providerId: string
  permissionMode: string
  title: string
  effort?: string | null
  createdAt: number
  transcriptPath: string        // its transcript file; missing until Claude Code has written a first message
  [k: string]: unknown
}

/** A session the server started itself, as it keeps it on disk. */
export type Managed = {
  id: string; cwd: string; providerId: string; model: string | null; permissionMode: string; createdAt: number
  title?: string; engine?: 'term' | 'sdk'; effort?: string; context?: string; providerAt?: number; providerFrom?: string
  [k: string]: unknown
}
export type Provider = { id: string; builtIn: boolean; [k: string]: unknown }

export type SessionsHost = {
  /** The holders (the given piece), opened by the server. */
  holders: Holders

  /** Sessions. upsertSession creates the session when it isn't known, changes only the fields given, and updates the record object in place. */
  getSession(id: string): LiveSession | undefined
  listSessions(): LiveSession[]
  upsertSession(id: string, patch: Record<string, unknown>): LiveSession
  /** Reads its transcript if it hasn't been yet. */
  ensureParsed(s: LiveSession): void
  /** How many approvals are open for it on the phone (an approval card answers the same dialog). */
  pendingApprovals(s: LiveSession): number
  /** A Codex session (its terminal draws its own dialogs; this module leaves it alone). */
  isCodex(s: LiveSession): boolean

  /** `claude agents` jobs. */
  agentJobOf(sessionId: string): string | null
  sessionOfAgentJob(job: string): string | null
  agentJobState(job: string): { state: string | null; sessionId: string | null } | null
  noteAgentJob(sessionId: string, job: string): void
  /** settings.claudeAgents: sessions live in `claude agents`. */
  claudeAgentsOn(): boolean

  /** What the server is told while typing a phone's prompt (the queue entry Claude Code logs for it claims it by clientId). */
  notePaste(termId: string, clientId: string, text: string): void
  forgetPaste(termId: string, clientId: string, afterMs: number): void
  keepTyped(termId: string, clientId: string, ms: number): void
  /** A typed text's command, if it is one: null for a plain prompt; `kind: "bash"` for a `!` shell line. */
  typedCommand(text: string): { kind: string } | null
  /** A session's title from its first prompt (null when it has none). */
  promptTitle(prompt: string): string | null

  /** What a look at a terminal found. */
  readMenu(lines: string[]): Menu | null
  noteScreenTokens(sessionId: string, tokens: number, seconds: number | null): void
  noteDialogOnScreen(sessionId: string, dialog: { command: string | null } | null): void
  noteTermDialog(sessionId: string, dialog: boolean, card: boolean): void
  /** The server's reading of why a Bash dialog asked, from the rules in effect for that session (null when it can't say). */
  whyOfCommand(s: LiveSession, command: string): unknown | null
  /** The server's one masking rule: [text] with anything that looks like a key, token or password replaced. Text with none comes back unchanged. */
  maskText(text: string): string
  /** Claude Code's "trial has ended" dialog title; the session's provider is the subscription; the plan is over. */
  trialEnded(title: string | null): boolean
  isSubscription(providerId: string): boolean
  noteTrialEnded(at: number, sessionId: string): void

  /** Starting sessions. */
  findClaude(): string | null
  /** Runs Claude Code with [args] in [cwd], 30 s at most, never through a shell; resolves with its standard output, a newline, then its standard error, whether it succeeded or not. */
  runClaude(file: string, args: string[], cwd: string): Promise<string>
  getManaged(id: string): Managed | undefined
  saveManaged(m: Managed): void
  /** The provider [id] names (the default one when undefined); throws the server's 404 error when it was deleted. */
  useProvider(id: string | undefined): Provider
  providerEnv(p: Provider): Record<string, string>
  isClaudeEffort(e: unknown): e is string
  /** It's an ordinary session again, if the person had taken it off the list. */
  undelete(id: string): void

  /** The server's log: one line, the parts joined by spaces (an Error as its stack). */
  log(...parts: unknown[]): void
}

export type MenuPick = { choice?: number; alt?: boolean; cancel?: boolean; move?: -1 | 1; step?: number }

export type CreateAgentsOptions = {
  cwd: string
  model?: string | null
  permissionMode?: string
  effort?: string | null
  prompt?: string
  resume?: string
  name?: string
  extraArgs?: string[]
}

export type CreateSharedOptions = {
  cwd: string
  providerId?: string
  model?: string | null
  permissionMode?: string
  effort?: string | null
  prompt?: string
  forkFrom?: string
  resume?: string
  title?: string
  context?: string
  extraArgs?: string[]
}

export type Sessions = {
  // Typing
  typeInto(termId: string, text: string, replace?: boolean, clientId?: string): Promise<Typed>
  unqueue(termId: string): Promise<Typed>
  switchTermMode(termId: string, mode: string): Promise<Typed>
  drawnForTyping(termId: string): Promise<void>

  // Watching menus
  watchMenus(): Promise<void>
  menusQuiet: Set<string>

  // Answering a menu
  answerMenu(termId: string, menuId: string, pick: MenuPick): Promise<Typed>

  // claude agents jobs
  attachDrifted(termId: string, sessionId: string): boolean
  attachAgentsTerm(sessionId: string, cwd: string, job: string, ms?: number): Promise<string | null>
  watchHandedBack(sessionId: string): Promise<void>
  attachWaitingJobs(): void
  createAgentsSession(o: CreateAgentsOptions): Promise<string>

  // A session in a new shared terminal
  createSharedSession(o: CreateSharedOptions): string
  startedTerm(sessionId: string): string | null
}
