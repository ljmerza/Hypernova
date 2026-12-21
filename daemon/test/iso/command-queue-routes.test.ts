// The queue through the real routes (docs/PROTOCOL.md, "From the server's command", "The queue"): `POST /api/isolated/runs` with `queue: true`
// waits for a place instead of being refused, `status` lists what waits, a waiting start is followed and removed by its id, a paired
// app lists and removes them (`/api/isolated/queue`), and turning the command off drops them all. A place is taken as the server's own
// book says it is (a run with its folder), so no Docker and no terminal is needed: starting from the queue as a place frees, with the
// stand-ins for both, is in command-queue.test.ts.
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, readFileSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { callDaemon } from '../helpers/e2e.ts'
import { pairedDaemon, throwaway, until } from '../helpers/kit.ts'
import { hypernova, type World } from './command-kit.ts'

const LINUX_ONLY = process.platform !== 'linux' && 'isolated sessions run on a Linux server only'
const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 60_000 }, fn)
const place = await throwaway('hn-iso-queue-routes-', { clean: true, quiet: true, ports: true, make: ['support/iso', 'home/proj', 'home/work'] })
const { settings } = await import('../../src/store.ts')
const { RUNS_DIR } = await import('../../src/iso/paths.ts')
const { noteCommandSession, noteCommandEnd } = await import('../../src/iso/command-book.ts')
const queue = await import('../../src/iso/queue.ts')
const S = settings as Record<string, unknown>
const daemon = await pairedDaemon({ start: 'later', token: 'iso-queue-routes-device-token-0123456789' })
const phone = daemon.call
const admin = (method: string, path: string, body?: unknown) => callDaemon(place.local!, readFileSync(join(place.support, 'admin-token'), 'utf8').trim(), method, path, body)
before(async () => {
  if (LINUX_ONLY) return
  await daemon.open()
})
after(() => {
  for (const x of queue.queued()) queue.unqueue(x.id)
})
afterEach(() => {
  for (const x of queue.queued()) queue.unqueue(x.id)
  delete S.isolatedCommandLimit
  Object.assign(S, { isolated: true, isolatedCommand: true })
  for (const run of placed.splice(0)) free(run)
})

const RUNS = '/api/isolated/runs'
const proj = join(place.home, 'proj')
const work = join(place.home, 'work')
const ID = '11111111-1111-4111-8111-111111111111'
/** One place taken, as a run of the command that still holds one is on the server's book: a name of its own each time. Its name. */
let n = 0
const placed: string[] = []
function taken(): string {
  const run = `r${String(++n).padStart(9, '0')}`
  placed.push(run)
  mkdirSync(join(RUNS_DIR, run), { recursive: true })
  noteCommandSession(`${ID.slice(0, 24)}${String(n).padStart(12, '0')}`, { run, cwd: proj, reads: [], startedTime: Date.now(), endBy: Date.now() + 60 * 60_000 })
  return run
}
/** That place freed: its end is on the book and its folder is gone. */
function free(run: string): void {
  noteCommandEnd(run, { time: Date.now(), cause: 'ended', copied: {} })
  rmSync(join(RUNS_DIR, run), { recursive: true, force: true })
}
const turnOn = () => Object.assign(S, { isolated: true, isolatedCommand: true })
const ask = (more: Record<string, unknown> = {}) => admin('POST', RUNS, { folder: proj, task: 'Tidy the parser\nand then the tests.', ...more })
const status = async () => (await admin('GET', '/api/isolated')).json

test('without queue, a full limit refuses as it did, and nothing waits', async () => {
  turnOn()
  taken()
  const r = await ask()
  assert.equal(r.status, 409, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'isolated_run_busy')
  assert.match(r.json.refusal.sentence, /^One isolated session at a time from this command: /)
  assert.deepEqual(queue.queued(), [])
  assert.equal((await status()).queue, undefined, 'no queue in the status while none waits')
})

test('with queue, a full limit keeps the start: its id, place and what it was asked with; the second is behind it', async () => {
  turnOn()
  taken()
  const a = await ask({ queue: true, reads: [work], minutes: 45 })
  assert.equal(a.status, 200, JSON.stringify(a.json))
  assert.equal(a.json.isQueued, true)
  assert.match(a.json.id, /^q-/)
  assert.equal(a.json.place, 1)
  assert.equal(a.json.folder, proj)
  assert.deepEqual(a.json.reads, [work])
  assert.equal(a.json.minutes, 45)
  const b = await ask({ queue: true, folder: work })
  assert.equal(b.json.place, 2)
  assert.deepEqual(queue.queued().map((x) => x.id), [a.json.id, b.json.id])
  assert.equal(queue.queued()[0].minutes, 45, 'its minutes are kept: they count from when it really starts')
  assert.equal(queue.queued()[0].task, 'Tidy the parser\nand then the tests.')
})

