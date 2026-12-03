// Change 3: a job's pull requests waiting for review (`host.reviewOf` → the record's `reviewPrCount`).

import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openRegistry } from '../../../src/hub/registry/registry.ts'
import { makeFake, entry, type Double, type FakeOptions } from './helpers.ts'

let fakes: Double[] = []
const fake = (o: FakeOptions = {}) => {
  const f = makeFake(o)
  fakes.push(f)
  return f
}
afterEach(() => {
  for (const f of fakes) f.cleanup()
  fakes = []
})

const JOB = { id: 'j1', sessionId: 's1', cwd: '/w', state: 'working', startedAt: 3000 }
const STATE = { job: 'j1', state: 'working', sessionId: 's1', prs: [{ n: 7 }] }

/** Every upsert that carries `reviewPrCount`, for [id]. */
const reviewUpserts = (h: Double, id = 's1') => h.upserts(id).filter((p) => 'reviewPrCount' in p)

/** A job listed, then its process registered as Claude Code writes it, polled. */
function jobWithProcess(o: FakeOptions, status: unknown, before?: (h: Double) => void) {
  const h = fake(o)
  before?.(h)
  h.writeJobState('j1', STATE)
  const reg = openRegistry(h)
  reg.applyAgentList([JOB])
  h.writeEntry(process.pid, entry('s1', { kind: 'bg', jobId: 'j1', status }))
  reg.pollRegistry()
  return { h, reg }
}

test('change 3: a listed job with no process has reviewOf asked with its state file and null; 2 puts the field on, 0 takes it off', () => {
  const reviews = new Map<string, unknown>([['j1', 2]])
  const h = fake({ reviews })
  h.writeJobState('j1', STATE)
  const reg = openRegistry(h)
  reg.applyAgentList([JOB])
  assert.deepEqual(h.reviewCalls, [{ state: STATE, status: null }])
  assert.equal(h.getSession('s1')!.reviewPrCount, 2)
  assert.deepEqual(reviewUpserts(h), [{ reviewPrCount: 2 }], 'a patch of that field alone')

  reviews.set('j1', 0)
  h.clearCalls()
  reg.applyAgentList([JOB])
  const off = reviewUpserts(h)
  assert.equal(off.length, 1)
  assert.deepEqual(off[0], { reviewPrCount: undefined })
  assert.equal(h.getSession('s1')!.reviewPrCount, undefined)
})

test('change 3: a job process busy, idle or waiting passes the entry status; an approval or a permission dialog passes "waiting"', () => {
  for (const status of ['busy', 'idle', 'waiting']) {
    const { h } = jobWithProcess({}, status)
    assert.equal(h.reviewCalls.at(-1)!.status, status, status)
    assert.deepEqual(h.reviewCalls.at(-1)!.state, STATE)
  }
  // Not a string: null.
  assert.equal(jobWithProcess({}, 7).h.reviewCalls.at(-1)!.status, null)
  // An approval waits: "waiting" whatever the entry says.
  for (const status of ['busy', 'idle']) {
    const { h } = jobWithProcess({ pending: new Set(['s1']) }, status)
    assert.equal(h.reviewCalls.at(-1)!.status, 'waiting', `pending, ${status}`)
  }
  // Its terminal shows a permission dialog.
  for (const status of ['busy', 'idle']) {
    const { h } = jobWithProcess({}, status, (h) => h.addRec('s1', { dialog: { permission: { tool: 'Bash' } } }))
    assert.equal(h.reviewCalls.at(-1)!.status, 'waiting', `dialog, ${status}`)
  }
})

test('change 3: applyAgentList after a poll that saw the job process passes its status, after one that did not, null', () => {
  const { h, reg } = jobWithProcess({}, 'busy')
  h.reviewCalls.length = 0
  reg.applyAgentList([JOB])
  assert.deepEqual(h.reviewCalls.map((c) => c.status), ['busy'])

  // Its process leaves the registry: the next poll doesn't see it.
  h.removeEntry(process.pid)
  reg.pollRegistry()
  h.reviewCalls.length = 0
  reg.applyAgentList([JOB])
  assert.deepEqual(h.reviewCalls.map((c) => c.status), [null])
})

test('change 3: an unreadable or non-object state file asks no reviewOf and puts no field', () => {
  for (const file of [null, '{not json', '[1, 2]', '"a string"', 'null']) {
    const h = fake({ reviews: new Map([['j1', 3]]) })
    if (file !== null) h.writeJobState('j1', file)
    const reg = openRegistry(h)
    reg.applyAgentList([JOB])
    h.writeEntry(process.pid, entry('s1', { kind: 'bg', jobId: 'j1', status: 'busy' }))
    reg.pollRegistry()
    assert.equal(h.reviewCalls.length, 0, String(file))
    assert.equal(reviewUpserts(h).length, 0, String(file))
    assert.equal(h.getSession('s1')!.reviewPrCount, undefined)
  }
})

test('change 3: answers of -1, 1.5, NaN, "2" and a throwing reviewOf put no field and throw nothing', () => {
  const answers: unknown[] = [-1, 1.5, NaN, '2', Infinity, null, () => { throw new Error('boom') }]
  for (const a of answers) {
    const h = fake({ reviews: new Map([['j1', a]]) })
    h.writeJobState('j1', STATE)
    const reg = openRegistry(h)
    assert.doesNotThrow(() => reg.applyAgentList([JOB]))
    h.writeEntry(process.pid, entry('s1', { kind: 'bg', jobId: 'j1', status: 'idle' }))
    assert.doesNotThrow(() => reg.pollRegistry())
    assert.ok(h.reviewCalls.length >= 2, String(a))
    assert.equal(reviewUpserts(h).length, 0, String(a))
    assert.equal(h.getSession('s1')!.reviewPrCount, undefined)
  }
  // A field already there goes when the answer turns bad.
  const reviews = new Map<string, unknown>([['j1', 4]])
  const h = fake({ reviews })
  h.writeJobState('j1', STATE)
  const reg = openRegistry(h)
  reg.applyAgentList([JOB])
  assert.equal(h.getSession('s1')!.reviewPrCount, 4)
  reviews.set('j1', () => { throw new Error('boom') })
  assert.doesNotThrow(() => reg.applyAgentList([JOB]))
  assert.equal(h.getSession('s1')!.reviewPrCount, undefined)
})

