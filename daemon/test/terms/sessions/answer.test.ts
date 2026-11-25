import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {
  setup, makeHost, addSession, startReal, show, rec, endAll, until, sid, sleep,
  type Started, type Rig,
} from './helpers.ts'

const env = await setup('answer')
const { dirs } = env
const started: Started[] = []
const r: Rig = makeHost(env)
after(async () => {
  await endAll(r, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

const S = sid()
addSession(r, dirs, S, { pid: 940001 })
const T = await startReal(env, r, started, { sessionId: S, scn: { screen: 'box' } })
const sess = () => r.host.getSession(S)!
const api = r.sessionsApi

/** Shows [scn], lets two looks put its menu on the session, and starts a fresh key record. */
async function onScreen(scn: Record<string, unknown>, needle: string) {
  await show(env, r, T, { screen: 'box', n: Math.random() }, (t: string) => t.includes('manual mode on') && !t.includes(needle))
  await show(env, r, T, scn, needle)
  await api.watchMenus()
  await api.watchMenus()
  const m = sess().dialog
  assert.ok(m, 'the menu is on the session')
  return { menu: m!, keys0: rec(dirs, T)!.keys.length, picks0: rec(dirs, T)!.picks.length }
}
async function settled(f: () => string, want: string) {
  await until(() => f() === want, 2000)
  await sleep(60)
  assert.equal(f(), want)
}
async function settledDeep(f: () => unknown, want: unknown, msg?: string) {
  await until(() => JSON.stringify(f()) === JSON.stringify(want), 2000)
  assert.deepEqual(f(), want, msg ?? 'settled')
}
const keysSince = (n: number) => rec(dirs, T)!.keys.slice(n)
const picksSince = (n: number) => rec(dirs, T)!.picks.slice(n)
const opts = (...labels: string[]) => labels.map(label => ({ label }))
const MENU = (cursor = 0, footer?: string) => ({ screen: 'menu', menu: { title: 'Pick a color', options: opts('Red', 'Green', 'Blue', 'Black'), cursor, ...(footer ? { footer } : {}) } })

test('selection: one arrow per row down, then Enter; the menu goes off the session until the next look', async () => {
  const { menu, keys0, picks0 } = await onScreen(MENU(0), 'Pick a color')
  assert.deepEqual(await api.answerMenu(T, menu.ref, { selection: 2 }), { ok: true })
  await settled(() => keysSince(keys0), '\x1b[B\x1b[B\r')
  await settledDeep(() => picksSince(picks0), ['pick 2'])
  assert.equal(sess().dialog, null)
})

test('selection: up from below; already on it: just Enter', async () => {
  let o = await onScreen({ ...MENU(3), n: 1 }, 'Pick a color')
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { selection: 0 }), { ok: true })
  await settled(() => keysSince(o.keys0), '\x1b[A\x1b[A\x1b[A\r')
  await settledDeep(() => picksSince(o.picks0), ['pick 0'])
  o = await onScreen({ ...MENU(1), n: 2 }, 'Pick a color')
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { selection: 1 }), { ok: true })
  await settled(() => keysSince(o.keys0), '\r')
})

test('alternate: the footer\'s key instead of Enter; asked on a menu with no alternate: Enter', async () => {
  let o = await onScreen(MENU(0, 'Enter to select · s to save for this session · Esc to cancel'), 'save for this session')
  assert.deepEqual(o.menu.alternate, { submitKey: 'select', field: 's', caption: 'save for this session' })
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { selection: 1, alternate: true }), { ok: true })
  await settled(() => keysSince(o.keys0), '\x1b[Bs')
  await settledDeep(() => picksSince(o.picks0), ['key s'])
  o = await onScreen({ ...MENU(0), n: 3 }, 'Pick a color')
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { selection: 0, alternate: true }), { ok: true })
  await settled(() => keysSince(o.keys0), '\r')
})

test('backOut: Esc', async () => {
  const { menu, keys0, picks0 } = await onScreen({ ...MENU(2), n: 4 }, 'Pick a color')
  assert.deepEqual(await api.answerMenu(T, menu.ref, { backOut: true }), { ok: true })
  await settled(() => keysSince(keys0), '\x1b')
  await settledDeep(() => picksSince(picks0), ['esc'])
  assert.equal(sess().dialog, null)
})

test('a list that scrolls: the option is found again by its label in each new reading', async () => {
  const many = { screen: 'menu', menu: { title: 'Pick a file', options: opts('One', 'Two', 'Three', 'Four', 'Five', 'Six', 'Seven', 'Eight'), visible: 3, center: true } }
  const { menu, keys0, picks0 } = await onScreen(many, 'Pick a file')
  assert.equal(menu.beyondShown, true)
  assert.deepEqual(menu.alternatives.map((o: any) => o.caption), ['One', 'Two', 'Three'])
  assert.deepEqual(await api.answerMenu(T, menu.ref, { selection: 2 }), { ok: true })
  await settled(() => keysSince(keys0), '\x1b[B\x1b[B\r')
  await settledDeep(() => picksSince(picks0), ['pick 2'], 'Three, the third of all')
})

