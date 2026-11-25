import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError } from '../../../src/blockers/api-error.ts'
import type { ApiErrorFacts, ErrorReading } from '../../../src/blockers/types.ts'
import { built, other, AT, HOUR, DAY } from './helpers.ts'

const S = (ms: number) => Math.floor(ms / 1000)

test('change 2: a usage-limit error reads into limit, limited and the five_hour / seven_day windows', () => {
  const info = { status: 'rejected', rateLimitType: 'five_hour', resetsAt: S(AT + 2 * HOUR) }
  const t = "You've hit your session limit · resets 2pm"
  const r = readApiError(built({ text: t, error: 'rate_limit', rateLimitInfo: info }))
  assert.deepEqual(r, {
    kind: 'limit', tone: 'warn', text: t,
    account: {
      state: 'limited', reason: null,
      limit: { window: 'five_hour', label: 'session limit', resetsAt: AT + 2 * HOUR, autoResumeAt: null, usingCredits: false },
    },
    provider: null, resetsAt: AT + 2 * HOUR, check: false,
  })
  assert.deepEqual(Object.keys(r.account!.limit!).sort(), ['autoResumeAt', 'label', 'resetsAt', 'usingCredits', 'window'])

  const w = readApiError(built({ text: '', error: 'rate_limit', rateLimitInfo: { status: 'rejected', rateLimitType: 'seven_day', resetsAt: S(AT + 3 * DAY) } }))
  assert.deepEqual(w, {
    kind: 'limit', tone: 'warn', text: 'API Error: rate_limit',
    account: {
      state: 'limited', reason: null,
      limit: { window: 'seven_day', label: 'weekly limit', resetsAt: AT + 3 * DAY, autoResumeAt: null, usingCredits: false },
    },
    provider: null, resetsAt: AT + 3 * DAY, check: false,
  })

  // paying from credits: usingCredits true, still the five_hour window
  const p = readApiError(built({ text: "You've hit your session limit", error: 'rate_limit', rateLimitInfo: { status: 'rejected', rateLimitType: 'five_hour', isUsingOverage: true } }))
  assert.deepEqual([p.kind, p.account?.state, p.account?.limit?.window, p.account?.limit?.usingCredits], [null, 'limited', 'five_hour', true])
})

test("change 2: a provider's credit error reads into no_credit; a refused key into bad_key", () => {
  const t = 'API Error: 402 Insufficient credits'
  // another provider's reading has kind 'provider' (SPEC row 1, unchanged); its condition is no_credit
  assert.deepEqual(readApiError(other({ text: t, status: 402 })), {
    kind: 'provider', tone: 'error', text: t, account: null, provider: 'no_credit', resetsAt: null, check: false,
  })
  const b = '{"limit_source":"openrouter_key_limit"}'
  assert.deepEqual(readApiError(other({ text: b })), {
    kind: 'provider', tone: 'error', text: b, account: null, provider: 'no_credit', resetsAt: null, check: false, budget: true,
  })
  // the same credit error on the built-in account: kind no_credit, account no_credit / api_credit
  const k = readApiError(built({ text: 'Your credit balance is too low', error: 'billing_error' }))
  assert.deepEqual([k.kind, k.account?.state, k.account?.reason, k.provider], ['no_credit', 'no_credit', 'api_credit', null])

  const key = 'API Error: 401 {"type":"authentication_error"}'
  assert.deepEqual(readApiError(other({ text: key })), {
    kind: 'provider', tone: 'error', text: key, account: null, provider: 'bad_key', resetsAt: null, check: false,
  })
  assert.equal(readApiError(other({ text: 'x', status: 503 })).provider, 'down')
})

test('change 2: a sign-in error reads into logged_out with a reason from the old set', () => {
  const cases: [string, string][] = [
    ['Login expired · Please run /login', 'expired'],
    ['OAuth token has been revoked · Please run /login', 'revoked'],
    ['Not logged in · Please run /login', 'not_logged_in'],
    ['Invalid API key · Please run /login', 'rejected'],
  ]
  for (const [t, reason] of cases) {
    assert.deepEqual(readApiError(built({ text: t })), {
      kind: 'logged_out', tone: 'error', text: t, account: { state: 'logged_out', reason, limit: null },
      provider: null, resetsAt: null, check: true,
    }, t)
  }
  const g = readApiError(built({ text: 'x', error: 'oauth_org_not_allowed' }))
  assert.deepEqual([g.kind, g.account?.state, g.account?.reason], ['no_subscription', 'no_subscription', 'org_disabled'])
  const h = readApiError(built({ text: 'x', error: 'account_on_hold' }))
  assert.deepEqual([h.kind, h.account?.state], ['on_hold', 'on_hold'])
})

