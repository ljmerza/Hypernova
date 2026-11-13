// The "Security rules", one named test (or group) each.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import http from 'node:http'
import { rig, ADMIN, DEVICE } from './settings-harness.ts'
import { openSettings } from '../../src/http/settings.ts'
import { standIn } from './settings-host.ts'
import { until } from './settings-wait.ts'

const AGENT_HOST_FUNCTIONS = [
  'settingsReply', 'claudeModelsNow', 'claudeChoicesNow', 'codexModels', 'isRuleChange', 'changeRule', 'changeSetting',
  'undoChange', 'settingsForm', 'changeFormSetting', 'undoFormChange', 'versionRoute', 'mcpRoute', 'extrasRoute', 'broadcast', 'dbg',
]

test('security 1: device only means device — agents’ routes and the client-log upload refuse the admin token and call nothing', async () => {
  const answers = async (_p: string, _m: string, _u: URL, res: any, json: any) => {
    json(res, 200, { ok: true })
    return true
  }
  const r = await rig({ versionRoute: answers, mcpRoute: answers, extrasRoute: answers })
  try {
    const reads = 'Only a paired phone can read these.'
    const changes = 'Only a paired phone can change these.'
    const cases: [string, string, string][] = [
      ['GET', '/v1/agents/settings', reads],
      ['PUT', '/v1/agents/settings', changes],
      ['POST', '/v1/agents/settings/undo', changes],
      ['GET', '/v1/agents/settings/form?agent=claude', reads],
      ['PUT', '/v1/agents/settings/form', changes],
      ['POST', '/v1/agents/settings/form/undo', changes],
      ['GET', '/v1/agents/version', reads],
      ['POST', '/v1/agents/version/update', reads],
      ['GET', '/v1/agents/mcp', reads],
      ['DELETE', '/v1/agents/mcp/server1', reads],
      ['GET', '/v1/agents/plugins', reads],
      ['POST', '/v1/agents/plugins/x/install', reads],
      ['GET', '/v1/agents/skills', reads],
      ['GET', '/v1/agents/env', reads],
      ['PUT', '/v1/agents/env/FOO', reads],
      ['GET', '/v1/agents/raw', reads],
      ['POST', '/v1/agents/raw/undo', reads],
      ['GET', '/v1/agents/rules', reads],
    ]
    for (const token of [ADMIN, undefined]) {
      for (const [method, path, words] of cases) {
        const reply = await r.ask(method, path, { token, body: { agent: 'claude', key: 'model', rule: 'x' } })
        assert.equal(reply.status, 401, `${method} ${path}`)
        assert.deepEqual(reply.body, { error: { code: 'unauthorized', message: words } }, `${method} ${path}`)
      }
      const log = await r.ask('POST', '/v1/client-logs', { token, raw: 'hello', headers: { 'content-type': 'text/plain' } })
      assert.equal(log.status, 401)
      assert.deepEqual(log.body, { error: { code: 'unauthorized', message: 'Only a paired device can send its log.' } })
    }
    for (const name of [...AGENT_HOST_FUNCTIONS, 'isClientLogType', 'takeClientLogSlot', 'saveClientLog', 'log']) {
      assert.equal(r.called(name), false, `${name} must not be called`)
    }
    // A device gets through.
    const ok = await r.ask('GET', '/v1/agents/mcp', { token: DEVICE('d1') })
    assert.equal(ok.status, 200)
  } finally {
    await r.close()
  }
})

