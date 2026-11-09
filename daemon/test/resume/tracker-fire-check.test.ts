import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup } from './setup.ts'
import { openResumeTracker } from '../../src/resume/tracker.ts'
import { block, storedEntry, T0, SEC, MIN, HOUR, OTHER, WORDS } from './fakes.ts'

/** An SDK session on the subscription, armed by the daemon at T0 + HOUR + 60 s. */
function sdkArmed() {
  const x = setup()
  const s = x.addSession('s1', { blocked: block('limit', { resetsAt: T0 + HOUR }) })
  x.w.sdk.add('s1')
  x.t.onBlockChange('s1', s.blocked, T0)
  const at = x.entry('s1')!.at!
  assert.equal(at, T0 + HOUR + 60 * SEC)
  return { ...x, s, at }
}
function providerArmed() {
  const x = setup()
  const s = x.addSession('p1', { providerId: OTHER, term: { id: 't1' }, blocked: block('provider', { resetsAt: T0 + HOUR }) })
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + HOUR })
  x.t.onBlockChange('p1', s.blocked, T0)
  const at = x.entry('p1')!.at!
  assert.equal(at, T0 + HOUR + 12500)
  return { ...x, s, at }
}

test('fire: sends the subscription words and is fired, once only', async () => {
  const x = sdkArmed()
  x.w.now = x.at - 1
  await x.t.check()
  assert.equal(x.w.delivered.length, 0, 'not yet')
  x.w.now = x.at
  await x.t.check()
  assert.deepEqual(x.w.delivered, [{ sid: 's1', text: WORDS.afterSubscription }])
  const e = x.entry('s1')!
  assert.deepEqual([e.state, e.firedAt], ['fired', x.at])
  assert.equal(x.t.resumeFor('s1'), null)
  await x.t.check()
  assert.equal(x.w.delivered.length, 1)
  // a restart doesn't fire it again
  const again = openResumeTracker({ ...x.host, loadStored: () => x.lastSaved() })
  again.start()
  await again.check()
  assert.equal(x.w.delivered.length, 1)
})

test('fire: a provider session gets the provider words', async () => {
  const x = providerArmed()
  x.w.trouble.set(OTHER, null)
  x.w.now = x.at
  await x.t.check()
  assert.deepEqual(x.w.delivered, [{ sid: 'p1', text: WORDS.afterProvider }])
})

test('fire: too late waits for the person', async () => {
  const x = sdkArmed()
  x.w.now = x.at + 30 * MIN
  x.w.deliverAnswers = ['later']
  await x.t.check()
  assert.equal(x.w.delivered.length, 1, 'exactly 30 minutes is not late')
  x.w.now = x.entry('s1')!.at! + 30 * MIN + 1
  await x.t.check()
  const e = x.entry('s1')!
  assert.deepEqual([e.state, e.why, e.at, e.liftedAt], ['ready', 'slept', x.w.now, x.w.now])
  assert.equal(x.w.delivered.length, 1)
})

test('fire: the subscription still limited with a later reset', async () => {
  const x = sdkArmed()
  x.w.now = x.at
  x.w.account = { state: 'limited', since: T0, limit: { resetsAt: x.at + 5001, usingCredits: false } }
  await x.t.check()
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.at], ['armed', x.at + 5001 + 60000])
  assert.equal(x.w.delivered.length, 0)
  assert.equal(x.onceTimers()[0]!.due, x.at + 5001 + 60000)

  x.w.now = x.entry('s1')!.at!
  x.w.account = { state: 'limited', since: T0, limit: { resetsAt: x.w.now + 5000, usingCredits: false } }
  await x.t.check()
  assert.equal(x.w.delivered.length, 1, 'within 5 s: carries on')

  const y = sdkArmed()
  y.w.now = y.at
  y.w.account = { state: 'limited', since: T0, limit: { resetsAt: y.at + HOUR, usingCredits: true } }
  await y.t.check()
  assert.equal(y.w.delivered.length, 1, 'on usage credits: carries on')
})

