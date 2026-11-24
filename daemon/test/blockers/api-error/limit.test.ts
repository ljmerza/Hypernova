import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError } from '../../../src/blockers/api-error.ts'
import { readClockText } from '../../../src/blockers/times.ts'
import { built, other, notice, provider, AT, HOUR, DAY } from './helpers.ts'

const S = (ms: number) => Math.floor(ms / 1000)
const MODEL = (text: string) => ({ kind: 'model', tone: 'warn', text, account: null, provider: null, resetsAt: null, check: false })

// ---------------- a limit refusal ----------------

test('model credits: both API names and a credits-only line', () => {
  for (const apiError of ['model_requires_usage_credits', 'long_context_credits_required']) {
    assert.deepEqual(readApiError(built({ text: 'Need credits', apiError, error: 'rate_limit' })), MODEL('Need credits'))
    assert.deepEqual(readApiError(built({ text: 'Need credits', apiError, status: 429 })), MODEL('Need credits'))
  }
  for (const t of ['Opus 4.7 requires usage credits.', 'sonnet requires usage credits. Turn them on', 'Fable 5 (1M context) requires usage credits.']) {
    assert.deepEqual(readApiError(built({ text: t })), MODEL(t), t)
    assert.deepEqual(readApiError(other({ text: t })), MODEL(t), t)
  }
  // not a credits-only line: unknown family, a "·" in the gap, too long a gap, no full stop
  for (const t of ['Gpt 5 requires usage credits.', 'Opus · 4 requires usage credits.', `Opus ${'x'.repeat(41)} requires usage credits.`, 'Opus requires usage credits']) {
    assert.equal(readApiError(built({ text: t })).kind, null, t)
  }
  // the API name without anything that makes it a limit refusal: not row 2
  assert.equal(readApiError(built({ text: 'x', apiError: 'model_requires_usage_credits' })).kind, null)
})

test('transient and the two not-a-quota phrases are notices', () => {
  const q = { status: 'rejected', rateLimitType: 'five_hour' }
  assert.deepEqual(readApiError(built({ text: "You've hit your session limit", transient: true, rateLimitInfo: q })), notice('warn', "You've hit your session limit"))
  assert.deepEqual(readApiError(built({ text: 'This is not your usage limit', error: 'rate_limit' })), notice('warn', 'This is not your usage limit'))
  assert.deepEqual(readApiError(built({ text: 'Request rejected (429) by server', status: 429, apiError: 'usage_limit_reached' })), notice('warn', 'Request rejected (429) by server'))
  // on another provider too (the provider table doesn't apply to a quota line with no status)
  assert.deepEqual(readApiError(other({ text: "You've hit your limit", transient: true })), notice('warn', "You've hit your limit"))
})

test("another provider's limit refusal, with and without a time", () => {
  const t = "You've hit your limit · resets 3pm (UTC)"
  assert.deepEqual(readApiError(other({ text: t })), provider('limited', 'warn', t, Date.UTC(2026, 10, 17, 15)))
  const info = { status: 'rejected', resetsAt: S(AT + 2 * HOUR) }
  assert.deepEqual(readApiError(other({ text: 'Usage refused', rateLimitInfo: info })), provider('limited', 'warn', 'Usage refused', AT + 2 * HOUR))
  // rateLimitInfo.resetsAt wins over the phrase
  assert.equal(readApiError(other({ text: t, rateLimitInfo: info })).resetsAt, AT + 2 * HOUR)
  assert.deepEqual(readApiError(other({ text: "You've hit your limit" })), provider('limited', 'warn', "You've hit your limit", null))
  assert.deepEqual(readApiError(other({ text: 'Refused', apiError: 'usage_limit_reached' })), provider('limited', 'warn', 'Refused', null))
  // a provider 429 is read by the provider table
  assert.deepEqual(readApiError(other({ text: 'slow', status: 429 })), provider('limited', 'warn', 'slow', null))
  assert.deepEqual(readApiError(other({ text: 'slow, retry-after: 20', status: 429 })), provider('limited', 'warn', 'slow, retry-after: 20', AT + 20_000))
})

