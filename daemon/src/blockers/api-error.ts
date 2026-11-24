// What an API error means: one error report from Claude Code in, one reading out.
// Pure: no files, no network, no clock. Every scan of the text is linear in its length: matching is
// done with startsWith / indexOf loops, or with regular expressions whose every part is bounded so a
// match attempt at any one position costs a constant amount of work.

import type { ApiErrorFacts, ErrorReading, LimitWindowName, ProviderCondition, AccountReasonName } from './types.ts'
import { tidyLine } from './words.ts'
import { readClockText } from './times.ts'

const MINUTE = 60_000
const DAY = 86_400_000
const WEEK = 7 * DAY

// ---------------------------------------------------------------------------------------------
// Reading the facts

type Info = {
  status: string | null
  resetsAt: number | null
  rateLimitType: string | null
  overageStatus: string | null
  overageResetsAt: number | null
  overageDisabledReason: string | null
  isUsingOverage: boolean
}

function readString(v: unknown): string | null {
  return typeof v === 'string' && v.length > 0 ? v : null
}

/** A finite number, or a string of 1 to 20 decimal digits read as a number; else null. */
function readNumber(v: unknown): number | null {
  if (typeof v === 'number') return Number.isFinite(v) ? v : null
  if (typeof v === 'string' && /^[0-9]{1,20}$/.test(v)) return Number(v)
  return null
}

/** A seconds value: a number as above, where 0 counts as none. */
function readSeconds(v: unknown): number | null {
  const n = readNumber(v)
  return n === null || n === 0 ? null : n
}

function isPlainObject(v: unknown): v is Record<string, unknown> {
  if (typeof v !== 'object' || v === null || Array.isArray(v)) return false
  const proto = Object.getPrototypeOf(v)
  return proto === Object.prototype || proto === null
}

function readInfo(v: unknown): Info | null {
  if (!isPlainObject(v)) return null
  return {
    status: readString(v.status),
    resetsAt: readSeconds(v.resetsAt),
    rateLimitType: readString(v.rateLimitType),
    overageStatus: readString(v.overageStatus),
    overageResetsAt: readSeconds(v.overageResetsAt),
    overageDisabledReason: readString(v.overageDisabledReason),
    isUsingOverage: v.isUsingOverage === true,
  }
}

// ---------------------------------------------------------------------------------------------
// Matching words

/**
 * The text folded for case-insensitive matching: the curly apostrophe made straight and ASCII letters
 * made lower case. Every phrase matched is ASCII, and the fold keeps the length, so an index into the
 * folded text is an index into the original.
 */
function fold(s: string): string {
  return s.replace(/’/g, "'").replace(/[A-Z]+/g, (m) => m.toLowerCase())
}

const WORD_CHAR = /^[\p{L}\p{Nd}_]$/u

function isWordCodePoint(cp: number | undefined): boolean {
  if (cp === undefined) return false
  if (cp < 128) {
    return (cp >= 48 && cp <= 57) || (cp >= 65 && cp <= 90) || (cp >= 97 && cp <= 122) || cp === 95
  }
  return WORD_CHAR.test(String.fromCodePoint(cp))
}

/** Whether the character starting at `i` is a letter, digit or `_`. */
function wordAt(s: string, i: number): boolean {
  if (i < 0 || i >= s.length) return false
  return isWordCodePoint(s.codePointAt(i))
}

/** Whether the character ending just before `i` is a letter, digit or `_`. */
function wordBefore(s: string, i: number): boolean {
  if (i <= 0 || i > s.length) return false
  const c = s.charCodeAt(i - 1)
  if (c >= 0xdc00 && c <= 0xdfff && i >= 2) {
    const h = s.charCodeAt(i - 2)
    if (h >= 0xd800 && h <= 0xdbff) return isWordCodePoint(s.codePointAt(i - 2))
  }
  return isWordCodePoint(c)
}

/** `low` (folded) has `phrase` (lower case) anywhere as whole words. */
function hasWords(low: string, phrase: string): boolean {
  let i = low.indexOf(phrase)
  while (i !== -1) {
    if (!wordBefore(low, i) && !wordAt(low, i + phrase.length)) return true
    i = low.indexOf(phrase, i + 1)
  }
  return false
}

