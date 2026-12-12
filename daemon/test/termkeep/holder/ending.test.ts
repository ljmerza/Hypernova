import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {
  launch, stop, Conn, gone, alive, until, readLog, root, agentEnvFor,
  socketPathOf, metaPathOf, type Holder,
} from './helpers.ts'

async function filesGone(h: Holder): Promise<void> {
  await gone(h.pid)
  assert.equal(fs.existsSync(socketPathOf(h.id)), false, 'socket removed')
  assert.equal(fs.existsSync(metaPathOf(h.id)), false, 'meta removed')
}

test("ending: the agent's exit code reaches everyone once; control's text joins wrapped lines; a late viewer gets exit", async () => {
  const h = await launch({ args: ['--quiet'], cols: 60, rows: 12 })
  const ctl = await Conn.hello(h.id, 'control')
  const tty = await Conn.hello(h.id, 'tty', { cols: 60, rows: 12 })
  const phone = await Conn.hello(h.id, 'phone', { cols: 60, rows: 12 })
  const pre = await Conn.open(h.id) // no hello: control
  await tty.waitRaw('READY')
  const childPid = ctl.lastState()!.childPid
  tty.type('{{wrapexit:3}}')
  const exit = await ctl.waitMsg(m => m.t === 'exit')
  assert.deepEqual(Object.keys(exit).sort(), ['code', 'signal', 't', 'text'])
  assert.equal(exit.code, 3)
  assert.equal(exit.signal, null)
  const want = 'answer: ' + 'w'.repeat(150) + ' end'
  const lines = exit.text.split('\n')
  assert.ok(lines.includes(want), `the wrapped line is joined: ${JSON.stringify(exit.text)}`)
  assert.equal(lines[lines.indexOf(want) + 1], 'last line')
  // The state that went first says the agent ended.
  const st = ctl.msgs.filter(m => m.t === 'state').pop()!
  assert.equal(st.started, false)
  assert.equal(st.childPid, null)
  for (const c of [tty, phone]) {
    const e = await c.waitMsg(m => m.t === 'exit')
    assert.deepEqual(e, { t: 'exit', code: 3, signal: null })
  }
  const pe = await pre.waitMsg(m => m.t === 'exit')
  assert.equal(typeof pe.text, 'string')
  // A viewer joining after the end gets exit, after its snapshot.
  const late = await Conn.open(h.id)
  late.send({ t: 'hello', v: 1, role: 'tty', cols: 60, rows: 12, snapshot: true })
  const le = await late.waitMsg(m => m.t === 'exit')
  assert.equal(le.code, 3)
  const kinds = late.msgs.map(m => m.t)
  assert.deepEqual(kinds.slice(0, 2), ['hello', 'snapshot'])
  assert.ok(kinds.indexOf('exit') > kinds.indexOf('snapshot'))
  assert.equal(late.msgs[0].started, false)
  await Promise.all([ctl, tty, phone, late].map(c => c.waitClosed()))
  for (const c of [ctl, tty, phone, late]) assert.equal(c.msgs.filter(m => m.t === 'exit').length, 1)
  await filesGone(h)
  assert.equal(alive(childPid), false)
  assert.match(readLog(), new RegExp(`\\[${h.id}\\] agent ended: code 3`))
})

test('ending: the exit waits for the emulator, then 400 ms, then the holder is gone 200 ms later', async () => {
  const h = await launch({ args: ['--quiet'] })
  const ctl = await Conn.hello(h.id, 'control')
  ctl.send({ t: 'keys', data: '{{exit:0}}' })
  const t0 = Date.now()
  await ctl.waitMsg(m => m.t === 'exit')
  const tExit = Date.now()
  await ctl.waitClosed()
  const tClosed = Date.now()
  await gone(h.pid)
  const tGone = Date.now()
  // Lower bounds are measured from t0, which is before their cause, so a late reader can't make them look early (it
  // could squeeze tExit and tClosed together). Upper bounds allow for a busy machine.
  assert.ok(tClosed - t0 >= 380, `sockets ended ${tClosed - t0} ms after the exit was asked for`)
  assert.ok(tGone - t0 >= 580, `process gone ${tGone - t0} ms after the exit was asked for`)
  assert.ok(tClosed - tExit < 3000, `sockets ended ${tClosed - tExit} ms after exit`)
  assert.ok(tGone - tClosed < 3000, `process gone ${tGone - tClosed} ms after`)
  assert.ok(tExit - t0 < 5000)
})

test('ending: a signal is reported by number', async () => {
  const h = await launch({ args: ['--quiet'] })
  const ctl = await Conn.hello(h.id, 'control')
  ctl.send({ t: 'keys', data: '{{sig:SIGUSR2}}' })
  const exit = await ctl.waitMsg(m => m.t === 'exit')
  assert.equal(exit.signal, os.constants.signals.SIGUSR2)
  await filesGone(h)
})

test('ending: kill sends the agent SIGHUP', async () => {
  const hup = path.join(root, 'hup-kill')
  const h = await launch({ env: agentEnvFor({ HUP_FILE: hup }) })
  const ctl = await Conn.hello(h.id, 'control')
  const tty = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
  await tty.waitRaw('READY')
  ctl.send({ t: 'kill' })
  const exit = await ctl.waitMsg(m => m.t === 'exit')
  assert.equal(exit.signal, 15) // the stand-in ends itself with SIGTERM once it got SIGHUP
  assert.equal(fs.readFileSync(hup, 'utf8'), 'HUP\n')
  await filesGone(h)
  assert.match(readLog(), new RegExp(`\\[${h.id}\\] ending the session: asked`))
})