test('a bare 429 on the built-in account is a notice', () => {
  assert.deepEqual(readApiError(built({ text: 'API Error: 429 Too Many Requests', status: 429 })), notice('warn', 'API Error: 429 Too Many Requests'))
  assert.deepEqual(readApiError(built({ text: 'Slow down', error: 'rate_limit' })), notice('warn', 'Slow down'))
})

// ---------------- the built-in limit ----------------

function limit(f: Parameters<typeof built>[0]) {
  return readApiError(built(f))
}

test('a whole built-in limit reading', () => {
  const t = "You've hit your session limit · resets 3pm (UTC)"
  assert.deepEqual(limit({ text: t }), {
    kind: 'cap_hit', tone: 'warn', text: t,
    account: { state: 'capped', reason: null, limit: { bucket: 'short_window', caption: 'session limit', refillTime: Date.UTC(2026, 10, 17, 15), wakeTime: null, onCredits: false } },
    provider: null, resetsAt: Date.UTC(2026, 10, 17, 15), check: false,
  })
})

test('labels from the line: both verbs, both apostrophes, cut at " · ", too long', () => {
  assert.equal(limit({ text: "You've hit your Opus limit" }).account?.limit?.caption, 'Opus limit')
  assert.equal(limit({ text: 'You’ve reached your weekly limit · resets Oct 17, 9am' }).account?.limit?.caption, 'weekly limit')
  assert.equal(limit({ text: "You've hit your   five-hour cap   · resets 3pm" }).account?.limit?.caption, 'five-hour cap')
  assert.equal(limit({ text: "You've hit your limit\nmore" }).account?.limit?.caption, 'limit')
  // 60 characters is fine, 61 is not
  const sixty = 'a'.repeat(60)
  assert.equal(limit({ text: `You've hit your ${sixty} · x` }).account?.limit?.caption, sixty)
  const long = `You've hit your ${'a'.repeat(61)} · x`
  assert.equal(limit({ text: long }).account?.limit?.caption, 'session limit')
  assert.equal(limit({ text: long, rateLimitInfo: { rateLimitType: 'seven_day' } }).account?.limit?.caption, 'weekly limit')
  // lower-case y: a quota line but no label from it
  assert.equal(limit({ text: "you've hit your Opus limit" }).account?.limit?.caption, 'session limit')
  // only spaces: no label
  assert.equal(limit({ text: "You've hit your  · resets 3pm", rateLimitInfo: { rateLimitType: 'seven_day_opus' } }).account?.limit?.caption, 'Opus limit')
})

test('labels from each rateLimitType', () => {
  const words: Record<string, [string, string]> = {
    five_hour: ['session limit', 'short_window'],
    seven_day: ['weekly limit', 'weekly_window'],
    seven_day_opus: ['Opus limit', 'model'],
    seven_day_sonnet: ['Sonnet limit', 'model'],
    seven_day_overage_included: ['Fable limit', 'model'],
    overage: ['usage credit limit', 'prepaid'],
    seven_day_haiku: ['usage limit', 'model'],
    something_else: ['session limit', 'short_window'],
  }
  for (const [type, [label, window]] of Object.entries(words)) {
    const r = limit({ text: '', rateLimitInfo: { status: 'rejected', rateLimitType: type } })
    assert.equal(r.account?.limit?.caption, label, type)
    assert.equal(r.account?.limit?.bucket, window, type)
    assert.equal(r.kind, window === 'model' ? 'model' : 'cap_hit', type)
  }
})

test('usage credits label', () => {
  for (const t of ["You're out of usage credits", 'You’re out of extra usage', 'Your org is out of usage this month']) {
    const r = limit({ text: t })
    assert.equal(r.account?.limit?.caption, 'usage credits', t)
    assert.equal(r.kind, 'credit_out')
    assert.deepEqual([r.account?.state, r.account?.reason, r.account?.limit?.bucket], ['credit_out', 'credit_spent', 'prepaid'])
  }
  const r = limit({ text: '', apiError: 'usage_limit_reached', rateLimitInfo: { overageDisabledReason: 'out_of_credits', rateLimitType: 'five_hour' } })
  assert.equal(r.account?.limit?.caption, 'usage credits')
  assert.equal(r.account?.reason, 'credit_spent')
})

