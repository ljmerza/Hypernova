import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { test } from 'node:test'
import assert from 'node:assert/strict'
import net from 'node:net'
import { createRequire } from 'node:module'
import { launch, stop, Conn, sleep, until, readLog, socketPathOf } from './helpers.ts'
import { packJson } from '../../../src/termkeep/wire.ts'

const require = createRequire(import.meta.url)

test('hello: caps exactly, a real unicode version, the state, ahead of everything else', async () => {
  const h = await launch()
  try {
    const c = await Conn.open(h.id)
    c.send({ t: 'hello', v: 1, role: 'phone', cols: 81, rows: 25, snapshot: true })
    await c.waitMsg(m => m.t === 'snapshot')
    const first = c.items[0]
    assert.equal(first.kind, 'json')
    const hello = (first as any).msg
    assert.equal(hello.t, 'hello')
    assert.equal(hello.v, 1)
    assert.equal(hello.id, h.id)
    assert.deepEqual(hello.caps, ['replace', 'mode', 'queued', 'unqueue'])
    assert.equal(hello.unicode, '15-graphemes')
    assert.deepEqual(Object.keys(hello), ['t', 'v', 'id', 'caps', 'unicode', 'cols', 'rows', 'title', 'childPid', 'tty', 'phone', 'started'])
    assert.equal(hello.started, true)
    assert.equal(typeof hello.childPid, 'number')
    assert.equal(hello.phone, 1)
    assert.equal(hello.tty, 0)
    // The state that follows has the fields in order and the phone's size (it is alone).
    const st = await c.waitMsg(m => m.t === 'state')
    assert.deepEqual(Object.keys(st), ['t', 'cols', 'rows', 'title', 'childPid', 'tty', 'phone', 'started'])
    assert.equal(st.cols, 81)
    assert.equal(st.rows, 25)
    // Only the first hello counts.
    c.send({ t: 'hello', v: 1, role: 'tty', cols: 90, rows: 30 })
    // Messages on one connection are handled in order: once the screen answer is here, the second hello was handled.
    await c.screen()
    assert.equal(c.msgs.filter(m => m.t === 'hello').length, 1)
    const ctl = await Conn.hello(h.id, 'control')
    assert.equal(ctl.msgs[0].phone, 1)
    assert.equal(ctl.msgs[0].tty, 0)
    c.close()
  } finally {
    await stop(h)
  }
})

test('hello: a snapshot of the screen, then live output, nothing lost, doubled or reordered during a burst', async () => {
  const h = await launch({ args: ['--quiet'], cols: 60, rows: 20 })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    const starter = await Conn.hello(h.id, 'phone', { cols: 60, rows: 20 })
    await starter.waitRaw('READY')
    // Something already on screen before the joiner comes.
    starter.type('{{print:BEFORE-JOIN\\n}}')
    await starter.waitRaw('BEFORE-JOIN')
    const N = 60000
    starter.type(`{{burst:${N}}}`)
    await starter.waitRaw('L0000100')
    const joiner = await Conn.open(h.id)
    joiner.send({ t: 'hello', v: 1, role: 'phone', cols: 60, rows: 20, snapshot: true })
    await joiner.waitRaw('DONE', 30000)
    // Order: hello, snapshot, then everything else.
    assert.equal(joiner.items[0].kind, 'json')
    assert.equal((joiner.items[0] as any).msg.t, 'hello')
    assert.equal(joiner.items[1].kind, 'json')
    assert.equal((joiner.items[1] as any).msg.t, 'snapshot')
    assert.equal(joiner.msgs.filter(m => m.t === 'snapshot').length, 1)
    const snap = (joiner.items[1] as any).msg.data as string
    const live = joiner.raw
    assert.ok(snap.length > 0)
    // Replay snapshot + live output in a terminal of the same size: the numbers must run without a gap or a repeat.
    const { Terminal } = require('@xterm/headless')
    const t = new Terminal({ cols: 60, rows: 20, scrollback: 100000, allowProposedApi: true })
    await new Promise<void>(r => t.write(snap + live, r))
    const b = t.buffer.active
    const nums: number[] = []
    for (let y = 0; y < b.length; y++) {
      const m = /^L(\d{7})$/.exec(b.getLine(y).translateToString(true))
      if (m) nums.push(Number(m[1]))
    }
    assert.equal(nums[nums.length - 1], N)
    for (let i = 1; i < nums.length; i++) assert.equal(nums[i], nums[i - 1] + 1, `line ${nums[i - 1]} followed by ${nums[i]}`)
    // The snapshot carried the joining moment: the live part starts where the snapshot ends.
    const snapNums = [...snap.matchAll(/L(\d{7})/g)].map(m => Number(m[1]))
    const liveNums = [...live.matchAll(/L(\d{7})/g)].map(m => Number(m[1]))
    assert.ok(snapNums.length > 0 && liveNums.length > 0, 'joined during the burst')
    // (A line may be cut between the snapshot and the first live frame, so the next whole number is one or two on.)
    assert.ok(liveNums[0] - snapNums[snapNums.length - 1] <= 2)
    // A phone's snapshot holds at most 2,000 lines of scrollback plus the screen.
    assert.ok(snapNums.length <= 2000 + 20, `${snapNums.length} lines in the snapshot`)
    ctl.close()
  } finally {
    await stop(h)
  }
})