function hasAnyWords(low: string, phrases: readonly string[]): boolean {
  return phrases.some((p) => hasWords(low, p))
}

function hasAny(low: string, phrases: readonly string[]): boolean {
  return phrases.some((p) => low.includes(p))
}

function startsAny(low: string, phrases: readonly string[]): boolean {
  return phrases.some((p) => low.startsWith(p))
}

/** Starts with one of `phrases` as whole words (only the end is checked: it's the start of the line). */
function startsAnyWords(low: string, phrases: readonly string[]): boolean {
  return phrases.some((p) => low.startsWith(p) && !wordAt(low, p.length))
}

// ---------------------------------------------------------------------------------------------
// The line's own resets phrase

function isStop(c: string): boolean {
  return c === '·' || c === '\n' || c === '\r'
}

/**
 * The time starting at `t`: up to the next `·`, line break or the end, trailing spaces dropped.
 * Its text when it is 1 to 60 characters long, else null. Stops early once it is known to be too long.
 */
function timeFrom(line: string, t: number): string | null {
  let end = t
  let lastSolid = -1 // index just past the last non-space character
  while (end < line.length && !isStop(line[end]!)) {
    const c = line[end]!
    if (c !== ' ' && c !== '\t') {
      lastSolid = end + 1
      if (lastSolid - t > 60) return null
    }
    end++
  }
  if (lastSolid === -1) return null
  return line.slice(t, lastSolid)
}

/**
 * Where each candidate time begins after the `· ` at `p`: right after `resets `, either straight after
 * the `· ` or after `Your`/`your`, up to 60 characters with no `·`, and a space. Earliest first.
 */
function phraseStarts(low: string, p: number): number[] {
  const s = p + 2
  const out: number[] = []
  if (low.startsWith('resets ', s)) out.push(s + 7)
  if (low.startsWith('your', s)) {
    const g0 = s + 4
    for (let g = 0; g <= 60; g++) {
      const q = g0 + g // where the space before "resets" would be
      if (q >= low.length) break
      if (g > 0 && low[q - 1] === '·') break
      if (low[q] === ' ' && low.startsWith('resets ', q + 1)) out.push(q + 8)
    }
  }
  return out
}

/** The line's own resets phrase, read from `at`; null when there is none. */
export function readResetsPhrase(line: string, at: number): number | null {
  const low = fold(line)
  let p = low.indexOf('· ')
  while (p !== -1) {
    for (const t of phraseStarts(low, p)) {
      const time = timeFrom(line, t)
      if (time !== null) return readClockText(time, at)
    }
    p = low.indexOf('· ', p + 1)
  }
  return null
}

// ---------------------------------------------------------------------------------------------
// When another provider's limit lifts

const RATE_LIMIT_RESET = /x-ratelimit-reset(?:\\?")? {0,3}[:=] {0,3}(?:\\?")?([0-9]{9,13})(?![0-9])/gi
const RETRY_AFTER = /retry[-_ ]after(?:\\?")? {0,3}[:=]? {0,3}(?:\\?")?([0-9]{1,6})(?![0-9])/i
const TRY_AGAIN =
  /try again in ([0-9]{1,5}) ?(hours|hour|h|minutes|minute|mins|min|m|seconds|second|secs|sec|s)(?![\p{L}\p{Nd}_])/iu
const PER_MINUTE = /(?<![\p{L}\p{Nd}_])(?:requests?|tokens?|models?)[- ]per[- ](?:minute|min)(?![\p{L}\p{Nd}_])/iu

function withinWeekOf(t: number, lower: number): boolean {
  return t > lower && t < lower + WEEK
}

function unitMs(unit: string): number {
  const u = unit.toLowerCase()
  if (u.startsWith('h')) return 3_600_000
  if (u.startsWith('m')) return MINUTE
  return 1000
}

