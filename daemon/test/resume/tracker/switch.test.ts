import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Entry, SessionFacts } from '../../../src/resume/contract.ts'
import { WORDS } from '../../../src/resume/tracker.ts'
import { addSession, entry, fakeTerm, HOUR, makeHost, MIN, open, rec, rejects, SECRET, SEC, T0 } from './helpers.ts'

function one(t: Parameters<typeof makeHost>[0], e: Entry | null, s: Partial<SessionFacts> = {}) {
  const h = makeHost(t, { stored: e ? [e] : [] })
  const session = addSession(h, { id: 's1', ...s })
  const tr = open(h)
  return { h, tr, session }
}

test('the words are exact', () => {
  assert.equal(WORDS.noSession, 'That session no longer exists.')
  assert.equal(WORDS.notLimited, 'This session isn’t waiting on a limit.')
  assert.equal(WORDS.cantArm, 'This session can’t carry on by itself from here.')
  assert.equal(WORDS.cantCancel('Mac mini'), 'This can only be stopped in the terminal on the Mac mini.')
  assert.equal(WORDS.noTerminal, 'This session isn’t running in a shared terminal.')
  assert.equal(WORDS.workingAgain, 'Claude is working again: the limit is over.')
  assert.equal(WORDS.needsAnswer, 'Claude is waiting for your answer above. Answer it first.')
  assert.equal(WORDS.beingChanged, 'The terminal is still being changed. Try again in a moment.')
  assert.equal(WORDS.somethingShowing, 'Claude is showing something in the terminal. Open it to answer.')
  assert.equal(WORDS.unsentText, 'There’s unsent text in the terminal. Open it to finish.')
  assert.equal(WORDS.notOffered, 'Claude Code doesn’t offer that for this limit.')
  assert.equal(WORDS.didntGoThrough, 'Didn’t go through. Open the terminal to check.')
  assert.equal(WORDS.terminalSilent, 'The terminal didn’t answer. Try again in a moment.')
})

// ---- The general refusals ----

test('switch: no session is 404', async (t) => {
  const h = makeHost(t)
  const tr = open(h)
  await rejects(tr.setAutoContinue('nobody', true), 404, 'chat_missing', 'That session no longer exists.')
})

test('switch: no record, no view, or ready: not limited', async (t) => {
  for (const e of [
    null,
    entry({ sid: 's1', state: 'hidden' }),
    entry({ sid: 's1', state: 'fired', firedAt: T0 }),
    entry({ sid: 's1', state: 'off', by: 'claude', createdAt: T0 }),
    entry({ sid: 's1', state: 'ready', at: T0 }),
  ]) {
    const { tr } = one(t, e)
    for (const on of [true, false]) await rejects(tr.setAutoContinue('s1', on), 409, 'cap_not_hit', 'This session isn’t waiting on a limit.')
  }
})

test('switch: already as asked: nothing', async (t) => {
  for (const [e, on] of [
    [entry({ sid: 's1', state: 'armed', at: T0 + HOUR }), true],
    [entry({ sid: 's1', state: 'off', resetsAt: T0 + HOUR }), false],
    [entry({ sid: 's1', state: 'armed', by: 'claude', noticed: true, at: T0 + HOUR }), true],
    [entry({ sid: 's1', state: 'off', by: 'claude', noticed: true }), false],
  ] as const) {
    const { h, tr } = one(t, e, { term: null })
    const term = fakeTerm()
    await tr.setAutoContinue('s1', on, term)
    assert.equal(h.saves.length, 0)
    assert.deepEqual(term.typed, [])
  }
})

test('switch: on and it can’t arm; off and it can’t cancel (with the machine word)', async (t) => {
  {
    const { tr } = one(t, entry({ sid: 's1', state: 'off', resetsAt: null }))
    await rejects(tr.setAutoContinue('s1', true), 409, 'cannot_carry_on', 'This session can’t carry on by itself from here.')
  }
  {
    const { h, tr } = one(t, entry({ sid: 's1', state: 'armed', by: 'claude', noticed: true, at: T0 + HOUR }), { term: null })
    h.terminalFor.set('s1', 'tty9')
    await rejects(tr.setAutoContinue('s1', false), 409, 'cannot_carry_on', 'This can only be stopped in the terminal on the Mac mini.')
  }
  {
    const { h, tr } = one(t, entry({ sid: 's1', state: 'off', by: 'claude', noticed: true }), { term: null })
    h.terminalFor.set('s1', 'tty9')
    await rejects(tr.setAutoContinue('s1', true), 409, 'cannot_carry_on', 'This session can’t carry on by itself from here.')
  }
})

