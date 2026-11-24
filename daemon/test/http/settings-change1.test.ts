// Change 1: the wire's new names. The overview, a provider saved from a body in the wire's names, and the old
// paths no longer being this piece's.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE, ADMIN } from './settings-harness.ts'
import type { Provider, ProviderView } from '../../src/http/settings.ts'

const D = DEVICE('d1')

// The providers of wire/before/rest-providers.json, as the store's views give them, and the same three as
// wire/after/rest-providers.json shows them.
const STORE_VIEWS: ProviderView[] = [
  { id: 'anthropic', name: 'Claude (your subscription)', kind: 'anthropic', baseUrl: null, models: {}, builtIn: true, hasKey: false, status: null, balance: null },
  {
    id: 'prov-openrouter', name: 'OpenRouter', kind: 'openrouter', baseUrl: 'https://openrouter.ai/api', models: { default: 'anthropic/claude-sonnet-5' }, builtIn: false, hasKey: true, status: null,
    balance: { remaining: 4.2, usedToday: 0.31, freeLeft: 37, freeLimit: 50, checkedAt: 1800000000000, error: null },
  },
  { id: 'prov-gateway', name: 'Gateway', kind: 'custom', baseUrl: 'https://other.example.com', models: { default: 'gateway-large' }, builtIn: false, hasKey: false, status: null, balance: null },
]
const WIRE_BACKENDS = [
  { ref: 'anthropic', handle: 'Claude (your subscription)', category: 'anthropic', endpoint: null, llms: {}, shipped: true, secretStored: false, standing: null, credit: null },
  {
    ref: 'prov-openrouter', handle: 'OpenRouter', category: 'openrouter', endpoint: 'https://openrouter.ai/api', llms: { main: 'anthropic/claude-sonnet-5' }, shipped: false, secretStored: true, standing: null,
    credit: { leftOver: 4.2, spentToday: 0.31, freeRemaining: 37, freeCap: 50, verifiedTime: 1800000000000, trouble: null },
  },
  { ref: 'prov-gateway', handle: 'Gateway', category: 'self_hosted', endpoint: 'https://other.example.com', llms: { main: 'gateway-large' }, shipped: false, secretStored: false, standing: null, credit: null },
]

test('change 1: the overview’s top-level and computer keys are exactly the new ones, with a provider and the app offer in their new shapes', async () => {
  const r = await rig({
    listProviders: () => STORE_VIEWS,
    // The release note's names, as the host gives them.
    appInfo: () => ({ versionCode: 4200, versionName: '0.42.0' }),
  })
  try {
    const reply = await r.ask('GET', '/api/overview', { token: D })
    assert.equal(reply.status, 200)
    const b = reply.body
    assert.deepEqual(Object.keys(b), ['computer', 'allowance', 'chats', 'supersededBy', 'permits', 'workspaces', 'backends', 'identity', 'localNet', 'claude', 'codex'])
    assert.deepEqual(Object.keys(b.computer), ['ref', 'handle', 'release', 'claudeRelease', 'workspacesBase', 'latestApk', 'power', 'timeZone', 'browsing', 'upgrade', 'tracing', 'os', 'missingFeatures'])
    assert.deepEqual(b.computer.latestApk, { build: 4200, release: '0.42.0' })
    assert.deepEqual(b.backends, WIRE_BACKENDS)
    assert.deepEqual(Object.keys(b.claude), ['present', 'release', 'hasAgentKit', 'asJobs', 'loginContinue', 'startMode', 'upgrade'])
    assert.deepEqual(b.localNet, { listenOn: 4443, ips: ['192.168.1.2'], certHash: 'ab:cd', hasDeviceCertificate: true })
    // No old name is left anywhere the piece built.
    for (const old of ['"mac"', '"usage"', '"sessions"', '"approvals"', '"providers"', '"account"', '"lan"', '"versionCode"', '"baseUrl"', '"hasKey"', '"deviceCert"', '"custom"']) {
      assert.ok(!reply.text.includes(old), old)
    }
    // The same shape everywhere a provider goes out.
    assert.deepEqual((await r.ask('GET', '/api/backends', { token: D })).body, { backends: WIRE_BACKENDS })
    assert.deepEqual((await r.ask('DELETE', '/api/backends/c1', { token: D })).body, { success: true })
    assert.deepEqual(r.broadcasts().at(-1), { topic: 'backends.changed', backends: WIRE_BACKENDS })
    // No app offer: null stays null.
    const none = await rig({ appInfo: () => null })
    try {
      assert.equal((await none.ask('GET', '/api/overview', { token: D })).body.computer.latestApk, null)
    } finally {
      await none.close()
    }
  } finally {
    await r.close()
  }
})

