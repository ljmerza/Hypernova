import { test, describe } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { openRewind, BacktrackError, type RewindResult } from '../../src/rewind/rewind.ts'
import { fixture, ORIGINAL_ID, FILE_A, type Fixture } from './fakeHost.ts'
import type { RewindSession } from '../../src/rewind/contract.ts'

/** Runs a rewind and, whatever happens, checks that the original transcript is byte for byte the same. */
async function run(f: Fixture, eventId: string, shared = false): Promise<RewindResult> {
  try {
    return await openRewind(f.host).rewindTo(f.session, eventId, shared)
  } finally {
    f.assertTranscriptUntouched()
  }
}

async function refused(f: Fixture, eventId: string, status: number, code: string, message: string) {
  await assert.rejects(run(f, eventId), (err: unknown) => {
    assert.ok(err instanceof BacktrackError, 'a RewindError')
    assert.equal(err.status, status)
    assert.equal(err.code, code)
    assert.equal(err.message, message)
    return true
  })
  assert.deepEqual(f.changes(), [], 'nothing saved, added, stopped or replaced')
  assert.ok(!f.calls.some((c) => c[0] === 'log' && c[1] === 'rewound'), 'nothing logged as rewound')
  assert.ok(!f.names().includes('viewOf'))
}

const STAYS = (reason: string) => `Rewound. ${reason}, so it stays on Home too. Your message is back in the box.`

describe('RewindError', () => {
  test('carries status and code and is an Error', () => {
    const e = new BacktrackError(418, 'teapot', 'Short and stout')
    assert.ok(e instanceof Error)
    assert.equal(e.status, 418)
    assert.equal(e.code, 'teapot')
    assert.equal(e.message, 'Short and stout')
  })
})