// ---- The daemon's own ----

test('switch: the daemon’s own: off, then on resetting rearms', async (t) => {
  const { h, tr } = one(t, entry({ sid: 's1', state: 'armed', at: T0 + HOUR, resetsAt: T0 + 50 * MIN, rearms: 2 }), { term: null })
  h.sdk.add('s1')
  await tr.setAutoContinue('s1', false)
  let r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.at, T0 + 50 * MIN)
  assert.equal(r.why, 'cancelled')
  assert.equal(r.rearms, 2)
  assert.deepEqual(h.publishes, ['s1'])
  assert.ok(h.logs.some((l) => l.includes('off') && l.includes('by') && l.includes('hypernova') && l.includes('off')))
  assert.deepEqual(tr.resumeFor('s1')!.canSchedule, true)
  h.time = T0 + MIN
  await tr.setAutoContinue('s1', true)
  r = rec(h, 's1')!
  assert.equal(r.state, 'armed')
  assert.equal(r.rearms, 0)
  assert.equal(r.at, T0 + 50 * MIN + 60 * SEC)
  assert.equal(r.why, null)
  assert.ok(h.logs.some((l) => l.includes('on') && l.includes('hypernova') && l.includes('armed')))
})

test('switch: the daemon’s repeated record can be armed again by the person', async (t) => {
  const { h, tr } = one(t, entry({ sid: 's1', state: 'off', why: 'repeated', resetsAt: T0 + MIN, rearms: 3 }))
  await tr.setAutoContinue('s1', true)
  assert.equal(rec(h, 's1')!.state, 'armed')
  assert.equal(rec(h, 's1')!.rearms, 0)
})

test('switch: the daemon’s off uses the provider’s current reset', async (t) => {
  const { h, tr } = one(t, entry({ sid: 's1', providerId: 'otherai', kind: 'provider', state: 'armed', at: T0 + MIN, resetsAt: T0 }), { providerId: 'otherai' })
  h.troubles.set('otherai', { state: 'limited', resetsAt: T0 + 2 * HOUR })
  await tr.setAutoContinue('s1', false)
  assert.equal(rec(h, 's1')!.at, T0 + 2 * HOUR)
})

test('switch: an exited record with no reset arms from now', async (t) => {
  const { h, tr } = one(t, entry({ sid: 's1', state: 'off', why: 'exited', resetsAt: null }), { term: null, state: 'ended' })
  h.time = T0 + HOUR
  await tr.setAutoContinue('s1', true)
  const r = rec(h, 's1')!
  assert.equal(r.resetsAt, T0 + HOUR)
  assert.equal(r.state, 'armed')
  assert.equal(r.at, T0 + HOUR + 60 * SEC)
  assert.equal(r.by, 'hypernova')
})

// ---- Claude Code's, through its own switch ----

function claude(t: Parameters<typeof makeHost>[0], over: Partial<Entry> = {}, s: Partial<SessionFacts> = {}) {
  return one(t, entry({ sid: 's1', by: 'claude', noticed: true, noticeAt: T0, state: 'off', resetsAt: T0 + HOUR, at: T0 + HOUR, ...over }), s)
}

test('switch: Claude Code’s, on at the parsed time', async (t) => {
  const { h, tr } = claude(t)
  const term = fakeTerm()
  await tr.setAutoContinue('s1', true, term)
  assert.deepEqual(term.typed, ['/rate-limit-options'])
  assert.deepEqual(term.chosen, [0])
  const r = rec(h, 's1')!
  assert.equal(r.state, 'armed')
  assert.equal(r.by, 'claude')
  assert.equal(r.at, T0 + 7 * MIN)
  assert.equal(r.why, null)
  assert.equal(r.noticed, true)
  assert.ok(h.logs.some((l) => l.includes('switch') && l.includes('on') && l.includes('ok')))
})