test('fire: a provider still limited with a later reset; down; credit gone', async () => {
  const x = providerArmed()
  x.w.now = x.at
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: x.at + 1001 })
  await x.t.check()
  // step 8 of the pass sees the later reset first and re-arms: jitter after it
  assert.deepEqual([x.entry('p1')!.state, x.entry('p1')!.at], ['armed', x.at + 1001 + 12500])
  assert.equal(x.w.delivered.length, 0)

  x.w.now = x.entry('p1')!.at!
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: x.w.now })
  await x.t.check()
  assert.equal(x.w.delivered.length, 1, 'a reset not later: carries on')

  const d = providerArmed()
  d.w.now = d.at
  d.w.trouble.set(OTHER, { state: 'down', resetsAt: null })
  await d.t.check()
  assert.deepEqual([d.entry('p1')!.state, d.entry('p1')!.at, d.entry('p1')!.why], ['off', null, 'no_reset'])

  const c = providerArmed()
  c.w.now = c.at
  c.w.trouble.set(OTHER, { state: 'no_credit', resetsAt: null })
  await c.t.check()
  assert.deepEqual([c.entry('p1')!.state, c.entry('p1')!.at, c.entry('p1')!.why], ['hidden', null, null])
  assert.equal(c.w.delivered.length + d.w.delivered.length, 0)
})

test('fire: busy with an approval, a menu, or needing the person: 20 s later', async () => {
  for (const how of ['approval', 'menu', 'needs_you'] as const) {
    const x = sdkArmed()
    if (how === 'approval') x.w.approvals.add('s1')
    if (how === 'menu') x.s.menu = { id: 'm' }
    if (how === 'needs_you') x.s.state = 'needs_you'
    x.w.now = x.at
    await x.t.check()
    assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.at], ['armed', x.at + 20000], how)
    assert.equal(x.w.delivered.length, 0)
  }
})

test('fire: each delivery outcome', async () => {
  const cases = [
    ['later', ['armed', null, T0 + HOUR + 80 * SEC]],
    ['owner_text', ['ready', 'dropped', T0 + HOUR + 60 * SEC]],
    ['nowhere', ['ready', null, T0 + HOUR + 60 * SEC]],
    ['sent', ['fired', null, T0 + HOUR + 60 * SEC]],
  ] as const
  for (const [outcome, want] of cases) {
    const x = sdkArmed()
    x.w.deliverAnswers = [outcome]
    x.w.now = x.at
    await x.t.check()
    const e = x.entry('s1')!
    assert.deepEqual([e.state, e.why, e.at], want, outcome)
    if (outcome === 'owner_text' || outcome === 'nowhere') assert.equal(e.liftedAt, x.at)
  }
})

test('a session unknown, then seen: kept 12 hours, fired once seen', async () => {
  const x = sdkArmed()
  x.w.sessions.delete('s1')
  x.w.now = x.at
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'armed')
  // Change 1: already due after the pass: a 1000 ms timer, not none and not 0
  assert.deepEqual(x.onceTimers().map((t) => [t.ms, t.due]), [[1000, x.at + 1000]])
  assert.equal(x.sweeps().length, 1)
  // it doesn't spin: the timer's pass, still unable to act, arms one more 1000 ms timer and no more
  x.w.now += 1000
  const first = x.onceTimers()[0]!
  first.fn()
  await new Promise((r) => setImmediate(r))
  assert.equal(first.cancelled, true)
  assert.deepEqual(x.onceTimers().map((t) => [t.ms, t.due]), [[1000, x.at + 2000]])
  assert.equal(x.w.delivered.length, 0)
  x.w.sessions.set('s1', x.s)
  x.w.now += 1000
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'fired')
  assert.equal(x.onceTimers().length, 0, 'nothing left to time')

  const y = sdkArmed()
  y.w.sessions.delete('s1')
  y.w.now = T0 + 12 * HOUR
  await y.t.check()
  assert.ok(y.entry('s1'))
  y.w.now = T0 + 12 * HOUR + 1
  await y.t.check()
  assert.equal(y.entry('s1'), undefined)
  assert.equal(y.sweeps().length, 0, 'the sweep stops with the last entry')
})

test('a session on another provider now: it goes', async () => {
  const x = sdkArmed()
  x.s.providerId = OTHER
  await x.t.check()
  assert.equal(x.entry('s1'), undefined)
})

test('fired: goes after 15 minutes', async () => {
  const x = sdkArmed()
  x.w.now = x.at
  await x.t.check()
  x.w.now = x.at + 15 * MIN
  await x.t.check()
  assert.ok(x.entry('s1'))
  x.w.now += 1
  await x.t.check()
  assert.equal(x.entry('s1'), undefined)
})

