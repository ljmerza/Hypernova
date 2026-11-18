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
addSession(r, dirs, S, { pid: 960001, state: 'working' })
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
/** Back to no menu on the session, state working, the real reader. */
async function reset() {
  reads(null)
  await look()
  r.host.readMenu = realReadMenu
  r.upsert(S, { state: 'working', activity: null, menu: null })
}

const BASE = { cursor: 0, more: false, cancel: true, alt: null, permission: null, steps: null, submit: null }

test('change 5: a plain menu goes on the session masked; id, cursor, current, steps.answered and alt.key as read', async () => {
  const read = {
    ...BASE,
    id: 'plain-SEKRETid1',
    title: 'Pick SEKRETt1 now',
    body: ['plain line', 'key SEKRETb1 here'],
    options: [
      { label: 'Use SEKRETo1', detail: 'with SEKRETd1', current: false },
      { label: 'Other', detail: null, current: true },
    ],
    cursor: 1,
    alt: { enter: 'select', key: 's', label: 'save SEKRETa1 for later' },
    steps: { labels: ['Step SEKRETs1', 'Two'], answered: [true, false] },
  }
  reads(read)
  await look()
  await look()
  const m = sess().menu as any
  assert.ok(m, 'on the session')
  assert.equal(typeof m.shownAt, 'number')
  assert.deepEqual(m, {
    ...BASE,
    id: 'plain-SEKRETid1',
    title: 'Pick ••• now',
    body: ['plain line', 'key ••• here'],
    options: [
      { label: 'Use •••', detail: 'with •••', current: false },
      { label: 'Other', detail: null, current: true },
    ],
    cursor: 1,
    alt: { enter: 'select', key: 's', label: 'save ••• for later' },
    steps: { labels: ['Step •••', 'Two'], answered: [true, false] },
    shownAt: m.shownAt,
  })
  await reset()
})

test('change 5: a permission dialog: everything but its command masked; noteDialogOnScreen uses the command as read', async () => {
  const command = 'curl -H "Authorization: SEKRETc2" https://x\nsecond SEKRETline'
  const why = { text: 'because SEKRETw2', rule: 'Bash(curl SEKRETr2:*)', source: 'local', n: 3 }
  const read = {
    ...BASE,
    id: 'perm-2',
    title: 'Bash SEKRETt2',
    body: ['Run SEKRETb2', 'plain'],
    options: [{ label: 'Yes', detail: null, current: true }, { label: 'No', detail: null, current: false }],
    permission: { tool: 'Bash SEKRETtool', command, question: 'Do you want SEKRETq2?', why },
  }
  const nd = calls('noteDialogOnScreen').length
  const nw = calls('whyOfCommand').length
  reads(read)
  await look()
  await look()
  const s = sess()
  const m = s.menu as any
  assert.deepEqual(m.permission, {
    tool: 'Bash •••',
    command,
    question: 'Do you want •••?',
    why: { text: 'because •••', rule: 'Bash(curl •••:*)', source: 'local', n: 3 },
  })
  assert.equal(m.title, 'Bash •••')
  assert.deepEqual(m.body, ['Run •••', 'plain'])
  assert.equal(m.id, 'perm-2')
  assert.deepEqual(calls('noteDialogOnScreen').slice(nd), [[S, { command }], [S, { command }]])
  assert.equal(calls('whyOfCommand').length, nw, 'it had a why of its own')
  assert.equal(s.state, 'needs_you')
  assert.equal(s.activity, 'Bash •••: curl -H "Authorization: •••" https://x')
  await reset()

  // No command: its activity is the masked question.
  reads({
    ...read,
    id: 'perm-2b',
    title: 'Fetch SEKRETt3',
    permission: { tool: 'WebFetch', command: null, question: 'Allow SEKRETq3 to be fetched?', why: null },
  })
  await look()
  await look()
  assert.equal(sess().state, 'needs_you')
  assert.equal(sess().activity, 'Allow ••• to be fetched?')
  assert.equal((sess().menu as any).permission.command, null)
  assert.equal((sess().menu as any).permission.why, null)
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
      id: 'perm-3',
      title: 'Bash command',
      body: [],
      options: [{ label: 'Yes', detail: null, current: true }, { label: 'No', detail: null, current: false }],
      permission: { tool: 'Bash', command, question: 'Do you want to proceed?', why: null },
    })
    await look()
    await look()
    await look()
    assert.deepEqual(calls('whyOfCommand').slice(nw), [[S, command]], 'once per showing, with the command as read')
    const p = (sess().menu as any).permission
    assert.deepEqual(p.why, { text: 'allowed by •••', rule: 'Bash(./run:*)' })
    assert.equal(p.command, command)
  } finally {
    r.cfg.why = was
  }
  await reset()
})

