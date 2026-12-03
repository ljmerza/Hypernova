// A scheduled new session against the real Claude Code and the fake provider: it starts through New session's own path, in a throwaway
// home, with one MCP server the owner approved and one he never answered in the folder's `.mcp.json`. Nobody is there to answer a
// "New MCP server found" question, so it mustn't be asked. Skipped where Claude Code isn't installed (CI).
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const bin = realClaude ? realpathSync(realClaude) : ''
const skip = realClaude ? false : CLAUDE_MISSING

const scratch = scratchDir('hn-later-e2e-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'server', 'logs', 'marks']) mkdirSync(join(scratch, d))
const MARKS = join(scratch, 'marks')
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, HYPERNOVA_WSL: '0', ...(realClaude ? { CLAUDE_BIN: bin } : {}) })
const { api: API } = await usePorts()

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

const { CANNED, launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake') })
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }, enabledMcpjsonServers: ['good', 'sdkgood'] }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))
writeMcp(proj, 'good', 'evil')

const hub = await import('../src/hub.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { scanTtys: scanTerms, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const { deferred, startDeferred } = await import('../src/deferred-link.ts')
const { createChat: createSession } = await import('../src/runner.ts')
settings.lanAccess = false
const TOKEN = 'test-device-token-deferred-new-e2e-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 90_000, every: 150 })
const call = async (method: string, path: string, body?: unknown) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, protocol: '2', 'content-type': 'application/json' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  const text = await r.text()
  assert.ok(!text.includes(SERVER), `a server's command reached a client from ${path}`)
  return { status: r.status, json: JSON.parse(text) as any }
}
const transcript = (id: string) => {
  const r = hub.getChat(id)
  if (!r) return ''
  const p = hub.transcriptFile(r.workFolder, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}
const replied = (id: string) => (transcript(id).match(new RegExp(CANNED, 'g')) ?? []).length >= 1
const notices = (id: string) => [...hub.readerFor(hub.getChat(id)!).byId.values()].filter((e: any) => e.kind === 'notice').map((e: any) => e.text as string)

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(pollClaudeAgents, 1000), setInterval(scanTerms, 500), setInterval(watchMenus, 300))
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
  const add = await call('POST', '/api/later', { startChat: { directory: proj, engine: 'claude', askMode: 'acceptEdits', heading: '[Hypernova test] nightly' }, content: 'Say hello [Hypernova test].', schedule: { category: 'once', moment: Date.now() + 500 } })
  assert.equal(add.status, 200, JSON.stringify(add.json))
  const itemId = add.json.planned.ref
  const sid = await fired(itemId)
  const r = hub.getChat(sid)!
  assert.equal(r.workFolder, proj, 'in the folder')
  assert.ok(transcript(sid).includes('Say hello [Hypernova test].'), 'with the words')
  assert.equal(r.heading, '[Hypernova test] nightly')
  await until('Claude Code to report its mode', () => hub.getChat(sid)?.askMode === 'acceptEdits')
  await sleep(2000)
  assert.equal(started('good'), true, 'the approved server started')
  assert.equal(started('evil'), false, 'the one nobody approved did not')
  const said = notices(sid)
  assert.ok(said.some((t) => t.includes('evil')), `its chat says so: ${JSON.stringify(said)}`)
  assert.equal((await call('GET', '/api/later')).json.scheduled.find((i: any) => i.ref === itemId).lastChatRef, sid)
  // Fired once: nothing more was started for it.
  await sleep(2000)
  const mine = hub.listChats().filter((s) => s.workFolder === proj)
  assert.equal(mine.length, 1, `one session, not two: ${JSON.stringify(mine.map((s) => s.heading))}`)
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
    const add = await call('POST', '/api/later', { startChat: { directory: folder, engine: 'claude', askMode: null, heading: null }, content: 'Say hello as a job [Hypernova test].', schedule: { category: 'once', moment: Date.now() } })
    assert.equal(add.status, 200, JSON.stringify(add.json))
    const sid = await fired(add.json.planned.ref)
    await sleep(2000)
    assert.equal(hub.getChat(sid)?.workFolder, folder)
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
