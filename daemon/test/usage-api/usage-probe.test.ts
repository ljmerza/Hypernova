// Looks at the plan's usage through probeAllowance: first the SDK's usage call (always a stand-in
// runner here), then, when that gives no full reading, the stand-in Claude Code screen in a hidden
// terminal. One server, one meter: the tests run in order and each builds on the meter the last left.
//
// Order matters: A5 runs on a fresh meter, and A18 runs before any screen look, so that the only
// reading newer than its answer is the status line's (the screen's readings are newer than an
// answer's `at`, which is SNAPSHOT_MS in the past, and would otherwise hide what A18 proves).

import { after, beforeEach, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { join } from 'node:path'
import { ccTime, forgetScreenRun, hourAhead, makeScratch, prepareLooks, removeScratch, screenStarted } from './helpers/scratch.ts'

// The environment first, then the product.
const scratch = makeScratch('probe')
const looks = prepareLooks(
  scratch,
  join(import.meta.dirname, '..', 'fixtures', 'usage-api-screens'),
  join(import.meta.dirname, '..', 'fixtures', 'fake-claude-usage.mjs'),
)

const hub = await import('../../src/hub.ts')
const api = await import('../../src/usage-api.ts')
const probe = await import('../../src/usage-probe.ts')

after(() => {
  api.useUsageApi(null)
  removeScratch(scratch)
})

beforeEach(() => {
  forgetScreenRun(looks)
})

const LOOK_TIMEOUT = 90_000
const USAGE = 'usage_EXPERIMENTAL_MAY_CHANGE_DO_NOT_RELY_ON_THIS_API_YET'

/** What the screen (weeks.txt) shows for the model weeks, in order. */
const SCREEN_MODELS = [
  { caption: 'Sonnet', percentUsed: 3 },
  { caption: 'Opus', percentUsed: 22 },
]

/** Puts in a runner whose query object's usage method answers `answer`; returns the options of each call. */
function answerWith(answer: unknown): unknown[] {
  const calls: unknown[] = []
  const query = {
    [USAGE]: async (opts: unknown) => {
      calls.push(opts)
      return structuredClone(answer)
    },
  }
  api.useUsageApi(async (_cwd, _env, work) => work(query as never))
  return calls
}

function runnerThrows(): void {
  api.useUsageApi(async () => {
    throw new Error('stand-in: the SDK process could not start')
  })
}

/** perLlm reduced to what the screen and the answer both give: caption and percent. */
function modelWeeks(): { caption: string; percentUsed: number }[] {
  const m = hub.getAllowance()
  assert.ok(Array.isArray(m.perLlm), `perLlm should be a list: ${JSON.stringify(m.perLlm)}`)
  return m.perLlm.map((w) => ({ caption: w.caption, percentUsed: w.percentUsed }))
}

/** The meter as plain data, for comparing before and after. */
function snapshot(): Record<string, unknown> {
  return JSON.parse(JSON.stringify(hub.getAllowance()))
}

// ---------------------------------------------------------------------------------------------------
// Answers (fresh numbers)

const WEEK_RESET = hourAhead(3 * 24 + 5)
const KESTREL_RESET = hourAhead(5 * 24 + 2)

/** Like A1: no five-hour window, the week, one model of its own. */
const noFiveAnswer = {
  subscription_type: 'max',
  rate_limits_available: true,
  rate_limits: {
    five_hour: null,
    seven_day: { utilization: 52.6, resets_at: ccTime(WEEK_RESET, '321') },
    seven_day_sonnet: null,
    seven_day_opus: null,
    model_scoped: [{ display_name: 'Kestrel 2', utilization: 19.4, resets_at: ccTime(KESTREL_RESET, '654') }],
    prepaid_window: null,
  },
  session: { id: 'probe-a5' },
  behaviors: null,
}

/** A full reading with a five-hour window, a Sonnet week and a model of its own. */
function fullAnswer(week: number): Record<string, unknown> {
  return {
    subscription_type: 'max',
    rate_limits_available: true,
    rate_limits: {
      five_hour: { utilization: 11.1, resets_at: ccTime(hourAhead(2)) },
      seven_day: { utilization: week, resets_at: ccTime(WEEK_RESET) },
      seven_day_sonnet: { utilization: 6.5, resets_at: ccTime(hourAhead(4 * 24)) },
      seven_day_opus: null,
      model_scoped: [{ display_name: 'Kestrel 2', utilization: 23.8, resets_at: ccTime(KESTREL_RESET) }],
    },
    behaviors: null,
  }
}

const rateLimitsNull = { subscription_type: 'max', rate_limits_available: true, rate_limits: null, behaviors: null }

// ---------------------------------------------------------------------------------------------------

describe('a look through the usage call', () => {
  test('A5: a full answer goes to the meter with no screen started, the call made once with skipBehaviors', { timeout: LOOK_TIMEOUT }, async () => {
    const calls = answerWith(noFiveAnswer)
    const before = Date.now()
    const got = await probe.probeAllowance('test: A5')
    const now = Date.now()

    assert.equal(got, true)
    assert.equal(calls.length, 1, 'the usage method was called exactly once')
    assert.deepEqual(calls[0], { skipBehaviors: true })
    assert.equal(screenStarted(looks), false, 'Claude Code was not started in a terminal')

    const m = hub.getAllowance()
    assert.equal(m.comesFrom, 'from_anthropic')
    assert.equal(m.shortWindow, null)
    assert.ok(m.weeklyWindow, 'the week is there')
    assert.equal(m.weeklyWindow.percentUsed, 52)
    assert.deepEqual(modelWeeks(), [{ caption: 'Kestrel 2', percentUsed: 19 }])
    assert.equal(m.perModelOld, false)
    assert.deepEqual(m.sampler, { success: true, beganTime: null })

    const latest = now - api.SNAPSHOT_MS
    const earliest = before - api.SNAPSHOT_MS
    for (const [name, t] of [['perModelSeenTime', m.perModelSeenTime], ['seenTime', m.seenTime]] as const) {
      assert.equal(typeof t, 'number', `${name} is a time`)
      assert.ok(Number(t) <= latest, `${name} ${t} is at most the real time less SNAPSHOT_MS (${latest})`)
      assert.ok(Number(t) >= earliest, `${name} ${t} is no earlier than the look less SNAPSHOT_MS (${earliest})`)
    }
  })

  test('A18: a status line newer than an answer is not overruled by it', { timeout: LOOK_TIMEOUT }, async () => {
    const week = hub.getAllowance().weeklyWindow
    assert.ok(week, 'the week is known from the look before')
    const reset = week.refillTime

    hub.offerAllowance(null, { percentUsed: 71, refillTime: reset }, Date.now() + 2_000)
    assert.equal(hub.getAllowance().weeklyWindow?.percentUsed, 71, 'the status line set the week')

    const answer = fullAnswer(70)
    ;(answer.rate_limits as Record<string, unknown>).seven_day = { utilization: 70, resets_at: ccTime(reset) }
    const calls = answerWith(answer)
    assert.equal(await probe.probeAllowance('test: A18'), true)
    assert.equal(calls.length, 1, 'the answer was asked for')
    assert.equal(screenStarted(looks), false, 'the answer was a full reading: no screen')

    assert.equal(hub.getAllowance().weeklyWindow?.percentUsed, 71)
  })

  test('A16: a screen with no model weeks keeps the known ones, marked out of date, their time unchanged', { timeout: LOOK_TIMEOUT }, async () => {
    answerWith(fullAnswer(48))
    assert.equal(await probe.probeAllowance('test: A16 first look'), true)
    const models = modelWeeks()
    const seen = hub.getAllowance().perModelSeenTime
    assert.ok(models.length > 0, 'the good look gave model weeks')

    forgetScreenRun(looks)
    const calls = answerWith(rateLimitsNull)
    process.env.FAKE_USAGE_SCREEN = looks.noBreakdownScreen
    try {
      await probe.probeAllowance('test: A16 second look')
    } finally {
      process.env.FAKE_USAGE_SCREEN = looks.weeksScreen
    }
    assert.equal(calls.length, 1, 'the call was tried first')
    assert.equal(screenStarted(looks), true, 'the screen was read')

    const m = hub.getAllowance()
    assert.deepEqual(modelWeeks(), models)
    assert.equal(m.perModelSeenTime, seen)
    assert.equal(m.perModelOld, true)
    assert.ok(m.weeklyWindow, 'the week is still there')
  })

  test('A6: the meter has the same keys after a look at the screen as after a look through the call', { timeout: LOOK_TIMEOUT }, async () => {
    answerWith(fullAnswer(49))
    assert.equal(await probe.probeAllowance('test: A6 call'), true)
    assert.equal(screenStarted(looks), false)
    const callKeys = Object.keys(hub.getAllowance()).sort()

    runnerThrows()
    assert.equal(await probe.probeAllowance('test: A6 screen'), true)
    assert.equal(screenStarted(looks), true, 'the screen was read')
    assert.deepEqual(Object.keys(hub.getAllowance()).sort(), callKeys)
  })
})

describe('when the call gives no full reading, the screen is read', () => {
  async function screenLook(label: string): Promise<void> {
    assert.equal(await probe.probeAllowance(`test: ${label}`), true)
    assert.equal(screenStarted(looks), true, 'Claude Code was started in the hidden terminal')
    assert.deepEqual(modelWeeks(), SCREEN_MODELS)
  }

  test('A8: the runner throws', { timeout: LOOK_TIMEOUT }, async () => {
    runnerThrows()
    await screenLook('A8')
  })

  test('A9: the query object has no usage method', { timeout: LOOK_TIMEOUT }, async () => {
    let starts = 0
    api.useUsageApi(async (_cwd, _env, work) => {
      starts += 1
      return work({ interrupt: async () => {} } as never)
    })
    await screenLook('A9')
    assert.ok(starts <= 1, 'the process was started at most once')
  })

  test('A10: the call answers rate_limits null', { timeout: LOOK_TIMEOUT }, async () => {
    const calls = answerWith(rateLimitsNull)
    await screenLook('A10')
    assert.equal(calls.length, 1)
  })

  test('A11: the call answers rate_limits of the wrong shape', { timeout: LOOK_TIMEOUT }, async () => {
    const calls = answerWith({ ...fullAnswer(50), rate_limits: 'unavailable' })
    await screenLook('A11')
    assert.equal(calls.length, 1)
  })

  test('A12: the call answers a reading with no model_scoped', { timeout: LOOK_TIMEOUT }, async () => {
    const answer = fullAnswer(51)
    delete (answer.rate_limits as Record<string, unknown>).model_scoped
    const calls = answerWith(answer)
    await screenLook('A12')
    assert.equal(calls.length, 1)
  })
})

describe('when neither way gives a reading', () => {
  test('A17: the look resolves false and the meter keeps what it knew', { timeout: LOOK_TIMEOUT }, async () => {
    answerWith(fullAnswer(53))
    assert.equal(await probe.probeAllowance('test: A17 good look'), true)
    const before = snapshot()

    runnerThrows()
    const bin = process.env.CLAUDE_BIN
    const path = process.env.PATH
    process.env.CLAUDE_BIN = join(scratch.root, 'no-such-dir', 'no-such-program')
    process.env.PATH = ''
    let got: boolean
    try {
      got = await probe.probeAllowance('test: A17 nothing works')
    } finally {
      process.env.CLAUDE_BIN = bin
      if (path === undefined) delete process.env.PATH
      else process.env.PATH = path
    }
    assert.equal(got, false)
    assert.equal(screenStarted(looks), false)

    const after = snapshot()
    assert.deepEqual(after.perLlm, before.perLlm)
    assert.deepEqual(after.weeklyWindow, before.weeklyWindow)
  })
})
