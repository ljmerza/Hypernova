import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost } from './host.ts'

function setup(t: any) {
  const s = makeHost()
  const clock = { now: 1_000_000 }
  t.mock.method(Date, 'now', () => clock.now)
  return { s, clock, p: s.t }
}

test('notePaste keeps a note claimable by the same text, squashed, giving back the raw trimmed text', (t) => {
  const { s, p } = setup(t)
  try {
    p.notePaste('T', 'c1', '  fix   the\nbug  ')
    assert.deepEqual(p.claimPaste('T', 'fix the bug'), { clientId: 'c1', bash: false, text: 'fix   the\nbug' })
  } finally {
    s.close()
  }
})

test('a note starting with ! (leading spaces aside) is a bash note', (t) => {
  const { s, p } = setup(t)
  try {
    p.notePaste('T', 'c1', '   !ls -la')
    assert.deepEqual(p.claimPaste('T', '!ls -la'), { clientId: 'c1', bash: true, text: '!ls -la' })
  } finally {
    s.close()
  }
})

test('notePaste drops the terminal\'s notes older than 60 seconds', (t) => {
  const { s, p, clock } = setup(t)
  try {
    p.notePaste('T', 'c1', 'old')
    clock.now += 60_000
    p.notePaste('T', 'c2', 'new')
    clock.now -= 60_000 // even back in time, the old note is gone
    assert.equal(p.claimPaste('T', 'old'), null)
  } finally {
    s.close()
  }
})

test('the 60-second edge: claimable at 59,999 ms, not at 60,000 ms', (t) => {
  const { s, p, clock } = setup(t)
  try {
    p.notePaste('T', 'c1', 'edge')
    p.notePaste('T', 'c2', 'edge')
    clock.now += 59_999
    assert.equal(p.claimPaste('T', 'edge')?.clientId, 'c1')
    clock.now += 1
    assert.equal(p.claimPaste('T', 'edge'), null)
    assert.equal(p.claimRewritten('T', clock.now), null)
  } finally {
    s.close()
  }
})

test('rule 7: a queue entry claims only a note with the same text', (t) => {
  const { s, p } = setup(t)
  try {
    p.notePaste('T', 'c1', 'alpha')
    assert.equal(p.claimPaste('T', 'beta'), null)
    assert.equal(p.claimPaste('OTHER', 'alpha'), null, 'another terminal\'s notes are not its own')
    assert.equal(p.claimPaste(null, 'alpha'), null, 'no terminal id: null')
    assert.equal(p.claimPaste(undefined, 'alpha'), null)
    assert.equal(p.claimPaste('T', 'alpha')?.clientId, 'c1')
  } finally {
    s.close()
  }
})

test('rule 7: a queue entry never claims a note already claimed; the oldest matching note goes first', (t) => {
  const { s, p, clock } = setup(t)
  try {
    p.notePaste('T', 'c1', 'same')
    clock.now += 10
    p.notePaste('T', 'c2', 'same')
    assert.equal(p.claimPaste('T', 'same')?.clientId, 'c1')
    assert.equal(p.claimPaste('T', 'same')?.clientId, 'c2')
    assert.equal(p.claimPaste('T', 'same'), null)
  } finally {
    s.close()
  }
})

test('rule 7: a queue entry never claims a note after it was forgotten', (t) => {
  const { s, p } = setup(t)
  try {
    p.notePaste('T', 'c1', 'gone')
    p.notePaste('T', 'c2', 'gone')
    p.forgetPaste('T', 'c1')
    assert.equal(p.claimPaste('T', 'gone')?.clientId, 'c2')
    assert.equal(p.claimPaste('T', 'gone'), null)
  } finally {
    s.close()
  }
})

test('rule 7: forgetPaste with afterMs keeps a queued note claimable by a queue entry only until then', (t) => {
  const { s, p, clock } = setup(t)
  try {
    p.notePaste('T', 'c1', 'queued one')
    p.notePaste('T', 'c1', 'queued two')
    p.forgetPaste('T', 'c1', 500)
    clock.now += 500
    assert.equal(p.claimPaste('T', 'queued one')?.clientId, 'c1', 'at its limit: still claimable')
    clock.now += 1
    assert.equal(p.claimPaste('T', 'queued two'), null, 'past its limit: a prompt typed later can\'t take its name')
    assert.equal(p.claimRewritten('T', clock.now), null, 'queued: never a rewritten prompt\'s')
  } finally {
    s.close()
  }
})

test('rule 7: a queue entry never claims a note that was typed, but a rewritten prompt may until its limit', (t) => {
  const { s, p, clock } = setup(t)
  try {
    p.notePaste('T', 'c1', 'typed it')
    p.keepTyped('T', 'c1', 1000)
    assert.equal(p.claimPaste('T', 'typed it'), null)
    assert.equal(p.claimPaste('T', null, clock.now), null)
    clock.now += 1000
    assert.deepEqual(p.claimRewritten('T', clock.now), { clientId: 'c1', bash: false, text: 'typed it' })
    assert.equal(p.claimRewritten('T', clock.now), null, 'claimed once')

    p.notePaste('T', 'c2', 'typed too')
    p.keepTyped('T', 'c2', 1000)
    clock.now += 1001
    assert.equal(p.claimRewritten('T', clock.now), null, 'past its limit')
  } finally {
    s.close()
  }
})

test('rule 7: a queue entry with no text claims only a note made at or before its own time', (t) => {
  const { s, p, clock } = setup(t)
  try {
    const t0 = clock.now
    clock.now += 100
    p.notePaste('T', 'c1', 'anything')
    assert.equal(p.claimPaste('T', null, t0), null, 'the note came after the entry')
    assert.equal(p.claimPaste('T', null, t0 + 100)?.clientId, 'c1', 'at its own time')
    p.notePaste('T', 'c2', 'x')
    clock.now += 5
    assert.equal(p.claimPaste('T', null)?.clientId, 'c2', 'ts defaults to now')
  } finally {
    s.close()
  }
})

test('claimRewritten takes the oldest note noted at or before ts that is unqueued, or typed within its limit', (t) => {
  const { s, p, clock } = setup(t)
  try {
    p.notePaste('T', 'c1', 'first')
    clock.now += 10
    p.notePaste('T', 'c2', 'second')
    assert.equal(p.claimRewritten('T', clock.now - 20), null, 'both after ts')
    assert.equal(p.claimRewritten('T', clock.now - 10)?.clientId, 'c1')
    assert.equal(p.claimRewritten('T', clock.now)?.clientId, 'c2')
    assert.equal(p.claimRewritten(null, clock.now), null)
  } finally {
    s.close()
  }
})
