import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { setup, makeHost, fakeHolder, writeAgent, readRec, endAll, until, sleep, pidAlive, turns, screenShows } from './helpers.ts'

const { dirs, wire, mod } = await setup('talk')
const started: { id: string; pid: number | null }[] = []
const made: any[] = []
after(async () => {
  for (const h of made) await endAll(h, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

function fresh(over: Record<string, any> = {}) {
  const h = makeHost(dirs, over)
  const holders = mod.openHolders(h.host as any)
  made.push(holders)
  return { ...h, holders }
}

async function fake(t: any, opts: any) {
  const f = await fakeHolder(wire, opts)
  t.after(() => f.stop())
  return f
}

function startReal(holders: any, name: string) {
  const agent = writeAgent(dirs.work, name)
  const s = holders.startHolder({
    file: agent.file, cwd: dirs.work, args: [], env: {}, cols: 100, rows: 30, origin: 'hypernova', sessionId: null, autoTrust: false,
  })
  started.push(s)
  return { ...s, rec: agent.rec }
}

const jsonFrames = (f: any) => f.frames.filter((x: any) => x.json).map((x: any) => x.json)

test('screen: null without a connection; answers in the order asked; null after 2 s and that request no longer waits', async t => {
  const { holders } = fresh()
  assert.equal(await holders.screen('nosuchhold'), null)
  const f = await fake(t, { hello: { caps: [] } })
  let asked = 0
  f.events.on('frame', (fr: any) => { if (fr.json?.t === 'screen') asked++ })
  assert.equal(await holders.waitFor(f.id), true)

  const p1 = holders.screen(f.id)
  const p2 = holders.screen(f.id)
  assert.ok(await until(() => asked === 2))
  f.say({ t: 'screen', text: 'first', title: '' })
  f.say({ t: 'screen', title: '' }) // text missing → ""
  assert.equal(await p1, 'first')
  assert.equal(await p2, '')

  t.mock.timers.enable({ apis: ['setTimeout'] })
  let r3: any = 'waiting'
  void holders.screen(f.id).then((v: any) => { r3 = v })
  assert.ok(await turns(() => asked === 3))
  t.mock.timers.tick(1999)
  await turns(() => r3 !== 'waiting', 50)
  assert.equal(r3, 'waiting')
  t.mock.timers.tick(1)
  await turns(() => r3 !== 'waiting')
  assert.equal(r3, null)
  t.mock.timers.reset()
  // The next request gets the next answer.
  const p4 = holders.screen(f.id)
  await until(() => asked === 4)
  f.say({ t: 'screen', text: 'fourth', title: '' })
  assert.equal(await p4, 'fourth')
  // termScreen: no state cols → 100; an unknown holder → null.
  const p5 = holders.termScreen(f.id)
  await until(() => asked === 5)
  f.say({ t: 'screen', text: 'fifth', title: '' })
  assert.deepEqual(await p5, { text: 'fifth', cols: 100 })
  assert.equal(await holders.termScreen('nosuchhold'), null)
})

test('request: a fresh id each, answered by its own id; the answer shape; unreachable without a connection and after 12 s', async t => {
  const { holders } = fresh()
  assert.deepEqual(await holders.request('nosuchhold', { t: 'paste', text: 'hi' }), { ok: false, reason: 'unreachable' })
  const f = await fake(t, { hello: {} })
  assert.equal(await holders.waitFor(f.id), true)
  const pa = holders.request(f.id, { t: 'paste', text: 'one', id: 'caller-id' })
  const pb = holders.request(f.id, { t: 'mode', mode: 'plan' })
  const pc = holders.request(f.id, { t: 'unqueue' })
  assert.ok(await until(() => jsonFrames(f).filter((m: any) => m.t !== 'hello').length === 3))
  const [ma, mb, mc] = jsonFrames(f).filter((m: any) => m.t !== 'hello')
  assert.equal(ma.t, 'paste')
  assert.equal(ma.text, 'one')
  assert.notEqual(ma.id, 'caller-id')
  assert.equal(typeof ma.id, 'string')
  assert.equal(new Set([ma.id, mb.id, mc.id]).size, 3)
  // Answered out of order, each by its id; one for an id nobody asked is ignored.
  f.say({ t: 'pasted', id: 'someone-else', ok: true })
  f.say({ t: 'moded', id: mb.id, ok: false, reason: 'unavailable', mode: 'default' })
  f.say({ t: 'pasted', id: mc.id, ok: 1, queued: 'yes' })
  f.say({ t: 'pasted', id: ma.id, ok: true, queued: true })
  assert.deepEqual(await pb, { ok: false, reason: 'unavailable', mode: 'default' })
  assert.deepEqual(await pc, { ok: false })
  assert.deepEqual(await pa, { ok: true, queued: true })
  const pd = holders.request(f.id, { t: 'paste', text: 'two' })
  await until(() => jsonFrames(f).length === 5)
  f.say({ t: 'pasted', id: jsonFrames(f)[4].id, ok: false, reason: 'busy_input', text: 'in the box', queued: false })
  assert.deepEqual(await pd, { ok: false, reason: 'busy_input', text: 'in the box', queued: false })

  // A holder that never answers (an older one): unreachable after exactly 12 s.
  t.mock.timers.enable({ apis: ['setTimeout'] })
  let r: any = 'waiting'
  void holders.request(f.id, { t: 'unqueue' }).then((v: any) => { r = v })
  assert.ok(await turns(() => jsonFrames(f).length === 6))
  t.mock.timers.tick(11_999)
  await turns(() => r !== 'waiting', 50)
  assert.equal(r, 'waiting')
  t.mock.timers.tick(1)
  await turns(() => r !== 'waiting')
  assert.deepEqual(r, { ok: false, reason: 'unreachable' })
  t.mock.timers.reset()
})

test('keys, kill, move and requests go only to their own holder', async t => {
  const { holders } = fresh()
  const a = await fake(t, { hello: {} })
  const b = await fake(t, { hello: {} })
  holders.scan()
  assert.ok(await until(() => !!(holders.info(a.id)?.connected && holders.info(b.id)?.connected)))
  assert.equal(holders.pressKeys(a.id, 'abc'), true)
  assert.equal(holders.moveTerm(a.id, b.id, 'went on'), true)
  assert.equal(holders.moveTerm(a.id, null), true)
  assert.equal(holders.endTerm(a.id), true)
  void holders.screen(a.id)
  void holders.request(a.id, { t: 'paste', text: 'x' })
  assert.ok(await until(() => jsonFrames(a).length === 7))
  const ms = jsonFrames(a)
  assert.deepEqual(ms[0], { t: 'hello', v: 1, role: 'control' })
  assert.deepEqual(ms[1], { t: 'keys', data: 'abc' })
  assert.deepEqual(ms[2], { t: 'move', to: b.id, text: 'went on' })
  assert.deepEqual(ms[3], { t: 'move', to: null, text: null })
  assert.deepEqual(ms[4], { t: 'kill' })
  assert.equal(ms[5].t, 'screen')
  assert.equal(ms[6].t, 'paste')
  await sleep(100)
  assert.deepEqual(jsonFrames(b), [{ t: 'hello', v: 1, role: 'control' }])
  assert.equal(b.frames.length, 1)
  // Unknown or unconnected: false, nothing sent anywhere.
  assert.equal(holders.pressKeys('nosuchhold', 'x'), false)
  assert.equal(holders.endTerm('nosuchhold'), false)
  assert.equal(holders.moveTerm('nosuchhold', null), false)
})

test('real holders: typing reaches only its own; kill ends only its own; endTermAndWait', async () => {
  const { holders } = fresh()
  const a = startReal(holders, 'alpha')
  const b = startReal(holders, 'beta')
  assert.equal(await holders.waitFor(a.id), true)
  assert.equal(await holders.waitFor(b.id), true)
  assert.ok(await until(() => holders.info(a.id)?.state?.started === true && holders.info(b.id)?.state?.started === true))
  // The screens are checked for the ready lines below, and typing needs the stand-ins listening.
  assert.ok(await screenShows(holders, a.id, /READY alpha/))
  assert.ok(await screenShows(holders, b.id, /READY beta/))
  assert.equal(holders.pressKeys(a.id, 'only-for-alpha'), true)
  assert.ok(await until(() => (readRec(a.rec)?.input ?? '').includes('only-for-alpha')))
  assert.equal(holders.pressKeys(b.id, 'beta-keys'), true)
  assert.ok(await until(() => (readRec(b.rec)?.input ?? '').includes('beta-keys')))
  assert.equal((readRec(b.rec)?.input ?? '').includes('only-for-alpha'), false)
  assert.equal((readRec(a.rec)?.input ?? '').includes('beta-keys'), false)
  // Its screen and width.
  const scr = await holders.termScreen(a.id)
  assert.ok(scr)
  assert.match(scr!.text, /READY alpha/)
  assert.doesNotMatch(scr!.text, /READY beta/)
  assert.equal(scr!.cols, 100)
  // A paste where there's no input box: the holder answers no_input.
  assert.deepEqual(await holders.request(a.id, { t: 'paste', text: 'hello' }), { ok: false, reason: 'no_input' })
  // Kill b: a keeps running.
  let bCode: any = 'not yet'
  holders.onExit(b.id, (c: number | null) => { bCode = c })
  assert.equal(await holders.endTermAndWait(b.id), true)
  assert.notEqual(bCode, 'not yet')
  assert.equal(holders.has(b.id), false)
  assert.ok(await until(() => !pidAlive(b.pid)))
  assert.equal(holders.has(a.id), true)
  assert.equal(pidAlive(a.pid), true)
  assert.equal(await holders.endTermAndWait(b.id), true) // not known → true at once
  assert.equal(await holders.endTermAndWait(a.id), true)
  assert.ok(await until(() => !pidAlive(a.pid)))
})

test('stopTerm without a connection ends the holder by its pid', async () => {
  const { holders: starter } = fresh()
  const s = startReal(starter, 'gamma')
  assert.equal(await starter.waitFor(s.id), true)
  // Another object that never connected to it: the socket can't be used, so SIGTERM to the pid given.
  const { holders } = fresh()
  holders.stopTerm(s.id, s.pid)
  assert.ok(await until(() => !pidAlive(s.pid)))
  assert.ok(await until(() => !starter.has(s.id)))
})
