// Rule 3 of `hypernova isolated run` across restarts of the server (docs/PROTOCOL.md, "From the server's command"): the limit
// is the server's own and comes back with it, also when it passed while the server was down, and so do whose session it is
// and the one at a time. A real server process, killed and started again; Docker and Claude Code are stand-ins.
import { after, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { spawn, type ChildProcess } from 'node:child_process'
import { mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { LINUX_ONLY, SETTINGS, asAdmin, clearWorld, hypernova, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 120_000 }, fn)
const w = await isolatedWorld('hn-iso-restart-')
writeFileSync(join(w.place.support, 'settings.json'), JSON.stringify({ ...SETTINGS, isolated: true, isolatedCommand: true }))
const admin = asAdmin(w)
const RUNS = '/api/isolated/runs'
let server: ChildProcess | null = null
async function up(): Promise<void> {
  const child = spawn(process.execPath, ['--no-warnings', join(import.meta.dirname, 'command-server.ts')], { env: process.env, stdio: ['ignore', 'ignore', 'inherit'] })
  server = child
  await until('the server to answer', async () => (await fetch(`http://127.0.0.1:${w.place.local}/api/health`).catch(() => null))?.ok, { ms: 20_000 })
}
async function down(): Promise<void> {
  const child = server
  server = null
  if (!child || child.exitCode !== null) return
  const gone = new Promise((r) => child.once('exit', r))
  child.kill('SIGKILL')
  await gone
}
after(async () => {
  await down()
  await clearWorld(w)
})

const stateFile = () => {
  const runs = join(w.place.support, 'iso', 'runs')
  return join(runs, readdirSync(runs)[0], 'state.json')
}
const steps = async (id: string) => (await admin('GET', `${RUNS}/${id}/steps?after=0`)).json

test('rule 3: the limit outlives a restart, and so do rules 4 and 5; one that passed meanwhile ends it', async () => {
  await up()
  w.scenario([{ says: 'Working on it.' }])
  const run = await admin('POST', RUNS, { folder: w.proj, task: 'x', minutes: 7 })
  assert.equal(run.status, 200, JSON.stringify(run.json))
  const { ref: id, endBy } = run.json
  await until('its turn', async () => (await steps(id)).waiting === 'message', { ms: 20_000 })
  let seen = ''
  const watching = hypernova(w, ['watch', id], { onOut: (all) => void (seen = all) })
  await until('watch to have begun', () => seen.includes('Working on it.'), { ms: 20_000 })

  await down()
  assert.equal(w.containers().length, 1, 'the container goes on without the server')
  await up()
  // At once, before the server has taken its containers back: still one, still its own.
  assert.equal((await admin('POST', RUNS, { folder: join(w.place.home, 'other'), task: 'y' })).json.refusal?.cause, 'isolated_run_busy')
  // Told at once too: the command waits until the server has it again.
  const told = await hypernova(w, ['tell', id, 'still there?'])
  assert.equal(told.code, 0, told.err)
  await until('it to be taken back', async () => (await admin('GET', '/api/isolated')).json.runCount === 1, { ms: 20_000 })
  const back = await steps(id)
  assert.equal(back.session.endBy, endBy, 'the same limit')
  assert.ok(JSON.stringify(back.steps).includes('Working on it.'))
  assert.equal(back.ended, null)

  await down()
  // As if it had been down until past the limit.
  const st = JSON.parse(readFileSync(stateFile(), 'utf8'))
  assert.equal(st.endBy, endBy, 'kept with the run itself')
  writeFileSync(stateFile(), JSON.stringify({ ...st, endBy: Date.now() - 1000 }))
  await up()
  await until('the end', async () => (await steps(id)).ended, { ms: 20_000 })
  assert.equal((await steps(id)).ended.cause, 'time_limit')
  assert.deepEqual(w.containers(), [])
  const r = await watching
  assert.equal(r.code, 11, r.out + r.err)
  assert.equal(r.out.match(/Working on it\./g)?.length, 1, 'watch went on over both restarts, and said nothing twice')
  assert.equal((await admin('POST', RUNS, { folder: w.proj, task: 'z' })).status, 200, 'and the next can start')
})

test('several at once: the limit and every run come back after a restart, each with its own limit; one that passed its time meanwhile ends alone', async () => {
  // What the test before left running goes first.
  for (const r of (await admin('GET', '/api/isolated')).json.running) await admin('POST', `${RUNS}/${r.ref}/stop`, {})
  // 2 isn't one of the limit's stops (1, 3, 5, 10, unlimited): three at once, all three running.
  assert.equal((await hypernova(w, ['limit', '3'])).code, 0)
  w.scenario([{ says: 'Working on it.' }])
  const a = await admin('POST', RUNS, { folder: w.proj, task: 'a', minutes: 7 })
  const b = await admin('POST', RUNS, { folder: w.ref, task: 'b', minutes: 9 })
  const third = join(w.place.home, 'third')
  mkdirSync(third, { recursive: true })
  const c = await admin('POST', RUNS, { folder: third, task: 'c', minutes: 11 })
  assert.equal(a.status, 200, JSON.stringify(a.json))
  assert.equal(b.status, 200, JSON.stringify(b.json))
  assert.equal(c.status, 200, JSON.stringify(c.json))
  const full = await admin('POST', RUNS, { folder: join(w.place.home, 'other'), task: 'c' })
  assert.equal(full.json.refusal?.cause, 'isolated_run_busy', JSON.stringify(full.json))
  assert.deepEqual([...full.json.refusal.running].sort(), [a.json.ref, b.json.ref, c.json.ref].sort())

  await down()
  assert.equal(w.containers().length, 3, 'every container goes on without the server')
  await up()
  // At once, before the server has taken them back: still two places, and the limit is the one set.
  assert.equal((await admin('POST', RUNS, { folder: join(w.place.home, 'other'), task: 'c' })).json.refusal?.cause, 'isolated_run_busy')
  assert.match((await hypernova(w, ['limit'])).out, /Isolated sessions at once from this command: 3\n/)
  await until('all three to be taken back', async () => (await admin('GET', '/api/isolated')).json.runCount === 3, { ms: 20_000 })
  const back = (await admin('GET', '/api/isolated')).json
  assert.equal(back.commandLimit, 3)
  assert.deepEqual(back.running.map((r: any) => r.ref).sort(), [a.json.ref, b.json.ref, c.json.ref].sort())
  for (const x of [a, b, c]) {
    const s = await steps(x.json.ref)
    assert.equal(s.session.endBy, x.json.endBy, 'each its own limit')
    assert.equal(s.ended, null)
  }

  await down()
  // As if it had been down until past the first one's limit only.
  const runs = join(w.place.support, 'iso', 'runs')
  for (const dir of readdirSync(runs)) {
    const file = join(runs, dir, 'state.json')
    const st = JSON.parse(readFileSync(file, 'utf8'))
    if (st.ids.includes(a.json.ref)) writeFileSync(file, JSON.stringify({ ...st, endBy: Date.now() - 1000 }))
  }
  await up()
  await until('the first one’s end', async () => (await steps(a.json.ref)).ended, { ms: 20_000 })
  assert.equal((await steps(a.json.ref)).ended.cause, 'time_limit')
  assert.equal((await steps(b.json.ref)).ended, null, 'the other one goes on')
  assert.equal(w.containers().length, 2)
  assert.equal((await admin('POST', RUNS, { folder: w.proj, task: 'again' })).status, 200, 'one place is free again')
  assert.equal((await admin('POST', RUNS, { folder: join(w.place.home, 'other'), task: 'c' })).json.refusal?.cause, 'isolated_run_busy')
})

test('the queue outlives a restart: a start that waits is still there, in its place, and begins when a place frees', async () => {
  for (const r of (await admin('GET', '/api/isolated')).json.running) await admin('POST', `${RUNS}/${r.ref}/stop`, {})
  assert.equal((await hypernova(w, ['limit', '1'])).code, 0)
  w.scenario([{ says: 'Working on it.' }])
  const first = await admin('POST', RUNS, { folder: w.proj, task: 'first' })
  assert.equal(first.status, 200, JSON.stringify(first.json))
  const a = await admin('POST', RUNS, { folder: w.ref, task: 'second\nwith more', queue: true, minutes: 9 })
  const b = await admin('POST', RUNS, { folder: join(w.place.home, 'other'), task: 'third', queue: true })
  assert.equal(a.json.place, 1, JSON.stringify(a.json))
  assert.equal(b.json.place, 2)

  await down()
  await up()
  const back = (await admin('GET', '/api/isolated')).json
  assert.deepEqual(back.queue.map((x: any) => [x.id, x.place, x.task]), [[a.json.id, 1, 'second'], [b.json.id, 2, 'third']])
  assert.equal((await steps(b.json.id)).queued.place, 2)
  await until('the first to be taken back', async () => (await admin('GET', '/api/isolated')).json.runCount === 1, { ms: 20_000 })
  assert.equal((await admin('GET', '/api/isolated')).json.queue.length, 2, 'it still waits: the place is taken')
  await admin('POST', `${RUNS}/${first.json.ref}/stop`, {})
  const began = await until('the first to wait to start', async () => (await steps(a.json.id)).startedAs, { ms: 60_000 })
  assert.equal((await steps(began)).session.folder, w.ref)
  assert.equal((await admin('GET', '/api/isolated')).json.queue.length, 1, 'the next still waits')
})
