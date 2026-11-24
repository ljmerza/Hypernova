import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, userLine, replyLine, queueLine, T0 } from './host.ts'

function setup(lines: object[] = [userLine('u1', null, 'start'), replyLine('a1', 'u1', 'm1', 'working on it')]) {
  const s = makeHost()
  const path = s.transcript('q1', lines)
  const r = s.rec('q1', { transcriptPath: path, tty: { ref: 'T1' } })
  return { s, r, path }
}

const queueUpserts = (s: ReturnType<typeof makeHost>) => s.upserts.filter((u) => 'upcoming' in u.patch)

test('rule 4: a queue left over from before anyone watched is emptied on the first read when Claude Code is idle', () => {
  const { s, r } = setup([userLine('u1', null, 'start'), queueLine('enqueue', 'left over', T0 + 1)])
  try {
    s.opts.busy = false
    const st = s.t.ensureParsed(r)
    assert.deepEqual(st.queue, [])
    assert.deepEqual(r.upcoming, [])
    assert.equal(r.waitingCount, 0)
  } finally {
    s.close()
  }
})

test('rule 4: a queue left over is kept on the first read while Claude Code is busy', () => {
  const { s, r } = setup([userLine('u1', null, 'start'), queueLine('enqueue', 'left over', T0 + 1)])
  try {
    s.opts.busy = true
    const st = s.t.ensureParsed(r)
    assert.equal(st.queue.length, 1)
    assert.equal(r.waitingCount, 1)
    assert.equal(r.upcoming[0].content, 'left over')
    assert.equal(st.queueChanged, false, 'published and cleared')
  } finally {
    s.close()
  }
})

test('ensureParsed releases every held prompt and refreshes the to-do list and the turn', () => {
  const { s, r } = setup([
    userLine('u1', null, 'start'),
    queueLine('enqueue', 'squeezed in', T0 + 1),
    queueLine('remove', 'squeezed in', T0 + 2, { reason: 'absorbed_mid_turn', commandUuid: 'cu1' }),
  ])
  try {
    const st = s.t.ensureParsed(r)
    assert.equal(st.absorbed.size, 0)
    assert.equal((st.byId.get('cu1') as any)?.content, 'squeezed in')
    assert.deepEqual(s.of('refreshTodo'), [['q1']])
    assert.ok(s.of('refreshTurn').length >= 1)
  } finally {
    s.close()
  }
})

test('the queue is published once per change', () => {
  const { s, r, path } = setup()
  try {
    s.opts.busy = true
    s.t.ensureParsed(r)
    s.upserts.length = 0
    s.append(path, [queueLine('enqueue', 'next thing', T0 + 10)])
    s.t.readQueueNow('q1')
    assert.equal(queueUpserts(s).length, 1)
    assert.deepEqual(queueUpserts(s)[0].patch, { upcoming: r.upcoming, waitingCount: 1 })
    assert.equal(r.upcoming[0].content, 'next thing')
    s.t.readQueueNow('q1')
    s.t.pollTranscripts()
    assert.equal(queueUpserts(s).length, 1, 'no change, no publishing')
  } finally {
    s.close()
  }
})

test('the queue is never published for an SDK or a Codex session, and pollTranscripts reads neither', () => {
  for (const kind of ['sdk', 'codex'] as const) {
    const { s, r, path } = setup()
    try {
      if (kind === 'sdk') s.opts.sdk.add('q1')
      else r.engine = 'codex'
      s.opts.busy = true
      s.t.ensureParsed(r)
      s.append(path, [queueLine('enqueue', 'next thing', T0 + 10)])
      s.t.pollTranscripts()
      assert.equal(r.parse!.queue.length, 0, `${kind}: not read by the poll`)
      s.t.readQueueNow('q1')
      assert.equal(r.parse!.queue.length, 1, `${kind}: read on request`)
      assert.equal(queueUpserts(s).length, 0, `${kind}: never published`)
      assert.equal(r.parse!.queueChanged, false)
    } finally {
      s.close()
    }
  }
})

test('a Codex session with no transcript still gets an empty parse on request', () => {
  const s = makeHost()
  try {
    const r = s.rec('cx', { engine: 'codex', transcriptPath: s.root + '/none.jsonl' })
    const st = s.t.ensureParsed(r)
    assert.deepEqual(st.events, [])
    assert.equal(r.parse, st)
  } finally {
    s.close()
  }
})

