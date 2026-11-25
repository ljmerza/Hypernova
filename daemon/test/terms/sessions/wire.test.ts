// Change 7: the wire's new names. A session this piece starts is recorded under the wire's `Session` names and
// words and saved under the disk names (`sessions.json` keeps every name); a menu is carried and masked under
// the `Session.menu` names, and a pick sent in the `POST /v1/sessions/{id}/menu body` names answers it.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import {
  setup, makeHost, addSession, startReal, show, rec, endAll, until, sid, sleep,
  type Started, type Rig,
} from './helpers.ts'

const env = await setup('wire')
const { dirs } = env
const started: Started[] = []
const rigs: Rig[] = []
after(async () => {
  for (const r of rigs) await endAll(r, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

/** The names a session record had before the rename: none of them may be written any more. */
const OLD_SESSION_KEYS = ['id', 'cwd', 'state', 'origin', 'term', 'menu', 'providerId', 'permissionMode', 'title', 'effort', 'createdAt',
  'lastActivityAt', 'activity', 'stoppedForAway', 'model', 'blocked']
/** The managed record's disk names (`sessions.json`, kept). */
const DISK_KEYS = new Set(['id', 'cwd', 'providerId', 'model', 'permissionMode', 'createdAt', 'title', 'engine', 'effort', 'context', 'providerAt', 'providerFrom'])

/** A stand-in for the server's `sessions.json`: the managed records read from and written to a file in the test's folder. */
function onDisk(r: Rig) {
  const file = path.join(dirs.support, 'sessions.json')
  const read = (): Record<string, any> => {
    try { return JSON.parse(fs.readFileSync(file, 'utf8')) } catch { return {} }
  }
  ;(r.host as any).getManaged = (id: string) => read()[id]
  ;(r.host as any).saveManaged = (m: any) => {
    const all = read()
    all[m.id] = m
    fs.writeFileSync(file, JSON.stringify(all, null, 2))
  }
  return { file, read }
}

const patchesOf = (r: Rig, id: string) => ((r.calls.upsert ?? []) as any[]).filter(u => u[0] === id).map(u => u[1] as Record<string, unknown>)

test('change 7: a terminal session this piece starts is recorded with the new field names and words, and saved with the disk names', () => {
  const r = makeHost(env)
  rigs.push(r)
  const starts: any[] = []
  r.holders.startTermSession = (o: any) => { starts.push(o); return `term${starts.length}` }
  const disk = onDisk(r)

  // A new conversation.
  const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, model: 'opus', permissionMode: 'plan', effort: 'high', prompt: 'Tidy the parser', context: 'Be brief.' })
  const s = r.host.getSession(id)! as any
  assert.equal(s.ref, id)
  assert.equal(s.workFolder, dirs.work)
  assert.equal(s.startedIn, 'this_app')
  assert.equal(s.condition, 'launching')
  assert.equal(s.busyWith, null)
  assert.equal(s.pausedAway, false)
  assert.equal(s.heading, 'Tidy the parser')
  assert.equal(s.backendRef, 'anthropic')
  assert.equal(s.llm, 'opus')
  assert.equal(s.askMode, 'plan')
  assert.equal(s.depth, 'high')
  assert.equal(typeof s.madeTime, 'number')
  assert.equal(typeof s.recentTime, 'number')
  for (const p of patchesOf(r, id)) for (const k of OLD_SESSION_KEYS) assert.equal(k in p, false, `old name ${k} in a patch`)
  // The holder is started with the holders' own word for where it came from.
  assert.equal(starts[0].origin, 'hypernova')
  // Saved under the disk names, every one of them, and nothing else.
  const saved = disk.read()[id]
  assert.deepEqual(Object.keys(saved).sort(), ['context', 'createdAt', 'cwd', 'effort', 'engine', 'id', 'model', 'permissionMode', 'providerId', 'title'])
  assert.deepEqual({ ...saved, createdAt: 0 }, {
    id, cwd: dirs.work, providerId: 'anthropic', model: 'opus', permissionMode: 'plan', createdAt: 0, title: 'Tidy the parser',
    engine: 'term', effort: 'high', context: 'Be brief.',
  })

  // A record written in the old (disk) format before this change, read back through the new code.
  const R = sid()
  addSession(r, dirs, R, { startedIn: 'tty', pid: 4321 })
  delete (r.host.getSession(R) as any).askMode
  const before = { id: R, cwd: '/old', providerId: 'anthropic', model: 'opus', permissionMode: 'dontAsk', createdAt: 5, title: 'From disk', engine: 'term', effort: 'max', context: 'Old context.' }
  fs.writeFileSync(disk.file, JSON.stringify({ ...disk.read(), [R]: before }))
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R })
  assert.deepEqual(starts[1].args, ['--resume', R, '--permission-mode', 'dontAsk', '--effort', 'max', '--append-system-prompt', 'Old context.'])
  assert.equal(starts[1].origin, 'terminal')
  assert.deepEqual(disk.read()[R], before, 'resuming on the same provider saves nothing')
  const back = r.host.getSession(R)! as any
  assert.equal(back.askMode, 'dontAsk')
  assert.equal(back.condition, 'launching')
  assert.equal(back.startedIn, 'tty')
  assert.equal(back.pid, null)

  // Moving provider: the record keeps its disk names; the session gets the new ones.
  r.upsert(R, { heldUp: { content: 'limit' } })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, providerId: 'subscription' })
  const moved = disk.read()[R]
  for (const k of Object.keys(moved)) assert.ok(DISK_KEYS.has(k), `a disk record key: ${k}`)
  assert.equal(moved.providerId, 'subscription')
  assert.equal(moved.providerFrom, 'anthropic')
  assert.equal(moved.permissionMode, 'dontAsk')
  assert.equal(moved.model, null)
  assert.equal(back.backendRef, 'subscription')
  assert.equal(back.llm, null)
  assert.equal(back.heldUp, null)
  for (const p of patchesOf(r, R)) for (const k of OLD_SESSION_KEYS) assert.equal(k in p, false, `old name ${k} in a patch`)

  // No record on disk: a new one from the session's new names.
  const Q = sid()
  addSession(r, dirs, Q, { backendRef: 'anthropic', madeTime: 42, heading: 'Its heading' })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: Q, providerId: 'other' })
  assert.deepEqual({ ...disk.read()[Q], providerAt: 0 }, {
    id: Q, cwd: dirs.work, providerId: 'other', model: null, permissionMode: 'default', createdAt: 42, title: 'Its heading', engine: 'term', providerAt: 0, providerFrom: 'anthropic',
  })
})