test("hello: a window's snapshot keeps 5,000 lines, a phone's 2,000; control gets none", async () => {
  const h = await launch({ args: ['--quiet'], cols: 40, rows: 10 })
  try {
    const p = await Conn.hello(h.id, 'phone', { cols: 40, rows: 10 })
    p.type('{{burst:8000}}')
    await p.waitRaw('DONE', 20000)
    const w = await Conn.hello(h.id, 'tty', { cols: 40, rows: 10, snapshot: true })
    const ph = await Conn.hello(h.id, 'phone', { cols: 40, rows: 10, snapshot: true })
    const ctl = await Conn.hello(h.id, 'control', { snapshot: true })
    const ws = (await w.waitMsg(m => m.t === 'snapshot')).data as string
    const ps = (await ph.waitMsg(m => m.t === 'snapshot')).data as string
    const count = (s: string): number => [...s.matchAll(/L\d{7}/g)].length
    assert.ok(count(ws) >= 5000 && count(ws) <= 5010, `window: ${count(ws)}`)
    assert.ok(count(ps) >= 2000 && count(ps) <= 2010, `phone: ${count(ps)}`)
    // A snapshot would come before the answer to a later request on the same connection.
    await ctl.screen()
    assert.equal(ctl.msgs.filter(m => m.t === 'snapshot').length, 0)
  } finally {
    await stop(h)
  }
})

test('roles: control is not counted and gets no output; viewers get it; unknown roles are control', async () => {
  const h = await launch()
  try {
    const ctl = await Conn.hello(h.id, 'control')
    const odd = await Conn.hello(h.id, 'weird')
    const pre = await Conn.open(h.id) // never says hello: a control client
    const tty = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    const phone = await Conn.hello(h.id, 'phone', { cols: 80, rows: 24 })
    const st = await ctl.waitMsg(m => m.t === 'state' && m.phone === 1 && m.tty === 1)
    assert.equal(st.tty, 1)
    tty.type('{{print:FOR-VIEWERS}}')
    await tty.waitRaw('FOR-VIEWERS')
    await phone.waitRaw('FOR-VIEWERS')
    // The output reached the viewers, so it was sent to everyone it goes to; a later answer on each connection comes
    // after anything sent to it before.
    for (const c of [ctl, odd, pre]) await c.screen()
    for (const c of [ctl, odd, pre]) assert.equal(c.items.filter(i => i.kind === 'raw').length, 0)
    // Clients without hello still get state.
    const preSt = await pre.waitMsg(m => m.t === 'state' && m.tty === 1 && m.phone === 1)
    assert.equal(preSt.tty, 1)
    assert.equal(ctl.lastState()?.tty, 1)
    assert.equal(ctl.lastState()?.phone, 1)
    phone.close()
    const after = await ctl.nextMsg(m => m.t === 'state')
    assert.equal(after.phone, 0)
  } finally {
    await stop(h)
  }
})

