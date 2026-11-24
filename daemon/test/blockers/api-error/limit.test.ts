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
    kind: 'limit', tone: 'warn', text: t,
    account: { state: 'limited', reason: null, limit: { window: 'five_hour', label: 'session limit', resetsAt: Date.UTC(2026, 10, 17, 15), autoResumeAt: null, usingCredits: false } },
    provider: null, resetsAt: Date.UTC(2026, 10, 17, 15), check: false,
  })
})

test('labels from the line: both verbs, both apostrophes, cut at " · ", too long', () => {
  assert.equal(limit({ text: "You've hit your Opus limit" }).account?.limit?.label, 'Opus limit')
  assert.equal(limit({ text: 'You’ve reached your weekly limit · resets Oct 17, 9am' }).account?.limit?.label, 'weekly limit')
  assert.equal(limit({ text: "You've hit your   five-hour cap   · resets 3pm" }).account?.limit?.label, 'five-hour cap')
  assert.equal(limit({ text: "You've hit your limit\nmore" }).account?.limit?.label, 'limit')
  // 60 characters is fine, 61 is not
  const sixty = 'a'.repeat(60)
  assert.equal(limit({ text: `You've hit your ${sixty} · x` }).account?.limit?.label, sixty)
  const long = `You've hit your ${'a'.repeat(61)} · x`
  assert.equal(limit({ text: long }).account?.limit?.label, 'session limit')
  assert.equal(limit({ text: long, rateLimitInfo: { rateLimitType: 'seven_day' } }).account?.limit?.label, 'weekly limit')
  // lower-case y: a quota line but no label from it
  assert.equal(limit({ text: "you've hit your Opus limit" }).account?.limit?.label, 'session limit')
  // only spaces: no label
  assert.equal(limit({ text: "You've hit your  · resets 3pm", rateLimitInfo: { rateLimitType: 'seven_day_opus' } }).account?.limit?.label, 'Opus limit')
})

test('labels from each rateLimitType', () => {
  const words: Record<string, [string, string]> = {
    five_hour: ['session limit', 'five_hour'],
    seven_day: ['weekly limit', 'seven_day'],
    seven_day_opus: ['Opus limit', 'model'],
    seven_day_sonnet: ['Sonnet limit', 'model'],
    seven_day_overage_included: ['Fable limit', 'model'],
    overage: ['usage credit limit', 'credits'],
    seven_day_haiku: ['usage limit', 'model'],
    something_else: ['session limit', 'five_hour'],
  }
  for (const [type, [label, window]] of Object.entries(words)) {
    const r = limit({ text: '', rateLimitInfo: { status: 'rejected', rateLimitType: type } })
    assert.equal(r.account?.limit?.label, label, type)
    assert.equal(r.account?.limit?.window, window, type)
    assert.equal(r.kind, window === 'model' ? 'model' : 'limit', type)
  }
})

test('usage credits label', () => {
  for (const t of ["You're out of usage credits", 'You’re out of extra usage', 'Your org is out of usage this month']) {
    const r = limit({ text: t })
    assert.equal(r.account?.limit?.label, 'usage credits', t)
    assert.equal(r.kind, 'no_credit')
    assert.deepEqual([r.account?.state, r.account?.reason, r.account?.limit?.window], ['no_credit', 'out_of_credits', 'credits'])
  }
  const r = limit({ text: '', apiError: 'usage_limit_reached', rateLimitInfo: { overageDisabledReason: 'out_of_credits', rateLimitType: 'five_hour' } })
  assert.equal(r.account?.limit?.label, 'usage credits')
  assert.equal(r.account?.reason, 'out_of_credits')
})