test('menu_gone and menu_moved with nothing pressed', async () => {
  const { menu, keys0 } = await onScreen({ ...MENU(0), n: 5 }, 'Pick a color')
  assert.deepEqual(await api.answerMenu(T, 'another-id', { selection: 1 }), { ok: false, reason: 'menu_gone' })
  assert.deepEqual(await api.answerMenu(T, menu.ref, { selection: 9 }), { ok: false, reason: 'menu_moved' })
  assert.deepEqual(await api.answerMenu(T, menu.ref, { selection: -1 }), { ok: false, reason: 'menu_moved' })
  assert.deepEqual(await api.answerMenu(T, menu.ref, { move: 1 }), { ok: false, reason: 'menu_moved' }, 'no steps on it')
  assert.deepEqual(await api.answerMenu(T, menu.ref, { step: 0 }), { ok: false, reason: 'menu_moved' })
  await settled(() => keysSince(keys0), '')
  assert.ok(sess().dialog, 'still on the session')
  await show(env, r, T, { screen: 'box' }, 'manual mode on')
  assert.deepEqual(await api.answerMenu(T, menu.ref, { selection: 1 }), { ok: false, reason: 'menu_gone' })
  assert.deepEqual(await api.answerMenu(T, menu.ref, { backOut: true }), { ok: false, reason: 'menu_gone' })
  await settled(() => keysSince(keys0), '')
})

test('a checklist: a row\'s tick is read back and the menu kept on the session with the same appearTime; its submit item submits', async () => {
  const CL = { screen: 'checklist', checklist: { title: '3 new MCP servers found in this project', rows: [{ label: 'alpha', checked: true }, { label: 'bravo', checked: true }, { label: 'charlie' }] } }
  const { menu, keys0, picks0 } = await onScreen(CL, 'Enable selected')
  assert.equal(menu.submit, 3)
  const shownAt = menu.appearTime
  assert.deepEqual(await api.answerMenu(T, menu.ref, { selection: 1 }), { ok: true })
  await settled(() => keysSince(keys0), '\x1b[B\r')
  const now = sess().dialog!
  assert.ok(now, 'kept on the session')
  assert.equal(now.ref, menu.ref)
  assert.equal(now.appearTime, shownAt)
  assert.equal(now.alternatives[1].ticked, false)
  assert.equal(now.caret, 1)
  // The next look takes it as it is (remembered as the last look).
  await api.watchMenus()
  assert.equal(sess().dialog!.appearTime, shownAt)
  // Submit.
  assert.deepEqual(await api.answerMenu(T, menu.ref, { selection: 3 }), { ok: true })
  await settledDeep(() => picksSince(picks0), ['submit'])
  assert.equal(sess().dialog, null)
})

test('a question form: move and step, and the "Type something" ↑ first', async () => {
  const FORM = (cursor: number) => ({ screen: 'form', form: { tabs: ['Versioning', 'First version'], question: 'Which scheme?', options: ['Semver', 'CalVer', 'Type something.'], cursor } })
  let o = await onScreen(FORM(0), 'Which scheme?')
  assert.deepEqual(o.menu.pages!.captions, ['Versioning', 'First version'])
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { move: 1 }), { ok: true })
  await settled(() => keysSince(o.keys0), '\x1b[C')
  assert.equal(sess().dialog, null)

  o = await onScreen({ ...FORM(0), n: 1 }, 'Which scheme?')
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { step: 2 }), { ok: true })
  await settled(() => keysSince(o.keys0), '\x1b[D\x1b[D\x1b[C\x1b[C')

  o = await onScreen({ ...FORM(2), n: 2 }, 'Which scheme?')
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { move: -1 }), { ok: true })
  await settled(() => keysSince(o.keys0), '\x1b[A\x1b[D')

  o = await onScreen({ ...FORM(2), n: 3 }, 'Which scheme?')
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { step: 0 }), { ok: true })
  await settled(() => keysSince(o.keys0), '\x1b[A\x1b[D\x1b[D')

  o = await onScreen({ ...FORM(0), n: 4 }, 'Which scheme?')
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { step: 3 }), { ok: false, reason: 'menu_moved' })
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { step: -1 }), { ok: false, reason: 'menu_moved' })
  await settled(() => keysSince(o.keys0), '')
  // Answered by choice like any other menu.
  assert.deepEqual(await api.answerMenu(T, o.menu.ref, { selection: 1 }), { ok: true })
  await settled(() => keysSince(o.keys0), '\x1b[B\r')
})

test('arrows are 35 ms apart', async () => {
  const { menu } = await onScreen({ ...MENU(0), n: 6 }, 'Pick a color')
  const t0 = Date.now()
  await api.answerMenu(T, menu.ref, { selection: 3 })
  assert.ok(Date.now() - t0 >= 3 * 35 + 150)
  await sleep(50)
  assert.ok(await until(() => rec(dirs, T)!.picks.at(-1) === 'pick 3'))
})
