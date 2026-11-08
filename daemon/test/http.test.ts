// Modified by Leonardo Merza, 2026. See NOTICE.
// The daemon's two HTTP servers, on free ports with scratch state: no CORS on the phone API, and the
// testing checklist's key.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, mkdirSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { createServer as createHttpServer, request } from 'node:http'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hypernova-test-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
mkdirSync(process.env.HOME, { recursive: true })
// The snapshot names Claude Code's version: a stand-in answers, not the owner's claude.
const fakeClaude = join(scratch, 'claude-bin')
writeFileSync(fakeClaude, '#!/bin/sh\necho "9.9.9 (Claude Code)"\n')
chmodSync(fakeClaude, 0o755)
process.env.CLAUDE_BIN = fakeClaude

const freePort = () =>
  new Promise<number>((resolve) => {
    const s = createServer()
    s.listen(0, '127.0.0.1', () => {
      const port = (s.address() as { port: number }).port
      s.close(() => resolve(port))
    })
  })
const API = await freePort()
const LOCAL = await freePort()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(LOCAL)
// The LAN listener (lan.ts) takes a free port: test files run side by side.
process.env.HYPERNOVA_LAN_PORT = '0'

const { startServers } = await import('../src/http.ts')
const { addDevice, adminToken } = await import('../src/store.ts')
const TOKEN = 'test-device-token-0123456789abcdef'
addDevice({ id: 'device', name: 'Pixel', model: 'Pixel 9', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 50; i++) {
    try {
      if ((await send(API, 'GET', '/v1/health')).status === 200 && (await send(LOCAL, 'GET', '/v1/health')).status === 200) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

type Reply = { status: number; headers: import('node:http').IncomingHttpHeaders; body: string }
/** One request with exactly these headers (Host and Origin included, which fetch would set itself). */
function send(port: number, method: string, path: string, headers: Record<string, string> = {}, body?: string): Promise<Reply> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port, method, path, headers: { host: `127.0.0.1:${port}`, ...headers } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, headers: res.headers, body: data }))
    })
    req.on('error', reject)
    req.end(body)
  })
}

const ORIGIN = { origin: 'https://plugin.example' }

test('no web page may read the phone API: no CORS headers, no preflight answered', async () => {
  const pre = await send(API, 'OPTIONS', '/v1/sessions/abc/prompt', { ...ORIGIN, 'access-control-request-method': 'POST', 'access-control-request-headers': 'authorization,content-type' })
  assert.notEqual(pre.status, 204)
  assert.equal(pre.headers['access-control-allow-origin'], undefined)
  assert.equal(pre.headers['access-control-allow-methods'], undefined)
  const pna = await send(API, 'OPTIONS', '/v1/snapshot', { ...ORIGIN, 'access-control-request-method': 'GET', 'access-control-request-private-network': 'true' })
  assert.equal(pna.headers['access-control-allow-private-network'], undefined)
  const ok = await send(API, 'GET', '/v1/snapshot', { ...ORIGIN, authorization: `Bearer ${TOKEN}` })
  assert.equal(ok.status, 200)
  assert.equal(ok.headers['access-control-allow-origin'], undefined)
  assert.equal(JSON.parse(ok.body).mac.claudeVersion, '9.9.9')
  const no = await send(API, 'GET', '/v1/snapshot', ORIGIN)
  assert.equal(no.status, 401)
  assert.equal(no.headers['access-control-allow-origin'], undefined)
})

test('/v1/ws takes the token in its query (a browser cannot set headers on a WebSocket)', async () => {
  const first = await new Promise<string>((resolve, reject) => {
    const ws = new WebSocket(`ws://127.0.0.1:${API}/v1/ws?token=${TOKEN}`)
    ws.onmessage = (m) => {
      resolve(JSON.parse(String(m.data)).t)
      ws.close()
    }
    ws.onerror = () => reject(new Error('refused'))
  })
  assert.equal(first, 'snapshot')
  const refused = await new Promise<boolean>((resolve) => {
    const ws = new WebSocket(`ws://127.0.0.1:${API}/v1/ws?token=wrong`)
    ws.onopen = () => resolve(false)
    ws.onerror = () => resolve(true)
  })
  assert.equal(refused, true)
})

