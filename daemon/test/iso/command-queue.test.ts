// `hypernova isolated run --queue` through the real routes, terminals and command, with a stand-in for Docker and Claude Code
// (command-kit.ts): when the limit is full a start waits, begins by itself as a place frees, in the order they came, one for each
// place, and its time limit counts from when it really starts; without --queue a full limit still refuses. The queue's own rules
// are in queue.test.ts, its routes in command-queue-routes.test.ts, and what a restart keeps at the end of command-restart.test.ts.
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, readdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon } from '../helpers/kit.ts'
import { LINUX_ONLY, asAdmin, clearWorld, hypernova, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 240_000 }, fn)
const w = await isolatedWorld('hn-iso-queue-')
const { proj, place } = w
const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const queue = await import('../../src/iso/queue.ts')
const { scanTtys, watchDialogs } = await import('../../src/terms.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-queue-test-device-token-0123456789' })
const admin = asAdmin(w)
const S = settings as Record<string, unknown>
const timers: NodeJS.Timeout[] = []
before(async () => {
  if (LINUX_ONLY) return
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 300), setInterval(hub.scanTranscripts, 200), setInterval(scanTtys, 300), setInterval(watchDialogs, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await iso.endAll('test_over')
  await clearWorld(w)
})

const RUNS = '/api/isolated/runs'
const turnOn = () => Object.assign(S, { isolated: true, isolatedCommand: true })
/** A folder of its own for the n-th session: two running ones never share one. */
const folder = (n: number): string => {
  const d = join(place.home, `p${n}`)
  mkdirSync(d, { recursive: true })
  return d
}
const start = (n: number, more: Record<string, unknown> = {}) => admin('POST', RUNS, { folder: folder(n), task: `[Hypernova test] task ${n}`, ...more })
const steps = async (id: string) => (await admin('GET', `${RUNS}/${id}/steps?after=0`)).json
const stop = (id: string) => admin('POST', `${RUNS}/${id}/stop`, {})
afterEach(async () => {
  for (const x of queue.queued()) queue.unqueue(x.id)
  await iso.endAll('ended')
  delete S.isolatedCommandLimit
  w.scenario([{ says: 'Done.' }])
  for (const f of readdirSync(proj)) if (f !== 'src') rmSync(join(proj, f), { recursive: true, force: true })
})

test('the limit is full: a queued start waits, and begins by itself when its place frees, with its time counted from then', async () => {
  turnOn()
  w.scenario([{ says: 'Done.' }])
  const first = await start(0)
  assert.equal(first.status, 200, JSON.stringify(first.json))
  const refused = await start(1)
  assert.equal(refused.json.refusal.cause, 'isolated_run_busy', 'without --queue it still refuses')
  const queuedAt = Date.now()
  const waits = await start(1, { queue: true, minutes: 7 })
  assert.equal(waits.status, 200, JSON.stringify(waits.json))
  assert.equal(waits.json.isQueued, true)
  assert.equal(w.containers().length, 1, 'nothing started for it')
  await new Promise((r) => setTimeout(r, 2500))
  assert.equal(w.containers().length, 1, 'and it goes on waiting while the place is taken')
  assert.equal(queue.placeOf(waits.json.id), 1)
  assert.equal((await stop(first.json.ref)).status, 200)
  const began = await until('it to start by itself', async () => (await steps(waits.json.id)).startedAs, { ms: 60_000 })
  const s = await steps(began)
  assert.equal(s.session.folder, folder(1))
  assert.ok(s.session.endBy >= queuedAt + 7 * 60_000 + 1000, 'its 7 minutes count from when it really started, not from when it was queued')
  assert.equal(w.containers().length, 1)
  assert.equal(queue.queued().length, 0)
  assert.equal((await hypernova(w, ['status'])).out.includes('Waiting in the queue'), false)
})

test('several wait: they begin in the order they came, one as each place frees', async () => {
  turnOn()
  S.isolatedCommandLimit = 3
  w.scenario([{ says: 'Done.' }])
  const running: string[] = []
  for (const n of [0, 1, 2]) running.push((await start(n)).json.ref)
  const ids: string[] = []
  for (const n of [3, 4, 5]) ids.push((await start(n, { queue: true })).json.id)
  assert.deepEqual(queue.queued().map((x) => x.id), ids)
  await stop(running[0])
  const one = await until('the first to start', async () => (await steps(ids[0])).startedAs, { ms: 60_000 })
  assert.ok(one)
  assert.deepEqual(queue.queued().map((x) => x.id), [ids[1], ids[2]], 'one place, one start')
  await new Promise((r) => setTimeout(r, 2500))
  assert.equal(queue.queued().length, 2, 'and no more while the places are taken')
  await stop(running[1])
  await stop(running[2])
  const two = await until('the second to start', async () => (await steps(ids[1])).startedAs, { ms: 60_000 })
  const three = await until('the third to start', async () => (await steps(ids[2])).startedAs, { ms: 60_000 })
  assert.equal((await steps(two)).session.folder, folder(4))
  assert.equal((await steps(three)).session.folder, folder(5))
  assert.ok((await steps(two)).session.startedTime <= (await steps(three)).session.startedTime, 'in the order they came')
})

test('watch follows a queued one: says it waits, then follows the session it becomes', async () => {
  turnOn()
  w.scenario([{ says: 'Working on it.' }])
  const first = await start(0)
  const waits = await start(1, { queue: true })
  let seen = ''
  const watching = hypernova(w, ['watch', waits.json.id], { onOut: (all) => void (seen = all) })
  await until('watch to say it waits', () => /queued +waiting for a place: 1st in the queue/.test(seen), { ms: 20_000 })
  await stop(first.json.ref)
  await until('watch to follow it', () => seen.includes('Working on it.'), { ms: 60_000 })
  assert.match(seen, /it left the queue and started as /)
  const next = (await admin('GET', '/api/isolated')).json.running[0].ref
  await stop(next)
  const done = await watching
  assert.equal(done.code, 0, done.out + done.err)
})

test('its folder is gone when its turn comes: it is dropped and said, and the one behind it starts', async () => {
  turnOn()
  w.scenario([{ says: 'Done.' }])
  const first = await start(0)
  const gone = await start(1, { queue: true })
  const behind = await start(2, { queue: true })
  rmSync(folder(1), { recursive: true, force: true })
  await stop(first.json.ref)
  const began = await until('the one behind to start', async () => (await steps(behind.json.id)).startedAs, { ms: 60_000 })
  assert.ok(began)
  const said = (await steps(gone.json.id)).dropped
  assert.match(said.why, /folder .* is gone/)
  assert.match((await hypernova(w, ['status'])).out, /Dropped from the queue:\n  q-\S+  .*  .*  Its folder .* is gone/)
  assert.equal((await hypernova(w, ['watch', gone.json.id])).code, 12)
})

test('a start without --queue does not pass one that waits', async () => {
  turnOn()
  w.scenario([{ says: 'Done.' }])
  const first = await start(0)
  const waits = await start(1, { queue: true })
  await stop(first.json.ref)
  // The place is free for a moment before the queue takes it: a start of its own is refused then, or goes after it.
  const own = await start(2)
  if (own.status !== 200) assert.equal(own.json.refusal.cause, 'isolated_run_busy')
  await until('the queued one to start', async () => (await steps(waits.json.id)).startedAs, { ms: 60_000 })
})
