import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Stoppage } from '../../../src/resume/contract.ts'
import { addSession, block, entry, HOUR, makeHost, MIN, OTHER, open, rec, SEC, SUB, T0 } from './helpers.ts'

function stored(t: Parameters<typeof makeHost>[0], es: Stoppage[]) {
  const h = makeHost(t, { stored: es })
  const tr = open(h)
  return { h, tr }
}

test('look: an unknown session is kept 12 h from the later of createdAt and liftedAt, then goes', async (t) => {
  const { h, tr } = stored(t, [
    entry({ sid: 'a', createdAt: T0, liftedAt: null }),
    entry({ sid: 'b', createdAt: T0, liftedAt: T0 + HOUR }),
  ])
  h.time = T0 + 12 * HOUR
  await tr.check()
  assert.equal(h.saves.length, 0)
  h.time = T0 + 12 * HOUR + 1
  await tr.check()
  assert.deepEqual(h.lastSaved().map((e) => e.sid), ['b'])
  h.time = T0 + 13 * HOUR + 1
  await tr.check()
  assert.deepEqual(h.lastSaved(), [])
})

test('look: an unknown session with an armed record is carried on once it is seen', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', state: 'armed', at: T0 + MIN, resetsAt: T0 })])
  h.time = T0 + 2 * MIN
  await tr.check()
  assert.equal(h.delivered.length, 0)
  addSession(h, { id: 's1' })
  h.time = T0 + 3 * MIN
  await tr.check()
  assert.equal(h.delivered.length, 1)
  assert.equal(rec(h, 's1')!.state, 'fired')
})

test('look: a session now on another provider: the record goes', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', state: 'armed', at: T0 + HOUR })])
  addSession(h, { id: 's1', providerId: OTHER })
  await tr.check()
  assert.equal(rec(h, 's1'), undefined)
})

test('look: fired goes once more than 15 minutes have passed, nothing else', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', state: 'fired', firedAt: T0, at: T0 })])
  addSession(h, { id: 's1', state: 'working', blocked: null })
  h.time = T0 + 15 * MIN
  await tr.check()
  assert.equal(h.saves.length, 0, 'busy does not remove a fired record')
  h.time = T0 + 15 * MIN + 1
  await tr.check()
  assert.equal(rec(h, 's1'), undefined)
})

test('look: ready goes after 12 h past at, or when busy', async (t) => {
  {
    const { h, tr } = stored(t, [entry({ sid: 's1', state: 'ready', at: T0 })])
    addSession(h, { id: 's1', state: 'ended' })
    h.time = T0 + 12 * HOUR
    await tr.check()
    assert.equal(h.saves.length, 0, 'ended does not remove a ready record')
    h.time = T0 + 12 * HOUR + 1
    await tr.check()
    assert.equal(rec(h, 's1'), undefined)
  }
  for (const state of ['working', 'starting'] as const) {
    const { h, tr } = stored(t, [entry({ sid: 's1', state: 'ready', at: T0 })])
    addSession(h, { id: 's1', state })
    await tr.check()
    assert.equal(rec(h, 's1'), undefined)
  }
})

test('look: busy and older than 5 s: the record goes', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', state: 'armed', at: T0 + HOUR, createdAt: T0 })])
  addSession(h, { id: 's1', state: 'working', blocked: block('limit') })
  h.time = T0 + 5 * SEC
  await tr.check()
  assert.equal(h.saves.length, 0)
  h.time = T0 + 5 * SEC + 1
  await tr.check()
  assert.equal(rec(h, 's1'), undefined)
})

test('look: ended: Claude Code’s armed record becomes the daemon’s exited and can carry on when asked', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', state: 'armed', by: 'claude', at: T0 + MIN, resetsAt: T0 + MIN, noticed: true })])
  addSession(h, { id: 's1', state: 'ended', term: null, blocked: block('limit') })
  await tr.check()
  let r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.by, 'hypernova')
  assert.equal(r.why, 'exited')
  assert.equal(r.at, T0 + MIN)
  // left as it is by further looks while the block stays
  h.time = T0 + 10 * MIN
  const saves = h.saves.length
  await tr.check()
  assert.equal(h.saves.length, saves)
  const view = tr.resumeFor('s1')!
  assert.equal(view.canSchedule, true)
  await tr.setAutoContinue('s1', true)
  r = rec(h, 's1')!
  assert.equal(r.state, 'armed')
  assert.equal(r.at, T0 + 10 * MIN + 60 * SEC, 'the reset has passed: from now')
  h.time = r.at!
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'fired')
  assert.equal(h.delivered.length, 1)
})