test("the checklist needs its key; a bare link is sent on to the page with it", async () => {
  const shots = join(process.env.HYPERNOVA_SUPPORT!, 'qa', 'shots')
  // Someone opens http://127.0.0.1:47322/qa in the browser (Sec-Fetch-Site "none").
  const bare = await send(LOCAL, 'GET', '/qa', { 'sec-fetch-site': 'none', 'sec-fetch-mode': 'navigate' })
  assert.equal(bare.status, 302)
  const key = /^\/qa\?k=(\w+)$/.exec(bare.headers.location ?? '')?.[1]
  assert.ok(key, String(bare.headers.location))
  assert.equal((await send(LOCAL, 'GET', '/qa')).status, 302) // a browser that sends no Sec-Fetch-Site
  assert.equal((await send(LOCAL, 'GET', `/qa?k=${key}`)).status, 200)
  // Another site sending the browser there gets nothing, nor does a rebound domain, even one
  // that claims to come through a proxy.
  assert.equal((await send(LOCAL, 'GET', '/qa', { 'sec-fetch-site': 'cross-site' })).status, 401)
  assert.equal((await send(LOCAL, 'GET', '/qa', { host: `evil.example:${LOCAL}`, 'sec-fetch-site': 'none' })).status, 403)
  assert.equal((await send(LOCAL, 'GET', '/qa', { host: `evil.example:${LOCAL}`, 'x-forwarded-for': '1.2.3.4' })).status, 403)
  // Without the key nothing is read or changed: a sandboxed page's form post (Origin "null") included.
  assert.equal((await send(LOCAL, 'GET', '/qa/state')).status, 401)
  assert.equal((await send(LOCAL, 'POST', '/qa/shot?target=x', { origin: 'null', 'content-type': 'text/plain' }, 'not a picture')).status, 401)
  assert.equal((await send(LOCAL, 'POST', '/qa/save', { 'content-type': 'application/json' }, '{"item":"a","status":"pass"}')).status, 401)
  assert.deepEqual(readdirSync(shots), [])
  // With it (the page passes it on to its own requests), or the admin token, it works.
  assert.equal((await send(LOCAL, 'POST', `/qa/save?k=${key}`, { 'content-type': 'application/json' }, '{"item":"a","status":"pass"}')).status, 200)
  const state = await send(LOCAL, 'GET', '/qa/state', { authorization: `Bearer ${adminToken}` })
  assert.equal(JSON.parse(state.body).results.items.a.status, 'pass')
  // The phone port never hands the key out; the phone asks for the signed URL.
  assert.equal((await send(API, 'GET', '/qa', { 'sec-fetch-site': 'none' })).status, 401)
  const signed = JSON.parse((await send(API, 'GET', '/v1/qa', { authorization: `Bearer ${TOKEN}` })).body).url as string
  const path = new URL(signed).pathname + new URL(signed).search
  assert.equal((await send(API, 'GET', path, { 'x-forwarded-for': '100.64.0.2' })).status, 200)
  assert.equal((await send(API, 'GET', `/qa/state?k=${key}`, { 'x-forwarded-for': '100.64.0.2' })).status, 200)
})

