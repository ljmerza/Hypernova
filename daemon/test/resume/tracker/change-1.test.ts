// Change 1: three readings made exact.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, block, entry, makeHost, MIN, open, rec, SEC, T0 } from './helpers.ts'

test('change 1.1: a timer that fired has its handle cancelled when the timer is planned again', async (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 's1', state: 'armed', at: T0 + MIN, resetsAt: T0 })] })
  // Handles that record only whether cancel() was called; the host counts a handle live until then.
  const handles: { fn: () => void; ms: number; cancelCalled: number }[] = []
  h.setTimer = (fn, ms) => {
    const hd = { fn, ms, cancelCalled: 0 }
    handles.push(hd)
    return { cancel: () => { hd.cancelCalled += 1 } }
  }
  addSession(h, { id: 's1', blocked: block('limit') })
  h.deliverScript.push('later')
  const tr = open(h)
  tr.start()
  assert.equal(handles.length, 1)
  assert.equal(handles[0]!.ms, MIN)
  // the timer fires; its look ends with a new plan
  h.time = T0 + MIN
  handles[0]!.fn()
  await new Promise((r) => setImmediate(r))
  assert.equal(h.delivered.length, 1)
  assert.equal(handles[0]!.cancelCalled, 1, 'the fired timer’s handle is cancelled')
  const live = handles.filter((x) => x.cancelCalled === 0)
  assert.equal(live.length, 1, 'at most one handle is live')
  assert.equal(live[0]!.ms, 20 * SEC)
  // the regular look is unchanged: one only
  assert.equal(h.activeEverys().length, 1)
  // a change outside a look replaces the live one too
  tr.forgetAll()
  assert.equal(handles.filter((x) => x.cancelCalled === 0).length, 0)
  assert.ok(handles.every((x) => x.cancelCalled === 1), 'each handle cancelled once')
  assert.equal(h.activeEverys().length, 0)
})

test('change 1.2: a login record carries again through its firedAt, whatever its state', async (t) => {
  const h = makeHost(t)
  h.acct = { condition: 'signed_out', beganTime: T0 - MIN, cap: null }
  addSession(h, { id: 's1', blocked: block('logged_out') })
  const tr = open(h)
  tr.onBlockChange('s1', block('logged_out'), T0)
  // back: armed, then carried on
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = T0 + MIN
  await tr.check()
  h.time = T0 + MIN + 5 * SEC
  await tr.check()
  const firedAt = h.time
  assert.equal(rec(h, 's1')!.state, 'fired')
  assert.equal(h.delivered.length, 1)

  // lost again soon after: repeated, and back: ready
  h.time = firedAt + MIN
  h.acct = { condition: 'signed_out', beganTime: firedAt + 30 * SEC, cap: null }
  tr.onBlockChange('s1', block('logged_out'), firedAt + 30 * SEC)
  assert.equal(rec(h, 's1')!.why, 'repeated')
  assert.equal(rec(h, 's1')!.firedAt, firedAt)
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = firedAt + 2 * MIN
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'ready')
  assert.equal(rec(h, 's1')!.why, 'repeated')

  // lost a third time soon after: the ready login record still carries its firedAt
  h.time = firedAt + 3 * MIN
  h.acct = { condition: 'signed_out', beganTime: firedAt + 3 * MIN, cap: null }
  tr.onBlockChange('s1', block('logged_out'), firedAt + 3 * MIN)
  let r = rec(h, 's1')!
  assert.equal(r.state, 'hidden')
  assert.equal(r.why, 'repeated')
  assert.equal(r.firedAt, firedAt, 'carried over once more')
  // back: still not carried on, still ready
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = firedAt + 4 * MIN
  await tr.check()
  h.time = firedAt + 5 * MIN
  await tr.check()
  r = rec(h, 's1')!
  assert.equal(r.state, 'ready')
  assert.equal(r.why, 'repeated')
  assert.equal(h.delivered.length, 1)

  // long after the firedAt it counts again from scratch
  h.time = firedAt + 20 * MIN
  h.acct = { condition: 'signed_out', beganTime: firedAt + 20 * MIN, cap: null }
  tr.onBlockChange('s1', block('logged_out'), firedAt + 20 * MIN)
  r = rec(h, 's1')!
  assert.equal(r.why, null)
  assert.equal(r.firedAt, null)
})

test('change 1.2: a ready login record with a firedAt from before the block by more than 1 s still counts; a block older than that does not', (t) => {
  for (const [blockAt, repeated] of [[T0 - SEC, true], [T0 - SEC - 1, false]] as const) {
    const h = makeHost(t, { stored: [entry({ sid: 's1', kind: 'logged_out', login: true, state: 'ready', why: 'repeated', at: T0, firedAt: T0, since: T0 - 2 * MIN })] })
    h.time = T0 + MIN
    h.acct = { condition: 'signed_out', beganTime: null, cap: null }
    addSession(h, { id: 's1', blocked: block('logged_out') })
    const tr = open(h)
    tr.onBlockChange('s1', block('logged_out'), blockAt)
    const r = rec(h, 's1')!
    assert.equal(r.why, repeated ? 'repeated' : null)
    assert.equal(r.firedAt, repeated ? T0 : null)
  }
})

test('change 1.2: a non-login record still needs to be fired to count as again', (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 's1', state: 'ready', firedAt: T0, rearms: 1, since: T0 - MIN, resetsAt: T0 })] })
  h.sdk.add('s1')
  h.time = T0 + MIN
  addSession(h, { id: 's1', blocked: block('limit') })
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + 10 * MIN }), T0 + MIN)
  assert.equal(rec(h, 's1')!.rearms, 0)
})

test('change 1.3: Claude Code’s armed record whose session ended keeps its at and is lifted in the same look', async (t) => {
  const at = T0 + 3 * MIN
  const h = makeHost(t, {
    stored: [entry({ sid: 's1', state: 'armed', by: 'claude', at, resetsAt: T0 + MIN, noticed: true, noticeAt: T0 })],
  })
  addSession(h, { id: 's1', state: 'ended', term: null, blocked: block('limit') })
  const tr = open(h)
  h.time = T0 + MIN
  await tr.check()
  let r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.by, 'hypernova')
  assert.equal(r.why, 'exited')
  assert.equal(r.at, at, 'at unchanged')

  // the same, with no block left: lifted in that same look
  const h2 = makeHost(t, {
    stored: [entry({ sid: 's1', state: 'armed', by: 'claude', at, resetsAt: T0 + MIN, noticed: true, noticeAt: T0 })],
  })
  addSession(h2, { id: 's1', state: 'ended', term: null, blocked: null })
  const tr2 = open(h2)
  h2.time = T0 + MIN
  await tr2.check()
  r = rec(h2, 's1')!
  assert.equal(r.state, 'ready')
  assert.equal(r.why, 'exited')
  assert.equal(r.by, 'hypernova')
  assert.equal(r.at, T0 + MIN)
  assert.equal(r.liftedAt, T0 + MIN)
  assert.ok(h2.logs.some((l) => l.includes('exited')))
  assert.ok(h2.logs.some((l) => l.includes('lifted')))
})