describe('refusals change nothing (rules 1 to 6)', () => {
  test('rule 1: a message that is not a user event of the session: 404 sentence_missing', async (t) => {
    const f = fixture(t)
    await refused(f, 'u-404', 404, 'sentence_missing', 'That message isn’t in this session any more.')
    const g = fixture(t)
    await refused(g, 'e-a1', 404, 'sentence_missing', 'That message isn’t in this session any more.')
    assert.ok(!g.names().includes('messagesIn'))
  })

  test('rule 2: no transcript file: 409 history_unsaved', async (t) => {
    const f = fixture(t)
    const gone = { ...f.session, transcriptPath: join(f.dir, 'missing', 'nope.jsonl') }
    await assert.rejects(openRewind(f.host).rewindTo(gone, 'u-2', false), (err: any) => {
      assert.ok(err instanceof BacktrackError)
      assert.equal(err.status, 409)
      assert.equal(err.code, 'history_unsaved')
      assert.equal(err.message, 'Claude Code hasn’t saved this conversation yet. Try again in a moment.')
      return true
    })
    assert.deepEqual(f.changes(), [])
    assert.ok(!existsSync(gone.transcriptPath), 'no transcript was made')
    f.assertTranscriptUntouched()
  })

  test('rule 3: a message that can be found neither by id nor by words: 409 nothing_there', async (t) => {
    const f = fixture(t, {
      events: [{ id: 'u:1', kind: 'user', text: 'Plan the trip' }, { id: 'u:2', kind: 'user', text: 'Words nobody wrote' }],
    })
    await refused(f, 'u:2', 409, 'nothing_there', 'Couldn’t find that message in Claude Code’s copy of the conversation.')
  })

  test('rule 3: the n-th same-words event when the transcript has fewer of them: 409 nothing_there', async (t) => {
    const f = fixture(t, {
      events: [
        { id: 'u:1', kind: 'user', text: 'Pack bags' },
        { id: 'u:2', kind: 'user', text: 'Pack bags' },
        { id: 'u:3', kind: 'user', text: 'Pack bags' },
      ],
    })
    await refused(f, 'u:3', 409, 'nothing_there', 'Couldn’t find that message in Claude Code’s copy of the conversation.')
  })

  test('rule 4: an entry that no transcript line holds: 409 nothing_there', async (t) => {
    const f = fixture(t, {
      events: [{ id: 'ghost', kind: 'user', text: 'Boo' }],
      messagesIn: () => [{ id: 'ghost', text: 'Boo' }],
    })
    await refused(f, 'ghost', 409, 'nothing_there', 'Couldn’t find that message in Claude Code’s copy of the conversation.')
  })

  test('rule 4: the first message: 409 needs_opening_words', async (t) => {
    const f = fixture(t)
    await refused(f, 'u-1', 409, 'needs_opening_words', 'That’s where the conversation starts. Start a new session instead.')
    assert.ok(!f.names().includes('loadFork'))
  })

  test('rule 4: the first message found by its words: 409 needs_opening_words', async (t) => {
    const f = fixture(t, { events: [{ id: 'u:0', kind: 'user', text: 'Plan the trip' }] })
    await refused(f, 'u:0', 409, 'needs_opening_words', 'That’s where the conversation starts. Start a new session instead.')
  })

  test('rule 5: a missing SDK becomes a RewindError with its own status, code and message', async (t) => {
    const sdkErr = Object.assign(new Error('Install the Agent SDK to rewind.'), { status: 409, code: 'sdk_missing' })
    const f = fixture(t, { loadFork: () => Promise.reject(sdkErr) })
    await refused(f, 'u-2', 409, 'sdk_missing', 'Install the Agent SDK to rewind.')
    const g = fixture(t, { loadFork: () => Promise.reject(Object.assign(new Error('Not today'), { status: 503, code: 'busy' })) })
    await refused(g, 'u-2', 503, 'busy', 'Not today')
  })

  test('rule 5: any other rejection of loadFork passes through as it is', async (t) => {
    const plain = new Error('disk on fire')
    const f = fixture(t, { loadFork: () => Promise.reject(plain) })
    await assert.rejects(run(f, 'u-2'), (err) => err === plain)
    const half = Object.assign(new Error('half'), { status: '409', code: 'x' })
    const g = fixture(t, { loadFork: () => Promise.reject(half) })
    await assert.rejects(run(g, 'u-2'), (err) => err === half)
    assert.deepEqual(f.changes(), [])
    assert.deepEqual(g.changes(), [])
  })

  test('rule 6: fork rejecting is logged and refused with 409 branch_off_failed', async (t) => {
    const boom = new Error('fork broke')
    const f = fixture(t, { forkResult: () => Promise.reject(boom) })
    await refused(f, 'u-2', 409, 'branch_off_failed', 'Claude Code couldn’t go back to that point in this conversation.')
    const logs = f.calls.filter((c) => c[0] === 'log')
    assert.deepEqual(logs, [['log', 'rewind failed', ORIGINAL_ID, boom]])
  })

  test('rule 6: fork answering without a session id is a fork failure too', async (t) => {
    const f = fixture(t, { forkResult: async () => ({}) as { sessionId: string } })
    await refused(f, 'u-2', 409, 'branch_off_failed', 'Claude Code couldn’t go back to that point in this conversation.')
  })
})

