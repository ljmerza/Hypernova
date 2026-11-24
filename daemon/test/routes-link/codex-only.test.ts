// Group 2: a server with Codex and no Claude Code anywhere it looks. R4 (the snapshot, and a session with no
// agent named going to Codex) runs before R5 (the day's statistics counting both Codex turns).
//
// The Codex here is the test suite's stand-in, listening on a socket in the scratch folder. Everything the
// server writes goes under one mkdtemp folder, removed at the end.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { mkdirSync, realpathSync, rmSync } from 'node:fs'
import { basename, join } from 'node:path'
import { callDaemon, clearAgentEnv, scratchDir, sleep, throwawayEnv, usePorts, waiter } from '../helpers/e2e.ts'
import { FakeCodex, fakeCodexBin } from '../fake-codex/server.ts'

// ── The world, before any of the server's modules load ────────────────────────────────────────────────
const scratch = scratchDir('hn-routes-codex-', false)
const home = join(scratch, 'home')
const claudeConfig = join(scratch, 'claude-config')
const codexDir = join(scratch, 'codex-tools')
for (const dir of [home, claudeConfig, codexDir, join(scratch, 'zdot'), join(scratch, 'tmp')]) mkdirSync(dir, { recursive: true })
const projectDir = join(home, 'orchard-survey')
mkdirSync(projectDir)
const projectPath = realpathSync(projectDir)

clearAgentEnv()
throwawayEnv(scratch, { HOME: home, CLAUDE_CONFIG_DIR: claudeConfig })
delete process.env.CLAUDE_BIN
// No Claude Code anywhere the server looks: its usual places are under the (empty) home.
process.env.PATH = '/usr/bin:/bin'
process.env.HYPERNOVA_CODEX = fakeCodexBin(join(codexDir, 'codex'))
const codexSocket = join(scratch, 'cx.sock')
process.env.HYPERNOVA_CODEX_SOCKET = codexSocket

const codex = new FakeCodex()
await codex.start(codexSocket)

const ports = await usePorts()

const { settings, adminToken } = await import('../../src/store.ts')
const { listSessions } = await import('../../src/hub.ts')
const { startServers } = await import('../../src/http.ts')

// Codex on for the server, and the home as the projects folder (the project folder is inside it).
settings.codex = true
settings.projectsRoot = realpathSync(home)

/** A call on the local route, as the server's own command line makes it. */
const local = (method: string, path: string, body?: unknown) => callDaemon(ports.local, adminToken, method, path, body)

let lastSeen = 'nothing yet'
const until = waiter({ ms: 5_000, every: 50, detail: () => lastSeen })

const stateOf = (id: string): string => {
  const found = listSessions().find((s) => s.id === id)
  lastSeen = found ? `session ${id} is ${found.state}` : `session ${id} is not listed (${listSessions().length} listed)`
  return found?.state ?? 'missing'
}

// ── The server ─────────────────────────────────────────────────────────────────────────────────────────
let close: (() => Promise<void>) | undefined

before(async () => {
  close = startServers()
  await until(
    'GET /v1/health to answer 200 on the local route',
    async () => {
      try {
        const res = await local('GET', '/v1/health')
        lastSeen = `health status ${res.status}`
        return res.status === 200
      } catch (e) {
        lastSeen = String(e)
        return false
      }
    },
    10_000,
  )
})

after(async () => {
  try {
    if (close) await close()
  } finally {
    try {
      await codex.close()
    } finally {
      rmSync(scratch, { recursive: true, force: true })
    }
  }
})

const sessionIds: string[] = []

// ── R4 ─────────────────────────────────────────────────────────────────────────────────────────────────