test("a session's agents, and one agent's own transcript, only by an agent's id and only with the token", async () => {
  const { upsertSession } = await import('../src/hub.ts')
  const id = 'ffffffff-0000-4000-8000-000000000001'
  const agent = 'a0123456789abcdef'
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', '-tmp-routes')
  const sub = join(dir, id, 'subagents')
  mkdirSync(sub, { recursive: true })
  writeFileSync(join(dir, `${id}.jsonl`), '')
  writeFileSync(join(sub, `agent-${agent}.meta.json`), JSON.stringify({ agentType: 'Explore', description: 'Read the routes', toolUseId: 'toolu_1' }))
  writeFileSync(join(sub, `agent-${agent}.jsonl`), JSON.stringify({ type: 'user', isSidechain: true, agentId: agent, uuid: 'p1', parentUuid: null, timestamp: new Date().toISOString(), message: { role: 'user', content: 'Read the routes.' } }) + '\n')
  upsertSession(id, { cwd: '/tmp/routes', transcriptPath: join(dir, `${id}.jsonl`), origin: 'terminal', state: 'working' })
  const auth = { authorization: `Bearer ${TOKEN}` }
  const list = await send(API, 'GET', `/v1/sessions/${id}/agents`, auth)
  assert.equal(list.status, 200)
  const body = JSON.parse(list.body)
  assert.deepEqual(body.agents.map((a: any) => [a.id, a.label, a.type, a.status]), [[agent, 'Read the routes', 'Explore', 'running']])
  assert.deepEqual(body.workflows, [])
  const events = await send(API, 'GET', `/v1/sessions/${id}/agents/${agent}/events?limit=50`, auth)
  assert.equal(events.status, 200)
  assert.deepEqual(JSON.parse(events.body).events.map((e: any) => [e.kind, e.text]), [['user', 'Read the routes.']])
  // Anything but an agent's own id never reaches the disk.
  assert.equal((await send(API, 'GET', `/v1/sessions/${id}/agents/..%2F..%2Fsecret/events`, auth)).status, 400)
  assert.equal(JSON.parse((await send(API, 'GET', `/v1/sessions/${id}/agents/a9999999999999999/events`, auth)).body).error.code, 'no_agent')
  assert.equal((await send(API, 'GET', '/v1/sessions/nope/agents', auth)).status, 404)
  assert.equal((await send(API, 'GET', `/v1/sessions/${id}/agents`)).status, 401)
})

test("a session's Blocked tab: the list, Dismiss, and Allow & retry through the prompt route (its errors keep the row)", async () => {
  const { upsertSession } = await import('../src/hub.ts')
  const { noteBlocked } = await import('../src/blocked.ts')
  const { addLink } = await import('../src/switch-links.ts')
  const id = 'ffffffff-0000-4000-8000-0000000000b1'
  upsertSession(id, { cwd: '/tmp/routes', origin: 'terminal', state: 'idle' })
  noteBlocked(id, { tool: 'Bash', input: { command: 'git push origin main' }, reason: 'auto_mode', why: 'Pushes to the default branch', toolUseId: 'toolu_http1' })
  noteBlocked(id, { tool: 'WebFetch', input: { url: 'https://example.com' }, reason: 'away', toolUseId: 'toolu_http2' })
  const auth = { authorization: `Bearer ${TOKEN}` }
  const snap = JSON.parse((await send(API, 'GET', '/v1/snapshot', auth)).body)
  assert.equal(snap.sessions.find((x: any) => x.id === id)?.blockedCalls, 2)
  const list = JSON.parse((await send(API, 'GET', `/v1/sessions/${id}/blocked`, auth)).body).blocked
  assert.deepEqual(list.map((b: any) => [b.tool, b.target, b.reason].join(' ')).sort(), ['Bash git push origin main auto_mode', 'WebFetch https://example.com away'])
  const bash = list.find((b: any) => b.tool === 'Bash')
  // The conversation went on elsewhere: the prompt route's 409, and the row stays.
  addLink(id, 'ffffffff-0000-4000-8000-0000000000b2')
  const r = await send(API, 'POST', `/v1/sessions/${id}/blocked/${bash.id}/retry`, auth)
  assert.equal(r.status, 409)
  assert.equal(JSON.parse(r.body).error.code, 'switched')
  const del = await send(API, 'DELETE', `/v1/sessions/${id}/blocked/${bash.id}`, auth)
  assert.equal(del.status, 200)
  assert.deepEqual(JSON.parse(del.body).blocked.map((b: any) => b.tool), ['WebFetch'])
  assert.equal(JSON.parse((await send(API, 'DELETE', `/v1/sessions/${id}/blocked/${bash.id}`, auth)).body).error.code, 'no_blocked')
  assert.equal(JSON.parse((await send(API, 'POST', `/v1/sessions/${id}/blocked/${bash.id}/retry`, auth)).body).error.code, 'no_blocked')
  assert.equal((await send(API, 'GET', '/v1/sessions/nope/blocked', auth)).status, 404)
  assert.equal((await send(API, 'GET', `/v1/sessions/${id}/blocked`)).status, 401)
})