test('change 7: a claude agents job this piece starts is recorded with the new field names and words', async () => {
  const r = makeHost(env)
  rigs.push(r)
  const job = 'c7c7c7c7'
  const S = sid()
  fs.writeFileSync(path.join(dirs.bin, 'bg.json'), JSON.stringify({
    stdout: `Session backgrounded · ${job} · run claude agents to see it\n`, registry: { pid: 977001, sessionId: S, kind: 'bg', jobId: job, status: 'busy' },
  }))
  assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, prompt: 'Ship it', model: 'opus', effort: 'low' }), S)
  const s = r.host.getSession(S)! as any
  for (const [k, v] of Object.entries({ ref: S, workFolder: dirs.work, startedIn: 'tty', condition: 'launching', busyWith: null, pausedAway: false, heading: 'Ship it', llm: 'opus', askMode: 'default', depth: 'low' })) {
    assert.deepEqual(s[k], v, k)
  }
  for (const p of patchesOf(r, S)) for (const k of OLD_SESSION_KEYS) assert.equal(k in p, false, `old name ${k} in a patch`)
})

test('change 7: a menu read off a screen is carried and masked under the new names; a pick sent in the new names answers it', async () => {
  const r = makeHost(env, { mask: (t: string) => t.replace(/SEKRET[A-Za-z0-9]*/g, '•••') })
  rigs.push(r)
  const S = sid()
  addSession(r, dirs, S, { pid: 977002, condition: 'busy' })
  const T = await startReal(env, r, started, { sessionId: S, scn: { screen: 'box' } })
  const sess = () => r.host.getSession(S)! as any
  const look = async () => { await r.sessionsApi.watchMenus(); await r.sessionsApi.watchMenus() }
  const MENU = (n: number) => ({
    screen: 'menu', n,
    menu: {
      title: 'Pick SEKRETt7 a color', body: ['key SEKRETb7 here'],
      options: [{ label: 'Red SEKRETo7' }, { label: 'Green' }, { label: 'Blue' }],
      footer: 'Enter to select · s to save SEKRETa7 for later · Esc to cancel',
    },
  })
  const onScreen = async (n: number) => {
    await show(env, r, T, { screen: 'box', n: Math.random() }, (t: string) => t.includes('manual mode on') && !t.includes('a color'))
    await r.sessionsApi.watchMenus()
    await show(env, r, T, MENU(n), 'a color')
    await look()
    const d = sess().dialog
    assert.ok(d, 'on the session as its dialog')
    return { d, keys0: rec(dirs, T)!.keys.length, picks0: rec(dirs, T)!.picks.length }
  }
  const keysSince = (n: number) => rec(dirs, T)!.keys.slice(n)

  let { d, keys0, picks0 } = await onScreen(1)
  assert.equal('menu' in sess(), false, 'no menu under its old name')
  assert.deepEqual(Object.keys(d).sort(), ['alternate', 'alternatives', 'appearTime', 'backOut', 'beyondShown', 'caret', 'heading', 'mainText', 'pages', 'permission', 'ref', 'submit'])
  assert.equal(d.heading, 'Pick ••• a color')
  assert.ok(d.mainText.includes('key ••• here'))
  assert.deepEqual(d.alternatives.map((o: any) => Object.keys(o).sort()), Array(3).fill(['caption', 'selected', 'subline']))
  assert.deepEqual(d.alternatives.map((o: any) => o.caption), ['Red •••', 'Green', 'Blue'])
  assert.deepEqual(d.alternatives.map((o: any) => o.selected), [false, false, false], 'none marked current')
  assert.equal(d.caret, 0)
  assert.equal(d.beyondShown, false)
  assert.deepEqual(d.alternate, { submitKey: 'select', field: 's', caption: 'save ••• for later' })
  assert.equal(d.permission, null)
  assert.equal(d.pages, null)
  assert.equal(d.submit, null)
  assert.equal(typeof d.appearTime, 'number')
  assert.equal(JSON.stringify(d).includes('SEKRET'), false)

  // A pick in the old names is no pick: nothing pressed.
  assert.deepEqual(await r.sessionsApi.answerMenu(T, d.ref, { choice: 1 } as any), { ok: false, reason: 'menu_moved' })
  // selection: arrows, then Enter.
  assert.deepEqual(await r.sessionsApi.answerMenu(T, d.ref, { selection: 2 }), { ok: true })
  assert.ok(await until(() => keysSince(keys0) === '\x1b[B\x1b[B\r', 2000), JSON.stringify(keysSince(keys0)))
  assert.ok(await until(() => JSON.stringify(rec(dirs, T)!.picks.slice(picks0)) === JSON.stringify(['pick 2']), 2000))
  assert.equal(sess().dialog, null)

  // alternate: the footer's key.
  ;({ d, keys0, picks0 } = await onScreen(2))
  assert.deepEqual(await r.sessionsApi.answerMenu(T, d.ref, { selection: 1, alternate: true }), { ok: true })
  assert.ok(await until(() => keysSince(keys0) === '\x1b[Bs', 2000), JSON.stringify(keysSince(keys0)))

  // backOut: Esc.
  ;({ d, keys0, picks0 } = await onScreen(3))
  assert.deepEqual(await r.sessionsApi.answerMenu(T, d.ref, { backOut: true }), { ok: true })
  assert.ok(await until(() => keysSince(keys0) === '\x1b', 2000), JSON.stringify(keysSince(keys0)))
  assert.equal(sess().dialog, null)

  // A permission dialog: under `Session.menu.permission`'s names, its invocation whole, the session's busyWith masked.
  const command = 'curl -H "Authorization: SEKRETc7" https://x'
  await show(env, r, T, { screen: 'menu', menu: { title: 'Bash command', body: ['Run it'], command, options: [{ label: 'Yes' }, { label: 'No' }] } }, 'Do you want to proceed?')
  await look()
  const p = sess().dialog.permission
  assert.deepEqual(Object.keys(p).sort(), ['because', 'function', 'inquiry', 'invocation'])
  assert.match(p.function, /^Bash/)
  assert.equal(p.invocation, command)
  assert.equal(p.inquiry, 'Do you want to proceed?')
  assert.equal(p.because, 'why of curl -H "Authorization: •••" https://x', 'the server\'s why, masked')
  assert.equal(sess().condition, 'your_turn')
  assert.equal(sess().busyWith, 'Bash command: curl -H "Authorization: •••" https://x')
  assert.equal(typeof sess().recentTime, 'number')
  assert.deepEqual((r.calls.noteDialogOnScreen as any[]).filter(c => c[0] === S).at(-1), [S, { command }])
  // It goes: busy again.
  await show(env, r, T, { screen: 'box' }, 'manual mode on')
  await r.sessionsApi.watchMenus()
  assert.equal(sess().dialog, null)
  assert.equal(sess().condition, 'busy')
  assert.equal(sess().busyWith, null)
  await sleep(50)
})

