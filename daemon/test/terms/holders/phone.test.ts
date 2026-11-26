import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { setup, makeHost, fakeHolder, writeAgent, readRec, endAll, until, sleep, FakePhone, screenShows } from './helpers.ts'

const { dirs, wire, mod } = await setup('phone')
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

test('the scroll filter, both ways', () => {
  const { holders } = fresh()
  const yes = [
    `${ESC}[<64;10;5M`, `${ESC}[<65;1;1M`, `${ESC}[<95;9999;9999M`, `${ESC}[<68;3;4M`, `${ESC}[<80;12;7M`,
    `${ESC}[5~`, `${ESC}[6~`, `${ESC}[1;5F`,
    `${ESC}[<64;10;5M${ESC}[<64;10;5M${ESC}[5~${ESC}[1;5F`,
    `${ESC}[6~`.repeat(1024), // 4096 characters
  ]
  const no = [
    '', 'a', 5, null, undefined, {}, ['\x1b[5~'], Buffer.from(`${ESC}[5~`),
    `${ESC}[<0;10;5M`, `${ESC}[<63;10;5M`, `${ESC}[<96;10;5M`, `${ESC}[<32;10;5M`, // click, drag
    `${ESC}[<64;10;5m`, // release
    `${ESC}[<64;10000;5M`, `${ESC}[<64;;5M`, `${ESC}[<640;1;1M`, `${ESC}[<064;1;1M`,
    `${ESC}[A`, `${ESC}[B`, `${ESC}[1;5H`, `${ESC}[5~a`, `a${ESC}[5~`, `${ESC}[5~\r`, `${ESC}[5~\n`,
    `${ESC}[6~`.repeat(1024) + `${ESC}[6~`, // 4100 characters
    `${ESC}[5~${ESC}`, `[5~`, `${ESC}[3~`,
  ]
  for (const s of yes) {
    assert.equal(holders.isScroll(s), true, JSON.stringify(s))
    assert.equal(mod.isScroll(s), true, JSON.stringify(s))
  }
  for (const s of no) assert.equal(holders.isScroll(s), false, JSON.stringify(s))
})

test('tickets: URL-safe, 128+ bits, single use, bound to the device, 60 s, only for a known holder', async t => {
  const { holders } = fresh()
  const f = await fake(t, { hello: {} })
  holders.scan()
  const a = holders.terminalTicket(f.id, 'device-1')
  assert.match(a, /^[A-Za-z0-9_-]+$/)
  assert.ok(a.length * 6 >= 128)
  const b = holders.terminalTicket(f.id, null)
  assert.notEqual(a, b)
  assert.deepEqual(holders.redeemTicket(a), { term: f.id, device: 'device-1' })
  assert.equal(holders.redeemTicket(a), null) // used
  assert.deepEqual(holders.redeemTicket(b), { term: f.id, device: null })
  assert.equal(holders.redeemTicket('made-up-ticket'), null)
  assert.equal(holders.redeemTicket(undefined as any), null)
  // Another server object never accepts this one's ticket.
  const c = holders.terminalTicket(f.id, 'device-1')
  const { holders: other } = fresh()
  other.scan()
  assert.equal(other.redeemTicket(c), null)
  // An unknown holder: null, and used up all the same.
  const u = holders.terminalTicket('aaaaabbbbb', 'device-1')
  assert.equal(holders.redeemTicket(u), null)
  // 60 seconds.
  t.mock.timers.enable({ apis: ['Date'], now: Date.now() })
  const d = holders.terminalTicket(f.id, 'device-2')
  const e = holders.terminalTicket(f.id, 'device-2')
  t.mock.timers.tick(59_999)
  assert.deepEqual(holders.redeemTicket(d), { term: f.id, device: 'device-2' })
  t.mock.timers.tick(1)
  assert.equal(holders.redeemTicket(e), null)
  // A failed redeem used it up too: even back in time it's gone.
  t.mock.timers.reset()
  assert.equal(holders.redeemTicket(e), null)
  // A holder that has gone: its tickets are null.
  const g = holders.terminalTicket(f.id, 'device-3')
  await f.stop()
  holders.scan()
  assert.equal(holders.redeemTicket(g), null)
})

