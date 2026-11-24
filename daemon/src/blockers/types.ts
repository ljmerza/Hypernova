// The shapes of a reading. Types only: these names and values are read by code that stays.

export type AccountCondition = 'fine' | 'capped' | 'credit_out' | 'signed_out' | 'plan_absent' | 'paused_now' | 'unclear'
export type LimitWindowName = 'short_window' | 'weekly_window' | 'model' | 'prepaid'
export type AccountReasonName = 'lapsed' | 'withdrawn' | 'signed_out' | 'turned_down' | 'over' | 'trial_over' | 'lowered' | 'org_blocked' | 'credit_spent' | 'spend_limit' | 'prepaid_credit'
export type LimitFacts = { bucket: LimitWindowName; caption: string; refillTime: number | null; wakeTime: number | null; onCredits: boolean }
export type StopKind = 'cap_hit' | 'model' | 'credit_out' | 'logged_out' | 'plan_absent' | 'paused_now' | 'backend' | 'signed_in'
export type ResumeWhyName = 'called_off' | 'setting' | 'way_off' | 'again_said' | 'quit' | 'suspended' | 'dropped' | 'no_refill' | 'back'
export type ResumeFacts = { condition: 'scheduled' | 'inactive' | 'ready'; moment: number | null; actor: 'claude' | 'this_app'; canAbort: boolean; canSchedule: boolean; because: ResumeWhyName | null }
export type StopFacts = { cause: StopKind; content: string; refillTime: number | null; wakeTime: number | null; pickUp?: ResumeFacts | null }
export type ProviderCondition = 'credit_out' | 'key_refused' | 'limited' | 'unreachable_now'
export type ErrorReading = {
  kind: StopKind | null          // what it does to the session; null when it's a notice only
  tone: 'warn' | 'error'
  text: string                   // the error line, cleaned; at most 200 characters
  account: { state: AccountCondition; reason: AccountReasonName | null; limit: LimitFacts | null } | null
  provider: ProviderCondition | null
  resetsAt: number | null        // epoch ms
  check: boolean                 // worth asking the sign-in status
  budget?: boolean               // another provider's credit_out from a cap someone set; only present (true) when it is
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
  | { kind: 'scheduled'; autoResumeAt: number | null; text: string }
  | { kind: 'called_off'; text: string }
  | { kind: 'inactive'; why: 'setting' | 'way_off' | 'again_said' | 'quit'; text: string }
  | { kind: 'ready'; why: 'suspended' | 'dropped'; text: string }
  | { kind: 'reset'; text: string }
