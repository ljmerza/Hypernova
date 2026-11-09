import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup } from './setup.ts'
import { openResumeTracker } from '../../src/resume/tracker.ts'
import { block, storedEntry, T0, SEC, MIN, HOUR, OTHER, WORDS } from './fakes.ts'

function signedOut() {
  const x = setup()
  x.w.account = { state: 'logged_out', since: T0 - 30 * SEC, limit: null }
  return x
}
const loggedOut = () => block('logged_out', { text: 'Please run /login' })

test('a lost login is followed, hidden, while signed out', async () => {
  const x = signedOut()
  const s = x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', loggedOut(), T0 - 10 * SEC)
  assert.deepEqual(x.entry('s1'), {
    sid: 's1', providerId: 'claude', since: T0 - 10 * SEC, kind: 'logged_out', text: 'Please run /login', resetsAt: null,
    state: 'hidden', at: null, by: 'hypernova', why: null, rearms: 0, createdAt: T0, noticed: false, noticeAt: 0,
    firedAt: null, liftedAt: null, login: true,
  })
  s.blocked = loggedOut()
  assert.equal(x.t.resumeFor('s1'), null)
  assert.deepEqual(x.t.blockForClients(s), s.blocked)
  assert.equal(x.t.continueWords('s1'), WORDS.manualAfterLogin)
  assert.equal(x.t.continueWords('other'), WORDS.manual)

  const saves = x.w.saves.length
  x.t.onBlockChange('s1', loggedOut(), T0 - 10 * SEC)
  assert.equal(x.w.saves.length, saves, 'the same block again: nothing')

  x.w.now += MIN
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'hidden', 'still signed out')
  s.blocked = null
  x.t.onBlockChange('s1', null, T0)
  assert.equal(x.entry('s1')!.state, 'hidden', 'cleared while still signed out: still waiting')
})

test('no login entry: before the sign-out, another provider, not signed out', () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0 - 2 * MIN)
  x.t.onBlockChange('s1', loggedOut(), T0 - 91 * SEC)
  assert.equal(x.entry('s1'), undefined, 'more than 60 s before the sign-out began: the old entry goes too')
  x.t.onBlockChange('s1', loggedOut(), T0 - 89 * SEC)
  assert.ok(x.entry('s1'))

  x.addSession('p1', { providerId: OTHER })
  x.t.onBlockChange('p1', loggedOut(), T0)
  assert.equal(x.entry('p1'), undefined)

  x.w.account = { state: 'ok', since: null, limit: null }
  x.addSession('s2')
  x.t.onBlockChange('s2', loggedOut(), T0)
  assert.equal(x.entry('s2'), undefined)

  x.w.account = { state: 'logged_out', since: null, limit: null }
  x.t.onBlockChange('s2', loggedOut(), T0 - 10 * HOUR)
  assert.ok(x.entry('s2'), 'an unknown sign-out moment accepts any block')
})

test('back with the setting on: armed 5 s then 4 s apart, oldest first, then carried on once', async () => {
  const x = signedOut()
  for (const [sid, since] of [['b', T0 - 5 * SEC], ['a', T0 - 20 * SEC], ['c', T0 - 1 * SEC]] as const) {
    x.addSession(sid)
    x.t.onBlockChange(sid, loggedOut(), since)
  }
  x.w.account = { state: 'ok', since: T0, limit: null }
  x.w.now += 10 * SEC
  const now = x.w.now
  await x.t.check()
  assert.deepEqual(
    ['a', 'b', 'c'].map((sid) => [x.entry(sid)!.state, x.entry(sid)!.at, x.entry(sid)!.liftedAt]),
    [['armed', now + 5000, now], ['armed', now + 9000, now], ['armed', now + 13000, now]],
  )
  // nothing is shown while it waits for its moment
  const s = x.w.sessions.get('a')!
  assert.equal(x.t.blockForClients(s), null)
  assert.equal(x.t.resumeFor('a')!.state, 'armed')
  assert.equal(x.onceTimers().length, 1)
  assert.equal(x.onceTimers()[0]!.due, now + 5000)

  x.w.now = now + 5000
  await x.t.check()
  assert.deepEqual(x.w.delivered, [{ sid: 'a', text: WORDS.afterLogin }])
  assert.equal(x.entry('a')!.state, 'fired')
  x.w.now = now + 13000
  await x.t.check()
  assert.deepEqual(x.w.delivered.map((d) => d.sid), ['a', 'b', 'c'])
  await x.t.check()
  assert.equal(x.w.delivered.length, 3, 'once only')
})

