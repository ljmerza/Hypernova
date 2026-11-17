import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readProviderReset, readApiError } from '../../../src/blockers/api-error.ts'
import { readClockText } from '../../../src/blockers/times.ts'
import { AT, MIN, HOUR, DAY, WEEK, built, other } from './helpers.ts'

const S = (ms: number) => ms / 1000

// ---------------- readProviderReset ----------------

test('info.resetsAt and the bounds of a week after a minute before', () => {
  assert.equal(readProviderReset('', { resetsAt: S(AT + HOUR) }, AT), AT + HOUR)
  assert.equal(readProviderReset('', { resetsAt: String(S(AT + HOUR)) }, AT), AT + HOUR)
  // lower bound: strictly after AT - 1 minute
  assert.equal(readProviderReset('', { resetsAt: S(AT - MIN) }, AT), null)
  assert.equal(readProviderReset('', { resetsAt: S(AT - MIN + 1000) }, AT), AT - MIN + 1000)
  // upper bound: strictly before AT - 1 minute + 7 days
  assert.equal(readProviderReset('', { resetsAt: S(AT - MIN + WEEK) }, AT), null)
  assert.equal(readProviderReset('', { resetsAt: S(AT - MIN + WEEK - 1000) }, AT), AT - MIN + WEEK - 1000)
  // found but out of range answers null even with later forms present
  assert.equal(readProviderReset('retry-after: 5', { resetsAt: S(AT + 2 * WEEK) }, AT), null)
  // 0 is no value: later forms answer
  assert.equal(readProviderReset('retry-after: 5', { resetsAt: 0 }, AT), AT + 5000)
  assert.equal(readProviderReset('retry-after: 5', null, AT), AT + 5000)
})

test('X-RateLimit-Reset: seconds and ms, quotes, separators', () => {
  const s = S(AT + 10 * MIN)
  assert.equal(readProviderReset(`X-RateLimit-Reset: ${s}`, null, AT), AT + 10 * MIN)
  assert.equal(readProviderReset(`{"x-ratelimit-reset" : "${AT + 10 * MIN}"}`, null, AT), AT + 10 * MIN)
  assert.equal(readProviderReset(`{\\"X-RateLimit-Reset\\":\\"${s}\\"}`, null, AT), AT + 10 * MIN)
  assert.equal(readProviderReset(`x-ratelimit-reset=${s}`, null, AT), AT + 10 * MIN)
  // 14 digits: not the form
  assert.equal(readProviderReset(`X-RateLimit-Reset: ${AT}0`, null, AT), null)
  // bounds of the week on both sides
  assert.equal(readProviderReset(`X-RateLimit-Reset: ${AT - MIN}`, null, AT), null)
  assert.equal(readProviderReset(`X-RateLimit-Reset: ${AT - MIN + 1}`, null, AT), AT - MIN + 1)
  assert.equal(readProviderReset(`X-RateLimit-Reset: ${AT - MIN + WEEK}`, null, AT), null)
})

test('a stale X-RateLimit-Reset lets a later form answer', () => {
  const stale = S(AT - DAY)
  assert.equal(readProviderReset(`X-RateLimit-Reset: ${stale}, retry-after: 9`, null, AT), AT + 9000)
  assert.equal(readProviderReset(`X-RateLimit-Reset: ${stale}`, null, AT), null)
  // a later header that makes sense
  assert.equal(readProviderReset(`X-RateLimit-Reset: ${stale} X-RateLimit-Reset: ${S(AT + HOUR)}`, null, AT), AT + HOUR)
})

test('retry-after forms and bounds', () => {
  assert.equal(readProviderReset('Retry-After: 30', null, AT), AT + 30_000)
  assert.equal(readProviderReset('{"retry_after": 12}', null, AT), AT + 12_000)
  assert.equal(readProviderReset('{\\"retry_after\\":\\"12\\"}', null, AT), AT + 12_000)
  assert.equal(readProviderReset('please retry after 45', null, AT), AT + 45_000)
  assert.equal(readProviderReset('retry-after=7', null, AT), AT + 7000)
  assert.equal(readProviderReset('retry-after: 0, try again in 5 minutes', null, AT), null)
  assert.equal(readProviderReset('retry-after: 604799', null, AT), AT + 604_799_000)
  assert.equal(readProviderReset('retry-after: 604800', null, AT), null)
  // seven digits: not the form, so later forms answer
  assert.equal(readProviderReset('retry-after: 1234567 try again in 5s', null, AT), AT + 5000)
})