test('security 2: a saved key never follows to another host, and is never answered', async () => {
  const r = await rig()
  try {
    const keyFor = async (baseUrl: string) => {
      const before = r.of('checkProvider').length
      const reply = await r.ask('POST', '/v1/providers/check', { token: DEVICE('d1'), body: { id: 'c1', baseUrl } })
      assert.equal(reply.status, 200, reply.text)
      assert.ok(!reply.text.includes('SAVED-SECRET'), 'the saved key is never answered')
      const args = r.of('checkProvider')[before]![0] as { apiKey: string | null }
      return args.apiKey
    }
    assert.equal(await keyFor('https://api.example.com/v2'), 'sk-custom-SAVED-SECRET')
    assert.equal(await keyFor('https://API.Example.COM/v1'), 'sk-custom-SAVED-SECRET', 'host case does not matter')
    assert.equal(await keyFor('https://api.example.com:443/v1'), 'sk-custom-SAVED-SECRET', 'the default port is the same port')
    assert.equal(await keyFor('https://api.example.com.evil.net/v1'), null)
    assert.equal(await keyFor('https://evil.net/api.example.com'), null)
    assert.equal(await keyFor('https://api.example.com:8443/v1'), null, 'another port')
    assert.equal(await keyFor('http://api.example.com/v1'), null, 'plain http is another port (80)')
    assert.equal(await keyFor('https://user@evil.net/v1'), null)
    // The saved address itself, without a body address: the saved key goes.
    const same = await r.ask('POST', '/v1/providers/check', { token: DEVICE('d1'), body: { id: 'c1' } })
    assert.equal(same.status, 200)
    assert.equal((r.of('checkProvider').at(-1)![0] as any).apiKey, 'sk-custom-SAVED-SECRET')
    // A key given in the body wins, whatever the host.
    await r.ask('POST', '/v1/providers/check', { body: { id: 'c1', baseUrl: 'https://evil.net', apiKey: 'sk-new' } })
    assert.equal((r.of('checkProvider').at(-1)![0] as any).apiKey, 'sk-new')
    // An OpenRouter one with no address saved uses OpenRouter's, so its key goes only there.
    r.providers[1]!.baseUrl = null
    assert.equal(await keyFor('https://openrouter.ai/api/v1'), null, 'c1 key is not OpenRouter’s')
    const or = await r.ask('POST', '/v1/providers/check', { body: { id: 'or1' } })
    assert.equal(or.status, 200)
    assert.equal((r.of('checkProvider').at(-1)![0] as any).apiKey, 'sk-or-SAVED-SECRET')
    await r.ask('POST', '/v1/providers/check', { body: { id: 'or1', baseUrl: 'https://openrouter.ai.evil.net/api' } })
    assert.equal((r.of('checkProvider').at(-1)![0] as any).apiKey, null)
  } finally {
    await r.close()
  }
})

test('security 2: a provider view that carried a key would still not reach a client', async () => {
  const r = await rig()
  try {
    r.views.set('c1', { apiKey: 'sk-custom-SAVED-SECRET' } as any)
    for (const [method, path] of [['GET', '/v1/providers'], ['GET', '/v1/snapshot']] as const) {
      const reply = await r.ask(method, path, { token: DEVICE('d1') })
      assert.equal(reply.status, 200)
      assert.ok(!reply.text.includes('SAVED-SECRET'), path)
    }
    const put = await r.ask('PUT', '/v1/providers/c1', { token: DEVICE('d1'), body: { name: 'x' } })
    assert.ok(!put.text.includes('SAVED-SECRET'))
    assert.ok(!JSON.stringify(r.broadcasts()).includes('SAVED-SECRET'))
  } finally {
    await r.close()
  }
})

test('security 3: the sign-in code goes to sendLoginCode and nowhere else', async () => {
  const r = await rig()
  try {
    const code = 'LIVE-CODE-8f3a#state-77'
    const reply = await r.ask('POST', '/v1/account/login/code', { token: DEVICE('d1'), body: { code } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { ok: true })
    assert.deepEqual(r.of('sendLoginCode'), [[code]])
    assert.ok(!r.logText().includes('8f3a'), 'not in a log or debug line')
    assert.ok(!JSON.stringify(r.broadcasts()).includes('8f3a'), 'not broadcast')
    assert.ok(!reply.text.includes('8f3a'), 'not answered')
    // Every other call the piece made never carried it either.
    const others = r.calls.filter((c) => c.name !== 'sendLoginCode')
    assert.ok(!JSON.stringify(others).includes('8f3a'))
  } finally {
    await r.close()
  }
})

test('security 3: a failing sign-in code is not logged either', async () => {
  const r = await rig({
    sendLoginCode: async () => {
      throw Object.assign(new Error('That code didn’t work.'), { status: 400, code: 'bad_code' })
    },
  })
  try {
    const reply = await r.ask('POST', '/v1/account/login/code', { token: DEVICE('d1'), body: { code: 'LIVE-CODE-zz91' } })
    assert.equal(reply.status, 400)
    assert.equal(reply.body.error.code, 'bad_code')
    assert.ok(!r.logText().includes('zz91'))
    assert.ok(!reply.text.includes('zz91'))
  } finally {
    await r.close()
  }
})

test('security 4: an attachment over its size by content-length is refused before the body is read', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('POST', '/v1/attachments?name=a.bin', { token: DEVICE('d1'), raw: Buffer.alloc(1500, 1), headers: { 'content-type': 'application/octet-stream' } })
    assert.equal(reply.status, 413)
    assert.deepEqual(reply.body, { error: { code: 'too_large', message: 'That file is too big to attach (30 MB at most).' } })
    assert.equal(r.called('saveAttachment'), false)
    assert.equal(r.called('log'), false)
  } finally {
    await r.close()
  }
})