describe('finding the entry and its parent (rules 3, 4, 6)', () => {
  test('found by id: forks up to the user entry’s parent, with the title exactly as it is', async (t) => {
    const f = fixture(t)
    await run(f, 'u-2')
    const fork = f.calls.find((c) => c[0] === 'fork')
    assert.deepEqual(fork, ['fork', ORIGINAL_ID, { dir: f.session.cwd, upToMessageId: 'a-1', title: 'Trip planning (rewound)' }])
  })

  test('the parent from a queued attachment', async (t) => {
    const f = fixture(t)
    await run(f, 'u-3')
    assert.equal((f.calls.find((c) => c[0] === 'fork')![2] as any).upToMessageId, 'a-2')
    assert.ok(f.calls.some((c) => c[0] === 'log' && c[1] === 'rewound' && c[3] === 'to before' && c[4] === 'u-3'))
  })

  test('found by words when the daemon used its own id: the right one of several', async (t) => {
    const f = fixture(t)
    await run(f, 'u:9')
    // u:9 is the second "Pack bags" among the user events, so the second "Pack bags" entry: u-4 (parent a-3).
    assert.equal((f.calls.find((c) => c[0] === 'fork')![2] as any).upToMessageId, 'a-3')
    assert.ok(f.calls.some((c) => c[0] === 'log' && c[1] === 'rewound' && c[4] === 'u-4'))
  })

  test('found by words: the first of several same-words messages', async (t) => {
    const f = fixture(t, {
      events: [
        { id: 'u:1', kind: 'user', text: 'Plan the trip' },
        { id: 'u:2', kind: 'user', text: 'Pack bags' },
        { id: 'u:3', kind: 'user', text: 'Pack bags' },
      ],
    })
    await run(f, 'u:2')
    assert.equal((f.calls.find((c) => c[0] === 'fork')![2] as any).upToMessageId, 'a-1')
  })

  test('unparseable lines are skipped, and a non-string parentUuid counts as null', async (t) => {
    const f = fixture(t, {
      events: [{ id: 'odd', kind: 'user', text: 'x' }],
      messagesIn: () => [{ id: 'odd', text: 'x' }],
    })
    const { readFileSync, writeFileSync } = await import('node:fs')
    // Build a different transcript for this one test, in its own folder.
    writeFileSync(f.session.transcriptPath, 'garbage\n{"type":"user","uuid":"odd","parentUuid":42}\n')
    const before = readFileSync(f.session.transcriptPath)
    await assert.rejects(openRewind(f.host).rewindTo(f.session, 'odd', false), (e: any) => e.code === 'needs_opening_words')
    assert.deepEqual(readFileSync(f.session.transcriptPath), before)
    assert.deepEqual(f.changes(), [])
  })

  test('a non-user entry with the same uuid is not the message’s entry', async (t) => {
    const f = fixture(t, {
      events: [{ id: 'a-2', kind: 'user', text: 'x' }],
      messagesIn: () => [{ id: 'a-2', text: 'x' }],
    })
    await refused(f, 'a-2', 409, 'nothing_there', 'Couldn’t find that message in Claude Code’s copy of the conversation.')
  })
})