test('the account is in the snapshot and /local/status; a check runs on demand; signing in only when needed', async () => {
  const auth = { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }
  const snap = JSON.parse((await send(API, 'GET', '/v1/snapshot', auth)).body)
  assert.deepEqual([snap.account.state, snap.account.providerId, snap.account.login], ['ok', 'anthropic', null])
  // The Mac's battery: none read yet in a test (Snapshot.mac.battery is null on a Mac without one).
  assert.equal(snap.mac.battery, null)
  assert.ok(snap.providers.every((p: any) => p.status === null))
  const status = JSON.parse((await send(LOCAL, 'GET', '/local/status', { authorization: `Bearer ${adminToken}` })).body)
  assert.equal(status.account.state, 'ok')
  const check = await send(API, 'POST', '/v1/account/check', auth, '{}')
  assert.equal(check.status, 200)
  assert.equal(typeof JSON.parse(check.body).account.checkedAt, 'number')
  const err = async (method: string, path: string, body?: string) => {
    const r = await send(API, method, path, auth, body)
    return [r.status, JSON.parse(r.body).error?.code ?? JSON.parse(r.body).ok]
  }
  assert.deepEqual(await err('POST', '/v1/account/login', '{"where":"phone"}'), [409, 'not_needed'])
  assert.deepEqual(await err('POST', '/v1/account/login', '{"where":"tv"}'), [400, 'bad_where'])
  assert.deepEqual(await err('POST', '/v1/account/login', '{"method":"magic"}'), [400, 'bad_method'])
  assert.deepEqual(await err('POST', '/v1/account/login/code', '{"code":"a#b"}'), [409, 'no_login'])
  assert.deepEqual(await err('DELETE', '/v1/account/login'), [200, true])
  assert.equal((await send(API, 'POST', '/v1/account/check', {}, '{}')).status, 401)
})

test('a session continues on another provider: the checks, and an SDK session taking it with its next prompt', async () => {
  const { getManaged, saveManaged, saveProvider } = await import('../src/store.ts')
  const { getSession, upsertSession } = await import('../src/hub.ts')
  const p = saveProvider({ name: 'OpenRouter', kind: 'openrouter', apiKey: 'test-only-not-a-key' })
  saveManaged({ id: 'sdk-1', cwd: scratch, providerId: 'anthropic', model: 'opus', permissionMode: 'default', createdAt: Date.now(), engine: 'sdk' })
  upsertSession('sdk-1', { cwd: scratch, origin: 'hypernova', state: 'idle', providerId: 'anthropic', model: 'opus', blocked: { kind: 'limit', text: "You've hit your session limit", resetsAt: Date.now() + 3600_000, autoResumeAt: null } })
  const auth = { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }
  const to = async (id: string, providerId: string) => {
    const r = await send(API, 'POST', `/v1/sessions/${id}/provider`, auth, JSON.stringify({ providerId }))
    return { status: r.status, body: JSON.parse(r.body) }
  }
  assert.equal((await to('nope', p.id)).body.error.code, 'no_session')
  assert.deepEqual([(await to('sdk-1', 'nope')).status, (await to('sdk-1', 'nope')).body.error.code], [404, 'no_provider'])
  assert.deepEqual([(await to('sdk-1', 'anthropic')).status, (await to('sdk-1', 'anthropic')).body.error.code], [409, 'same_provider'])
  upsertSession('sdk-1', { state: 'working' })
  assert.equal((await to('sdk-1', p.id)).body.error.code, 'busy')
  upsertSession('sdk-1', { state: 'idle' })
  // A move still under way (the old claude closing, or the new one just started): one at a time.
  const { clearRestarting, markRestarting } = await import('../src/hub.ts')
  markRestarting('sdk-1', null, 60_000)
  assert.deepEqual([(await to('sdk-1', p.id)).status, (await to('sdk-1', p.id)).body.error.code], [409, 'busy'])
  clearRestarting('sdk-1')
  const ok = await to('sdk-1', p.id)
  assert.equal(ok.status, 200)
  assert.deepEqual([ok.body.forked, ok.body.session.id, ok.body.session.providerId, ok.body.session.model, ok.body.session.blocked], [false, 'sdk-1', p.id, null, null])
  assert.deepEqual([getManaged('sdk-1')?.providerId, getManaged('sdk-1')?.model], [p.id, null])
  assert.equal(getSession('sdk-1')?.providerId, p.id)
})

