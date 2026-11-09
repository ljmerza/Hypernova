import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup } from './setup.ts'
import { ResumeRefusal } from '../../src/resume/contract.ts'
import {
  block, T0, SEC, MIN, HOUR, OTHER, FakeTerminal,
  SCREEN_ARMED, SCREEN_CANCELLED, SCREEN_CANCELLED_TEXT, SCREEN_REARMED, MENU_OFFER_ARM, MENU_OTHER, MENU_NEITHER,
} from './fakes.ts'

async function refused(p: Promise<unknown>, status: number, code: string, message: string, extra?: unknown) {
  await assert.rejects(p, (err: unknown) => {
    assert.ok(err instanceof ResumeRefusal)
    assert.equal(err.status, status)
    assert.equal(err.code, code)
    assert.equal(err.message, message)
    assert.deepEqual(err.extra, extra)
    return true
  })
}

test('no session, not limited, ready, already as asked', async () => {
  const x = setup()
  await refused(x.t.setAutoContinue('nobody', true), 404, 'no_session', 'That session no longer exists.')
  x.addSession('s1', { term: { id: 't1' } })
  await refused(x.t.setAutoContinue('s1', true), 409, 'not_limited', 'This session isn’t waiting on a limit.')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  await refused(x.t.setAutoContinue('s1', true), 409, 'not_limited', 'This session isn’t waiting on a limit.')
  x.w.now += 6 * SEC
  const saves = x.w.saves.length
  await x.t.setAutoContinue('s1', false)
  assert.equal(x.w.saves.length, saves, 'already off: nothing done')
  x.t.onNotice('s1', { kind: 'ready', why: 'slept', text: '' }, x.w.now)
  await refused(x.t.setAutoContinue('s1', true), 409, 'not_limited', 'This session isn’t waiting on a limit.')
})

test('not available, on and off', async () => {
  const x = setup()
  x.addSession('s1')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  x.w.now += 6 * SEC
  await refused(x.t.setAutoContinue('s1', true), 409, 'not_available', 'This session can’t carry on by itself from here.')
  x.t.onNotice('s1', { kind: 'armed', autoResumeAt: null, text: '' }, x.w.now)
  await refused(x.t.setAutoContinue('s1', false), 409, 'not_available', 'This can only be stopped in the terminal on the server.')

  x.addSession('s2', { term: { id: 't2' } })
  x.t.onBlockChange('s2', block('limit', { resetsAt: T0 + 25 * HOUR }), x.w.now)
  x.w.now += 6 * SEC
  await refused(x.t.setAutoContinue('s2', true), 409, 'not_available', 'This session can’t carry on by itself from here.')
})

test('the daemon’s own schedule: off, then on resets rearms', async () => {
  const x = setup()
  x.addSession('s1')
  x.w.sdk.add('s1')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + MIN }), T0)
  x.w.now = x.entry('s1')!.at!
  await x.t.check()
  x.w.now += MIN
  x.t.onBlockChange('s1', block('limit', { resetsAt: x.w.now + HOUR }), x.w.now)
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.rearms], ['armed', 1])

  await x.t.setAutoContinue('s1', false)
  let e = x.entry('s1')!
  assert.deepEqual([e.state, e.at, e.why, e.rearms], ['off', x.w.now + HOUR, 'cancelled', 1])
  assert.deepEqual(x.t.resumeFor('s1'), { state: 'off', at: x.w.now + HOUR, by: 'hypernova', canCancel: false, canArm: true, why: 'cancelled' })
  assert.equal(x.onceTimers().length, 0, 'no timer for an off entry')

  await x.t.setAutoContinue('s1', true)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.at, e.why, e.rearms], ['armed', x.w.now + HOUR + 60 * SEC, null, 0])
  assert.deepEqual(x.onceTimers().map((t) => t.due), [x.w.now + HOUR + 60 * SEC])
  assert.ok(x.w.logs.some((l) => l.includes('on')))
})

test('the daemon’s own schedule: exited with no reset arms from now', async () => {
  const x = setup()
  const s = x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', block('limit', { resetsAt: null, autoResumeAt: T0 + HOUR }), T0)
  x.t.onNotice('s1', { kind: 'off', why: 'exited', text: '' }, T0 + SEC)
  s.state = 'ended'
  assert.deepEqual([x.entry('s1')!.by, x.entry('s1')!.at, x.entry('s1')!.why], ['hypernova', null, 'exited'])
  await x.t.setAutoContinue('s1', true)
  const e = x.entry('s1')!
  assert.deepEqual([e.state, e.resetsAt, e.at], ['armed', T0, T0 + 60 * SEC])
})

