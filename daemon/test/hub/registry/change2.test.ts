// Change 2: the wire's new names (records under the `Session` rows' names, the job.died message's new keys).

import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openRegistry } from '../../../src/hub/registry/registry.ts'
import { makeFake, entry, type Double } from './helpers.ts'
import type { JobDeath, JobSeen } from '../../../src/hub/registry/contract.ts'

let fakes: Double[] = []
const fake = (...a: Parameters<typeof makeFake>) => {
  const f = makeFake(...a)
  fakes.push(f)
  return f
}
afterEach(() => {
  for (const f of fakes) f.cleanup()
  fakes = []
})

const OLD_SESSION_KEYS = ['id', 'title', 'cwd', 'origin', 'state', 'activity', 'lastActivityAt', 'turnStartedAt', 'question', 'term', 'menu', 'agent', 'createdAt', 'agentOutdated']

test('change 2: a job death sends exactly the new shape of {t:"job.died"}', () => {
  // As in wire/after/ws-job-died.json.
  const want = {
    topic: 'job.died',
    chatRef: 'sess-died',
    chore: 'died0001',
    cause: 'exit 1 — Error: the API refused the request',
    moment: 1800000000000,
  }
  const h = fake({ jobEnds: new Map([['died0001', { state: 'failed', reason: want.cause, respawning: false }]]) })
  // The host's own record of deaths (kept on disk under its old names) says when.
  h.seeJobs = (jobs: JobSeen[]): JobDeath[] =>
    jobs.filter((j) => j.state === 'failed').map((j) => ({ job: j.job, sessionId: j.sessionId, reason: j.reason, at: want.moment }))
  const reg = openRegistry(h)
  reg.applyAgentList([{ id: 'died0001', sessionId: 'sess-died', cwd: '/w', state: 'failed', startedAt: 3000 }])
  const sent = h.called('broadcast').map((c) => c.args[0])
  assert.equal(sent.length, 1)
  assert.deepEqual(sent[0], want)
  assert.deepEqual(Object.keys(sent[0] as object).sort(), ['chatRef', 'chore', 'cause', 'moment', 'topic'].sort())
})

test('change 2: a record made from Claude Code\'s registry has its session fields under the new names, with the new state and origin words', () => {
  const realNow = Date.now
  try {
    Date.now = () => 100_000
    const h = fake()
    const reg = openRegistry(h)
    // Claude Code's registry keeps its own names (sessionId, cwd, status, statusUpdatedAt, name).
    h.writeRaw('a.json', JSON.stringify({ pid: process.pid, ...entry('busy-one', { cwd: '/proj', status: 'busy', statusUpdatedAt: 90_000, name: 'fix-it' }) }))
    h.writeRaw('b.json', JSON.stringify({ pid: process.pid, ...entry('waiting-one', { status: 'waiting', statusUpdatedAt: 80_000 }) }))
    h.writeRaw('c.json', JSON.stringify({ pid: process.pid, ...entry('idle-one', { status: 'idle' }) }))
    reg.pollRegistry()

    const created = h.upserts('busy-one')[0]!
    assert.deepEqual(created, { workFolder: '/proj', startedIn: 'tty', recentTime: 90_000 })

    const a = h.getSession('busy-one')!
    assert.equal(a.ref, 'busy-one')
    assert.equal(a.workFolder, '/proj')
    assert.equal(a.startedIn, 'tty')
    assert.equal(a.condition, 'busy')
    assert.equal(a.roundLaunchTime, 90_000)
    assert.equal(a.recentTime, 90_000)
    assert.equal(a.heading, 'fix-it')
    assert.equal(a.inquiry, null)
    assert.equal(a.pid, process.pid, 'a private field keeps its name')
    assert.equal(h.getSession('waiting-one')!.condition, 'your_turn')
    assert.equal(h.getSession('idle-one')!.condition, 'resting')
    assert.equal(h.getSession('idle-one')!.busyWith, null)

    // Its process gone from the registry: over.
    h.writeRaw('a.json', '{caught mid-write')
    reg.pollRegistry()
    assert.equal(h.getSession('busy-one')!.condition, 'over')

    // A job's record made from the list: launching, then (unlisted, a conversation) over.
    const h2 = fake({ transcripts: new Set(['job-one']) })
    const reg2 = openRegistry(h2)
    reg2.applyAgentList([{ id: 'j1', sessionId: 'job-one', cwd: '/w', state: 'working', startedAt: 3000 }])
    assert.deepEqual(h2.upserts('job-one')[0], { workFolder: '/w', startedIn: 'tty', condition: 'over', recentTime: 3000, madeTime: 3000 })
    assert.equal(h2.getSession('job-one')!.condition, 'launching')

    for (const patch of [...h.upserts(), ...h2.upserts()]) {
      for (const k of OLD_SESSION_KEYS) assert.ok(!(k in patch), `old key ${k} in ${JSON.stringify(patch)}`)
      if ('condition' in patch) assert.ok(['launching', 'busy', 'your_turn', 'resting', 'error', 'over'].includes(patch.condition as string))
      if ('startedIn' in patch) assert.ok(['this_app', 'tty'].includes(patch.startedIn as string))
    }
  } finally {
    Date.now = realNow
  }
})
