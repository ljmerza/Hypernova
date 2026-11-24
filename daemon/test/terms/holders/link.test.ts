import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { setup, makeHost, fakeHolder, until, sleep } from './helpers.ts'

const { dirs, wire, mod } = await setup('link')
const fakes: any[] = []
after(async () => {
  for (const f of fakes) await f.stop()
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

function fresh(over: Record<string, any> = {}) {
  const h = makeHost(dirs, over)
  return { ...h, holders: mod.openHolders(h.host as any) }
}

async function fake(t: any, opts: any) {
  const f = await fakeHolder(wire, opts)
  fakes.push(f)
  t.after(() => f.stop())
  return f
}

const regDir = path.join(dirs.agent, 'sessions')
fs.mkdirSync(regDir, { recursive: true })
function register(pid: number, entry: unknown) {
  fs.writeFileSync(path.join(regDir, `${pid}.json`), typeof entry === 'string' ? entry : JSON.stringify(entry))
}

async function gone(holders: any, f: any) {
  holders.scan()
  await f.stop()
  holders.scan()
}

test('bypassAllowed: every row', () => {
  const { holders } = fresh()
  for (const b of [holders.bypassAllowed, mod.bypassAllowed]) {
    assert.equal(b(undefined), true)
    assert.equal(b(null as any), true)
    assert.equal(b('--dangerously-skip-permissions' as any), true)
    assert.equal(b(['--dangerously-skip-permissions']), true)
    assert.equal(b(['--resume', 'x', '--allow-dangerously-skip-permissions']), true)
    assert.equal(b(['--permission-mode=bypassPermissions']), true)
    assert.equal(b(['--permission-mode', 'bypassPermissions']), true)
    assert.equal(b(['--permission-mode', 'plan', 'bypassPermissions']), false)
    assert.equal(b(['bypassPermissions', '--permission-mode']), false)
    assert.equal(b(['--permission-mode=plan']), false)
    assert.equal(b([]), false)
    assert.equal(b(['--model', 'opus']), false)
  }
})

test('registry: an object, read fresh; null without pid, file or object', () => {
  const { holders } = fresh()
  assert.equal(holders.registry(null), null)
  assert.equal(holders.registry(undefined), null)
  assert.equal(holders.registry(99999991), null)
  register(99999992, [1, 2])
  assert.equal(holders.registry(99999992), null)
  register(99999993, '"text"')
  assert.equal(holders.registry(99999993), null)
  register(99999994, '{bad')
  assert.equal(holders.registry(99999994), null)
  register(99999995, { sessionId: 's1', status: 'busy', name: 'n' })
  assert.deepEqual(holders.registry(99999995), { sessionId: 's1', status: 'busy', name: 'n' })
  register(99999995, { sessionId: 's2', status: 'idle' })
  assert.deepEqual(holders.registry(99999995), { sessionId: 's2', status: 'idle' })
})

test('a Claude Code holder: session from the registry by childPid over its meta; /clear moves held prompts then carries the title', async t => {
  const { holders, calls, sessions, host } = fresh()
  host.upsertSession('meta-sid', { workFolder: '/x' })
  host.upsertSession('reg-sid', { workFolder: '/x' })
  calls.upserts.length = 0
  calls.order.length = 0
  const f = await fake(t, {
    meta: { sessionId: 'meta-sid', childPid: 70001, args: ['--model', 'x'], cwd: '/tmp/proj' },
    hello: { caps: ['replace', 'unqueue'], childPid: 70002, tty: 1, phone: 2, started: true, cols: 80, rows: 24, title: '' },
  })
  // Before its hello: the meta's childPid (no registry entry) → the meta's session.
  holders.scan()
  assert.equal(holders.sessionOf(f.id), 'meta-sid')
  register(70001, { sessionId: 'by-meta-pid' })
  assert.equal(holders.sessionOf(f.id), 'by-meta-pid')
  // After its hello: the state's childPid.
  register(70002, { sessionId: 'reg-sid' })
  assert.ok(await until(() => holders.info(f.id)?.state !== null))
  assert.equal(holders.childPid(f.id), 70002)
  assert.equal(holders.sessionOf(f.id), 'reg-sid')
  holders.link()
  // (Before its hello it was seen on its meta's session; what matters below is the /clear.)
  calls.moveHeld.length = 0
  calls.carry.length = 0
  const rec = sessions.get('reg-sid')
  assert.deepEqual(rec.tty, { ref: f.id, computerCols: 1, handsetCols: 2, unqueue: true })
  assert.deepEqual(Object.keys(rec.tty), ['ref', 'computerCols', 'handsetCols', 'unqueue'])
  assert.equal(rec.canSkipAsking, false)
  assert.equal('term' in rec || 'bypassAvailable' in rec, false)
  assert.equal(holders.termOf('reg-sid'), f.id)
  assert.equal(holders.termOf('meta-sid'), null)
  // Set only on change: linking again changes nothing.
  const n = calls.upserts.length
  holders.link()
  holders.link()
  assert.equal(calls.upserts.length, n)

  // /clear: the registry now says another session.
  calls.order.length = 0
  register(70002, { sessionId: 'after-clear' })
  holders.link()
  assert.deepEqual(calls.moveHeld, [['reg-sid', 'after-clear']])
  assert.deepEqual(calls.carry, [['reg-sid', 'after-clear']])
  assert.equal(calls.order[0], 'moveHeld reg-sid after-clear')
  assert.equal(calls.order[calls.order.length - 1], 'carry reg-sid after-clear')
  assert.ok(calls.order.includes('upsert after-clear'))
  assert.equal(sessions.get('reg-sid').tty, null)
  assert.equal(sessions.get('after-clear').tty.ref, f.id)
  holders.link()
  assert.equal(calls.moveHeld.length, 1)

  // A state message changes the counts: the term follows at once (link after every state).
  f.say({ t: 'state', cols: 80, rows: 24, title: 'x', childPid: 70002, tty: 0, phone: 1, started: true })
  assert.ok(await until(() => sessions.get('after-clear').tty.computerCols === 0))
  assert.deepEqual(sessions.get('after-clear').tty, { ref: f.id, computerCols: 0, handsetCols: 1, unqueue: true })

  // The holder ends: its session's term goes null.
  f.say({ t: 'exit', code: 0 })
  assert.ok(await until(() => sessions.get('after-clear').tty === null))
  await f.stop()
})

test('/clear the host does not take as one conversation: nothing moved, nothing carried', async t => {
  const { holders, calls } = fresh({ cleared: () => false })
  const f = await fake(t, { hello: { childPid: 70010, started: true } })
  register(70010, { sessionId: 'c-one' })
  assert.equal(await holders.waitFor(f.id), true)
  holders.link()
  register(70010, { sessionId: 'c-two' })
  holders.link()
  assert.deepEqual(calls.linkCleared, [['c-one', 'c-two']])
  assert.deepEqual(calls.moveHeld, [])
  assert.deepEqual(calls.carry, [])
  await gone(holders, f)
})

test('a session nobody knows becomes one: resting when started, else launching; with bypass from its args', async t => {
  const { holders, calls, sessions } = fresh()
  const a = await fake(t, { meta: { cwd: '/tmp/pa', origin: 'terminal', args: ['--dangerously-skip-permissions'] }, hello: { started: true, tty: 1, childPid: 70020 } })
  const b = await fake(t, { meta: { cwd: '/tmp/pb' }, hello: { started: false, childPid: 70021 } })
  const t0 = Date.now()
  assert.equal(await holders.waitFor(a.id), true)
  assert.equal(await holders.waitFor(b.id), true)
  assert.ok(await until(() => holders.info(a.id)?.state !== null && holders.info(b.id)?.state !== null))
  register(70020, { sessionId: 'new-a' })
  register(70021, { sessionId: 'new-b' })
  holders.link()
  const ra = sessions.get('new-a')
  assert.equal(ra.workFolder, '/tmp/pa')
  assert.equal(ra.startedIn, 'tty') // the holder's meta says `terminal`: the session's word is `tty`
  assert.equal(ra.condition, 'resting')
  assert.deepEqual(ra.tty, { ref: a.id, computerCols: 1, handsetCols: 0 })
  assert.deepEqual(Object.keys(ra.tty), ['ref', 'computerCols', 'handsetCols'])
  assert.ok(ra.recentTime >= t0)
  assert.equal(ra.canSkipAsking, true)
  const created = calls.upserts.find(u => u[0] === 'new-a' && 'workFolder' in u[1])!
  assert.deepEqual(Object.keys(created[1]).sort(), ['condition', 'recentTime', 'startedIn', 'tty', 'workFolder'])
  assert.equal(sessions.get('new-b').condition, 'launching')
  assert.equal(sessions.get('new-b').startedIn, 'this_app') // meta `hypernova`
  assert.equal(sessions.get('new-b').workFolder, '/tmp/pb')
  assert.equal(sessions.get('new-b').canSkipAsking, false)
  await gone(holders, a)
  await gone(holders, b)
  assert.equal(sessions.get('new-a').tty, null)
  assert.equal(sessions.get('new-b').tty, null)
})

test('a session with no holder: tty null, canSkipAsking from isSdk, set only when it differs', () => {
  const { holders, calls, host } = fresh({ sdk: new Set(['sdk-1']) })
  host.upsertSession('sdk-1', { tty: null })
  host.upsertSession('plain', { tty: { ref: 'zzzzzzzzzz', computerCols: 0, handsetCols: 0 }, canSkipAsking: false })
  calls.upserts.length = 0
  holders.link()
  assert.deepEqual(calls.upserts, [['sdk-1', { tty: null, canSkipAsking: true }], ['plain', { tty: null, canSkipAsking: false }]])
  holders.link()
  assert.equal(calls.upserts.length, 2)
})

test('hidden folders are never linked: no session made, none given its term, sessionOf null', async t => {
  const { holders, calls, sessions, host } = fresh()
  host.upsertSession('hidden-known', { workFolder: '/x' })
  calls.upserts.length = 0
  const h1 = await fake(t, { meta: { sessionId: 'hidden-new', cwd: '/tmp/.probe' }, hello: { started: true } })
  const h2 = await fake(t, { meta: { sessionId: 'hidden-known', cwd: '/tmp/.probe2' }, hello: { started: true } })
  const h3 = await fake(t, { meta: { agent: 'codex', sessionId: 'hidden-codex', cwd: '/tmp/.probe3' }, hello: { started: true, sessionId: 'hidden-codex2' } })
  let follows = 0
  holders.useCodexFollower({ follow: async () => { follows++; return true } })
  holders.scan()
  assert.ok(await until(() => [h1, h2, h3].every(f => holders.info(f.id)?.connected)))
  await sleep(50)
  holders.link()
  assert.equal(sessions.has('hidden-new'), false)
  assert.equal(sessions.has('hidden-codex'), false)
  assert.equal(sessions.has('hidden-codex2'), false)
  assert.equal(sessions.get('hidden-known').tty, null)
  for (const [, patch] of calls.upserts) {
    const t = patch.tty as any
    assert.ok(!t || ![h1.id, h2.id, h3.id].includes(t.ref))
  }
  assert.equal(holders.sessionOf(h1.id), null)
  assert.equal(holders.sessionOf(h3.id), null)
  assert.equal(follows, 0)
  // Still known (its end can be waited for): only never linked.
  assert.equal(holders.has(h1.id), true)
  await gone(holders, h1)
  await gone(holders, h2)
  await gone(holders, h3)
})

test('Codex: sessionId said on hello/state wins over the meta; followed at most once every 5 s; term set on a known session', async t => {
  const { holders, sessions, host } = fresh()
  const followed: any[] = []
  const f = await fake(t, { meta: { agent: 'codex', sessionId: 'cx-meta', cwd: '/tmp/cx', origin: 'hypernova' }, hello: { started: true, caps: ['replace', 'mode', 'queued', 'unqueue'] } })
  // Before a follower is set, nothing is followed.
  holders.scan()
  assert.equal(holders.sessionOf(f.id), 'cx-meta')
  holders.useCodexFollower({ follow: async (sid: string, cwd: string, origin: string) => { followed.push([sid, cwd, origin]); throw new Error('ignored') } })
  assert.ok(await until(() => holders.info(f.id)?.state !== null))
  assert.equal(followed.length, 1)
  assert.deepEqual(followed[0], ['cx-meta', '/tmp/cx', 'hypernova'])
  // Codex sessions aren't made by this module (the follower does that).
  assert.equal(sessions.has('cx-meta'), false)
  host.upsertSession('cx-said', { workFolder: '/tmp/cx' })
  t.mock.timers.enable({ apis: ['Date'], now: Date.now() })
  f.say({ t: 'state', cols: 100, rows: 34, title: '', childPid: 1, tty: 0, phone: 0, started: true, sessionId: 'cx-said' })
  assert.ok(await until(() => holders.sessionOf(f.id) === 'cx-said'))
  assert.ok(await until(() => sessions.get('cx-said').tty?.ref === f.id))
  assert.deepEqual(sessions.get('cx-said').tty, { ref: f.id, computerCols: 0, handsetCols: 0, unqueue: true })
  assert.equal(followed.filter(x => x[0] === 'cx-said').length, 1)
  // A state without a sessionId doesn't undo it; the meta's is not used again.
  f.say({ t: 'state', cols: 100, rows: 34, title: '', childPid: 1, tty: 0, phone: 0, started: true, sessionId: null })
  await sleep(100)
  assert.equal(holders.sessionOf(f.id), 'cx-said')

  for (let i = 0; i < 5; i++) holders.link()
  assert.equal(followed.filter(x => x[0] === 'cx-said').length, 1)
  t.mock.timers.tick(4999)
  holders.link()
  assert.equal(followed.filter(x => x[0] === 'cx-said').length, 1)
  t.mock.timers.tick(1)
  holders.link()
  holders.link()
  assert.equal(followed.filter(x => x[0] === 'cx-said').length, 2)
  t.mock.timers.reset()
  await gone(holders, f)
  assert.equal(sessions.get('cx-said').tty, null)
})

test('two holders on one session: the one known last wins', async t => {
  const { holders, sessions } = fresh()
  const a = await fake(t, { meta: { sessionId: 'shared' }, hello: { started: true } })
  holders.scan()
  const b = await fake(t, { meta: { sessionId: 'shared' }, hello: { started: true } })
  holders.scan()
  assert.ok(await until(() => !!(holders.info(a.id)?.connected && holders.info(b.id)?.connected)))
  holders.link()
  assert.equal(sessions.get('shared').tty.ref, b.id)
  await gone(holders, b)
  assert.equal(sessions.get('shared').tty.ref, a.id)
  await gone(holders, a)
  assert.equal(sessions.get('shared').tty, null)
})