test('keystrokes: from viewers they reach the agent, from control not; keys reaches it and does not take the size', async () => {
  const h = await launch({ cols: 100, rows: 30 })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    const tty = await Conn.hello(h.id, 'tty', { cols: 90, rows: 28 })
    const phone = await Conn.hello(h.id, 'phone', { cols: 50, rows: 20 })
    // The window took the size; the phone only watches.
    await ctl.waitMsg(m => m.t === 'state' && m.phone === 1 && m.tty === 1 && m.cols === 90 && m.rows === 28)
    const fromState = ctl.msgs.length
    await tty.waitRaw('READY')
    ctl.type('from-control')
    tty.type('from-window ✓')
    await tty.waitRaw('IN<"from-window ✓">')
    phone.send({ t: 'keys', data: 'from-keys' })
    await tty.waitRaw('IN<"from-keys">')
    phone.send({ t: 'keys', data: 42 })
    ctl.send({ t: 'keys', data: 'ctl-keys' })
    await tty.waitRaw('IN<"ctl-keys">')
    // The agent reads its input in order: anything written to it before ctl-keys was reported before it. And the
    // holder sends state as it handles a message, so a size taken by the phone's keys would be here by now.
    const inputs = [...tty.raw.matchAll(/IN<("(?:[^"\\]|\\.)*")>/g)].map(m => JSON.parse(m[1]) as string)
    assert.ok(!inputs.some(i => i.includes('from-control')), `control's bytes reached the agent: ${JSON.stringify(inputs)}`)
    assert.ok(!inputs.some(i => i.includes('42')), `a non-string keys reached the agent: ${JSON.stringify(inputs)}`)
    for (const m of ctl.msgs.slice(fromState).filter(m => m.t === 'state')) {
      assert.equal(m.cols, 90, 'keys did not take the size')
      assert.equal(m.rows, 28)
    }
    // The phone typing raw bytes does take it.
    phone.type('p')
    const s2 = await ctl.waitMsg(m => m.t === 'state' && m.cols === 50)
    assert.equal(s2.rows, 20)
  } finally {
    await stop(h)
  }
})

test("the terminal's own answers: the emulator answers while no viewer is attached, not while one is", async () => {
  const h = await launch()
  try {
    const ctl = await Conn.hello(h.id, 'control')
    ctl.send({ t: 'keys', data: '{{ask}}' })
    await until(async () => (await ctl.screen()).text.includes('IN<"\\u001b[?1;2c">'), 10000, 'the emulator to answer')
    const tty = await Conn.hello(h.id, 'tty', { cols: 100, rows: 30 })
    ctl.send({ t: 'keys', data: '{{ask}}' })
    await tty.waitRaw('\x1b[c')
    // Two markers, printed as MARK1 / MARK2 (the agent's echo of the keys shows \x41, not A). When MARK1 is on the
    // screen, the emulator has read the question before it, so an answer would have been written to the agent by
    // then; MARK2 is typed after that, so the agent would report the answer before printing MARK2.
    ctl.send({ t: 'keys', data: '{{print:M\\x41RK1\\n}}' })
    await ctl.waitScreen(t => t.split('\n').includes('MARK1'), 10000, 'MARK1')
    ctl.send({ t: 'keys', data: '{{print:M\\x41RK2\\n}}' })
    const text = await ctl.waitScreen(t => t.split('\n').includes('MARK2'), 10000, 'MARK2')
    assert.equal(text.split('IN<"\\u001b[?1;2c">').length - 1, 1, 'the emulator did not answer while a window was there')
  } finally {
    await stop(h)
  }
})

test('screen and the title rule', async () => {
  const h = await launch({ cols: 60, rows: 10 })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    ctl.send({ t: 'keys', data: '{{print:\\x1b[2J\\x1b[Hfirst row   \\nsecond}}' })
    // The whole text, not only its last word (the agent's echo of the keys holds the word too, before the print).
    const s = await ctl.waitScreen(t => {
      const l = t.split('\n')
      return l[0].startsWith('first row') && l[1] === 'second'
    }, 10000, 'both printed rows')
    // Change 2: spaces the program wrote stay; only cells never written to are dropped.
    assert.ok(s.includes('first row   \n'), 'written trailing spaces kept')
    assert.ok(s.split('\n').every(l => !/^first row {4,}/.test(l)), 'never-written cells dropped')
    assert.equal(s.split('\n').length, 10, 'one line per visible row')
    const cases: [string, string][] = [
      ['✳ Fix the login form', 'Fix the login form'],
      ['~/src/app', '~/src/app'],
      ['  ** _private thing  ', '_private thing'],
      ['⠂ ✳  .hidden/dir', '.hidden/dir'],
      ['/usr/bin', '/usr/bin'],
      ['…   ', ''],
      ['Ünïcode ok', 'Ünïcode ok'],
    ]
    for (const [raw, want] of cases) {
      const n = ctl.msgs.length
      ctl.send({ t: 'keys', data: `{{title:${raw}}}` })
      // Every case's title differs from the one before, so a state with it comes.
      await ctl.wait(() => ctl.msgs.slice(n).find(m => m.t === 'state' && m.title === want), 10000, `title ${JSON.stringify(want)}`)
      const scr = await ctl.screen()
      assert.equal(scr.title, want)
    }
    // The title reaches the meta file.
    ctl.send({ t: 'keys', data: '{{title:✳ Meta title}}' })
    await ctl.nextMsg(m => m.t === 'state' && m.title === 'Meta title')
    const fs = await import('node:fs')
    const { metaPathOf } = await import('./helpers.ts')
    await until(() => JSON.parse(fs.readFileSync(metaPathOf(h.id), 'utf8')).title === 'Meta title', 10000, 'meta title')
  } finally {
    await stop(h)
  }
})