test('status lists the queue: id, folder, the first line of the task and when it was queued, in order', async () => {
  turnOn()
  taken()
  const a = (await ask({ queue: true })).json
  const b = (await ask({ queue: true, folder: work, task: 'Second task' })).json
  const s = await status()
  assert.deepEqual(s.queue.map((x: any) => [x.id, x.folder, x.task, x.place]), [[a.id, proj, 'Tidy the parser', 1], [b.id, work, 'Second task', 2]])
  assert.equal(typeof s.queue[0].queuedTime, 'number')
  assert.equal(s.running.length, 1, 'the one that runs is still listed on its own')
})

test('a queue that isn’t true or false, a folder that isn’t there and another key are refused, and nothing waits', async () => {
  turnOn()
  taken()
  assert.equal((await ask({ queue: 'yes' })).json.refusal.cause, 'isolated_run_wrong')
  const gone = await ask({ queue: true, folder: join(place.home, 'nowhere') })
  assert.equal(gone.status, 400)
  assert.equal(gone.json.refusal.cause, 'isolated_run_wrong')
  assert.equal((await ask({ queue: true, network: 'lan' })).json.refusal.cause, 'isolated_run_wrong')
  assert.deepEqual(queue.queued(), [])
})

test('following one that waits says it waits and its place; it has no session to tell or stop; unqueue takes it out', async () => {
  turnOn()
  taken()
  const a = (await ask({ queue: true })).json
  const b = (await ask({ queue: true, folder: work })).json
  const seen = (await admin('GET', `${RUNS}/${b.id}/steps?after=0`)).json
  assert.equal(seen.queued.place, 2)
  assert.equal(seen.queued.folder, work)
  assert.deepEqual(seen.steps, [])
  for (const what of ['tell', 'stop']) {
    const r = await admin('POST', `${RUNS}/${a.id}/${what}`, { content: 'x' })
    assert.equal(r.status, 409)
    assert.equal(r.json.refusal.cause, 'isolated_run_queued')
    assert.match(r.json.refusal.sentence, /unqueue/)
  }
  const out = await admin('POST', `${RUNS}/${a.id}/unqueue`, {})
  assert.equal(out.status, 200, JSON.stringify(out.json))
  assert.equal(out.json.isRemoved, true)
  assert.deepEqual(queue.queued().map((x) => x.id), [b.id])
  assert.equal((await admin('GET', `${RUNS}/${b.id}/steps?after=0`)).json.queued.place, 1, 'the one behind moved up')
  const after = (await admin('GET', `${RUNS}/${a.id}/steps?after=0`)).json
  assert.equal(after.queued, null)
  assert.match(after.dropped.why, /taken out of the queue/)
  assert.equal((await admin('POST', `${RUNS}/${a.id}/unqueue`, {})).json.refusal.cause, 'isolated_run_unknown')
  assert.equal((await admin('POST', `${RUNS}/q-nothing/unqueue`, {})).status, 404)
  assert.equal((await admin('GET', `${RUNS}/q-nothing/steps?after=0`)).status, 404)
})

test('the same list and the same removal for a paired app, and only with a device or the admin token', async () => {
  turnOn()
  taken()
  const a = (await ask({ queue: true })).json
  const b = (await ask({ queue: true, folder: work, task: 'Second task' })).json
  const list = await phone('GET', '/api/isolated/queue')
  assert.equal(list.status, 200, JSON.stringify(list.json))
  assert.deepEqual(list.json.queue.map((x: any) => [x.id, x.folder, x.task, x.place]), [[a.id, proj, 'Tidy the parser', 1], [b.id, work, 'Second task', 2]])
  assert.ok(!JSON.stringify(list.json).includes('and then the tests'), 'only the first line of a task')
  const gone = await phone('POST', `/api/isolated/queue/${a.id}/remove`, {})
  assert.equal(gone.status, 200, JSON.stringify(gone.json))
  assert.deepEqual((await phone('GET', '/api/isolated/queue')).json.queue.map((x: any) => x.id), [b.id])
  assert.equal((await phone('POST', `/api/isolated/queue/${a.id}/remove`, {})).status, 404)
  const noToken = await callDaemon(place.api!, 'not-a-token', 'GET', '/api/isolated/queue')
  assert.equal(noToken.status, 401)
})

test('turning the command off drops every waiting start, and says why in the status', async () => {
  turnOn()
  taken()
  const a = (await ask({ queue: true })).json
  const off = await admin('POST', '/api/isolated/command', { isOn: false })
  assert.equal(off.status, 200)
  await until('the queue to be dropped', () => queue.queued().length === 0, { ms: 10_000 })
  const s = await status()
  assert.equal(s.queue, undefined)
  assert.equal(s.queueDropped[0].id, a.id)
  assert.match(s.queueDropped[0].why, /own command is off/)
  assert.match((await admin('GET', `${RUNS}/${a.id}/steps?after=0`)).json.dropped.why, /own command is off/)
})