test('switch: Claude Code’s, on with an unparsable time falls back to the reset', async (t) => {
  const { h, tr } = claude(t, { why: 'setting' })
  const term = fakeTerm()
  term.armTime = 'at 3:12pm'
  await tr.setAutoContinue('s1', true, term)
  assert.equal(rec(h, 's1')!.at, T0 + HOUR)
  const b = claude(t)
  const term2 = fakeTerm()
  term2.armTime = null
  await b.tr.setAutoContinue('s1', true, term2)
  assert.equal(rec(b.h, 's1')!.at, T0 + HOUR)
})

test('switch: Claude Code’s, the host’s terminal of the session when none is given', async (t) => {
  const { h, tr } = claude(t)
  const term = fakeTerm()
  h.terminals.set('term-s1', term)
  await tr.setAutoContinue('s1', true)
  assert.deepEqual(term.typed, ['/rate-limit-options'])
  assert.equal(rec(h, 's1')!.state, 'armed')
})

test('switch: Claude Code’s, off', async (t) => {
  const { h, tr } = claude(t, { state: 'armed', at: T0 + HOUR + MIN })
  const term = fakeTerm()
  term.history.push('Usage limit reached · continuing automatically at in 61 min')
  await tr.setAutoContinue('s1', false, term)
  assert.deepEqual(term.pressed, ['\x1b'])
  const r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.why, 'cancelled')
  assert.equal(r.at, T0 + HOUR)
  assert.equal(r.noticed, true)
  assert.ok(h.logs.some((l) => l.includes('switch') && l.includes('off') && l.includes('ok')))
})

test('switch: Claude Code’s, confirmed by the transcript while the screen says nothing', async (t) => {
  const { h, tr } = claude(t)
  const term = fakeTerm()
  term.deaf = true
  term.onChoose = () => {
    h.time = T0 + SEC
    tr.onNotice('s1', { kind: 'armed', autoResumeAt: T0 + 2 * HOUR, text: 'x' }, T0 + SEC)
  }
  await tr.setAutoContinue('s1', true, term)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'armed')
  assert.equal(r.at, T0 + 2 * HOUR, 'the transcript already said so')
})

test('switch: a notice at the same moment as the one it had does not confirm', async (t) => {
  const { tr } = claude(t)
  const term = fakeTerm()
  term.deaf = true
  term.onChoose = () => tr.onNotice('s1', { kind: 'armed', autoResumeAt: T0 + 2 * HOUR, text: 'x' }, T0)
  await rejects(tr.setAutoContinue('s1', true, term), 409, 'ok_missing', 'Didn’t go through. Open the terminal to check.')
})

test('switch: Claude Code’s, the record replaced while switching is left alone', async (t) => {
  const { h, tr } = claude(t)
  const term = fakeTerm()
  term.onChoose = () => tr.onReply('s1', T0 + SEC)
  await tr.setAutoContinue('s1', true, term)
  assert.equal(rec(h, 's1'), undefined)
})

test('switch: Claude Code’s refusals before any key is pressed', async (t) => {
  {
    // no terminal: the session's term is seen while the view is made, gone when the terminal is looked for
    const h = makeHost(t, { stored: [entry({ sid: 's1', by: 'claude', noticed: true, state: 'off', resetsAt: T0 + HOUR })] })
    let reads = 0
    const s = addSession(h, { id: 's1' })
    Object.defineProperty(s, 'term', { get: () => (reads++ < 1 ? { id: 'tty1' } : null) })
    const tr = open(h)
    await rejects(tr.setAutoContinue('s1', true), 409, 'tty_missing', 'This session isn’t running in a shared terminal.')
  }
  {
    const { tr } = claude(t, {}, { state: 'working' })
    const term = fakeTerm()
    await rejects(tr.setAutoContinue('s1', true, term), 409, 'cap_not_hit', 'Claude is working again: the limit is over.')
    assert.deepEqual(term.typed, [])
  }
  {
    const { tr } = claude(t, { state: 'armed' }, { state: 'starting' })
    await rejects(tr.setAutoContinue('s1', false, fakeTerm()), 409, 'cap_not_hit', 'Claude is working again: the limit is over.')
  }
  {
    const { h, tr } = claude(t)
    h.approvals.add('s1')
    const term = fakeTerm()
    await rejects(tr.setAutoContinue('s1', true, term), 409, 'permit_open', 'Claude is waiting for your answer above. Answer it first.')
    assert.deepEqual(term.typed, [])
  }
})

