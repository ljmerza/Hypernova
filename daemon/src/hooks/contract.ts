// Types only: the hosts and the shapes the hooks code works with.

import type { ErrorReading } from '../blockers/types.ts'

export type ToolCallState = { summary: string }              // what a tool row says about this call
export type ApprovalKind = 'tool' | 'question' | 'plan'

/** One waiting ask, as the host hands it to the clients. */
export type Ask = {
  sessionId: string
  kind: ApprovalKind
  toolName: string
  summary: string
  input: Record<string, unknown>           // the tool's whole input, unaltered, however long
  reason: null
  canAlways: boolean
  alwaysRules: string[]                    // what host.rulesInSuggestions returned
  alwaysScope: unknown                     // what host.scopeOfSuggestions returned
  why: unknown | null
  questions: unknown | null
  plan: string | null
  agentId: string | null
  agentLabel: string | null
}

export type ApprovalAnswer = {
  decision: 'allow' | 'deny' | 'always' | 'session' | 'terminal' | 'timeout' | string
  message?: string | null                  // words sent with a deny
  answers?: unknown                        // a question's answers
  always?: unknown                         // the person's choice of rule and place, opaque here
}

export type SessionInfo = {                // read fresh from host.findSession each time you need it
  state: string
  cwd: string
  transcriptPath: string | null
  permissionMode: string | null
  providerId: string
}

export type HookHost = {
  log(...parts: unknown[]): void
  trace(fields: { hook: unknown; session: string | undefined; tool: unknown }): void

  // Sessions
  ignoredSession(id: string, hook?: unknown): boolean   // hook: the event's hook_event_name as it came
  findSession(id: string): SessionInfo | null
  changeSession(id: string, fields: Record<string, unknown>): void
  loadSession(id: string): void
  readFinalLines(id: string): void
  setSessionState(id: string, state: 'idle' | 'working' | 'ended', words?: string): void
  restartingNow(id: string): boolean
  blockAndKeep(id: string, reading: ErrorReading, at: number): void

  // The main agent's turn
  mainBusy(id: string): void
  mainEndedTurn(id: string): void
  mainGone(id: string): void
  endBackground(id: string): void
  turnEnded(id: string, backgroundTasks: unknown): void
  clearedNote(id: string): void
  turnInterrupted(sessionId: string, source: string | null): void   // the main agent's turn was stopped; source as Claude Code said it

  // Tools
  startToolRow(id: string, toolUseId: string, tool: string, input: Record<string, unknown>): ToolCallState
  toolIsRunning(id: string): boolean
  finishToolRow(id: string, toolUseId: string, failed: boolean, errorText: string, response: unknown): void
  resolveAsksForTool(toolUseId: string): void
  toolWords(tool: string, input: Record<string, unknown>): string
  isLaunchTool(name: string): boolean
  launched(id: string, toolUseId: string, response: unknown): void

  // Attachments
  isAttachmentRead(tool: unknown, input: unknown): boolean
  attachmentInput(id: string, input: unknown): Record<string, unknown> | null

  // Subagents
  agentActivity(id: string, agentId: string, agentType: unknown, tool: string, summary: string): void
  agentToolDone(id: string, agentId: string): void
  agentEnded(id: string, agentId: string, lastMessage: unknown, backgroundTasks: unknown): void
  agentName(id: string, agentId: string): string | null
  settleHandedBack(id: string, match: (ask: { agentId: string | null }) => boolean): void

  // Asks held elsewhere
  settleAsks(id: string, mainAgentOnly?: boolean): void
  forgetAllowedTools(id: string): void

  // Refused calls
  noteRefused(id: string, r: { tool: string; input: unknown; reason: 'auto_mode'; why: string | null; toolUseId: string | null }): void

  // Asking
  anyPairedDevice(): boolean
  askClients(ask: Ask, toolUseId: string | null, signal: AbortSignal): Promise<ApprovalAnswer>
  handBackWatch(id: string): void
  rulesInSuggestions(suggestions: unknown): string[]
  scopeOfSuggestions(suggestions: unknown): unknown
  alwaysPermissionUpdates(suggestions: unknown, choice: unknown): unknown[]
  sessionUpdates(tool: string): unknown[]
  whyAsked(id: string, tool: string, input: Record<string, unknown>, suggestions: unknown): unknown | null

  // Account
  isBuiltInProvider(providerId: string): boolean
}

export type HookEvents = {
  handle(event: unknown, dropped: (f: () => void) => void): Promise<object>
}

export type IntegrationStatus = {
  hooks: { installed: boolean }
  statusLine: { installed: boolean; supported: boolean }
  shell: { installed: boolean; supported: boolean }
}

export type IntegrationHost = {
  settingsFile: string
  loopbackHookPrefix: string
  hookSecret: string
  supportDir: string
  home: string
  onMac: boolean
  shellKind: 'bash' | 'zsh' | null
  rcPath: string
  rcName: string
  hnPath: string
  macPathLine: string
  codexOn(): boolean
  claudeFound(): boolean
  devCopy: boolean
  interruptKnown(): boolean | null   // the installed Claude Code knows the Interrupt event: true; it doesn't: false; can't tell: null
  log(...parts: unknown[]): void
  readJsonOr<T>(path: string, fallback: T): T
  writeJsonAtomic(path: string, value: unknown, mode: number): void
  writeTextAtomic(path: string, text: string, mode: number): void
}

export type Integration = {
  status(): IntegrationStatus
  install(): IntegrationStatus
  uninstall(): IntegrationStatus
  addMissingHooks(): boolean
  healStaleSecret(): boolean
  atStart(): void
  syncInterrupt(): boolean
  refreshShellBlock(): void
  codexTurnedOn(): void
  secretPathMatches(path: string): boolean
}
