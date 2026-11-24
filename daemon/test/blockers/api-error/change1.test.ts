import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError } from '../../../src/blockers/api-error.ts'
import { built, other, AT, HOUR } from './helpers.ts'

const S = (ms: number) => Math.floor(ms / 1000)

test('change 1: a usage-limit error reads into the new words', () => {
  // Claude Code's own names stay on the way in: rate_limit, usage_limit_reached, rateLimitInfo, five_hour...
  const info = { status: 'rejected', rateLimitType: 'five_hour', resetsAt: S(AT + 2 * HOUR) }
  const r = readApiError(built({ text: "You've hit your session limit · resets 2pm", error: 'rate_limit', apiError: 'usage_limit_reached', rateLimitInfo: info }))
  assert.deepEqual(r, {
    kind: 'cap_hit', tone: 'warn', text: "You've hit your session limit · resets 2pm",
    account: {
      state: 'capped', reason: null,
      limit: { bucket: 'short_window', caption: 'session limit', refillTime: AT + 2 * HOUR, wakeTime: null, onCredits: false },
    },
    provider: null, resetsAt: AT + 2 * HOUR, check: false,
  })
  // no old field name is left in the limit
  assert.deepEqual(Object.keys(r.account!.limit!).sort(), ['bucket', 'caption', 'onCredits', 'refillTime', 'wakeTime'])

  // the weekly window
  const w = readApiError(built({ text: '', rateLimitInfo: { status: 'rejected', rateLimitType: 'seven_day' } }))
  assert.deepEqual([w.kind, w.account?.state, w.account?.limit?.bucket, w.account?.limit?.caption], ['cap_hit', 'capped', 'weekly_window', 'weekly limit'])

  // out of usage credits: the prepaid window, credit_out, credit_spent
  const o = readApiError(built({ text: "You're out of usage credits", apiError: 'usage_limit_reached', rateLimitInfo: { overageDisabledReason: 'out_of_credits', rateLimitType: 'five_hour' } }))
  assert.deepEqual([o.kind, o.account?.state, o.account?.reason, o.account?.limit?.bucket, o.account?.limit?.caption], ['credit_out', 'credit_out', 'credit_spent', 'prepaid', 'usage credits'])

  // a spending cap
  const c = readApiError(built({ text: "You've hit your limit", rateLimitInfo: { status: 'rejected', overageDisabledReason: 'org_spend_cap_reached' } }))
  assert.deepEqual([c.kind, c.account?.state, c.account?.reason, c.account?.limit?.bucket], ['credit_out', 'credit_out', 'spend_limit', 'prepaid'])

  // paying from credits: onCredits
  const p = readApiError(built({ text: "You've hit your session limit", rateLimitInfo: { status: 'rejected', rateLimitType: 'five_hour', isUsingOverage: true } }))
  assert.deepEqual([p.kind, p.account?.state, p.account?.limit?.onCredits], [null, 'capped', true])
})

test("change 1: a provider's credit error reads into the new words", () => {
  const t = 'API Error: 402 Insufficient credits'
  assert.deepEqual(readApiError(other({ text: t, status: 402 })), {
    kind: 'backend', tone: 'error', text: t, account: null, provider: 'credit_out', resetsAt: null, check: false,
  })
  // a budget someone set
  const b = '{"limit_source":"openrouter_key_limit"}'
  assert.deepEqual(readApiError(other({ text: b })), {
    kind: 'backend', tone: 'error', text: b, account: null, provider: 'credit_out', resetsAt: null, check: false, budget: true,
  })
  // the built-in account's credit error: credit_out with prepaid_credit
  const k = readApiError(built({ text: 'Your credit balance is too low', error: 'billing_error' }))
  assert.deepEqual([k.kind, k.account?.state, k.account?.reason, k.account?.limit, k.provider], ['credit_out', 'credit_out', 'prepaid_credit', null, null])
  // the other provider words
  assert.equal(readApiError(other({ text: 'x', status: 401 })).provider, 'key_refused')
  assert.equal(readApiError(other({ text: 'x', status: 503 })).provider, 'unreachable_now')
  assert.equal(readApiError(other({ text: 'x', status: 429 })).provider, 'limited')
})

test('change 1: the account words of the sign-in, org and hold rows', () => {
  const s = readApiError(built({ text: 'Login expired' }))
  assert.deepEqual([s.kind, s.account?.state, s.account?.reason], ['logged_out', 'signed_out', 'lapsed'])
  const g = readApiError(built({ text: 'x', error: 'oauth_org_not_allowed' }))
  assert.deepEqual([g.kind, g.account?.state, g.account?.reason], ['plan_absent', 'plan_absent', 'org_blocked'])
  const h = readApiError(built({ text: 'x', error: 'account_on_hold' }))
  assert.deepEqual([h.kind, h.account?.state], ['paused_now', 'paused_now'])
})
