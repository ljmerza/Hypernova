// The shapes of a reading. Types only: these names and values are read by code that stays.

export type AccountCondition = 'ok' | 'limited' | 'no_credit' | 'logged_out' | 'no_subscription' | 'on_hold' | 'unknown'
export type LimitWindowName = 'five_hour' | 'seven_day' | 'model' | 'credits'
export type AccountReasonName = 'expired' | 'revoked' | 'not_logged_in' | 'rejected' | 'ended' | 'trial_ended' | 'downgraded' | 'org_disabled' | 'out_of_credits' | 'spend_cap' | 'api_credit'
export type LimitFacts = { window: LimitWindowName; label: string; resetsAt: number | null; autoResumeAt: number | null; usingCredits: boolean }
export type StopKind = 'limit' | 'model' | 'no_credit' | 'logged_out' | 'no_subscription' | 'on_hold' | 'provider' | 'signed_in'
export type ResumeWhyName = 'cancelled' | 'setting' | 'far' | 'repeated' | 'exited' | 'slept' | 'dropped' | 'no_reset' | 'back'
export type ResumeFacts = { state: 'armed' | 'off' | 'ready'; at: number | null; by: 'claude' | 'hypernova'; canCancel: boolean; canArm: boolean; why: ResumeWhyName | null }
export type StopFacts = { kind: StopKind; text: string; resetsAt: number | null; autoResumeAt: number | null; resume?: ResumeFacts | null }
export type ProviderCondition = 'no_credit' | 'bad_key' | 'limited' | 'down'
export type ErrorReading = {
  kind: StopKind | null          // what it does to the session; null when it's a notice only
  tone: 'warn' | 'error'
  text: string                   // the error line, cleaned; at most 200 characters
  account: { state: AccountCondition; reason: AccountReasonName | null; limit: LimitFacts | null } | null
  provider: ProviderCondition | null
  resetsAt: number | null        // epoch ms
  check: boolean                 // worth asking the sign-in status
  budget?: boolean               // another provider's no_credit from a cap someone set; only present (true) when it is
}
export type ApiErrorFacts = {
  error?: unknown                // Claude Code's kind: "rate_limit", "authentication_failed", "billing_error"...
  apiError?: unknown             // the API's own: "usage_limit_reached", "model_requires_usage_credits"...
  status?: unknown               // HTTP status
  text?: unknown                 // the line
  rateLimitInfo?: unknown        // { status, resetsAt (s), rateLimitType, overageStatus, overageResetsAt, overageDisabledReason, isUsingOverage }
  transient?: unknown            // Claude Code will retry; it isn't a quota
  builtIn: boolean               // on the person's own Claude login, not another provider
  at: number                     // when it happened, epoch ms ("resets 2am" is read from then)
}
export type LimitLineReading =
  | { kind: 'armed'; autoResumeAt: number | null; text: string }
  | { kind: 'cancelled'; text: string }
  | { kind: 'off'; why: 'setting' | 'far' | 'repeated' | 'exited'; text: string }
  | { kind: 'ready'; why: 'slept' | 'dropped'; text: string }
  | { kind: 'reset'; text: string }
