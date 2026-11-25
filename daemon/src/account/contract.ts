// Types only: the host this piece runs against, and the shapes clients and the file see.
// The file and every input keep today's names and words; only what clients see uses the wire names (Change 5).

export type Method = 'subscription' | 'console'

export type LimitWindow = 'five_hour' | 'seven_day' | 'model' | 'credits'
// A limit: label is Claude Code's own words ("session limit", "weekly limit", "Opus limit"); times are epoch ms
export type Limit = { window: LimitWindow; label: string; resetsAt: number | null; autoResumeAt: number | null; usingCredits: boolean }

export type AccountState = 'ok' | 'limited' | 'no_credit' | 'logged_out' | 'no_subscription' | 'on_hold' | 'unknown'
export type AccountReason = 'expired' | 'revoked' | 'not_logged_in' | 'rejected' | 'ended' | 'trial_ended' | 'downgraded' | 'org_disabled' | 'out_of_credits' | 'spend_cap' | 'api_credit'

// ---- The kept file and every input: today's names and words. A server rolled back reads the file. ----

/** The account record as the state file keeps it (the view without the sign-in, in today's names). */
export type KeptAccount = {
  state: AccountState
  providerId: 'anthropic'            // always
  plan: string | null                // lowercase: "pro", "max", ...
  limit: Limit | null
  reason: AccountReason | null
  text: string | null
  since: number | null               // when this episode began (epoch ms)
  sessionId: string | null
  checkedAt: number | null           // the last status check
  loginExpiresAt: number | null      // when the stored claude.ai sign-in ends (epoch ms), from the last check that could tell
}

/** Where a sign-in shows, in today's words: what the host and the log get. */
export type SignInWhere = 'phone' | 'mac'

// ---- What clients see (Change 5: the wire names of wire-names.tsv) ----

export type CapBucket = 'short_window' | 'weekly_window' | 'llm_window' | 'prepaid'
/** A limit as clients see it. caption is Claude Code's own words ("session limit", ...); times are epoch ms. */
export type CapView = { bucket: CapBucket; caption: string; refillTime: number | null; wakeTime: number | null; onCredits: boolean }

export type AccountCondition = 'fine' | 'capped' | 'credit_out' | 'signed_out' | 'plan_absent' | 'paused_now' | 'unclear'
export type AccountCause = 'lapsed' | 'withdrawn' | 'signed_out' | 'turned_down' | 'over' | 'trial_over' | 'lowered' | 'org_blocked' | 'credit_spent' | 'spend_limit' | 'prepaid_credit'

export type SignInPlace = 'handset' | 'computer'
export type SignInWay = 'plan_signin' | 'console'
export type SignInCondition = 'launching' | 'code_awaited' | 'wrapping_up' | 'broke'

export type LoginView = { condition: SignInCondition; link: string | null; place: SignInPlace; signinWay: SignInWay; trouble: string | null }
export type AccountView = {
  condition: AccountCondition
  backendRef: 'anthropic'            // always
  tier: string | null                // lowercase: "pro", "max", ...
  cap: CapView | null
  cause: AccountCause | null
  content: string | null
  beganTime: number | null           // when this episode began (epoch ms)
  chatRef: string | null
  verifiedTime: number | null        // the last status check
  accessLapseTime: number | null     // when the stored claude.ai sign-in ends (epoch ms)
  signinFlow: LoginView | null
}

/** The messages to clients. */
export type IdentityMessage = { topic: 'identity.changed'; identity: AccountView }
export type BackendsMessage = { topic: 'backends.changed'; backends: unknown }

export type ProviderState = 'no_credit' | 'bad_key' | 'limited' | 'down'
export type ProviderStatus = { state: ProviderState; text: string; since: number; resetsAt: number | null; budget: boolean }

export type Blocker = {        // an API error, already classified by other code
  kind: string | null          // what it does to a session; null: just a notice
  text: string                 // Claude Code's line, cleaned
  account: { state: AccountState; reason: AccountReason | null; limit: Limit | null } | null
  provider: ProviderState | null
  resetsAt: number | null
  check: boolean               // worth asking the status command
  budget?: boolean
}
export type Blocked = { kind: string; text: string; resetsAt: number | null; autoResumeAt: number | null }
export type LimitNotice =      // Claude Code's notices about carrying on after a limit
  | { kind: 'armed'; autoResumeAt: number | null; text: string }
  | { kind: 'cancelled'; text: string }
  | { kind: 'off'; why: string; text: string }
  | { kind: 'ready'; why: string; text: string }
  | { kind: 'reset'; text: string }

