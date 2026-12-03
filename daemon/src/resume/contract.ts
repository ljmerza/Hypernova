// Types shared with the rest of the daemon (Part A). Only `ResumeRefusal` is a value.

export type BlockKind = 'limit' | 'model' | 'no_credit' | 'logged_out' | 'no_subscription' | 'on_hold' | 'provider' | 'signed_in'
export type WhyWord = 'cancelled' | 'setting' | 'far' | 'repeated' | 'exited' | 'slept' | 'dropped' | 'no_reset' | 'back'

export type ResumeView = {
  state: 'armed' | 'off' | 'ready'
  at: number | null
  by: 'claude' | 'hypernova'
  canCancel: boolean
  canArm: boolean
  why: WhyWord | null
}

export type Block = {
  kind: BlockKind
  text: string
  resetsAt: number | null
  autoResumeAt: number | null
  resume?: ResumeView | null
}

export type CapAlert =
  | { kind: 'armed'; autoResumeAt: number | null; text: string }
  | { kind: 'cancelled'; text: string }
  | { kind: 'off'; why: 'setting' | 'far' | 'repeated' | 'exited'; text: string }
  | { kind: 'ready'; why: 'slept' | 'dropped'; text: string }
  | { kind: 'reset'; text: string }

export type Stoppage = {
  sid: string
  providerId: string
  since: number
  kind: BlockKind
  text: string
  resetsAt: number | null
  state: 'armed' | 'off' | 'ready' | 'fired' | 'hidden'
  at: number | null
  by: 'claude' | 'hypernova'
  why: WhyWord | null
  rearms: number
  createdAt: number
  noticed: boolean
  noticeAt: number
  firedAt: number | null
  liftedAt: number | null
  login?: boolean
}

export type SessionFacts = {
  id: string
  providerId: string
  cwd: string
  state: 'starting' | 'working' | 'needs_you' | 'idle' | 'error' | 'ended'
  term?: { id: string } | null
  menu?: unknown | null
  blocked: Block | null
}

export type TimelineItem = { ts: number; isUser: boolean; commandName: string | null }

/** The account as the host gives it, in the protocol's names (Change 4). Other fields may be there and are ignored. */
export type AccountFacts = {
  condition: string
  beganTime: number | null
  cap: { refillTime: number | null; onCredits: boolean } | null
}
export type ProviderTrouble = { state: 'limited' | 'down' | 'no_credit' | 'bad_key'; resetsAt: number | null } | null

export type TypeOutcome = { ok: boolean; reason?: string; text?: string }

export type TerminalPort = {
  screen(): Promise<string | null>
  press(data: string): void
  type(text: string): Promise<TypeOutcome>
  choose(menuId: string, index: number): Promise<boolean>
  sleep(ms: number): Promise<void>
  agentBusy?(): boolean
}

export type ScreenReaders = {
  findBox(lines: string[]): { top: number; bottom: number; above: string[]; below: string[] } | null
  boxWords(lines: string[], box: { top: number; bottom: number }): string
  looksBusy(box: { above: string[]; below: string[] }): boolean
  findMenu(lines: string[]): { id: string; title: string | null; options: { label: string }[] } | null
}

export type DeliveryOutcome = 'sent' | 'later' | 'owner_text' | 'nowhere'

export type WordsForContinuing = {
  afterSubscription: string
  afterProvider: string
  afterLogin: string
  manual: string
  manualAfterLogin: string
}

export type ResumeHost = {
  now(): number
  random(): number
  setTimer(fn: () => void, ms: number): { cancel(): void }
  every(fn: () => void, ms: number): { cancel(): void }
  loadStored(): unknown
  saveStored(entries: Stoppage[]): void
  session(id: string): SessionFacts | null
  publish(id: string): void
  jobStopped(id: string): boolean
  hasOpenApproval(id: string): boolean
  timeline(id: string): Iterable<TimelineItem>
  isSdkSession(id: string): boolean
  isSubscription(providerId: string): boolean
  account(): AccountFacts
  providerTrouble(providerId: string): ProviderTrouble
  claudeSettingsPath: string
  loginContinue(): boolean
  storeLoginContinue(on: boolean): void
  words: WordsForContinuing
  machineWord: string
  parseClockPhrase(s: string, now: number): number | null
  deliver(session: SessionFacts, text: string): Promise<DeliveryOutcome>
  terminal(terminalId: string): TerminalPort
  terminalOf(sessionId: string): string | null
  readers: ScreenReaders
  log(...parts: (string | number)[]): void
}

export class ResumeRefusal extends Error {
  status: number
  code: string
  extra?: Record<string, unknown>
  constructor(status: number, code: string, message: string, extra?: Record<string, unknown>) {
    super(message)
    this.name = 'ResumeRefusal'
    this.status = status
    this.code = code
    if (extra !== undefined) this.extra = extra
  }
}
