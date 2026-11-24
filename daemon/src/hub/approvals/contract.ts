// Types only: the fixed contract between the approvals module, its host, the hooks and the phones.

export type AlwaysScope = 'session' | 'project' | 'everywhere'
export type RuleValue = { toolName: string; ruleContent?: string }
/** The person's choice on the Always sheet: where, and the rules (checked already); null rules: Claude Code's suggestion. */
export type AlwaysChoice = { scope: AlwaysScope; rules: RuleValue[] | null }
/** Why it asked (owned by another piece; passed through). Wire names (Why rows). */
export type Why = { category: string; content: string; policy?: string; comesFrom: string }
/** An approval as phones receive it (wire names: the Approval rows). */
export type Approval = {
  ref: string
  chatRef: string
  madeTime: number
  lapseTime: number | null       // when it leaves the phone for nobody answering; null: never
  autoDeny: boolean              // at lapseTime the server says no (only then does a phone count down)
  category: 'call' | 'inquiry' | 'proposal'
  function: string
  gist: string
  toolArgs: Record<string, unknown>
  cause: string | null
  canRemember: boolean
  alwaysRules: string[]
  alwaysScope: AlwaysScope | null
  because: Why | null
  canForChat: boolean            // "all this session" offered
  inquiries: unknown[] | null
  proposal: string | null
  workerRef: string | null       // an agent the main agent started asks; null: the main agent
  workerCaption: string | null
}
/** What the hooks ask with: an Approval without what this module adds. */
export type ApprovalAsk = Omit<Approval, 'ref' | 'madeTime' | 'lapseTime' | 'autoDeny' | 'canForChat' | 'workerRef' | 'workerCaption' | 'alwaysRules' | 'alwaysScope' | 'because'> & {
  workerRef?: string | null
  workerCaption?: string | null
  alwaysRules?: string[]
  alwaysScope?: AlwaysScope | null
  because?: Why | null
}
/** What 10 minutes without an answer does: back to Claude Code's own dialog; the server says no; nothing (it waits). */
export type AwayRule = 'terminal' | 'deny' | 'never'
/**
 * The person's answer as a phone sends it (wire names: the ApprovalAnswer rows).
 * `allow` has no row and is kept; `session` is `chat` (its ApprovalAnswer.decision row, Change 2);
 * `timed_out` is Event.resolution's wire name for a timeout (Change 1, kept: Answer is on the wire);
 * `terminal` has no row and is kept. `always` (the key) has no row and AlwaysChoice stays as it is.
 */
export type Answer = {
  verdict: 'allow' | 'refuse' | 'remember' | 'chat' | 'timed_out' | 'terminal'
  sentence?: string
  responses?: Record<string, string>
  always?: AlwaysChoice
}
/** One ask handed back to Claude Code's dialog: its call (when known) and the agent that asked. */
export type HandedBackAsk = { toolUseId: string | null; agentId: string | null }

export type ApprovalsHost = {
  /** The session's record as far as this reads it; undefined when not held. */
  getSession(id: string): { ref: string; condition: string; busyWith: string | null; engine?: string } | undefined
  /** One of the session's events as it holds it now (its transcript's or the server's own), without reading anything. */
  eventOf(sessionId: string, eventId: string): { id: string; kind: string; ts: number; [k: string]: unknown } | undefined
  /** Add or replace an event and tell the phones. */
  putEvent(sessionId: string, ev: object): void
  /** Tell the phones about an event as it holds it now (after changing it in place). */
  emitEvent(sessionId: string, eventId: string): void
  /** Take an event the server made out of the session and tell the phones. */
  dropEvent(sessionId: string, eventId: string): void
  /** Add a notice event ({id: "n:<uuid>", kind: "notice", …}) and tell the phones. */
  notice(sessionId: string, text: string, tone: 'info' | 'warn' | 'error'): void
  /** Set the session's state (and activity when given); the record keeper sends the session when it changed. */
  setState(sessionId: string, state: 'busy' | 'resting' | 'your_turn', activity?: string | null): void
  /** Change the record's fields, or with {} just send the session again if what phones see of it changed. */
  upsertSession(sessionId: string, patch: Record<string, unknown>): void
  broadcast(msg: object): void
  /** The person allowed this very call with Allow & retry a moment ago: true once (it's used up). */
  takeRetryGrant(sessionId: string, tool: string, input: unknown): boolean
  /** A call refused without the person, for the session's Blocked tab. */
  noteBlocked(sessionId: string, call: { tool: string; input: unknown; reason: 'away'; toolUseId: string | null }): void
  /** A rule as a settings file writes it: "Bash" or "Bash(npm test *)". */
  ruleString(v: RuleValue): string
  /** The main agent's turn stopped (its Stop hook) and hasn't started again. */
  mainIdle(sessionId: string): boolean
  /** Agents or commands it started still run in the background. */
  backgroundRunning(sessionId: string): boolean
  /** How many phones are paired. */
  deviceCount(): number
  log(line: string, ...rest: unknown[]): void
}

export type Approvals = {
  requestApproval(a: ApprovalAsk, toolUseId: string | null, signal?: AbortSignal, away?: AwayRule): Promise<Answer>
  answerApproval(id: string, ans: Answer, by: 'phone' | 'mac'): boolean
  allowSeveral(sessionId: string, ids: string[], by: 'phone' | 'mac'): { allowed: string[]; gone: string[] } | null
  pendingApprovals(): Approval[]
  pendingIdsOf(sessionId: string): string[]
  hasPending(sessionId: string): boolean
  hasPairedDevice(): boolean
  resolveSession(sessionId: string, mainOnly?: boolean, why?: string): void
  resolveByToolUse(toolUseId: string): void
  noteDialogOnScreen(sessionId: string, dialog: { command: string | null } | null): void
  noteTermDialog(sessionId: string, dialog: boolean, card: boolean): void
  settleHandBack(sessionId: string, answered: (a: HandedBackAsk) => boolean): void
  sessionEnded(sessionId: string): void
  allowedForSession(sessionId: string, tool: string): boolean
  sessionAllowedTools(sessionId: string): string[]
  sessionAlwaysRules(sessionId: string): string[]
  forgetSessionAllowed(sessionId: string): void
  carryAllowed(from: string, to: string): void
  sessionRule(tool: string): object[]
}
