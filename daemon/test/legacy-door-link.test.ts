// The legacy door through the real listeners (legacy-door.ts, http/server.ts): every old route an app of
// protocol 1 knows is answered as the door says, and nothing of the new protocol leaks to it.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { join } from 'node:path'
import { addPhone, scratchDir, usePorts } from './helpers/e2e.ts'

const scratch = scratchDir('hn-door-', false)
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_NO_DEV_APK = '1'
mkdirSync(process.env.HOME, { recursive: true })
process.env.CLAUDE_BIN = join(scratch, 'no-claude')
const apkDir = join(process.env.HYPERNOVA_SUPPORT, 'android')
mkdirSync(apkDir, { recursive: true })
writeFileSync(join(apkDir, 'hypernova.apk'), 'not really an apk')
writeFileSync(join(apkDir, 'hypernova.json'), JSON.stringify({ versionCode: 4300, versionName: '0.43.0' }))

const { api: API, local: LOCAL } = await usePorts()
const store = await import('../src/store.ts')
const { openListeners: startServers, wsTiming } = await import('../src/http.ts')
const TOKEN = 'door-test-device-token-0123456789abcdef'
addPhone(store.storePhone, TOKEN, { name: 'Old phone', model: 'Pixel' })

type Got = { status: number; text: string; json: any }
function call(port: number, method: string, path: string, token: string | null = TOKEN, body?: unknown): Promise<Got> {
  return new Promise((resolve, reject) => {
    const sent = body === undefined ? undefined : JSON.stringify(body)
    const headers: Record<string, string | number> = { host: `127.0.0.1:${port}` }
    if (token) headers.authorization = `Bearer ${token}`
    if (sent !== undefined) Object.assign(headers, { 'content-type': 'application/json', 'content-length': Buffer.byteLength(sent) })
    const req = request({ host: '127.0.0.1', port, method, path, headers }, (res) => {
      let text = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (text += c))
      res.on('end', () => {
        let json: any = null
        try { json = JSON.parse(text) } catch {}
        resolve({ status: res.statusCode ?? 0, text, json })
      })
    })
    req.on('error', reject)
    req.end(sent)
  })
}