export function readProviderReset(raw: string, info: Record<string, unknown> | null, at: number): number | null {
  const text = typeof raw === 'string' ? raw : ''

  // 1. The limit details' own time.
  if (isPlainObject(info)) {
    const secs = readSeconds(info.resetsAt)
    if (secs !== null) {
      const t = secs * 1000
      return withinWeekOf(t, at - MINUTE) ? t : null
    }
  }

  // 2. An X-RateLimit-Reset header: answers only with a sensible time.
  RATE_LIMIT_RESET.lastIndex = 0
  for (let m = RATE_LIMIT_RESET.exec(text); m !== null; m = RATE_LIMIT_RESET.exec(text)) {
    const n = Number(m[1])
    const t = n >= 1e12 ? n : n * 1000
    if (withinWeekOf(t, at - MINUTE)) return t
  }

  // 3. retry-after seconds.
  const retry = RETRY_AFTER.exec(text)
  if (retry) {
    const t = at + Number(retry[1]) * 1000
    return withinWeekOf(t, at) ? t : null
  }

  // 4. "try again in 5 minutes".
  const again = TRY_AGAIN.exec(text)
  if (again) {
    const t = at + Number(again[1]) * unitMs(again[2]!)
    return withinWeekOf(t, at) ? t : null
  }

  const low = fold(text)
  // 5. A per-minute limit.
  if (PER_MINUTE.test(text)) return at + MINUTE
  // 6. A per-day limit on free models: the next midnight UTC.
  if (hasWords(low, 'free-models-per-day')) return Math.floor(at / DAY) * DAY + DAY

  // 7. The line's own phrase.
  return readResetsPhrase(text, at)
}

// ---------------------------------------------------------------------------------------------
// Building readings

function notice(tone: 'warn' | 'error', text: string): ErrorReading {
  return { kind: null, tone, text, account: null, provider: null, resetsAt: null, check: false }
}

function providerReading(condition: ProviderCondition, tone: 'warn' | 'error', text: string, resetsAt: number | null): ErrorReading {
  return { kind: 'backend', tone, text, account: null, provider: condition, resetsAt, check: false }
}

// ---------------------------------------------------------------------------------------------
// The shown text

const OLD_FORM = /^Claude AI usage limit reached\|([0-9]{9,})/

function shownText(line: string, error: string | null, status: number | null): string {
  if (OLD_FORM.test(line)) return 'Claude AI usage limit reached'
  const tidy = tidyLine(line)
  if (tidy !== '') return tidy
  if (error !== null && status !== null && status !== 0) return tidyLine(`API Error: ${error} (${status})`)
  if (error !== null) return `API Error: ${error}`
  return 'API Error'
}

// ---------------------------------------------------------------------------------------------
// Another provider's trouble (row 1)

const LIMIT_SOURCE = /limit_source\\?" {0,3}: {0,3}\\?"(openrouter_[a-z_]{1,40})(?![\p{L}\p{Nd}_])/iu
const BUDGET_SOURCES = ['openrouter_key_limit', 'openrouter_guardrail_budget', 'openrouter_workspace_budget']
const BUDGET_PHRASES = [
  'key limit exceeded', 'guardrail budget', 'workspace budget', 'key budget', 'budget exceeded', 'budget reached',
  'budget limit exceeded', 'budget limit reached', 'spend limit exceeded', 'spend limit reached',
  'spending limit exceeded', 'spending limit reached',
]
const PROVIDER_CREDIT_PHRASES = ['insufficient credits', 'credit balance', 'more credits', 'out of credits']
const PROVIDER_DOWN_PHRASES = ['connection error', 'request timed out', 'econnrefused', 'econnreset', 'socket hang up', 'fetch failed']
const STATUS_AT_START = /^API Error:? ?([0-9]{3})(?![0-9])/
const API_ERROR_AUTH = /api error:? 40[13](?![0-9])/i
const API_ERROR_5XX = /api error:? 5[0-9]{2}(?![0-9])/i

/** The value of a `limit_source` field: the whole word, checked to be `openrouter_` and lower case. */
function limitSource(line: string): string | null {
  const m = LIMIT_SOURCE.exec(line)
  if (!m) return null
  const word = m[1]!
  const tail = word.slice('openrouter_'.length)
  if (!/^[a-z_]+$/.test(tail)) return null
  return 'openrouter_' + tail
}