test('every window row', () => {
  const w = (f: Parameters<typeof built>[0]) => limit(f).account?.limit?.window
  // out of credit / spending cap beat the type
  assert.equal(w({ text: "You're out of usage credits", rateLimitInfo: { rateLimitType: 'five_hour' } }), 'credits')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'seven_day', overageDisabledReason: 'org_spend_cap_reached' } }), 'credits')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'five_hour' } }), 'five_hour')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'seven_day' } }), 'seven_day')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'overage' } }), 'credits')
  assert.equal(w({ text: "You've hit your limit", rateLimitInfo: { rateLimitType: 'seven_day_whatever' } }), 'model')
  assert.equal(w({ text: "You've hit your Weekly Limit" }), 'seven_day')
  assert.equal(w({ text: "You've hit your Sonnet limit" }), 'model')
  assert.equal(w({ text: "You've hit your mythos LIMIT" }), 'model')
  assert.equal(w({ text: "You've hit your Opus 4 limit" }), 'five_hour')
  for (const l of ['extra credit cap', 'spending cap', 'team budget', 'monthly cap']) {
    assert.equal(w({ text: `You've hit your ${l}` }), 'credits', l)
  }
  assert.equal(w({ text: "You've hit your limit" }), 'five_hour')
  // the model window's kind and default label
  const r = limit({ text: "You've hit your Opus limit" })
  assert.equal(r.kind, 'model')
  assert.equal(limit({ text: '', rateLimitInfo: { status: 'rejected', rateLimitType: 'seven_day_custom' } }).account?.limit?.label, 'usage limit')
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
  assert.equal(r.account?.limit?.resetsAt, 1795000000_000)
  assert.equal(r.account?.limit?.window, 'five_hour')
  assert.equal(r.account?.limit?.label, 'session limit')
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
    kind: 'no_credit', tone: 'warn', text: "You're out of extra usage · resets Dec 1, 12am (UTC)",
    account: { state: 'no_credit', reason: 'out_of_credits', limit: { window: 'credits', label: 'usage credits', resetsAt: Date.UTC(2026, 11, 1), autoResumeAt: null, usingCredits: false } },
    provider: null, resetsAt: Date.UTC(2026, 11, 1), check: false,
  })
})

test('a spending cap: each reason and each phrase', () => {
  for (const odr of ['org_level_disabled_until', 'org_spend_cap_reached']) {
    const r = limit({ text: "You've hit your limit", rateLimitInfo: { overageDisabledReason: odr, rateLimitType: 'five_hour' } })
    assert.deepEqual([r.kind, r.account?.state, r.account?.reason, r.account?.limit?.window, r.account?.limit?.label], ['no_credit', 'no_credit', 'spend_cap', 'credits', 'limit'], odr)
  }
  // phrases in the label
  for (const l of ['org Spend Limit', 'shared budget', 'Monthly usage limit']) {
    const r = limit({ text: `You've hit your ${l} · resets 3pm` })
    assert.deepEqual([r.kind, r.account?.reason, r.account?.limit?.window], ['no_credit', 'spend_cap', 'credits'], l)
  }
  // the line itself when there is no label
  const g = limit({ text: "Your group's usage limit is set to $0" })
  assert.deepEqual([g.kind, g.account?.reason, g.account?.limit?.window, g.account?.limit?.label], ['no_credit', 'spend_cap', 'credits', 'usage limit'])
  const m = limit({ text: 'Your seat type doesn’t include this, monthly usage limit' })
  assert.equal(m.account?.reason, 'spend_cap')
  // out of credit wins over a cap
  const o = limit({ text: "You're out of usage credits", rateLimitInfo: { overageDisabledReason: 'org_spend_cap_reached' } })
  assert.equal(o.account?.reason, 'out_of_credits')
  // a label that doesn't name a cap keeps the line from counting
  const n = limit({ text: "Your group's usage limit is set to $0", rateLimitInfo: { rateLimitType: 'five_hour' } })
  assert.equal(n.account?.reason, null)
})

test('paying from credits: each overageStatus case', () => {
  const base = { status: 'rejected', rateLimitType: 'five_hour', isUsingOverage: true }
  for (const overageStatus of [undefined, 'allowed', 'allowed_warning']) {
    const r = limit({ text: "You've hit your session limit", rateLimitInfo: { ...base, overageStatus } })
    assert.equal(r.kind, null, String(overageStatus))
    assert.deepEqual(r.account, { state: 'limited', reason: null, limit: { window: 'five_hour', label: 'session limit', resetsAt: null, autoResumeAt: null, usingCredits: true } })
  }
  const rejected = limit({ text: "You've hit your session limit", rateLimitInfo: { ...base, overageStatus: 'rejected' } })
  assert.equal(rejected.kind, 'limit')
  assert.equal(rejected.account?.limit?.usingCredits, false)
  // isUsingOverage must be exactly true
  assert.equal(limit({ text: "You've hit your session limit", rateLimitInfo: { ...base, isUsingOverage: 'true' } }).kind, 'limit')
  // not when out of credit or a cap
  const cap = limit({ text: "You've hit your limit", rateLimitInfo: { ...base, overageDisabledReason: 'org_spend_cap_reached' } })
  assert.deepEqual([cap.kind, cap.account?.limit?.usingCredits], ['no_credit', false])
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
