import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {
  setup, makeHost, addSession, startReal, show, rec, endAll, until, sid, olderHolder, boxScreen, writeRegistry, removeRegistry,
  type Started, type Rig,
} from './helpers.ts'

const env = await setup('typing')
const { dirs } = env
const started: Started[] = []
const rigs: Rig[] = []
after(async () => {
  for (const r of rigs) await endAll(r, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

function rig() {
  const r = makeHost(env)
  rigs.push(r)
  return r
}

/** One real plain Claude Code holder, on its own session, showing an empty box. */
const r = rig()
const S = sid()
addSession(r, dirs, S, { pid: 910001 })
const T = await startReal(env, r, started, { sessionId: S, scn: { screen: 'box' } })

test('a prompt goes into an empty box: notePaste before anything is typed, keepTyped 20 s after', async () => {
  const order: string[] = []
  const realRequest = r.holders.request
  r.holders.request = (id: string, msg: any) => { order.push(`request ${msg.t}`); return realRequest(id, msg) }
  const realNote = r.host.notePaste
  r.host.notePaste = (...a: any[]) => { order.push('notePaste'); return (realNote as any)(...a) }
  try {
    const before = (r.calls.keepTyped ?? []).length
    const res = await r.sessionsApi.typeInto(T, 'fix the parser please', false, 'client-1')
    assert.deepEqual(res, { ok: true, queued: false })
    assert.deepEqual(order.slice(0, 2), ['notePaste', 'request paste'])
    assert.deepEqual(r.calls.notePaste.at(-1), [T, 'client-1', 'fix the parser please'])
    assert.deepEqual(r.calls.keepTyped.slice(before), [[T, 'client-1', 20000]])
    assert.ok(await until(() => rec(dirs, T)?.lines.includes('fix the parser please') ?? false))
  } finally {
    r.holders.request = realRequest
    r.host.notePaste = realNote
  }
})

test('text already in the box answers busy_input with its words; the claim is forgotten at once', async () => {
  await show(env, r, T, { screen: 'box', box: { text: 'a draft of mine' } }, 'a draft of mine')
  const before = (r.calls.forgetPaste ?? []).length
  const res = await r.sessionsApi.typeInto(T, 'another prompt', false, 'client-2')
  assert.deepEqual(res, { ok: false, reason: 'busy_input', text: 'a draft of mine' })
  assert.deepEqual(r.calls.forgetPaste.slice(before), [[T, 'client-2', 0]])
  assert.ok(!rec(dirs, T)!.lines.includes('another prompt'))
})

test('queued: a prompt while busy is queued (5 s claim); a command is never queued; a ! line is', async () => {
  await show(env, r, T, { screen: 'box', box: { busy: true } }, 'Moonwalking')
  const before = (r.calls.forgetPaste ?? []).length
  const keepBefore = (r.calls.keepTyped ?? []).length
  assert.deepEqual(await r.sessionsApi.typeInto(T, 'next prompt', false, 'q1'), { ok: true, queued: true })
  assert.deepEqual(await r.sessionsApi.typeInto(T, '/model opus', false, 'q2'), { ok: true, queued: false })
  assert.deepEqual(await r.sessionsApi.typeInto(T, '!ls -la', false, 'q3'), { ok: true, queued: true })
  assert.deepEqual(r.calls.forgetPaste.slice(before), [[T, 'q1', 5000], [T, 'q2', 0], [T, 'q3', 5000]])
  assert.equal((r.calls.keepTyped ?? []).length, keepBefore)
  // Idle again: a command is a command, no claim kept.
  await show(env, r, T, { screen: 'box' }, (t: string) => !t.includes('Moonwalking'))
  assert.deepEqual(await r.sessionsApi.typeInto(T, '/clear', false, 'q4'), { ok: true, queued: false })
  assert.deepEqual(r.calls.forgetPaste.at(-1), [T, 'q4', 0])
})

test('nothing typed (a menu on screen): no_input, the claim forgotten at once; a plain terminal is never resized', async () => {
  await show(env, r, T, { screen: 'menu', menu: { title: 'Pick one', options: [{ label: 'One' }, { label: 'Two' }] } }, 'Pick one')
  const res = await r.sessionsApi.typeInto(T, 'hello', false, 'n1')
  assert.deepEqual(res, { ok: false, reason: 'no_input' })
  assert.deepEqual(r.calls.forgetPaste.at(-1), [T, 'n1', 0])
  assert.deepEqual(rec(dirs, T)!.sizes, [])
  assert.equal(rec(dirs, T)!.keys.includes('hello'), false)
  await show(env, r, T, { screen: 'box' }, '❯ ')
})

// ---------------------------------------------------------------------------
// Older holders (no caps).

/** An older holder on a session of its own. With [ownPid], the holder's own agent is the session's process (meta childPid). */
async function older(t: any, opts: any = {}, o: { ownPid?: boolean; session?: Record<string, unknown> } = {}) {
  const pid = 910100 + Math.floor(Math.random() * 1000)
  const h = await olderHolder(env, o.ownPid ? { ...opts, meta: { childPid: pid, ...(opts.meta ?? {}) } } : opts)
  t.after(() => h.stop())
  const rr = rig()
  const s = sid()
  addSession(rr, dirs, s, { pid, ...(o.session ?? {}) })
  rr.holders.scan()
  assert.ok(await rr.holders.waitFor(h.id))
  rr.upsert(s, { tty: { ref: h.id, computerCols: 0, handsetCols: 0 } })
  return { h, rr, s }
}

test('older holder: its own leftover is cleared with Ctrl+C after a still screen, then typed again without replace', async t => {
  const { h, rr } = await older(t)
  h.state.answers.push({ ok: true })
  h.state.screen = boxScreen('')
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'fix the parser', false), { ok: true, queued: false })
  // Claude Code put the interrupted prompt back in the box.
  h.state.screen = boxScreen('fix the  parser')
  h.state.answers.push({ ok: false, reason: 'busy_input', text: 'fix the parser' }, { ok: true })
  const t0 = Date.now()
  const res = await rr.sessionsApi.typeInto(h.id, 'fix the parser', false)
  assert.deepEqual(res, { ok: true, queued: false })
  assert.ok(Date.now() - t0 >= 1400, 'a 700 ms still check and 700 ms after Ctrl+C')
  assert.equal(h.state.keys, '\x03')
  const p = h.pastes()
  assert.equal(p.length, 3)
  assert.equal(p[2].replace, undefined)
  assert.equal(p[2].text, 'fix the parser')
})

test('older holder: replace clears what is there; a leading ! and spaces are ignored when comparing', async t => {
  const { h, rr } = await older(t)
  h.state.screen = boxScreen('something else entirely')
  h.state.answers.push({ ok: false, reason: 'busy_input' }, { ok: true })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'new words', true), { ok: true, queued: false })
  assert.equal(h.state.keys, '\x03')
  assert.equal(h.pastes()[0].replace, true)
  assert.equal(h.pastes()[1].replace, undefined)

  // Its own `!` line comes back in the box without the `!` (shell mode shows it as the mark).
  h.state.screen = boxScreen('')
  h.state.answers.push({ ok: true })
  await rr.sessionsApi.typeInto(h.id, '!npm test', false)
  h.state.screen = boxScreen('npm test')
  h.state.answers.push({ ok: false, reason: 'busy_input' }, { ok: true })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'other', false), { ok: true, queued: false })
  assert.equal(h.state.keys, '\x03\x03')
})