// loginExpiresAt (epoch ms): from `claude auth status --json` 2.1.318 on; a missing field means null.
export type StatusResult = { loggedIn: boolean; authMethod: string | null; apiProvider: string | null; subscriptionType: string | null; loginExpiresAt?: number | null }
export type Timing = { lookMs: number; codeWaitMs: number; codeRetryMs: number; keyGapMs: number; signInMs: number; checkGapMs: number; recheckMs: number; tickMs: number; lateOpenMs: number; dailyMs: number }

export type AccountHost = {
  stateFile: string                                    // the path of the kept state (see "The file")
  readJson<T>(path: string, fallback: T): T            // a missing or broken file gives the fallback
  writeJson(path: string, value: unknown): void        // whole, atomic, mode 0600; may throw
  log(...parts: unknown[]): void                       // the daemon's log. See "Secrets"
  machine: string                                      // the word for this computer in messages: "Mac" or "server"
  cleanText(text: string, max: number): string         // squashes whitespace, removes request ids, at most max characters

  // Clients
  broadcast(message: object): void                     // to every connected phone and desktop
  pushUsage(): void                                    // tell clients the usage meter changed (its staleness)
  fillWindow(window: 'five_hour' | 'seven_day', resetsAt: number, observedAt: number): void
                                                       // that usage window is used up (shown 100%) until resetsAt
  reviewBlocks(): void                                 // sessions' "blocked" notes are looked at again
  sessions(): { id: string; providerId: string; blocked: unknown; state: string }[]
  blockSession(id: string, blocked: Blocked, at: number): void

  // Providers
  isBuiltIn(providerId: string): boolean               // the person's own Claude login, not another provider
  isRemoved(providerId: string): boolean               // a provider deleted since
  removedText: string                                  // the words shown on a session whose provider was deleted
  isSdkSession(id: string): boolean                    // run through the SDK, not a terminal
  listProviders(): unknown                             // what the {t:"providers"} message carries
  noteNoCredit(id: string, budget: boolean): void      // a provider just ran out of credit

  // The status command
  claudePath(): string | null                          // null: Claude Code isn't installed
  claudeEnv(): NodeJS.ProcessEnv                       // the environment to run it with
  traceProcess(file: string, args: string[]): (error: unknown) => void
                                                       // a debug trace: call the result with the exec error (or null) when it exits

  // The sign-in's terminal: a detached terminal holder running the sign-in program, not a session
  startSignInTerminal(method: Method): { id: string; pid: number | null }
                                                       // may throw an error with status and code (409 no_claude); see "Errors"
  onTerminalExit(id: string, f: (code: number | null, text: string | null) => void): void
                                                       // text: what its screen said at the end, wrapped lines joined back
  ensureTerminal(id: string): void                     // keep the terminal connection alive (call on every look)
  terminalAlive(id: string, pid: number | null): boolean
  stopTerminal(id: string, pid: number | null): void   // only ever for this piece's own sign-in terminals
  readScreen(id: string): Promise<{ text: string; cols: number } | null>
  pressKeys(id: string, data: string): boolean         // raw keys; false: it can't be reached
  openWindow(id: string): Promise<unknown>             // opens the terminal in a window on the server's own screen
  endLeftoverSignIns(): void                           // a sign-in left running by the server before this one is ended
}

export type AccountHandle = {
  view(): AccountView                                  // a fresh object each call
  usageStale(): boolean
  sawBlocker(b: Blocker, o: { at: number; sessionId: string | null; providerId: string }): void
  sawReply(providerId: string, at: number, model: string): void
  sawLoginSuccess(at: number): void                    // "Login successful" in a terminal
  sawLimitNotice(n: LimitNotice, at: number): void
  sawTrialEnded(at: number, sessionId: string): void
  sawPlan(value: unknown): void                        // from the SDK's account info
  blockHolds(b: Blocked, providerId: string, at: number, now?: number): boolean
  keyRefused(id: string, text: string, at?: number): void
  clearProvider(id: string): void
  providerStatus(id: string): ProviderStatus | null
  providerDeleted(id: string, at?: number): void
  check(afterSignIn?: boolean): Promise<AccountView>
  applyCheckResult(r: StatusResult | null, afterSignIn: boolean, now?: number): void
  beginSignIn(where: SignInPlace, o?: { method?: SignInWay; again?: boolean }): AccountView
  enterCode(code: unknown): Promise<void>
  cancelSignIn(): void
  tick(now?: number): void
  start(): void
}
