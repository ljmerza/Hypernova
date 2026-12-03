// The real Claude Code against a tiny real MCP server, through the phone's routes, in a throwaway home. Nothing
// here costs tokens: no prompt is ever sent. Skipped where Claude Code isn't installed (CI).
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { createServer as httpServer } from 'node:http'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, locateClaude, scratchDir, usePorts } from './helpers/e2e.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''

const scratch = scratchDir('hn-mcp-e2e-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.CODEX_HOME = join(scratch, 'codex')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_WSL = '0'
process.env.CLAUDE_BIN = bin || join(scratch, 'none')
const CLAUDE = process.env.CLAUDE_CONFIG_DIR
mkdirSync(process.env.HOME, { recursive: true })
mkdirSync(CLAUDE, { recursive: true })

const { api: API } = await usePorts()

const { openListeners: startServers } = await import('../src/http.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { folderId } = await import('../src/mcp-view.ts')
const { backupDir } = await import('../src/agent-settings-edit.ts')
settings.lanAccess = false
const TOKEN = 'mcp-e2e-test-device-token-0123456789abcdef'
addPhone(addDevice, TOKEN, { name: 'Pixel', model: 'Pixel 9' })

let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 100; i++) {
    try {
      if ((await fetch(`http://127.0.0.1:${API}/api/health`)).ok) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

const SECRET = 'PLANTEDe2eSecret0123456789abcdefABCDEF'
const dir = join(scratch, 'work')
mkdirSync(dir, { recursive: true })
const SERVER = join(dir, 'tiny.mjs')
const MARKS = join(dir, 'started.log')
writeFileSync(SERVER, `
import { appendFileSync } from 'node:fs'
import { createInterface } from 'node:readline'
appendFileSync(${JSON.stringify(MARKS)}, JSON.stringify({ label: process.argv[2] ?? null, token: process.env.API_TOKEN ?? null }) + '\\n')
const send = (o) => process.stdout.write(JSON.stringify(o) + '\\n')
const tools = [
  { name: 'echo', description: 'Says back what it is sent.', annotations: { readOnlyHint: true }, inputSchema: { type: 'object', properties: { text: { type: 'string', description: 'What to say' } }, required: ['text'] } },
  { name: 'wipe', description: 'Pretends to wipe.', annotations: { destructiveHint: true }, inputSchema: { type: 'object', properties: {} } },
]
createInterface({ input: process.stdin }).on('line', (l) => {
  const m = JSON.parse(l)
  if (m.method === 'initialize') send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params.protocolVersion, capabilities: { tools: {} }, serverInfo: { name: 'tiny', version: '1.2.3' } } })
  else if (m.method === 'tools/list') send({ jsonrpc: '2.0', id: m.id, result: { tools } })
  else if (m.id !== undefined) send({ jsonrpc: '2.0', id: m.id, result: {} })
})
`)
const marks = () => (existsSync(MARKS) ? readFileSync(MARKS, 'utf8').trim().split('\n').filter(Boolean).map((l) => JSON.parse(l)) : [])

const call = async (method: string, path: string, body?: unknown) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', protocol: '2' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  const text = await r.text()
  assert.ok(!text.includes(SECRET), `a secret reached the phone from ${path}: ${text}`)
  return { status: r.status, body: JSON.parse(text) as any }
}
const q = (o: Record<string, string>) => `?${new URLSearchParams({ engine: 'claude', ...o })}`
const list = async () => (await call('GET', `/api/engines/tool-servers${q({})}`)).body
const status = async (folder = 'home') => {
  const r = await call('GET', `/api/engines/tool-servers/health${q({ directory: folder, recheck: '1' })}`)
  assert.equal(r.status, 200, JSON.stringify(r.body))
  return Object.fromEntries(r.body.connectors.map((s: any) => [s.handle, s])) as Record<string, any>
}
const page = async (name: string, scope: string, folder?: string) => (await call('GET', `/api/engines/tool-servers/one${q({ handle: name, reach: scope, ...(folder ? { directory: folder } : {}) })}`)).body
const config = () => JSON.parse(readFileSync(join(CLAUDE, '.claude.json'), 'utf8'))
const cli = (cwd: string, ...args: string[]) => execFileSync(bin, args, { cwd, encoding: 'utf8', env: process.env })

const stdioForm = { engine: 'claude', connectVia: 'stdio', launcher: process.execPath, arguments: [SERVER, 'one', '--token', SECRET], variables: [{ handle: 'API_TOKEN', setTo: SECRET }] }

test('add a stdio server to the user\'s scope: refused without the check, then running, its secrets never back', { skip, timeout: 120_000 }, async () => {
  const refused = await call('POST', '/api/engines/tool-servers', { ...stdioForm, reach: 'user', handle: 'tiny' })
  assert.equal(refused.status, 403)
  assert.equal(refused.body.refusal.cause, 'confirm_run')
  const r = await call('POST', '/api/engines/tool-servers', { ...stdioForm, reach: 'user', handle: 'tiny', confirmRun: true })
  assert.equal(r.status, 200, JSON.stringify(r.body))
  assert.equal(config().mcpServers.tiny.env.API_TOKEN, SECRET)
  assert.deepEqual(config().mcpServers.tiny.args.slice(1), ['one', '--token', SECRET])

  const l = await list()
  assert.ok(l.connectors.some((s: any) => s.handle === 'tiny' && s.reach === 'user' && s.connectVia === 'stdio'))
  assert.equal(l.undo.operation, 'insert')
  const p = await page('tiny', 'user')
  assert.deepEqual(p.envNames, ['API_TOKEN'])
  assert.deepEqual(p.arguments.slice(1), ['one', '--token', '•••'])

  const live = await status()
  assert.equal(live.tiny.standing, 'linked', JSON.stringify(live.tiny))
  assert.equal(live.tiny.comesFrom, 'user')
  assert.deepEqual(live.tiny.functions.map((t: any) => t.handle), ['echo', 'wipe'])
  assert.equal(live.tiny.functions[0].sideEffectFree, true)
  // It really got its env: the server notes it.
  assert.equal(marks().at(-1).token, SECRET)

  const tools = (await call('GET', `/api/engines/tool-servers/tool-list${q({ handle: 'tiny', reach: 'user' })}`)).body
  assert.equal(tools.whyNot, undefined)
  assert.equal(tools.functions[0].about, 'Says back what it is sent.')
  assert.deepEqual(tools.functions[0].inputs.map((x: any) => [x.handle, x.mandatory]), [['text', true]])
})

test('disable, enable and reconnect go through Claude Code\'s own writer, per folder', { skip, timeout: 120_000 }, async () => {
  const off = await call('POST', '/api/engines/tool-servers/switch-on-off', { engine: 'claude', handle: 'tiny', directory: 'home', isOn: false })
  assert.equal(off.status, 200, JSON.stringify(off.body))
  assert.ok(config().projects[process.env.HOME!].disabledMcpServers.includes('tiny'))
  const before = marks().length
  assert.equal((await status()).tiny.standing, 'disabled')
  assert.equal((await call('GET', `/api/engines/tool-servers/tool-list${q({ handle: 'tiny', reach: 'user' })}`)).body.whyNot, 'disabled')
  assert.equal(marks().length, before, 'an off server was started')
  assert.match(cli(process.env.HOME!, 'mcp', 'get', 'tiny'), /Disabled/i)
  const on = await call('POST', '/api/engines/tool-servers/switch-on-off', { engine: 'claude', handle: 'tiny', directory: 'home', isOn: true })
  assert.equal(on.status, 200)
  assert.ok(!config().projects[process.env.HOME!].disabledMcpServers.includes('tiny'))
  assert.equal((await status()).tiny.standing, 'linked')
  const again = await call('POST', '/api/engines/tool-servers/relink', { engine: 'claude', handle: 'tiny', directory: 'home' })
  assert.equal(again.status, 200)
  assert.equal(again.body.connector.standing, 'linked')
})

test('edit keeps what the form sent back masked or kept, and Undo puts the old entry back', { skip, timeout: 120_000 }, async () => {
  const p = await page('tiny', 'user')
  const r = await call('PUT', '/api/engines/tool-servers', { engine: 'claude', reach: 'user', handle: 'tiny', connectVia: 'stdio', launcher: p.launcher, arguments: [p.arguments[0], 'two', '--token', '•••'], variables: [{ handle: 'API_TOKEN', retain: true }, { handle: 'EXTRA', setTo: 'x' }], expected: p.digest, confirmRun: true })
  assert.equal(r.status, 200, JSON.stringify(r.body))
  const e = config().mcpServers.tiny
  assert.deepEqual(e.args.slice(1), ['two', '--token', SECRET])
  assert.deepEqual(e.env, { API_TOKEN: SECRET, EXTRA: 'x' })
  assert.equal((await status()).tiny.standing, 'linked')
  assert.equal(marks().at(-1).label, 'two')

  // An old version's hash is refused.
  const stale = await call('PUT', '/api/engines/tool-servers', { engine: 'claude', reach: 'user', handle: 'tiny', connectVia: 'stdio', launcher: 'x', expected: p.digest, confirmRun: true })
  assert.equal(stale.status, 409)
  assert.equal(stale.body.refusal.cause, 'file_changed')

  const l = await list()
  assert.equal(l.undo.operation, 'reword')
  assert.equal(l.undo.needsCheck, true)
  assert.ok(l.undo.launcher.includes('one --token •••'))
  assert.equal((await call('POST', '/api/engines/tool-servers/revert', { engine: 'claude' })).body.refusal.cause, 'confirm_run')
  assert.equal((await call('POST', '/api/engines/tool-servers/revert', { engine: 'claude', confirmRun: true })).status, 200)
  assert.deepEqual(config().mcpServers.tiny.args.slice(1), ['one', '--token', SECRET])
  assert.deepEqual(config().mcpServers.tiny.env, { API_TOKEN: SECRET })
})

test('a project\'s server: added, not started until approved, and only once the folder is trusted; turned down; choices reset', { skip, timeout: 180_000 }, async () => {
  const app = join(scratch, 'app')
  mkdirSync(app, { recursive: true })
  execFileSync('git', ['init', '-q', app])
  const known = { ...config(), projects: { ...config().projects, [app]: { hasTrustDialogAccepted: false } } }
  writeFileSync(join(CLAUDE, '.claude.json'), JSON.stringify(known))
  const folder = folderId(app)
  const added = await call('POST', '/api/engines/tool-servers', { engine: 'claude', connectVia: 'stdio', launcher: process.execPath, arguments: [SERVER, 'project'], reach: 'project', directory: folder, handle: 'shared', confirmRun: true })
  assert.equal(added.status, 200, JSON.stringify(added.body))
  assert.ok(JSON.parse(readFileSync(join(app, '.mcp.json'), 'utf8')).mcpServers.shared)
  assert.equal((await page('shared', 'project', folder)).permit, 'awaiting')
  const before = marks().filter((m) => m.label === 'project').length
  const live = await status(folder)
  assert.equal(live.shared.standing, 'queued_up')
  assert.equal(live.tiny.standing, 'linked')
  assert.equal(marks().filter((m) => m.label === 'project').length, before, 'a server nobody approved was started')
  assert.equal((await call('GET', `/api/engines/tool-servers/tool-list${q({ handle: 'shared', reach: 'project', directory: folder })}`)).body.whyNot, 'permit')

  assert.equal((await call('POST', '/api/engines/tool-servers/trust', { engine: 'claude', handle: 'shared', directory: folder, approved: true })).body.refusal.cause, 'confirm_run')
  assert.equal((await call('POST', '/api/engines/tool-servers/trust', { engine: 'claude', handle: 'shared', directory: folder, approved: true, confirmRun: true })).body.refusal.cause, 'not_trusted')
  // The owner accepted the question in a session there.
  const trusted = config()
  trusted.projects[app].hasTrustDialogAccepted = true
  writeFileSync(join(CLAUDE, '.claude.json'), JSON.stringify(trusted))
  assert.equal((await call('POST', '/api/engines/tool-servers/trust', { engine: 'claude', handle: 'shared', directory: folder, approved: true, confirmRun: true })).status, 200)
  assert.deepEqual(JSON.parse(readFileSync(join(app, '.claude', 'settings.local.json'), 'utf8')).enabledMcpjsonServers, ['shared'])
  assert.match(cli(app, 'mcp', 'get', 'shared'), /Connected/, 'Claude Code itself agrees it is approved')
  assert.equal((await page('shared', 'project', folder)).permit, 'approved')
  assert.equal((await status(folder)).shared.standing, 'linked')

  assert.equal((await call('POST', '/api/engines/tool-servers/trust', { engine: 'claude', handle: 'shared', directory: folder, approved: false })).status, 200)
  assert.match(cli(app, 'mcp', 'get', 'shared'), /Rejected/)
  assert.equal((await status(folder)).shared.standing, 'turned_down')

  assert.equal((await call('POST', '/api/engines/tool-servers/forget-trust', { engine: 'claude', directory: folder })).status, 200)
  assert.equal((await page('shared', 'project', folder)).permit, 'awaiting')
  assert.match(cli(app, 'mcp', 'get', 'shared'), /Pending approval/)
})

test('a local server, and remove with Undo', { skip, timeout: 120_000 }, async () => {
  const app = join(scratch, 'app')
  const folder = folderId(app)
  const added = await call('POST', '/api/engines/tool-servers', { engine: 'claude', connectVia: 'http', link: `https://mcp.example.invalid/m?key=${SECRET}`, headers: [{ handle: 'Authorization', setTo: `Bearer ${SECRET}` }], reach: 'local', directory: folder, handle: 'webby' })
  assert.equal(added.status, 200, JSON.stringify(added.body))
  assert.equal(config().projects[app].mcpServers.webby.headers.Authorization, `Bearer ${SECRET}`)
  const p = await page('webby', 'local', folder)
  assert.deepEqual(p.headerNames, ['Authorization'])
  assert.equal(p.link, 'https://mcp.example.invalid/m?key=•••')
  // The form sends the masked URL and a kept header back: nothing lost.
  const same = await call('PUT', '/api/engines/tool-servers', { engine: 'claude', connectVia: 'http', link: p.link, headers: [{ handle: 'Authorization', retain: true }, { handle: 'X-More', setTo: 'y' }], reach: 'local', directory: folder, handle: 'webby', expected: p.digest })
  assert.equal(same.status, 200, JSON.stringify(same.body))
  assert.equal(config().projects[app].mcpServers.webby.url, `https://mcp.example.invalid/m?key=${SECRET}`)
  assert.equal(config().projects[app].mcpServers.webby.headers.Authorization, `Bearer ${SECRET}`)

  const now = await page('webby', 'local', folder)
  assert.equal((await call('POST', '/api/engines/tool-servers/drop', { engine: 'claude', reach: 'local', directory: folder, handle: 'webby', expected: 'old' })).body.refusal.cause, 'file_changed')
  assert.equal((await call('POST', '/api/engines/tool-servers/drop', { engine: 'claude', reach: 'local', directory: folder, handle: 'webby', expected: now.digest })).status, 200)
  assert.equal(config().projects[app].mcpServers.webby, undefined)
  const l = await list()
  assert.equal(l.undo.operation, 'drop')
  assert.equal(l.undo.needsCheck, false)
  assert.equal((await call('POST', '/api/engines/tool-servers/revert', { engine: 'claude' })).status, 200)
  assert.equal(config().projects[app].mcpServers.webby.headers.Authorization, `Bearer ${SECRET}`)
  // The undo record holds an entry whole, so it's kept as a settings backup is.
  assert.equal(existsSync(backupDir()), true)
})

test('OAuth: sign in from the phone against a local authorization server, then sign out', { skip, timeout: 120_000 }, async () => {
  const srv = httpServer((req, res) => {
    let b = ''
    req.on('data', (d) => (b += d))
    req.on('end', () => {
      const base = `http://127.0.0.1:${(srv.address() as { port: number }).port}`
      const url = new URL(req.url!, base)
      const send = (o: unknown, status = 200) => {
        res.writeHead(status, { 'content-type': 'application/json' })
        res.end(JSON.stringify(o))
      }
      if (url.pathname.startsWith('/.well-known/oauth-protected-resource')) return send({ resource: `${base}/mcp`, authorization_servers: [base] })
      if (url.pathname.startsWith('/.well-known/oauth-authorization-server') || url.pathname.startsWith('/.well-known/openid-configuration')) return send({ issuer: base, authorization_endpoint: `${base}/authorize`, token_endpoint: `${base}/token`, registration_endpoint: `${base}/register`, response_types_supported: ['code'], grant_types_supported: ['authorization_code', 'refresh_token'], code_challenge_methods_supported: ['S256'], token_endpoint_auth_methods_supported: ['none'] })
      if (url.pathname === '/register') return send({ client_id: 'tiny-client', redirect_uris: JSON.parse(b).redirect_uris, token_endpoint_auth_method: 'none' }, 201)
      if (url.pathname === '/authorize') {
        res.writeHead(302, { location: `${url.searchParams.get('redirect_uri')}?code=the-code&state=${url.searchParams.get('state')}` })
        return res.end()
      }
      if (url.pathname === '/token') return send({ access_token: 'tiny-access', token_type: 'bearer', expires_in: 3600 })
      if (url.pathname === '/mcp') {
        if (req.headers.authorization !== 'Bearer tiny-access') {
          res.writeHead(401, { 'www-authenticate': `Bearer resource_metadata="${base}/.well-known/oauth-protected-resource"` })
          return res.end()
        }
        const m = b ? JSON.parse(b) : {}
        if (m.id === undefined) {
          res.writeHead(202)
          return res.end()
        }
        return send({ jsonrpc: '2.0', id: m.id, result: m.method === 'initialize' ? { protocolVersion: m.params.protocolVersion, capabilities: { tools: {} }, serverInfo: { name: 'web', version: '1' } } : { tools: [{ name: 'fetch', inputSchema: { type: 'object' } }] } })
      }
      res.writeHead(404)
      res.end()
    })
  })
  await new Promise<void>((r) => srv.listen(0, '127.0.0.1', r))
  const base = `http://127.0.0.1:${(srv.address() as { port: number }).port}`
  try {
    const added = await call('POST', '/api/engines/tool-servers', { engine: 'claude', connectVia: 'http', link: `${base}/mcp`, reach: 'user', handle: 'webauth' })
    assert.equal(added.status, 200, JSON.stringify(added.body))
    assert.equal((await status()).webauth.standing, 'needs-auth')
    assert.equal((await call('GET', `/api/engines/tool-servers/tool-list${q({ handle: 'webauth', reach: 'user' })}`)).body.whyNot, 'needs_auth')

    const start = await call('POST', '/api/engines/tool-servers/signin', { engine: 'claude', handle: 'webauth', directory: 'home' })
    assert.equal(start.status, 200, JSON.stringify(start.body))
    assert.equal(start.body.finished, false)
    assert.ok(start.body.link.startsWith(`${base}/authorize`), start.body.link)
    // The browser on the phone: it signs in, and is sent to an address it can't open. That address gets pasted.
    const page = await fetch(start.body.link, { redirect: 'manual' })
    const address = page.headers.get('location')!
    assert.match(address, /^http:\/\/(localhost|127\.0\.0\.1)/)
    assert.equal((await call('POST', '/api/engines/tool-servers/signin/complete', { engine: 'claude', signinFlow: start.body.signinFlow, ip: 'https://evil.example/?code=x' })).body.refusal.cause, 'bad_address')
    const done = await call('POST', '/api/engines/tool-servers/signin/complete', { engine: 'claude', signinFlow: start.body.signinFlow, ip: address })
    assert.equal(done.status, 200, JSON.stringify(done.body))
    assert.equal((await status()).webauth.standing, 'linked')

    assert.equal((await call('POST', '/api/engines/tool-servers/signout', { engine: 'claude', handle: 'webauth', directory: 'home' })).status, 200)
    assert.equal((await status()).webauth.standing, 'needs-auth')
  } finally {
    srv.closeAllConnections()
    srv.close()
  }
})