test('Claude Code’s switch, on: through the menu, at the parsed time', async () => {
  const x = setup()
  x.addSession('s1', { term: { id: 't1' } })
  const term = new FakeTerminal([SCREEN_CANCELLED, MENU_OFFER_ARM, SCREEN_REARMED])
  x.w.terminals.set('t1', term)
  x.w.clock.set('2am (Europe/Moscow)', T0 + 3 * HOUR)
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  x.t.onNotice('s1', { kind: 'cancelled', text: '' }, T0 + SEC)
  await x.t.setAutoContinue('s1', true)
  const e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.at, e.why, e.noticed], ['armed', 'claude', T0 + 3 * HOUR, null, true])
  assert.deepEqual(term.typed, ['/rate-limit-options'])
  assert.ok(x.w.logs.some((l) => l.includes('s1') && l.includes('on') && l.includes('ok')))
})

test('Claude Code’s switch, on with an unparsable time falls back to the reset', async () => {
  const x = setup()
  x.addSession('s1', { term: { id: 't1' } })
  x.w.terminals.set('t1', new FakeTerminal([MENU_OFFER_ARM, SCREEN_REARMED]))
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  x.w.now += 6 * SEC
  await x.t.setAutoContinue('s1', true)
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.at], ['armed', T0 + 2 * HOUR])
})

test('Claude Code’s switch, off: Esc, using the terminal given', async () => {
  const x = setup()
  x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR, autoResumeAt: T0 + 2 * HOUR }), T0)
  const term = new FakeTerminal([SCREEN_ARMED, SCREEN_CANCELLED])
  await x.t.setAutoContinue('s1', false, term)
  const e = x.entry('s1')!
  assert.deepEqual([e.state, e.why, e.at, e.by], ['off', 'cancelled', T0 + 2 * HOUR, 'claude'])
  assert.deepEqual(term.pressed, ['\x1b'])
})

test('Claude Code’s switch: confirmed by the transcript while the screen says nothing', async () => {
  const x = setup()
  x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  x.t.onNotice('s1', { kind: 'cancelled', text: '' }, T0 + SEC)
  const term = new FakeTerminal([MENU_OFFER_ARM, SCREEN_CANCELLED])
  term.onAction = () => x.t.onNotice('s1', { kind: 'armed', autoResumeAt: T0 + 2 * HOUR + 7, text: '' }, T0 + 2 * SEC)
  x.w.terminals.set('t1', term)
  await x.t.setAutoContinue('s1', true)
  assert.deepEqual([x.entry('s1')!.state, x.entry('s1')!.at], ['armed', T0 + 2 * HOUR + 7])
  assert.equal(term.slept.length, 1)
})

test('Claude Code’s switch: working, needs_answer, no_terminal; no key pressed', async () => {
  const x = setup()
  const s = x.addSession('s1', { term: { id: 't1' } })
  const term = new FakeTerminal([SCREEN_CANCELLED])
  x.w.terminals.set('t1', term)
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  x.w.now += 6 * SEC
  s.state = 'working'
  await refused(x.t.setAutoContinue('s1', true), 409, 'not_limited', 'Claude is working again: the limit is over.')
  s.state = 'idle'
  x.w.approvals.add('s1')
  await refused(x.t.setAutoContinue('s1', true), 409, 'needs_answer', 'Claude is waiting for your answer above. Answer it first.')
  x.w.approvals.clear()
  assert.deepEqual(term.actions, [])

  // the terminal went away between the view and the switch (its own `term` is read once for each)
  let reads = 0
  Object.defineProperty(s, 'term', { get: () => (++reads === 1 ? { id: 't1' } : null), configurable: true })
  x.host.terminalOf = () => null
  await refused(x.t.setAutoContinue('s1', true), 409, 'no_terminal', 'This session isn’t running in a shared terminal.')
  assert.deepEqual(term.actions, [])
})

test('Claude Code’s switch: one at a time', async () => {
  const x = setup()
  x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  x.w.now += 6 * SEC
  let release!: () => void
  const gate = new Promise<void>((r) => (release = r))
  const term = new FakeTerminal([MENU_OFFER_ARM, SCREEN_REARMED])
  const screen = term.screen.bind(term)
  term.screen = async () => (await gate, screen())
  const first = x.t.setAutoContinue('s1', true, term)
  await refused(x.t.setAutoContinue('s1', true, term), 409, 'waiting', 'The terminal is still being changed. Try again in a moment.')
  release()
  await first
  assert.equal(x.entry('s1')!.state, 'armed')

  // released after a failure too
  await x.t.setAutoContinue('s1', true)
  const bad = new FakeTerminal([null])
  await refused(x.t.setAutoContinue('s1', false, bad), 409, 'terminal_busy', 'The terminal didn’t answer. Try again in a moment.')
  const ok = new FakeTerminal([SCREEN_ARMED, SCREEN_CANCELLED])
  await x.t.setAutoContinue('s1', false, ok)
  assert.equal(x.entry('s1')!.state, 'off')
})

