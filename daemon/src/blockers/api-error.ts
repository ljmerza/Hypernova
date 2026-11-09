// What Claude Code's API error lines mean. Pure: everything comes in as arguments.
// Every pattern is bounded (no nested or unbounded repeats next to each other), so a scan is
// linear in the length of the text, whatever the text is.

import type { AccountReasonName, ApiErrorFacts, ErrorReading, LimitFacts, LimitWindowName, ProviderCondition } from './types.ts'
import { tidyLine } from './words.ts'
import { readClockText } from './times.ts'

const MINUTE = 60_000
const DAY = 86_400_000
const WEEK = 7 * DAY

// ---- reading values

export function str(v: unknown): string | null {
  return typeof v === 'string' && v !== '' ? v : null
}

export function num(v: unknown): number | null {
  if (typeof v === 'number') return Number.isFinite(v) ? v : null
  if (typeof v === 'string' && /^\d{1,20}$/.test(v)) return Number(v)
  return null
}

export function obj(v: unknown): Record<string, unknown> | null {
  return typeof v === 'object' && v !== null && !Array.isArray(v) ? (v as Record<string, unknown>) : null
}

function reasonable(t: number, floor: number): boolean {
  return Number.isFinite(t) && t > floor && t < floor + WEEK
}

// ---- "· resets 2am" in a line

const RESETS = /· (?:[Yy]our [^·]{0,60} )?resets /g

/** The line's own "· resets <time>", read from `at`; null without one. */
export function readResetsPhrase(raw: string, at: number): number | null {
  RESETS.lastIndex = 0
  let m: RegExpExecArray | null
  while ((m = RESETS.exec(raw)) !== null) {
    const from = m.index + m[0].length
    // The time runs to the next "·" or the end of the line. Every match starts with "·",
    // so this walk never passes the next match: linear overall.
    let end = from
    while (end < raw.length && raw[end] !== '·' && raw[end] !== '\n' && raw[end] !== '\r') end++
    const time = raw.slice(from, end).trimEnd()
    if (time.length >= 1 && time.length <= 60) return readClockText(time, at)
    RESETS.lastIndex = Math.max(RESETS.lastIndex, end)
  }
  return null
}

// ---- when another provider's limit lifts

const HEADER_RESET = /x-ratelimit-reset\\?"?[ ]{0,3}[:=][ ]{0,3}(?:\\?")?(\d{9,13})(?!\d)/i
const RETRY_AFTER = /retry[-_ ]after(?:\\?")?[ ]{0,3}[:=]?[ ]{0,3}(?:\\?")?(\d{1,6})\b/i
const TRY_AGAIN = /try again in (\d{1,5}) ?(hours?|h|minutes?|mins?|m|seconds?|secs?|s)\b/i
const PER_MINUTE = /\b(?:requests?|tokens?|models?)[- ]per[- ](?:minute|min)\b/i
const PER_DAY = /\bfree-models-per-day\b/i

export function readProviderReset(raw: string, info: Record<string, unknown> | null, at: number): number | null {
  const text = typeof raw === 'string' ? raw : ''
  const seconds = num(obj(info)?.resetsAt)
  if (seconds) {
    const t = seconds * 1000
    return reasonable(t, at - MINUTE) ? t : null
  }
  const header = HEADER_RESET.exec(text)
  if (header) {
    const n = Number(header[1])
    const t = n >= 1e12 ? n : n * 1000
    if (reasonable(t, at - MINUTE)) return t
    // not reasonable: keep looking
  }
  const retry = RETRY_AFTER.exec(text)
  if (retry) {
    const t = at + Number(retry[1]) * 1000
    return reasonable(t, at) ? t : null
  }
  const again = TRY_AGAIN.exec(text)
  if (again) {
    const n = Number(again[1])
    const unit = again[2]!.toLowerCase()
    const ms = unit.startsWith('h') ? n * 3_600_000 : unit.startsWith('m') ? n * MINUTE : n * 1000
    const t = at + ms
    return reasonable(t, at) ? t : null
  }
  if (PER_MINUTE.test(text)) return at + MINUTE
  if (PER_DAY.test(text)) return Math.floor(at / DAY) * DAY + DAY
  return readResetsPhrase(text, at)
}