test("a session a limit stopped moves on to another provider even with Claude Code's limit dialog open", async () => {
  const { saveManaged, saveProvider } = await import('../src/store.ts')
  const { upsertSession } = await import('../src/hub.ts')
  const p = saveProvider({ name: 'Gateway', kind: 'custom', baseUrl: 'https://gateway.example', apiKey: 'test-only-not-a-key' })
  const blocked = { kind: 'limit' as const, text: "You've hit your session limit · resets 2am", resetsAt: Date.now() + 3600_000, autoResumeAt: null }
  for (const id of ['sdk-dialog', 'sdk-asks']) saveManaged({ id, cwd: scratch, providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'sdk' })
  // Waiting on the limit's own menu: free to move.
  upsertSession('sdk-dialog', { cwd: scratch, origin: 'hypernova', state: 'needs_you', providerId: 'anthropic', blocked })
  // Waiting on the owner with nothing stopping it: still busy.
  upsertSession('sdk-asks', { cwd: scratch, origin: 'hypernova', state: 'needs_you', providerId: 'anthropic', blocked: null })
  const auth = { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }
  const to = async (id: string) => {
    const r = await send(API, 'POST', `/v1/sessions/${id}/provider`, auth, JSON.stringify({ providerId: p.id }))
    return { status: r.status, body: JSON.parse(r.body) }
  }
  const moved = await to('sdk-dialog')
  assert.deepEqual([moved.status, moved.body.session?.providerId, moved.body.session?.blocked], [200, p.id, null])
  const busy = await to('sdk-asks')
  assert.deepEqual([busy.status, busy.body.error?.code], [409, 'busy'])
})

