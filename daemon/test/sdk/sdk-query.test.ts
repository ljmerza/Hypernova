import assert from 'node:assert/strict'
import { describe, test } from 'node:test'
import type { Options } from '@anthropic-ai/claude-agent-sdk'
import { QuietProcessTimeoutError, withQuietProcess } from '../../src/sdk-query.ts'
import { SdkMissingError } from '../../src/sdk.ts'
import { emptyInit, fakeSdk, untilAborted } from './fake-sdk.ts'
import { settle, track } from './helpers.ts'

/** A broken rule must fail the test, not hang the suite. */
const LIMIT = { timeout: 5_000 }

const someOptions = (): Options => ({
  cwd: '/made-up/project/folder',
  env: { HN_TEST_ONLY: 'yes' },
  extraArgs: { 'made-up-flag': null, 'other-flag': 'value' },
  pathToClaudeCodeExecutable: '/made-up/never-run/cc-standin',
  persistSession: false,
  settingSources: ['user', 'project', 'local'],
})

const timeouts = () => process.getActiveResourcesInfo().filter((kind) => kind === 'Timeout').length

describe('withQuietProcess', () => {
  test('passes the options field for field with a new abort controller, and calls query once', LIMIT, async () => {
    const fake = fakeSdk()
    const options = someOptions()
    await withQuietProcess(options, 10_000, async () => 'done', fake.load)
    assert.equal(fake.started.length, 1)
    const given = fake.started[0]!.params.options!
    const { abortController, ...rest } = given
    assert.ok(abortController instanceof AbortController)
    assert.deepEqual(rest, options)
    assert.equal(options.abortController, undefined, 'the caller’s object is not changed')
    assert.equal(abortController.signal.aborted, true, 'ended')
  })

  test('uses the caller’s own abort controller when it gives one', LIMIT, async () => {
    const fake = fakeSdk()
    const abortController = new AbortController()
    const options = { ...someOptions(), abortController }
    await withQuietProcess(options, 10_000, async () => 1, fake.load)
    assert.equal(fake.started.length, 1)
    assert.equal(fake.started[0]!.params.options!.abortController, abortController)
    assert.deepEqual(fake.started[0]!.params.options, options)
    assert.equal(abortController.signal.aborted, true)
  })

  test('the prompt yields nothing while work runs, and is finished at the end', LIMIT, async () => {
    const fake = fakeSdk()
    let release!: () => void
    const released = new Promise<void>((resolve) => (release = resolve))
    const helper = withQuietProcess(
      someOptions(),
      10_000,
      async () => {
        const run = fake.started[0]!
        assert.equal(typeof run.params.prompt, 'object', 'an async iterable, never a string')
        // A read of our own, pending while work runs.
        const iterator = (run.params.prompt as AsyncIterable<unknown>)[Symbol.asyncIterator]()
        const read = iterator.next()
        const readState = track(read)
        for (let i = 0; i < 5; i++) await settle()
        assert.equal(readState.settled, false, 'nothing to read while work runs')
        assert.deepEqual(run.yielded, [])
        assert.equal(run.promptEnded, false, 'it does not end on its own')
        await released
        return { read } // wrapped: returning the pending read itself would make the helper wait on it
      },
      fake.load,
    )
    for (let i = 0; i < 5; i++) await settle()
    assert.equal(fake.started[0]!.promptEnded, false)
    release()
    const { read } = await helper
    assert.deepEqual(await read, { done: true, value: undefined }, 'the pending read completes as done')
    await settle()
    assert.equal(fake.started[0]!.promptEnded, true)
    assert.deepEqual(fake.started[0]!.yielded, [])
  })

  test('work gets the initialize answer, and its result is the helper’s', LIMIT, async () => {
    const init = emptyInit([{ name: 'tidy', description: 'Tidy up', argumentHint: '' }])
    const fake = fakeSdk({ init })
    let seen: unknown
    const result = await withQuietProcess(
      someOptions(),
      10_000,
      async (q, answer) => {
        seen = answer
        assert.equal(q, fake.started[0]!.q)
        return { answer: 42 }
      },
      fake.load,
    )
    assert.equal(seen, init)
    assert.deepEqual(result, { answer: 42 })
    assert.deepEqual(fake.started[0]!.calls, ['initializationResult'])
    await settle()
    assert.equal(fake.started[0]!.signal.aborted, true)
    assert.equal(fake.started[0]!.promptEnded, true)
  })

  test('a rejection of initializationResult passes through as it is; work is not called; the process is ended', LIMIT, async () => {
    const failure = new Error('the process exited before initialising')
    const fake = fakeSdk({ init: () => Promise.reject(failure) })
    let worked = false
    await assert.rejects(
      withQuietProcess(someOptions(), 10_000, async () => (worked = true), fake.load),
      (e: unknown) => e === failure,
    )
    assert.equal(worked, false)
    await settle()
    assert.equal(fake.started[0]!.signal.aborted, true)
    assert.equal(fake.started[0]!.promptEnded, true)
  })

  test('a rejection of work passes through as it is; the process is ended', LIMIT, async () => {
    const failure = { not: 'even an Error' }
    const fake = fakeSdk()
    await assert.rejects(
      withQuietProcess(someOptions(), 10_000, () => Promise.reject(failure), fake.load),
      (e: unknown) => e === failure,
    )
    await settle()
    assert.equal(fake.started[0]!.signal.aborted, true)
    assert.equal(fake.started[0]!.promptEnded, true)
  })

  test('a throw from query itself passes through; the controller is aborted', LIMIT, async () => {
    const failure = new Error('spawn failed')
    const fake = fakeSdk({ queryThrows: failure })
    await assert.rejects(
      withQuietProcess(someOptions(), 10_000, async () => 'never', fake.load),
      (e: unknown) => e === failure,
    )
    assert.equal(fake.started.length, 1)
    assert.equal(fake.started[0]!.signal.aborted, true)
  })

  test('a missing SDK passes the same error through, and query is never called', LIMIT, async () => {
    const missing = new SdkMissingError()
    const fake = fakeSdk()
    let worked = false
    await assert.rejects(
      withQuietProcess(someOptions(), 10_000, async () => (worked = true), () => Promise.reject(missing)),
      (e: unknown) => e === missing,
    )
    assert.equal(fake.started.length, 0)
    assert.equal(worked, false)
  })

  test('the time limit aborts the controller while work still waits; work answering the abort is the result', LIMIT, async () => {
    const fake = fakeSdk()
    const started = Date.now()
    const result = await withQuietProcess(
      someOptions(),
      40,
      (_q) =>
        new Promise<string>((resolve) => {
          const signal = fake.started[0]!.signal
          assert.equal(signal.aborted, false)
          signal.addEventListener('abort', () => resolve('stopped at the limit'), { once: true })
        }),
      fake.load,
    )
    assert.equal(result, 'stopped at the limit')
    assert.ok(Date.now() - started >= 35)
    await settle()
    assert.equal(fake.started[0]!.promptEnded, true)
  })

  test('the time limit aborts a process that never initialises; the SDK’s abort error passes through', LIMIT, async () => {
    const fake = fakeSdk({ init: (signal) => untilAborted(signal) })
    await assert.rejects(
      withQuietProcess(someOptions(), 30, async () => 'never', fake.load),
      (e: unknown) => e instanceof Error && e.name === 'AbortError',
    )
    assert.equal(fake.started[0]!.signal.aborted, true)
  })

  test('work that ignores the abort does not hold the helper past the limit', LIMIT, async () => {
    const fake = fakeSdk()
    const helper = withQuietProcess(someOptions(), 30, () => new Promise<never>(() => {}), fake.load)
    await assert.rejects(helper, (e: unknown) => e instanceof QuietProcessTimeoutError && e.limitMs === 30)
    assert.equal(fake.started[0]!.signal.aborted, true)
    await settle()
    assert.equal(fake.started[0]!.promptEnded, true)
  })

  test('aborts the controller exactly once, even when the time limit already aborted it', LIMIT, async () => {
    const fake = fakeSdk()
    const abortController = new AbortController()
    let heard = 0
    abortController.signal.addEventListener('abort', () => heard++)
    const result = await withQuietProcess({ abortController }, 10_000, async () => 'fine', fake.load)
    assert.equal(result, 'fine')
    assert.equal(heard, 1)

    const late = new AbortController()
    let heardLate = 0
    late.signal.addEventListener('abort', () => heardLate++)
    const answer = await withQuietProcess(
      { abortController: late },
      20,
      () => new Promise<string>((resolve) => late.signal.addEventListener('abort', () => resolve('ok'))),
      fake.load,
    )
    assert.equal(answer, 'ok')
    assert.equal(heardLate, 1)
  })

  test('no timer is left behind once the helper has settled', LIMIT, async () => {
    const before = timeouts()
    const fake = fakeSdk()
    await withQuietProcess(someOptions(), 3_000, async () => 'quick', fake.load)
    assert.equal(timeouts(), before, 'after success')
    await withQuietProcess(someOptions(), 3_000, () => Promise.reject(new Error('x')), fake.load).catch(() => {})
    assert.equal(timeouts(), before, 'after failure')
  })
})
