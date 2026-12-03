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
import { StandInCodex, fakeCodexExe } from '../fake-codex/server.ts'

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
process.env.HYPERNOVA_CODEX = fakeCodexExe(join(codexDir, 'codex'))
const codexSocket = join(scratch, 'cx.sock')
process.env.HYPERNOVA_CODEX_SOCKET = codexSocket

const codex = new StandInCodex()
await codex.start(codexSocket)

const ports = await usePorts()

const { settings, ownerToken: adminToken } = await import('../../src/store.ts')
const { listChats: listSessions } = await import('../../src/hub.ts')
const { openListeners: startServers } = await import('../../src/http.ts')

// Codex on for the server, and the home as the projects folder (the project folder is inside it).
settings.codex = true
settings.projectsRoot = realpathSync(home)

/** A call on the local route, as the server's own command line makes it. */
const local = (method: string, path: string, body?: unknown) => callDaemon(ports.local, adminToken, method, path, body)

let lastSeen = 'nothing yet'
const until = waiter({ ms: 5_000, every: 50, detail: () => lastSeen })

const stateOf = (id: string): string => {
  const found = listSessions().find((s) => s.ref === id)
  lastSeen = found ? `session ${id} is ${found.condition}` : `session ${id} is not listed (${listSessions().length} listed)`
  return found?.condition ?? 'missing'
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
    const res = await local('GET', '/api/overview')
    lastSeen = `snapshot status ${res.status}, codex part ${JSON.stringify(res.json?.codex)}`
    snapshot = res.json
    return res.status === 200 && res.json?.codex?.present === true
  })
  const claude = snapshot.claude
  assert.ok(claude && typeof claude === 'object', `a claude part: ${JSON.stringify(snapshot)}`)
  assert.equal(typeof claude.hasAgentKit, 'boolean', `hasAgentKit is a boolean: ${JSON.stringify(claude)}`)
  assert.deepEqual(claude, {
    present: false,
    release: null,
    asJobs: false,
    loginContinue: true,
    startMode: 'default',
    upgrade: null,
    hasAgentKit: claude.hasAgentKit,
  })
  assert.equal(snapshot.codex.present, true)
})

test('a session asked for without naming an agent goes to Codex and finishes its turn', async () => {
  const res = await local('POST', '/api/chats', { workspacePath: projectPath, prompt: `count the pear trees ${randomBytes(4).toString('hex')}` })
  assert.equal(res.status, 200, res.text)
  assert.equal(res.json?.chat?.engine, 'codex', `the session's engine: ${res.text}`)
  const id = res.json.chat.ref as string
  assert.equal(typeof id, 'string')
  sessionIds.push(id)
  await until(`the Codex session ${id} to go idle`, () => stateOf(id) === 'resting')
  assert.equal(listSessions().find((s) => s.ref === id)?.engine, 'codex', 'the hub lists it as a Codex session')
})

// ── R5 ─────────────────────────────────────────────────────────────────────────────────────────────────

test("the day's statistics count Codex's sessions, turns, time and tokens", async () => {
  const res = await local('POST', '/api/chats', { engine: 'codex', workspacePath: projectPath, prompt: `map the apple rows ${randomBytes(4).toString('hex')}` })
  assert.equal(res.status, 200, res.text)
  assert.equal(res.json?.chat?.engine, 'codex', res.text)
  const id = res.json.chat.ref as string
  sessionIds.push(id)
  await until(`the second Codex session ${id} to go idle`, () => stateOf(id) === 'resting')
  await sleep(50)
  assert.equal(sessionIds.length, 2, 'both sessions were started (the first in the test before)')

  // Asked once, after both turns are over: a report is reused for 15 s.
  const report = await local('GET', '/api/stats?span=today')
  assert.equal(report.status, 200, report.text)
  const a = report.json
  const shown = JSON.stringify(a)

  const cx = a?.perEngine?.codex
  assert.ok(cx, `perEngine.codex is present: ${shown}`)
  assert.equal(typeof cx.timeSpent, 'number')
  assert.ok(cx.timeSpent > 0, `Codex's time is above 0: ${cx.timeSpent}`)
  assert.equal(cx.chats, 2, 'two Codex sessions today')
  assert.equal(cx.prompted, 2, 'two prompts asked of Codex')
  assert.equal(cx.units, 2 * 1050, 'each turn counts 1000 input + 50 output tokens')
  assert.equal(a.perEngine.claude?.timeSpent, 0, `no Claude time: ${JSON.stringify(a.perEngine.claude)}`)
  assert.equal(a.timeUse?.summedMs, cx.timeSpent, 'the summed effort is all Codex')
  assert.equal(a.unitTotals?.reusedUnits, 400, 'two turns of 200 cached input tokens')
  assert.equal(a.newChats, 2)
  assert.equal(a.workspaces?.[0]?.handle, basename(projectPath), `workspaces: ${JSON.stringify(a.workspaces)}`)
  assert.equal(a.workspaces?.[0]?.location, projectPath)
  assert.ok(Array.isArray(a.trailing30) && a.trailing30.length > 0, `trailing30: ${JSON.stringify(a.trailing30)}`)
  assert.equal(a.trailing30[a.trailing30.length - 1].codexTimeSpent, cx.timeSpent, "today's Codex time in trailing30")
  assert.notEqual(a.longestRun, null, 'a Codex session can be the longest run')
  assert.notEqual(a.longestRun, undefined, 'longestRun is in the report')
})
