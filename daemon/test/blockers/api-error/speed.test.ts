import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError, readProviderReset } from '../../../src/blockers/api-error.ts'
import { AT } from './helpers.ts'

const N = 200_000

function fill(unit: string, prefix = ''): string {
  const body = unit.repeat(Math.ceil((N - prefix.length) / unit.length))
  return (prefix + body).slice(0, N)
}

const HARD: Record<string, string> = {
  dots: fill('· '),
  dotsResets: fill('· resets '),
  dotsYourResets: fill('· your resets '),
  dotsYour: fill('· Your '),
  resetsSpaces: '· resets ' + ' '.repeat(N - 10) + 'x',
  yourGap: fill('· your ' + 'r'.repeat(55) + ' '),
  resets: fill('resets '),
  apiError: fill('API Error '),
  apiErrorColon: fill('API Error: 5'),
  retryAfter: fill('retry-after'),
  retryAfterDigits: fill('retry-after: 1234567'),
  retryQuote: fill('retry_after\\" =  \\"'),
  rateReset: fill('X-RateLimit-Reset: 12345678'),
  rateResetStale: fill('X-RateLimit-Reset: 1000000000 '),
  tryAgain: fill('try again in 123456'),
  tryAgainUnit: fill('try again in 5 mi'),
  digits: fill('9'),
  spaces: 'x' + ' '.repeat(N - 2) + 'y',
  apostrophes: fill("'’"),
  hitYour: fill("You've hit your "),
  hitYourNoBreak: "You've hit your " + 'a'.repeat(N),
  limitSource: fill('"limit_source\\":  \\"openrouter_'),
  limitSourceLong: fill('"limit_source":"openrouter_' + 'a'.repeat(45)),
  words: fill('overloadedx budget exceededx in-flight budgetx '),
  perMinute: fill('tokens-per-'),
  freeModels: fill('free-models-per-dayx'),
  credits: fill('Opus ' + 'x'.repeat(39)),
  oldForm: 'Claude AI usage limit reached|' + '1'.repeat(N),
  newlines: fill('\n· resets \r'),
  requestIds: fill('request_id req_'),
}

function time(fn: () => unknown): number {
  const t0 = performance.now()
  fn()
  return performance.now() - t0
}

for (const [name, text] of Object.entries(HARD)) {
  test(`speed: ${name}`, () => {
    assert.ok(text.length >= N - 1, name)
    const facts = [
      { builtIn: true, at: AT, text, rateLimitInfo: { status: 'rejected' } },
      { builtIn: true, at: AT, text, status: 429 },
      { builtIn: false, at: AT, text },
      { builtIn: false, at: AT, text, status: 429 },
      { builtIn: false, at: AT, text, rateLimitInfo: { status: 'rejected' } },
    ]
    for (const f of facts) {
      const ms = time(() => readApiError(f))
      assert.ok(ms < 1000, `${name} readApiError took ${ms}ms`)
    }
    const ms = time(() => readProviderReset(text, null, AT))
    assert.ok(ms < 1000, `${name} readProviderReset took ${ms}ms`)
  })
}