test('every window row', () => {
  const w = (f: Parameters<typeof built>[0]) => limit(f).account?.limit?.bucket
  // out of credit / spending cap beat the type
  assert.equal(w({ text: "You're out of usage credits", rateLimitInfo: { rateLimitType: 'five_hour' } }), 'prepaid')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'seven_day', overageDisabledReason: 'org_spend_cap_reached' } }), 'prepaid')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'five_hour' } }), 'short_window')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'seven_day' } }), 'weekly_window')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'overage' } }), 'prepaid')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'seven_day_whatever' } }), 'model')
  assert.equal(w({ text: "You've hit your Weekly Limit" }), 'weekly_window')
  assert.equal(w({ text: "You've hit your Sonnet limit" }), 'model')
  assert.equal(w({ text: "You've hit your mythos LIMIT" }), 'model')
  assert.equal(w({ text: "You've hit your Opus 4 limit" }), 'short_window')
  for (const l of ['extra credit cap', 'spending cap', 'team budget', 'monthly cap']) {
    assert.equal(w({ text: `You've hit your ${l}` }), 'prepaid', l)
  }
  assert.equal(w({ text: "You've hit your limit" }), 'short_window')
  // the model window's kind and default label
  const r = limit({ text: "You've hit your Opus limit" })
  assert.equal(r.kind, 'model')
  assert.equal(limit({ text: '', rateLimitInfo: { status: 'rejected', rateLimitType: 'seven_day_custom' } }).account?.limit?.caption, 'usage limit')
})

test('when it lifts: credits window prefers overageResetsAt', () => {
  const info = { status: 'rejected', rateLimitType: 'overage', overageResetsAt: S(AT + 3 * DAY), resetsAt: S(AT + DAY) }
  assert.equal(limit({ text: 'x', rateLimitInfo: info }).resetsAt, AT + 3 * DAY)
  // without overageResetsAt (or 0): resetsAt
  assert.equal(limit({ text: 'x', rateLimitInfo: { ...info, overageResetsAt: 0 } }).resetsAt, AT + DAY)
  // other windows ignore overageResetsAt
  const five = { status: 'rejected', rateLimitType: 'five_hour', overageResetsAt: S(AT + 3 * DAY), resetsAt: String(S(AT + HOUR)) }
  assert.equal(limit({ text: 'x', rateLimitInfo: five }).resetsAt, AT + HOUR)
  assert.equal(limit({ text: 'x', rateLimitInfo: { ...five, resetsAt: undefined } }).resetsAt, null)
})

test('when it lifts: the very old form, then the phrase', () => {
  const r = limit({ text: 'Claude AI usage limit reached|1795000000', rateLimitInfo: { resetsAt: S(AT + HOUR) } })
  assert.equal(r.resetsAt, 1795000000_000)
  assert.equal(r.account?.limit?.refillTime, 1795000000_000)
  assert.equal(r.account?.limit?.bucket, 'short_window')
  assert.equal(r.account?.limit?.caption, 'session limit')
  // the phrase, read in local time
  const t = "You've hit your session limit · resets 3pm"
  assert.equal(limit({ text: t }).resetsAt, readClockText('3pm', AT))
  // info beats the phrase
  assert.equal(limit({ text: t, rateLimitInfo: { resetsAt: S(AT + HOUR) } }).resetsAt, AT + HOUR)
  assert.equal(limit({ text: "You've hit your session limit" }).resetsAt, null)
})