let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 100; i++) {
    try {
      if ((await call(API, 'GET', '/v1/health', null)).status === 200) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

/** Every old route of the apps (the wire plan's route rows, path parameters as x), and one that never was. */
const OLD_ROUTES: [string, string][] = [
  ['POST', '/v1/account/check'], ['DELETE', '/v1/account/login'], ['POST', '/v1/account/login'],
  ['POST', '/v1/account/login/code'], ['GET', '/v1/agents/env'], ['POST', '/v1/agents/env'],
  ['POST', '/v1/agents/env/remove'], ['POST', '/v1/agents/env/undo'], ['GET', '/v1/agents/mcp'],
  ['POST', '/v1/agents/mcp/approval'], ['POST', '/v1/agents/mcp/login'], ['POST', '/v1/agents/mcp/login/cancel'],
  ['POST', '/v1/agents/mcp/login/finish'], ['POST', '/v1/agents/mcp/logout'], ['POST', '/v1/agents/mcp/reconnect'],
  ['POST', '/v1/agents/mcp/reset-choices'], ['GET', '/v1/agents/mcp/server'], ['POST', '/v1/agents/mcp/servers'],
  ['PUT', '/v1/agents/mcp/servers'], ['POST', '/v1/agents/mcp/servers/remove'], ['GET', '/v1/agents/mcp/status'],
  ['POST', '/v1/agents/mcp/toggle'], ['GET', '/v1/agents/mcp/tools'], ['POST', '/v1/agents/mcp/undo'],
  ['GET', '/v1/agents/plugins'], ['GET', '/v1/agents/plugins/available'], ['POST', '/v1/agents/plugins/configure'],
  ['GET', '/v1/agents/plugins/detail'], ['POST', '/v1/agents/plugins/install'],
  ['POST', '/v1/agents/plugins/marketplaces/add'], ['POST', '/v1/agents/plugins/marketplaces/remove'],
  ['POST', '/v1/agents/plugins/marketplaces/update'], ['POST', '/v1/agents/plugins/prune'],
  ['POST', '/v1/agents/plugins/toggle'], ['POST', '/v1/agents/plugins/uninstall'],
  ['POST', '/v1/agents/plugins/update'], ['GET', '/v1/agents/raw'], ['POST', '/v1/agents/raw'],
  ['POST', '/v1/agents/raw/undo'], ['GET', '/v1/agents/rules'], ['GET', '/v1/agents/settings'],
  ['PUT', '/v1/agents/settings'], ['GET', '/v1/agents/settings/form'], ['PUT', '/v1/agents/settings/form'],
  ['POST', '/v1/agents/settings/form/undo'], ['POST', '/v1/agents/settings/undo'], ['GET', '/v1/agents/skills'],
  ['POST', '/v1/agents/skills'], ['GET', '/v1/agents/status'], ['POST', '/v1/agents/status/read'],
  ['GET', '/v1/agents/version'], ['POST', '/v1/agents/version/check'], ['POST', '/v1/agents/version/update'],
  ['POST', '/v1/approvals/x'], ['POST', '/v1/attachments'], ['POST', '/v1/claude'], ['POST', '/v1/client-logs'],
  ['GET', '/v1/codex'], ['POST', '/v1/codex'], ['GET', '/v1/codex/models'], ['POST', '/v1/codex/refresh'],
  ['GET', '/v1/commands'], ['POST', '/v1/device/cert'], ['DELETE', '/v1/devices/me'], ['GET', '/v1/file'],
  ['HEAD', '/v1/file'], ['GET', '/v1/files'], ['GET', '/v1/folders'], ['GET', '/v1/history/search'],
  ['POST', '/v1/jobs/respawn'], ['GET', '/v1/mac/debug'], ['POST', '/v1/mac/debug'], ['GET', '/v1/mac/files'],
  ['POST', '/v1/mac/files'], ['GET', '/v1/mac/update'], ['POST', '/v1/mac/update'], ['GET', '/v1/models'],
  ['POST', '/v1/pair'], ['POST', '/v1/preview'], ['GET', '/v1/projects'], ['POST', '/v1/projects'],
  ['GET', '/v1/providers'], ['POST', '/v1/providers'], ['POST', '/v1/providers/check'],
  ['DELETE', '/v1/providers/x'], ['PUT', '/v1/providers/x'], ['POST', '/v1/providers/x/check'],
  ['POST', '/v1/sessions'], ['DELETE', '/v1/sessions/x'], ['GET', '/v1/sessions/x/agents'],
  ['GET', '/v1/sessions/x/agents/x/events'], ['POST', '/v1/sessions/x/allow'],
  ['POST', '/v1/sessions/x/auto-continue'], ['GET', '/v1/sessions/x/blocked'],
  ['DELETE', '/v1/sessions/x/blocked/x'], ['POST', '/v1/sessions/x/blocked/x/retry'], ['GET', '/v1/sessions/x/btw'],
  ['POST', '/v1/sessions/x/btw'], ['GET', '/v1/sessions/x/changes'], ['GET', '/v1/sessions/x/changes/diff'],
  ['POST', '/v1/sessions/x/continue'], ['POST', '/v1/sessions/x/effort'], ['GET', '/v1/sessions/x/events'],
  ['DELETE', '/v1/sessions/x/held/x'], ['PUT', '/v1/sessions/x/held/x'], ['POST', '/v1/sessions/x/interrupt'],
  ['GET', '/v1/sessions/x/mcp'], ['GET', '/v1/sessions/x/mcp/live'], ['POST', '/v1/sessions/x/mcp/live'],
  ['GET', '/v1/sessions/x/mcp/live/tools'], ['POST', '/v1/sessions/x/menu'], ['POST', '/v1/sessions/x/mode'],
  ['POST', '/v1/sessions/x/model'], ['POST', '/v1/sessions/x/open'], ['GET', '/v1/sessions/x/permissions'],
  ['POST', '/v1/sessions/x/prompt'], ['POST', '/v1/sessions/x/provider'], ['DELETE', '/v1/sessions/x/queue/x'],
  ['POST', '/v1/sessions/x/queue/x/edit'], ['POST', '/v1/sessions/x/rename'], ['POST', '/v1/sessions/x/respawn'],
  ['POST', '/v1/sessions/x/restart'], ['POST', '/v1/sessions/x/resume'], ['POST', '/v1/sessions/x/rewind'],
  ['POST', '/v1/sessions/x/stop'], ['POST', '/v1/sessions/x/switch'], ['POST', '/v1/sessions/x/switch/preview'],
  ['POST', '/v1/sessions/x/terminal'], ['GET', '/v1/sessions/x/todos'], ['GET', '/v1/sessions/x/usage'],
  ['GET', '/v1/snapshot'], ['GET', '/v1/terms/x/ws'], ['GET', '/v1/usage'], ['POST', '/v1/usage/refresh'],
  ['GET', '/v1/ws'], ['GET', '/v2/activity'], ['GET', '/v2/deferred'], ['POST', '/v2/deferred'],
  ['POST', '/v2/deferred/paused'], ['DELETE', '/v2/deferred/x'], ['PUT', '/v2/deferred/x'],
  ['POST', '/v2/deferred/x/retry'], ['POST', '/v2/deferred/x/send-now'],
  ['GET', '/v1/nothing-ever'],
]
/** The old routes the door answers otherwise: tested on their own below. */
const OWN = new Set(['GET /v1/snapshot', 'GET /v1/ws', 'POST /v1/pair', 'GET /v1/terms/x/ws'])
const SAY_UPDATE = { error: { code: 'app_too_old', message: 'This server speaks a newer protocol. Update the app to use it.' } }

test('GET /v1/health answers as it did, open, on the phone listener and the local one', async () => {
  for (const port of [API, LOCAL]) {
    const r = await call(port, 'GET', '/v1/health', null)
    assert.equal(r.status, 200)
    assert.deepEqual(Object.keys(r.json), ['ok', 'protocol', 'name'])
    assert.deepEqual([r.json.ok, r.json.protocol, typeof r.json.name], [true, 1, 'string'])
  }
})

test('every other old route, paired or not, any method: a 426 the old apps read', async () => {
  for (const [method, path] of OLD_ROUTES) {
    if (OWN.has(`${method} ${path}`)) continue
    for (const token of [TOKEN, null]) {
      const r = await call(API, method, path, token, method === 'GET' || method === 'DELETE' ? undefined : {})
      assert.equal(r.status, 426, `${method} ${path}`)
      // A HEAD answer has no body.
      if (method !== 'HEAD') assert.deepEqual(r.json, SAY_UPDATE, `${method} ${path}`)
    }
  }
})

test('GET /v1/snapshot: the old shape with the offer and the note to update; unpaired, today\'s 401', async () => {
  const r = await call(API, 'GET', '/v1/snapshot')
  assert.equal(r.status, 200)
  assert.deepEqual(r.json.mac.app, { versionCode: 4300, versionName: '0.43.0' })
  assert.equal(r.json.mac.platform, process.platform === 'darwin' ? 'darwin' : 'linux')
  assert.equal(typeof r.json.mac.id, 'string')
  assert.equal(r.json.sessions.length, 1)
  assert.equal(typeof r.json.sessions[0].id, 'string', 'the only field an old reader needs')
  assert.match(r.json.sessions[0].title, /^Update the app/)
  assert.deepEqual([r.json.approvals, r.json.projects, r.json.providers], [[], [], []])
  const none = await call(API, 'GET', '/v1/snapshot', null)
  assert.equal(none.status, 401)
  assert.equal(none.json.error.code, 'unauthorized')
})

test('POST /v1/pair: a 503 with the old screens\' sentence, and nothing paired', async () => {
  const before = store.listPhones().length
  const r = await call(API, 'POST', '/v1/pair', null, { code: '123456', deviceName: 'Old', model: 'Pixel', appVersion: '0.42.0' })
  assert.equal(r.status, 503)
  assert.deepEqual(r.json, { error: { code: 'app_too_old', message: 'This server speaks a newer protocol. Update the app, then pair again.' } })
  assert.equal(store.listPhones().length, before)
})

test('the old live feed: its snapshot at once, then pings; the old terminal socket: a plain 426', async () => {
  const { WebSocket } = await import('ws')
  const was = wsTiming.pingMs
  wsTiming.pingMs = 100
  try {
    const got: any[] = await new Promise((resolve, reject) => {
      const seen: any[] = []
      const ws = new WebSocket(`ws://127.0.0.1:${API}/v1/ws`, { headers: { authorization: `Bearer ${TOKEN}` } })
      ws.on('message', (d) => {
        seen.push(JSON.parse(String(d)))
        if (seen.some((m) => m.t === 'ping')) {
          ws.close()
          resolve(seen)
        }
      })
      ws.once('error', reject)
    })
    assert.equal(got[0].t, 'snapshot')
    assert.equal(got[0].snapshot.sessions[0].state, 'ended')
    assert.ok(got.every((m) => m.t === 'snapshot' || m.t === 'ping'), 'nothing else')
  } finally {
    wsTiming.pingMs = was
  }
  const refused = await new Promise<{ status: number; body: string }>((resolve) => {
    const req = request({ host: '127.0.0.1', port: API, path: '/v1/terms/abc/ws?ticket=x', headers: { connection: 'Upgrade', upgrade: 'websocket', 'sec-websocket-version': '13', 'sec-websocket-key': 'dGhlIHNhbXBsZSBub25jZQ==' } })
    req.on('response', (res) => {
      let body = ''
      res.on('data', (c) => (body += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, body }))
    })
    req.on('upgrade', () => resolve({ status: 101, body: '' }))
    req.end()
  })
  assert.equal(refused.status, 426)
  assert.deepEqual(JSON.parse(refused.body), SAY_UPDATE)
})

test('the new protocol is not answered on old paths, and the old shape never on new ones', async () => {
  const h = await call(API, 'GET', '/api/health', null)
  assert.equal(h.status, 200)
  assert.equal(h.json.wireVersion, 2)
  assert.ok(!('ok' in h.json) && !('protocol' in h.json))
  const noHeader = await call(API, 'GET', '/api/overview')
  assert.equal(noHeader.status, 426)
  assert.equal(noHeader.json.refusal.cause, 'app_too_old')
  assert.ok(!readFileSync(join(apkDir, 'hypernova.json'), 'utf8').includes('build'), 'the release note keeps its own names')
})