test('a place frees: the first start is tried by itself, and the next waits behind it', async () => {
  turnOn()
  const run = taken()
  const a = (await ask({ queue: true })).json
  const b = (await ask({ queue: true, folder: work })).json
  free(run)
  // No Docker is here: the server refuses the start itself, for its own reason, which is what a start does with a place.
  await until('the first to have been tried', () => queue.queueEnd(a.id) !== null, { ms: 10_000 })
  assert.equal(queue.queueEnd(a.id)?.how, 'dropped')
  assert.notEqual(queue.queueEnd(a.id)?.why, '')
  // And the one behind it, in its turn, the same.
  await until('the second to have been tried', () => queue.queueEnd(b.id) !== null, { ms: 10_000 })
  const order = queue.queueDropped(10).map((x) => x.id).filter((id) => id === a.id || id === b.id)
  assert.deepEqual(order, [b.id, a.id], 'the first was tried first')
})

// ── The command ──
const cli = (words: string[], o: { onOut?: (all: string) => void } = {}) => hypernova({ place } as unknown as World, words, o)

test('run --queue says it waits, in what place and how to follow it or take it out; --json says it as data; without it, it is refused', async () => {
  turnOn()
  taken()
  const first = await cli(['run', '--queue', '--folder', proj, '--minutes', '20', 'Tidy the parser'])
  assert.equal(first.code, 0, first.err)
  const id = /^Queued, 1st: (q-\S+)/.exec(first.out)?.[1]
  assert.ok(id, first.out)
  assert.match(first.out, new RegExp(`Queued, 1st: ${id}  ${proj}, internet only, 20 minutes from when it starts`))
  assert.match(first.out, new RegExp(`hypernova isolated watch ${id}`))
  assert.match(first.out, new RegExp(`hypernova isolated unqueue ${id}`))
  const json = await cli(['run', '--queue', '--json', '--folder', work, 'Second'])
  assert.equal(json.code, 0, json.err)
  assert.equal(JSON.parse(json.out).place, 2)
  const plain = await cli(['run', '--folder', proj, 'Third'])
  assert.notEqual(plain.code, 0)
  assert.match(plain.err, /One isolated session at a time from this command/)
  assert.equal(queue.queued().length, 2)
})

test('status lists what waits: its place, id, folder, the first line of the task and when; and what was dropped, and why', async () => {
  turnOn()
  taken()
  const a = (await ask({ queue: true })).json
  const b = (await ask({ queue: true, folder: work, task: 'Second task' })).json
  queue.unqueue(b.id)
  Object.assign(S, { isolatedCommand: false })
  await until('the queue to be dropped', () => queue.queued().length === 0, { ms: 10_000 })
  turnOn()
  taken()
  const c = (await ask({ queue: true, folder: work, task: 'Third task' })).json
  const out = (await cli(['status'])).out
  assert.match(out, /Waiting in the queue:\n  1st  q-\S+  .*\/work  Third task  queued /, out)
  assert.ok(out.includes(c.id))
  assert.match(out, /Dropped from the queue:\n  q-\S+  .*  .*\/proj  .*own command is off/, out)
  assert.ok(out.includes(a.id), 'the one dropped is named')
})

test('unqueue takes one out; one that is not there is said and exits 1', async () => {
  turnOn()
  taken()
  const a = (await ask({ queue: true })).json
  const gone = await cli(['unqueue', a.id])
  assert.equal(gone.code, 0, gone.err)
  assert.match(gone.out, /Removed from the queue\./)
  assert.deepEqual(queue.queued(), [])
  const again = await cli(['unqueue', a.id])
  assert.equal(again.code, 1)
  assert.match(again.err, /isn’t a session hypernova isolated run started/)
})

test('watch of one that waits says so and its place, and when it is taken out says that and ends with 12', async () => {
  turnOn()
  taken()
  await ask({ queue: true })
  const b = (await ask({ queue: true, folder: work })).json
  let seen = ''
  const watching = cli(['watch', b.id], { onOut: (all) => void (seen = all) })
  await until('watch to say it waits', () => /queued +waiting for a place: 2nd in the queue/.test(seen), { ms: 15_000 })
  assert.match(seen, /it starts by itself/)
  queue.unqueue(queue.queued()[0].id)
  await until('watch to say it moved up', () => /1st in the queue/.test(seen), { ms: 15_000 })
  queue.unqueue(b.id)
  const done = await watching
  assert.equal(done.code, 12, done.err + done.out)
  assert.match(done.out, /ended +.*taken out of the queue/)
})
