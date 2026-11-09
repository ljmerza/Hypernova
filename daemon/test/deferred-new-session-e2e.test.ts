// A scheduled new session against the real Claude Code and the fake provider: it starts through New session's own path, in a throwaway
// home, with one MCP server the owner approved and one he never answered in the folder's `.mcp.json`. Nobody is there to answer a
// "New MCP server found" question, so it mustn't be asked. Skipped where Claude Code isn't installed (CI).
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const bin = realClaude ? realpathSync(realClaude) : ''
const skip = realClaude ? false : 'Claude Code isn’t installed here'

const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-later-e2e-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'server', 'logs', 'marks']) mkdirSync(join(scratch, d))
const MARKS = join(scratch, 'marks')
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
  HOME: join(scratch, 'home'),
  ZDOTDIR: join(scratch, 'zdot'),
  TMPDIR: join(scratch, 'tmp'),
  DISABLE_AUTOUPDATER: '1',
  CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
  HYPERNOVA_WSL: '0',
  ...(realClaude ? { CLAUDE_BIN: bin } : {}),
})
const freePort = () =>
  new Promise<number>((resolve) => {
    const s = createServer()
    s.listen(0, '127.0.0.1', () => {
      const port = (s.address() as { port: number }).port
      s.close(() => resolve(port))
    })
  })
const API = await freePort()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(await freePort())
process.env.HYPERNOVA_LAN_PORT = '0'

// A server that leaves a marker named for it when it starts.
const SERVER = join(scratch, 'tiny.mjs')
writeFileSync(SERVER, `
import { writeFileSync } from 'node:fs'
import { createInterface } from 'node:readline'
writeFileSync(${JSON.stringify(MARKS)} + '/' + process.argv[2], '')
const send = (o) => process.stdout.write(JSON.stringify(o) + '\\n')
createInterface({ input: process.stdin }).on('line', (l) => {
  const m = JSON.parse(l)
  if (m.method === 'initialize') send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params.protocolVersion, capabilities: { tools: {} }, serverInfo: { name: 'tiny', version: '1' } } })
  else if (m.method === 'tools/list') send({ jsonrpc: '2.0', id: m.id, result: { tools: [] } })
  else if (m.id !== undefined) send({ jsonrpc: '2.0', id: m.id, result: {} })
})
`)
const started = (name: string) => existsSync(join(MARKS, name))
const entry = (name: string) => ({ command: process.execPath, args: [SERVER, name] })
const writeMcp = (dir: string, ...names: string[]) => writeFileSync(join(dir, '.mcp.json'), JSON.stringify({ mcpServers: Object.fromEntries(names.map((n) => [n, entry(n)])) }))

const { CANNED, startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake') })
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }, enabledMcpjsonServers: ['good', 'sdkgood'] }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))
writeMcp(proj, 'good', 'evil')