test('older holder: someone else\'s words are not cleared: busy_input with the box\'s words cut to 500', async t => {
  const { h, rr } = await older(t)
  const long = 'x'.repeat(620)
  h.state.screen = boxScreen(long)
  h.state.answers.push({ ok: false, reason: 'busy_input' })
  const res = await rr.sessionsApi.typeInto(h.id, 'mine', false, 'c9')
  assert.deepEqual(res, { ok: false, reason: 'busy_input', text: 'x'.repeat(500) })
  assert.equal(h.state.keys, '')
  assert.deepEqual(rr.calls.forgetPaste.at(-1), [h.id, 'c9', 0])
  // busy_input with no box on screen: the holder's answer as it came.
  h.state.screen = 'nothing here'
  h.state.answers.push({ ok: false, reason: 'busy_input', text: 'held' })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'mine', true), { ok: false, reason: 'busy_input', text: 'held' })
  assert.equal(h.state.keys, '')
})

test('older holder: never Ctrl+C while Claude works (registry busy, or a spinner) or while the screen above the box moves', async t => {
  const { h, rr, s } = await older(t, {}, { ownPid: true })
  const pid = rr.host.getSession(s)!.pid as number
  // Busy by the registry.
  writeRegistry(dirs, pid, { sessionId: s, status: 'busy' })
  h.state.screen = boxScreen('old words')
  h.state.answers.push({ ok: false, reason: 'busy_input' })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'new', true), { ok: false, reason: 'busy_input', text: 'old words' })
  removeRegistry(dirs, pid)
  // Busy on screen.
  h.state.screen = boxScreen('old words', ['● Working.'], { busy: true })
  h.state.answers.push({ ok: false, reason: 'busy_input' })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'new', true), { ok: false, reason: 'busy_input', text: 'old words' })
  // Streaming: the screen above the box changes between looks.
  let n = 0
  h.state.screen = () => boxScreen('old words', [`● Streaming line ${n++}`])
  h.state.answers.push({ ok: false, reason: 'busy_input' })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'new', true), { ok: false, reason: 'busy_input', text: 'old words' })
  assert.equal(h.state.keys, '')
  assert.equal(h.pastes().length, 3)
})

