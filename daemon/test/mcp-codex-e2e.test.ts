// The real Codex against a tiny real MCP server, through the phone's routes, in a throwaway CODEX_HOME. No model is
// asked anything. Skipped where a current Codex isn't installed (CI).
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { createServer as httpServer } from 'node:http'
import { homedir } from 'node:os'
import { join } from 'node:path'
import { addPhone, scratchDir, usePorts } from './helpers/e2e.ts'

const nvm = join(homedir(), '.nvm/versions/node')
const candidates = [process.env.HN_E2E_CODEX, ...(existsSync(nvm) ? readdirSync(nvm).map((v) => join(nvm, v, 'bin/codex')) : [])].filter((p): p is string => !!p && existsSync(p))
const realCodex = candidates.find((p) => {
  try {
    const v = /(\d+)\.(\d+)/.exec(execFileSync(p, ['--version'], { encoding: 'utf8' }))
    return v ? Number(v[1]) > 0 || Number(v[2]) >= 163 : false
  } catch {
    return false
  }
})
const skip = realCodex ? false : 'a current Codex isn’t installed here'

const scratch = scratchDir('hn-mcp-codex-e2e-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.CODEX_HOME = join(scratch, 'codex')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_WSL = '0'
process.env.HYPERNOVA_CODEX = realCodex ?? join(scratch, 'none')
const CODEX = process.env.CODEX_HOME
mkdirSync(process.env.HOME, { recursive: true })
mkdirSync(CODEX, { recursive: true })
mkdirSync(process.env.CLAUDE_CONFIG_DIR, { recursive: true })

const { api: API } = await usePorts()

const { openListeners: startServers } = await import('../src/http.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
settings.lanAccess = false
const TOKEN = 'mcp-codex-e2e-test-device-token-0123456789'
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

const SECRET = 'PLANTEDcodexSecret0123456789abcdefABCDEF'
const SERVER = join(scratch, 'tiny.mjs')
const MARKS = join(scratch, 'started.log')
writeFileSync(SERVER, `
import { appendFileSync } from 'node:fs'
import { createInterface } from 'node:readline'
appendFileSync(${JSON.stringify(MARKS)}, JSON.stringify({ label: process.argv[2] ?? null, token: process.env.API_TOKEN ?? null }) + '\\n')
const send = (o) => process.stdout.write(JSON.stringify(o) + '\\n')
const tools = [{ name: 'echo', description: 'Says back what it is sent.', annotations: { readOnlyHint: true }, inputSchema: { type: 'object', properties: { text: { type: 'string', description: 'What to say' } }, required: ['text'] } }]
createInterface({ input: process.stdin }).on('line', (l) => {
  const m = JSON.parse(l)
  if (m.method === 'initialize') send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params.protocolVersion, capabilities: { tools: {} }, serverInfo: { name: 'tiny', version: '1.2.3' } } })
  else if (m.method === 'tools/list') send({ jsonrpc: '2.0', id: m.id, result: { tools } })
  else if (m.id !== undefined) send({ jsonrpc: '2.0', id: m.id, result: {} })
})
`)
const toml = () => readFileSync(join(CODEX, 'config.toml'), 'utf8')
const call = async (method: string, path: string, body?: unknown) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', protocol: '2' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  const text = await r.text()
  assert.ok(!text.includes(SECRET), `a secret reached the phone from ${path}: ${text}`)
  return { status: r.status, body: JSON.parse(text) as any }
}
const q = (o: Record<string, string> = {}) => `?${new URLSearchParams({ engine: 'codex', ...o })}`
const status = async () => Object.fromEntries((await call('GET', `/api/engines/tool-servers/health${q({ recheck: '1' })}`)).body.connectors.map((s: any) => [s.handle, s])) as Record<string, any>
const page = async (name: string) => (await call('GET', `/api/engines/tool-servers/one${q({ handle: name, reach: 'user' })}`)).body

test('Codex: add, see, its tools in full, off and on, change keeping the secret, remove, Undo; the rest of config.toml stays', { skip, timeout: 180_000 }, async () => {
  writeFileSync(join(CODEX, 'config.toml'), '# my own comment\nmodel = "gpt-6"\n')
  const form = { engine: 'codex', reach: 'user', handle: 'tiny', connectVia: 'stdio', launcher: process.execPath, arguments: [SERVER, 'one', '--token', SECRET], variables: [{ handle: 'API_TOKEN', setTo: SECRET }] }
  assert.equal((await call('POST', '/api/engines/tool-servers', form)).body.refusal.cause, 'confirm_run')
  const added = await call('POST', '/api/engines/tool-servers', { ...form, confirmRun: true })
  assert.equal(added.status, 200, JSON.stringify(added.body))
  assert.ok(toml().includes('# my own comment'))
  assert.ok(toml().includes(SECRET))

  const list = (await call('GET', `/api/engines/tool-servers${q()}`)).body
  assert.deepEqual(list.scopes, ['user'])
  assert.deepEqual(list.connectors, [{ handle: 'tiny', reach: 'user', connectVia: 'stdio', gist: /[^/]+$/.exec(process.execPath)![0], isOn: true }])
  const p = await page('tiny')
  assert.equal(p.place, '~/.codex/config.toml')
  assert.deepEqual(p.envNames, ['API_TOKEN'])
  assert.deepEqual(p.arguments.slice(1), ['one', '--token', '•••'])

  const live = await status()
  assert.equal(live.tiny.standing, 'linked', JSON.stringify(live.tiny))
  assert.deepEqual(live.tiny.functions, [{ handle: 'echo', sideEffectFree: true }])
  const tools = (await call('GET', `/api/engines/tool-servers/tool-list${q({ handle: 'tiny', reach: 'user' })}`)).body
  assert.equal(tools.functions[0].about, 'Says back what it is sent.')
  assert.deepEqual(tools.functions[0].inputs.map((x: any) => x.handle), ['text'])

  assert.equal((await call('POST', '/api/engines/tool-servers/switch-on-off', { engine: 'codex', handle: 'tiny', isOn: false })).status, 200)
  assert.match(toml(), /enabled = false/)
  assert.equal((await status()).tiny.standing, 'disabled')
  assert.equal((await call('GET', `/api/engines/tool-servers/tool-list${q({ handle: 'tiny', reach: 'user' })}`)).body.whyNot, 'disabled')
  assert.equal((await call('POST', '/api/engines/tool-servers/switch-on-off', { engine: 'codex', handle: 'tiny', isOn: true })).status, 200)
  assert.equal((await call('POST', '/api/engines/tool-servers/relink', { engine: 'codex', handle: 'tiny' })).body.connector.standing, 'linked')

  const now = await page('tiny')
  const edit = await call('PUT', '/api/engines/tool-servers', { engine: 'codex', reach: 'user', handle: 'tiny', connectVia: 'stdio', launcher: now.launcher, arguments: [now.arguments[0], 'two', '--token', '•••'], variables: [{ handle: 'API_TOKEN', retain: true }], expected: now.digest, confirmRun: true })
  assert.equal(edit.status, 200, JSON.stringify(edit.body))
  assert.ok(toml().includes(SECRET) && toml().includes('"two"'))
  assert.ok(toml().includes('# my own comment'))

  const offered = (await call('GET', `/api/engines/tool-servers${q()}`)).body.undo
  assert.equal(offered.operation, 'reword')
  assert.equal(offered.needsCheck, true)
  assert.equal((await call('POST', '/api/engines/tool-servers/revert', { engine: 'codex', confirmRun: true })).status, 200)
  assert.ok(toml().includes('"one"') && !toml().includes('"two"'))

  const last = await page('tiny')
  assert.equal((await call('POST', '/api/engines/tool-servers/drop', { engine: 'codex', reach: 'user', handle: 'tiny', expected: last.digest })).status, 200)
  assert.ok(!toml().includes('mcp_servers.tiny'))
  assert.ok(toml().includes('model = "gpt-6"'))
  assert.equal((await call('POST', '/api/engines/tool-servers/revert', { engine: 'codex', confirmRun: true })).status, 200)
  assert.ok(toml().includes(SECRET))
  // Codex has neither of these.
  assert.equal((await call('POST', '/api/engines/tool-servers/trust', { engine: 'codex', handle: 'tiny', approved: true })).body.refusal.cause, 'not_for_codex')
  assert.equal((await call('POST', '/api/engines/tool-servers', { engine: 'codex', reach: 'user', handle: 'old', connectVia: 'sse', link: 'https://x.example/m' })).body.refusal.cause, 'bad_transport')
})

test('Codex: a timeout is its tool_timeout_sec, kept and taken out; sign-in settings are refused by name, with nothing written', { skip, timeout: 120_000 }, async () => {
  const web = { engine: 'codex', reach: 'user', connectVia: 'http', link: 'https://mcp.example.invalid/m' }
  for (const oauth of [{ clientId: 'cid' }, { callbackPort: 3118 }, { clientSecret: SECRET }]) {
    const r = await call('POST', '/api/engines/tool-servers', { ...web, handle: 'noauth', oauth })
    assert.equal(r.status, 400, JSON.stringify(r.body))
    assert.equal(r.body.refusal.cause, 'codex_no_oauth')
  }
  assert.ok(!existsSync(join(CODEX, 'config.toml')) || !toml().includes('noauth'), 'a refused server was written')
  assert.equal((await call('POST', '/api/engines/tool-servers', { ...web, handle: 'noauth', oauth: { clientId: null, callbackPort: null } })).status, 200, 'a form with nothing to say about sign-in is fine')
  assert.equal((await call('POST', '/api/engines/tool-servers/drop', { engine: 'codex', reach: 'user', handle: 'noauth', expected: (await page('noauth')).digest })).status, 200)

  assert.equal((await call('POST', '/api/engines/tool-servers', { ...web, handle: 'timed', waitLimit: 5 })).body.refusal.cause, 'wait_limit_wrong')
  const added = await call('POST', '/api/engines/tool-servers', { ...web, handle: 'timed', waitLimit: 2500 })
  assert.equal(added.status, 200, JSON.stringify(added.body))
  assert.match(toml(), /tool_timeout_sec = 2\.5/)
  const p = await page('timed')
  assert.equal(p.waitLimit, 2500, 'Codex’s own list reads it back')
  assert.equal(p.toolTimeout, 2.5)

  const kept = await call('PUT', '/api/engines/tool-servers', { ...web, handle: 'timed', expected: p.digest })
  assert.equal(kept.status, 200, JSON.stringify(kept.body))
  assert.equal((await page('timed')).waitLimit, 2500, 'a form that doesn’t speak of it keeps it')
  const changed = await call('PUT', '/api/engines/tool-servers', { ...web, handle: 'timed', expected: (await page('timed')).digest, waitLimit: 60_000 })
  assert.equal(changed.status, 200, JSON.stringify(changed.body))
  assert.equal((await page('timed')).toolTimeout, 60)
  const off = await call('PUT', '/api/engines/tool-servers', { ...web, handle: 'timed', expected: (await page('timed')).digest, waitLimit: null })
  assert.equal(off.status, 200, JSON.stringify(off.body))
  assert.equal((await page('timed')).waitLimit, undefined)
  assert.ok(!toml().includes('tool_timeout_sec'))
  assert.equal((await call('POST', '/api/engines/tool-servers/drop', { engine: 'codex', reach: 'user', handle: 'timed', expected: (await page('timed')).digest })).status, 200)
})

test('Codex: what its own list doesn’t show stays through an edit, a remove and Undo, and never leaves: an oauth table from codex mcp add, a tool’s approval mode', { skip, timeout: 180_000 }, async () => {
  const env = { ...process.env }
  execFileSync(realCodex!, ['mcp', 'add', 'signed', '--url', 'https://mcp.example.invalid/m', '--oauth-client-id', 'keep-this-client', '--oauth-client-secret', SECRET], { env, stdio: 'ignore' })
  writeFileSync(join(CODEX, 'config.toml'), `${toml()}\n[mcp_servers.signed.tools.search]\napproval_mode = "approve"\n`)
  const kept = () => {
    assert.ok(toml().includes('[mcp_servers.signed.oauth]'), `the oauth table is gone:\n${toml().replaceAll(SECRET, '•')}`)
    assert.ok(toml().includes('client_id = "keep-this-client"') && toml().includes(`client_secret = "${SECRET}"`))
    assert.ok(toml().includes('approval_mode = "approve"'), 'a tool’s approval mode is gone')
  }
  kept()
  const web = { engine: 'codex', reach: 'user', handle: 'signed', connectVia: 'http' }

  const edit = await call('PUT', '/api/engines/tool-servers', { ...web, link: 'https://mcp.example.invalid/two', expected: (await page('signed')).digest })
  assert.equal(edit.status, 200, JSON.stringify(edit.body))
  assert.ok(toml().includes('/two'))
  kept()
  const again = await call('PUT', '/api/engines/tool-servers', { ...web, link: 'https://mcp.example.invalid/three', waitLimit: 2500, expected: (await page('signed')).digest })
  assert.equal(again.status, 200, JSON.stringify(again.body))
  kept()
  // Undo of an edit puts back what its list can't see too.
  assert.equal((await call('POST', '/api/engines/tool-servers/revert', { engine: 'codex' })).status, 200)
  assert.ok(toml().includes('/two') && !toml().includes('/three'))
  kept()

  const removed = await call('POST', '/api/engines/tool-servers/drop', { engine: 'codex', reach: 'user', handle: 'signed', expected: (await page('signed')).digest })
  assert.equal(removed.status, 200, JSON.stringify(removed.body))
  assert.ok(!toml().includes('mcp_servers.signed'))
  assert.equal((await call('POST', '/api/engines/tool-servers/revert', { engine: 'codex' })).status, 200)
  kept()

  // Codex itself still reads the file it left.
  assert.equal(JSON.parse(execFileSync(realCodex!, ['mcp', 'list', '--json'], { env, encoding: 'utf8' })).find((s: any) => s.name === 'signed').transport.url, 'https://mcp.example.invalid/two')

  // A stdio server has no use for a sign-in: the secret doesn't stay behind. The tool's mode does.
  const stdio = await call('PUT', '/api/engines/tool-servers', { ...web, connectVia: 'stdio', launcher: process.execPath, arguments: [SERVER, 'x'], variables: [], confirmRun: true, expected: (await page('signed')).digest })
  assert.equal(stdio.status, 200, JSON.stringify(stdio.body))
  assert.ok(!toml().includes('[mcp_servers.signed.oauth]') && !toml().includes('client_secret'))
  assert.ok(toml().includes('approval_mode = "approve"'))
  assert.equal((await call('POST', '/api/engines/tool-servers/drop', { engine: 'codex', reach: 'user', handle: 'signed', expected: (await page('signed')).digest })).status, 200)
})

test('Codex: an HTTP server with headers and a bearer variable, and OAuth from the phone against a local authorization server', { skip, timeout: 120_000 }, async () => {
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
      if (url.pathname.startsWith('/.well-known/')) return send({ issuer: base, authorization_endpoint: `${base}/authorize`, token_endpoint: `${base}/token`, registration_endpoint: `${base}/register`, response_types_supported: ['code'], grant_types_supported: ['authorization_code', 'refresh_token'], code_challenge_methods_supported: ['S256'], token_endpoint_auth_methods_supported: ['none'] })
      if (url.pathname === '/register') return send({ client_id: 'tiny-client', redirect_uris: JSON.parse(b).redirect_uris, token_endpoint_auth_method: 'none' }, 201)
      if (url.pathname === '/authorize') {
        res.writeHead(302, { location: `${url.searchParams.get('redirect_uri')}?code=the-code&state=${url.searchParams.get('state')}` })
        return res.end()
      }
      if (url.pathname === '/token') return send({ access_token: 'tiny-access', token_type: 'bearer', expires_in: 3600, refresh_token: 'r' })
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
    const headed = await call('POST', '/api/engines/tool-servers', { engine: 'codex', reach: 'user', handle: 'headed', connectVia: 'http', link: `https://mcp.example.invalid/m?key=${SECRET}`, headers: [{ handle: 'X-Key', setTo: SECRET }], bearerEnv: 'MY_TOKEN' })
    assert.equal(headed.status, 200, JSON.stringify(headed.body))
    const hp = await page('headed')
    assert.deepEqual(hp.headerNames, ['X-Key'])
    assert.equal(hp.bearerEnv, 'MY_TOKEN')
    assert.equal(hp.link, 'https://mcp.example.invalid/m?key=•••')
    assert.equal((await call('POST', '/api/engines/tool-servers', { engine: 'codex', reach: 'user', handle: 'bad', connectVia: 'http', link: 'https://x.example', bearerEnv: 'not a name' })).body.refusal.cause, 'bad_bearer')
    assert.equal((await call('POST', '/api/engines/tool-servers/drop', { engine: 'codex', reach: 'user', handle: 'headed', expected: hp.digest })).status, 200)

    assert.equal((await call('POST', '/api/engines/tool-servers', { engine: 'codex', reach: 'user', handle: 'webauth', connectVia: 'http', link: `${base}/mcp` })).status, 200)
    assert.equal((await status()).webauth.standing, 'needs-auth')
    const start = await call('POST', '/api/engines/tool-servers/signin', { engine: 'codex', handle: 'webauth' })
    assert.equal(start.status, 200, JSON.stringify(start.body))
    assert.ok(start.body.link.startsWith(`${base}/authorize`), start.body.link)
    const address = (await fetch(start.body.link, { redirect: 'manual' })).headers.get('location')!
    const done = await call('POST', '/api/engines/tool-servers/signin/complete', { engine: 'codex', signinFlow: start.body.signinFlow, ip: address })
    assert.equal(done.status, 200, JSON.stringify(done.body))
    const live = await status()
    assert.equal(live.webauth.standing, 'linked', JSON.stringify(live.webauth))
    assert.equal((await page('webauth')).authStatus, 'o_auth')
    assert.equal((await call('POST', '/api/engines/tool-servers/signout', { engine: 'codex', handle: 'webauth' })).status, 200)
    assert.equal((await status()).webauth.standing, 'needs-auth')
  } finally {
    srv.closeAllConnections()
    srv.close()
  }
})
