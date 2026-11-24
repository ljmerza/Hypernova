import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {
  setup, makeHost, addSession, startReal, show, rec, endAll, until, sid, writeRegistry, screenWhere, sleep,
  type Started, type Rig,
} from './helpers.ts'

const env = await setup('attach')
const { dirs } = env
const started: Started[] = []
const r: Rig = makeHost(env)
after(async () => {
  await endAll(r, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

let pidN = 920000
/** A session that is a `claude agents` job, its registry entry named [name], and a `claude attach` holder on it. */
async function job(o: { name?: string; status?: string; scn?: Record<string, unknown>; plain?: boolean } = {}) {
  const s = sid()
  const pid = ++pidN
  addSession(r, dirs, s, { pid, condition: 'resting' })
  writeRegistry(dirs, pid, { sessionId: s, kind: 'bg', jobId: 'feedbeef', status: o.status ?? 'idle', ...(o.name !== undefined ? { name: o.name } : {}) })
  const T = await startReal(env, r, started, {
    args: o.plain ? [] : ['attach', 'feedbeef'], sessionId: s,
    scn: o.scn ?? { attach: 'needs-winch', screen: 'box', title: o.name ?? 'Claude Code' },
  })
  assert.equal(r.host.getSession(s)!.tty?.ref, T)
  return { s, pid, T }
}

const drewLogs = () => (r.calls.log ?? []).filter(l => l[0] === 'drew')

test('learned rule 1: a job drawn for another size takes typing (a command and a prompt, one redraw each, one row less and back)', async () => {
  for (const text of ['/rename a better name', 'a prompt for the job']) {
    const { T } = await job({ name: 'Fix the parser' })
    assert.ok(await screenWhere(r, T, t => t.includes('Line 78 of a long reply.')))
    const drew = drewLogs().length
    const res = await r.sessionsApi.typeInto(T, text)
    assert.equal(res.ok, true, JSON.stringify(res))
    assert.deepEqual(rec(dirs, T)!.sizes, ['100x33', '100x34'])
    assert.deepEqual(drewLogs().slice(drew), [['drew', T, 'for its own size, then typed again']])
    assert.ok(await until(() => rec(dirs, T)!.lines.includes(text)))
    // The holder's size ends as it was.
    assert.equal(r.holders.info(T)!.state!.rows, 34)
    assert.equal(r.holders.info(T)!.state!.cols, 100)
    // The next typing needs no redraw.
    assert.deepEqual(await r.sessionsApi.typeInto(T, 'and once more'), { ok: true, queued: false })
    assert.deepEqual(rec(dirs, T)!.sizes, ['100x33', '100x34'])
    assert.equal(drewLogs().length, drew + 1)
  }
})

test('learned rule 1: a real dialog still refuses after the one redraw', async () => {
  const { T } = await job({ scn: { attach: 'needs-winch', screen: 'menu', menu: { title: 'Pick one', options: [{ label: 'One' }, { label: 'Two' }] } } })
  const drew = drewLogs().length
  const res = await r.sessionsApi.typeInto(T, 'hello there', false, 'cl')
  assert.deepEqual(res, { ok: false, reason: 'no_input' })
  assert.deepEqual(rec(dirs, T)!.sizes, ['100x33', '100x34'])
  assert.equal(drewLogs().length, drew)
  assert.equal(rec(dirs, T)!.keys, '')
  assert.deepEqual(r.calls.forgetPaste.at(-1), [T, 'cl', 0])
})

test('learned rule 1: unsent words still answer busy_input with their text after the redraw', async () => {
  const { T } = await job({ scn: { attach: 'needs-winch', screen: 'box', box: { text: 'half a thought' } } })
  const res = await r.sessionsApi.typeInto(T, 'a prompt')
  assert.deepEqual(res, { ok: false, reason: 'busy_input', text: 'half a thought' })
  assert.deepEqual(rec(dirs, T)!.sizes, ['100x33', '100x34'])
})

test('learned rule 1: a mode change and taking the queue out get their box the same way', async () => {
  const a = await job({ scn: { attach: 'needs-winch', screen: 'box', box: { mode: 'default' } } })
  assert.deepEqual(await r.sessionsApi.switchTermMode(a.T, 'acceptEdits'), { ok: true, mode: 'acceptEdits' })
  assert.deepEqual(rec(dirs, a.T)!.sizes, ['100x33', '100x34'])
  const b = await job({ scn: { attach: 'needs-winch', screen: 'box', box: { queue: 'queued words' } } })
  assert.deepEqual(await r.sessionsApi.unqueue(b.T), { ok: true })
  assert.deepEqual(rec(dirs, b.T)!.sizes, ['100x33', '100x34'])
})

test('job rule 3 (and learned rule 1): a plain Claude Code terminal is never resized by this module: it gets no_input', async () => {
  const { T } = await job({ plain: true, scn: { attach: 'needs-winch', screen: 'box' } })
  assert.deepEqual(await r.sessionsApi.typeInto(T, 'hello'), { ok: false, reason: 'no_input' })
  assert.deepEqual(await r.sessionsApi.switchTermMode(T, 'plan'), { ok: false, reason: 'no_input' })
  await r.sessionsApi.drawnForTyping(T)
  await sleep(300)
  assert.deepEqual(rec(dirs, T)!.sizes, [])
  assert.equal(r.holders.info(T)!.state!.phone, 0)
})

test('learned rule 1: with the registry saying waiting there is no redraw', async () => {
  const { T } = await job({ status: 'waiting' })
  assert.deepEqual(await r.sessionsApi.typeInto(T, 'hello'), { ok: false, reason: 'no_input' })
  await r.sessionsApi.drawnForTyping(T)
  await sleep(300)
  assert.deepEqual(rec(dirs, T)!.sizes, [])
})

test('drawnForTyping: a claude attach holder showing no box is redrawn; one showing a box is left alone', async () => {
  const { T } = await job()
  await r.sessionsApi.drawnForTyping(T)
  assert.deepEqual(rec(dirs, T)!.sizes, ['100x33', '100x34'])
  assert.ok(await screenWhere(r, T, t => t.includes('❯ ')))
  await r.sessionsApi.drawnForTyping(T)
  assert.deepEqual(rec(dirs, T)!.sizes, ['100x33', '100x34'])
})

test('a redraw of a small holder makes it one row taller and back', async () => {
  const s = sid()
  addSession(r, dirs, s, { pid: ++pidN })
  const T = await startReal(env, r, started, { args: ['attach', 'feedbeef'], sessionId: s, cols: 80, rows: 6, scn: { attach: 'needs-winch', screen: 'lines', lines: ['─'.repeat(80), '❯ ', '─'.repeat(80)] } })
  await r.sessionsApi.drawnForTyping(T)
  assert.deepEqual(rec(dirs, T)!.sizes, ['80x7', '80x6'])
})

// ---------------------------------------------------------------------------

test('job rule 1: no dialog is answered in a claude attach terminal that shows another session (typing, and its redraw, go to the holder as for any other: changes 1 and 2)', async () => {
  const { T, s } = await job({ name: 'Fix the parser', scn: { screen: 'menu', title: 'Something else entirely', menu: { title: 'Pick one', options: [{ label: 'One' }, { label: 'Two' }] } } })
  assert.ok(await until(() => r.holders.title(T) === 'Something else entirely'))
  assert.equal(r.sessionsApi.attachDrifted(T, s), true)
  const sent: any[] = []
  const realRequest = r.holders.request
  r.holders.request = (id: string, msg: any) => { sent.push(msg.t); return realRequest(id, msg) }
  try {
    // The holder itself refuses: a menu is on its screen. The redraw (change 2) finds no box, so the first answer stands.
    assert.deepEqual(await r.sessionsApi.typeInto(T, 'hello', true, 'd1'), { ok: false, reason: 'no_input' })
    assert.deepEqual(r.calls.forgetPaste.at(-1), [T, 'd1', 0])
    assert.equal((await r.sessionsApi.unqueue(T)).ok, false)
    assert.equal((await r.sessionsApi.switchTermMode(T, 'plan')).ok, false)
    await r.sessionsApi.drawnForTyping(T)
    const menu = r.host.readMenu((await r.holders.screen(T))!.split('\n'))!
    assert.ok(menu)
    assert.deepEqual(await r.sessionsApi.answerMenu(T, menu.ref, { selection: 1 }), { ok: false, reason: 'menu_gone' })
    assert.deepEqual(await r.sessionsApi.answerMenu(T, menu.ref, { backOut: true }), { ok: false, reason: 'menu_gone' })
  } finally {
    r.holders.request = realRequest
  }
  await sleep(200)
  assert.deepEqual(sent, ['paste', 'unqueue', 'mode'])
  assert.equal(rec(dirs, T)!.keys, '')
  // One redraw each for the paste, the unqueue, the mode and drawnForTyping (change 2), none of which found a box.
  assert.deepEqual(rec(dirs, T)!.sizes, Array(4).fill(['100x33', '100x34']).flat())
  assert.deepEqual(rec(dirs, T)!.picks, [])
  assert.equal(drewLogs().filter(l => l[1] === T).length, 0)
})

test('change 1: typing, a mode change, taking the queue out and drawnForTyping don\'t refuse a claude attach holder attachDrifted reads as drifted; answering a menu still does', async () => {
  // A job started without a name of its own: its registry name is its first prompt, its terminal is titled "Claude Code".
  const first = 'fix the flaky parser test'
  const { T, s } = await job({ name: first, scn: { screen: 'box', title: 'Claude Code', box: { mode: 'default' } } })
  assert.ok(await until(() => r.holders.title(T) === 'Claude Code'))
  assert.equal(r.sessionsApi.attachDrifted(T, s), true)
  // A prompt goes in.
  assert.deepEqual(await r.sessionsApi.typeInto(T, 'and the lexer too', false, 'u1'), { ok: true, queued: false })
  assert.ok(await until(() => rec(dirs, T)!.lines.includes('and the lexer too')))
  assert.deepEqual(r.calls.keepTyped.at(-1), [T, 'u1', 20000])
  // A command goes in.
  assert.deepEqual(await r.sessionsApi.typeInto(T, '/rename better', false), { ok: true, queued: false })
  assert.ok(await until(() => rec(dirs, T)!.lines.includes('/rename better')))
  // A mode change.
  assert.ok(await screenWhere(r, T, t => t.includes('manual mode on')))
  assert.deepEqual(await r.sessionsApi.switchTermMode(T, 'acceptEdits'), { ok: true, mode: 'acceptEdits' })
  assert.ok(rec(dirs, T)!.keys.includes('\x1b[Z'))
  // The queue taken back out.
  await show(env, r, T, { screen: 'box', title: 'Claude Code', box: { queue: 'queued words', above: ['● Something queued.'] } }, 'Something queued.')
  assert.deepEqual(await r.sessionsApi.unqueue(T), { ok: true })
  assert.ok(rec(dirs, T)!.keys.includes('\x1b[A'))
  // drawnForTyping reaches the holder (it reads its screen) and, with no box, redraws it (change 2).
  let looked = 0
  const realScreen = r.holders.screen
  r.holders.screen = (id: string) => { if (id === T) looked++; return realScreen(id) }
  try {
    await show(env, r, T, { screen: 'lines', title: 'Claude Code', lines: ['no box here'] }, 'no box here')
    looked = 0
    await r.sessionsApi.drawnForTyping(T)
    assert.ok(looked > 0)
  } finally {
    r.holders.screen = realScreen
  }
  await sleep(300)
  assert.deepEqual(rec(dirs, T)!.sizes, ['100x33', '100x34'])
  // A menu there is still never answered.
  await show(env, r, T, { screen: 'menu', title: 'Claude Code', menu: { title: 'Pick one', options: [{ label: 'One' }, { label: 'Two' }] } }, 'Pick one')
  const keys = rec(dirs, T)!.keys
  const menu = r.host.readMenu((await r.holders.screen(T))!.split('\n'))!
  assert.ok(menu)
  assert.deepEqual(await r.sessionsApi.answerMenu(T, menu.ref, { selection: 1 }), { ok: false, reason: 'menu_gone' })
  await sleep(200)
  assert.equal(rec(dirs, T)!.keys, keys)
  assert.deepEqual(rec(dirs, T)!.picks, [])
})

test('change 2: a claude attach holder of an unnamed job (titled "Claude Code", read as drifted), drawn for another size, takes a prompt after one redraw', async () => {
  // A job started without a name of its own: its registry name is its first prompt, its terminal is titled "Claude Code".
  const { T, s } = await job({ name: 'fix the flaky parser test', scn: { attach: 'needs-winch', screen: 'box', title: 'Claude Code' } })
  assert.ok(await until(() => r.holders.title(T) === 'Claude Code'))
  assert.equal(r.sessionsApi.attachDrifted(T, s), true)
  assert.ok(await screenWhere(r, T, t => t.includes('Line 78 of a long reply.')))
  const drew = drewLogs().length
  assert.deepEqual(await r.sessionsApi.typeInto(T, 'and the lexer too'), { ok: true, queued: false })
  assert.deepEqual(rec(dirs, T)!.sizes, ['100x33', '100x34'])
  assert.deepEqual(drewLogs().slice(drew), [['drew', T, 'for its own size, then typed again']])
  assert.ok(await until(() => rec(dirs, T)!.lines.includes('and the lexer too')))
  assert.equal(r.holders.info(T)!.state!.rows, 34)
})

test('attachDrifted: its table', async () => {
  // Unknown holder.
  assert.equal(r.sessionsApi.attachDrifted('nosuchhold', sid()), false)
  // Not claude attach (a plain terminal), whatever its title.
  const plain = await job({ plain: true, name: 'Named', scn: { screen: 'box', title: 'Jobs · claude agents' } })
  assert.ok(await until(() => r.holders.title(plain.T) === 'Jobs · claude agents'))
  assert.equal(r.sessionsApi.attachDrifted(plain.T, plain.s), false)
  // No title.
  const untitled = await job({ name: 'Named', scn: { screen: 'box' } })
  assert.equal(r.holders.title(untitled.T), '')
  assert.equal(r.sessionsApi.attachDrifted(untitled.T, untitled.s), false)
  // The agent list.
  const list = await job({ name: 'Named', scn: { screen: 'box', title: 'Background jobs ·   claude agents' } })
  assert.ok(await until(() => r.holders.title(list.T).endsWith('claude agents')))
  assert.equal(r.sessionsApi.attachDrifted(list.T, list.s), true)
  // Its own name; another name; no name known; a blank name.
  const own = await job({ name: '  Fix the parser ', scn: { screen: 'box', title: 'Fix the parser' } })
  assert.ok(await until(() => r.holders.title(own.T) === 'Fix the parser'))
  assert.equal(r.sessionsApi.attachDrifted(own.T, own.s), false)
  writeRegistry(dirs, own.pid, { sessionId: own.s, status: 'idle', name: 'Another job' })
  assert.equal(r.sessionsApi.attachDrifted(own.T, own.s), true)
  writeRegistry(dirs, own.pid, { sessionId: own.s, status: 'idle' })
  assert.equal(r.sessionsApi.attachDrifted(own.T, own.s), false)
  writeRegistry(dirs, own.pid, { sessionId: own.s, status: 'idle', name: '   ' })
  assert.equal(r.sessionsApi.attachDrifted(own.T, own.s), false)
  // Unnamed jobs are titled "Claude Code": with no name known, not drifted.
  await show(env, r, own.T, { screen: 'box', title: 'Claude Code' }, '❯')
  assert.ok(await until(() => r.holders.title(own.T) === 'Claude Code'))
  assert.equal(r.sessionsApi.attachDrifted(own.T, own.s), false)
})