type Facts = {
  line: string
  low: string
  text: string
  error: string | null
  apiError: string | null
  status: number | null
  info: Info | null
  rawInfo: Record<string, unknown> | null
  transient: boolean
  builtIn: boolean
  at: number
}

function readProvider(f: Facts): ErrorReading | null {
  const { line, low, text, error, at } = f
  let status = f.status
  if (status === null) {
    const m = STATUS_AT_START.exec(line)
    if (m) status = Number(m[1])
  }
  const source = limitSource(line)

  if (source === 'openrouter_in_flight_budget' || (source === null && hasWords(low, 'in-flight budget'))) {
    return providerReading('limited', 'warn', text, readProviderReset(line, f.rawInfo, at) ?? at + MINUTE)
  }
  if ((source !== null && BUDGET_SOURCES.includes(source)) || (source === null && hasAnyWords(low, BUDGET_PHRASES))) {
    return { ...providerReading('credit_out', 'error', text, null), budget: true }
  }
  if (source === 'openrouter_credits') return providerReading('credit_out', 'error', text, null)
  if (status === 402 || error === 'billing_error' || hasAny(low, PROVIDER_CREDIT_PHRASES)) {
    return providerReading('credit_out', 'error', text, null)
  }
  if (status === 429 || error === 'rate_limit' || line.includes('API Error 429') || line.includes('API Error: 429')) {
    return providerReading('limited', 'warn', text, readProviderReset(line, f.rawInfo, at))
  }
  if (
    status === 401 || status === 403 ||
    error === 'authentication_failed' || error === 'oauth_org_not_allowed' ||
    hasWords(low, 'authentication_error') || hasWords(low, 'permission_error') ||
    startsAnyWords(low, ['invalid api key', 'failed to authenticate', 'please run /login']) ||
    API_ERROR_AUTH.test(line)
  ) {
    return providerReading('key_refused', 'error', text, null)
  }
  if (
    error === 'overloaded' || error === 'server_error' || (status !== null && status >= 500) ||
    hasWords(low, 'overloaded') || API_ERROR_5XX.test(line) || hasAny(low, PROVIDER_DOWN_PHRASES)
  ) {
    return providerReading('unreachable_now', 'warn', text, null)
  }
  return null
}

// ---------------------------------------------------------------------------------------------
// A limit refusal (row 2) and the built-in limit

const OUT_OF_CREDIT_LINES = ["you're out of usage credits", "you're out of extra usage", 'your org is out of usage']
const QUOTA_LINES = [
  "you've hit your ", "you've reached your ",
  ...OUT_OF_CREDIT_LINES,
  "your seat type doesn't include",
  'your usage allocation has been disabled',
  "your group's usage limit is set to $0",
  'claude ai usage limit reached',
]
const CREDITS_ONLY = /^(?:fable|haiku|mythos|opus|sonnet)(?: [^·\r\n]{0,40})? requires usage credits\./i
const FAMILY_LIMIT = /^(?:fable|haiku|mythos|opus|sonnet) limit$/i

const TYPE_WORDS: Record<string, string> = {
  five_hour: 'session limit',
  seven_day: 'weekly limit',
  seven_day_opus: 'Opus limit',
  seven_day_sonnet: 'Sonnet limit',
  seven_day_overage_included: 'Fable limit',
  overage: 'usage credit limit',
}

/** The label the line names after "You've hit your " / "You've reached your " (upper-case Y). */
function lineLabel(line: string, low: string): string | null {
  if (line[0] !== 'Y') return null
  let start: number
  if (low.startsWith("you've hit your ")) start = "you've hit your ".length
  else if (low.startsWith("you've reached your ")) start = "you've reached your ".length
  else return null
  let end = start
  const limit = start + 61
  while (end < line.length && end < limit) {
    const c = line[end]!
    if (c === '\n' || c === '\r' || line.startsWith(' · ', end)) break
    end++
  }
  if (end - start > 60) return null
  const label = line.slice(start, end).trim()
  return label === '' ? null : label
}