test('ready: goes after 12 hours or when working', async () => {
  const x = setup()
  const s = x.addSession('s1')
  x.t.onNotice('s1', { kind: 'ready', why: 'slept', text: '' }, T0)
  x.w.now = T0 + 12 * HOUR
  await x.t.check()
  assert.ok(x.entry('s1'))
  x.w.now += 1
  await x.t.check()
  assert.equal(x.entry('s1'), undefined)

  x.t.onNotice('s1', { kind: 'ready', why: 'slept', text: '' }, x.w.now)
  s.state = 'starting'
  await x.t.check()
  assert.equal(x.entry('s1'), undefined)
})

test('working: goes once older than 5 s', async () => {
  const x = sdkArmed()
  x.s.state = 'working'
  x.w.now = T0 + 5 * SEC
  await x.t.check()
  assert.ok(x.entry('s1'))
  x.w.now += 1
  await x.t.check()
  assert.equal(x.entry('s1'), undefined)
})

test('ended: a Claude Code armed entry becomes the daemon’s, exited; carried on in a new terminal when asked', async () => {
  const x = setup()
  const s = x.addSession('s1', { term: { id: 't1' }, blocked: block('limit', { resetsAt: T0 + HOUR }) })
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR + 10 * SEC }), T0)
  s.state = 'ended'
  s.term = null
  await x.t.check()
  let e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.why, e.at], ['off', 'hypernova', 'exited', T0 + HOUR + 10 * SEC])
  assert.deepEqual(x.t.resumeFor('s1'), { state: 'off', at: T0 + HOUR + 10 * SEC, by: 'hypernova', canCancel: false, canArm: true, why: 'exited' })
  x.w.now += MIN
  await x.t.check()
  assert.ok(x.entry('s1'), 'exited stays')

  await x.t.setAutoContinue('s1', true)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.at, e.rearms], ['armed', 'hypernova', T0 + HOUR + 60 * SEC, 0])
  x.w.now = e.at!
  await x.t.check()
  assert.deepEqual(x.w.delivered, [{ sid: 's1', text: WORDS.afterSubscription }])
})

test('ended: a daemon entry armed goes on; anything else goes', async () => {
  const x = sdkArmed()
  x.s.state = 'ended'
  x.w.now = x.at
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'fired')

  const y = setup()
  const s = y.addSession('s1', { blocked: block('limit', { resetsAt: T0 + HOUR }) })
  y.t.onBlockChange('s1', s.blocked, T0)
  s.state = 'ended'
  await y.t.check()
  assert.equal(y.entry('s1'), undefined, 'a Claude Code entry not armed')
})

test('a provider entry: credit gone hides it; a later reset re-arms it', async () => {
  const x = providerArmed()
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + 2 * HOUR })
  await x.t.check()
  assert.equal(x.entry('p1')!.at, T0 + 2 * HOUR + 12500)
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + HOUR })
  await x.t.check()
  assert.equal(x.entry('p1')!.at, T0 + 2 * HOUR + 12500, 'an earlier reset changes nothing')
  x.w.trouble.set(OTHER, { state: 'bad_key', resetsAt: null })
  await x.t.check()
  assert.deepEqual([x.entry('p1')!.state, x.entry('p1')!.at], ['hidden', null])
  // credit back and the block gone: it lifted, back
  x.w.trouble.set(OTHER, null)
  x.s.blocked = null
  x.w.now += 6 * SEC
  await x.t.check()
  assert.deepEqual([x.entry('p1')!.state, x.entry('p1')!.why], ['ready', 'back'])
})

test('the block gone with an off entry older than 5 s: lifted', async () => {
  const x = setup()
  const s = x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'off', 'blocked is null but it is too young')
  x.w.now += 5 * SEC + 1
  await x.t.check()
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.at], ['ready', x.w.now])
  void s
})