test('security 4: a too-big declared attachment is refused even when the body never comes', async () => {
  const r = await rig()
  try {
    const status = await new Promise<number>((resolve, reject) => {
      const req = http.request(
        { host: '127.0.0.1', port: r.port, method: 'POST', path: '/v1/attachments', headers: { authorization: `Bearer ${DEVICE('d1')}`, 'content-length': '999999999' }, agent: false },
        (res) => {
          res.resume()
          resolve(res.statusCode ?? 0)
          req.destroy()
        },
      )
      req.on('error', (e) => (e.message.includes('socket hang up') || (e as any).code === 'ECONNRESET' ? undefined : reject(e)))
      req.write('abc') // most of the body never comes
    })
    assert.equal(status, 413)
    assert.equal(r.called('saveAttachment'), false)
  } finally {
    await r.close()
  }
})

test('security 4: a log’s type is checked before its size, its size before the quota, and nothing is kept past a refusal', async () => {
  const r = await rig()
  try {
    // Wrong type and too big: the type is said.
    const wrongType = await r.ask('POST', '/v1/client-logs', { token: DEVICE('d1'), raw: Buffer.alloc(800, 65), headers: { 'content-type': 'application/json' } })
    assert.equal(wrongType.status, 415)
    assert.deepEqual(wrongType.body, { error: { code: 'not_text', message: 'A log is plain text.' } })
    assert.equal(r.called('takeClientLogSlot'), false)
    // Right type, too big: refused before the quota is touched or anything read.
    const tooBig = await r.ask('POST', '/v1/client-logs', { token: DEVICE('d1'), raw: Buffer.alloc(800, 65), headers: { 'content-type': 'text/plain' } })
    assert.equal(tooBig.status, 413)
    assert.deepEqual(tooBig.body, { error: { code: 'too_large', message: 'That log is too big (6 MB at most).' } })
    assert.equal(r.called('takeClientLogSlot'), false)
    assert.equal(r.called('saveClientLog'), false)
    assert.deepEqual(r.of('isClientLogType'), [['application/json'], ['text/plain']])
  } finally {
    await r.close()
  }
})

test('security 4: a device over its log quota is refused with nothing kept', async () => {
  const r = await rig({
    takeClientLogSlot: () => {
      throw Object.assign(new Error('Too many logs.'), { status: 429, code: 'too_many' })
    },
  })
  try {
    const reply = await r.ask('POST', '/v1/client-logs', { token: DEVICE('d1'), raw: 'line\n', headers: { 'content-type': 'text/plain' } })
    assert.equal(reply.status, 429)
    assert.deepEqual(reply.body, { error: { code: 'too_many', message: 'Too many logs.' } })
    assert.deepEqual(r.of('takeClientLogSlot'), [['d1']])
    assert.equal(r.called('saveClientLog'), false)
    assert.equal(r.called('log'), false)
  } finally {
    await r.close()
  }
})

test('security 5: the admin token never gets a device certificate; a device gets it from hasDeviceCert', async () => {
  const r = await rig({ hasDeviceCert: (id: string) => id === 'd1' })
  try {
    const admin = await r.ask('GET', '/v1/snapshot', { token: ADMIN })
    assert.equal(admin.body.lan.deviceCert, false)
    assert.equal(r.called('hasDeviceCert'), false)
    const status = await r.ask('GET', '/local/status', { token: ADMIN })
    assert.equal(status.body.lan.deviceCert, false)
    assert.equal(r.called('hasDeviceCert'), false)
    // Directly, with no device.
    assert.equal((r.piece.snapshot(null) as any).lan.deviceCert, false)
    assert.equal(r.called('hasDeviceCert'), false)
    const d1 = await r.ask('GET', '/v1/snapshot', { token: DEVICE('d1') })
    assert.equal(d1.body.lan.deviceCert, true)
    const d2 = await r.ask('GET', '/v1/snapshot', { token: DEVICE('d2') })
    assert.equal(d2.body.lan.deviceCert, false)
    assert.deepEqual(r.of('hasDeviceCert'), [['d1'], ['d2']])
  } finally {
    await r.close()
  }
})

