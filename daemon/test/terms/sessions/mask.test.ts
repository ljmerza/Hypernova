import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {
  setup, makeHost, addSession, startReal, show, rec, endAll, until, sid,
  type Started, type Rig,
} from './helpers.ts'

const env = await setup('mask')
const { dirs } = env
const started: Started[] = []
/** The stand-in masking rule: every run starting with SEKRET, and the letters and digits after it, becomes •••. */
const MASK = (t: string) => t.replace(/SEKRET[A-Za-z0-9]*/g, '•••')
const r: Rig = makeHost(env, { mask: MASK })
after(async () => {
  await endAll(r, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

const S = sid()
addSession(r, dirs, S, { pid: 960001, condition: 'busy' })
const T = await startReal(env, r, started, { sessionId: S, scn: { screen: 'box' } })
const sess = () => r.host.getSession(S)!
const look = () => r.sessionsApi.watchMenus()
const calls = (name: string) => (r.calls[name] ?? []).filter(c => c[0] === S)
const clone = <X>(x: X): X => JSON.parse(JSON.stringify(x))
const realReadMenu = r.host.readMenu

/** Every look reads [menu] (a fresh copy each time), whatever the screen shows. */
function reads(menu: any) {
  r.host.readMenu = () => (menu === null ? null : clone(menu))
}
/** Back to no menu on the session, condition busy, the real reader. */
async function reset() {
  reads(null)
  await look()
  r.host.readMenu = realReadMenu
  r.upsert(S, { condition: 'busy', busyWith: null, dialog: null })
}

/** A menu as the host's readMenu gives it, in the wire's names (change 7). */
const BASE = { caret: 0, beyondShown: false, backOut: true, alternate: null, permission: null, pages: null, submit: null }

test('change 5: a plain menu goes on the session masked; ref, caret, selected, pages.repliedTo and alternate.field as read', async () => {
  const read = {
    ...BASE,
    ref: 'plain-SEKRETid1',
    heading: 'Pick SEKRETt1 now',
    mainText: ['plain line', 'key SEKRETb1 here'],
    alternatives: [
      { caption: 'Use SEKRETo1', subline: 'with SEKRETd1', selected: false },
      { caption: 'Other', subline: null, selected: true },
    ],
    caret: 1,
    alternate: { submitKey: 'select', field: 's', caption: 'save SEKRETa1 for later' },
    pages: { captions: ['Step SEKRETs1', 'Two'], repliedTo: [true, false] },
  }
  reads(read)
  await look()
  await look()
  const m = sess().dialog as any
  assert.ok(m, 'on the session')
  assert.equal(typeof m.appearTime, 'number')
  assert.deepEqual(m, {
    ...BASE,
    ref: 'plain-SEKRETid1',
    heading: 'Pick ••• now',
    mainText: ['plain line', 'key ••• here'],
    alternatives: [
      { caption: 'Use •••', subline: 'with •••', selected: false },
      { caption: 'Other', subline: null, selected: true },
    ],
    caret: 1,
    alternate: { submitKey: 'select', field: 's', caption: 'save ••• for later' },
    pages: { captions: ['Step •••', 'Two'], repliedTo: [true, false] },
    appearTime: m.appearTime,
  })
  await reset()
})

test('change 5: a permission dialog: everything but its command masked; noteDialogOnScreen uses the command as read', async () => {
  const command = 'curl -H "Authorization: SEKRETc2" https://x\nsecond SEKRETline'
  const why = { text: 'because SEKRETw2', rule: 'Bash(curl SEKRETr2:*)', source: 'local', n: 3 }
  const read = {
    ...BASE,
    ref: 'perm-2',
    heading: 'Bash SEKRETt2',
    mainText: ['Run SEKRETb2', 'plain'],
    alternatives: [{ caption: 'Yes', subline: null, selected: true }, { caption: 'No', subline: null, selected: false }],
    permission: { function: 'Bash SEKRETtool', invocation: command, inquiry: 'Do you want SEKRETq2?', because: why },
  }
  const nd = calls('noteDialogOnScreen').length
  const nw = calls('whyOfCommand').length
  reads(read)
  await look()
  await look()
  const s = sess()
  const m = s.dialog as any
  assert.deepEqual(m.permission, {
    function: 'Bash •••',
    invocation: command,
    inquiry: 'Do you want •••?',
    because: { text: 'because •••', rule: 'Bash(curl •••:*)', source: 'local', n: 3 },
  })
  assert.equal(m.heading, 'Bash •••')
  assert.deepEqual(m.mainText, ['Run •••', 'plain'])
  assert.equal(m.ref, 'perm-2')
  assert.deepEqual(calls('noteDialogOnScreen').slice(nd), [[S, { command }], [S, { command }]])
  assert.equal(calls('whyOfCommand').length, nw, 'it had a why of its own')
  assert.equal(s.condition, 'your_turn')
  assert.equal(s.busyWith, 'Bash •••: curl -H "Authorization: •••" https://x')
  await reset()

  // No command: its activity is the masked question.
  reads({
    ...read,
    ref: 'perm-2b',
    heading: 'Fetch SEKRETt3',
    permission: { function: 'WebFetch', invocation: null, inquiry: 'Allow SEKRETq3 to be fetched?', because: null },
  })
  await look()
  await look()
  assert.equal(sess().condition, 'your_turn')
  assert.equal(sess().busyWith, 'Allow ••• to be fetched?')
  assert.equal((sess().dialog as any).permission.invocation, null)
  assert.equal((sess().dialog as any).permission.because, null)
  await reset()
})

test('change 5: whyOfCommand gets the command as read; its answer goes on the session masked', async () => {
  const command = 'export TOKEN=SEKRETx3 && ./run'
  const was = r.cfg.why
  r.cfg.why = () => ({ text: 'allowed by SEKRETw3', rule: 'Bash(./run:*)' })
  const nw = calls('whyOfCommand').length
  try {
    reads({
      ...BASE,
      ref: 'perm-3',
      heading: 'Bash command',
      mainText: [],
      alternatives: [{ caption: 'Yes', subline: null, selected: true }, { caption: 'No', subline: null, selected: false }],
      permission: { function: 'Bash', invocation: command, inquiry: 'Do you want to proceed?', because: null },
    })
    await look()
    await look()
    await look()
    assert.deepEqual(calls('whyOfCommand').slice(nw), [[S, command]], 'once per showing, with the command as read')
    const p = (sess().dialog as any).permission
    assert.deepEqual(p.because, { text: 'allowed by •••', rule: 'Bash(./run:*)' })
    assert.equal(p.invocation, command)
  } finally {
    r.cfg.why = was
  }
  await reset()
})

test('change 5: a menu with the marker that holds still is put on the session once, not on every look', async () => {
  const n = (r.calls.upsert ?? []).length
  reads({
    ...BASE,
    ref: 'still-5',
    heading: 'Pick SEKRETt5',
    mainText: ['line SEKRETb5'],
    alternatives: [{ caption: 'One SEKRETo5', subline: 'd SEKRETd5', selected: true }, { caption: 'Two', subline: null, selected: false }],
  })
  await look() // first sight
  await look() // goes on
  await look(); await look(); await look()
  const menus = (r.calls.upsert ?? []).slice(n).filter(u => u[0] === S && 'dialog' in (u[1] as any))
  assert.equal(menus.length, 1)
  const m = (menus[0][1] as any).dialog
  assert.equal(m.heading, 'Pick •••')
  assert.deepEqual(m.mainText, ['line •••'])
  assert.deepEqual(m.alternatives[0], { caption: 'One •••', subline: 'd •••', selected: true })
  await reset()
})

test('change 5: a menu with no marker goes on the session as read, plus appearTime', async () => {
  const read = {
    ...BASE,
    ref: 'clean-6',
    heading: 'Switch model?',
    mainText: ['Your next response will be slower'],
    alternatives: [{ caption: 'Yes', subline: 'use Opus', selected: false }, { caption: 'No', subline: null, selected: true }],
    caret: 1,
    alternate: { submitKey: 'select', field: 's', caption: 'save' },
    pages: { captions: ['One', 'Two'], repliedTo: [false, false] },
  }
  reads(read)
  await look()
  await look()
  const m = sess().dialog as any
  assert.deepEqual(m, { ...read, appearTime: m.appearTime })
  assert.equal(typeof m.appearTime, 'number')
  await reset()
})

test('change 5: a checklist ticked through answerMenu goes back on the session masked, keeping its appearTime', async () => {
  const CL = { screen: 'checklist', checklist: { title: '3 new MCP servers found in this project', rows: [{ label: 'alpha', checked: true }, { label: 'key SEKRETrow4', checked: true }, { label: 'charlie' }] } }
  await show(env, r, T, CL, 'Enable selected')
  await look()
  await look()
  const menu = sess().dialog as any
  assert.ok(menu, 'on the session')
  assert.equal(menu.submit, 3)
  const shownAt = menu.appearTime
  const keys0 = rec(dirs, T)!.keys.length
  const n = (r.calls.upsert ?? []).length
  assert.deepEqual(await r.sessionsApi.answerMenu(T, menu.ref, { selection: 1 }), { ok: true })
  assert.ok(await until(() => rec(dirs, T)!.keys.slice(keys0) === '\x1b[B\r', 2000))
  // The menu answerMenu put back (no look in between).
  const back = (r.calls.upsert ?? []).slice(n).filter(u => u[0] === S && 'dialog' in (u[1] as any))
  assert.equal(back.length, 1)
  const m = (back[0][1] as any).dialog
  assert.equal(m.ref, menu.ref)
  assert.equal(m.appearTime, shownAt)
  assert.equal(m.alternatives[1].caption, 'key •••')
  assert.equal(m.alternatives[1].ticked, false)
  assert.equal(JSON.stringify(sess().dialog).includes('SEKRET'), false)
  await show(env, r, T, { screen: 'box' }, 'manual mode on')
  await reset()
})

test('change 6: a Bash permission dialog: its busyWith is masked, its dialog.permission.invocation still whole', async () => {
  const command = 'curl -H "Authorization: SEKRETc6" https://x\nmore'
  reads({
    ...BASE,
    ref: 'perm-6',
    heading: 'Bash command',
    mainText: [],
    alternatives: [{ caption: 'Yes', subline: null, selected: true }, { caption: 'No', subline: null, selected: false }],
    permission: { function: 'Bash', invocation: command, inquiry: 'Do you want to proceed?', because: 'allowed' },
  })
  await look()
  await look()
  const s = sess()
  assert.equal(s.condition, 'your_turn')
  assert.equal(s.busyWith, 'Bash command: curl -H "Authorization: •••" https://x')
  assert.equal((s.dialog as any).permission.invocation, command)
  await reset()
})
