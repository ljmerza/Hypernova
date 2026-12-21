// Where an isolated session's project folder's git stood when its container began is recorded with the session, an app's start too
// (docs/PROTOCOL.md, "Review and bring back", "Where it started"): Review changes counts the copy's commits from there. Through the real
// start route, with a stand-in for Docker (command-kit.ts), as start-race.test.ts starts one; it needs a real terminal, so not where node-pty
// isn't built. The review itself is in review.test.ts.
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import type { Exchange, Route } from '../../src/http/kit.ts'
import { pairedDaemon } from '../helpers/kit.ts'
import { LINUX_ONLY, clearWorld, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 60_000 }, fn)
const w = await isolatedWorld('hn-iso-start-record-')
const { place } = w
const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const { STICKY_FILE } = await import('../../src/iso/paths.ts')
const { isolatedStartRoute } = await import('../../src/iso/route.ts')
const { answer } = await import('../../src/http/kit.ts')
const { createSharedChat, scanTtys } = await import('../../src/terms.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-start-record-device-token-0123456789' })
const S = settings as Record<string, unknown>
const timers: NodeJS.Timeout[] = []
before(async () => {
  if (LINUX_ONLY) return
  await daemon.open()
  Object.assign(S, { isolated: true, isolatedCommand: true, isolatedLocalNetwork: true })
  timers.push(setInterval(hub.scanRegistry, 300), setInterval(scanTtys, 300))
})
afterEach(async () => {
  await iso.endAll('ended')
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await iso.endAll('test_over')
  await clearWorld(w)
})

const folder = (name: string): string => {
  const at = join(place.home, name)
  mkdirSync(at, { recursive: true })
  return at
}
const git = (cwd: string, ...args: string[]): string => execFileSync('git', ['-c', 'user.name=Test', '-c', 'user.email=test@example.test', ...args], { cwd, encoding: 'utf8' }).trim()

/** An app's start of an isolated session in [cwd], through the real route; the session's id. */
async function phoneStart(cwd: string): Promise<string> {
  const next: Route = async (call) => {
    const b = await call.body()
    answer(call.res, 200, { chat: { ref: createSharedChat({ cwd: b.workspacePath, prompt: b.prompt }) } })
    return true
  }
  let text = ''
  const res = { statusCode: 200, setHeader: () => res, end: (t: string) => void (text = t) }
  const path = '/api/chats'
  const body = { workspacePath: cwd, prompt: 'the phone’s', isIsolated: true, confirmIsolated: true, isolatedNetwork: 'internet', isolatedFolders: [] }
  const call = { req: {}, res, url: new URL(path, 'http://local'), method: 'POST', path, deviceId: 'phone', admin: false, lan: true, body: async () => body }
  await isolatedStartRoute({ next, on: () => true, localNetwork: () => true })(call as unknown as Exchange)
  return JSON.parse(text).chat.ref
}

test('an app’s start records where its folder’s git stood: its commit, or none for a folder that is no repository', async () => {
  const repo = folder('repo')
  git(repo, 'init', '-q', '-b', 'main')
  writeFileSync(join(repo, 'a.txt'), 'one\n')
  git(repo, 'add', '-A')
  git(repo, 'commit', '-qm', 'start')
  const head = git(repo, 'rev-parse', 'HEAD')
  const id = await phoneStart(repo)
  await until('its start on record', () => iso.startOf(id) !== undefined)
  assert.deepEqual(iso.startOf(id), { head })
  assert.deepEqual(JSON.parse(readFileSync(STICKY_FILE, 'utf8'))[id].start, { head }, 'kept with the session, for after a restart')
  const plain = folder('plain')
  const other = await phoneStart(plain)
  await until('its start on record', () => iso.startOf(other) !== undefined)
  assert.deepEqual(iso.startOf(other), { head: null })
})
