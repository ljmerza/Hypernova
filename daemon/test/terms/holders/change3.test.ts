// Change 3: the phone's side of the relay speaks the wire's terminal-socket names; the holders' own
// socket keeps its names.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { setup, makeHost, fakeHolder, writeAgent, readRec, endAll, until, sleep, FakePhone, screenShows } from './helpers.ts'

const { dirs, wire, mod } = await setup('change3')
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

function startReal(holders: any, name: string, cols = 100, rows = 30) {
  const agent = writeAgent(dirs.work, name)
  const s = holders.startHolder({ file: agent.file, cwd: dirs.work, args: [], env: {}, cols, rows, origin: 'hypernova', sessionId: null, autoTrust: false })
  started.push(s)
  return { ...s, rec: agent.rec }
}

const ESC = '\x1b'
/** The phone's text messages as they were sent (the JSON text, parsed, key order kept). */
const texts = (p: FakePhone) => p.sent.filter(s => !s.binary).map(s => JSON.parse(String(s.data)))

test('change 3: a holder\'s hello, state, snapshot and exit reach the phone under the new names; other keys and bytes untouched', async t => {
  const { holders } = fresh()
  const f = await fake(t, {
    hello: { id: 'abcdef0123', caps: ['replace', 'unqueue'], unicode: '15', cols: 80, rows: 24, title: 'Title', childPid: 4321, tty: 1, phone: 2, started: true },
  })
  const phone = new FakePhone()
  holders.relayPhone(f.id, phone, 80, 24)
  assert.ok(await until(() => phone.sent.length >= 1))
  // The holder's own socket still hears today's names.
  assert.deepEqual(f.frames[0].json, { t: 'hello', v: 1, role: 'phone', cols: 80, rows: 24, snapshot: true })

  const hello = texts(phone)[0]
  assert.deepEqual(hello, {
    topic: 'tty.opened', v: 1, id: 'abcdef0123', caps: ['replace', 'unqueue'], unicode: '15',
    width: 80, height: 24, heading: 'Title', programPid: 4321, tty: 1, handsetCols: 2, isRunning: true,
  })
  // Renamed in place: the order of the keys is the holder's.
  assert.deepEqual(Object.keys(hello), ['topic', 'v', 'id', 'caps', 'unicode', 'width', 'height', 'heading', 'programPid', 'tty', 'handsetCols', 'isRunning'])

  const n = phone.sent.length
  const allBytes = Buffer.from(Array.from({ length: 256 }, (_, i) => i))
  f.say({ t: 'state', cols: 90, rows: 30, title: '', childPid: null, tty: 0, phone: 1, started: true, sessionId: 'cx-1' })
  f.say({ t: 'snapshot', data: `${ESC}[2J READY` })
  f.sayRaw(wire.packFrame(wire.FRAME_BYTES, allBytes))
  f.say({ t: 'pasted', id: 'r1', ok: true, cols: 5 })    // a tag the table doesn't name: only `t` renamed
  f.say({ cols: 6, rows: 7, note: 'untagged' })          // no tag: nothing to rename
  f.say({ t: 'moved', to: null, text: 'gone to the Mac' })
  f.say({ t: 'exit', code: 3, signal: null })
  assert.ok(await until(() => phone.sent.length === n + 7))
  const got = phone.sent.slice(n)
  assert.deepEqual(got.map(s => s.binary), [false, false, true, false, false, false, false])
  assert.deepEqual(JSON.parse(String(got[0].data)), {
    topic: 'tty.status', width: 90, height: 30, heading: '', programPid: null, tty: 0, handsetCols: 1, isRunning: true, chatRef: 'cx-1',
  })
  assert.deepEqual(JSON.parse(String(got[1].data)), { topic: 'tty.screen', contents: `${ESC}[2J READY` })
  assert.ok(Buffer.isBuffer(got[2].data))
  assert.equal(Buffer.compare(got[2].data as Buffer, allBytes), 0)
  assert.deepEqual(JSON.parse(String(got[3].data)), { topic: 'pasted', id: 'r1', ok: true, cols: 5 })
  assert.deepEqual(JSON.parse(String(got[4].data)), { cols: 6, rows: 7, note: 'untagged' })
  assert.deepEqual(JSON.parse(String(got[5].data)), { topic: 'tty.relocated', toward: null, content: 'gone to the Mac' })
  assert.deepEqual(JSON.parse(String(got[6].data)), { topic: 'tty.closed', exitStatus: 3, stoppedBy: null })
  // No old tag reaches the phone.
  for (const m of texts(phone)) assert.equal('t' in m, false)
  phone.close()
})