test('a Claude Code entry armed and past its time', async () => {
  const x = setup()
  const s = x.addSession('s1', { term: { id: 't1' }, blocked: block('limit') })
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR }), T0)
  x.w.now = T0 + HOUR + 30 * MIN
  await x.t.check()
  assert.equal(x.entry('s1')!.state, 'armed', '30 minutes is not over')
  x.w.now += 1
  s.state = 'working'
  await x.t.check()
  assert.equal(x.entry('s1'), undefined, 'working and old: it goes')

  const y = setup()
  y.addSession('s1', { term: { id: 't1' }, blocked: block('limit') })
  y.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR }), T0)
  y.w.now = T0 + HOUR + 31 * MIN
  await y.t.check()
  const e = y.entry('s1')!
  assert.deepEqual([e.state, e.why, e.at, e.liftedAt], ['ready', 'slept', y.w.now, y.w.now])
  assert.equal(y.w.delivered.length, 0, 'Claude Code carries on by itself, never the daemon')
})

test('the 5 s notice window: hidden, a timer at 5.05 s, then published', async () => {
  const x = setup()
  const raw = block('limit', { resetsAt: T0 + HOUR, autoResumeAt: null, text: 'limit text' })
  const s = x.addSession('s1', { term: { id: 't1' }, blocked: raw })
  x.t.onBlockChange('s1', raw, T0)
  assert.equal(x.t.resumeFor('s1'), null)
  assert.deepEqual(x.t.blockForClients(s), { ...raw, resume: null, autoResumeAt: null })
  assert.deepEqual(x.onceTimers().map((t) => t.due), [T0 + 5050])
  x.w.published.length = 0
  x.w.now = T0 + 5050
  await x.t.check()
  assert.deepEqual(x.w.published, ['s1'])
  assert.equal(x.onceTimers().length, 0)
  assert.deepEqual(x.t.resumeFor('s1'), { state: 'off', at: T0 + HOUR, by: 'claude', canCancel: false, canArm: true, why: null })
  x.w.published.length = 0
  x.w.now = T0 + 26 * SEC
  await x.t.check()
  assert.deepEqual(x.w.published, [], 'after 25 s it is no longer published by the pass')
})

test('a check already running: a second one does nothing', async () => {
  const x = sdkArmed()
  x.w.now = x.at
  let release!: () => void
  x.w.deliverHook = () => new Promise<void>((r) => (release = r))
  const first = x.t.check()
  await new Promise((r) => setImmediate(r))
  await x.t.check()
  assert.equal(x.w.delivered.length, 1)
  release()
  await first
  assert.equal(x.entry('s1')!.state, 'fired')
})

test('a stored fired entry does not fire after a restart', async () => {
  const x = setup({ stored: [storedEntry({ sid: 's1', state: 'fired', firedAt: T0 - MIN, at: T0 - MIN })] })
  x.addSession('s1')
  x.w.sdk.add('s1')
  await x.t.check()
  assert.equal(x.w.delivered.length, 0)
})

test('Change 1: an entry that came due while another was being delivered gets a 1000 ms timer', async () => {
  const x = setup()
  const a = x.addSession('a1', { blocked: block('limit', { resetsAt: T0 + HOUR }) })
  const b = x.addSession('b1', { blocked: block('limit', { resetsAt: T0 + HOUR + 10 * SEC }) })
  x.w.sdk.add('a1')
  x.w.sdk.add('b1')
  x.t.onBlockChange('a1', a.blocked, T0)
  x.t.onBlockChange('b1', b.blocked, T0)
  const atA = x.entry('a1')!.at!
  const atB = x.entry('b1')!.at!
  assert.ok(atB > atA)
  x.w.now = atA
  // delivering a1 takes long enough that b1 comes due meanwhile
  x.w.deliverHook = async () => {
    x.w.now = atB + 2 * SEC
  }
  await x.t.check()
  assert.equal(x.entry('a1')!.state, 'fired')
  assert.equal(x.entry('b1')!.state, 'armed', 'the pass measured b1 against the time it started')
  assert.deepEqual(x.onceTimers().map((t) => [t.ms, t.due]), [[1000, atB + 3 * SEC]])
  x.w.deliverHook = null
  x.w.now += 1000
  x.onceTimers()[0]!.fn()
  await new Promise((r) => setImmediate(r))
  assert.equal(x.entry('b1')!.state, 'fired', 'about a second late, not at the 15 s sweep')
})

test('Change 1: every other re-plan of an already-due moment still arms min(next - now) at least 0', () => {
  const x = setup({ stored: [storedEntry({ sid: 's1', state: 'armed', at: T0 - MIN })] })
  assert.deepEqual(x.onceTimers().map((t) => t.ms), [0], 'start() re-plans as before')
})