test('out of credit', () => {
  const r = limit({ text: "You're out of extra usage · resets Dec 1, 12am (UTC)", rateLimitInfo: { isUsingOverage: true } })
  assert.deepEqual(r, {
    kind: 'credit_out', tone: 'warn', text: "You're out of extra usage · resets Dec 1, 12am (UTC)",
    account: { state: 'credit_out', reason: 'credit_spent', limit: { bucket: 'prepaid', caption: 'usage credits', refillTime: Date.UTC(2026, 11, 1), wakeTime: null, onCredits: false } },
    provider: null, resetsAt: Date.UTC(2026, 11, 1), check: false,
  })
})

test('a spending cap: each reason and each phrase', () => {
  for (const odr of ['org_level_disabled_until', 'org_spend_cap_reached']) {
    const r = limit({ text: "You've hit your limit", rateLimitInfo: { overageDisabledReason: odr, rateLimitType: 'five_hour' } })
    assert.deepEqual([r.kind, r.account?.state, r.account?.reason, r.account?.limit?.bucket, r.account?.limit?.caption], ['credit_out', 'credit_out', 'spend_limit', 'prepaid', 'limit'], odr)
  }
  // phrases in the label
  for (const l of ['org Spend Limit', 'shared budget', 'Monthly usage limit']) {
    const r = limit({ text: `You've hit your ${l} · resets 3pm` })
    assert.deepEqual([r.kind, r.account?.reason, r.account?.limit?.bucket], ['credit_out', 'spend_limit', 'prepaid'], l)
  }
  // the line itself when there is no label
  const g = limit({ text: "Your group's usage limit is set to $0" })
  assert.deepEqual([g.kind, g.account?.reason, g.account?.limit?.bucket, g.account?.limit?.caption], ['credit_out', 'spend_limit', 'prepaid', 'usage limit'])
  const m = limit({ text: 'Your seat type doesn’t include this, monthly usage limit' })
  assert.equal(m.account?.reason, 'spend_limit')
  // out of credit wins over a cap
  const o = limit({ text: "You're out of usage credits", rateLimitInfo: { overageDisabledReason: 'org_spend_cap_reached' } })
  assert.equal(o.account?.reason, 'credit_spent')
  // a label that doesn't name a cap keeps the line from counting
  const n = limit({ text: "Your group's usage limit is set to $0", rateLimitInfo: { rateLimitType: 'five_hour' } })
  assert.equal(n.account?.reason, null)
})

test('paying from credits: each overageStatus case', () => {
  const base = { status: 'rejected', rateLimitType: 'five_hour', isUsingOverage: true }
  for (const overageStatus of [undefined, 'allowed', 'allowed_warning']) {
    const r = limit({ text: "You've hit your session limit", rateLimitInfo: { ...base, overageStatus } })
    assert.equal(r.kind, null, String(overageStatus))
    assert.deepEqual(r.account, { state: 'capped', reason: null, limit: { bucket: 'short_window', caption: 'session limit', refillTime: null, wakeTime: null, onCredits: true } })
  }
  const rejected = limit({ text: "You've hit your session limit", rateLimitInfo: { ...base, overageStatus: 'rejected' } })
  assert.equal(rejected.kind, 'cap_hit')
  assert.equal(rejected.account?.limit?.onCredits, false)
  // isUsingOverage must be exactly true
  assert.equal(limit({ text: "You've hit your session limit", rateLimitInfo: { ...base, isUsingOverage: 'true' } }).kind, 'cap_hit')
  // not when out of credit or a cap
  const cap = limit({ text: "You've hit your limit", rateLimitInfo: { ...base, overageDisabledReason: 'org_spend_cap_reached' } })
  assert.deepEqual([cap.kind, cap.account?.limit?.onCredits], ['credit_out', false])
})

test('every quota line', () => {
  for (const t of [
    "You've hit your limit", "You've reached your limit", "You're out of usage credits", "You're out of extra usage",
    'Your org is out of usage', "Your seat type doesn't include Claude Code", 'Your usage allocation has been disabled',
    "Your group's usage limit is set to $0", 'Claude AI usage limit reached',
  ]) {
    assert.ok(limit({ text: t }).account?.limit, t)
  }
  assert.equal(limit({ text: 'Your seat type does include' }).account, null)
})