test('a clearing block runs the sign-in pass', () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.account = { state: 'ok', since: T0, limit: null }
  x.t.onBlockChange('s1', null, T0)
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.at], ['armed', T0 + 5000])
})

test('back with the setting off: ready, shown as signed in', async () => {
  const x = signedOut()
  const s = x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.loginOn = false
  x.w.account = { state: 'ok', since: T0, limit: null }
  await x.t.check()
  const e = x.entry('s1')!
  assert.deepEqual([e.state, e.at, e.liftedAt], ['ready', T0, T0])
  assert.deepEqual(x.t.blockForClients(s), {
    kind: 'signed_in', text: 'Please run /login', resetsAt: null, autoResumeAt: null,
    resume: { state: 'ready', at: T0, by: 'hypernova', canCancel: false, canArm: false, why: null },
  })
})

test('the setting turned off before the moment: ready at fire time', async () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.account = { state: 'ok', since: T0, limit: null }
  await x.t.check()
  x.t.setLoginContinue(false)
  assert.deepEqual(x.w.loginStores, [false])
  x.t.setLoginContinue(false)
  assert.deepEqual(x.w.loginStores, [false], 'already so: nothing')
  x.w.now += 5 * SEC
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'ready')
  assert.equal(x.w.delivered.length, 0)
})

test('flipping: a login lost again soon after carrying on is not retried', async () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.account = { state: 'ok', since: T0, limit: null }
  await x.t.check()
  x.w.now += 5 * SEC
  await x.t.check()
  const firedAt = x.w.now
  assert.equal(x.entry('s1')!.firedAt, firedAt)

  x.w.account = { state: 'logged_out', since: x.w.now + MIN, limit: null }
  x.w.now += 2 * MIN
  x.t.onBlockChange('s1', loggedOut(), x.w.now - SEC)
  const e = x.entry('s1')!
  assert.deepEqual([e.state, e.why, e.firedAt, e.rearms], ['hidden', 'repeated', firedAt, 0])
  x.w.account = { state: 'ok', since: x.w.now, limit: null }
  await x.t.check()
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.why], ['ready', 'repeated'])
  assert.equal(x.w.delivered.length, 1)
})

test('/login does not count as writing; anything else the person wrote does', async () => {
  const x = signedOut()
  x.addSession('s1')
  x.addSession('s2')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.t.onBlockChange('s2', loggedOut(), T0)
  x.w.timelines.set('s1', [
    { ts: T0 + 20 * SEC, isUser: false, commandName: null },
    { ts: T0 + 10 * SEC, isUser: true, commandName: '/login' },
    { ts: T0, isUser: true, commandName: null },
  ])
  x.w.timelines.set('s2', [
    { ts: T0 + 10 * SEC, isUser: true, commandName: '/model' },
  ])
  x.w.account = { state: 'ok', since: T0, limit: null }
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'armed')
  assert.equal(x.entry('s2'), undefined)
})

test('under a limit: waits; a far reset sets far without publishing; on credits it goes', async () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.account = { state: 'limited', since: T0, limit: { resetsAt: T0 + 2 * HOUR, usingCredits: false } }
  await x.t.check()
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.why], ['hidden', null])

  x.w.account = { state: 'limited', since: T0, limit: { resetsAt: T0 + 30 * HOUR, usingCredits: false } }
  const published = x.w.published.length
  const saves = x.w.saves.length
  await x.t.check()
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.why], ['hidden', 'far'])
  assert.equal(x.w.saves.length, saves + 1)
  assert.equal(x.w.published.length, published)

  x.w.account = { state: 'ok', since: T0, limit: null }
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'ready', 'a why: ready, not armed')

  const y = signedOut()
  y.addSession('s1')
  y.t.onBlockChange('s1', loggedOut(), T0)
  y.w.account = { state: 'limited', since: T0, limit: { resetsAt: T0 + 2 * HOUR, usingCredits: true } }
  await y.t.check()
  assert.equal(y.entry('s1')!.state, 'armed')
  y.w.now += 5 * SEC
  await y.t.check()
  assert.equal(y.entry('s1')!.state, 'fired', 'limited on usage credits fires')
})