describe('the copy (rules 7 to 11)', () => {
  test('the copy’s transcript beside the original when the SDK wrote it there', async (t) => {
    const f = fixture(t)
    await run(f, 'u-2')
    const add = f.calls.find((c) => c[0] === 'addSession')!
    assert.equal((add[2] as any).transcriptPath, f.besidePath)
    assert.ok(!f.names().includes('transcriptPathFor'))
  })

  test('the copy’s transcript from transcriptPathFor when there is none beside', async (t) => {
    const f = fixture(t, { forkWritesBeside: false })
    await run(f, 'u-2')
    const add = f.calls.find((c) => c[0] === 'addSession')!
    assert.equal((add[2] as any).transcriptPath, join(f.dir, 'elsewhere', `${f.newId}.jsonl`))
    assert.ok(f.calls.some((c) => c[0] === 'transcriptPathFor' && c[1] === f.session.cwd && c[2] === f.newId))
  })

  test('the full managed record and list fields, not shared, with effort', async (t) => {
    const f = fixture(t, { now: 1_812_345_678_000 })
    await run(f, 'u-2', false)
    const save = f.calls.find((c) => c[0] === 'saveManaged')!
    assert.deepEqual(save[1], {
      id: f.newId, cwd: f.session.cwd, providerId: 'anthropic', model: 'claude-sonnet-x',
      permissionMode: 'acceptEdits', createdAt: 1_700_000_000_000, title: 'Trip planning (rewound)', effort: 'high',
    })
    const add = f.calls.find((c) => c[0] === 'addSession')!
    assert.equal(add[1], f.newId)
    assert.deepEqual(add[2], {
      cwd: f.session.cwd, transcriptPath: f.besidePath, origin: 'hypernova', state: 'idle', title: 'Trip planning (rewound)',
      providerId: 'anthropic', model: 'claude-sonnet-x', effort: 'high', permissionMode: 'acceptEdits',
      createdAt: 1_700_000_000_000, lastActivityAt: 1_812_345_678_000, costUsd: 1.25,
    })
    // The copy is recorded before anything else is touched.
    const n = f.names()
    assert.ok(n.indexOf('saveManaged') < n.indexOf('addSession'))
  })

  test('shared adds engine term; a managed context is carried; empty effort left out', async (t) => {
    const f = fixture(t, { managed: { model: 'opus-picked', context: 'Earlier, in another agent: we chose Kyoto.' } }, { effort: '' })
    await run(f, 'u-2', true)
    const save = f.calls.find((c) => c[0] === 'saveManaged')!
    assert.deepEqual(save[1], {
      id: f.newId, cwd: f.session.cwd, providerId: 'anthropic', model: 'opus-picked',
      permissionMode: 'acceptEdits', createdAt: 1_700_000_000_000, title: 'Trip planning (rewound)',
      engine: 'term', context: 'Earlier, in another agent: we chose Kyoto.',
    })
    const add = f.calls.find((c) => c[0] === 'addSession')!
    assert.equal((add[2] as any).model, 'claude-sonnet-x', 'the list shows the original’s model')
    assert.equal((add[2] as any).effort, '')
  })

  test('an empty managed context and a null effort are left out', async (t) => {
    const f = fixture(t, { managed: { model: null, context: '' } }, { effort: null })
    await run(f, 'u-2')
    const rec = f.calls.find((c) => c[0] === 'saveManaged')![1] as Record<string, unknown>
    assert.ok(!('context' in rec))
    assert.ok(!('effort' in rec))
    assert.ok(!('engine' in rec))
  })

  test('model: the managed record’s, else the session’s on the built-in provider, else null', async (t) => {
    const a = fixture(t, { managed: { model: 'managed-model' } }, { providerId: 'other-co' })
    await run(a, 'u-2')
    assert.equal((a.calls.find((c) => c[0] === 'saveManaged')![1] as any).model, 'managed-model')

    const b = fixture(t, { managed: { model: null } })
    await run(b, 'u-2')
    assert.equal((b.calls.find((c) => c[0] === 'saveManaged')![1] as any).model, 'claude-sonnet-x')

    const c = fixture(t, {}, { providerId: 'other-co', model: 'their-model-7' })
    await run(c, 'u-2')
    assert.equal((c.calls.find((x) => x[0] === 'saveManaged')![1] as any).model, null)
    assert.equal((c.calls.find((x) => x[0] === 'addSession')![2] as any).model, 'their-model-7', 'the list keeps the original’s')

    const d = fixture(t, { managed: { model: 'managed-model' } }, { model: null })
    await run(d, 'u-2')
    assert.equal((d.calls.find((x) => x[0] === 'addSession')![2] as any).model, 'managed-model', 'the list falls back to rule 8')
  })

  test('the log line names both ids in full and where the original transcript stays', async (t) => {
    const f = fixture(t)
    await run(f, 'u-2')
    assert.ok(f.calls.some((c) => JSON.stringify(c) === JSON.stringify(['log', 'rewound', ORIGINAL_ID, 'to before', 'u-2', 'as', f.newId, 'its transcript stays at', f.session.transcriptPath])))
    const n = f.names()
    const logAt = f.calls.findIndex((c) => c[0] === 'log' && c[1] === 'rewound')
    assert.ok(n.indexOf('addSession') < logAt)
    assert.ok(logAt < n.indexOf('termOf'))
  })

  test('the copy’s transcript written by the SDK is not touched by rewind either', async (t) => {
    const f = fixture(t)
    await run(f, 'u-2')
    assert.ok(existsSync(f.besidePath))
    rmSync(f.besidePath)
  })
})

