// A remote MCP server that refuses the connection, and what it said reaching the phone's API: the real Claude Code in a throwaway home
// against the fake provider, a stand-in HTTP server on 127.0.0.1 that answers `initialize` with HTTP 403 and a JSON-RPC error, and a
// shared terminal whose /mcp the session's MCP route reads. Claude Code 2.1.329 shows the error as the server page's "Server message".
// Nothing reaches a model. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { existsSync, readFileSync, realpathSync, writeFileSync } from 'node:fs'
import type { AddressInfo } from 'node:net'
import { join } from 'node:path'
import { CLAUDE_MISSING, locateClaude } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''
const place = await throwaway('hn-mcpmsg-', { clean: true, quiet: true, ports: true, make: ['proj', 'logs'], env: realClaude ? { CLAUDE_BIN: bin } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const proj = place.at('proj')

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
useProvider(claudeDir, fake.url)
writeFileSync(
  join(claudeDir, '.claude.json'),
  JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true, mcpServers: { gate: { type: 'http', url: `http://127.0.0.1:${gatePort}/mcp` } } } } }),
)

const hub = await import('../src/hub.ts')
const { createSharedChat: createSharedSession, menusQuiet, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { showsMcpDialog } = await import('../src/mcp-screen.ts')
const TOKEN = 'test-device-token-mcp-message-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })
const API = daemon.api

const until = (what: string, check: () => unknown, ms = 45_000) => waitFor(what, check, { ms, every: 150 })
const transcript = (id: string) => {
  const p = hub.transcriptFile(hub.getChat(id)!.workFolder, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}

const timers: NodeJS.Timeout[] = []
before(async () => {
  if (skip) return
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  if (realClaude) await stopAgentDaemon(bin, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
  gate.close()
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