test('older holder: a text ending in an @-mention gets a space; a holder with replace does that itself', async t => {
  const { h, rr } = await older(t)
  h.state.screen = boxScreen('')
  h.state.answers.push({ ok: true }, { ok: true }, { ok: true })
  await rr.sessionsApi.typeInto(h.id, 'look at @src/a.ts', false)
  await rr.sessionsApi.typeInto(h.id, '@', false)
  await rr.sessionsApi.typeInto(h.id, 'mail me@example.com', false)
  assert.deepEqual(h.pastes().map(p => p.text), ['look at @src/a.ts ', '@ ', 'mail me@example.com'])

  const n = await older(t, { caps: ['replace', 'mode', 'queued', 'unqueue'] })
  n.h.state.answers.push({ ok: true, queued: false })
  await n.rr.sessionsApi.typeInto(n.h.id, 'look at @src/a.ts', false)
  assert.equal(n.h.pastes()[0].text, 'look at @src/a.ts')
})

test('change 3: a text ending in a quoted @-mention gets a space in an older holder; a holder with replace gets it as it is', async t => {
  const cases: [string, string][] = [
    ['@"/srv/docs/my notes.md"', '@"/srv/docs/my notes.md" '],
    ['@"/srv/one.md" @"/srv/two words.md"', '@"/srv/one.md" @"/srv/two words.md" '],
    ['read @"/srv/x y/z.md"', 'read @"/srv/x y/z.md" '],
    ['@"/srv/p q.md"\n\nwhat is this', '@"/srv/p q.md"\n\nwhat is this'],
    ['quote @"a b" back', 'quote @"a b" back'],
    ['say @"open but never closed', 'say @"open but never closed'],
    ['x@"/srv/a b.md"', 'x@"/srv/a b.md"'],
  ]
  const { h, rr } = await older(t)
  h.state.screen = boxScreen('')
  for (const [text] of cases) {
    h.state.answers.push({ ok: true })
    assert.deepEqual(await rr.sessionsApi.typeInto(h.id, text, false), { ok: true, queued: false })
  }
  assert.deepEqual(h.pastes().map(p => p.text), cases.map(c => c[1]))

  const n = await older(t, { caps: ['replace', 'mode', 'queued', 'unqueue'] })
  n.h.state.answers.push({ ok: true, queued: false })
  await n.rr.sessionsApi.typeInto(n.h.id, '@"/srv/docs/my notes.md"', false)
  assert.equal(n.h.pastes()[0].text, '@"/srv/docs/my notes.md"')
})

test('queued: the holder\'s own answer when it says one, else whether Claude was busy before typing', async t => {
  const { h, rr, s } = await older(t, {}, { ownPid: true })
  const pid = rr.host.getSession(s)!.pid as number
  h.state.answers.push({ ok: true })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'one', false, 'k1'), { ok: true, queued: false })
  assert.deepEqual(rr.calls.keepTyped.at(-1), [h.id, 'k1', 20000])
  writeRegistry(dirs, pid, { sessionId: s, status: 'busy' })
  h.state.answers.push({ ok: true })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'two', false, 'k2'), { ok: true, queued: true })
  assert.deepEqual(rr.calls.forgetPaste.at(-1), [h.id, 'k2', 5000])
  h.state.answers.push({ ok: true, queued: false })
  assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'three', false), { ok: true, queued: false })
  removeRegistry(dirs, pid)
})

test('unqueue: a holder without the unqueue cap is unreachable and nothing is sent; with it, the holder does it', async t => {
  const { h, rr } = await older(t)
  assert.deepEqual(await rr.sessionsApi.unqueue(h.id), { ok: false, reason: 'unreachable' })
  assert.equal(h.frames.filter(f => f.t === 'unqueue').length, 0)

  await show(env, r, T, { screen: 'box', box: { queue: 'the queued words' } }, '❯ ')
  assert.deepEqual(await r.sessionsApi.unqueue(T), { ok: true })
  assert.ok(rec(dirs, T)!.keys.includes('\x1b[A'))
})