test('change 8: a menu\'s footer reaches the session as alternate {submitKey, field, caption}, its words masked, and alternate: true presses field', async () => {
  const r = makeHost(env, { mask: (t: string) => t.replace(/SEKRET[A-Za-z0-9]*/g, '•••') })
  rigs.push(r)
  const S = sid()
  addSession(r, dirs, S, { pid: 977008, condition: 'busy' })
  const T = await startReal(env, r, started, { sessionId: S, scn: { screen: 'box' } })
  const sess = () => r.host.getSession(S)! as any
  const look = async () => { await r.sessionsApi.watchMenus(); await r.sessionsApi.watchMenus() }

  await show(env, r, T, {
    screen: 'menu',
    menu: {
      title: 'Pick a shade', options: [{ label: 'Light' }, { label: 'Dark' }],
      footer: 'Enter to apply SEKRETe8 now · x to keep SEKRETa8 for later · Esc to cancel',
    },
  }, 'Pick a shade')
  await look()
  const d = sess().dialog
  assert.ok(d, 'on the session as its dialog')
  assert.deepEqual(d.alternate, { submitKey: 'apply ••• now', field: 'x', caption: 'keep ••• for later' })
  assert.deepEqual(Object.keys(d.alternate).sort(), ['caption', 'field', 'submitKey'], 'no enter, key or label')
  assert.equal(JSON.stringify(d).includes('SEKRET'), false)

  const keys0 = rec(dirs, T)!.keys.length
  const picks0 = rec(dirs, T)!.picks.length
  assert.deepEqual(await r.sessionsApi.answerMenu(T, d.ref, { selection: 1, alternate: true }), { ok: true })
  assert.ok(await until(() => rec(dirs, T)!.keys.slice(keys0) === '\x1b[Bx', 2000), JSON.stringify(rec(dirs, T)!.keys.slice(keys0)))
  assert.ok(await until(() => JSON.stringify(rec(dirs, T)!.picks.slice(picks0)) === JSON.stringify(['key x']), 2000))
  assert.equal(sess().dialog, null)
})