describe('stopping the original (rules 12 to 15)', () => {
  test('nothing runs it: replaced, in order, with the link carried over', async (t) => {
    const f = fixture(t, { linkedFrom: 'codex-thread-3' })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, null)
    const tail = f.calls.filter((c) => ['addLink', 'answerAsks', 'endAgents', 'replace', 'viewOf'].includes(c[0]))
    assert.deepEqual(tail, [
      ['addLink', 'codex-thread-3', f.newId],
      ['answerAsks', ORIGINAL_ID],
      ['endAgents', ORIGINAL_ID],
      ['replace', ORIGINAL_ID, f.newId, null],
      ['viewOf', f.newId],
    ])
  })

  test('no link: addLink not called', async (t) => {
    const f = fixture(t)
    await run(f, 'u-2')
    assert.ok(!f.names().includes('addLink'))
    assert.ok(f.names().includes('replace'))
  })

  test('the pid from the session goes to replace', async (t) => {
    const f = fixture(t, { term: 'term-1', terminalPid: 999 }, { pid: 4242 })
    await run(f, 'u-2')
    assert.ok(!f.names().includes('terminalPid'))
    assert.deepEqual(f.calls.find((c) => c[0] === 'replace'), ['replace', ORIGINAL_ID, f.newId, 4242])
  })

  test('the pid from the held terminal, taken before endTerm, and the terminal ended', async (t) => {
    const f = fixture(t, { term: 'term-2', terminalPid: 31337 })
    await run(f, 'u-2')
    const n = f.names()
    assert.ok(n.indexOf('terminalPid') < n.indexOf('endTerm'))
    assert.deepEqual(f.calls.find((c) => c[0] === 'endTerm'), ['endTerm', 'term-2'])
    assert.deepEqual(f.calls.find((c) => c[0] === 'replace'), ['replace', ORIGINAL_ID, f.newId, 31337])
  })

  test('the stop comes only after the copy is made and recorded', async (t) => {
    const f = fixture(t, { term: 'term-3' })
    await run(f, 'u-2')
    const n = f.names()
    assert.ok(n.indexOf('fork') < n.indexOf('saveManaged'))
    assert.ok(n.indexOf('addSession') < n.indexOf('endTerm'))
  })

  test('a held terminal that does not close: the original stays', async (t) => {
    const f = fixture(t, { term: 'term-4', endTerm: async () => false, linkedFrom: 'x' })
    const r = await run(f, 'u-2')
    const reason = 'The earlier session’s terminal didn’t close'
    assert.equal(r.originalStays, STAYS(reason))
    for (const name of ['addLink', 'answerAsks', 'endAgents', 'replace']) assert.ok(!f.names().includes(name), name)
    assert.ok(f.calls.some((c) => JSON.stringify(c) === JSON.stringify(['log', 'rewound, the original stays:', ORIGINAL_ID.slice(0, 8), reason])))
    assert.ok(!f.names().includes('jobOf'), 'nothing else is tried')
  })

  test('a held terminal is ended before a job is stopped', async (t) => {
    const f = fixture(t, { term: 'term-5', job: 'job-1' }, { pid: 77 })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, null)
    const n = f.names()
    assert.ok(n.indexOf('endTerm') < n.indexOf('stopJob'))
    assert.deepEqual(f.calls.find((c) => c[0] === 'stopJob'), ['stopJob', 'job-1'])
  })

  test('a job with a process that fails to stop: logged, the original stays', async (t) => {
    const f = fixture(t, { job: 'job-2', stopJob: async () => ({ ok: false, said: 'agent busy' }), runsItself: true }, { pid: 5150 })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, STAYS('claude agents didn’t stop the earlier session'))
    assert.ok(f.calls.some((c) => JSON.stringify(c) === JSON.stringify(['log', 'rewind: the job didn’t stop', 'job-2', 'agent busy'])))
    assert.ok(!f.names().includes('replace'))
    assert.ok(!f.names().includes('interrupt'), 'after a job nothing else is tried')
  })

  test('a job without a process whose stop fails still counts as stopped', async (t) => {
    const f = fixture(t, { job: 'job-3', stopJob: async () => ({ ok: false, said: 'no such job' }) }, { state: 'working' })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, null)
    assert.ok(f.names().includes('stopJob'))
    assert.ok(!f.calls.some((c) => c[0] === 'log' && c[1] === 'rewind: the job didn’t stop'))
    assert.deepEqual(f.calls.find((c) => c[0] === 'replace'), ['replace', ORIGINAL_ID, f.newId, null])
  })

  test('a job is asked to stop in each live state', async (t) => {
    for (const state of ['starting', 'working', 'needs_you']) {
      const f = fixture(t, { job: 'job-s' }, { state })
      await run(f, 'u-2')
      assert.ok(f.names().includes('stopJob'), state)
    }
  })

  test('a job with neither a process nor a live state is not even asked, and stopped fine', async (t) => {
    const f = fixture(t, { job: 'job-4', runsItself: true, openElsewhere: true }, { state: 'idle' })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, null)
    assert.ok(!f.names().includes('stopJob'))
    assert.ok(!f.names().includes('interrupt'))
    assert.ok(f.names().includes('replace'))
  })

  test('a session the daemon runs itself is interrupted, then replaced', async (t) => {
    const f = fixture(t, { runsItself: true })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, null)
    const n = f.names()
    assert.deepEqual(f.calls.find((c) => c[0] === 'interrupt'), ['interrupt', ORIGINAL_ID])
    assert.ok(n.indexOf('interrupt') < n.indexOf('replace'))
  })

  test('open in a terminal elsewhere: the original stays', async (t) => {
    const f = fixture(t, { openElsewhere: true })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, STAYS('The earlier session is open in a terminal Hypernova doesn’t hold'))
    assert.ok(!f.names().includes('replace'))
  })

  test('open elsewhere does not count when there was a held terminal', async (t) => {
    const f = fixture(t, { term: 'term-6', openElsewhere: true })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, null)
    assert.ok(f.names().includes('replace'))
  })

  test('a step that throws: logged, the original stays', async (t) => {
    const boom = new Error('pty gone')
    const f = fixture(t, { term: 'term-7', endTerm: async () => { throw boom } })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, STAYS('The earlier session couldn’t be stopped'))
    assert.ok(f.calls.some((c) => c[0] === 'log' && c[1] === 'rewind: stopping the original failed' && c[2] === ORIGINAL_ID && c[3] === boom))
    assert.ok(!f.names().includes('replace'))
  })

  test('a job stop or an interrupt that rejects: the original stays', async (t) => {
    const a = fixture(t, { job: 'job-5', stopJob: () => Promise.reject(new Error('cli crashed')) }, { pid: 1 })
    assert.equal((await run(a, 'u-2')).originalStays, STAYS('The earlier session couldn’t be stopped'))
    const b = fixture(t, { runsItself: true, interrupt: () => Promise.reject(new Error('sdk gone')) })
    assert.equal((await run(b, 'u-2')).originalStays, STAYS('The earlier session couldn’t be stopped'))
    assert.ok(!a.names().includes('replace'))
    assert.ok(!b.names().includes('replace'))
  })

  test('the time limit: the original stays even when the stop finishes later', async (t) => {
    let finish!: (v: boolean) => void
    const f = fixture(t, { term: 'term-8', job: 'job-6', stopLimitMs: 20, endTerm: () => new Promise((res) => { finish = res }) }, { pid: 9 })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, STAYS('The earlier session didn’t stop in time'))
    finish(true)
    await new Promise((res) => setTimeout(res, 30))
    assert.ok(!f.names().includes('replace'))
    assert.ok(!f.names().includes('stopJob'), 'no further step after the limit')
    assert.ok(f.calls.some((c) => c[0] === 'log' && c[1] === 'rewound, the original stays:' && c[3] === 'The earlier session didn’t stop in time'))
  })

  test('a stop that fails after the limit changes nothing and is not an unhandled rejection', async (t) => {
    const unhandled: unknown[] = []
    const onUnhandled = (e: unknown) => { unhandled.push(e) }
    process.on('unhandledRejection', onUnhandled)
    t.after(() => { process.off('unhandledRejection', onUnhandled) })
    let fail!: (e: Error) => void
    const f = fixture(t, { runsItself: true, stopLimitMs: 15, interrupt: () => new Promise((_res, rej) => { fail = rej }) })
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, STAYS('The earlier session didn’t stop in time'))
    const before = f.calls.length
    fail(new Error('late failure'))
    await new Promise((res) => setTimeout(res, 30))
    assert.equal(f.calls.length, before, 'nothing happened after the limit')
    assert.deepEqual(unhandled, [])
  })

  test('the default limit is generous: a quick stop with no stopLimitMs is not timed out', async (t) => {
    const f = fixture(t, { runsItself: true, interrupt: () => new Promise((res) => setTimeout(res, 25)) })
    assert.equal(f.host.stopLimitMs, undefined)
    const r = await run(f, 'u-2')
    assert.equal(r.originalStays, null)
  })
})