test('other account states: nothing happens', async () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.account = { state: 'no_subscription', since: T0, limit: null }
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'hidden')
})

test('signed out again before its moment: back to waiting', async () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.account = { state: 'ok', since: T0, limit: null }
  await x.t.check()
  x.w.account = { state: 'logged_out', since: T0 + SEC, limit: null }
  x.w.now += 5 * SEC
  await x.t.check()
  const e = x.entry('s1')!
  assert.deepEqual([e.state, e.at, e.liftedAt], ['hidden', null, null])
  assert.equal(x.w.delivered.length, 0)

  x.w.account = { state: 'limited', since: T0, limit: { resetsAt: T0 + HOUR, usingCredits: false } }
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'hidden')
})

test('written in before its moment: it goes', async () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.account = { state: 'ok', since: T0, limit: null }
  await x.t.check()
  x.w.timelines.set('s1', [{ ts: T0 + SEC, isUser: true, commandName: null }])
  x.w.now += 5 * SEC
  await x.t.check()
  assert.equal(x.entry('s1'), undefined)
  assert.equal(x.w.delivered.length, 0)
})

test('ended or job stopped: it goes (while waiting, and while armed)', async () => {
  for (const how of ['ended', 'job', 'working'] as const) {
    for (const when of ['hidden', 'armed'] as const) {
      const x = signedOut()
      const s = x.addSession('s1')
      x.t.onBlockChange('s1', loggedOut(), T0)
      if (when === 'armed') {
        x.w.account = { state: 'ok', since: T0, limit: null }
        await x.t.check()
        assert.equal(x.entry('s1')!.state, 'armed')
      }
      if (how === 'ended') s.state = 'ended'
      else if (how === 'working') s.state = 'working'
      else x.w.stoppedJobs.add('s1')
      if (how === 'working' && when === 'armed') x.w.now += 6 * SEC
      x.w.account = { state: 'ok', since: T0, limit: null }
      await x.t.check()
      assert.equal(x.entry('s1'), undefined, `${how} while ${when}`)
      assert.equal(x.w.delivered.length, 0)
    }
  }
})

test('an unknown session is left for a later look', async () => {
  const x = signedOut()
  x.addSession('s1')
  x.t.onBlockChange('s1', loggedOut(), T0)
  x.w.sessions.delete('s1')
  x.w.account = { state: 'ok', since: T0, limit: null }
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'hidden')
  x.addSession('s1')
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'armed')
})

test('an entry from before a restart, and a sign-in the daemon was down for', async () => {
  const stored = [
    storedEntry({ sid: 's1', kind: 'logged_out', text: 'Please run /login', since: T0 - HOUR, resetsAt: null, state: 'hidden', at: null, login: true, createdAt: T0 - HOUR }),
    storedEntry({ sid: 's2', kind: 'logged_out', text: 'Please run /login', since: T0 - 2 * HOUR, resetsAt: null, state: 'armed', at: T0 - 10 * SEC, liftedAt: T0 - 20 * SEC, login: true, createdAt: T0 - 2 * HOUR }),
  ]
  const x = setup({ stored, noStart: true })
  x.addSession('s1')
  x.addSession('s2')
  x.w.account = { state: 'ok', since: T0 - 30 * MIN, limit: null }
  x.t.start()
  await x.t.check()
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.at], ['armed', T0 + 5000])
  assert.equal(x.entry('s2')!.state, 'fired')
  assert.deepEqual(x.w.delivered, [{ sid: 's2', text: WORDS.afterLogin }])

  // a second restart from what was saved: the fired one is not fired again
  const again = openResumeTracker({ ...x.host, loadStored: () => x.lastSaved() })
  again.start()
  x.w.now += 5 * SEC
  await again.check()
  assert.deepEqual(x.w.delivered.map((d) => d.sid), ['s2', 's1'])
})
