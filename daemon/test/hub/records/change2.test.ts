// Change 2: the agent's own working word, carried on the record.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, SESSION_KEYS } from './host.ts'

/** A held record in a turn (working). */
function working(t: Parameters<typeof fakeClock>[0]) {
  const clock = fakeClock(t)
  const env = setup()
  const r = env.recs.upsertSession('s1', { condition: 'busy' })
  clock.now += 1000
  return { ...env, r, clock }
}

test('change 2: a word given in a turn is in the view, with one message for that patch', (t) => {
  const { recs, r, sessionMsgs } = working(t)
  const before = sessionMsgs().length
  recs.upsertSession('s1', { verb: 'Pondering' })
  assert.equal(recs.view(r).verb, 'Pondering')
  assert.equal(r.verb, 'Pondering')
  const msgs = sessionMsgs().slice(before)
  assert.equal(msgs.length, 1)
  assert.equal(msgs[0].chat.verb, 'Pondering')
  assert.ok(SESSION_KEYS.has('verb'))
})

test('change 2: the same word again sends nothing', (t) => {
  const { recs, sessionMsgs } = working(t)
  recs.upsertSession('s1', { verb: 'Pondering' })
  const before = sessionMsgs().length
  recs.upsertSession('s1', { verb: 'Pondering' })
  assert.equal(sessionMsgs().length, before)
})

test('change 2: a blank or empty word leaves no verb key in the view', (t) => {
  const { recs, r, sessionMsgs } = working(t)
  recs.upsertSession('s1', { verb: '   ' })
  assert.ok(!('verb' in recs.view(r)))
  recs.upsertSession('s1', { verb: '' })
  assert.ok(!('verb' in recs.view(r)))
  for (const m of sessionMsgs()) assert.ok(!('verb' in m.chat))
})

test('change 2: {verb: null} or {verb: undefined} takes the word off, with one message', (t) => {
  const { recs, r, sessionMsgs } = working(t)
  recs.upsertSession('s1', { verb: 'Pondering' })
  let before = sessionMsgs().length
  recs.upsertSession('s1', { verb: null })
  assert.ok(!('verb' in recs.view(r)))
  let msgs = sessionMsgs().slice(before)
  assert.equal(msgs.length, 1)
  assert.ok(!('verb' in msgs[0].chat))

  recs.upsertSession('s1', { verb: 'Musing' })
  before = sessionMsgs().length
  recs.upsertSession('s1', { verb: undefined })
  assert.ok(!('verb' in recs.view(r)))
  msgs = sessionMsgs().slice(before)
  assert.equal(msgs.length, 1)
  assert.ok(!('verb' in msgs[0].chat))
})

for (const state of ['resting', 'over', 'error'] as const) {
  test(`change 2: going ${state} out of a turn drops the word in that same patch (one message)`, (t) => {
    const { recs, r, sessionMsgs, clock } = working(t)
    recs.upsertSession('s1', { verb: 'Pondering' })
    clock.now += 500
    const before = sessionMsgs().length
    recs.upsertSession('s1', { condition: state })
    const msgs = sessionMsgs().slice(before)
    assert.equal(msgs.length, 1)
    assert.equal(msgs[0].chat.condition, state)
    assert.ok(!('verb' in msgs[0].chat))
    assert.ok(!('verb' in r), 'the record no longer holds a word')
    assert.ok(!('verb' in recs.view(r)))
  })
}

test('change 2: setState idle out of a turn drops the word too', (t) => {
  const { recs, r } = working(t)
  recs.upsertSession('s1', { verb: 'Pondering' })
  recs.setState('s1', 'resting')
  assert.ok(!('verb' in r))
})

test('change 2: a patch going out of a turn that names the word keeps it', (t) => {
  const { recs, r, sessionMsgs } = working(t)
  recs.upsertSession('s1', { verb: 'Musing' })
  const before = sessionMsgs().length
  recs.upsertSession('s1', { condition: 'resting', verb: 'Pondering' })
  assert.equal(r.verb, 'Pondering')
  assert.equal(recs.view(r).verb, 'Pondering')
  assert.equal(sessionMsgs().length - before, 1)
})

test('change 2: needs_you and back to working keeps the word', (t) => {
  const { recs, r, clock } = working(t)
  recs.upsertSession('s1', { verb: 'Pondering' })
  clock.now += 1000
  recs.upsertSession('s1', { condition: 'your_turn' })
  assert.equal(recs.view(r).verb, 'Pondering')
  clock.now += 1000
  recs.upsertSession('s1', { condition: 'busy' })
  assert.equal(recs.view(r).verb, 'Pondering')
  recs.upsertSession('s1', { condition: 'busy' })
  assert.equal(recs.view(r).verb, 'Pondering')
})

test('change 2: a patch with a state but out of a turn before and after leaves the word alone', (t) => {
  fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('s1', { verb: 'Pondering' })
  recs.upsertSession('s1', { condition: 'resting' })
  assert.equal(r.verb, 'Pondering')
})

test('change 2: a record never given a word has no verb key', () => {
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', { condition: 'busy' })
  assert.ok(!('verb' in recs.view(r)))
  assert.ok(!('verb' in r))
  for (const m of sessionMsgs()) assert.ok(!('verb' in m.chat))
})

test('change 2: a record taken off Home while it has a word loses it', (t) => {
  const { recs, r, s, sessionMsgs } = working(t)
  recs.upsertSession('s1', { verb: 'Pondering' })
  s.deleted.add('s1')
  const before = sessionMsgs().length
  recs.upsertSession('s1', { latestWords: 'late words' })
  assert.equal(r.condition, 'over')
  assert.ok(!('verb' in r))
  assert.ok(!('verb' in recs.view(r)))
  const msgs = sessionMsgs().slice(before)
  assert.equal(msgs.length, 1)
  assert.ok(!('verb' in msgs[0].chat))
})