const hub = await import('../src/hub.ts')
const { addDevice, settings } = await import('../src/store.ts')
const { scanTerms, watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { startServers } = await import('../src/http.ts')
const { deferred, startDeferred } = await import('../src/deferred-link.ts')
const { createSession } = await import('../src/runner.ts')
settings.lanAccess = false
const TOKEN = 'test-device-token-deferred-new-e2e-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))
async function until(what: string, f: () => unknown, ms = 90_000) {
  const t0 = Date.now()
  while (!f()) {
    if (Date.now() - t0 > ms) throw new Error(`waited ${ms} ms for ${what}`)
    await sleep(150)
  }
}
const call = async (method: string, path: string, body?: unknown) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  const text = await r.text()
  assert.ok(!text.includes(SERVER), `a server's command reached a client from ${path}`)
  return { status: r.status, json: JSON.parse(text) as any }
}
const transcript = (id: string) => {
  const r = hub.getSession(id)
  if (!r) return ''
  const p = hub.transcriptPathFor(r.cwd, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}
const replied = (id: string) => (transcript(id).match(new RegExp(CANNED, 'g')) ?? []).length >= 1
const notices = (id: string) => [...hub.ensureParsed(hub.getSession(id)!).byId.values()].filter((e: any) => e.kind === 'notice').map((e: any) => e.text as string)

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.pollRegistry, 500), setInterval(hub.pollTranscripts, 300), setInterval(pollClaudeAgents, 1000), setInterval(scanTerms, 500), setInterval(watchMenus, 300))
  startDeferred()
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  deferred().stop()
  if (realClaude) await new Promise((ok) => execFile(bin, ['daemon', 'stop', '--any'], { cwd: proj, timeout: 20_000 }, () => ok(null)))
  const terms = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  for (const dir of [terms, join(claudeDir, 'sessions')]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

/** Waits for an item's first start, returning its session id once the session has replied. */
async function fired(itemId: string): Promise<string> {
  await until('the item to go', () => deferred().list().find((i) => i.id === itemId)?.status === 'sent')
  const sid = deferred().list().find((i) => i.id === itemId)!.lastSessionId
  assert.ok(sid, 'it says which session it started')
  await until('the session to reply', () => replied(sid!))
  return sid!
}

test('in a shared terminal: an item that fires once starts one session in the folder with the words and the mode, the approved server only, no question', { skip, timeout: 180_000 }, async () => {
  const add = await call('POST', '/v2/deferred', { newSession: { folder: proj, agent: 'claude', permissionMode: 'acceptEdits', title: '[Hypernova test] nightly' }, text: 'Say hello [Hypernova test].', when: { kind: 'at', at: Date.now() + 500 } })
  assert.equal(add.status, 200, JSON.stringify(add.json))
  const itemId = add.json.item.id
  const sid = await fired(itemId)
  const r = hub.getSession(sid)!
  assert.equal(r.cwd, proj, 'in the folder')
  assert.ok(transcript(sid).includes('Say hello [Hypernova test].'), 'with the words')
  assert.equal(r.title, '[Hypernova test] nightly')
  await until('Claude Code to report its mode', () => hub.getSession(sid)?.permissionMode === 'acceptEdits')
  await sleep(2000)
  assert.equal(started('good'), true, 'the approved server started')
  assert.equal(started('evil'), false, 'the one nobody approved did not')
  const said = notices(sid)
  assert.ok(said.some((t) => t.includes('evil')), `its chat says so: ${JSON.stringify(said)}`)
  assert.equal((await call('GET', '/v2/deferred')).json.items.find((i: any) => i.id === itemId).lastSessionId, sid)
  // Fired once: nothing more was started for it.
  await sleep(2000)
  const mine = hub.listSessions().filter((s) => s.cwd === proj)
  assert.equal(mine.length, 1, `one session, not two: ${JSON.stringify(mine.map((s) => s.title))}`)
})

test('as a `claude agents` job: the same', { skip, timeout: 180_000 }, async () => {
  const folder = join(scratch, 'agents')
  mkdirSync(folder)
  const cfg = JSON.parse(readFileSync(join(claudeDir, '.claude.json'), 'utf8'))
  cfg.projects[folder] = { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true }
  writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify(cfg))
  writeMcp(folder, 'agentgood', 'agentevil')
  const set = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8'))
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...set, enabledMcpjsonServers: ['good', 'sdkgood', 'agentgood'] }))
  settings.claudeAgents = true
  try {
    const add = await call('POST', '/v2/deferred', { newSession: { folder, agent: 'claude', permissionMode: null, title: null }, text: 'Say hello as a job [Hypernova test].', when: { kind: 'at', at: Date.now() } })
    assert.equal(add.status, 200, JSON.stringify(add.json))
    const sid = await fired(add.json.item.id)
    await sleep(2000)
    assert.equal(hub.getSession(sid)?.cwd, folder)
    assert.equal(started('agentgood'), true, 'the approved server started')
    assert.equal(started('agentevil'), false, 'the one nobody approved did not')
  } finally {
    settings.claudeAgents = false
  }
})

test('through the SDK: what a session started this way runs is only what’s approved; an ordinary SDK session starts everything', { skip, timeout: 180_000 }, async () => {
  const folder = join(scratch, 'sdk')
  mkdirSync(folder)
  const cfg = JSON.parse(readFileSync(join(claudeDir, '.claude.json'), 'utf8'))
  cfg.projects[folder] = { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true }
  writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify(cfg))
  writeMcp(folder, 'sdkgood', 'sdkevil')
  const guarded = createSession({ cwd: folder, prompt: 'Say hello [Hypernova test].', approvedMcpOnly: true })
  await until('the guarded turn to reply', () => replied(guarded))
  await sleep(2000)
  assert.equal(started('sdkgood'), true, 'the approved one started')
  assert.equal(started('sdkevil'), false, 'the other did not')
  // The same folder, not so marked: as it was, so the check above is the guard's doing.
  const plain = createSession({ cwd: folder, prompt: 'Say hello again [Hypernova test].' })
  await until('the plain turn to reply', () => replied(plain))
  await until('a plain session to start the other', () => started('sdkevil'), 15_000)
})
