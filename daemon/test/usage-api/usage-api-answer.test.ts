// The usage call's answer read into a look (A1 to A4), the options the SDK process starts with (A7), and
// readUsageApi's own rules (A13 to A15). No look at the screen here, so the probe isn't imported.

import { after, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { ccTime, HOUR, hourAhead, makeScratch, removeScratch, toSecond } from './helpers/scratch.ts'

// The environment first, then the product.
const scratch = makeScratch('api-answer')

const api = await import('../../src/usage-api.ts')

after(() => {
  api.useUsageApi(null)
  removeScratch(scratch)
})

// ---------------------------------------------------------------------------------------------------
// Sample answers (fresh numbers; times a few hours / days ahead of now, as Claude Code writes them)

const WEEK_RESET = hourAhead(4 * 24 + 3, 123) // ms part .123, written with microseconds .123456
const FABLE_RESET = hourAhead(5 * 24 + 9, 789)

/** A1: no five-hour window, the week, no Sonnet or Opus week, one model of its own. */
function noFiveAnswer(): Record<string, unknown> {
  return {
    subscription_type: 'max',
    rate_limits_available: true,
    rate_limits: {
      five_hour: null,
      seven_day: { utilization: 37, resets_at: ccTime(WEEK_RESET, '456') },
      seven_day_sonnet: null,
      seven_day_opus: null,
      model_scoped: [{ display_name: 'Fable 5', utilization: 14, resets_at: ccTime(FABLE_RESET, '901') }],
      overage_window: { utilization: 2, resets_at: null, colour: 'teal' },
    },
    session: { id: 'look-1', started: ccTime(Date.now() - HOUR) },
    behaviors: null,
  }
}

const FIVE_RESET = hourAhead(3) // whole hour: exact in any reading of the time
const WEEK2_RESET = hourAhead(2 * 24 + 6)
const SONNET_RESET = hourAhead(2 * 24 + 7)
const SONNET_ROW_RESET = hourAhead(6 * 24 + 1)

/** A2: a five-hour window, a Sonnet week with decimals, a model with no reset, and a lower-case `sonnet` row. */
function decimalsAnswer(): Record<string, unknown> {
  return {
    subscription_type: 'max',
    rate_limits_available: true,
    rate_limits: {
      five_hour: { utilization: 46.97, resets_at: ccTime(FIVE_RESET) },
      seven_day: { utilization: 61.5, resets_at: ccTime(WEEK2_RESET) },
      seven_day_sonnet: { utilization: 8.99, resets_at: ccTime(SONNET_RESET) },
      seven_day_opus: null,
      model_scoped: [
        { display_name: '  Haiku 7 ', utilization: 30.2, resets_at: null },
        { display_name: 'sonnet', utilization: 12.4, resets_at: ccTime(SONNET_ROW_RESET) },
      ],
    },
    session: null,
    behaviors: { quiet: true },
  }
}

/** A valid answer to break one thing in, for A4. */
function baseAnswer(): { rate_limits: Record<string, unknown> } & Record<string, unknown> {
  return {
    subscription_type: 'max',
    rate_limits_available: true,
    rate_limits: {
      five_hour: { utilization: 12, resets_at: ccTime(hourAhead(2)) },
      seven_day: { utilization: 27, resets_at: ccTime(hourAhead(3 * 24)) },
      seven_day_sonnet: null,
      seven_day_opus: null,
      model_scoped: [{ display_name: 'Opus 6', utilization: 9, resets_at: ccTime(hourAhead(3 * 24 + 1)) }],
    },
    behaviors: null,
  }
}

// ---------------------------------------------------------------------------------------------------

describe('the usage answer read into a look', () => {
  test('A1: a plan with no five-hour window gives a full reading with no five-hour window, the week and its one model', () => {
    const look = api.readAnswer(noFiveAnswer(), Date.now())
    if (!look.ok) return assert.fail(`expected a full reading, got ${JSON.stringify(look)}`)
    assert.equal(look.fiveHour, null)
    assert.equal(look.noFive, true)

    assert.ok(look.sevenDay, 'the week is there')
    assert.equal(look.sevenDay.pct, 37)
    assert.equal(typeof look.sevenDay.resetsAt, 'number', 'the week has its reset')
    assert.equal(toSecond(Number(look.sevenDay.resetsAt)), toSecond(WEEK_RESET), "the week resets at the answer's time, to the second")

    assert.equal(look.models.length, 1, `exactly one model: ${JSON.stringify(look.models)}`)
    const fable = look.models[0]
    assert.equal(fable.label, 'Fable 5')
    assert.equal(fable.pct, 14)
    assert.equal(typeof fable.resetsAt, 'number', 'the model has its own reset')
    assert.equal(toSecond(Number(fable.resetsAt)), toSecond(FABLE_RESET))
  })

  test('A2: percents are rounded down, the Sonnet week comes first from seven_day_sonnet, and a lower-case sonnet row is not listed twice', () => {
    const look = api.readAnswer(decimalsAnswer(), Date.now())
    if (!look.ok) return assert.fail(`expected a full reading, got ${JSON.stringify(look)}`)
    assert.deepEqual(look.fiveHour, { pct: 46, resetsAt: FIVE_RESET })
    assert.equal(look.noFive, false)
    assert.equal(look.sevenDay?.pct, 61)
    assert.deepEqual(
      look.models.map((m) => ({ label: m.label, pct: m.pct, resetsAt: m.resetsAt })),
      [
        { label: 'Sonnet', pct: 8, resetsAt: SONNET_RESET },
        { label: 'Haiku 7', pct: 30, resetsAt: null },
      ],
    )
  })

  test('A3: a full reading is taken as true SNAPSHOT_MS before it was asked for', () => {
    assert.equal(typeof api.SNAPSHOT_MS, 'number')
    assert.ok(api.SNAPSHOT_MS >= 0)
    const askedAt = [Date.now(), Date.UTC(2026, 10, 20, 9, 30, 15, 250)]
    for (const answer of [noFiveAnswer(), decimalsAnswer()]) {
      for (const asked of askedAt) {
        const look = api.readAnswer(answer, asked)
        if (!look.ok) return assert.fail(`expected a full reading, got ${JSON.stringify(look)}`)
        assert.equal(look.at, asked - api.SNAPSHOT_MS)
      }
    }
  })
})

describe('A4: answers that give no full reading say why', () => {
  const rl = (change: (r: Record<string, unknown>) => void) => () => {
    const a = baseAnswer()
    change(a.rate_limits)
    return a as unknown
  }
  const row = (change: (r: Record<string, unknown>) => void) =>
    rl((r) => {
      const rows = r.model_scoped as Record<string, unknown>[]
      change(rows[0])
    })

  const cases: { name: string; why: string; answer: () => unknown }[] = [
    // wrong shape
    { name: 'the answer is null', why: 'wrong shape', answer: () => null },
    { name: 'the answer is text', why: 'wrong shape', answer: () => 'rate limited, try later' },
    { name: 'the answer is a list', why: 'wrong shape', answer: () => [baseAnswer()] },
    { name: 'the answer is a number', why: 'wrong shape', answer: () => 429 },
    { name: 'rate_limits is text', why: 'wrong shape', answer: () => ({ ...baseAnswer(), rate_limits: 'none saved' }) },
    { name: 'rate_limits is a number', why: 'wrong shape', answer: () => ({ ...baseAnswer(), rate_limits: 7 }) },
    { name: 'model_scoped is text', why: 'wrong shape', answer: rl((r) => (r.model_scoped = 'Opus 6')) },
    { name: 'model_scoped is an object', why: 'wrong shape', answer: rl((r) => (r.model_scoped = { display_name: 'Opus 6', utilization: 9, resets_at: null })) },
    { name: 'a model_scoped row has no display_name', why: 'wrong shape', answer: row((m) => delete m.display_name) },
    { name: 'a model_scoped row has a number for display_name', why: 'wrong shape', answer: row((m) => (m.display_name = 6)) },
    { name: 'the week\'s utilization is text', why: 'wrong shape', answer: rl((r) => (r.seven_day = { utilization: '27', resets_at: null })) },
    { name: 'the five-hour utilization is below 0', why: 'wrong shape', answer: rl((r) => (r.five_hour = { utilization: -3, resets_at: null })) },
    { name: 'a model row\'s utilization is below 0', why: 'wrong shape', answer: row((m) => (m.utilization = -0.5)) },
    { name: 'a model row\'s utilization is text', why: 'wrong shape', answer: row((m) => (m.utilization = 'nine')) },
    { name: 'the week is text', why: 'wrong shape', answer: rl((r) => (r.seven_day = 'full')) },
    { name: 'the five-hour window is a number', why: 'wrong shape', answer: rl((r) => (r.five_hour = 12)) },
    { name: 'the Sonnet week is text', why: 'wrong shape', answer: rl((r) => (r.seven_day_sonnet = 'n/a')) },
    { name: 'the week\'s resets_at is not a time', why: 'wrong shape', answer: rl((r) => (r.seven_day = { utilization: 27, resets_at: 'next Tuesday-ish' })) },
    { name: 'a model row\'s resets_at is not a time', why: 'wrong shape', answer: row((m) => (m.resets_at = 'soon')) },
    // no plan limits
    { name: 'rate_limits_available is false', why: 'no plan limits', answer: () => ({ ...baseAnswer(), rate_limits_available: false }) },
    // rate_limits null or missing
    { name: 'rate_limits is null', why: 'rate_limits null', answer: () => ({ ...baseAnswer(), rate_limits: null }) },
    {
      name: 'rate_limits is missing',
      why: 'rate_limits null',
      answer: () => {
        const a: Record<string, unknown> = baseAnswer()
        delete a.rate_limits
        return a
      },
    },
    // no model_scoped
    { name: 'there is no model_scoped key (an answer rebuilt from saved data)', why: 'no model_scoped', answer: rl((r) => delete r.model_scoped) },
    // no number
    { name: 'a model_scoped row\'s utilization is null', why: 'no number', answer: row((m) => (m.utilization = null)) },
    // no windows
    { name: 'five_hour and seven_day are both null', why: 'no windows', answer: rl((r) => ((r.five_hour = null), (r.seven_day = null))) },
    {
      name: 'five_hour and seven_day are both missing',
      why: 'no windows',
      answer: rl((r) => {
        delete r.five_hour
        delete r.seven_day
      }),
    },
  ]

  for (const c of cases) {
    test(`${c.name}: not a reading, "${c.why}"`, () => {
      const look = api.readAnswer(c.answer(), Date.now())
      assert.equal(look.ok, false, `expected no reading, got ${JSON.stringify(look)}`)
      if (look.ok) return
      assert.equal(typeof look.why, 'string')
      assert.ok(look.why.includes(c.why), `why ${JSON.stringify(look.why)} should contain ${JSON.stringify(c.why)}`)
    })
  }
})

describe('the SDK process options', () => {
  test('A7: no setting sources, no saved transcript, the folder, the environment kept and hooks and MCP config shut out', () => {
    const env = { USAGE_TEST_MARKER: 'kept-7f3a', LANG: 'C.UTF-8' }
    const program = `${scratch.root}/bin/some-cc`
    const abort = new AbortController()
    const opts = api.queryOptions(scratch.work, env, program, abort)
    assert.deepEqual(opts.settingSources, [])
    assert.equal(opts.persistSession, false)
    assert.equal(opts.cwd, scratch.work)
    assert.equal(opts.env.USAGE_TEST_MARKER, 'kept-7f3a')
    assert.equal(opts.env.LANG, 'C.UTF-8')
    assert.deepEqual(opts.extraArgs, { settings: '{"disableAllHooks":true}', 'strict-mcp-config': null })
  })
})

describe('readUsageApi', () => {
  test('A13: a query object with no usage method fails, and the process is not started again for the second call', async () => {
    let starts = 0
    api.useUsageApi(async (_cwd, _env, work) => {
      starts += 1
      return work({ interrupt: async () => {} } as never)
    })
    const first = await api.readUsageApi(scratch.work, {}, 5_000)
    const second = await api.readUsageApi(scratch.work, {}, 5_000)
    assert.equal(first.ok, false, JSON.stringify(first))
    assert.equal(second.ok, false, JSON.stringify(second))
    assert.equal(starts, 1)
  })

  test('A13 (cont.): useUsageApi again lets the process start again', async () => {
    let starts = 0
    api.useUsageApi(async (_cwd, _env, work) => {
      starts += 1
      return work({} as never)
    })
    const look = await api.readUsageApi(scratch.work, {}, 5_000)
    assert.equal(look.ok, false)
    assert.equal(starts, 1)
  })

  test('A14: a runner that never answers times out', async () => {
    api.useUsageApi(() => new Promise<never>(() => {}))
    const look = await api.readUsageApi(scratch.work, {}, 150)
    assert.deepEqual(look, { ok: false, why: 'timed out' })
  })

  test('A15: with no stand-in runner, under node --test, nothing starts', async () => {
    api.useUsageApi(null)
    const look = await api.readUsageApi(scratch.work, {}, 5_000)
    assert.deepEqual(look, { ok: false, why: 'not_in_tests' })
  })

  test('a runner that throws gives no reading', async () => {
    api.useUsageApi(async () => {
      throw new Error('sdk process exited with code 1')
    })
    const look = await api.readUsageApi(scratch.work, {}, 5_000)
    assert.equal(look.ok, false)
  })
})