test('ending: SIGTERM to the holder ends the session the same way; SIGHUP and SIGINT are ignored', async () => {
  const h = await launch({ args: ['--quiet'] })
  const ctl = await Conn.hello(h.id, 'control')
  process.kill(h.pid, 'SIGHUP')
  process.kill(h.pid, 'SIGINT')
  // Round trips after the signals were sent: had either one killed the holder, it would not answer.
  await ctl.screen()
  await ctl.screen()
  assert.ok(alive(h.pid))
  assert.equal(ctl.msgs.filter(m => m.t === 'exit').length, 0)
  process.kill(h.pid, 'SIGTERM')
  const exit = await ctl.waitMsg(m => m.t === 'exit')
  assert.equal(exit.signal, 1, 'the agent died of SIGHUP')
  await filesGone(h)
  // The session ended once, for SIGTERM: SIGHUP and SIGINT (which came before it) did not end it.
  const ends = readLog().split('\n').filter(l => l.includes(`[${h.id}] ending the session`))
  assert.equal(ends.length, 1, ends.join('\n'))
  assert.match(ends[0], /ending the session: asked \(SIGTERM\)/)
})

test('ending: an agent that ignores SIGHUP is killed 4 s later', async () => {
  const hup = path.join(root, 'hup-ignore')
  const h = await launch({ args: ['--ignore-hup', '--quiet'], env: agentEnvFor({ HUP_FILE: hup }) })
  const ctl = await Conn.hello(h.id, 'control')
  await ctl.waitScreen(t => t.includes('READY'))
  const t0 = Date.now()
  ctl.send({ t: 'kill' })
  await until(() => fs.existsSync(hup), 10000, 'SIGHUP to arrive')
  const exit = await ctl.waitMsg(m => m.t === 'exit', 20000)
  const took = Date.now() - t0
  assert.equal(exit.signal, 9)
  assert.ok(took >= 3900 && took < 9000, `killed after ${took} ms`)
  await filesGone(h)
})

test('ending: kill with no agent running shuts down at once', async () => {
  const h = await launch({ waitForTty: true })
  const ctl = await Conn.hello(h.id, 'control')
  const t0 = Date.now()
  ctl.send({ t: 'kill' })
  await ctl.waitClosed()
  // At once: well before the 1 s + 400 ms an agent's exit would take.
  const took = Date.now() - t0
  assert.ok(took < 1300, `closed after ${took} ms`)
  await filesGone(h)
  assert.equal(ctl.msgs.filter(m => m.t === 'exit').length, 0)
})

test('move: viewers get moved with to and text; control does not; the session ends about 300 ms later', async () => {
  const h = await launch({ args: ['--quiet'] })
  const ctl = await Conn.hello(h.id, 'control')
  const tty = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
  const phone = await Conn.hello(h.id, 'phone', { cols: 80, rows: 24 })
  await tty.waitRaw('READY')
  const t0 = Date.now()
  ctl.send({ t: 'move', to: 'abcdef0123', text: 'carry on there' })
  for (const c of [tty, phone]) {
    const m = await c.waitMsg(x => x.t === 'moved')
    assert.deepEqual(m, { t: 'moved', to: 'abcdef0123', text: 'carry on there' })
  }
  const exit = await ctl.waitMsg(m => m.t === 'exit')
  const took = Date.now() - t0
  assert.ok(took >= 280 && took < 4000, `ended after ${took} ms`)
  assert.equal(exit.signal, 1)
  assert.equal(ctl.msgs.filter(m => m.t === 'moved').length, 0)
  await filesGone(h)
  assert.match(readLog(), new RegExp(`\\[${h.id}\\] ending the session: moved`))
})

test('move: without to or text they are null', async () => {
  const h = await launch({ args: ['--quiet'] })
  const tty = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
  tty.send({ t: 'move', to: 42 })
  const m = await tty.waitMsg(x => x.t === 'moved')
  assert.deepEqual(m, { t: 'moved', to: null, text: null })
  await tty.waitMsg(x => x.t === 'exit')
  await filesGone(h)
})

for (const [form, key] of [['Ctrl+Z', '\x1a'], ['kitty Ctrl+Z', '\x1b[122;5u']] as const) {
  for (const delay of [20, 500]) {
    test(`suspend: ${form} on an agent that stops itself (after ${delay} ms) is continued`, async () => {
      const h = await launch({ args: ['--quiet'], env: agentEnvFor({ STOP_DELAY: String(delay) }) })
      try {
        const tty = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
        await tty.waitRaw('READY')
        const t0 = Date.now()
        tty.type(key)
        await tty.waitRaw('STOPPING')
        await tty.waitRaw('CONTINUED', 10000)
        const took = Date.now() - t0
        assert.ok(took < 5000, `continued after ${took} ms`)
        if (delay > 300) assert.ok(took >= 1100, `the second look (1,200 ms) continued it, at ${took} ms`)
        assert.match(readLog(), new RegExp(`\\[${h.id}\\] the agent was stopped`))
        // It runs again.
        tty.type('{{print:AFTER}}')
        await tty.waitRaw('AFTER')
      } finally {
        await stop(h)
      }
    })
  }
}