test('Claude Code’s switch: each failure code and its message', async () => {
  const cases: [string | null, number, string, string, unknown][] = [
    [MENU_OTHER, 409, 'waiting', 'Claude is showing something in the terminal. Open it to answer.', undefined],
    [SCREEN_CANCELLED_TEXT, 409, 'typing', 'There’s unsent text in the terminal. Open it to finish.', { pending: 'please also fix the tests' }],
    [MENU_NEITHER, 409, 'not_available', 'Claude Code doesn’t offer that for this limit.', undefined],
    [SCREEN_CANCELLED, 409, 'not_confirmed', 'Didn’t go through. Open the terminal to check.', undefined],
    [null, 409, 'terminal_busy', 'The terminal didn’t answer. Try again in a moment.', undefined],
  ]
  for (const [screen, status, code, message, extra] of cases) {
    const x = setup()
    x.addSession('s1', { term: { id: 't1' } })
    x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
    x.w.now += 6 * SEC
    const term = new FakeTerminal([screen])
    await refused(x.t.setAutoContinue('s1', true, term), status, code, message, extra)
    assert.equal(x.entry('s1')!.state, 'off')
    assert.ok(x.w.logs.some((l) => l.includes(code)))
  }
  // typing with no text to report: no extra
  const x = setup()
  x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  x.w.now += 6 * SEC
  const term = new FakeTerminal([SCREEN_CANCELLED])
  term.typeAnswers = [{ ok: false, reason: 'busy_input' }]
  await refused(x.t.setAutoContinue('s1', true, term), 409, 'typing', 'There’s unsent text in the terminal. Open it to finish.', undefined)
  // busy: working
  const y = setup()
  y.addSession('s1', { term: { id: 't1' } })
  y.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  y.w.now += 6 * SEC
  await refused(y.t.setAutoContinue('s1', true, new FakeTerminal([SCREEN_CANCELLED], () => true)), 409, 'not_limited', 'Claude is working again: the limit is over.')
})

test('a provider entry off, re-armed by the client', async () => {
  const x = setup()
  x.addSession('p1', { providerId: OTHER })
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + HOUR })
  x.t.onBlockChange('p1', block('provider', { resetsAt: T0 + HOUR }), T0)
  assert.equal(x.t.resumeFor('p1')!.canArm, false, 'not deliverable')
  x.w.termOf.set('p1', 't1')
  assert.equal(x.t.resumeFor('p1')!.canArm, false, 'Change 1: a linked terminal alone isn’t deliverable')
  x.w.sessions.get('p1')!.term = { id: 't1' }
  assert.equal(x.t.resumeFor('p1')!.canArm, true)
  await x.t.setAutoContinue('p1', true)
  assert.deepEqual([x.entry('p1')!.state, x.entry('p1')!.at], ['armed', T0 + HOUR + 12500])
})

test('Change 1: a Claude Code entry with only a linked terminal (terminalOf) can be neither cancelled nor armed', async () => {
  const x = setup()
  const s = x.addSession('s1')
  const term = new FakeTerminal([SCREEN_ARMED, SCREEN_CANCELLED])
  x.w.terminals.set('linked', term)
  x.w.termOf.set('s1', 'linked')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR, autoResumeAt: T0 + 2 * HOUR }), T0)
  assert.deepEqual(x.t.resumeFor('s1'), { state: 'armed', at: T0 + 2 * HOUR, by: 'claude', canCancel: false, canArm: false, why: null })
  await refused(x.t.setAutoContinue('s1', false), 409, 'not_available', 'This can only be stopped in the terminal on the server.')
  assert.deepEqual(term.actions, [])

  const y = setup()
  y.addSession('s2')
  y.w.termOf.set('s2', 'linked')
  y.t.onBlockChange('s2', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  y.w.now += 6 * SEC
  assert.deepEqual(y.t.resumeFor('s2'), { state: 'off', at: T0 + 2 * HOUR, by: 'claude', canCancel: false, canArm: false, why: null })
  await refused(y.t.setAutoContinue('s2', true), 409, 'not_available', 'This session can’t carry on by itself from here.')

  // with its own term, the switch is allowed, and then the terminal operated is its own
  s.term = { id: 't1' }
  const own = new FakeTerminal([SCREEN_ARMED, SCREEN_CANCELLED])
  x.w.terminals.set('t1', own)
  assert.equal(x.t.resumeFor('s1')!.canCancel, true)
  await x.t.setAutoContinue('s1', false)
  assert.deepEqual(own.pressed, ['\x1b'])
  assert.deepEqual(term.actions, [])
})