test('a phone passes only bytes, resize and scrolling to the holder; the holder passes JSON and bytes as they are', async t => {
  const { holders } = fresh()
  const f = await fake(t, { hello: { caps: [] } })
  const phone = new FakePhone()
  holders.relayPhone(f.id, phone, 77, 22)
  assert.ok(await until(() => f.frames.length >= 1))
  assert.deepEqual(f.frames[0].json, { t: 'hello', v: 1, role: 'phone', cols: 77, rows: 22, snapshot: true })
  assert.ok(await until(() => phone.sent.length >= 1))
  assert.equal(phone.json()[0].topic, 'tty.opened')

  phone.type(Buffer.from('typed\r'), true)
  phone.type(JSON.stringify({ topic: 'tty.sized', width: 90, height: 30 }), false)
  phone.type(JSON.stringify({ topic: 'scroll', data: `${ESC}[<64;3;4M` }), false)
  // Everything else is dropped.
  for (const m of [
    { t: 'kill' }, { t: 'paste', text: 'rm -rf', id: 1 }, { t: 'mode', mode: 'bypassPermissions', id: 2 }, { t: 'unqueue', id: 3 },
    { t: 'move', to: null }, { t: 'screen' }, { t: 'hello', v: 1, role: 'control' }, { t: 'detach' },
    { t: 'keys', data: 'typed via keys' }, { t: 'scroll', data: 'ls\r' }, { t: 'scroll', data: `${ESC}[<0;3;4M` },
    { t: 'resize', cols: 'wide', rows: 3 }, [1, 2], 'just text',
    // The old names are dropped now, and so is anything else under the new ones.
    { t: 'resize', cols: 91, rows: 31 }, { t: 'scroll', data: `${ESC}[5~` }, { topic: 'tty.sized', cols: 92, rows: 32 },
    { topic: 'resize', width: 93, height: 33 }, { topic: 'tty.sized', width: 'wide', height: 3 },
    { topic: 'scroll', data: 'ls\r' }, { topic: 'keys', data: 'typed via keys' }, { topic: 'kill' },
    { topic: 'paste', text: 'rm -rf', id: 4 },
  ]) phone.type(JSON.stringify(m), false)
  phone.type('{not json', false)
  phone.type(Buffer.from([0xff, 0x00]), false)
  phone.type([Buffer.from('more '), Buffer.from('bytes')] as any, true)
  phone.type(new Uint8Array([104, 105]).buffer as any, true)
  assert.ok(await until(() => f.frames.length >= 6))
  await sleep(150)
  const got = f.frames.map((x: any) => x.json ?? { bytes: x.bytes.toString('utf8'), type: x.type })
  assert.deepEqual(got, [
    { t: 'hello', v: 1, role: 'phone', cols: 77, rows: 22, snapshot: true },
    { bytes: 'typed\r', type: 1 },
    { t: 'resize', cols: 90, rows: 30 },
    { t: 'keys', data: `${ESC}[<64;3;4M` },
    { bytes: 'more bytes', type: 1 },
    { bytes: 'hi', type: 1 },
  ])

  // From the holder: JSON under the phone's names (text), bytes as they are (binary); an unknown frame type dropped.
  const n = phone.sent.length
  f.say({ t: 'state', cols: 1, rows: 2, extra: 'kept' })
  f.sayRaw(wire.packFrame(1, Buffer.from([0x1b, 0x5b, 0x48, 0xe2, 0x9c])))
  f.sayRaw(wire.packFrame(9, 'odd'))
  f.say({ t: 'moved', to: null, text: 'went elsewhere' })
  assert.ok(await until(() => phone.sent.length === n + 3))
  assert.deepEqual(JSON.parse(String(phone.sent[n].data)), { topic: 'tty.status', width: 1, height: 2, extra: 'kept' })
  assert.equal(phone.sent[n].binary, false)
  assert.equal(phone.sent[n + 1].binary, true)
  assert.deepEqual([...(phone.sent[n + 1].data as Buffer)], [0x1b, 0x5b, 0x48, 0xe2, 0x9c])
  assert.deepEqual(JSON.parse(String(phone.sent[n + 2].data)), { topic: 'tty.relocated', toward: null, content: 'went elsewhere' })

  // The phone closes: the holder connection closes, later messages are dropped.
  phone.close(1000, 'bye')
  assert.ok(await until(() => f.socks.size === 0))
  const before = f.frames.length
  phone.type(Buffer.from('late'), true)
  await sleep(100)
  assert.equal(f.frames.length, before)
})

