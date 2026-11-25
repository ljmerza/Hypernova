// Change 2: a phone's view of a `claude attach` holder is drawn for its own size.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import net from 'node:net'
import path from 'node:path'
import { setup, makeHost, fakeHolder, writeAgent, endAll, until, sleep, FakePhone, screenShows } from './helpers.ts'

const { dirs, wire, mod } = await setup('redraw')
/** Every holder a test started, with the object that started it (which ends it). */
const started: { holders: any; s: { id: string; pid: number | null } }[] = []
after(async () => {
  for (const x of started) await endAll(x.holders, [x.s])
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

function fresh() {
  const h = makeHost(dirs)
  const holders = mod.openHolders(h.host as any)
  return { ...h, holders }
}

async function fake(t: any, opts: any) {
  const f = await fakeHolder(wire, opts)
  t.after(() => f.stop())
  return f
}

/**
 * A stand-in for `claude attach <job>`. Until its terminal is resized it draws a screen marked as drawn
 * for another client's size (`DRAWN FOR 140x40`); on each resize it records the new size and draws
 * `DRAWN FOR <cols>x<rows>`. "o" is another attach client connecting: it draws for 140x40 again.
 * Records its argv, every resize and everything typed into <dir>/<name>.rec.json.
 */
function writeAttach(dir: string, name: string): { file: string; rec: string } {
  const file = path.join(dir, `${name}.mjs`)
  const rec = path.join(dir, `${name}.rec.json`)
  const src = `#!${process.execPath}
import fs from 'node:fs'
const rec = ${JSON.stringify(rec)}
const r = { argv: process.argv.slice(2), resizes: [], input: '', inputAfter: [] }
const save = () => { fs.writeFileSync(rec + '.tmp', JSON.stringify(r)); fs.renameSync(rec + '.tmp', rec) }
const draw = (c, rows) => process.stdout.write('\\x1b[H\\x1b[2J\\x1b[3JDRAWN FOR ' + c + 'x' + rows + ' ${name}\\r\\n> \\r\\n')
save()
draw(140, 40)
process.stdout.on('resize', () => {
  r.resizes.push([process.stdout.columns, process.stdout.rows])
  save()
  draw(process.stdout.columns, process.stdout.rows)
})
if (process.stdin.isTTY) process.stdin.setRawMode(true)
process.stdin.on('data', d => {
  const s = d.toString('latin1')
  r.input += s
  r.inputAfter.push(r.resizes.length)
  save()
  if (s === 'o') draw(140, 40)
})
setInterval(() => {}, 1000)
`
  fs.writeFileSync(file, src, { mode: 0o755 })
  return { file, rec }
}

type AttachRec = { argv: string[]; resizes: [number, number][]; input: string; inputAfter: number[] }
const readAttach = (rec: string): AttachRec => {
  try {
    return JSON.parse(fs.readFileSync(rec, 'utf8'))
  } catch {
    return { argv: [], resizes: [], input: '', inputAfter: [] }
  }
}

/** Starts the stand-in in a real holder, as `attach <job>` (or other args), and waits for its first screen. */
async function startAttach(holders: any, name: string, opts: { args?: string[]; cols?: number; rows?: number } = {}) {
  const agent = writeAttach(dirs.work, name)
  const s = holders.startHolder({
    file: agent.file, cwd: dirs.work, args: opts.args ?? ['attach', `job-${name}`], env: {},
    cols: opts.cols ?? 100, rows: opts.rows ?? 30, origin: 'hypernova', sessionId: null, autoTrust: false,
  })
  started.push({ holders, s })
  assert.equal(await holders.waitFor(s.id), true)
  assert.ok(await until(() => holders.info(s.id)?.state?.started === true))
  assert.ok(await screenShows(holders, s.id, /DRAWN FOR 140x40/))
  assert.ok(await until(() => readAttach(agent.rec).argv.length > 0))
  return { ...s, rec: agent.rec }
}

/** Highest phone count seen in the holder's state while [p] runs. */
async function maxPhones(holders: any, id: string, p: Promise<unknown>): Promise<number> {
  let max = holders.info(id)?.state?.phone ?? 0
  let done = false
  void p.finally(() => { done = true })
  while (!done) {
    max = Math.max(max, holders.info(id)?.state?.phone ?? 0)
    await sleep(10)
  }
  return max
}

/** The holder's state, which these tests expect to be there. */
const stateOf = (holders: any, id: string) => holders.info(id)!.state!

const snapshotOf = (phone: FakePhone, n = 0): string | undefined => phone.json().filter(m => m.topic === 'tty.screen')[n]?.contents

test('change 2: redrawFor on an attach holder: the other size then the size asked for; true; the holder ends at it', async () => {
  const { holders } = fresh()
  const s = await startAttach(holders, 'redrawn')
  assert.deepEqual(readAttach(s.rec).argv, ['attach', 'job-redrawn'])
  const p = holders.redrawFor(s.id, { cols: 90, rows: 28 })
  assert.equal(await maxPhones(holders, s.id, p), 1) // one more phone while it runs
  assert.equal(await p, true)
  assert.deepEqual(readAttach(s.rec).resizes, [[90, 27], [90, 28]])
  assert.ok(await until(() => holders.info(s.id)?.state?.phone === 0))
  const st = stateOf(holders, s.id)
  assert.equal(st.tty, 0)
  assert.deepEqual([st.cols, st.rows], [90, 28])
  assert.ok(await screenShows(holders, s.id, /DRAWN FOR 90x28/))

  // No size: the holder's own size from its state.
  assert.equal(await holders.redrawFor(s.id), true)
  assert.deepEqual(readAttach(s.rec).resizes.slice(2), [[90, 27], [90, 28]])
  // 6 rows or fewer: the other size is one row more.
  assert.equal(await holders.redrawFor(s.id, { cols: 90, rows: 6 }), true)
  assert.deepEqual(readAttach(s.rec).resizes.slice(4), [[90, 7], [90, 6]])
  assert.ok(await until(() => holders.info(s.id)?.state?.rows === 6))
  // Nothing is logged.
})

test('change 2: redrawFor on a holder that isn\'t an attach one, a Codex one, an unknown one: false, no connection', async t => {
  const { holders, calls } = fresh()
  const s = await startAttach(holders, 'notattach', { args: ['resume', 'job'] })
  const p = holders.redrawFor(s.id, { cols: 80, rows: 24 })
  assert.equal(await maxPhones(holders, s.id, p), 0)
  assert.equal(await p, false)

  const codex = await fake(t, { hello: {}, meta: { args: ['attach', 'job'], agent: 'codex' } })
  holders.scan()
  assert.ok(await holders.waitFor(codex.id))
  assert.equal(await holders.redrawFor(codex.id, { cols: 80, rows: 24 }), false)

  // An attach holder this object hasn't found yet, and an id that doesn't exist.
  const unknown = await fake(t, { hello: {}, meta: { args: ['attach', 'job'] } })
  assert.equal(await holders.redrawFor(unknown.id, { cols: 80, rows: 24 }), false)
  assert.equal(await holders.redrawFor('aaaaabbbbb'), false)
  assert.equal(await holders.redrawFor('../../etc'), false)

  await sleep(400)
  assert.deepEqual(readAttach(s.rec).resizes, [])
  assert.equal(stateOf(holders, s.id).phone, 0)
  const phoneHellos = (f: any) => f.frames.filter((x: any) => x.json?.t === 'hello' && x.json.role === 'phone')
  assert.deepEqual(phoneHellos(codex), [])
  assert.deepEqual(phoneHellos(unknown), [])
  assert.equal(unknown.frames.length, 0)
  assert.deepEqual(calls.log, [])
})

test('change 2: two redraws at once for the same holder and size are one; another size waits its turn', async () => {
  const { holders } = fresh()
  const s = await startAttach(holders, 'twice')
  const a = holders.redrawFor(s.id, { cols: 80, rows: 24 })
  const b = holders.redrawFor(s.id, { cols: 80, rows: 24 })
  assert.equal(a, b)
  const c = holders.redrawFor(s.id, { cols: 70, rows: 20 })
  assert.deepEqual(await Promise.all([a, b, c]), [true, true, true])
  assert.deepEqual(readAttach(s.rec).resizes, [[80, 23], [80, 24], [70, 19], [70, 20]])
  assert.ok(await until(() => holders.info(s.id)?.state?.cols === 70 && holders.info(s.id)?.state?.rows === 20))
})

test('change 2: a phone at the size the holder already has gets a snapshot drawn for that size', async () => {
  const { holders } = fresh()
  const s = await startAttach(holders, 'samesize')
  const phone = new FakePhone()
  holders.relayPhone(s.id, phone, 100, 30)
  assert.ok(await until(() => snapshotOf(phone) !== undefined))
  assert.match(snapshotOf(phone)!, /DRAWN FOR 100x30/)
  assert.doesNotMatch(snapshotOf(phone)!, /140x40/)
  assert.deepEqual(readAttach(s.rec).resizes, [[100, 29], [100, 30]])
  // The view works as before.
  phone.type(Buffer.from('hi'), true)
  assert.ok(await until(() => readAttach(s.rec).input === 'hi'))
  phone.close()
  assert.ok(await until(() => holders.info(s.id)?.state?.phone === 0))
})

test('change 2: a phone at another size, no window: the holder ends at the phone\'s size, drawn for it', async () => {
  const { holders } = fresh()
  const s = await startAttach(holders, 'othersize')
  const phone = new FakePhone()
  holders.relayPhone(s.id, phone, 80, 24)
  assert.ok(await until(() => snapshotOf(phone) !== undefined))
  assert.match(snapshotOf(phone)!, /DRAWN FOR 80x24/)
  assert.doesNotMatch(snapshotOf(phone)!, /140x40/)
  assert.deepEqual(readAttach(s.rec).resizes, [[80, 23], [80, 24]])
  assert.ok(await until(() => holders.info(s.id)?.state?.phone === 1))
  await sleep(200)
  const st = stateOf(holders, s.id)
  assert.deepEqual([st.cols, st.rows, st.tty], [80, 24, 0])
  phone.close()
})

test('change 2: with a window on the holder, it is redrawn for the window\'s size and stays at it', async t => {
  const { holders } = fresh()
  const s = await startAttach(holders, 'windowed')
  // A terminal window of our own on the holder, at 120 by 40.
  const tty = net.createConnection(wire.socketPathOf(s.id))
  t.after(() => tty.destroy())
  tty.on('data', () => {})
  tty.on('error', () => {})
  tty.write(wire.packJson({ t: 'hello', v: 1, role: 'tty', cols: 120, rows: 40, snapshot: false }))
  assert.ok(await until(() => holders.info(s.id)?.state?.tty === 1 && holders.info(s.id)?.state?.cols === 120))
  assert.ok(await screenShows(holders, s.id, /DRAWN FOR 120x40/))
  // Another attach client connects somewhere else: the agent draws for it.
  assert.equal(holders.pressKeys(s.id, 'o'), true)
  assert.ok(await screenShows(holders, s.id, /DRAWN FOR 140x40/))
  const before = readAttach(s.rec).resizes.length

  const phone = new FakePhone()
  holders.relayPhone(s.id, phone, 80, 24)
  assert.ok(await until(() => snapshotOf(phone) !== undefined))
  assert.match(snapshotOf(phone)!, /DRAWN FOR 120x40/)
  const r = readAttach(s.rec).resizes
  assert.deepEqual(r.slice(before), [[120, 39], [120, 40]])
  assert.ok(await until(() => holders.info(s.id)?.state?.phone === 1))
  await sleep(300)
  assert.deepEqual(readAttach(s.rec).resizes.at(-1), [120, 40])
  const st = stateOf(holders, s.id)
  assert.deepEqual([st.cols, st.rows, st.tty], [120, 40, 1])
  phone.close()
})

test('change 2: what the phone sends during the redraw reaches the holder afterwards, in order; a phone gone meanwhile gets no view', async t => {
  const { holders } = fresh()
  const f = await fake(t, { hello: {}, meta: { args: ['attach', 'job'] } })
  holders.scan()
  assert.ok(await holders.waitFor(f.id))
  const phone = new FakePhone()
  holders.relayPhone(f.id, phone, 77, 22)
  phone.type(Buffer.from('abc'), true)
  phone.type(JSON.stringify({ topic: 'tty.sized', width: 90, height: 25 }), false)
  phone.type(JSON.stringify({ topic: 'scroll', data: '\x1b[5~' }), false)
  phone.type(JSON.stringify({ t: 'kill' }), false) // dropped, as ever
  phone.type(Buffer.from('def'), true)
  assert.ok(await until(() => f.frames.some(x => x.bytes?.toString() === 'def')))
  await sleep(100)
  const got = f.frames
    .filter(x => x.json?.role !== 'control')
    .map(x => x.json ?? { bytes: x.bytes!.toString('utf8') })
  assert.deepEqual(got, [
    { t: 'hello', v: 1, role: 'phone', cols: 77, rows: 21, snapshot: false },
    { t: 'resize', cols: 77, rows: 21 },
    { t: 'resize', cols: 77, rows: 22 },
    { t: 'hello', v: 1, role: 'phone', cols: 77, rows: 22, snapshot: true },
    { bytes: 'abc' },
    { t: 'resize', cols: 90, rows: 25 },
    { t: 'keys', data: '\x1b[5~' },
    { bytes: 'def' },
  ])
  phone.close()

  // Closed during the redraw: no view connected at all.
  const n = f.frames.length
  const gone = new FakePhone()
  holders.relayPhone(f.id, gone, 77, 22)
  await sleep(50)
  gone.type(Buffer.from('late'), true)
  gone.close()
  await sleep(1500)
  const later = f.frames.slice(n).map(x => x.json ?? { bytes: x.bytes!.toString('utf8') })
  assert.equal(later.some((m: any) => m.snapshot === true), false)
  assert.equal(later.some((m: any) => m.bytes === 'late'), false)
  assert.equal(gone.sent.length, 0)

  // The same on a real holder: its phone count is 0 afterwards.
  const s = await startAttach(holders, 'leaver')
  const p = new FakePhone()
  holders.relayPhone(s.id, p, 100, 30)
  await sleep(50)
  p.close()
  await sleep(1500)
  assert.equal(stateOf(holders, s.id).phone, 0)
  assert.equal(p.sent.length, 0)
})

test('change 2: a relay to a holder that isn\'t an attach one connects at once, as before', async t => {
  const { holders } = fresh()
  const s = await startAttach(holders, 'plain', { args: ['resume', 'job'] })
  assert.equal(await holders.redrawFor(s.id), false)
  const phone = new FakePhone()
  const t0 = Date.now()
  holders.relayPhone(s.id, phone, 100, 30)
  assert.ok(await until(() => snapshotOf(phone) !== undefined))
  assert.ok(Date.now() - t0 < 200, `took ${Date.now() - t0} ms`)
  await sleep(300)
  assert.deepEqual(readAttach(s.rec).resizes, [])
  phone.close()

  const f = await fake(t, { hello: {}, meta: { args: [] } })
  holders.scan()
  const q = new FakePhone()
  holders.relayPhone(f.id, q, 80, 24)
  assert.ok(await until(() => f.frames.some(x => x.json?.role === 'phone')))
  assert.deepEqual(f.frames.filter(x => x.json?.role === 'phone').map(x => x.json),
    [{ t: 'hello', v: 1, role: 'phone', cols: 80, rows: 24, snapshot: true }])
  q.close()
})

test('change 2: a move to an attach holder is redrawn there before the phone\'s view connects', async () => {
  const { holders } = fresh()
  const a = writeAgent(dirs.work, 'from-a')
  const sa = holders.startHolder({ file: a.file, cwd: dirs.work, args: [], env: {}, cols: 100, rows: 30, origin: 'hypernova', sessionId: null, autoTrust: false })
  started.push({ holders, s: sa })
  assert.equal(await holders.waitFor(sa.id), true)
  assert.ok(await screenShows(holders, sa.id, /READY from-a/))
  const b = await startAttach(holders, 'to-b')

  const phone = new FakePhone()
  holders.relayPhone(sa.id, phone, 80, 24)
  assert.ok(await until(() => snapshotOf(phone) !== undefined))
  assert.equal(holders.moveTerm(sa.id, b.id, 'carried on'), true)
  assert.ok(await until(() => snapshotOf(phone, 1) !== undefined))
  assert.equal(phone.json().filter(m => m.topic === 'tty.opened')[1].id, b.id)
  assert.match(snapshotOf(phone, 1)!, /DRAWN FOR 80x24/)
  assert.doesNotMatch(snapshotOf(phone, 1)!, /140x40/)
  assert.deepEqual(readAttach(b.rec).resizes, [[80, 23], [80, 24]])
  assert.equal(phone.closed, null)
  phone.close()
  assert.ok(await until(() => holders.info(b.id)?.state?.phone === 0))
})
