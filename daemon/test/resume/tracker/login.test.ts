import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, block, entry, HOUR, makeHost, MIN, OTHER, open, rec, SEC, SUB, T0, WORDS_FOR } from './helpers.ts'

const SIGNED_OUT_AT = T0 - MIN

function signedOut(t: Parameters<typeof makeHost>[0], ids: string[] = ['s1']) {
  const h = makeHost(t)
  h.acct = { condition: 'signed_out', beganTime: SIGNED_OUT_AT, cap: null }
  for (const id of ids) addSession(h, { id, blocked: block('logged_out') })
  const tr = open(h)
  return { h, tr }
}

test('login: followed and hidden while signed out', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  const r = rec(h, 's1')!
  assert.deepEqual(r, {
    sid: 's1',
    providerId: SUB,
    since: T0,
    kind: 'logged_out',
    text: block('logged_out').text,
    resetsAt: null,
    state: 'hidden',
    at: null,
    by: 'hypernova',
    why: null,
    rearms: 0,
    createdAt: T0,
    noticed: false,
    noticeAt: 0,
    firedAt: null,
    liftedAt: null,
    login: true,
  })
  assert.deepEqual(h.publishes, ['s1'])
  assert.ok(h.logs.some((l) => l.includes('followed')))
  assert.equal(tr.resumeFor('s1'), null)
  assert.deepEqual(tr.blockForClients(h.sessions.get('s1')!), { cause: 'signed_out', content: block('logged_out').text, refillTime: null, wakeTime: null, pickUp: null })
  assert.equal(tr.continueWords('s1'), WORDS_FOR.manualAfterLogin)
  // the same block again: nothing
  const saves = h.saves.length
  tr.onBlockChange('s1', block('logged_out'), T0)
  assert.equal(h.saves.length, saves)
  // looks while signed out leave it alone
  h.time = T0 + HOUR
  await tr.check()
  assert.equal(h.saves.length, saves)
})

test('login: replaces a limit record', (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0 - 10 * SEC)
  assert.equal(rec(h, 's1')!.kind, 'limit')
  tr.onBlockChange('s1', block('logged_out'), T0)
  assert.equal(rec(h, 's1')!.login, true)
})

test('login: none from more than 60 s before the sign-out, on another provider, or while not signed out', (t) => {
  {
    const { h, tr } = signedOut(t)
    tr.onBlockChange('s1', block('logged_out'), SIGNED_OUT_AT - 60 * SEC - 1)
    assert.equal(h.saves.length, 0)
    tr.onBlockChange('s1', block('logged_out'), SIGNED_OUT_AT - 60 * SEC)
    assert.equal(rec(h, 's1')!.login, true)
  }
  {
    const { h, tr } = signedOut(t)
    h.acct = { condition: 'signed_out', beganTime: null, cap: null }
    tr.onBlockChange('s1', block('logged_out'), T0 - 10 * HOUR)
    assert.equal(rec(h, 's1')!.login, true, 'sign-out moment unknown: made')
  }
  {
    const { h, tr } = signedOut(t)
    h.sessions.get('s1')!.providerId = OTHER
    tr.onBlockChange('s1', block('logged_out'), T0)
    assert.equal(h.saves.length, 0)
  }
  for (const state of ['fine', 'capped', 'unclear']) {
    const { h, tr } = signedOut(t)
    tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
    h.acct = { condition: state, beganTime: null, cap: null }
    tr.onBlockChange('s1', block('logged_out'), T0 + SEC)
    assert.equal(rec(h, 's1'), undefined, 'not made: any record goes')
  }
})