test('relay over a real holder: snapshot and bytes; typing as bytes; scrolling as keys keeps the window size; resize', async () => {
  const { holders } = fresh()
  const s = startReal(holders, 'phoned', 100, 30)
  assert.equal(await holders.waitFor(s.id), true)
  assert.ok(await until(() => holders.info(s.id)?.state?.started === true))
  // `started` is the process being up, not its line drawn: wait for the text before relaying.
  assert.ok(await screenShows(holders, s.id, /READY phoned/))
  const p1 = new FakePhone()
  holders.relayPhone(s.id, p1, 60, 20)
  assert.ok(await until(() => p1.json().some(m => m.topic === 'tty.screen')))
  const hello = p1.json()[0]
  assert.equal(hello.topic, 'tty.opened')
  assert.equal(hello.id, s.id)
  assert.match(p1.json().find(m => m.topic === 'tty.screen').contents, /READY phoned/)
  assert.ok(await until(() => holders.info(s.id)?.state?.phone === 1))
  assert.ok(await until(() => { const r = readRec(s.rec); return !!r && r.sizes.some(z => z[0] === 60 && z[1] === 20) }))

  // A second phone takes the size (no window open).
  const p2 = new FakePhone()
  holders.relayPhone(s.id, p2, 70, 25)
  assert.ok(await until(() => { const r = readRec(s.rec)!; const z = r.sizes[r.sizes.length - 1]; return z[0] === 70 && z[1] === 25 }))
  // The first phone scrolls: reaches the program, and the size stays the second phone's.
  p1.type(JSON.stringify({ topic: 'scroll', data: `${ESC}[5~` }), false)
  assert.ok(await until(() => (readRec(s.rec)!.input).includes(`${ESC}[5~`)))
  await sleep(300)
  const r1 = readRec(s.rec)!
  assert.deepEqual(r1.sizes[r1.sizes.length - 1], [70, 25])
  // The first phone types: bytes reach the program, and typing takes the size.
  p1.type(Buffer.from('hello'), true)
  assert.ok(await until(() => readRec(s.rec)!.input.includes('hello')))
  assert.ok(await until(() => { const r = readRec(s.rec)!; const z = r.sizes[r.sizes.length - 1]; return z[0] === 60 && z[1] === 20 }))
  // The program's output comes back as bytes.
  assert.ok(await until(() => p1.bytes().includes('got "hello"')))
  // Resize.
  p2.type(JSON.stringify({ topic: 'tty.sized', width: 81, height: 23 }), false)
  assert.ok(await until(() => { const r = readRec(s.rec)!; const z = r.sizes[r.sizes.length - 1]; return z[0] === 81 && z[1] === 23 }))

  // The holder ends: the phones get its exit and are closed with 1000.
  assert.equal(holders.pressKeys(s.id, 'x'), true)
  assert.ok(await until(() => p1.closed !== null && p2.closed !== null))
  assert.deepEqual(p1.closed, { code: 1000, reason: 'ended' })
  assert.deepEqual(p2.closed, { code: 1000, reason: 'ended' })
  const exit = p1.json().find(m => m.topic === 'tty.closed')
  assert.equal(exit.exitStatus, 3)
  assert.equal(exit.content, undefined) // the last screen goes to the control connection only
  assert.equal(exit.text, undefined)
})