describe('the answer (rule 16)', () => {
  test('chat from viewOf asked after replacing, the message’s text as content and its files as documents', async (t) => {
    const f = fixture(t)
    const r = await run(f, 'u-2')
    assert.deepEqual(r, {
      chat: { view: f.newId, replacedSeen: true },
      content: 'Pack bags',
      documents: [{ location: '/uploads/map.png', handle: 'map.png', mediaType: 'image/png', byteCount: 2048 }],
      originalStays: null,
    })
  })

  test('no text and no files: empty string and empty list', async (t) => {
    const f = fixture(t, {
      events: [{ id: 'u-1', kind: 'user', text: 'Plan the trip' }, { id: 'u-2', kind: 'user' }],
    })
    const r = await run(f, 'u-2')
    assert.equal(r.content, '')
    assert.deepEqual(r.documents, [])
  })

  test('viewOf asked after the reason is logged when the original stays', async (t) => {
    const f = fixture(t, { openElsewhere: true })
    await run(f, 'u-2')
    const logAt = f.calls.findIndex((c) => c[0] === 'log' && c[1] === 'rewound, the original stays:')
    assert.ok(logAt >= 0 && logAt < f.names().indexOf('viewOf'))
  })
})

test('the session given is never changed by a rewind', async (t) => {
  const f = fixture(t, { term: 't', runsItself: true })
  const copy: RewindSession = structuredClone(f.session)
  await run(f, 'u:9', true)
  assert.deepEqual(f.session, copy)
})