test('security 6: /local/settings refuses a bad debugHours before changing anything', async () => {
  const r = await rig()
  try {
    const all = {
      debugLog: true, projectsRoot: '/new-root', releaseCheck: true, autoUpdate: true, browseOutsideProjects: true,
      codex: true, lanAccess: true, claudeAgents: true, loginContinue: false,
    }
    for (const debugHours of [0, -1, 24.5, 25, 'x', null, '12', true, {}]) {
      const reply = await r.ask('POST', '/local/settings', { token: ADMIN, body: { ...all, debugHours } })
      assert.equal(reply.status, 400, JSON.stringify(debugHours))
      assert.deepEqual(reply.body, { error: { code: 'bad_value', message: 'Say debugHours: more than 0, up to 24.' } })
    }
    for (const name of ['setDebug', 'saveSettings', 'checkReleaseNow', 'setAutoUpdate', 'setBrowseOutside', 'setCodexEnabled', 'setLanAccess', 'setClaudeAgents', 'setLoginContinue', 'broadcast']) {
      assert.equal(r.called(name), false, name)
    }
    assert.equal(r.host.settings.projectsRoot, '/projects')
    assert.equal(r.host.settings.releaseCheck, undefined)
  } finally {
    await r.close()
  }
})

test('security 7: a newer search from the same asker stops the older one; another asker’s does not', async () => {
  const pending: { q: string; stop: () => boolean; done: (v: unknown) => void }[] = []
  const r = await rig({ searchHistory: (q: string, stop: () => boolean) => new Promise((done) => pending.push({ q, stop, done })) })
  try {
    const first = r.ask('GET', '/v1/history/search?q=alpha', { token: DEVICE('d1') })
    await until(() => pending.length === 1)
    assert.equal(pending[0]!.stop(), false)
    const other = r.ask('GET', '/v1/history/search?q=beta', { token: DEVICE('d2') })
    await until(() => pending.length === 2)
    assert.equal(pending[0]!.stop(), false, 'another device does not stop it')
    const admin = r.ask('GET', '/v1/history/search?q=gamma', { token: ADMIN })
    await until(() => pending.length === 3)
    assert.equal(pending[0]!.stop(), false, 'the computer’s own search does not stop it')
    const newer = r.ask('GET', '/v1/history/search?q=delta', { token: DEVICE('d1') })
    await until(() => pending.length === 4)
    assert.equal(pending[0]!.stop(), true, 'the newer search from d1 stopped it')
    assert.equal(pending[1]!.stop(), false)
    assert.equal(pending[2]!.stop(), false)
    assert.equal(pending[3]!.stop(), false)
    const admin2 = r.ask('GET', '/v1/history/search?q=epsilon', { token: ADMIN })
    await until(() => pending.length === 5)
    assert.equal(pending[2]!.stop(), true, 'a newer search from the computer stops its older one')
    pending.forEach((p, i) => p.done({ n: i }))
    assert.deepEqual((await first).body, { n: 0 })
    assert.deepEqual((await other).body, { n: 1 })
    assert.deepEqual((await admin).body, { n: 2 })
    assert.deepEqual((await newer).body, { n: 3 })
    assert.deepEqual((await admin2).body, { n: 4 })
  } finally {
    await r.close()
  }
})