test('a move is followed to the new holder without closing the phone', async () => {
  const { holders } = fresh()
  const a = startReal(holders, 'mover-a')
  const b = startReal(holders, 'mover-b')
  assert.equal(await holders.waitFor(a.id), true)
  assert.equal(await holders.waitFor(b.id), true)
  // B's snapshot is checked for its ready line below: wait until it has drawn it (and A too).
  assert.ok(await screenShows(holders, a.id, /READY mover-a/))
  assert.ok(await screenShows(holders, b.id, /READY mover-b/))
  const phone = new FakePhone()
  holders.relayPhone(a.id, phone, 80, 24)
  assert.ok(await until(() => phone.json().some(m => m.topic === 'tty.screen')))
  phone.type(JSON.stringify({ topic: 'tty.sized', width: 88, height: 26 }), false)
  await sleep(100)
  assert.equal(holders.moveTerm(a.id, b.id, 'carried on'), true)
  assert.ok(await until(() => phone.json().filter(m => m.topic === 'tty.opened').length === 2))
  const hellos = phone.json().filter(m => m.topic === 'tty.opened')
  assert.equal(hellos[1].id, b.id)
  assert.ok(await until(() => phone.json().filter(m => m.topic === 'tty.screen').length === 2))
  assert.match(phone.json().filter(m => m.topic === 'tty.screen')[1].contents, /READY mover-b/)
  assert.equal(phone.json().some(m => m.topic === 'tty.relocated' || m.t === 'moved'), false)
  // A ends (300 ms after the move): the phone stays open, on B, at the size it last asked for.
  assert.ok(await until(() => !holders.has(a.id)))
  await sleep(200)
  assert.equal(phone.closed, null)
  assert.equal(phone.json().some(m => m.topic === 'tty.closed'), false)
  phone.type(Buffer.from('to-b'), true)
  assert.ok(await until(() => readRec(b.rec)!.input.includes('to-b')))
  assert.equal((readRec(a.rec)!.input).includes('to-b'), false)
  const rb = readRec(b.rec)!
  assert.deepEqual(rb.sizes[rb.sizes.length - 1], [88, 26])
  phone.close()
  assert.ok(await until(() => holders.info(b.id)?.state?.phone === 0))
})

test('a move to a holder that never appears closes the phone with 1000 after 4 s; nothing from the left holder reaches it', async t => {
  const { holders } = fresh()
  const f = await fake(t, { hello: {} })
  const phone = new FakePhone()
  holders.relayPhone(f.id, phone, 80, 24)
  assert.ok(await until(() => phone.sent.length === 1))
  const t0 = Date.now()
  f.say({ t: 'moved', to: 'neverthere', text: null })
  assert.ok(await until(() => f.socks.size === 0)) // it left the holder
  f.say({ t: 'state', late: true })
  assert.ok(await until(() => phone.closed !== null, 6000))
  const waited = Date.now() - t0
  assert.ok(waited >= 3900, `waited ${waited}`)
  assert.ok(waited < 5000, `waited ${waited}`)
  assert.deepEqual(phone.closed, { code: 1000, reason: 'ended' })
  assert.equal(phone.sent.length, 1)
})

test('a phone that has fallen behind is closed with 4008 and the holder connection with it; no holder is 1011', async t => {
  const { holders } = fresh()
  const f = await fake(t, { hello: {} })
  const phone = new FakePhone()
  phone.bufferedAmount = 8 * 1024 * 1024 + 1
  holders.relayPhone(f.id, phone, 80, 24)
  assert.ok(await until(() => phone.closed !== null))
  assert.deepEqual(phone.closed, { code: 4008, reason: 'behind' })
  assert.equal(phone.sent.length, 0)
  assert.ok(await until(() => f.socks.size === 0))

  // Exactly 8 MiB isn't over it.
  const ok = new FakePhone()
  ok.bufferedAmount = 8 * 1024 * 1024
  holders.relayPhone(f.id, ok, 80, 24)
  assert.ok(await until(() => ok.sent.length === 1))
  assert.equal(ok.closed, null)
  ok.close()

  const lost = new FakePhone()
  holders.relayPhone('nosuchhold', lost, 80, 24)
  assert.ok(await until(() => lost.closed !== null))
  assert.deepEqual(lost.closed, { code: 1011, reason: 'unavailable' })
  const bad = new FakePhone()
  holders.relayPhone('../../etc', bad, 80, 24)
  assert.ok(await until(() => bad.closed !== null))
  assert.deepEqual(bad.closed, { code: 1011, reason: 'unavailable' })
})