function builtInLimit(f: Facts, oldSeconds: number | null): ErrorReading {
  const { line, low, text, info, at } = f
  const odr = info?.overageDisabledReason ?? null
  const rlt = info?.rateLimitType ?? null
  const outOfCreditLine = startsAny(low, OUT_OF_CREDIT_LINES)

  let label = lineLabel(line, low)
  if (label === null) {
    if (outOfCreditLine || odr === 'out_of_credits') label = 'usage credits'
    else if (rlt !== null && Object.hasOwn(TYPE_WORDS, rlt)) label = TYPE_WORDS[rlt]!
  }

  const outOfCredit = odr === 'out_of_credits' || outOfCreditLine
  const capText = label !== null ? fold(label) : low
  const spendCap =
    !outOfCredit &&
    (odr === 'org_level_disabled_until' || odr === 'org_spend_cap_reached' ||
      hasAny(capText, ['spend limit', 'shared budget', 'usage limit is set to $0', 'monthly usage limit']))

  let window: LimitWindowName
  const lowLabel = label !== null ? fold(label) : null
  if (outOfCredit || spendCap) window = 'prepaid'
  else if (rlt === 'five_hour') window = 'short_window'
  else if (rlt === 'seven_day') window = 'weekly_window'
  else if (rlt === 'overage') window = 'prepaid'
  else if (rlt !== null && rlt.startsWith('seven_day_')) window = 'model'
  else if (lowLabel === 'weekly limit') window = 'weekly_window'
  else if (label !== null && FAMILY_LIMIT.test(label)) window = 'model'
  else if (lowLabel !== null && hasAny(lowLabel, ['credit', 'spend', 'budget', 'monthly'])) window = 'prepaid'
  else window = 'short_window'

  let resetsAt: number | null = null
  if (oldSeconds !== null) resetsAt = oldSeconds * 1000
  else {
    const secs = window === 'prepaid' ? (info?.overageResetsAt ?? info?.resetsAt ?? null) : (info?.resetsAt ?? null)
    resetsAt = secs !== null ? secs * 1000 : readResetsPhrase(line, at)
  }

  const os = info?.overageStatus ?? null
  const usingCredits =
    !outOfCredit && !spendCap && info?.isUsingOverage === true &&
    (os === null || os === 'allowed' || os === 'allowed_warning')

  const noCredit = outOfCredit || spendCap
  const reason: AccountReasonName | null = outOfCredit ? 'credit_spent' : spendCap ? 'spend_limit' : null
  const shownLabel =
    label ?? (window === 'short_window' ? 'session limit' : window === 'weekly_window' ? 'weekly limit' : 'usage limit')

  return {
    kind: noCredit ? 'credit_out' : usingCredits ? null : window === 'model' ? 'model' : 'cap_hit',
    tone: 'warn',
    text,
    account: {
      state: noCredit ? 'credit_out' : 'capped',
      reason,
      limit: { bucket: window, caption: shownLabel, refillTime: resetsAt, wakeTime: null, onCredits: usingCredits },
    },
    provider: null,
    resetsAt,
    check: false,
  }
}

function readLimitRefusal(f: Facts): ErrorReading | null {
  const { line, low, text, error, apiError, status, info, transient, builtIn } = f
  const creditsOnly = CREDITS_ONLY.test(line)
  const quota = apiError === 'usage_limit_reached' || info?.status === 'rejected' || startsAny(low, QUOTA_LINES)
  if (!(error === 'rate_limit' || status === 429 || quota || creditsOnly)) return null

  if (apiError === 'model_requires_usage_credits' || apiError === 'long_context_credits_required' || creditsOnly) {
    return { kind: 'model', tone: 'warn', text, account: null, provider: null, resetsAt: null, check: false }
  }
  if (transient || hasAny(low, ['not your usage limit', 'request rejected (429)'])) return notice('warn', text)
  if (!builtIn) {
    const resetsAt = info?.resetsAt != null ? info.resetsAt * 1000 : readResetsPhrase(line, f.at)
    return providerReading('limited', 'warn', text, resetsAt)
  }
  if (!quota) return notice('warn', text)
  const old = OLD_FORM.exec(line)
  let oldSeconds: number | null = null
  if (old) {
    const n = Number(old[1])
    if (Number.isFinite(n)) oldSeconds = n
  }
  return builtInLimit(f, oldSeconds)
}