test('pollTranscripts empties the queue after 3 idle seconds, not before, and not while the registry says busy', (t) => {
  const { s, r } = setup([userLine('u1', null, 'start'), queueLine('enqueue', 'stuck', T0 + 1)])
  try {
    let now = 1_000_000
    t.mock.method(Date, 'now', () => now)
    s.opts.busy = true
    s.t.ensureParsed(r)
    assert.equal(r.waitingCount, 1)
    r.condition = 'resting'
    r.recentTime = now - 3000
    s.opts.busy = false
    s.t.pollTranscripts()
    assert.equal(r.waitingCount, 1, 'exactly 3 seconds: not yet')
    now += 1
    s.opts.busy = true
    s.t.pollTranscripts()
    assert.equal(r.waitingCount, 1, 'busy: kept')
    s.opts.busy = false
    r.condition = 'busy'
    s.t.pollTranscripts()
    assert.equal(r.waitingCount, 1, 'busy: kept')
    r.condition = 'resting'
    s.t.pollTranscripts()
    assert.equal(r.waitingCount, 0)
    assert.deepEqual(r.upcoming, [])
    assert.deepEqual(r.parse!.queue, [])
  } finally {
    s.close()
  }
})

test('pollTranscripts empties the queue of an ended session, and nulls the taken prompts\' entries', () => {
  const { s, r, path } = setup()
  try {
    s.opts.busy = true
    s.t.ensureParsed(r)
    s.append(path, [
      queueLine('enqueue', 'one', T0 + 10),
      queueLine('enqueue', 'two', T0 + 11),
      queueLine('remove', 'one', T0 + 12, { reason: 'absorbed_mid_turn', commandUuid: 'cu1' }),
    ])
    s.t.readQueueNow('q1')
    assert.equal(r.waitingCount, 2, 'the taken one shows until its line comes')
    r.condition = 'over'
    s.t.pollTranscripts()
    assert.equal(r.waitingCount, 0)
    assert.equal(r.parse!.absorbed.get('cu1')!.entry, null)
  } finally {
    s.close()
  }
})

test('pollTranscripts reads, releases prompts taken more than 3 seconds ago, emits and marks activity', (t) => {
  const { s, r, path } = setup()
  try {
    let now = 2_000_000
    t.mock.method(Date, 'now', () => now)
    s.opts.busy = true
    s.t.ensureParsed(r)
    s.append(path, [
      queueLine('enqueue', 'one', T0 + 10),
      queueLine('remove', 'one', T0 + 12, { reason: 'absorbed_mid_turn', commandUuid: 'cu1' }),
    ])
    r.condition = 'busy'
    s.sent.length = 0
    s.t.pollTranscripts()
    assert.equal(r.parse!.byId.has('cu1'), false, 'held for now')
    assert.equal(r.recentTime, now, 'the step changed nothing visible, but the queue moved')
    now += 3001
    s.t.pollTranscripts()
    assert.equal(r.parse!.byId.has('cu1'), true)
    assert.ok(s.sent.some((m) => m.topic === 'post.added' && m.post.ref === 'cu1'))
    assert.equal(r.recentTime, now)
  } finally {
    s.close()
  }
})

test('finalRead reads what was appended and releases every held prompt', () => {
  const { s, r, path } = setup()
  try {
    s.t.ensureParsed(r)
    s.append(path, [
      queueLine('enqueue', 'last words', T0 + 10),
      queueLine('remove', 'last words', T0 + 12, { reason: 'absorbed_mid_turn', commandUuid: 'cu9' }),
    ])
    s.sent.length = 0
    s.t.finalRead('q1')
    assert.ok(s.sent.some((m) => m.topic === 'post.added' && m.post.ref === 'cu9'))
    assert.equal(r.parse!.absorbed.size, 0)
    s.t.finalRead('nobody')
  } finally {
    s.close()
  }
})

test('rule 7: a queue entry read from the transcript claims the phone send it came from', () => {
  const { s, r, path } = setup()
  try {
    s.opts.busy = true
    s.t.ensureParsed(r)
    s.t.notePaste('T1', 'phone-a', '  please also run the tests  ')
    s.t.notePaste('T1', 'phone-b', 'something else')
    s.append(path, [queueLine('enqueue', 'please also run the tests', T0 + 10)])
    s.t.readQueueNow('q1')
    assert.equal(r.upcoming[0].sendRef, 'phone-a')
    assert.equal(s.t.claimPaste('T1', 'please also run the tests'), null, 'claimed once')
    r.tty = { ref: 'T2' }
    s.t.notePaste('T1', 'phone-c', 'third')
    s.append(path, [queueLine('enqueue', 'third', T0 + 20)])
    s.t.readQueueNow('q1')
    assert.equal(r.upcoming[1].sendRef, null, 'the hook asks the terminal the record is in now')
  } finally {
    s.close()
  }
})
