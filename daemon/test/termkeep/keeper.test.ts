import { scratch } from './env.ts'
import { describe, test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import net from 'node:net'
import { execFileSync } from 'node:child_process'
import { metaPathOf, socketPathOf, packJson, specPathOf } from '../../src/termkeep/wire.ts'
import { launch, agentSpec, Client, sleep, until, alive, waitGone, tmpFile, events } from './helpers.ts'

async function replay(data: string, cols: number, rows: number): Promise<string> {
  const x: any = await import('@xterm/headless')
  const T = x.Terminal ?? x.default.Terminal
  const term = new T({ cols, rows, scrollback: 10000, allowProposedApi: true })
  await new Promise<void>(r => term.write(data, r))
  const b = term.buffer.active
  const out: string[] = []
  for (let y = 0; y < b.length; y++) out.push(b.getLine(y).translateToString(true))
  return out.join('\n')
}

async function sizeSeen(c: Client, via: Client, cols: number, rows: number): Promise<void> {
  // `keys` prints the PTY's own size through the stand-in without moving the size anywhere.
  via.send({ t: 'keys', data: 'SIZE\r' })
  await c.output(`SIZE:${cols}x${rows}`)
}

async function stateIs(c: Client, cols: number, rows: number): Promise<void> {
  await until(() => {
    const s = c.lastState()
    return s && s.cols === cols && s.rows === rows
  }, 3000, `state ${cols}x${rows}`)
}

describe('keeper', { concurrency: true }, () => {
  test('meta file, socket mode, spec file gone', async () => {
    const s2 = agentSpec('echo', {}, { terminal: { app: 'kitty' }, sessionId: 'sess-1', origin: 'terminal' })
    const k = await launch(s2)
    assert.equal(fs.existsSync(specPathOf(k.id)), false)
    assert.equal(fs.statSync(socketPathOf(k.id)).mode & 0o777, 0o600)
    const meta = await until(() => {
      try { return JSON.parse(fs.readFileSync(metaPathOf(k.id), 'utf8')) } catch { return null }
    })
    assert.equal(fs.statSync(metaPathOf(k.id)).mode & 0o777, 0o600)
    for (const f of ['v', 'id', 'pid', 'childPid', 'cwd', 'args', 'origin', 'sessionId', 'createdAt', 'terminal', 'title', 'tty', 'phone']) {
      assert.ok(f in meta, f)
    }
    assert.equal(meta.v, 1)
    assert.equal(meta.id, k.id)
    assert.equal(meta.pid, k.pid)
    assert.equal(meta.cwd, scratch)
    assert.deepEqual(meta.args, s2.args)
    assert.equal(meta.origin, 'terminal')
    assert.equal(meta.sessionId, 'sess-1')
    assert.deepEqual(meta.terminal, { app: 'kitty' })
    assert.equal('agent' in meta, false)
    assert.ok(Math.abs(meta.createdAt - Date.now()) < 10000)
    const withChild = await until(() => {
      const m = JSON.parse(fs.readFileSync(metaPathOf(k.id), 'utf8'))
      return typeof m.childPid === 'number' ? m : null
    })
    assert.ok(alive(withChild.childPid))
    // viewer counts follow
    const c = await Client.open(k.id, { role: 'phone', cols: 80, rows: 24, snapshot: false })
    await until(() => JSON.parse(fs.readFileSync(metaPathOf(k.id), 'utf8')).phone === 1)
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('hello, snapshot, then live output with nothing lost during a burst', async () => {
    const k = await launch(agentSpec('echo'))
    const ctl = await Client.open(k.id, { role: 'control' })
    const h = ctl.messages[0]
    assert.deepEqual(h.caps, ['replace', 'mode', 'queued', 'unqueue'])
    assert.equal(h.unicode, '15-graphemes')
    assert.equal(h.v, 1)
    assert.equal(h.id, k.id)
    for (const f of ['cols', 'rows', 'title', 'childPid', 'tty', 'phone', 'started']) assert.ok(f in h, f)
    assert.equal('sessionId' in h, false)
    assert.equal(h.started, true)

    const tty = await Client.open(k.id, { role: 'tty', cols: 100, rows: 30, snapshot: true })
    await tty.output('READY')
    tty.bytes('BURST')
    await tty.output('line 100')
    const phone = await Client.connect(k.id)
    phone.send({ t: 'hello', v: 1, role: 'phone', cols: 100, rows: 30, snapshot: true })
    await until(() => (phone.find('snapshot')?.data ?? '').includes('BURST-DONE') || phone.raw.includes('BURST-DONE'), 10000, 'burst end')
    // hello first, snapshot second; the snapshot comes before any raw output.
    assert.equal(phone.order[0].t, 'hello')
    const snapAt = phone.order.findIndex(m => m.t === 'snapshot')
    const firstRaw = phone.order.findIndex(m => 'raw' in m)
    assert.ok(snapAt > 0 && snapAt < firstRaw)
    // Replay what the phone got into a fresh emulator: it must read as one unbroken run.
    const text = await replay(phone.order[snapAt].data + phone.raw, 100, 30)
    const nums = [...text.matchAll(/^line (\d+)$/gm)].map(m => Number(m[1]))
    assert.ok(nums.length > 1000, `saw ${nums.length}`)
    for (let i = 1; i < nums.length; i++) assert.equal(nums[i], nums[i - 1] + 1, `after line ${nums[i - 1]}`)
    assert.equal(nums[nums.length - 1], 1999)
    // a snapshot of what's on screen already
    const late = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30, snapshot: true })
    const snap = await late.next('snapshot')
    assert.match(snap.data, /BURST-DONE/)
    ctl.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('control is not counted as a viewer', async () => {
    const k = await launch(agentSpec('echo'))
    const ctl = await Client.open(k.id, { role: 'control' })
    const other = await Client.open(k.id, { role: 'bogus' })
    assert.equal(other.messages[0].tty, 0)
    assert.equal(other.messages[0].phone, 0)
    const p = await Client.open(k.id, { role: 'phone', cols: 80, rows: 24 })
    await until(() => ctl.lastState()?.phone === 1 && ctl.lastState()?.tty === 0)
    const t = await Client.open(k.id, { role: 'tty', cols: 80, rows: 24 })
    await until(() => ctl.lastState()?.phone === 1 && ctl.lastState()?.tty === 1)
    t.close()
    p.close()
    await until(() => ctl.lastState()?.phone === 0 && ctl.lastState()?.tty === 0)
    ctl.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('size follows whoever used the screen last', async () => {
    const k = await launch(agentSpec('echo'))
    const ctl = await Client.open(k.id, { role: 'control', cols: 33, rows: 11 })
    await stateIs(ctl, 100, 30)
    const a = await Client.open(k.id, { role: 'tty', cols: 80, rows: 24, snapshot: false })
    await stateIs(ctl, 80, 24)
    await sizeSeen(a, a, 80, 24)

    const p = await Client.open(k.id, { role: 'phone', cols: 60, rows: 20, snapshot: false })
    await sleep(150)
    await stateIs(ctl, 80, 24) // a phone joining a window doesn't take the size
    p.send({ t: 'keys', data: 'x' })
    await sleep(150)
    await stateIs(ctl, 80, 24) // keys (scrolling) don't either
    p.bytes('a')
    await stateIs(ctl, 60, 20) // typing does
    await sizeSeen(a, a, 60, 20)
    p.send({ t: 'resize', cols: 70, rows: 22 })
    await stateIs(ctl, 70, 22) // a phone resizing does
    await sizeSeen(a, a, 70, 22)
    a.send({ t: 'resize', cols: 90, rows: 25 })
    await stateIs(ctl, 90, 25) // a window resize
    await sizeSeen(a, a, 90, 25)
    const b = await Client.open(k.id, { role: 'tty', cols: 120, rows: 40, snapshot: false })
    await stateIs(ctl, 120, 40)
    await sizeSeen(a, a, 120, 40)
    b.close()
    await stateIs(ctl, 90, 25) // back to the previous window
    await sizeSeen(a, a, 90, 25)
    ctl.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('a phone attaching with no window takes the size', async () => {
    const k = await launch(agentSpec('echo'))
    const ctl = await Client.open(k.id, { role: 'control' })
    const p = await Client.open(k.id, { role: 'phone', cols: 50, rows: 15, snapshot: false })
    await stateIs(ctl, 50, 15)
    await sizeSeen(p, p, 50, 15)
    ctl.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('sizes are clamped at both ends', async () => {
    const k = await launch(agentSpec('echo', {}, { cols: 0, rows: 1000 }))
    const ctl = await Client.open(k.id, { role: 'control' })
    assert.equal(ctl.messages[0].cols, 100)
    assert.equal(ctl.messages[0].rows, 300)
    const t = await Client.open(k.id, { role: 'tty', cols: 5, rows: 2 })
    await stateIs(ctl, 20, 6)
    t.send({ t: 'resize', cols: 9999.7, rows: 9999 })
    await stateIs(ctl, 500, 300)
    t.send({ t: 'resize', cols: 'nope', rows: -3 })
    await sleep(100)
    await stateIs(ctl, 500, 300)
    t.send({ t: 'resize', cols: '42.9', rows: 10 })
    await stateIs(ctl, 42, 10)
    await sizeSeen(t, t, 42, 10)
    ctl.send({ t: 'kill' })
    await waitGone(k.pid)
    const k2 = await launch(agentSpec('echo', {}, { cols: 3, rows: -1 }))
    const c2 = await Client.open(k2.id, { role: 'control' })
    assert.equal(c2.messages[0].cols, 20)
    assert.equal(c2.messages[0].rows, 30)
    c2.send({ t: 'kill' })
    await waitGone(k2.pid)
  })

  test('bytes reach the agent; control bytes do not; keys do', async () => {
    const ev = tmpFile('ev')
    const k = await launch(agentSpec('echo', { events: ev }))
    const ctl = await Client.open(k.id, { role: 'control' })
    const t = await Client.open(k.id, { role: 'phone', cols: 80, rows: 24 })
    ctl.bytes('FROMCONTROL')
    await sleep(100)
    t.bytes('FROMPHONE')
    ctl.send({ t: 'keys', data: 'KEYS' })
    ctl.send({ t: 'keys', data: 42 })
    await until(() => events(ev).some(e => e.got?.includes('KEYS')) && events(ev).some(e => e.got?.includes('FROMPHONE')))
    assert.ok(!events(ev).some(e => e.got?.includes('FROMCONTROL')))
    ctl.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('exit: code, unwrapped text for control, files removed, late viewer gets exit', async () => {
    const k = await launch(agentSpec('echo', { longLine: 150 }))
    const ctl = await Client.open(k.id, { role: 'control' })
    const t = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30, snapshot: true })
    await t.output('READY')
    t.bytes('EXIT3')
    const ex = await ctl.next('exit')
    assert.equal(ex.code, 3)
    assert.equal(ex.signal, null)
    assert.equal(ex.fallback, undefined)
    assert.ok(ex.text.split('\n').includes('L'.repeat(150)), ex.text)
    assert.match(ex.text, /last words/)
    const late = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30, snapshot: true })
    const lateExit = await late.next('exit')
    assert.equal(lateExit.code, 3)
    assert.equal('text' in lateExit, false)
    assert.ok(late.order.findIndex(m => m.t === 'snapshot') < late.order.findIndex(m => m.t === 'exit'))
    const tex = await t.next('exit')
    assert.equal('text' in tex, false)
    await waitGone(k.pid)
    assert.equal(fs.existsSync(metaPathOf(k.id)), false)
    assert.equal(fs.existsSync(socketPathOf(k.id)), false)
  })

  test('exit by signal', async () => {
    const k = await launch(agentSpec('echo'))
    const t = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30 })
    await until(async () => (await t.screen()).includes('READY'))
    t.bytes('SIGTERM')
    const ex = await t.next('exit')
    assert.equal(ex.signal, 15)
    await waitGone(k.pid)
  })

  test('an agent that does not exist: 127 with fallback', async () => {
    const k = await launch(agentSpec('echo', {}, { file: '/nonexistent/claude-nope', args: [] }))
    const t = await Client.open(k.id, { role: 'control' }).catch(() => null)
    // It may already have exited by the time we connect; the log has it either way.
    if (t) {
      const ex = await t.next('exit').catch(() => null)
      if (ex) {
        assert.equal(ex.code, 127)
        assert.equal(ex.fallback, true)
        assert.match(ex.note, /^Starting the agent failed: /)
      }
    }
    await waitGone(k.pid)
    const w = agentSpec('echo', {}, { file: 'no-such-program-xyz', args: [], waitForTty: true })
    const k2 = await launch(w)
    const t2 = await Client.open(k2.id, { role: 'tty', cols: 80, rows: 24, snapshot: true })
    const ex2 = await t2.next('exit')
    assert.equal(ex2.code, 127)
    assert.equal(ex2.signal, null)
    assert.equal(ex2.fallback, true)
    assert.match(ex2.note, /^Starting the agent failed: /)
    await waitGone(k2.pid)
  })

  test('kill and SIGTERM end the agent with SIGHUP', async () => {
    const ev1 = tmpFile('ev')
    const k1 = await launch(agentSpec('echo', { events: ev1 }))
    const c1 = await Client.open(k1.id, { role: 'control' })
    await until(async () => (await c1.screen()).includes('READY'))
    c1.send({ t: 'kill' })
    const e1 = await c1.next('exit')
    assert.equal(e1.code, 129)
    assert.ok(events(ev1).some(e => e.hup))
    await waitGone(k1.pid)

    const ev2 = tmpFile('ev')
    const k2 = await launch(agentSpec('echo', { events: ev2 }))
    const c2 = await Client.open(k2.id, { role: 'control' })
    await until(async () => (await c2.screen()).includes('READY'))
    process.kill(k2.pid, 'SIGTERM')
    await c2.next('exit')
    assert.ok(events(ev2).some(e => e.hup))
    await waitGone(k2.pid)
    assert.equal(fs.existsSync(metaPathOf(k2.id)), false)
  })

  test('an agent ignoring SIGHUP is killed after 4 seconds', async () => {
    const ev = tmpFile('ev')
    const k = await launch(agentSpec('echo', { events: ev, ignoreHup: true }))
    const c = await Client.open(k.id, { role: 'control' })
    await until(async () => (await c.screen()).includes('READY'))
    const t0 = Date.now()
    c.send({ t: 'kill' })
    await until(() => events(ev).some(e => e.hup))
    const ex = await c.next('exit', undefined, 8000)
    const took = Date.now() - t0
    assert.equal(ex.signal, 9)
    assert.ok(took > 3700 && took < 6000, `took ${took}`)
    await waitGone(k.pid)
  })

  test('move: viewers get moved, the keeper ends about 300 ms later', async () => {
    const k = await launch(agentSpec('echo'))
    const ctl = await Client.open(k.id, { role: 'control' })
    const t = await Client.open(k.id, { role: 'tty', cols: 80, rows: 24 })
    const p = await Client.open(k.id, { role: 'phone', cols: 80, rows: 24 })
    const t0 = Date.now()
    ctl.send({ t: 'move', to: 'abcdef0123', text: 'went on' })
    const m = await t.next('moved')
    assert.deepEqual(m, { t: 'moved', to: 'abcdef0123', text: 'went on' })
    assert.deepEqual(await p.next('moved'), { t: 'moved', to: 'abcdef0123', text: 'went on' })
    await ctl.next('exit')
    const took = Date.now() - t0
    assert.ok(took >= 280 && took < 1500, `took ${took}`)
    assert.equal(ctl.find('moved'), undefined)
    await waitGone(k.pid)

    const k2 = await launch(agentSpec('echo'))
    const t2 = await Client.open(k2.id, { role: 'tty', cols: 80, rows: 24 })
    t2.send({ t: 'move', to: null, text: 42 })
    assert.deepEqual(await t2.next('moved'), { t: 'moved', to: null, text: null })
    await waitGone(k2.pid)
  })

  test('waitForTty: starts when a window attaches', async () => {
    const k = await launch(agentSpec('echo', {}, { waitForTty: true }))
    const ctl = await Client.open(k.id, { role: 'control' })
    assert.equal(ctl.messages[0].started, false)
    assert.equal(ctl.messages[0].childPid, null)
    const r = await ctl.request({ t: 'paste', text: 'hi' }, 'pasted')
    assert.deepEqual({ ...r, id: undefined }, { t: 'pasted', id: undefined, ok: false, reason: 'not_started' })
    const ru = await ctl.request({ t: 'unqueue' }, 'pasted')
    assert.equal(ru.reason, 'not_started')
    const rm = await ctl.request({ t: 'mode', mode: 'plan' }, 'moded')
    assert.equal(rm.reason, 'not_started')
    const p = await Client.open(k.id, { role: 'phone', cols: 80, rows: 24 })
    await sleep(200)
    assert.equal(ctl.lastState().started, false)
    const t = await Client.open(k.id, { role: 'tty', cols: 80, rows: 24, snapshot: true })
    await until(() => ctl.lastState()?.started === true && typeof ctl.lastState()?.childPid === 'number')
    await t.output('READY')
    p.close()
    ctl.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('waitForTty: never attached, gives up after 6 seconds', async () => {
    const k = await launch(agentSpec('echo', {}, { waitForTty: true }))
    const t0 = Date.now() // the meta file (what launch waits for) is written just before the 6 s timer starts
    await waitGone(k.pid, 10000)
    const took = Date.now() - t0
    assert.ok(took > 5500 && took < 7500, `took ${took}`)
    assert.equal(fs.existsSync(metaPathOf(k.id)), false)
  })

  test('screen and title', async () => {
    const k = await launch(agentSpec('echo', { title: '  ✳  ~/proj thing ' }))
    const ctl = await Client.open(k.id, { role: 'control' })
    await until(() => ctl.lastState()?.title === '~/proj thing')
    const s = await until(async () => { const x = await ctl.screen(); return x.includes('READY') ? x : '' })
    assert.match(s, /^ARGS:\[\]\nREADY 100x30$/m)
    assert.equal(ctl.find('screen').title, '~/proj thing')
    const p = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30 })
    p.bytes('TITLE')
    await until(() => ctl.lastState()?.title === 'Fancy title')
    ctl.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('a client that stops reading is dropped; others go on', { timeout: 120000 }, async () => {
    const k = await launch(agentSpec('echo'))
    const reader = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30 })
    const stuck = net.connect(socketPathOf(k.id))
    await new Promise(r => stuck.once('connect', r))
    stuck.write(packJson({ t: 'hello', v: 1, role: 'phone', cols: 100, rows: 30 }))
    stuck.pause()
    await until(() => reader.lastState()?.phone === 2)
    reader.send({ t: 'keys', data: 'FLOOD' })
    await reader.output('FLOOD-DONE', 100000)
    await until(() => reader.lastState()?.phone === 1, 5000, 'stuck client dropped')
    stuck.destroy()
    reader.send({ t: 'keys', data: 'still here' })
    await reader.output('still here')
    reader.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('Ctrl+Z: a stopped agent is continued', async () => {
    const k = await launch(agentSpec('echo'))
    const t = await Client.open(k.id, { role: 'tty', cols: 80, rows: 24, snapshot: true })
    await t.output('READY')
    const pid = t.messages[0].childPid
    const t0 = Date.now()
    t.bytes('\x1a')
    await until(() => {
      try { return execFileSync('/bin/ps', ['-o', 'stat=', '-p', String(pid)], { encoding: 'utf8' }).trim().startsWith('T') } catch { return false }
    }, 1000, 'stopped').catch(() => {})
    await t.output('CONT', 2000)
    assert.ok(Date.now() - t0 < 1600)
    // the kitty keyboard form of Ctrl+Z
    await sleep(200)
    const before = t.raw.split('CONT').length
    const t1 = Date.now()
    t.bytes('\x1b[122;5u')
    await until(() => t.raw.split('CONT').length > before, 2500, 'continued again')
    assert.ok(Date.now() - t1 < 1600)
    t.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('a bad frame drops only that connection', async () => {
    const k = await launch(agentSpec('echo'))
    const ok = await Client.open(k.id, { role: 'phone', cols: 80, rows: 24 })
    const bad = net.connect(socketPathOf(k.id))
    await new Promise(r => bad.once('connect', r))
    const head = Buffer.from([2, 0xff, 0xff, 0xff, 0xff])
    bad.write(head)
    await new Promise(r => bad.once('close', r))
    const junk = await Client.connect(k.id)
    junk.sock.write(Buffer.concat([Buffer.from([2, 0, 0, 0, 3]), Buffer.from('{{{'), Buffer.from([9, 0, 0, 0, 1, 0])]))
    junk.send({ t: 'hello', v: 1, role: 'control' })
    await junk.next('hello')
    ok.bytes('alive?')
    await ok.output('alive?')
    ok.send({ t: 'kill' })
    await waitGone(k.pid)
  })
})