describe('Change 1: the names clients see', () => {
  test('the answer has exactly chat, content, documents, originalStays, in that order', async (t) => {
    const f = fixture(t)
    const r = await run(f, 'u-2')
    assert.deepEqual(Object.keys(r), ['chat', 'content', 'documents', 'originalStays'])
    const g = fixture(t, { openElsewhere: true })
    const stays = await run(g, 'u-3')
    assert.deepEqual(Object.keys(stays), ['chat', 'content', 'documents', 'originalStays'])
    assert.equal(stays.originalStays, STAYS('The earlier session is open in a terminal Hypernova doesn’t hold'))
    assert.deepEqual(stays.documents, [])
  })

  test('a message with a file gives it back with exactly location, handle, mediaType, byteCount', async (t) => {
    const f = fixture(t)
    const r = await run(f, 'u-2')
    assert.equal(r.documents.length, 1)
    assert.deepEqual(Object.keys(r.documents[0]), ['location', 'handle', 'mediaType', 'byteCount'])
    assert.deepEqual(r.documents[0], { location: '/uploads/map.png', handle: 'map.png', mediaType: 'image/png', byteCount: 2048 })
  })

  test('files keep their order, a null mime stays null, and the events’ files are left in today’s names', async (t) => {
    const second = { path: '/uploads/notes.txt', name: 'notes.txt', mime: null, size: 0 }
    const events = [
      { id: 'u-1', kind: 'user', text: 'Plan the trip' },
      { id: 'u-2', kind: 'user', text: 'Pack bags', files: [{ ...FILE_A }, second] },
    ]
    const before = structuredClone(events)
    const f = fixture(t, { events })
    const r = await run(f, 'u-2')
    assert.deepEqual(r.documents, [
      { location: '/uploads/map.png', handle: 'map.png', mediaType: 'image/png', byteCount: 2048 },
      { location: '/uploads/notes.txt', handle: 'notes.txt', mediaType: null, byteCount: 0 },
    ])
    assert.deepEqual(events, before)
  })

  test('the renamed codes, where each is thrown', async (t) => {
    await refused(fixture(t), 'u-404', 404, 'sentence_missing', 'That message isn’t in this session any more.')
    await refused(fixture(t, { messagesIn: () => [] }), 'u-2', 409, 'nothing_there', 'Couldn’t find that message in Claude Code’s copy of the conversation.')
    await refused(fixture(t, { messagesIn: () => [{ id: 'ghost', text: 'Pack bags' }] }), 'u-2', 409, 'nothing_there', 'Couldn’t find that message in Claude Code’s copy of the conversation.')
    await refused(fixture(t), 'u-1', 409, 'needs_opening_words', 'That’s where the conversation starts. Start a new session instead.')
  })

  test('a host’s refusal from loadFork keeps its code, even one that looks like an old code', async (t) => {
    for (const code of ['sdk_missing', 'not_found', 'no_message', 'first_message', 'nothing_there']) {
      const err = Object.assign(new Error(`host says ${code}`), { status: 409, code })
      await refused(fixture(t, { loadFork: () => Promise.reject(err) }), 'u-2', 409, code, `host says ${code}`)
    }
  })
})

