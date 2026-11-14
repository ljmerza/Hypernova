import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {
  setup, makeHost, addSession, startReal, show, endAll, until, sid, writeRegistry, dataScreen, sleep,
  type Started, type Rig,
} from './helpers.ts'

const env = await setup('watch')
const { dirs } = env
const started: Started[] = []
const r: Rig = makeHost(env)
after(async () => {
  await endAll(r, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

const S = sid()
addSession(r, dirs, S, { pid: 930001, state: 'idle' })
const T = await startReal(env, r, started, { sessionId: S, scn: { screen: 'box' } })
const sess = () => r.host.getSession(S)!
const look = () => r.sessionsApi.watchMenus()
const calls = (name: string) => (r.calls[name] ?? []).filter(c => c[0] === S)
const since = (name: string, n: number) => calls(name).slice(n)

const PICK = { screen: 'menu', menu: { title: 'Switch model?', body: ['Your next response will be slower'], options: [{ label: 'Yes, switch to Opus' }, { label: 'No, go back' }] } }
const BASH = (command: string, title = 'Bash command') => ({
  screen: 'menu', menu: { title, body: ['Run the checks'], command, options: [{ label: 'Yes' }, { label: 'No' }], footer: 'Esc to cancel · Tab to amend' },
})
const CHECKLIST = { screen: 'checklist', checklist: { title: '3 new MCP servers found in this project', rows: [{ label: 'alpha', checked: true }, { label: 'bravo', checked: true }, { label: 'charlie' }] } }

async function backToBox() {
  await show(env, r, T, { screen: 'box' }, (t: string) => t.includes('manual mode on'))
  await look()
  await look()
  r.upsert(S, { state: 'idle', menu: null, activity: null })
}

test('a menu goes on the session only on its second look; shownAt kept while it stays, new when it comes back', async () => {
  await show(env, r, T, PICK, 'Switch model?')
  await look()
  assert.equal(sess().menu, null)
  await look()
  const m = sess().menu!
  assert.equal(m.title, 'Switch model?')
  assert.equal(typeof m.shownAt, 'number')
  assert.equal(m.submit, null)
  await sleep(20)
  await look()
  assert.equal(sess().menu!.shownAt, m.shownAt)
  assert.equal(sess().menu!.id, m.id)
  // Goes and comes back with the same words: a new showing.
  await show(env, r, T, { screen: 'box' }, 'manual mode on')
  await look()
  assert.equal(sess().menu, null)
  await show(env, r, T, { ...PICK, n2: 1 }, 'Switch model?')
  await look()
  await sleep(5)
  await look()
  assert.equal(sess().menu!.id, m.id)
  assert.ok(sess().menu!.shownAt! > m.shownAt!)
  await backToBox()
})

test('a menu that is the session\'s already goes on at once, keeping its shownAt', async () => {
  await show(env, r, T, PICK, 'Switch model?')
  const read = r.host.readMenu((await r.holders.screen(T))!.split('\n'))!
  r.upsert(S, { menu: { ...read, shownAt: 12345 } })
  // A fresh module (the server restarted): no last look of its own.
  const fresh = env.mod.openSessions(r.host as any)
  await fresh.watchMenus()
  assert.equal(sess().menu!.id, read.id)
  assert.equal(sess().menu!.shownAt, 12345)
  await backToBox()
})

test('an open approval hides the menu; noteTermDialog says a dialog was read, and no card', async () => {
  r.cfg.approvals.set(S, 1)
  try {
    await show(env, r, T, BASH('python check.py'), 'Do you want to proceed?')
    const nt = calls('noteTermDialog').length
    await look()
    await look()
    assert.equal(sess().menu, null)
    assert.notEqual(sess().state, 'needs_you')
    assert.deepEqual(since('noteTermDialog', nt), [[S, true, false], [S, true, false]])
  } finally {
    r.cfg.approvals.delete(S)
  }
  await backToBox()
})

test('learned rule 2: a permission dialog makes needs_you with its activity; noteDialogOnScreen every look; whyOfCommand only for Bash, once per showing', async () => {
  const nd = calls('noteDialogOnScreen').length
  const nt = calls('noteTermDialog').length
  const nw = calls('whyOfCommand').length
  r.upsert(S, { state: 'working' })
  await show(env, r, T, BASH('python check.py --all\nsecond line'), 'Do you want to proceed?')
  await look()
  assert.equal(sess().menu, null)
  assert.equal(sess().state, 'working')
  await look()
  const s = sess()
  assert.equal(s.state, 'needs_you')
  assert.equal(s.activity, 'Bash command: python check.py --all')
  assert.equal(typeof s.lastActivityAt, 'number')
  assert.equal(s.menu!.permission!.why, 'why of python check.py --all\nsecond line')
  await look()
  assert.deepEqual(since('whyOfCommand', nw), [[S, 'python check.py --all\nsecond line']])
  assert.deepEqual(since('noteDialogOnScreen', nd), [
    [S, { command: 'python check.py --all\nsecond line' }], [S, { command: 'python check.py --all\nsecond line' }], [S, { command: 'python check.py --all\nsecond line' }],
  ])
  assert.deepEqual(since('noteTermDialog', nt), [[S, true, false], [S, true, true], [S, true, true]])

  // Learned rule 5: answered in the terminal, the dialog goes: working again, activity null.
  await show(env, r, T, { screen: 'box' }, 'manual mode on')
  await look()
  assert.equal(sess().menu, null)
  assert.equal(sess().state, 'working')
  assert.equal(sess().activity, null)
  assert.deepEqual(calls('noteDialogOnScreen').at(-1), [S, null])
  assert.deepEqual(calls('noteTermDialog').at(-1), [S, false, false])
  await backToBox()
})

test('a dialog that is not Bash gets no why from the server; a long activity is cut to 120', async () => {
  const nw = calls('whyOfCommand').length
  const long = 'x'.repeat(90)
  const title = 'Fetch from a far away place over a slow link'
  await show(env, r, T, BASH(long, title), 'Do you want to proceed?')
  await look()
  await look()
  assert.equal(sess().state, 'needs_you')
  assert.equal(sess().menu!.permission!.why, null)
  assert.equal(calls('whyOfCommand').length, nw)
  const a = sess().activity as string
  assert.equal(a.length, 120)
  assert.equal(a, (title + ': ' + long).slice(0, 119) + '…')
  await backToBox()
})

test('learned rule 5: stale "Waiting for you": the dialog going keeps needs_you while an approval is open', async () => {
  await show(env, r, T, BASH('make deploy'), 'Do you want to proceed?')
  await look()
  await look()
  assert.equal(sess().state, 'needs_you')
  r.cfg.approvals.set(S, 1)
  try {
    await show(env, r, T, { screen: 'box' }, 'manual mode on')
    await look()
    assert.equal(sess().menu, null)
    assert.equal(sess().state, 'needs_you')
  } finally {
    r.cfg.approvals.delete(S)
  }
  await backToBox()
})

test('tokens are noted only while working', async () => {
  await show(env, r, T, { screen: 'box', box: { busy: true } }, 'Moonwalking')
  const n = calls('noteScreenTokens').length
  await look()
  assert.equal(calls('noteScreenTokens').length, n)
  r.upsert(S, { state: 'working' })
  await look()
  assert.deepEqual(since('noteScreenTokens', n), [[S, 2900, 496]])
  await backToBox()
})

test('sign-in on and off', async () => {
  await show(env, r, T, { screen: 'lines', lines: dataScreen('login-method.txt').slice(-34) }, 'Select login method')
  await look()
  assert.equal(sess().loginScreen, true)
  const n = (r.calls.upsert ?? []).length
  await look()
  assert.equal((r.calls.upsert ?? []).slice(n).filter(u => u[0] === S && 'loginScreen' in (u[1] as any)).length, 0, 'set only when it differs')
  await show(env, r, T, { screen: 'box' }, 'manual mode on')
  await look()
  assert.equal(sess().loginScreen, false)
  await backToBox()
})

test('trial ended only on the subscription', async () => {
  const TRIAL = { screen: 'menu', menu: { title: 'Your trial has ended', options: [{ label: 'Upgrade' }, { label: 'Not now' }] } }
  await show(env, r, T, TRIAL, 'trial has ended')
  await look()
  assert.equal(calls('noteTrialEnded').length, 0)
  const nt = (r.calls.noteTrialEnded ?? []).length
  r.upsert(S, { providerId: 'subscription' })
  await look()
  const got = (r.calls.noteTrialEnded ?? []).slice(nt)
  assert.equal(got.length, 1)
  assert.equal(got[0][1], S)
  assert.equal(typeof got[0][0], 'number')
  r.upsert(S, { providerId: 'anthropic' })
  await backToBox()
})

test('menusQuiet: nothing at all for that terminal', async () => {
  await show(env, r, T, PICK, 'Switch model?')
  r.sessionsApi.menusQuiet.add(T)
  const nd = calls('noteDialogOnScreen').length
  try {
    await look()
    await look()
    assert.equal(sess().menu, null)
    assert.equal(calls('noteDialogOnScreen').length, nd)
  } finally {
    r.sessionsApi.menusQuiet.delete(T)
  }
  await backToBox()
})

test('Codex, ended and terminal-less sessions are cleared', async () => {
  const fake = { id: 'm1', title: 't', body: [], options: [], cursor: 0, more: false, cancel: false, alt: null, permission: null, steps: null, submit: null }
  const a = sid(), b = sid(), c = sid()
  addSession(r, dirs, a, { menu: fake, loginScreen: true })
  addSession(r, dirs, b, { menu: fake, state: 'ended', term: { id: T, mac: 0, phone: 0 } })
  addSession(r, dirs, c, { menu: fake, term: { id: T, mac: 0, phone: 0 } })
  r.cfg.codex.add(c)
  await look()
  for (const x of [a, b, c]) {
    assert.equal(r.host.getSession(x)!.menu, null)
    assert.equal(r.host.getSession(x)!.loginScreen, false)
  }
  // Nothing said about them.
  for (const x of [a, b, c]) assert.equal((r.calls.noteDialogOnScreen ?? []).filter(k => k[0] === x).length, 0)
  for (const x of [a, b, c]) r.upsert(x, { state: 'ended', term: null })
  r.cfg.codex.delete(c)
})

test('two calls at once look once', async () => {
  let asked = 0
  const real = r.holders.screen
  r.holders.screen = (id: string) => { asked++; return real(id) }
  try {
    await Promise.all([look(), look(), look()])
  } finally {
    r.holders.screen = real
  }
  assert.equal(asked, 1)
})

test('learned rule 4: a menu before the first prompt is logged with its kind and count, never its words', async () => {
  const transcript = sess().transcriptPath
  fs.renameSync(transcript, transcript + '.away')
  r.upsert(S, { state: 'starting' })
  const n = (r.calls.log ?? []).length
  try {
    await show(env, r, T, CHECKLIST, 'Enable selected')
    await look(); await look(); await look()
    assert.equal(sess().menu!.submit, 3)
    await show(env, r, T, BASH('rm -rf build'), 'Do you want to proceed?')
    await look(); await look()
    await show(env, r, T, PICK, 'Switch model?')
    await look(); await look()
    r.cfg.jobs.set(S, 'feedbeef')
    await show(env, r, T, { screen: 'box' }, 'manual mode on')
    await look()
    await show(env, r, T, PICK, 'Switch model?')
    await look(); await look()
  } finally {
    r.cfg.jobs.delete(S)
    fs.renameSync(transcript + '.away', transcript)
  }
  const s8 = S.slice(0, 8)
  assert.deepEqual((r.calls.log ?? []).slice(n), [
    ['menu before the first prompt in', s8, '(checklist of 4, shared terminal, starting)'],
    ['menu before the first prompt in', s8, '(permission of 2, shared terminal, starting)'],
    ['menu before the first prompt in', s8, '(menu of 2, shared terminal, needs_you)'],
    ['menu before the first prompt in', s8, '(menu of 2, claude agents job, needs_you)'],
  ])
  // With a transcript: no line.
  await backToBox()
  const m = (r.calls.log ?? []).length
  await show(env, r, T, PICK, 'Switch model?')
  await look(); await look()
  assert.equal((r.calls.log ?? []).length, m)
  await backToBox()
})

test('learned rule 3: a drifted claude attach holder is read as blank: its menu taken off, nothing said about dialogs', async () => {
  const D = sid()
  const pid = 930099
  writeRegistry(dirs, pid, { sessionId: D, kind: 'bg', jobId: 'feedbeef', status: 'busy', name: 'My job' })
  addSession(r, dirs, D, { pid, state: 'working' })
  const A = await startReal(env, r, started, { args: ['attach', 'feedbeef'], sessionId: D, scn: { ...BASH('make it so'), title: 'My job' } })
  assert.ok(await until(() => r.holders.title(A) === 'My job'))
  await r.sessionsApi.watchMenus()
  await r.sessionsApi.watchMenus()
  const d = r.host.getSession(D)!
  assert.equal(d.state, 'needs_you', 'a job\'s dialog waits on the person whatever its registry says')
  assert.ok(d.menu?.permission)
  // It drifts to another job (its title is that job's), showing that job's dialog.
  await show(env, r, A, { ...BASH('another job\'s command'), title: 'Other job' }, 'another job')
  assert.ok(await until(() => r.holders.title(A) === 'Other job'))
  const nd = (r.calls.noteDialogOnScreen ?? []).filter(k => k[0] === D).length
  const nt = (r.calls.noteTermDialog ?? []).filter(k => k[0] === D).length
  const ntk = (r.calls.noteScreenTokens ?? []).filter(k => k[0] === D).length
  await r.sessionsApi.watchMenus()
  await r.sessionsApi.watchMenus()
  assert.equal(r.host.getSession(D)!.menu, null)
  assert.equal(r.host.getSession(D)!.state, 'working')
  assert.equal((r.calls.noteDialogOnScreen ?? []).filter(k => k[0] === D).length, nd)
  assert.equal((r.calls.noteTermDialog ?? []).filter(k => k[0] === D).length, nt)
  assert.equal((r.calls.noteScreenTokens ?? []).filter(k => k[0] === D).length, ntk)
  r.upsert(D, { state: 'ended' })
})

test('job rule 4: watching never logs a menu\'s words, a prompt or a screen', () => {
  const all = JSON.stringify(r.calls.log ?? [])
  for (const words of ['Switch model', 'python check', 'alpha', 'make it so', 'manual mode', 'Do you want', 'rm -rf']) {
    assert.equal(all.includes(words), false, words)
  }
})

test('job rule 2: a permission dialog is answered only by a person: watching never presses a key', async () => {
  // The stand-in records every byte it gets: no look sent any.
  const { rec } = await import('./helpers.ts')
  assert.equal(rec(dirs, T)!.keys, '')
})
