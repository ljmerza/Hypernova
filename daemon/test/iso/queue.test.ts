// The queue behind `hypernova isolated run --queue` (iso/queue.ts, docs/PROTOCOL.md, "From the server's command", "The queue"): starts
// that wait for a place, in the order they came, one as each place frees; kept over a restart; one whose folder is gone, or whose
// way was closed, is dropped and said. This file needs neither Docker nor a terminal: the pump is given stand-ins for the
// places and for the start. The same through the real routes is in command-queue.test.ts.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync, statSync } from 'node:fs'
import { throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-iso-queue-unit-', { clean: true, quiet: true, make: ['support/iso'] })
const q = await import('../../src/iso/queue.ts')
const { Refusal } = await import('../../src/http/kit.ts')

const spec = (n: number, more: Record<string, unknown> = {}) => ({ folder: `/work/p${n}`, reads: [], minutes: 30, task: `task ${n}`, ...more })
const clear = () => { for (const x of q.queued()) q.unqueue(x.id) }

/** A stand-in for the places and for the start: [free] places, the starts it was asked for, in order. */
function world(o: { free?: number; gone?: string[]; off?: string | null; fail?: (x: { folder: string }) => unknown } = {}) {
  const w = { free: o.free ?? 0, started: [] as string[], said: [] as string[], off: o.off ?? null, gone: new Set(o.gone ?? []) }
  const pump = {
    off: () => w.off,
    isFree: () => w.free > 0,
    folderThere: (p: string) => !w.gone.has(p),
    isBusy: (e: unknown) => e instanceof Refusal && e.code === 'isolated_run_busy',
    begin: async (x: { folder: string; task: string }) => {
      const failed = o.fail?.(x)
      if (failed) throw failed
      w.free--
      w.started.push(x.task)
      return `session-of-${x.task.replace(' ', '-')}`
    },
    log: (...p: unknown[]) => void w.said.push(p.join(' ')),
  }
  return { w, pump }
}

test('a start queued is kept as it was asked: folder, folders to read, minutes, task and who started it, with its place and when', () => {
  clear()
  const a = q.enqueue(spec(1, { reads: ['/ref'], minutes: 45, startedBy: 'a'.repeat(8) }), 1000)
  const b = q.enqueue(spec(2), 2000)
  assert.notEqual(a.id, b.id)
  assert.match(a.id, /^q-[A-Za-z0-9_-]+$/)
  assert.deepEqual(q.queued().map((x) => x.task), ['task 1', 'task 2'])
  assert.equal(q.placeOf(a.id), 1)
  assert.equal(q.placeOf(b.id), 2)
  assert.deepEqual(q.queued()[0], { id: a.id, folder: '/work/p1', reads: ['/ref'], minutes: 45, task: 'task 1', startedBy: 'a'.repeat(8), queuedTime: 1000 })
  assert.equal(q.queued()[1].queuedTime, 2000)
})

test('the queue is kept in a file of the server’s own, and a restart finds it as it was', async () => {
  clear()
  const a = q.enqueue(spec(1), 10)
  const b = q.enqueue(spec(2), 20)
  assert.equal(statSync(q.QUEUE_FILE).mode & 0o777, 0o600)
  const again: typeof q = await import('../../src/iso/queue.ts?restarted' as string)
  assert.notEqual(again, q, 'a second copy of the module, which reads the file as a restarted server does')
  assert.deepEqual(again.queued().map((x) => x.id), [a.id, b.id])
  assert.equal(again.queued()[0].task, 'task 1')
  assert.equal(again.placeOf(b.id), 2)
})

test('unqueue takes one out and the ones behind it move up; one that is not there is not found', () => {
  clear()
  const [a, b, c] = [1, 2, 3].map((n) => q.enqueue(spec(n)))
  assert.equal(q.unqueue(b.id), 'removed')
  assert.deepEqual(q.queued().map((x) => x.id), [a.id, c.id])
  assert.equal(q.placeOf(c.id), 2)
  assert.equal(q.placeOf(b.id), null)
  assert.equal(q.unqueue(b.id), 'unknown')
  assert.equal(q.unqueue('q-nothing'), 'unknown')
  assert.equal(q.queueEnd(b.id)?.how, 'removed')
})

test('the queue holds only so many: one more is refused, saying so', () => {
  clear()
  for (let i = 0; i < q.QUEUE_MAX; i++) q.enqueue(spec(i))
  assert.throws(() => q.enqueue(spec(999)), (e: any) => e instanceof Refusal && e.status === 409 && e.code === 'isolated_queue_full')
  assert.equal(q.queued().length, q.QUEUE_MAX)
  clear()
})

test('what it says of each: the first line of its task, in plain words, its place, folder and when', () => {
  clear()
  q.enqueue(spec(1, { task: '\n  Tidy the parser\u0007 now.\nThen the tests.' }), 5)
  q.enqueue(spec(2, { task: 'key sk-secret-value-123 in it' }), 6)
  const [a, b] = q.queueWire(['sk-secret-value-123'])
  assert.deepEqual(a, { id: q.queued()[0].id, folder: '/work/p1', task: 'Tidy the parser now.', queuedTime: 5, place: 1 })
  assert.equal(b.place, 2)
  assert.ok(!JSON.stringify([a, b]).includes('sk-secret-value-123'), 'a secret the server knows is never said')
  assert.ok(!('reads' in a) && !('minutes' in a))
  clear()
})

test('nothing starts while no place is free, and the queue stays as it is', async () => {
  clear()
  q.enqueue(spec(1))
  const { w, pump } = world({ free: 0 })
  await q.pumpQueue(pump)
  assert.deepEqual(w.started, [])
  assert.equal(q.queued().length, 1)
})

test('when a place frees the first starts, only one for each place, and the rest go in the order they came', async () => {
  clear()
  for (const n of [1, 2, 3]) q.enqueue(spec(n))
  const { w, pump } = world({ free: 0 })
  w.free = 1
  await q.pumpQueue(pump)
  assert.deepEqual(w.started, ['task 1'], 'one place, one start')
  assert.deepEqual(q.queued().map((x) => x.task), ['task 2', 'task 3'])
  await q.pumpQueue(pump)
  assert.deepEqual(w.started, ['task 1'], 'no place, no start')
  w.free = 2
  await q.pumpQueue(pump)
  assert.deepEqual(w.started, ['task 1', 'task 2', 'task 3'], 'two places, the next two, in order')
  assert.deepEqual(q.queued(), [])
})

test('a start that went is on record as started, with the session it became', async () => {
  clear()
  const a = q.enqueue(spec(1))
  const { pump } = world({ free: 1 })
  await q.pumpQueue(pump)
  const end = q.queueEnd(a.id)
  assert.equal(end?.how, 'started')
  assert.equal(end?.ref, 'session-of-task-1')
  assert.equal(end?.folder, '/work/p1')
})

test('its folder is gone when its turn comes: dropped and said, and the next one takes the place', async () => {
  clear()
  const a = q.enqueue(spec(1))
  q.enqueue(spec(2))
  const { w, pump } = world({ free: 1, gone: ['/work/p1'] })
  await q.pumpQueue(pump)
  assert.deepEqual(w.started, ['task 2'], 'the one behind it went on')
  const end = q.queueEnd(a.id)
  assert.equal(end?.how, 'dropped')
  assert.match(end?.why ?? '', /folder .*\/work\/p1.* is gone/)
  assert.ok(w.said.some((s) => s.includes('dropped')), 'it is in the log')
  assert.ok(!w.said.join('\n').includes('task 1'), 'its words are never logged')
})

test('a start the server refuses when its turn comes is dropped with the refusal’s words, and the next goes on', async () => {
  clear()
  const a = q.enqueue(spec(1))
  q.enqueue(spec(2))
  const { w, pump } = world({ free: 1, fail: (x) => (x.folder === '/work/p1' ? new Refusal(400, 'isolated_folder_refused', 'That folder holds the home folder.') : null) })
  await q.pumpQueue(pump)
  assert.deepEqual(w.started, ['task 2'])
  assert.equal(q.queueEnd(a.id)?.how, 'dropped')
  assert.equal(q.queueEnd(a.id)?.why, 'That folder holds the home folder.')
})

test('a start that finds the places taken after all stays where it is, for the next look', async () => {
  clear()
  const a = q.enqueue(spec(1))
  const { w, pump } = world({ free: 1, fail: () => new Refusal(409, 'isolated_run_busy', 'Another is just starting.') })
  await q.pumpQueue(pump)
  assert.deepEqual(q.queued().map((x) => x.id), [a.id])
  assert.equal(q.queueEnd(a.id), null)
  assert.deepEqual(w.started, [])
})

test('starting from the command turned off drops all of them, saying so', async () => {
  clear()
  const ids = [1, 2].map((n) => q.enqueue(spec(n)).id)
  const { w, pump } = world({ free: 5, off: 'Starting isolated sessions from the server’s own command is off.' })
  await q.pumpQueue(pump)
  assert.deepEqual(w.started, [])
  assert.deepEqual(q.queued(), [])
  for (const id of ids) {
    assert.equal(q.queueEnd(id)?.how, 'dropped')
    assert.match(q.queueEnd(id)?.why ?? '', /own command is off/)
  }
})

test('one that is being started now cannot be removed: it is said, and it goes on', async () => {
  clear()
  const a = q.enqueue(spec(1))
  let answer = ''
  const { pump } = world({ free: 1 })
  const slow = { ...pump, begin: async (x: any) => { answer = q.unqueue(a.id); return pump.begin(x) } }
  await q.pumpQueue(slow)
  assert.equal(answer, 'starting')
  assert.equal(q.queueEnd(a.id)?.how, 'started')
})

test('two looks at the same moment start the first only once', async () => {
  clear()
  q.enqueue(spec(1))
  q.enqueue(spec(2))
  const { w, pump } = world({ free: 5 })
  await Promise.all([q.pumpQueue(pump), q.pumpQueue(pump)])
  assert.deepEqual(w.started, ['task 1', 'task 2'])
})

test('what ended is kept for a while, the newest last, and not for ever', () => {
  clear()
  const ids: string[] = []
  for (let i = 0; i < 60; i++) {
    const x = q.enqueue(spec(i))
    ids.push(x.id)
    q.unqueue(x.id)
  }
  assert.equal(q.queueEnd(ids[0]), null, 'the oldest is forgotten')
  assert.equal(q.queueEnd(ids[59])?.how, 'removed')
  assert.ok(existsSync(q.QUEUE_FILE) && JSON.parse(readFileSync(q.QUEUE_FILE, 'utf8')).ended.length <= 30)
  assert.ok(place.support.length > 0)
})
