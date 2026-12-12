import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import {
  launch, stop, Conn, gone, alive, until, readLog, agent, cwdDir, logsDir,
  socketPathOf, metaPathOf, specPathOf,
} from './helpers.ts'

test('start-up: spec deleted, socket 0600, meta complete, title, log line', async () => {
  const h = await launch({
    args: ['--quiet'], origin: 'terminal', sessionId: 'sess-1', terminal: { app: 'iTerm', socket: null },
  })
  try {
    assert.equal(fs.existsSync(specPathOf(h.id)), false, 'the spec file is deleted')
    const st = fs.statSync(socketPathOf(h.id))
    assert.ok(st.isSocket())
    assert.equal(st.mode & 0o777, 0o600)
    const c = await Conn.hello(h.id, 'control')
    const hello = c.msgs[0]
    await until(() => {
      const m = JSON.parse(fs.readFileSync(metaPathOf(h.id), 'utf8'))
      return m.childPid === hello.childPid && m.childPid !== null
    }, 10000, 'the meta file with the agent pid')
    const meta = JSON.parse(fs.readFileSync(metaPathOf(h.id), 'utf8'))
    assert.deepEqual(Object.keys(meta).sort(), [
      'args', 'childPid', 'createdAt', 'cwd', 'id', 'origin', 'phone', 'pid', 'sessionId', 'terminal', 'title', 'tty', 'v',
    ])
    assert.equal(meta.v, 1)
    assert.equal(meta.id, h.id)
    assert.equal(meta.pid, h.pid)
    assert.equal(typeof meta.childPid, 'number')
    assert.equal(meta.cwd, cwdDir)
    assert.deepEqual(meta.args, ['--quiet'])
    assert.equal(meta.origin, 'terminal')
    assert.equal(meta.sessionId, 'sess-1')
    assert.ok(Math.abs(meta.createdAt - Date.now()) < 30_000)
    assert.deepEqual(meta.terminal, { app: 'iTerm', socket: null })
    assert.equal(meta.title, '')
    assert.equal(meta.tty, 0)
    assert.equal(meta.phone, 0)
    assert.equal(fs.statSync(metaPathOf(h.id)).mode & 0o777, 0o600)

    // Only where /proc exists (Linux): a Mac has none, and its process title isn't seen the same way.
    if (fs.existsSync('/proc')) {
      const cmdline = fs.readFileSync(`/proc/${h.pid}/cmdline`, 'utf8')
      assert.ok(cmdline.startsWith(`hn-keeper ${h.id}`), `process title: ${JSON.stringify(cmdline)}`)
    }

    const log = readLog()
    assert.match(log, new RegExp(`^\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z \\[${h.id}\\] \\S`, 'm'))
    c.close()
  } finally {
    await stop(h)
  }
})

test('start-up: the meta file of a terminal without terminal info, and the log file mode', async () => {
  const h = await launch({ terminal: undefined as any })
  try {
    const meta = JSON.parse(fs.readFileSync(metaPathOf(h.id), 'utf8'))
    assert.deepEqual(meta.terminal, { app: null })
    assert.equal(meta.agent, undefined)
    const logFile = path.join(logsDir, 'terminals.log')
    assert.equal(fs.statSync(logFile).mode & 0o777, 0o600)
  } finally {
    await stop(h)
  }
})

for (const [file, words] of [
  [path.join(cwdDir, 'no', 'such-agent'), `${path.join(cwdDir, 'no', 'such-agent')}: no such program`],
  ['./missing-agent', './missing-agent: no such program'],
  ['no-such-agent-xyz', 'no-such-agent-xyz: not found'],
] as const) {
  test(`start-up: a missing program (${file}) ends with 127 and fallback`, async () => {
    const h = await launch({ file, waitForTty: true })
    const ctl = await Conn.hello(h.id, 'control')
    const tty = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    for (const c of [tty, ctl]) {
      const exit = await c.waitMsg(m => m.t === 'exit')
      assert.equal(exit.code, 127)
      assert.equal(exit.signal, null)
      assert.equal(exit.fallback, true)
      assert.equal(exit.note, `Starting the agent failed: ${words}`)
      assert.equal('text' in exit, c === ctl)
    }
    assert.equal(tty.msgs.filter(m => m.t === 'exit').length, 1)
    await gone(h.pid)
    assert.equal(fs.existsSync(socketPathOf(h.id)), false)
    assert.equal(fs.existsSync(metaPathOf(h.id)), false)
  })
}

test('start-up: a file that is there but not executable is no such program; PATH lookup finds bare names', async () => {
  const plain = path.join(cwdDir, 'not-exec')
  fs.writeFileSync(plain, 'hello', { mode: 0o644 })
  const h = await launch({ file: plain })
  const c = await Conn.hello(h.id, 'control')
  const exit = await c.waitMsg(m => m.t === 'exit')
  assert.equal(exit.note, `Starting the agent failed: ${plain}: no such program`)
  await gone(h.pid)

  // A bare name found through the spec's PATH.
  const bin = path.dirname(agent('basic'))
  const h2 = await launch({ file: 'basic', env: { PATH: `/nowhere:${bin}`, HOME: process.env.HOME as string } })
  try {
    const c2 = await Conn.hello(h2.id, 'phone', { cols: 80, rows: 24 })
    await c2.waitRaw('READY')
    assert.equal(c2.lastState()?.started, true)
  } finally {
    await stop(h2)
  }
})