test('try again in: every unit', () => {
  const units: [string, number][] = [
    ['h', HOUR], ['hour', HOUR], ['hours', HOUR], ['m', MIN], ['min', MIN], ['mins', MIN], ['minute', MIN], ['minutes', MIN],
    ['s', 1000], ['sec', 1000], ['secs', 1000], ['second', 1000], ['seconds', 1000],
  ]
  for (const [u, ms] of units) {
    assert.equal(readProviderReset(`Please try again in 3 ${u}.`, null, AT), AT + 3 * ms, u)
    assert.equal(readProviderReset(`Try again in 3${u.toUpperCase()}`, null, AT), AT + 3 * ms, u)
  }
  assert.equal(readProviderReset('try again in 0 s', null, AT), null)
  assert.equal(readProviderReset('try again in 168 hours', null, AT), null)
  assert.equal(readProviderReset('try again in 167 hours', null, AT), AT + 167 * HOUR)
  // not a whole-word unit
  assert.equal(readProviderReset('try again in 3 ms', null, AT), null)
  assert.equal(readProviderReset('try again in 3 days', null, AT), null)
})

test('per-minute limits', () => {
  for (const t of ['tokens-per-minute', 'Requests per min', 'model-per minute exceeded', 'limit: token per-min', 'MODELS PER MINUTE']) {
    assert.equal(readProviderReset(t, null, AT), AT + MIN, t)
  }
  for (const t of ['xtokens-per-minute', 'tokens-per-minutes', 'tokens--per-minute']) {
    assert.equal(readProviderReset(t, null, AT), null, t)
  }
})

test('free models per day: the next midnight UTC, across midnight', () => {
  assert.equal(readProviderReset('Rate limit exceeded: free-models-per-day', null, AT), Date.UTC(2026, 10, 18))
  const late = Date.UTC(2026, 10, 17, 23, 59, 59)
  assert.equal(readProviderReset('free-models-per-day', null, late), Date.UTC(2026, 10, 18))
  const midnight = Date.UTC(2026, 10, 18)
  assert.equal(readProviderReset('free-models-per-day', null, midnight), Date.UTC(2026, 10, 19))
  assert.equal(readProviderReset('free-models-per-days', null, AT), null)
})

test('falls back to the resets phrase, else null', () => {
  assert.equal(readProviderReset('Limited · resets 3pm (UTC)', null, AT), Date.UTC(2026, 10, 17, 15))
  assert.equal(readProviderReset('nothing here', null, AT), null)
  assert.equal(readProviderReset(42 as unknown as string, null, AT), null)
})

// ---------------- the resets phrase ----------------

const phrase = (t: string) => readApiError(built({ text: t, rateLimitInfo: { status: 'rejected' } })).resetsAt

test('resets phrase: plain, local and with a zone', () => {
  assert.equal(phrase("You've hit your limit · resets 3pm"), readClockText('3pm', AT))
  assert.equal(phrase("You've hit your limit · resets 3pm (Europe/Berlin)"), Date.UTC(2026, 10, 17, 14))
  assert.equal(phrase("You've hit your limit · Resets 10:30am (UTC)   "), Date.UTC(2026, 10, 18, 10, 30))
})

test('resets phrase: with Your … resets', () => {
  assert.equal(phrase("You've hit your limit · Your limit resets Oct 17, 9am (UTC)"), Date.UTC(2027, 9, 17, 9))
  assert.equal(phrase("You've hit your limit · your weekly limit resets 3pm (UTC)"), Date.UTC(2026, 10, 17, 15))
  // more than 60 characters between "Your" and "resets": not the phrase
  assert.equal(phrase(`You've hit your limit · Your ${'x'.repeat(60)} resets 3pm (UTC)`), null)
  assert.equal(phrase(`You've hit your limit · Your ${'x'.repeat(59)} resets 3pm (UTC)`), Date.UTC(2026, 10, 17, 15))
})

test('resets phrase: the time ends at ·, a line break or the end', () => {
  assert.equal(phrase("You've hit your limit · resets 3pm (UTC) · upgrade"), Date.UTC(2026, 10, 17, 15))
  assert.equal(phrase("You've hit your limit · resets 3pm (UTC)\nmore"), Date.UTC(2026, 10, 17, 15))
})

test('resets phrase: a too-long or empty time is skipped for a later phrase', () => {
  assert.equal(phrase(`You've hit your limit · resets ${'z'.repeat(61)} · resets 3pm (UTC)`), Date.UTC(2026, 10, 17, 15))
  assert.equal(phrase("You've hit your limit · resets    · resets 3pm (UTC)"), Date.UTC(2026, 10, 17, 15))
  // a time of the right length that doesn't read: null, and later phrases are not tried
  assert.equal(phrase("You've hit your limit · resets soon · resets 3pm (UTC)"), null)
})

test('resets phrase: none', () => {
  assert.equal(phrase("You've hit your limit"), null)
  assert.equal(phrase("You've hit your limit resets 3pm"), null)
  assert.equal(phrase("You've hit your limit ·resets 3pm"), null)
  assert.equal(readApiError(other({ text: 'Limited', rateLimitInfo: { status: 'rejected' } })).resetsAt, null)
})
