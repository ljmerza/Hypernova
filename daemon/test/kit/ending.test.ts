// K rows: endRecorded() against long-sleeping children of this file's own, and stopAgentDaemon() against stand-ins
// of its own. A signal reaches only those children: through their handles, or by the pids they had, recorded here.
import assert from 'node:assert/strict'
import { spawn, type ChildProcess } from 'node:child_process'
import { mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { after, test } from 'node:test'
import { endRecorded, standInClaude, stopAgentDaemon, throwaway } from '../helpers/kit.ts'
import { childEnv, fixture, run } from './fixtures/child.ts'

const place = await throwaway('kit-ending-', { clean: true, quiet: true })

const children: ChildProcess[] = []
after(() => {
  for (const child of children) if (child.exitCode === null && child.signalCode === null) child.kill('SIGKILL')
})

/** A child that sleeps a minute, once it has started. */
async function sleeper(): Promise<ChildProcess & { pid: number }> {
  const child = spawn(process.execPath, [fixture('sleeper.ts')], { env: childEnv(), stdio: ['ignore', 'pipe', 'inherit'] })
  children.push(child)
  await new Promise((done) => child.stdout!.once('data', done))
  return child as ChildProcess & { pid: number }
}
const ended = (child: ChildProcess): Promise<NodeJS.Signals | null> =>
  child.exitCode !== null || child.signalCode !== null ? Promise.resolve(child.signalCode) : new Promise((done) => child.once('exit', (_code, signal) => done(signal)))
const alive = (child: ChildProcess): boolean => child.exitCode === null && child.signalCode === null

test('K1: every *.json record’s pid is sent SIGKILL; everything else is passed over and nothing is deleted', async () => {
  const [one, two, three, txt, stringPid, otherField] = await Promise.all([sleeper(), sleeper(), sleeper(), sleeper(), sleeper(), sleeper()])
  const terminals = place.at('support', 'terminals')
  const sessions = place.at('support', 'sessions')
  mkdirSync(terminals, { recursive: true })
  mkdirSync(sessions, { recursive: true })
  writeFileSync(`${terminals}/one.json`, JSON.stringify({ pid: one.pid, name: 'shell', started: 1 }))
  writeFileSync(`${terminals}/two.json`, JSON.stringify({ id: 'b', pid: two.pid }))
  writeFileSync(`${sessions}/three.json`, JSON.stringify({ pid: three.pid, cwd: place.dir }))
  writeFileSync(`${sessions}/txt.txt`, JSON.stringify({ pid: txt.pid }))
  writeFileSync(`${sessions}/string.json`, JSON.stringify({ pid: String(stringPid.pid) }))
  writeFileSync(`${sessions}/other.json`, JSON.stringify({ holder: otherField.pid }))
  writeFileSync(`${sessions}/broken.json`, '{ "pid": ')
  writeFileSync(`${sessions}/empty.json`, '')
  writeFileSync(`${sessions}/null.json`, 'null')
  mkdirSync(`${sessions}/folder.json`)
  const before = [readdirSync(terminals), readdirSync(sessions)]

  const returned = endRecorded([place.at('support', 'missing'), terminals, sessions, place.at('nowhere', 'at', 'all')])
  assert.equal(returned, undefined)
  assert.deepEqual(await Promise.all([one, two, three].map(ended)), ['SIGKILL', 'SIGKILL', 'SIGKILL'])
  assert.deepEqual([readdirSync(terminals), readdirSync(sessions)], before)
  assert.equal(readFileSync(`${terminals}/one.json`, 'utf8'), JSON.stringify({ pid: one.pid, name: 'shell', started: 1 }))

  // Give a wrongly sent signal time to land before looking.
  await new Promise((done) => setTimeout(done, 100))
  assert.equal(alive(txt), true, 'a .txt record is left alone')
  assert.equal(alive(stringPid), true, 'a pid that is not a number is passed over')
  assert.equal(alive(otherField), true, 'a record without pid is passed over')
})

test('K1: processes already gone, and an empty list, are passed over quietly', async () => {
  const gone = await sleeper()
  const records = place.at('gone-records')
  mkdirSync(records)
  writeFileSync(`${records}/gone.json`, JSON.stringify({ pid: gone.pid }))
  gone.kill('SIGKILL')
  await ended(gone)
  assert.doesNotThrow(() => endRecorded([records]))
  assert.doesNotThrow(() => endRecorded([]))
})

test('K2: runs bin with daemon stop --any in cwd, and resolves to nothing when it ends', async () => {
  const said = place.at('k2', 'said.txt')
  const bin = standInClaude(place, {
    name: 'k2/claude',
    bin: false,
    script: `#!/bin/sh\nprintf '%s|' "$@" > '${said}'\npwd >> '${said}'\n`,
  })
  const cwd = place.at('k2', 'project')
  mkdirSync(cwd)
  assert.equal(await stopAgentDaemon(bin, cwd), undefined)
  assert.equal(readFileSync(said, 'utf8'), `daemon|stop|--any|${cwd}\n`)
})

test('K2: a non-zero exit and a missing program both resolve', async () => {
  const failing = standInClaude(place, { name: 'k2/failing', bin: false, script: '#!/bin/sh\necho failing >&2\nexit 3\n' })
  assert.equal(await stopAgentDaemon(failing, place.dir), undefined)
  assert.equal(await stopAgentDaemon(place.at('k2', 'no-such-program'), place.dir), undefined)
  assert.equal(await stopAgentDaemon(failing, place.at('k2', 'no-such-folder')), undefined)
})

test('K2: the program’s output is not shown', async () => {
  const noisy = standInClaude(place, { name: 'k2/noisy', bin: false, script: '#!/bin/sh\necho NOISE-OUT\necho NOISE-ERR >&2\nexit 1\n' })
  const ran = await run(fixture('stop-child.ts'), [noisy, place.dir])
  assert.deepEqual([ran.code, ran.stdout, ran.stderr], [0, 'KIT settled undefined\n', ''])
})