test('change 3: a real holder\'s messages reach the phone under the new names', async () => {
  const { holders } = fresh()
  const s = startReal(holders, 'named', 100, 30)
  assert.equal(await holders.waitFor(s.id), true)
  assert.ok(await screenShows(holders, s.id, /READY named/))
  const phone = new FakePhone()
  holders.relayPhone(s.id, phone, 70, 20)
  assert.ok(await until(() => texts(phone).some(m => m.topic === 'tty.screen')))
  const hello = texts(phone)[0]
  assert.equal(hello.topic, 'tty.opened')
  assert.equal(hello.id, s.id)
  assert.equal(hello.v, 1)
  assert.ok(Array.isArray(hello.caps))
  assert.equal(typeof hello.unicode, 'string')
  assert.equal(typeof hello.width, 'number')
  assert.equal(typeof hello.height, 'number')
  assert.equal(typeof hello.heading, 'string')
  assert.equal(typeof hello.handsetCols, 'number')
  for (const k of ['t', 'cols', 'rows', 'title', 'phone']) assert.equal(k in hello, false, k)
  assert.match(texts(phone).find(m => m.topic === 'tty.screen').contents, /READY named/)
  // The phone joining changes the holder's state: a tty.status with the phone's size.
  assert.ok(await until(() => texts(phone).some(m => m.topic === 'tty.status' && m.width === 70 && m.height === 20 && m.handsetCols === 1)))
  // It ends: tty.closed with its exit status, then 1000.
  assert.equal(holders.pressKeys(s.id, 'x'), true)
  assert.ok(await until(() => phone.closed !== null))
  assert.deepEqual(phone.closed, { code: 1000, reason: 'ended' })
  const closed = texts(phone).find(m => m.topic === 'tty.closed')
  assert.equal(closed.exitStatus, 3)
  assert.equal('code' in closed, false)
  for (const m of texts(phone)) assert.equal('t' in m, false)
  assert.ok(phone.bytes().includes('bye named'))
})

test('change 3: the phone\'s tty.sized and scroll reach the holder as resize and keys; its old t-tagged messages are dropped', async t => {
  const { holders } = fresh()
  const f = await fake(t, { hello: {} })
  const phone = new FakePhone()
  holders.relayPhone(f.id, phone, 80, 24)
  assert.ok(await until(() => phone.sent.length >= 1))
  phone.type(JSON.stringify({ t: 'resize', cols: 50, rows: 15 }), false)         // old name: dropped
  phone.type(JSON.stringify({ t: 'scroll', data: `${ESC}[5~` }), false)          // old key: dropped
  phone.type(JSON.stringify({ topic: 'tty.sized', cols: 51, rows: 16 }), false)  // new tag, old keys: dropped
  phone.type(JSON.stringify({ topic: 'tty.sized', width: 120, height: 40 }), false)
  phone.type(JSON.stringify({ topic: 'scroll', data: `${ESC}[<65;2;3M${ESC}[6~` }), false)
  phone.type(JSON.stringify({ topic: 'scroll', data: 'rm -rf ~\r' }), false)    // not scrolling: dropped
  phone.type(JSON.stringify({ topic: 'tty.opened', v: 1, role: 'control' }), false)
  phone.type(Buffer.from('typed'), true)
  assert.ok(await until(() => f.frames.some(x => x.bytes?.toString() === 'typed')))
  await sleep(100)
  const got = f.frames.map((x: any) => x.json ?? { bytes: x.bytes.toString('utf8') })
  assert.deepEqual(got, [
    { t: 'hello', v: 1, role: 'phone', cols: 80, rows: 24, snapshot: true },
    { t: 'resize', cols: 120, rows: 40 },
    { t: 'keys', data: `${ESC}[<65;2;3M${ESC}[6~` },
    { bytes: 'typed' },
  ])
  phone.close()
})

test('change 3: a holder\'s moved with a `to` is still followed; the phone gets the new holder\'s tty.opened and tty.screen', async () => {
  const { holders } = fresh()
  const a = startReal(holders, 'move3-a')
  const b = startReal(holders, 'move3-b')
  assert.equal(await holders.waitFor(a.id), true)
  assert.equal(await holders.waitFor(b.id), true)
  assert.ok(await screenShows(holders, a.id, /READY move3-a/))
  assert.ok(await screenShows(holders, b.id, /READY move3-b/))
  const phone = new FakePhone()
  holders.relayPhone(a.id, phone, 80, 24)
  assert.ok(await until(() => texts(phone).some(m => m.topic === 'tty.screen')))
  phone.type(JSON.stringify({ topic: 'tty.sized', width: 86, height: 27 }), false)
  await sleep(100)
  assert.equal(holders.moveTerm(a.id, b.id, 'carried on'), true)
  assert.ok(await until(() => texts(phone).filter(m => m.topic === 'tty.screen').length === 2))
  const opened = texts(phone).filter(m => m.topic === 'tty.opened')
  assert.equal(opened.length, 2)
  assert.equal(opened[1].id, b.id)
  assert.match(texts(phone).filter(m => m.topic === 'tty.screen')[1].contents, /READY move3-b/)
  // The move itself is the relay's: it isn't passed on.
  assert.equal(texts(phone).some(m => m.topic === 'tty.relocated'), false)
  assert.equal(phone.closed, null)
  // On B, at the size the phone last asked for; typing reaches B only.
  assert.ok(await until(() => { const r = readRec(b.rec); const z = r?.sizes[r.sizes.length - 1]; return !!z && z[0] === 86 && z[1] === 27 }))
  phone.type(Buffer.from('to-b'), true)
  assert.ok(await until(() => readRec(b.rec)!.input.includes('to-b')))
  assert.equal(readRec(a.rec)!.input.includes('to-b'), false)
  phone.close()
  assert.ok(await until(() => holders.info(b.id)?.state?.phone === 0))
})