describe('Change 2: two refusal codes in the wire’s names', () => {
  test('change 2: no transcript comes as history_unsaved and a failed fork as branch_off_failed, statuses and sentences kept', async (t) => {
    const f = fixture(t)
    const gone = { ...f.session, transcriptPath: join(f.dir, 'missing', 'nope.jsonl') }
    await assert.rejects(openRewind(f.host).rewindTo(gone, 'u-2', false), (err: unknown) => {
      assert.ok(err instanceof BacktrackError)
      assert.equal(err.status, 409)
      assert.equal(err.code, 'history_unsaved')
      assert.equal(err.message, 'Claude Code hasn’t saved this conversation yet. Try again in a moment.')
      return true
    })
    assert.deepEqual(f.changes(), [])
    f.assertTranscriptUntouched()
    await refused(fixture(t, { forkResult: () => Promise.reject(new Error('x')) }), 'u-2', 409, 'branch_off_failed', 'Claude Code couldn’t go back to that point in this conversation.')
    await refused(fixture(t, { forkResult: async () => ({}) as { sessionId: string } }), 'u-2', 409, 'branch_off_failed', 'Claude Code couldn’t go back to that point in this conversation.')
    // A host's refusal from loadFork still keeps the host's code, the old names included.
    for (const code of ['no_transcript', 'fork_failed']) {
      const err = Object.assign(new Error(`host says ${code}`), { status: 409, code })
      await refused(fixture(t, { loadFork: () => Promise.reject(err) }), 'u-2', 409, code, `host says ${code}`)
    }
  })
})