test('change 1: a provider added with a body in the new names is saved with the store’s names and answered in the new shape', async () => {
  let saved: Provider | null = null
  const r = await rig({
    editProvider: (body: any) => {
      saved = { id: body.id, name: body.name, kind: body.kind, baseUrl: body.baseUrl, apiKey: body.apiKey, models: body.models, builtIn: false }
      r.providers.push(saved)
      return { provider: saved, keyChanged: true, addressChanged: true, keyDropped: false }
    },
    listProviders: () => r.providers.map((p) => ({ id: p.id, name: p.name, kind: p.kind, baseUrl: p.baseUrl ?? null, models: p.models ?? {}, builtIn: p.builtIn === true, hasKey: !!p.apiKey, status: null, balance: null })),
    checkProvider: async () => ({ condition: 'fine', content: 'Key works. 2 models.', llms: ['gateway-large', 'gateway-small'], credit: null, verifiedTime: 1800000000000 }),
  })
  try {
    const reply = await r.ask('POST', '/api/backends', {
      token: D,
      body: { ref: 'prov-gateway', handle: 'Gateway', category: 'self_hosted', endpoint: 'https://gateway.example.com', secretKey: 'sk-NEW-SECRET', llms: { main: 'gateway-large', haiku: 'gateway-small' } },
    })
    assert.equal(reply.status, 200)
    // The host saw the store's names.
    assert.deepEqual(r.of('editProvider'), [[{ id: 'prov-gateway', name: 'Gateway', kind: 'custom', baseUrl: 'https://gateway.example.com', apiKey: 'sk-NEW-SECRET', models: { default: 'gateway-large', haiku: 'gateway-small' } }]])
    assert.deepEqual(r.of('checkProvider'), [[{ kind: 'custom', name: 'Gateway', baseUrl: 'https://gateway.example.com', apiKey: 'sk-NEW-SECRET' }]])
    // The answer is wire/after/rest-provider-save.json's shape, and the key is never in it.
    assert.deepEqual(reply.body, {
      backend: { ref: 'prov-gateway', handle: 'Gateway', category: 'self_hosted', endpoint: 'https://gateway.example.com', llms: { main: 'gateway-large', haiku: 'gateway-small' }, shipped: false, secretStored: true, standing: null, credit: null },
      trial: { condition: 'fine', content: 'Key works. 2 models.', llms: ['gateway-large', 'gateway-small'], credit: null, verifiedTime: 1800000000000 },
      keyLost: false,
    })
    assert.ok(!reply.text.includes('SECRET'))
    assert.equal(r.broadcasts().at(-1).topic, 'backends.changed')
    assert.ok(!JSON.stringify(r.broadcasts()).includes('SECRET'))
  } finally {
    await r.close()
  }
})

test('change 1: an old /v1/… or /v2/… path is not answered by this piece', async () => {
  const r = await rig()
  try {
    const old: [string, string][] = [
      ['GET', '/v1/snapshot'], ['GET', '/v1/usage'], ['GET', '/v1/codex'], ['POST', '/v1/claude'], ['GET', '/v1/mac/files'], ['GET', '/v1/mac/update'],
      ['GET', '/v1/mac/debug'], ['GET', '/v2/activity?period=week'], ['GET', '/v1/history/search?q=hello'], ['GET', '/v1/projects'], ['GET', '/v1/models'],
      ['GET', '/v1/commands'], ['GET', '/v1/agents/settings'], ['GET', '/v1/agents/version'], ['GET', '/v1/agents/mcp'], ['GET', '/v1/providers'],
      ['POST', '/v1/providers/check'], ['DELETE', '/v1/providers/c1'], ['POST', '/v1/account/check'], ['POST', '/v1/account/login'],
      ['POST', '/v1/attachments'], ['POST', '/v1/client-logs'], ['GET', '/v1/files'], ['GET', '/v1/folders'], ['GET', '/v1/file?path=/x'], ['POST', '/v1/preview'],
    ]
    for (const token of [D, ADMIN]) {
      for (const [method, path] of old) {
        r.calls.length = 0
        const reply = await r.ask(method, path, { token, body: {} })
        // The harness's own 404 for a route that resolved false: on a non-/api/ path, today's shape.
        assert.equal(reply.status, 404, `${method} ${path}`)
        assert.deepEqual(reply.body, { error: { code: 'not_found', message: 'Unknown endpoint.' } }, `${method} ${path}`)
        assert.deepEqual(r.calls, [], `${method} ${path}: nothing of the host was touched`)
      }
    }
    // Directly: the piece resolves false.
    const call = { req: {} as any, res: {} as any, url: new URL('http://x.invalid/v1/snapshot'), method: 'GET', path: '/v1/snapshot', deviceId: 'd1', admin: false, lan: false, body: async () => ({}) }
    assert.equal(await r.piece.routes(call), false)
    assert.equal(await r.piece.local(call), false)
  } finally {
    await r.close()
  }
})