// Every word and field name Change 1 introduced (CHANGE-2.md's list).
const CHANGE1_WORDS = new Set([
  'cause', 'content', 'refillTime', 'wakeTime', 'pickUp',
  'condition', 'moment', 'actor', 'canAbort', 'canSchedule', 'because', 'scheduled', 'inactive', 'this_app',
  'bucket', 'caption', 'onCredits', 'short_window', 'weekly_window', 'prepaid',
  'cap_hit', 'backend', 'credit_out', 'plan_absent', 'paused_now',
  'fine', 'capped', 'signed_out', 'unclear',
  'lapsed', 'withdrawn', 'turned_down', 'over', 'trial_over', 'lowered', 'org_blocked', 'credit_spent', 'spend_limit', 'prepaid_credit',
  'key_refused', 'unreachable_now',
  'called_off', 'way_off', 'again_said', 'quit', 'suspended', 'no_refill',
])

// Every key, and every word value except the shown text (which is the input line itself).
function wordsOf(v: unknown, out: string[], key = ''): string[] {
  if (typeof v === 'string') { if (key !== 'text') out.push(v) }
  else if (v !== null && typeof v === 'object') {
    for (const [k, x] of Object.entries(v)) { out.push(k); wordsOf(x, out, k) }
  }
  return out
}

test('change 2: no reading of any test input holds a word of the Change 1 sets', () => {
  const R = (o: Record<string, unknown>) => ({ status: 'rejected', ...o })
  const inputs: ApiErrorFacts[] = [
    // limits, every window and reason
    ...['five_hour', 'seven_day', 'seven_day_opus', 'seven_day_sonnet', 'seven_day_overage_included', 'overage', 'seven_day_other'].map(rlt =>
      built({ text: '', error: 'rate_limit', rateLimitInfo: R({ rateLimitType: rlt, resetsAt: S(AT + HOUR), overageResetsAt: S(AT + DAY) }) })),
    built({ text: "You're out of usage credits", apiError: 'usage_limit_reached' }),
    built({ text: "You've hit your limit", rateLimitInfo: R({ overageDisabledReason: 'org_spend_cap_reached' }) }),
    built({ text: "You've hit your limit", rateLimitInfo: R({ overageDisabledReason: 'org_level_disabled_until' }) }),
    built({ text: "Your group's usage limit is set to $0" }),
    built({ text: "You've hit your monthly usage limit" }),
    built({ text: "You've hit your Opus limit · resets 3pm (UTC)" }),
    built({ text: "You've hit your weekly limit" }),
    built({ text: 'Claude AI usage limit reached|1795000000' }),
    built({ text: "You've hit your session limit", rateLimitInfo: R({ rateLimitType: 'five_hour', isUsingOverage: true, overageStatus: 'allowed_warning' }) }),
    built({ text: 'Opus 4.7 requires usage credits.' }),
    built({ text: 'x', apiError: 'long_context_credits_required', status: 429 }),
    built({ text: 'x', status: 429 }),
    built({ text: 'x', status: 429, transient: true }),
    // rows 3–8 on both
    ...[built, other].flatMap(mk => [
      mk({ text: 'Login expired' }), mk({ text: 'OAuth token revoked' }), mk({ text: 'Not logged in' }),
      mk({ text: 'Failed to authenticate' }), mk({ text: 'x', error: 'authentication_failed' }),
      mk({ text: 'x', error: 'oauth_org_not_allowed' }), mk({ text: 'x', error: 'account_on_hold' }),
      mk({ text: 'Claude Opus is not available with the Claude Pro plan' }),
      mk({ text: 'Your credit balance is too low', error: 'billing_error' }),
      mk({ text: 'API Error: 529 Overloaded', error: 'overloaded' }), mk({ text: 'something else' }),
    ]),
    // another provider's table
    other({ text: '{"limit_source":"openrouter_in_flight_budget"}' }),
    other({ text: '{\\"limit_source\\":\\"openrouter_workspace_budget\\"}' }),
    other({ text: 'spend limit reached' }),
    other({ text: '{"limit_source":"openrouter_credits"}' }),
    other({ text: 'API Error: 402 out of credits' }),
    other({ text: 'API Error: 429 retry-after: 30' }),
    other({ text: 'x', error: 'rate_limit', rateLimitInfo: { resetsAt: S(AT + HOUR) } }),
    other({ text: 'API Error: 403 permission_error' }),
    other({ text: 'API Error: 503 connection error' }),
  ]
  for (const f of inputs) {
    const r: ErrorReading = readApiError(f)
    for (const w of wordsOf(r, [])) assert.ok(!CHANGE1_WORDS.has(w), `${JSON.stringify(f.text)} → ${w}`)
  }
})