test('the meta file is written once for a run of changes, about 250 ms later', async () => {
  const fs = await import('node:fs')
  const { metaPathOf } = await import('./helpers.ts')
  const h = await launch()
  try {
    const ctl = await Conn.hello(h.id, 'control')
    const p = await Conn.hello(h.id, 'phone', { cols: 70, rows: 20 })
    await p.waitRaw('READY')
    const file = metaPathOf(h.id)
    const readMeta = (): Record<string, any> => { try { return JSON.parse(fs.readFileSync(file, 'utf8')) } catch { return {} } }
    // Everything so far is in the file: nothing else is due to be written.
    await until(() => readMeta().phone === 1, 10000, 'the phone in the meta file')
    const before = fs.statSync(file).mtimeMs
    const t0 = Date.now()
    // A run of changes: two titles, typed at once.
    ctl.send({ t: 'keys', data: '{{title:one}}{{title:two}}' })
    await until(() => fs.statSync(file).mtimeMs !== before, 10000, 'the meta file to change', 5)
    const took = Date.now() - t0
    // Never early; late is allowed on a busy machine.
    assert.ok(took >= 200 && took < 3000, `meta written after ${took} ms`)
    const m1 = fs.statSync(file).mtimeMs
    // The one write already had the last title.
    await until(() => readMeta().title === 'two', 10000, 'the title in the meta file')
    // No more changes are made, so nothing more is due. (Slowness can only hide a second write here, never invent one.)
    await sleep(500)
    assert.equal(fs.statSync(file).mtimeMs, m1, 'written once')
    const meta = readMeta()
    assert.equal(meta.title, 'two')
    assert.equal(meta.phone, 1)
    p.close()
  } finally {
    await stop(h)
  }
})

test('a client that stops reading is dropped and the others go on', { timeout: 270_000 }, async () => {
  const h = await launch({ args: ['--quiet'], cols: 100, rows: 30 })
  try {
    const good = await Conn.hello(h.id, 'phone', { cols: 100, rows: 30 })
    // The slow one: says hello and then never reads.
    const slow = net.connect(socketPathOf(h.id))
    await new Promise(r => slow.once('connect', r))
    slow.on('error', () => {})
    slow.write(packJson({ t: 'hello', v: 1, role: 'phone', cols: 100, rows: 30 }))
    let slowClosed = false
    slow.on('close', () => { slowClosed = true })
    await good.waitMsg(m => m.t === 'state' && m.phone === 2, 10000, 'the slow phone to be counted')
    slow.pause()
    good.type('{{flood:48}}')
    await good.waitRaw('FLOODED', 240_000)
    // The holder dropped it: once it reads again, it finds its end.
    slow.resume()
    await until(() => slowClosed, 15000, 'the slow client to be dropped')
    assert.match(readLog(), new RegExp(`\\[${h.id}\\] client \\d+ \\(phone\\) stopped reading`))
    good.type('{{print:STILL-HERE}}')
    await good.waitRaw('STILL-HERE')
    const st = await good.waitMsg(m => m.t === 'state' && m.phone === 1)
    assert.equal(st.phone, 1)
  } finally {
    await stop(h)
  }
})

test('a bad frame closes only that connection', async () => {
  const h = await launch()
  try {
    const good = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    const bad = await Conn.hello(h.id, 'phone', { cols: 80, rows: 24 })
    // Garbage that is not JSON, JSON that isn't an object, an unknown type: all ignored.
    bad.sock.write(Buffer.concat([Buffer.from([2, 0, 0, 0, 3]), Buffer.from('{{{')]))
    bad.sock.write(Buffer.concat([Buffer.from([2, 0, 0, 0, 2]), Buffer.from('42')]))
    bad.sock.write(Buffer.concat([Buffer.from([9, 0, 0, 0, 1]), Buffer.from('x')]))
    bad.send({ t: 'screen' })
    await bad.waitMsg(m => m.t === 'screen')
    // A frame longer than the format allows breaks it.
    bad.sock.write(Buffer.from([2, 0xff, 0xff, 0xff, 0xff, 1, 2, 3]))
    await bad.waitClosed()
    assert.match(readLog(), new RegExp(`\\[${h.id}\\] client \\d+ broke the frame format`))
    good.type('{{print:ALIVE}}')
    await good.waitRaw('ALIVE')
    const st = await good.waitMsg(m => m.t === 'state' && m.phone === 0)
    assert.equal(st.tty, 1)
  } finally {
    await stop(h)
  }
})