test('security 7: the asker hanging up stops the search', async () => {
  const pending: { stop: () => boolean; done: (v: unknown) => void }[] = []
  const r = await rig({ searchHistory: (_q: string, stop: () => boolean) => new Promise((done) => pending.push({ stop, done })) })
  try {
    const req = http.request({ host: '127.0.0.1', port: r.port, path: '/v1/history/search?q=hello', headers: { authorization: `Bearer ${DEVICE('d1')}` }, agent: false })
    req.on('error', () => {})
    req.end()
    await until(() => pending.length === 1)
    assert.equal(pending[0]!.stop(), false)
    req.destroy()
    await until(() => pending[0]!.stop() === true)
    pending[0]!.done({ late: true })
    // A finished search leaves no trace that would stop the next one.
    const next = r.ask('GET', '/v1/history/search?q=hello', { token: DEVICE('d1') })
    await until(() => pending.length === 2)
    assert.equal(pending[1]!.stop(), false)
    pending[1]!.done({ ok: 1 })
    assert.deepEqual((await next).body, { ok: 1 })
  } finally {
    await r.close()
  }
})

test('security 8: turning Codex on needs Codex here (409, nothing set)', async () => {
  const r = await rig({ codexInstalled: () => false })
  try {
    const reply = await r.ask('POST', '/v1/codex', { token: DEVICE('d1'), body: { enabled: true } })
    assert.equal(reply.status, 409)
    assert.deepEqual(reply.body, { error: { code: 'no_codex', message: 'Codex isn’t installed on this computer, or it’s too old for Hypernova.' } })
    assert.equal(r.called('setCodexEnabled'), false)
    const off = await r.ask('POST', '/v1/codex', { token: DEVICE('d1'), body: { enabled: false } })
    assert.equal(off.status, 200)
    assert.deepEqual(r.of('setCodexEnabled'), [[false]])
  } finally {
    await r.close()
  }
})

test('security 9: signing in on the computer needs a screen, and a bad where or method changes nothing', async () => {
  const r = await rig({ has: (f: string) => f !== 'openWindow' })
  try {
    const mac = await r.ask('POST', '/v1/account/login', { token: DEVICE('d1'), body: { where: 'mac' } })
    assert.equal(mac.status, 501)
    assert.equal(mac.body.error.code, 'unavailable')
    assert.deepEqual(r.of('has'), [['openWindow']])
    assert.deepEqual(r.of('unavailableRefusal'), [['openWindow']])
    const where = await r.ask('POST', '/v1/account/login', { token: DEVICE('d1'), body: { where: 'tablet' } })
    assert.deepEqual(where.body, { error: { code: 'bad_where', message: 'Sign in on the phone or on the Mac.' } })
    assert.equal(where.status, 400)
    const method = await r.ask('POST', '/v1/account/login', { token: DEVICE('d1'), body: { where: 'phone', method: 'password' } })
    assert.equal(method.status, 400)
    assert.deepEqual(method.body, { error: { code: 'bad_method', message: 'Sign in with the subscription or the Console.' } })
    assert.equal(r.called('startLogin'), false)
    assert.equal(r.called('cancelLogin'), false)
    assert.equal(r.called('broadcast'), false)
  } finally {
    await r.close()
  }
})

test('security 10: claudeHere keeps its answer 60 s, counts hooks only when Claude Code isn’t found, and is false when the hooks can’t be read', () => {
  let found: string | null = null
  let hooks: () => boolean = () => true
  const s = standIn({ claudeFound: () => found, hooksInstalled: () => hooks() })
  const piece = openSettings(s.host)
  // Not found, hooks installed: here.
  assert.equal(piece.claudeHere(), true)
  assert.equal(s.of('hooksInstalled').length, 1)
  // Kept for 60 s, whatever changes.
  hooks = () => false
  s.clock.t += 59_999
  assert.equal(piece.claudeHere(), true)
  assert.equal(s.of('claudeFound').length, 1)
  // Looked at again after 60 s.
  s.clock.t += 1
  assert.equal(piece.claudeHere(), false)
  assert.equal(s.of('claudeFound').length, 2)
  // Reading the hooks throws: no.
  hooks = () => {
    throw new Error('settings unreadable')
  }
  s.clock.t += 60_000
  assert.equal(piece.claudeHere(), false)
  // Found: here, and the hooks aren't asked.
  found = '/some/where/agent-program'
  const asked = s.of('hooksInstalled').length
  s.clock.t += 60_000
  assert.equal(piece.claudeHere(), true)
  assert.equal(s.of('hooksInstalled').length, asked)
  // Found but empty text names nothing.
  found = ''
  hooks = () => false
  s.clock.t += 60_000
  assert.equal(piece.claudeHere(), false)
})