// ---------------------------------------------------------------------------------------------
// The reading

const LOGIN_STARTS = [
  'not logged in', 'login expired', 'oauth token revoked', 'oauth token has been revoked', 'invalid api key',
  'please run /login', 'failed to authenticate',
]
const EXPIRED_PHRASES = ['login expired', 'session expired', 'expired and could not be refreshed', 'token expired', 'token has expired']
const CREDIT_PHRASES = ['credit balance', 'insufficient credits', 'more credits']

export function readApiError(e: ApiErrorFacts): ErrorReading {
  const line = typeof e.text === 'string' ? e.text.trim() : ''
  const low = fold(line)
  const error = readString(e.error)
  const apiError = readString(e.apiError)
  const status = readNumber(e.status)
  const rawInfo = isPlainObject(e.rateLimitInfo) ? e.rateLimitInfo : null
  const f: Facts = {
    line,
    low,
    text: shownText(line, error, status),
    error,
    apiError,
    status,
    info: readInfo(rawInfo),
    rawInfo,
    transient: e.transient === true,
    builtIn: e.builtIn === true,
    at: typeof e.at === 'number' && Number.isFinite(e.at) ? e.at : 0,
  }
  const { text, builtIn } = f

  // 1. Another provider's own trouble.
  if (!builtIn) {
    const r = readProvider(f)
    if (r) return r
  }

  // 2. A limit refusal.
  const limit = readLimitRefusal(f)
  if (limit) return limit

  // 3. Signed out.
  if (error === 'authentication_failed' || startsAnyWords(low, LOGIN_STARTS)) {
    if (!builtIn) return providerReading('key_refused', 'error', text, null)
    const reason: AccountReasonName = hasAny(low, EXPIRED_PHRASES)
      ? 'lapsed'
      : low.includes('revoked')
        ? 'withdrawn'
        : hasAny(low, ['not logged in', 'authentication required'])
          ? 'signed_out'
          : 'turned_down'
    return {
      kind: 'logged_out', tone: 'error', text, account: { state: 'signed_out', reason, limit: null },
      provider: null, resetsAt: null, check: true,
    }
  }

  // 4. The organisation doesn't allow this sign-in.
  if (error === 'oauth_org_not_allowed') {
    if (!builtIn) return providerReading('key_refused', 'error', text, null)
    return {
      kind: 'plan_absent', tone: 'error', text, account: { state: 'plan_absent', reason: 'org_blocked', limit: null },
      provider: null, resetsAt: null, check: true,
    }
  }

  // 5. On hold.
  if (error === 'account_on_hold' || startsAnyWords(low, ['your account is on hold'])) {
    return {
      kind: 'paused_now', tone: 'error', text, account: { state: 'paused_now', reason: null, limit: null },
      provider: null, resetsAt: null, check: false,
    }
  }

  // 6. A model the plan doesn't include.
  if (low.startsWith('claude opus is not available with the claude pro plan')) {
    return { kind: 'model', tone: 'warn', text, account: null, provider: null, resetsAt: null, check: builtIn }
  }

  // 7. No credit.
  const creditPhrase = hasAny(low, CREDIT_PHRASES)
  if (
    error === 'billing_error' ||
    (!builtIn && (status === 402 || creditPhrase)) ||
    (builtIn && creditPhrase && error !== 'server_error')
  ) {
    if (!builtIn) return providerReading('credit_out', 'error', text, null)
    return {
      kind: 'credit_out', tone: 'error', text, account: { state: 'credit_out', reason: 'prepaid_credit', limit: null },
      provider: null, resetsAt: null, check: false,
    }
  }

  // 8. Only a notice.
  return notice(error === 'overloaded' ? 'warn' : 'error', text)
}