test('login: back with the setting on: armed 5 s then 4 s apart, oldest first, carried on once', async (t) => {
  const { h, tr } = signedOut(t, ['a', 'b', 'c'])
  tr.onBlockChange('b', block('logged_out'), T0 + 2 * SEC)
  tr.onBlockChange('a', block('logged_out'), T0 + 1 * SEC)
  tr.onBlockChange('c', block('logged_out'), T0 + 3 * SEC)
  h.time = T0 + MIN
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  await tr.check()
  assert.equal(rec(h, 'a')!.state, 'armed')
  assert.equal(rec(h, 'a')!.at, T0 + MIN + 5 * SEC)
  assert.equal(rec(h, 'b')!.at, T0 + MIN + 9 * SEC)
  assert.equal(rec(h, 'c')!.at, T0 + MIN + 13 * SEC)
  assert.equal(rec(h, 'a')!.liftedAt, T0 + MIN)
  assert.ok(h.logs.some((l) => l.includes(5)))
  assert.ok(h.logs.some((l) => l.includes(13)))
  for (const id of ['a', 'b', 'c']) {
    const v = tr.resumeFor(id)!
    assert.equal(v.condition, 'scheduled')
    assert.equal(v.actor, 'this_app')
    assert.equal(v.canAbort, true)
    h.sessions.get(id)!.blocked = null
    assert.equal(tr.blockForClients(h.sessions.get(id)!), null, 'an armed login record shows no block')
  }
  h.time = T0 + MIN + 5 * SEC
  await tr.check()
  assert.deepEqual(h.delivered, [{ sid: 'a', text: WORDS_FOR.afterLogin }])
  h.time = T0 + MIN + 13 * SEC
  await tr.check()
  await tr.check()
  assert.deepEqual(h.delivered.map((d) => d.sid), ['a', 'b', 'c'])
  for (const id of ['a', 'b', 'c']) assert.equal(rec(h, id)!.state, 'fired')
})

test('login: a clearing block runs the sign-in pass', (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = T0 + MIN
  tr.onBlockChange('s1', null, h.time)
  assert.equal(rec(h, 's1')!.state, 'armed')
  assert.equal(rec(h, 's1')!.at, T0 + MIN + 5 * SEC)
})

test('login: a clearing block while still signed out leaves it hidden', (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  const saves = h.saves.length
  tr.onBlockChange('s1', null, T0 + SEC)
  assert.equal(h.saves.length, saves)
})

test('login: back with the setting off: ready, shown as signed_in', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.loginOn = false
  h.time = T0 + MIN
  await tr.check()
  const r = rec(h, 's1')!
  assert.equal(r.state, 'ready')
  assert.equal(r.at, T0 + MIN)
  assert.equal(r.liftedAt, T0 + MIN)
  const s = h.sessions.get('s1')!
  s.blocked = null
  const view = { condition: 'due', moment: T0 + MIN, actor: 'this_app', canAbort: false, canSchedule: false, because: null }
  assert.deepEqual(tr.blockForClients(s), { cause: 'signed_in', content: block('logged_out').text, refillTime: null, wakeTime: null, pickUp: view })
  assert.deepEqual(tr.resumeFor('s1'), view)
  assert.equal(h.delivered.length, 0)
})

test('login: the setting turned off before the moment: ready at the moment', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = T0 + MIN
  await tr.check()
  tr.setLoginContinue(false)
  h.time = T0 + MIN + 5 * SEC
  await tr.check()
  const r = rec(h, 's1')!
  assert.equal(r.state, 'ready')
  assert.equal(r.at, h.time)
  assert.equal(r.liftedAt, h.time)
  assert.equal(h.delivered.length, 0)
})

test('login: flipping, lost again soon after carrying on, is not retried', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = T0 + MIN
  await tr.check()
  h.time = T0 + MIN + 5 * SEC
  await tr.check()
  const firedAt = h.time
  assert.equal(rec(h, 's1')!.state, 'fired')
  // lost again
  h.time = firedAt + 2 * MIN
  h.acct = { condition: 'signed_out', beganTime: firedAt + MIN, cap: null }
  tr.onBlockChange('s1', block('logged_out'), firedAt + MIN)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'hidden')
  assert.equal(r.why, 'repeated')
  assert.equal(r.firedAt, firedAt)
  assert.equal(r.rearms, 0)
  // back again: ready, not carried on
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = firedAt + 3 * MIN
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'ready')
  assert.equal(rec(h, 's1')!.why, 'repeated')
  assert.equal(h.delivered.length, 1)
})

test('login: lost again long after carrying on is carried on again', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = T0 + MIN
  await tr.check()
  h.time = T0 + MIN + 5 * SEC
  await tr.check()
  const firedAt = h.time
  h.time = firedAt + 15 * MIN
  h.acct = { condition: 'signed_out', beganTime: firedAt + 14 * MIN, cap: null }
  tr.onBlockChange('s1', block('logged_out'), firedAt + 14 * MIN)
  assert.equal(rec(h, 's1')!.why, null)
  assert.equal(rec(h, 's1')!.firedAt, null)
})