test('look: ended, exited, the block gone: lifted to ready keeping exited', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', state: 'off', why: 'exited', at: T0, resetsAt: T0 })])
  addSession(h, { id: 's1', state: 'ended', term: null, blocked: null })
  h.time = T0 + MIN
  await tr.check()
  const r = rec(h, 's1')!
  assert.equal(r.state, 'ready')
  assert.equal(r.why, 'exited')
})

test('look: ended: the daemon’s armed record goes on; the rest go', async (t) => {
  {
    const { h, tr } = stored(t, [entry({ sid: 's1', state: 'armed', at: T0, resetsAt: T0 })])
    addSession(h, { id: 's1', state: 'ended', term: null })
    await tr.check()
    assert.equal(rec(h, 's1')!.state, 'fired')
  }
  for (const e of [
    entry({ sid: 's1', state: 'off', why: 'setting' }),
    entry({ sid: 's1', state: 'off', by: 'claude' }),
    entry({ sid: 's1', state: 'hidden', providerId: OTHER, kind: 'provider' }),
    entry({ sid: 's1', state: 'off', why: 'cancelled', by: 'claude' }),
  ]) {
    const { h, tr } = stored(t, [e])
    addSession(h, { id: 's1', state: 'ended', providerId: e.providerId })
    await tr.check()
    assert.equal(rec(h, 's1'), undefined, JSON.stringify(e.why))
  }
})

test('look: a provider’s credit gone hides a daemon provider record; an armed one is re-armed for a later reset', async (t) => {
  for (const state of ['no_credit', 'bad_key'] as const) {
    for (const from of ['armed', 'off'] as const) {
      const { h, tr } = stored(t, [entry({ sid: 'p1', providerId: OTHER, kind: 'provider', state: from, at: T0 + HOUR, why: 'no_reset' })])
      addSession(h, { id: 'p1', providerId: OTHER, blocked: block('provider') })
      h.troubles.set(OTHER, { state, resetsAt: null })
      await tr.check()
      const r = rec(h, 'p1')!
      assert.equal(r.state, 'hidden')
      assert.equal(r.at, null)
      assert.equal(r.why, null)
      const saves = h.saves.length
      await tr.check()
      assert.equal(h.saves.length, saves, 'already hidden: nothing')
    }
  }
  {
    const { h, tr } = stored(t, [entry({ sid: 'p1', providerId: OTHER, kind: 'provider', state: 'armed', at: T0 + MIN })])
    addSession(h, { id: 'p1', providerId: OTHER, blocked: block('provider') })
    h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + HOUR })
    await tr.check()
    assert.equal(rec(h, 'p1')!.at, T0 + HOUR + 12_500)
    const saves = h.saves.length
    await tr.check()
    assert.equal(h.saves.length, saves, 'not again for the same reset')
    // an earlier reset does not move it
    h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + 30 * MIN })
    await tr.check()
    assert.equal(h.saves.length, saves)
  }
  {
    const { h, tr } = stored(t, [entry({ sid: 'p1', providerId: OTHER, kind: 'provider', state: 'armed', at: null })])
    addSession(h, { id: 'p1', providerId: OTHER, blocked: block('provider') })
    h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + HOUR })
    await tr.check()
    assert.equal(rec(h, 'p1')!.at, T0 + HOUR + 12_500)
  }
  {
    // Claude Code's provider record is not the daemon's: left alone
    const { h, tr } = stored(t, [entry({ sid: 'p1', providerId: OTHER, kind: 'provider', by: 'claude', noticed: true, state: 'off', at: T0 + HOUR })])
    addSession(h, { id: 'p1', providerId: OTHER, blocked: block('provider') })
    h.troubles.set(OTHER, { state: 'no_credit', resetsAt: null })
    await tr.check()
    assert.equal(h.saves.length, 0)
  }
})

test('look: a block gone lifts an off or hidden record once it is older than 5 s', async (t) => {
  for (const state of ['off', 'hidden'] as const) {
    const { h, tr } = stored(t, [entry({ sid: 's1', state, why: 'setting', createdAt: T0 })])
    addSession(h, { id: 's1', blocked: null })
    h.time = T0 + 5 * SEC
    await tr.check()
    assert.equal(h.saves.length, 0)
    h.time = T0 + 5 * SEC + 1
    await tr.check()
    const r = rec(h, 's1')!
    assert.equal(r.state, 'ready')
    assert.equal(r.why, null)
    assert.equal(r.liftedAt, h.time)
    assert.ok(h.logs.some((l) => l.includes('lifted')))
  }
  {
    const { h, tr } = stored(t, [entry({ sid: 's1', state: 'off', createdAt: T0 })])
    addSession(h, { id: 's1', blocked: block('limit') })
    h.time = T0 + HOUR
    await tr.check()
    assert.equal(h.saves.length, 0, 'still blocked: nothing')
  }
})

