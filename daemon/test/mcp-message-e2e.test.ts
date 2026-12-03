// A remote MCP server that refuses the connection, and what it said reaching the phone's API: the real Claude Code in a throwaway home
// against the fake provider, a stand-in HTTP server on 127.0.0.1 that answers `initialize` with HTTP 403 and a JSON-RPC error, and a
// shared terminal whose /mcp the session's MCP route reads. Claude Code 2.1.329 shows the error as the server page's "Server message".
// Nothing reaches a model. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { createServer } from 'node:http'
import { existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import type { AddressInfo } from 'node:net'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, scratchDir, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''
const scratch = scratchDir('hn-mcpmsg-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'logs']) mkdirSync(join(scratch, d))
throwawayEnv(scratch, { HYPERNOVA_LOGS: join(scratch, 'logs'), CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: bin } : {}) })
const { api: API } = await usePorts()

// Long enough to wrap at the terminal's 100 columns, with a token Claude Code leaves as it is.
const SECRET = 'PLANTEDrefusalToken9f8e7d6c5b4a3210fedcba98765432'
const WORDS = 'This workspace only accepts approved clients and yours was refused at the door because its invitation has lapsed. Token presented: --token'
const SAID = `${WORDS} ${SECRET}`
const refusals: string[] = []
const gate = createServer((req, res) => {
  let body = ''
  req.on('data', (c) => (body += c))
  req.on('end', () => {
    let id: unknown = null
    try {
      const m = JSON.parse(body)
      id = m.id ?? null
      refusals.push(String(m.method))
    } catch {}
    res.writeHead(403, { 'content-type': 'application/json' }).end(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32003, message: SAID } }))
  })
})
await new Promise<void>((ok) => gate.listen(0, '127.0.0.1', ok))
const gatePort = (gate.address() as AddressInfo).port

const { CANNED, launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake') })
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(
  join(claudeDir, '.claude.json'),
  JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true, mcpServers: { gate: { type: 'http', url: `http://127.0.0.1:${gatePort}/mcp` } } } } }),
)

const hub = await import('../src/hub.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { createSharedChat: createSharedSession, menusQuiet, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const { showsMcpDialog } = await import('../src/mcp-screen.ts')
const TOKEN = 'test-device-token-mcp-message-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 45_000, every: 150 })
const transcript = (id: string) => {
  const p = hub.transcriptFile(hub.getChat(id)!.workFolder, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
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
  gate.close()
  rmSync(scratch, { recursive: true, force: true })
})

test('a shared terminal: a remote server’s refusal reaches the phone’s MCP tab as its server message, masked', { skip, timeout: 180_000 }, async () => {
  const id = createSharedSession({ cwd: proj, prompt: '[Hypernova test] a refusing server' })
  await until('its first reply', () => transcript(id).includes(CANNED))
  await until('its holder', () => !!termOf(id))
  await until('the server to have been asked', () => refusals.includes('initialize'))

  let sawMenu = false
  const watch = setInterval(() => {
    if (hub.getChat(id)?.dialog) sawMenu = true
  }, 50)
  const r = await fetch(`http://127.0.0.1:${API}/api/chats/${id}/tool-servers/connected`, { headers: { authorization: `Bearer ${TOKEN}`, protocol: '2' } })
  clearInterval(watch)
  const text = await r.text()
  assert.equal(r.status, 200, text)
  const reply = JSON.parse(text)
  const row = reply.connections.find((s: any) => s.handle === 'gate')
  assert.ok(row, text)
  assert.equal(row.standing, 'needs-auth')
  // Whole, though the terminal wrapped it, and with the token masked.
  assert.equal(row.serverMessage, `${WORDS} •••`)
  assert.ok(!text.includes(SECRET.slice(0, 12)) && !text.includes(SECRET.slice(-12)), 'a piece of the token reached the phone')
  assert.ok(!text.includes(`${gatePort}`), 'the page’s URL line reached the phone')
  assert.equal(sawMenu, false, 'the daemon’s own look at /mcp was offered to the phones as a question')
  assert.equal(menusQuiet.size, 0)
  await until('the box again', async () => !showsMcpDialog((await termScreen(termOf(id)!))?.text ?? ''))
})