test('login: an earlier limit record that fired does not make a login record repeated', async (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 's1', state: 'fired', firedAt: T0 })] })
  addSession(h, { id: 's1' })
  h.acct = { condition: 'signed_out', beganTime: T0, cap: null }
  const tr = open(h)
  h.time = T0 + MIN
  tr.onBlockChange('s1', block('logged_out'), T0 + SEC)
  assert.equal(rec(h, 's1')!.why, null)
})

test('login: /login does not count as writing; anything else does', async (t) => {
  for (const [items, kept] of [
    [[{ ts: T0 + 5 * SEC, isUser: true, commandName: 'login' }], true],
    [[{ ts: T0 + 5 * SEC, isUser: true, commandName: '/login' }], true],
    [[{ ts: T0 + 5 * SEC, isUser: false, commandName: null }], true],
    [[{ ts: T0, isUser: true, commandName: null }], true],
    [[{ ts: T0 + 5 * SEC, isUser: true, commandName: null }], false],
    [[{ ts: T0 + 5 * SEC, isUser: true, commandName: 'compact' }], false],
  ] as const) {
    const { h, tr } = signedOut(t)
    tr.onBlockChange('s1', block('logged_out'), T0)
    h.timelines.set('s1', [...items])
    h.acct = { condition: 'fine', beganTime: null, cap: null }
    h.time = T0 + MIN
    await tr.check()
    assert.equal(rec(h, 's1')?.state, kept ? 'armed' : undefined, JSON.stringify(items))
  }
})

test('login: writing after it was armed: it goes at its moment', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = T0 + MIN
  await tr.check()
  h.timelines.set('s1', [{ ts: T0 + MIN + SEC, isUser: true, commandName: null }])
  h.time = T0 + MIN + 5 * SEC
  await tr.check()
  assert.equal(rec(h, 's1'), undefined)
  assert.equal(h.delivered.length, 0)
})

test('login: under a limit it waits; a far reset sets far without announcing; then ready', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'capped', beganTime: null, cap: { refillTime: T0 + 2 * HOUR, onCredits: false } }
  h.time = T0 + MIN
  const saves = h.saves.length
  await tr.check()
  assert.equal(h.saves.length, saves, 'waits')
  assert.equal(rec(h, 's1')!.state, 'hidden')
  h.acct = { condition: 'capped', beganTime: null, cap: { refillTime: T0 + MIN + 24 * HOUR + 1, onCredits: false } }
  h.publishes.length = 0
  await tr.check()
  assert.equal(rec(h, 's1')!.why, 'far')
  assert.equal(rec(h, 's1')!.state, 'hidden')
  assert.deepEqual(h.publishes, [], 'saved, not announced')
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'ready')
  assert.equal(rec(h, 's1')!.why, 'far')
})

test('login: under a limit with no limit facts waits too', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'capped', beganTime: null, cap: null }
  const saves = h.saves.length
  await tr.check()
  assert.equal(h.saves.length, saves)
})

test('login: limited while paying from credits goes ahead and is carried on', async (t) => {
  const { h, tr } = signedOut(t)
  tr.onBlockChange('s1', block('logged_out'), T0)
  h.acct = { condition: 'capped', beganTime: null, cap: { refillTime: T0 + 2 * HOUR, onCredits: true } }
  h.time = T0 + MIN
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'armed')
  h.time += 5 * SEC
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'fired')
})

test('login: other account states: the pass does nothing', async (t) => {
  for (const state of ['signed_out', 'unclear', 'error']) {
    const { h, tr } = signedOut(t)
    tr.onBlockChange('s1', block('logged_out'), T0)
    h.acct = { condition: state, beganTime: null, cap: null }
    const saves = h.saves.length
    await tr.check()
    assert.equal(h.saves.length, saves, state)
  }
})