// ---- another provider's failure

const LIMIT_SOURCE = /limit_source\\?"?[ ]{0,3}:[ ]{0,3}\\?"(openrouter_[a-z_]{1,40})(?![a-z_])/
const IN_FLIGHT = /\bin-flight budget\b/i
const BUDGET_WORDS = /\b(?:key limit exceeded|guardrail budget|workspace budget|key budget|budget (?:limit )?(?:exceeded|reached)|spend(?:ing)? limit (?:exceeded|reached))\b/i
const CREDIT_WORDS_PROVIDER = /insufficient credits|credit balance|more credits|out of credits/i
const API_429 = /API Error:? 429\b/
const AUTH_WORDS = /\b(?:authentication_error|permission_error)\b|^(?:invalid api key|failed to authenticate|please run \/login)\b|API Error:? 40[13]\b/i
const DOWN_WORDS = /\boverloaded\b|API Error:? 5\d\d\b|connection error|request timed out|econnrefused|econnreset|socket hang up|fetch failed/i
const LEADING_STATUS = /^API Error:? ?(\d{3})(?!\d)/

function providerReading(
  raw: string, err: string | null, status: number | null, info: Record<string, unknown> | null, at: number, text: string,
): ErrorReading | null {
  const reading = (provider: ProviderCondition, tone: 'warn' | 'error', resetsAt: number | null): ErrorReading =>
    ({ kind: 'provider', tone, text, account: null, provider, resetsAt, check: false })

  const source = LIMIT_SOURCE.exec(raw)?.[1] ?? null
  if (source === 'openrouter_in_flight_budget' || (source === null && IN_FLIGHT.test(raw))) {
    return reading('limited', 'warn', readProviderReset(raw, info, at) ?? at + MINUTE)
  }
  if (
    source === 'openrouter_key_limit' || source === 'openrouter_guardrail_budget' || source === 'openrouter_workspace_budget' ||
    (source === null && BUDGET_WORDS.test(raw))
  ) {
    return { ...reading('no_credit', 'error', null), budget: true }
  }
  if (source === 'openrouter_credits') return reading('no_credit', 'error', null)
  if (status === 402 || err === 'billing_error' || CREDIT_WORDS_PROVIDER.test(raw)) return reading('no_credit', 'error', null)
  if (status === 429 || err === 'rate_limit' || API_429.test(raw)) return reading('limited', 'warn', readProviderReset(raw, info, at))
  if (status === 401 || status === 403 || err === 'authentication_failed' || err === 'oauth_org_not_allowed' || AUTH_WORDS.test(raw)) {
    return reading('bad_key', 'error', null)
  }
  if (err === 'overloaded' || err === 'server_error' || (status !== null && status >= 500) || DOWN_WORDS.test(raw)) {
    return reading('down', 'warn', null)
  }
  return null
}

// ---- the built-in provider

const QUOTA_STARTS = [
  "you've hit your ", "you've reached your ",
  "you're out of usage credits", "you're out of extra usage",
  'your org is out of usage',
  "your seat type doesn't include",
  'your usage allocation has been disabled',
  "your group's usage limit is set to $0",
  'claude ai usage limit reached',
]
const OUT_OF_CREDIT_STARTS = ["you're out of usage credits", "you're out of extra usage", 'your org is out of usage']
const CREDITS_ONLY = /^(?:fable|haiku|mythos|opus|sonnet)(?: [^·\n]{0,40})? requires usage credits\./i
const LEGACY = /^Claude AI usage limit reached\|(\d{9,})/
const SIGNED_OUT = /^(?:not logged in|login expired|oauth token revoked|oauth token has been revoked|invalid api key|please run \/login|failed to authenticate)\b/i
const ON_HOLD = /^your account is on hold\b/i
const OPUS_ON_PRO = /^claude opus is not available with the claude pro plan/i
const CREDIT_WORDS = /credit balance|insufficient credits|more credits/i
const EXPIRED_WORDS = /login expired|session expired|expired and could not be refreshed|token expired|token has expired/i
const SPEND_CAP_WORDS = /spend limit|shared budget|usage limit is set to \$0|monthly usage limit/i