test('start-up: an unreadable spec file is still deleted and the holder exits', async () => {
  const { spawn } = await import('node:child_process')
  const { keeperScript } = await import('../../../src/termkeep/wire.ts')
  const bad = specPathOf('badspec0001')
  fs.writeFileSync(bad, '{not json', { mode: 0o600 })
  const child = spawn(process.execPath, [keeperScript, bad], { stdio: 'ignore' })
  const code = await new Promise<number | null>(r => child.on('exit', c => r(c)))
  assert.equal(code, 1)
  assert.equal(fs.existsSync(bad), false)
})

test('waitForTty: the agent starts when a window joins, not before', async () => {
  const h = await launch({ waitForTty: true })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    assert.equal(ctl.msgs[0].started, false)
    assert.equal(ctl.msgs[0].childPid, null)
    const phone = await Conn.hello(h.id, 'phone', { cols: 80, rows: 24 })
    // The phone's hello was handled (it was answered), and the agent would start while handling it: a later answer on
    // the same connection comes after any state that said so.
    await phone.screen()
    assert.equal(phone.lastState()?.started, false)
    assert.ok(!phone.msgs.some(m => m.started === true))
    const tty = await Conn.hello(h.id, 'tty', { cols: 90, rows: 25 })
    await tty.waitRaw('READY')
    const st = await ctl.waitMsg(m => m.t === 'state' && m.started === true)
    assert.equal(typeof st.childPid, 'number')
    assert.ok(alive(st.childPid))
  } finally {
    await stop(h)
  }
})

test('waitForTty: with no window the holder gives up after 6 s', async () => {
  const t0 = Date.now()
  const h = await launch({ waitForTty: true })
  const c = await Conn.hello(h.id, 'phone', { cols: 80, rows: 24 })
  await c.waitClosed(20000)
  await gone(h.pid)
  const took = Date.now() - t0
  // t0 is before the holder started, so this can't look early; late is allowed on a busy machine.
  assert.ok(took >= 5900 && took < 15000, `took ${took} ms`)
  assert.equal(fs.existsSync(socketPathOf(h.id)), false)
  assert.equal(fs.existsSync(metaPathOf(h.id)), false)
  assert.match(readLog(), new RegExp(`\\[${h.id}\\] no window came`))
})

test('start-up: a stale file where the socket goes is removed first', async () => {
  const { freshKeeperId, codexBridgePathOf } = await import('../../../src/termkeep/wire.ts')
  const id = freshKeeperId()
  fs.writeFileSync(socketPathOf(id), 'stale')
  fs.writeFileSync(codexBridgePathOf(id), 'stale')
  const h = await launch({ id, agent: 'codex', codexSocket: path.join(cwdDir, 'nobody.sock') })
  try {
    assert.ok(fs.statSync(socketPathOf(id)).isSocket())
    assert.ok(fs.statSync(codexBridgePathOf(id)).isSocket())
    const c = await Conn.hello(id, 'control')
    assert.equal(c.msgs[0].id, id)
  } finally {
    await stop(h)
  }
})

test('start-up: when it cannot listen, it logs that and exits', async () => {
  const { freshKeeperId } = await import('../../../src/termkeep/wire.ts')
  const id = freshKeeperId()
  const where = socketPathOf(id)
  fs.mkdirSync(where)
  fs.writeFileSync(path.join(where, 'keep'), 'x') // a folder that can't be removed or listened on
  const h = await launch({ id }, false)
  await gone(h.pid)
  assert.equal(fs.existsSync(specPathOf(id)), false)
  assert.equal(fs.existsSync(metaPathOf(id)), false)
  assert.match(readLog(), new RegExp(`\\[${id}\\] could not listen`))
  fs.rmSync(where, { recursive: true })
})

test("start-up: when Codex's bridge can't start, it logs that and exits", async () => {
  const { freshKeeperId, codexBridgePathOf } = await import('../../../src/termkeep/wire.ts')
  const id = freshKeeperId()
  const where = codexBridgePathOf(id)
  fs.mkdirSync(where)
  fs.writeFileSync(path.join(where, 'keep'), 'x')
  const h = await launch({ id, agent: 'codex', codexSocket: path.join(cwdDir, 'nobody.sock') }, false)
  await gone(h.pid)
  assert.equal(fs.existsSync(socketPathOf(id)), false, 'never listened')
  assert.match(readLog(), new RegExp(`\\[${id}\\] could not start the Codex bridge`))
  fs.rmSync(where, { recursive: true })
})