test('switch: one at a time per session', async (t) => {
  const { h, tr } = claude(t)
  addSession(h, { id: 's2' })
  const term = fakeTerm()
  let release!: () => void
  const gate = new Promise<void>((r) => { release = r })
  const realScreen = term.screen
  term.screen = async () => {
    await gate
    return realScreen()
  }
  const first = tr.setAutoContinue('s1', true, term)
  const second = fakeTerm()
  await rejects(tr.setAutoContinue('s1', true, second), 409, 'dialog_open', 'The terminal is still being changed. Try again in a moment.')
  assert.deepEqual(second.typed, [])
  release()
  await first
  assert.equal(rec(h, 's1')!.state, 'armed')
  // no longer under way: a later switch goes through
  await tr.setAutoContinue('s1', false, term)
  assert.equal(rec(h, 's1')!.state, 'off')
})

test('switch: each failure code with its words, and the switch freed after it', async (t) => {
  const cases: [string, (ft: ReturnType<typeof fakeTerm>) => void, number, string, string, unknown][] = [
    ['working', (ft) => { ft.busy = true }, 409, 'cap_not_hit', 'Claude is working again: the limit is over.', undefined],
    ['waiting (another menu)', (ft) => { ft.menu = { title: 'Allow this?', options: ['Yes'] } }, 409, 'dialog_open', 'Claude is showing something in the terminal. Open it to answer.', undefined],
    ['typing', (ft) => { ft.box = `half a thought ${SECRET}` }, 409, 'unsent_text', 'There’s unsent text in the terminal. Open it to finish.', { pending: `half a thought ${SECRET}` }],
    ['typing, busy input with no text', (ft) => { ft.typeAnswer = { ok: false, reason: 'busy_input', text: '' } }, 409, 'unsent_text', 'There’s unsent text in the terminal. Open it to finish.', undefined],
    ['typing, busy input with text', (ft) => { ft.typeAnswer = { ok: false, reason: 'busy_input', text: 'abc' } }, 409, 'unsent_text', 'There’s unsent text in the terminal. Open it to finish.', { pending: 'abc' }],
    ['not_available', (ft) => { ft.offerArm = false; ft.offerCancel = false }, 409, 'cannot_carry_on', 'Claude Code doesn’t offer that for this limit.', undefined],
    ['terminal_busy', (ft) => { ft.silent = true }, 409, 'tty_occupied', 'The terminal didn’t answer. Try again in a moment.', undefined],
    ['not_confirmed', (ft) => { ft.deaf = true }, 409, 'ok_missing', 'Didn’t go through. Open the terminal to check.', undefined],
    ['a terminal that throws', (ft) => { ft.screen = () => Promise.reject(new Error('gone')) }, 409, 'ok_missing', 'Didn’t go through. Open the terminal to check.', undefined],
  ]
  for (const [name, setup, status, code, words, extra] of cases) {
    const { h, tr } = claude(t)
    const ft = fakeTerm()
    setup(ft)
    await rejects(tr.setAutoContinue('s1', true, ft), status, code, words, extra)
    assert.equal(rec(h, 's1'), undefined, `${name}: nothing saved`)
    assert.ok(h.logs.some((l) => l.includes('switch') && l.includes('on')), name)
    // freed
    const ok = fakeTerm()
    await tr.setAutoContinue('s1', true, ok)
    assert.equal(rec(h, 's1')!.state, 'armed', name)
  }
})

test('switch: the host’s terminal throwing is not confirmed', async (t) => {
  const { tr } = claude(t)
  await rejects(tr.setAutoContinue('s1', true), 409, 'ok_missing', 'Didn’t go through. Open the terminal to check.')
})