const TYPE_LABELS: Record<string, string> = {
  five_hour: 'session limit',
  seven_day: 'weekly limit',
  seven_day_opus: 'Opus limit',
  seven_day_sonnet: 'Sonnet limit',
  seven_day_overage_included: 'Fable limit',
  overage: 'usage credit limit',
}

function startsAny(lower: string, starts: string[]): boolean {
  return starts.some((p) => lower.startsWith(p))
}

/** "You've hit your <label> · ...": the label, 1 to 60 characters up to " · " or the end of the line. */
function labelOf(raw: string): string | null {
  const m = /^You['’](?:ve hit your |ve reached your )/.exec(raw)
  if (!m) return null
  const rest = raw.slice(m[0].length, m[0].length + 64)
  let end = rest.length
  const dot = rest.indexOf(' · ')
  if (dot >= 0) end = dot
  const nl = rest.search(/[\r\n]/)
  if (nl >= 0 && nl < end) end = nl
  if (end === rest.length && raw.length - m[0].length > rest.length) return null // runs on past 60
  if (end < 1 || end > 60) return null
  const label = rest.slice(0, end).trim()
  return label === '' ? null : label
}

function windowOf(type: string | null, label: string | null, credits: boolean): LimitWindowName {
  if (credits) return 'credits'
  if (type === 'five_hour' || type === 'seven_day') return type
  if (type === 'overage') return 'credits'
  if (type !== null && type.startsWith('seven_day_')) return 'model'
  const l = (label ?? '').toLowerCase()
  if (l === 'weekly limit') return 'seven_day'
  if (/^(?:fable|haiku|mythos|opus|sonnet) limit$/.test(l)) return 'model'
  if (/credit|spend|budget|monthly/.test(l)) return 'credits'
  return 'five_hour'
}

export function readApiError(e: ApiErrorFacts): ErrorReading {
  const raw = typeof e.text === 'string' ? e.text.trim() : ''
  // An apostrophe in a word may be ' or ’: compare on a copy with one kind (same length).
  const norm = raw.replace(/’/g, "'")
  const lower = norm.toLowerCase()
  const err = str(e.error)
  const api = str(e.apiError)
  const info = obj(e.rateLimitInfo)
  const builtIn = e.builtIn === true
  const at = typeof e.at === 'number' && Number.isFinite(e.at) ? e.at : 0
  const status = num(e.status)
  const legacy = LEGACY.exec(raw)

  let text = tidyLine(legacy ? 'Claude AI usage limit reached' : raw)
  if (text === '') text = tidyLine(err ? `API Error: ${err}` + (status ? ` (${status})` : '') : 'API Error')

  const notice = (tone: 'warn' | 'error'): ErrorReading =>
    ({ kind: null, tone, text, account: null, provider: null, resetsAt: null, check: false })

  // 1. Another provider.
  if (!builtIn) {
    const leading = status === null ? LEADING_STATUS.exec(raw) : null
    const s = status ?? (leading ? Number(leading[1]) : null)
    const reading = providerReading(norm, err, s, info, at, text)
    if (reading) return reading
  }

  // 2. Quotas and credit.
  const quota = api === 'usage_limit_reached' || info?.status === 'rejected' || startsAny(lower, QUOTA_STARTS)
  const creditsOnly = CREDITS_ONLY.test(norm)
  if (err === 'rate_limit' || status === 429 || quota || creditsOnly) {
    if (api === 'model_requires_usage_credits' || api === 'long_context_credits_required' || creditsOnly) {
      return { kind: 'model', tone: 'warn', text, account: null, provider: null, resetsAt: null, check: false }
    }
    if (e.transient === true || /not your usage limit|request rejected \(429\)/i.test(norm)) return notice('warn')
    if (!builtIn) {
      const s = num(info?.resetsAt)
      return {
        kind: 'provider', tone: 'warn', text, account: null, provider: 'limited',
        resetsAt: s ? s * 1000 : readResetsPhrase(raw, at), check: false,
      }
    }
    if (!quota) return notice('warn')

    const type = str(info?.rateLimitType)
    const reason = str(info?.overageDisabledReason)
    const outOfCredits = reason === 'out_of_credits' || startsAny(lower, OUT_OF_CREDIT_STARTS)
    const label = labelOf(raw) ?? (outOfCredits ? 'usage credits' : type !== null ? TYPE_LABELS[type] ?? null : null)
    const spendCap = !outOfCredits && (
      reason === 'org_level_disabled_until' || reason === 'org_spend_cap_reached' || SPEND_CAP_WORDS.test(label ?? raw)
    )
    const window = windowOf(type, label, outOfCredits || spendCap)
    const seconds = window === 'credits' ? num(info?.overageResetsAt) ?? num(info?.resetsAt) : num(info?.resetsAt)
    const legacyAt = legacy ? Number(legacy[1]) * 1000 : null
    const resetsAt = legacyAt !== null ? (Number.isFinite(legacyAt) ? legacyAt : null) : seconds ? seconds * 1000 : readResetsPhrase(raw, at)
    const noCredit = outOfCredits || spendCap
    const overage = str(info?.overageStatus)
    const usingCredits = !noCredit && info?.isUsingOverage === true &&
      (overage === null || overage === 'allowed' || overage === 'allowed_warning')
    const windowWord = window === 'five_hour' || window === 'seven_day' ? TYPE_LABELS[window]! : null
    const limit: LimitFacts = { window, label: label ?? windowWord ?? 'usage limit', resetsAt, autoResumeAt: null, usingCredits }
    const accountReason: AccountReasonName | null = outOfCredits ? 'out_of_credits' : spendCap ? 'spend_cap' : null
    return {
      kind: noCredit ? 'no_credit' : usingCredits ? null : window === 'model' ? 'model' : 'limit',
      tone: 'warn',
      text,
      account: { state: noCredit ? 'no_credit' : 'limited', reason: accountReason, limit },
      provider: null,
      resetsAt,
      check: false,
    }
  }

  // 3. Signed out.
  if (err === 'authentication_failed' || SIGNED_OUT.test(norm)) {
    if (!builtIn) return { kind: 'provider', tone: 'error', text, account: null, provider: 'bad_key', resetsAt: null, check: false }
    const reason: AccountReasonName = EXPIRED_WORDS.test(norm) ? 'expired'
      : /revoked/i.test(norm) ? 'revoked'
      : /not logged in|authentication required/i.test(norm) ? 'not_logged_in'
      : 'rejected'
    return { kind: 'logged_out', tone: 'error', text, account: { state: 'logged_out', reason, limit: null }, provider: null, resetsAt: null, check: true }
  }

  // 4. The organisation isn't allowed.
  if (err === 'oauth_org_not_allowed') {
    if (!builtIn) return { kind: 'provider', tone: 'error', text, account: null, provider: 'bad_key', resetsAt: null, check: false }
    return {
      kind: 'no_subscription', tone: 'error', text, account: { state: 'no_subscription', reason: 'org_disabled', limit: null },
      provider: null, resetsAt: null, check: true,
    }
  }

  // 5. On hold, on any provider.
  if (err === 'account_on_hold' || ON_HOLD.test(norm)) {
    return { kind: 'on_hold', tone: 'error', text, account: { state: 'on_hold', reason: null, limit: null }, provider: null, resetsAt: null, check: false }
  }

  // 6. A model the plan doesn't include.
  if (OPUS_ON_PRO.test(norm)) {
    return { kind: 'model', tone: 'warn', text, account: null, provider: null, resetsAt: null, check: builtIn }
  }

  // 7. Credit.
  const credit = CREDIT_WORDS.test(norm)
  if (err === 'billing_error' || (!builtIn && (status === 402 || credit)) || (builtIn && credit && err !== 'server_error')) {
    if (!builtIn) return { kind: 'provider', tone: 'error', text, account: null, provider: 'no_credit', resetsAt: null, check: false }
    return {
      kind: 'no_credit', tone: 'error', text, account: { state: 'no_credit', reason: 'api_credit', limit: null },
      provider: null, resetsAt: null, check: false,
    }
  }

  // 8. Anything else.
  return notice(err === 'overloaded' ? 'warn' : 'error')
}