test('with no Claude Code installed the snapshot says so, and says Codex is there', async () => {
  let snapshot: any = null
  await until('the snapshot to show Codex available', async () => {
    const res = await local('GET', '/v1/snapshot')
    lastSeen = `snapshot status ${res.status}, codex part ${JSON.stringify(res.json?.codex)}`
    snapshot = res.json
    return res.status === 200 && res.json?.codex?.available === true
  })
  const claude = snapshot.claude
  assert.ok(claude && typeof claude === 'object', `a claude part: ${JSON.stringify(snapshot)}`)
  assert.equal(typeof claude.sdk, 'boolean', `sdk is a boolean: ${JSON.stringify(claude)}`)
  assert.deepEqual(claude, {
    available: false,
    version: null,
    agents: false,
    loginContinue: true,
    startMode: 'default',
    update: null,
    sdk: claude.sdk,
  })
  assert.equal(snapshot.codex.available, true)
})

test('a session asked for without naming an agent goes to Codex and finishes its turn', async () => {
  const res = await local('POST', '/v1/sessions', { projectPath, prompt: `count the pear trees ${randomBytes(4).toString('hex')}` })
  assert.equal(res.status, 200, res.text)
  assert.equal(res.json?.session?.agent, 'codex', `the session's agent: ${res.text}`)
  const id = res.json.session.id as string
  assert.equal(typeof id, 'string')
  sessionIds.push(id)
  await until(`the Codex session ${id} to go idle`, () => stateOf(id) === 'idle')
  assert.equal(listSessions().find((s) => s.id === id)?.agent, 'codex', 'the hub lists it as a Codex session')
})

// ── R5 ─────────────────────────────────────────────────────────────────────────────────────────────────

test("the day's statistics count Codex's sessions, turns, time and tokens", async () => {
  const res = await local('POST', '/v1/sessions', { agent: 'codex', projectPath, prompt: `map the apple rows ${randomBytes(4).toString('hex')}` })
  assert.equal(res.status, 200, res.text)
  assert.equal(res.json?.session?.agent, 'codex', res.text)
  const id = res.json.session.id as string
  sessionIds.push(id)
  await until(`the second Codex session ${id} to go idle`, () => stateOf(id) === 'idle')
  await sleep(50)
  assert.equal(sessionIds.length, 2, 'both sessions were started (the first in the test before)')

  // Asked once, after both turns are over: a report is reused for 15 s.
  const report = await local('GET', '/v2/activity?period=day')
  assert.equal(report.status, 200, report.text)
  const a = report.json
  const shown = JSON.stringify(a)

  const cx = a?.perAgent?.codex
  assert.ok(cx, `perAgent.codex is present: ${shown}`)
  assert.equal(typeof cx.ms, 'number')
  assert.ok(cx.ms > 0, `Codex's time is above 0: ${cx.ms}`)
  assert.equal(cx.sessions, 2, 'two Codex sessions today')
  assert.equal(cx.asked, 2, 'two prompts asked of Codex')
  assert.equal(cx.tokens, 2 * 1050, 'each turn counts 1000 input + 50 output tokens')
  assert.equal(a.perAgent.claude?.ms, 0, `no Claude time: ${JSON.stringify(a.perAgent.claude)}`)
  assert.equal(a.effort?.summedMs, cx.ms, 'the summed effort is all Codex')
  assert.equal(a.usage?.cacheRead, 400, 'two turns of 200 cached input tokens')
  assert.equal(a.newSessions, 2)
  assert.equal(a.projects?.[0]?.name, basename(projectPath), `projects: ${JSON.stringify(a.projects)}`)
  assert.equal(a.projects?.[0]?.path, projectPath)
  assert.ok(Array.isArray(a.trailing30) && a.trailing30.length > 0, `trailing30: ${JSON.stringify(a.trailing30)}`)
  assert.equal(a.trailing30[a.trailing30.length - 1].codexMs, cx.ms, "today's Codex time in trailing30")
  assert.notEqual(a.longestRun, null, 'a Codex session can be the longest run')
  assert.notEqual(a.longestRun, undefined, 'longestRun is in the report')
})