test('change 3: the same answer twice makes one upsert carrying reviewPrCount, not two', () => {
  const h = fake({ reviews: new Map([['j1', 2]]) })
  h.writeJobState('j1', STATE)
  const reg = openRegistry(h)
  reg.applyAgentList([JOB])
  reg.applyAgentList([JOB])
  reg.pollRegistry()
  reg.pollRegistry()
  assert.ok(h.reviewCalls.length >= 4)
  assert.deepEqual(reviewUpserts(h), [{ reviewPrCount: 2 }])
})

test('change 3: an interactive session that is not a job never has reviewOf asked', () => {
  const h = fake({ reviews: new Map([['j1', 2]]) })
  h.writeJobState('j1', STATE)
  const reg = openRegistry(h)
  h.writeEntry(process.pid, entry('s9', { kind: 'interactive', status: 'busy', jobId: 'j1' }))
  reg.pollRegistry()
  reg.applyAgentList([])
  reg.pollRegistry()
  assert.equal(h.getSession('s9')!.condition, 'busy')
  assert.equal(h.reviewCalls.length, 0)
  // A bg spare the list never named doesn't count either.
  h.writeEntry(process.pid, entry('spare', { kind: 'bg', jobId: 'j1', status: 'idle' }))
  reg.pollRegistry()
  assert.equal(h.reviewCalls.length, 0)
})

test('change 3: the field is taken off when the list stops naming a job, only after the 15,000 ms grace for a noted one', () => {
  const realNow = Date.now
  let now = 1_000_000
  try {
    Date.now = () => now
    const h = fake({ reviews: new Map([['j1', 2]]) })
    h.writeJobState('j1', STATE)
    const reg = openRegistry(h)
    reg.noteAgentJob('s1', 'j1')
    // Its claude registers in a terminal: the record has a pid, so the list's forgetting leaves the record be.
    h.writeEntry(process.pid, entry('s1', { kind: 'interactive', status: 'idle' }))
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.reviewPrCount, 2)
    assert.deepEqual(h.reviewCalls.map((c) => c.status), [null])

    now += 10_000
    reg.applyAgentList([])
    reg.pollRegistry()
    assert.equal(reg.agentJobOf('s1'), 'j1')
    assert.equal(h.getSession('s1')!.reviewPrCount, 2, 'kept in the grace')

    now += 6_000
    h.clearCalls()
    reg.applyAgentList([])
    assert.equal(reg.agentJobOf('s1'), null)
    reg.pollRegistry()
    assert.deepEqual(reviewUpserts(h), [{ reviewPrCount: undefined }])
    assert.equal(h.getSession('s1')!.reviewPrCount, undefined)
    assert.equal(h.getSession('s1')!.condition, 'resting')
  } finally {
    Date.now = realNow
  }
})

test('change 3: the field is taken off at the next poll when the setting goes off', () => {
  const h = fake({ reviews: new Map([['j1', 2]]) })
  h.writeJobState('j1', STATE)
  const reg = openRegistry(h)
  reg.applyAgentList([JOB])
  assert.equal(h.getSession('s1')!.reviewPrCount, 2)
  h.opts.agentsOn = false
  h.clearCalls()
  h.reviewCalls.length = 0
  reg.pollRegistry()
  assert.deepEqual(reviewUpserts(h), [{ reviewPrCount: undefined }])
  assert.equal(h.reviewCalls.length, 0)
})

test('change 3: removeFromHome takes the field off in its own final patch', () => {
  const h = fake({ reviews: new Map([['j1', 2]]) })
  h.writeJobState('j1', STATE)
  const reg = openRegistry(h)
  reg.applyAgentList([JOB])
  assert.equal(h.getSession('s1')!.reviewPrCount, 2)
  h.clearCalls()
  reg.removeFromHome('s1', null)
  const ups = h.upserts('s1')
  assert.equal(ups.length, 1)
  assert.ok('reviewPrCount' in ups[0]!)
  assert.equal(ups[0]!.reviewPrCount, undefined)
  assert.equal(h.getSession('s1')!.reviewPrCount, undefined)
})

test('change 3: a record that is over gets no field, and loses one it had', () => {
  const h = fake({ reviews: new Map([['j1', 2]]) })
  h.writeJobState('j1', STATE)
  // Already ended (its SessionEnd came first), its process still there: the list leaves its state to the poll.
  h.addRec('s1', { condition: 'over', pid: process.pid })
  const reg = openRegistry(h)
  reg.applyAgentList([JOB])
  reg.pollRegistry()
  assert.equal(h.reviewCalls.length, 0)
  assert.equal(reviewUpserts(h).length, 0)

  const h2 = fake({ reviews: new Map([['j1', 2]]) })
  h2.writeJobState('j1', STATE)
  h2.addRec('s1', { condition: 'over', pid: process.pid, reviewPrCount: 3 })
  const reg2 = openRegistry(h2)
  reg2.applyAgentList([JOB])
  reg2.pollRegistry()
  assert.equal(h2.reviewCalls.length, 0)
  assert.deepEqual(reviewUpserts(h2), [{ reviewPrCount: undefined }])
  assert.equal(h2.getSession('s1')!.reviewPrCount, undefined)
})