test('login: signed out again (or limited) before its moment: hidden again', async (t) => {
  for (const acct of [
    { condition: 'signed_out', beganTime: null, cap: null },
    { condition: 'capped', beganTime: null, cap: { refillTime: T0 + HOUR, onCredits: false } },
    { condition: 'unclear', beganTime: null, cap: null },
  ]) {
    const { h, tr } = signedOut(t)
    tr.onBlockChange('s1', block('logged_out'), T0)
    h.acct = { condition: 'fine', beganTime: null, cap: null }
    h.time = T0 + MIN
    await tr.check()
    h.acct = acct
    h.time += 5 * SEC
    await tr.check()
    const r = rec(h, 's1')!
    assert.equal(r.state, 'hidden', acct.condition)
    assert.equal(r.at, null)
    assert.equal(r.liftedAt, null)
    assert.equal(h.delivered.length, 0)
  }
})

test('login: ended or job stopped while waiting and while armed: it goes', async (t) => {
  for (const when of ['waiting', 'armed'] as const) {
    for (const how of ['ended', 'stopped'] as const) {
      const { h, tr } = signedOut(t)
      tr.onBlockChange('s1', block('logged_out'), T0)
      if (when === 'armed') {
        h.acct = { condition: 'fine', beganTime: null, cap: null }
        h.time = T0 + MIN
        await tr.check()
        assert.equal(rec(h, 's1')!.state, 'armed')
      }
      if (how === 'ended') h.sessions.get('s1')!.state = 'ended'
      else h.stopped.add('s1')
      await tr.check()
      assert.equal(rec(h, 's1'), undefined, `${when} ${how}`)
    }
  }
})

test('login: back while the session is busy, ended or its job stopped: the pass removes it', async (t) => {
  for (const change of ['working', 'starting', 'ended', 'stopped'] as const) {
    const { h, tr } = signedOut(t)
    tr.onBlockChange('s1', block('logged_out'), T0)
    if (change === 'stopped') h.stopped.add('s1')
    else h.sessions.get('s1')!.state = change
    h.acct = { condition: 'fine', beganTime: null, cap: null }
    tr.onBlockChange('s1', null, T0 + SEC)
    assert.equal(rec(h, 's1'), undefined, change)
  }
})

test('login: an unknown session is left for later', async (t) => {
  const { h, tr } = signedOut(t, ['s1', 's2'])
  tr.onBlockChange('s1', block('logged_out'), T0)
  tr.onBlockChange('s2', block('logged_out'), T0 + SEC)
  h.sessions.delete('s1')
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  h.time = T0 + MIN
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'hidden')
  assert.equal(rec(h, 's2')!.at, T0 + MIN + 5 * SEC, 'the unknown one does not count as armed before it')
  addSession(h, { id: 's1' })
  h.time = T0 + 2 * MIN
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'armed')
  assert.equal(rec(h, 's1')!.at, T0 + 2 * MIN + 5 * SEC)
})

test('login: a record from before a restart', async (t) => {
  const stored = [entry({ sid: 's1', kind: 'logged_out', state: 'hidden', login: true, since: T0 - HOUR, createdAt: T0 - HOUR })]
  const h = makeHost(t, { stored })
  addSession(h, { id: 's1', blocked: null })
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  const tr = open(h)
  assert.equal(tr.continueWords('s1'), WORDS_FOR.manualAfterLogin)
  tr.start()
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'armed')
  h.time += 5 * SEC
  await tr.check()
  assert.deepEqual(h.delivered, [{ sid: 's1', text: WORDS_FOR.afterLogin }])
})

test('setLoginContinue: stored only when it changes, and logged', (t) => {
  const h = makeHost(t)
  const tr = open(h)
  tr.setLoginContinue(true)
  assert.deepEqual(h.storedLoginContinue, [])
  tr.setLoginContinue(false)
  assert.deepEqual(h.storedLoginContinue, [false])
  assert.ok(h.logs.some((l) => l.includes('off')))
  tr.setLoginContinue(false)
  tr.setLoginContinue(true)
  assert.deepEqual(h.storedLoginContinue, [false, true])
})

test('continueWords: manual for a session without a login record', (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 's1' })] })
  const tr = open(h)
  assert.equal(tr.continueWords('s1'), WORDS_FOR.manual)
  assert.equal(tr.continueWords('nobody'), WORDS_FOR.manual)
})