test('look: Claude Code’s armed record past 30 min becomes ready slept, unless working', async (t) => {
  const e = entry({ sid: 's1', state: 'armed', by: 'claude', at: T0, noticed: true })
  {
    const { h, tr } = stored(t, [e])
    addSession(h, { id: 's1', blocked: block('limit') })
    h.time = T0 + 30 * MIN
    await tr.check()
    assert.equal(h.saves.length, 0, 'not yet')
    h.time = T0 + 30 * MIN + 1
    await tr.check()
    const r = rec(h, 's1')!
    assert.equal(r.state, 'ready')
    assert.equal(r.why, 'slept')
    assert.equal(r.at, h.time)
    assert.equal(h.delivered.length, 0, 'Claude Code’s own plan is never delivered by the daemon')
  }
  {
    // working but the record not older than 5 s
    const { h, tr } = stored(t, [{ ...e, createdAt: T0 + 31 * MIN }])
    addSession(h, { id: 's1', state: 'working', blocked: block('limit') })
    h.time = T0 + 31 * MIN
    await tr.check()
    assert.equal(h.saves.length, 0)
  }
})

test('look: the 5 s notice window: hidden, a timer at 5.05 s, then announced', async (t) => {
  const h = makeHost(t)
  const s = addSession(h, { id: 's1', blocked: block('limit', { resetsAt: T0 + HOUR }) })
  const tr = open(h)
  tr.start()
  tr.onBlockChange('s1', s.blocked, T0)
  assert.equal(tr.resumeFor('s1'), null, 'hidden during the window')
  assert.deepEqual(tr.blockForClients(s), { cause: 'cap_hit', content: s.blocked!.text, refillTime: T0 + HOUR, wakeTime: null, pickUp: null })
  const timers = h.activeTimers()
  assert.equal(timers.length, 1)
  assert.equal(timers[0]!.ms, 5050)
  h.publishes.length = 0
  h.time = T0 + 4999
  await tr.check()
  assert.deepEqual(h.publishes, [])
  assert.equal(h.activeTimers()[0]!.ms, 51)
  h.time = T0 + 5050
  await tr.check()
  assert.deepEqual(h.publishes, ['s1'])
  assert.equal(h.activeTimers().length, 0, 'no more timer for it')
  assert.equal(tr.resumeFor('s1')!.condition, 'inactive')
  h.publishes.length = 0
  h.time = T0 + 25 * SEC
  await tr.check()
  assert.deepEqual(h.publishes, ['s1'])
  h.publishes.length = 0
  h.time = T0 + 25 * SEC + 1
  await tr.check()
  assert.deepEqual(h.publishes, [])
})

test('look: a noticed Claude Code record is not announced again', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', by: 'claude', noticed: true, state: 'armed', at: T0 + HOUR })])
  addSession(h, { id: 's1', blocked: block('limit') })
  h.time = T0 + 10 * SEC
  await tr.check()
  assert.deepEqual(h.publishes, [])
})

test('look: a second look while one runs does nothing', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', state: 'armed', at: T0, resetsAt: T0 })])
  addSession(h, { id: 's1' })
  let release!: () => void
  h.deliverScript.push(() => new Promise((res) => { release = () => res('sent') }))
  const first = tr.check()
  await new Promise((r) => setImmediate(r))
  assert.equal(h.delivered.length, 1)
  await tr.check()
  assert.equal(h.delivered.length, 1, 'the second look returned at once')
  release()
  await first
  assert.equal(rec(h, 's1')!.state, 'fired')
  // and a look can run again afterwards
  h.time = T0 + 16 * MIN
  await tr.check()
  assert.equal(rec(h, 's1'), undefined)
})

test('look: a stored fired record does not fire after a restart', async (t) => {
  const { h, tr } = stored(t, [entry({ sid: 's1', state: 'fired', at: T0 - MIN, firedAt: T0 - MIN, resetsAt: T0 - 2 * MIN })])
  addSession(h, { id: 's1' })
  tr.start()
  assert.equal(h.activeTimers().length, 0)
  await tr.check()
  assert.equal(h.delivered.length, 0)
})

test('look: records removed during a look are skipped', async (t) => {
  const { h, tr } = stored(t, [
    entry({ sid: 'a', state: 'armed', at: T0, resetsAt: T0 }),
    entry({ sid: 'b', state: 'armed', at: T0, resetsAt: T0 }),
  ])
  addSession(h, { id: 'a' })
  addSession(h, { id: 'b' })
  h.deliverScript.push(async () => {
    tr.onReply('b', T0 + SEC)
    return 'sent'
  })
  await tr.check()
  assert.deepEqual(h.delivered.map((d) => d.sid), ['a'])
  assert.deepEqual(h.lastSaved().map((e) => e.sid), ['a'])
  void SUB
})