test('switchTermMode: a holder with the mode cap does it itself', async () => {
  await show(env, r, T, { screen: 'box', box: { mode: 'default' } }, 'manual mode on')
  const res = await r.sessionsApi.switchTermMode(T, 'plan')
  assert.deepEqual(res, { ok: true, mode: 'plan' })
  assert.ok(rec(dirs, T)!.keys.includes('\x1b[Z'))
})

test('older holder mode cycle: reached; not reached in 6 looks and cycled back; no box', async t => {
  const { h, rr } = await older(t)
  const modes = ['default', 'acceptEdits', 'plan']
  let i = 0
  h.state.screen = () => boxScreen('', ['● Ready.'], { mode: modes[(i + h.state.keys.split('\x1b[Z').length - 1) % 3] })
  const t0 = Date.now()
  assert.deepEqual(await rr.sessionsApi.switchTermMode(h.id, 'plan'), { ok: true, mode: 'plan' })
  assert.equal(h.state.keys, '\x1b[Z\x1b[Z')
  assert.ok(Date.now() - t0 >= 800)

  // Not reachable: 6 looks (5 presses), then back to where it started.
  h.state.keys = ''
  i = 0 // shows default now
  const res = await rr.sessionsApi.switchTermMode(h.id, 'auto')
  const presses = h.state.keys.split('\x1b[Z').length - 1
  assert.equal(res.ok, false)
  assert.equal(res.reason, 'unavailable')
  assert.equal(res.mode, 'default')
  assert.ok(presses >= 5 && presses % 3 === 0, `cycled back to the start (${presses} presses)`)

  // No box (a plain terminal: no redraw): no_input with nothing pressed.
  h.state.keys = ''
  h.state.screen = 'a dialog of some kind'
  assert.deepEqual(await rr.sessionsApi.switchTermMode(h.id, 'plan'), { ok: false, reason: 'no_input' })
  assert.equal(h.state.keys, '')
})

// ---------------------------------------------------------------------------
// Change 1

test('change 1: busy right then is the holder\'s own agent\'s registry entry only, never the session\'s pid', async t => {
  // No registry entry for the holder's own agent (a claude attach holder has none): not busy, whatever the session's says.
  const { h, rr, s } = await older(t)
  const pid = rr.host.getSession(s)!.pid as number
  writeRegistry(dirs, pid, { sessionId: s, status: 'busy' })
  try {
    h.state.screen = boxScreen('')
    h.state.answers.push({ ok: true })
    assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'a prompt', false, 'b1'), { ok: true, queued: false })
    assert.deepEqual(rr.calls.keepTyped.at(-1), [h.id, 'b1', 20000])
    // Nor does the session's busy entry stop the older holders' Ctrl+C: the holder's own agent isn't busy.
    h.state.screen = boxScreen('old words')
    h.state.answers.push({ ok: false, reason: 'busy_input' }, { ok: true })
    assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'new words', true), { ok: true, queued: false })
    assert.equal(h.state.keys, '\x03')
  } finally {
    removeRegistry(dirs, pid)
  }
  // The holder's own agent's entry saying busy: queued.
  const o = await older(t, {}, { ownPid: true })
  const own = o.rr.host.getSession(o.s)!.pid as number
  writeRegistry(dirs, own, { sessionId: o.s, status: 'busy' })
  try {
    o.h.state.answers.push({ ok: true })
    assert.deepEqual(await o.rr.sessionsApi.typeInto(o.h.id, 'a prompt', false), { ok: true, queued: true })
  } finally {
    removeRegistry(dirs, own)
  }
})

test('change 1: the older holders\' Ctrl+C path doesn\'t refuse a claude attach holder that attachDrifted reads as drifted', async t => {
  // An unnamed job: its registry name is its first prompt, its claude attach terminal is titled "Claude Code".
  const { h, rr, s } = await older(t, { meta: { args: ['attach', 'feedbeef'], title: 'Claude Code' } })
  const pid = rr.host.getSession(s)!.pid as number
  writeRegistry(dirs, pid, { sessionId: s, kind: 'bg', jobId: 'feedbeef', status: 'idle', name: 'fix the parser please' })
  try {
    assert.equal(rr.sessionsApi.attachDrifted(h.id, s), true)
    h.state.screen = boxScreen('old words')
    h.state.answers.push({ ok: false, reason: 'busy_input' }, { ok: true })
    assert.deepEqual(await rr.sessionsApi.typeInto(h.id, 'new words', true, 'dr1'), { ok: true, queued: false })
    assert.equal(h.state.keys, '\x03')
    assert.deepEqual(h.pastes().map(p => p.text), ['new words', 'new words'])
    assert.deepEqual(rr.calls.keepTyped.at(-1), [h.id, 'dr1', 20000])
  } finally {
    removeRegistry(dirs, pid)
  }
})
