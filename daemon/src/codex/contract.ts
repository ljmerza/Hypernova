// Types only: the host interfaces and the shapes shared by the modules.

export type ChatState = 'starting' | 'working' | 'idle' | 'ended' | 'needs_you' | 'error'
export type ChatEvent = { id: string; kind: string; ts: number; [k: string]: any }
export type Parsed = { events: ChatEvent[]; byId: Map<string, ChatEvent> }
export type ChatRecord = { id: string; state: ChatState; title: string; cwd: string; queued: number; term?: unknown; model: string | null; [k: string]: any }
export type Returned = { reason: 'dropped'; prompts: { text: string; clientId: string | null }[] }
export type QueueItem = { id: string; content: string; at: number; clientId: string | null }
export type Card = { sessionId: string; canAlways: false; questions: any[] | null; plan: null; reason: string | null; kind: 'tool' | 'question'; toolName: string; summary: string; input: Record<string, unknown> }
export type OwnerAnswer = { decision: 'allow' | 'deny' | 'always' | 'session' | 'timeout' | 'terminal'; answers?: Record<string, string> }
export type LedgerFacet = { noteCodexTurn(t: any): void; noteCodexUsage(u: any): void; noteCodexBaseline(b: any): void }
export type SplitPrompt = { text: string; files: { name: string; path: string; mime?: string | null }[] }

export type CodexHost = {
  stateDir: string; homeDir: string; appVersion: string; platform: string
  // files
  readJsonFile<T>(path: string, fallback: T): T
  writeJsonFile(path: string, value: unknown): void
  // text
  clip(text: string | null | undefined, max: number): string | null
  keepTail(text: string): string
  maskSecrets(text: string): string
  splitPrompt(text: string): SplitPrompt
  joinFiles(text: string, filePaths: string[]): string
  // the chat
  toolRow(id: string, name: string, input: Record<string, unknown>, ts: number): ChatEvent
  userRow(id: string, ts: number, prompt: string): ChatEvent
  toolLine(name: string, input: Record<string, unknown>): string
  titleOfPrompt(prompt: string): string
  queueRows(items: QueueItem[]): unknown[]
  unsentOf(items: QueueItem[]): Returned['prompts']
  // sessions
  session(id: string): ChatRecord | undefined
  updateSession(id: string, patch: Record<string, unknown>): ChatRecord
  setState(id: string, state: ChatState, activity?: string | null): void
  chatOf(id: string): Parsed
  putEvent(id: string, ev: ChatEvent): void
  resendEvent(id: string, evId: string): void
  setHistory(id: string, events: ChatEvent[]): void
  addNotice(id: string, text: string, tone: 'info' | 'warn' | 'error'): void
  noteOutputTokens(id: string, total: number, last: number): void
  forgetSession(id: string): void
  takeOffHome(id: string): void
  bringBackOntoHome(id: string): void
  isOffHome(id: string): boolean
  broadcast(message: object): void
  // approvals
  askOwner(card: Card, toolUseId: string | null, signal: AbortSignal): Promise<OwnerAnswer>
  settleAsksOf(id: string): void
  // settings
  isCodexOn(): boolean
  setCodexOn(on: boolean): void
  startMode(): string
  // the ledger
  activity: LedgerFacet
  // platform
  packageManagerDirs(home: string): string[]
  underWsl(): boolean
  onWindowsDrive(path: string): boolean
  loginShell(): string
  // logging
  log(...parts: unknown[]): void
  trace(area: string, event: string, fields?: object): void
  describeExit(error: unknown): unknown
  describeArgs(args: string[]): { sub: string; flags: string[] }
}

/** The helpers the pure timeline functions take from the host. */
export type TimelineHelpers = Pick<CodexHost, 'toolRow' | 'userRow' | 'joinFiles' | 'maskSecrets' | 'keepTail'>
/** The helpers the approval cards take from the host. */
export type AskHelpers = Pick<CodexHost, 'maskSecrets' | 'toolLine'>

export type Origin = 'hypernova' | 'terminal'

/** One entry of codex-threads.json. Unknown fields are kept as they are. */
export type ThreadRecord = {
  id: string; cwd: string; title: string; model: string | null; effort: string | null
  mode: string; chosen?: boolean; createdAt: number; lastActivityAt: number
  origin: Origin | string; started: boolean
  [k: string]: unknown
}

export type StartOpts = { cwd: string; prompt?: string; clientId?: string; model?: string | null; effort?: string | null; mode?: string; title?: string; context?: string }

// Kept inside the piece (and handed to tokens.ts) with today's names.
export type Bucket = { pct: number; resetsAt: number }
export type Allowance = { fiveHour: Bucket | null; sevenDay: Bucket | null; limited: boolean; observedAt: number | null }
export type IdentityNow = { signedIn: boolean; type: string | null; planType: string | null }

// What clients see (Change 2 names).
export type StateWindow = { percentUsed: number; refillTime: number }
export type StateUsage = { shortWindow: StateWindow | null; weeklyWindow: StateWindow | null; capped: boolean; seenTime: number | null }
export type StateAccount = { loggedIn: boolean; variety: string | null; tier: string | null }

export type CodexView = {
  present: boolean; isOn: boolean; linked: boolean; release: string | null; lower: string
  location: string | null; issue: string | null
  identity: StateAccount | null
  allowance: StateUsage | null
  startMode: string
}

export type ModelRow = { setTo: string; handle: string; about: string | null; thinkingLevels: string[]; usualEffort: string | null; isUsual: boolean }

export type Hunk = { oldStart: number; oldLines: number; newStart: number; newLines: number; lines: string[] }
export type Patch = { path: string; added: number; removed: number; hunks: Hunk[] }

export type InstallCheck = { path: string | null; version: string | null; ok: boolean }

export type SwitchHost = {
  session(id: string): { id: string; state: string; cwd: string; title: string; queued: number } | undefined
  chatEvents(id: string): ChatEvent[]
  updateSession(id: string, patch: object): void
  sessionsView(): { id: string; term?: { id?: string; mac: number; phone: number } | null }[]
  hasWaitingAsk(id: string): boolean
  runsInForeignTerminal(id: string): boolean
  terminalOf(id: string): string | null
  projectName(cwd: string): string
  startClaude(o: { cwd: string; title: string; model: string | null; permissionMode: string; context?: string }): Promise<string>
  openCodexTerminal(sessionId: string): Promise<string>
  terminalJustStarted(sessionId: string): string | null
  waitForTerminal(terminalId: string): Promise<boolean>
  moveTerminal(terminalId: string, to: string | null, note?: string): void
  stopTerminal(terminalId: string): void
  links: { linkOf(id: string): { from: string | null; to: string | null }; addLink(from: string, to: string): void; chainBefore(id: string): string[] }
  codex: { knows(id: string): boolean; loadHistory(id: string): Promise<void>; usable(): boolean; isOfferedMode(m: unknown): boolean; startConversation(o: StartOpts): Promise<string>; stopFollowing(id: string): void }
}