test('change 5: a menu with the marker that holds still is put on the session once, not on every look', async () => {
  const n = (r.calls.upsert ?? []).length
  reads({
    ...BASE,
    id: 'still-5',
    title: 'Pick SEKRETt5',
    body: ['line SEKRETb5'],
    options: [{ label: 'One SEKRETo5', detail: 'd SEKRETd5', current: true }, { label: 'Two', detail: null, current: false }],
  })
  await look() // first sight
  await look() // goes on
  await look(); await look(); await look()
  const menus = (r.calls.upsert ?? []).slice(n).filter(u => u[0] === S && 'menu' in (u[1] as any))
  assert.equal(menus.length, 1)
  const m = (menus[0][1] as any).menu
  assert.equal(m.title, 'Pick •••')
  assert.deepEqual(m.body, ['line •••'])
  assert.deepEqual(m.options[0], { label: 'One •••', detail: 'd •••', current: true })
  await reset()
})

test('change 5: a menu with no marker goes on the session as read, plus shownAt', async () => {
  const read = {
    ...BASE,
    id: 'clean-6',
    title: 'Switch model?',
    body: ['Your next response will be slower'],
    options: [{ label: 'Yes', detail: 'use Opus', current: false }, { label: 'No', detail: null, current: true }],
    cursor: 1,
    alt: { enter: 'select', key: 's', label: 'save' },
    steps: { labels: ['One', 'Two'], answered: [false, false] },
  }
  reads(read)
  await look()
  await look()
  const m = sess().menu as any
  assert.deepEqual(m, { ...read, shownAt: m.shownAt })
  assert.equal(typeof m.shownAt, 'number')
  await reset()
})

test('change 5: a checklist ticked through answerMenu goes back on the session masked, keeping its shownAt', async () => {
  const CL = { screen: 'checklist', checklist: { title: '3 new MCP servers found in this project', rows: [{ label: 'alpha', checked: true }, { label: 'key SEKRETrow4', checked: true }, { label: 'charlie' }] } }
  await show(env, r, T, CL, 'Enable selected')
  await look()
  await look()
  const menu = sess().menu as any
  assert.ok(menu, 'on the session')
  assert.equal(menu.submit, 3)
  const shownAt = menu.shownAt
  const keys0 = rec(dirs, T)!.keys.length
  const n = (r.calls.upsert ?? []).length
  assert.deepEqual(await r.sessionsApi.answerMenu(T, menu.id, { choice: 1 }), { ok: true })
  assert.ok(await until(() => rec(dirs, T)!.keys.slice(keys0) === '\x1b[B\r', 2000))
  // The menu answerMenu put back (no look in between).
  const back = (r.calls.upsert ?? []).slice(n).filter(u => u[0] === S && 'menu' in (u[1] as any))
  assert.equal(back.length, 1)
  const m = (back[0][1] as any).menu
  assert.equal(m.id, menu.id)
  assert.equal(m.shownAt, shownAt)
  assert.equal(m.options[1].label, 'key •••')
  assert.equal(m.options[1].checked, false)
  assert.equal(JSON.stringify(sess().menu).includes('SEKRET'), false)
  await show(env, r, T, { screen: 'box' }, 'manual mode on')
  await reset()
})

test('change 6: a Bash permission dialog: its activity is masked, its menu.permission.command still whole', async () => {
  const command = 'curl -H "Authorization: SEKRETc6" https://x\nmore'
  reads({
    ...BASE,
    id: 'perm-6',
    title: 'Bash command',
    body: [],
    options: [{ label: 'Yes', detail: null, current: true }, { label: 'No', detail: null, current: false }],
    permission: { tool: 'Bash', command, question: 'Do you want to proceed?', why: 'allowed' },
  })
  await look()
  await look()
  const s = sess()
  assert.equal(s.state, 'needs_you')
  assert.equal(s.activity, 'Bash command: curl -H "Authorization: •••" https://x')
  assert.equal((s.menu as any).permission.command, command)
  await reset()
})