test('providers: addresses cleaned, plain http refused off this network, edits checked like adds, a key never follows a host, and Check without saving', async () => {
  // A stand-in OpenRouter (/api/v1/key) and gateway (/gw/v1/models): "good" works, anything else is refused.
  const fake = createHttpServer((req, res) => {
    const auth = String(req.headers['x-api-key'] ?? req.headers.authorization ?? '').replace(/^Bearer /, '')
    const send = (status: number, body: unknown) => {
      res.writeHead(status, { 'content-type': 'application/json' })
      res.end(JSON.stringify(body))
    }
    if (req.url === '/api/v1/key') return auth === 'good' ? send(200, { data: { limit_remaining: 4.2, usage_daily: 0 } }) : send(401, {})
    if (req.url === '/gw/v1/models') return auth === 'good' ? send(200, { data: [{ id: 'local/coder' }] }) : send(401, {})
    send(404, {})
  })
  await new Promise<void>((r) => fake.listen(0, '127.0.0.1', r))
  const port = (fake.address() as { port: number }).port
  const auth = { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }
  const call = async (method: string, path: string, body?: unknown) => {
    const r = await send(API, method, path, auth, body === undefined ? undefined : JSON.stringify(body))
    return { status: r.status, body: JSON.parse(r.body) }
  }
  try {
    // OpenRouter's documented address: no /v1/v1, and the key read at once.
    const or = await call('POST', '/v1/providers', { name: 'Router', kind: 'openrouter', baseUrl: `http://127.0.0.1:${port}/api/v1/`, apiKey: ' good\n' })
    assert.equal(or.status, 200)
    assert.deepEqual([or.body.provider.baseUrl, or.body.provider.hasKey, or.body.check.state, or.body.check.text, or.body.keyDropped], [`http://127.0.0.1:${port}/api`, true, 'ok', 'Key works. $4.20 left.', false])
    // Plain http to a public host carries the key unencrypted: refused.
    assert.deepEqual([(await call('POST', '/v1/providers', { name: 'Open', kind: 'custom', baseUrl: 'http://203.0.113.5/v1', apiKey: 'k' })).status, (await call('POST', '/v1/providers', { name: 'Open', kind: 'custom', baseUrl: 'http://203.0.113.5/v1', apiKey: 'k' })).body.error.code], [400, 'insecure_url'])
    assert.equal((await call('POST', '/v1/providers', { name: 'Bad key', kind: 'custom', baseUrl: `http://127.0.0.1:${port}/gw`, apiKey: 'a\nb' })).body.error.code, 'bad_key_format')
    // A custom provider is checked on save: refused key, and the provider says so.
    const gw = await call('POST', '/v1/providers', { name: 'Gateway', kind: 'custom', baseUrl: `http://127.0.0.1:${port}/gw/v1/messages`, apiKey: 'wrong' })
    assert.deepEqual([gw.body.provider.baseUrl, gw.body.check.state, gw.body.provider.status?.state], [`http://127.0.0.1:${port}/gw`, 'bad_key', 'bad_key'])
    // Fixed: works, its models listed; the refusal is over.
    const fixed = await call('PUT', `/v1/providers/${gw.body.provider.id}`, { name: 'Gateway', kind: 'custom', apiKey: 'good' })
    assert.deepEqual([fixed.body.check.state, fixed.body.check.models, fixed.body.provider.status], ['ok', ['local/coder'], null])
    // A rename alone checks nothing.
    assert.equal((await call('PUT', `/v1/providers/${gw.body.provider.id}`, { name: 'Gateway two', kind: 'custom' })).body.check, null)
    // Another host without a new key: the key stays behind, and the answer says so.
    const moved = await call('PUT', `/v1/providers/${gw.body.provider.id}`, { name: 'Gateway two', kind: 'custom', baseUrl: `http://localhost:${port}/gw` })
    assert.deepEqual([moved.body.keyDropped, moved.body.provider.hasKey], [true, false])
    // Unknown ids are 404 for every verb.
    assert.deepEqual([(await call('PUT', '/v1/providers/nope', { name: 'X', kind: 'custom', baseUrl: 'https://x.example' })).status, (await call('DELETE', '/v1/providers/nope')).status], [404, 404])
    // Check without saving: a new key, the saved one at its own host, a wrong address, nothing there.
    const check = async (b: unknown) => (await call('POST', '/v1/providers/check', b)).body
    assert.deepEqual([(await check({ kind: 'custom', baseUrl: `http://127.0.0.1:${port}/gw/v1`, apiKey: 'good' })).check.state], ['ok'])
    assert.equal((await check({ id: or.body.provider.id })).check.state, 'ok')
    assert.equal((await check({ id: or.body.provider.id, baseUrl: `http://localhost:${port}/api` })).check.state, 'bad_key')
    assert.equal((await check({ kind: 'custom', baseUrl: `http://127.0.0.1:${port}/elsewhere`, apiKey: 'good' })).check.state, 'not_found')
    assert.equal((await check({ kind: 'custom', baseUrl: 'http://203.0.113.5', apiKey: 'good' })).error.code, 'insecure_url')
    // Deleted: a new session on it is 404, not a session on the subscription.
    const { settings } = await import('../src/store.ts')
    const project = join(settings.projectsRoot, 'demo-providers')
    mkdirSync(project, { recursive: true })
    assert.deepEqual((await call('DELETE', `/v1/providers/${or.body.provider.id}`)).body, { ok: true })
    const started = await call('POST', '/v1/sessions', { projectPath: project, prompt: '[Hypernova test] hello', providerId: or.body.provider.id })
    assert.deepEqual([started.status, started.body.error?.code], [404, 'no_provider'])
    await call('DELETE', `/v1/providers/${gw.body.provider.id}`)
  } finally {
    fake.close()
  }
})
