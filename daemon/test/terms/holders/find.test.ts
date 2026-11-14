import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { setup, makeHost, writeAgent, fakeHolder, endAll, until, sleep, pidAlive, screenShows } from './helpers.ts'

const { dirs, wire, mod } = await setup('find')
const started: { id: string; pid: number | null }[] = []
const holdersMade: any[] = []
after(async () => {
  for (const h of holdersMade) await endAll(h, started.filter(s => h.has(s.id) || pidAlive(s.pid)))
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

function fresh(over: Record<string, any> = {}) {
  const h = makeHost(dirs, over)
  const holders = mod.openHolders(h.host as any)
  holdersMade.push(holders)
  return { ...h, holders }
}

test('opening starts nothing; a missing terms folder is no holders', () => {
  const { holders } = fresh()
  assert.deepEqual(holders.ids(), [])
  assert.equal(holders.info('nope'), null)
  assert.equal(holders.title('nope'), '')
  assert.equal(holders.sessionOf('nope'), null)
  assert.equal(holders.childPid('nope'), null)
})

test('a started holder is found: waitFor, info with meta, state and caps, title, childPid; it ends with its code and last screen', async () => {
  const { holders, calls } = fresh({ app: 'iTerm' })
  const agent = writeAgent(dirs.work, 'finder')
  const s = holders.startHolder({
    file: agent.file, cwd: dirs.work, args: ['one', 'two'], env: { EXTRA: '1' }, cols: 90, rows: 25,
    origin: 'terminal', sessionId: 'sess-meta', autoTrust: false,
  })
  started.push(s)
  assert.match(s.id, /^[0-9a-f]{10}$/)
  assert.equal(typeof s.pid, 'number')
  assert.equal(await holders.waitFor(s.id), true)
  assert.equal(holders.has(s.id), true)
  assert.deepEqual(holders.ids(), [s.id])
  const inf = holders.info(s.id)!
  assert.equal(inf.connected, true)
  assert.equal(inf.meta.id, s.id)
  assert.equal(inf.meta.pid, s.pid)
  assert.deepEqual(inf.meta.args, ['one', 'two'])
  assert.equal(inf.meta.terminal.app, 'iTerm')
  assert.deepEqual(inf.caps, ['replace', 'mode', 'queued', 'unqueue'])
  assert.ok(inf.state)
  // Its state arrives with the title the program set and its pid.
  assert.ok(await until(() => holders.title(s.id) === `Title of finder` && typeof holders.childPid(s.id) === 'number'))
  assert.equal(holders.info(s.id)!.state!.cols, 90)
  assert.equal(holders.info(s.id)!.state!.started, true)
  assert.equal(holders.alive(s.id, null), true)
  // A terminal-origin holder with the same app as the setting saves nothing.
  assert.deepEqual(calls.setApp, [])

  // Exit waiters: called once each; a throwing one is logged and the next still runs. The code and
  // last screen are the stand-in's answer to "x": wait for its ready line before pressing it.
  assert.ok(await screenShows(holders, s.id, /READY finder/))
  const got: any[] = []
  holders.onExit(s.id, (code: number | null, text: string | null) => got.push(['a', code, text]))
  holders.onExit(s.id, () => { throw new Error('waiter broke') })
  holders.onExit(s.id, (code: number | null, text: string | null) => got.push(['c', code, text]))
  assert.equal(holders.pressKeys(s.id, 'x'), true)
  assert.ok(await until(() => got.length === 2))
  assert.equal(got[0][1], 3)
  assert.match(got[0][2], /bye finder/)
  assert.deepEqual(got[1], ['c', 3, got[0][2]])
  assert.equal(holders.has(s.id), false)
  const broke = calls.log.filter(l => l[0] === 'after a terminal ended')
  assert.equal(broke.length, 1)
  assert.match(String((broke[0][1] as Error).message), /waiter broke/)
  // Not started by startTermSession etc.: no debug record, so debugExit.
  assert.deepEqual(calls.debugExit, [[s.id, 3]])
  // Reported once only, whatever else happens.
  await sleep(800)
  holders.scan()
  assert.equal(got.length, 2)
  assert.equal(calls.debugExit.length, 1)
  assert.ok(await until(() => !pidAlive(s.pid)))
  // A waiter added after the end hears at once.
  let late: any = null
  holders.onExit(s.id, (c: number | null) => { late = c })
  assert.equal(late, 3)
})

test('the first terminal-origin holder with another app saves it', async () => {
  const { holders, calls } = fresh({ app: 'Terminal' })
  const f = await fakeHolder(wire, { meta: { origin: 'terminal', terminal: { app: 'Ghostty' } }, hello: { caps: [] } })
  try {
    holders.scan()
    holders.scan()
    assert.deepEqual(calls.setApp, ['Ghostty'])
  } finally {
    holders.scan()
    await f.stop()
    holders.scan()
  }
})

test('meta files of dead pids and from before boot are deleted with their sockets; unparsable ones are left alone', async () => {
  const { holders } = fresh({ bootAt: Date.now() - 1000 })
  const t = wire.termsDir
  // A dead pid: a process this test started and ended.
  const dead = await fakeHolder(wire, {})
  await dead.killProcess()
  // From before boot: alive pid, but createdAt before the boot time.
  const old = await fakeHolder(wire, { meta: { createdAt: Date.now() - 3_600_000 } })
  const bad = path.join(t, 'aaaaaaaaaa.json')
  fs.writeFileSync(bad, '{not json')
  const nopid = path.join(t, 'bbbbbbbbbb.json')
  fs.writeFileSync(nopid, JSON.stringify({ v: 1, id: 'bbbbbbbbbb' }))
  try {
    assert.ok(fs.existsSync(dead.sockPath))
    holders.scan()
    assert.equal(fs.existsSync(wire.metaPathOf(dead.id)), false)
    assert.equal(fs.existsSync(dead.sockPath), false)
    assert.equal(fs.existsSync(wire.metaPathOf(old.id)), false)
    assert.equal(fs.existsSync(old.sockPath), false)
    assert.equal(fs.existsSync(bad), true)
    assert.equal(fs.existsSync(nopid), true)
    assert.deepEqual(holders.ids(), [])
  } finally {
    fs.rmSync(bad, { force: true })
    fs.rmSync(nopid, { force: true })
    await dead.stop()
    await old.stop()
  }
})

test('an old spec file is deleted and a fresh one is not', () => {
  const { holders } = fresh()
  const oldSpec = path.join(wire.termsDir, 'cccccccccc.spec')
  const newSpec = path.join(wire.termsDir, 'dddddddddd.spec')
  fs.writeFileSync(oldSpec, '{}')
  fs.writeFileSync(newSpec, '{}')
  const t = (Date.now() - 61_000) / 1000
  fs.utimesSync(oldSpec, t, t)
  holders.scan()
  assert.equal(fs.existsSync(oldSpec), false)
  assert.equal(fs.existsSync(newSpec), true)
  fs.rmSync(newSpec, { force: true })
})

test('an older holder (no caps, missing fields) works; a holder not found any more ends with an unknown code', async () => {
  const { holders, calls } = fresh()
  const f = await fakeHolder(wire, { meta: { title: '  Meta title ', childPid: 4242, tty: 2 }, hello: {} })
  try {
    assert.equal(await holders.waitFor(f.id, 2000), true)
    const inf = holders.info(f.id)!
    assert.deepEqual(inf.caps, [])
    assert.deepEqual(inf.state, { cols: 0, rows: 0, title: '', childPid: null, tty: 0, phone: 0, started: false })
    assert.equal(holders.title(f.id), 'Meta title')
    assert.equal(holders.childPid(f.id), 4242)
    let ended: any = null
    holders.onExit(f.id, (c: number | null, t: string | null) => { ended = [c, t] })
    // Its meta file goes; the next scan doesn't find it.
    fs.unlinkSync(wire.metaPathOf(f.id))
    holders.scan()
    assert.deepEqual(ended, [null, null])
    assert.equal(holders.has(f.id), false)
    assert.deepEqual(calls.debugExit, [[f.id, null]])
  } finally {
    await f.stop()
  }
})

test('the control connection closing with the process gone ends it; closing with it alive lets the next ensure reopen', async () => {
  const { holders } = fresh()
  const f = await fakeHolder(wire, { hello: { caps: ['unqueue'] } })
  try {
    holders.ensure(f.id)
    assert.ok(await until(() => holders.info(f.id)?.connected === true))
    // Closed by the holder, process still alive: known, not connected; ensure reopens.
    for (const s of f.socks) s.destroy()
    assert.ok(await until(() => holders.info(f.id)?.connected === false))
    await sleep(700)
    assert.equal(holders.has(f.id), true)
    holders.ensure(f.id)
    assert.ok(await until(() => holders.info(f.id)?.connected === true))
    // A frame the reader rejects closes the connection.
    f.sayRaw(Buffer.from([2, 0xff, 0xff, 0xff, 0xff]))
    assert.ok(await until(() => holders.info(f.id)?.connected === false))
    holders.ensure(f.id)
    assert.ok(await until(() => holders.info(f.id)?.connected === true))
    let code: any = 'not yet'
    holders.onExit(f.id, (c: number | null) => { code = c })
    await f.killProcess()
    for (const s of f.socks) s.destroy()
    assert.ok(await until(() => code !== 'not yet'))
    assert.equal(code, null)
    assert.equal(holders.has(f.id), false)
  } finally {
    await f.stop()
  }
})

test('exit message: code and text, then ignored afterwards; unknown messages and bad JSON are ignored', async () => {
  const { holders, calls } = fresh()
  const f = await fakeHolder(wire, { hello: { caps: ['replace'], title: 'T', cols: 80, rows: 24, started: true } })
  try {
    assert.equal(await holders.waitFor(f.id), true)
    f.say({ t: 'whatever', x: 1 })
    f.sayRaw(wire.packFrame(wire.FRAME_JSON, '{nope'))
    f.sayRaw(wire.packFrame(7, 'unknown type'))
    await sleep(100)
    assert.equal(holders.info(f.id)!.connected, true)
    const got: any[] = []
    holders.onExit(f.id, (c: number | null, t: string | null) => got.push([c, t]))
    f.say({ t: 'exit', code: 5, signal: null, text: 'last screen' })
    assert.ok(await until(() => got.length === 1))
    assert.deepEqual(got, [[5, 'last screen']])
    f.say({ t: 'exit', code: 6 })
    holders.scan()
    await sleep(100)
    assert.deepEqual(got, [[5, 'last screen']])
    // Its meta file is still there and its pid alive (it is shutting down): it isn't known again.
    assert.equal(holders.has(f.id), false)
    assert.deepEqual(calls.debugExit, [[f.id, 5]])
  } finally {
    await f.stop()
  }
})

test('waitFor: false for a holder that never appears, after its time', async () => {
  const { holders } = fresh()
  const t0 = Date.now()
  assert.equal(await holders.waitFor('eeeeeeeeee', 300), false)
  assert.ok(Date.now() - t0 >= 280)
})

test('alive: known, or a live pid', async () => {
  const { holders } = fresh()
  assert.equal(holders.alive('ffffffffff', null), false)
  assert.equal(holders.alive('ffffffffff', process.pid), true)
})
