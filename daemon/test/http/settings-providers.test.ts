// Providers, end to end: saving and its verdict, deleting, checking without saving, reading a balance.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'
import { until } from './settings-wait.ts'

const D = DEVICE('d1')
const err = (code: string, message: string) => ({ error: { code, message } })

test('GET /v1/providers lists the views', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('GET', '/v1/providers', { token: D })
    assert.deepEqual(reply.body.providers.map((p: any) => p.id), ['anthropic', 'or1', 'c1'])
    assert.ok(!reply.text.includes('SECRET'))
  } finally {
    await r.close()
  }
})

test('after a save: no verdict for a built-in provider or when neither key nor address changed', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('PUT', '/v1/providers/anthropic', { token: D, body: { keyChanged: true } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { provider: { id: 'anthropic', name: 'Anthropic', kind: 'anthropic', hasKey: false }, check: null, keyDropped: false })
    reply = await r.ask('PUT', '/v1/providers/c1', { token: D, body: { keyDropped: true } })
    assert.equal(reply.body.check, null)
    assert.equal(reply.body.keyDropped, true)
    assert.equal(r.called('checkProvider'), false)
    assert.equal(r.called('providerSaved'), false)
    assert.deepEqual(r.of('clearProviderStatus'), [['anthropic'], ['c1']])
    assert.equal(r.broadcasts().length, 2)
    assert.deepEqual(r.broadcasts()[1], { t: 'providers', providers: (await r.ask('GET', '/v1/providers')).body.providers })
    // PUT clears the status before the verdict.
    const names = r.calls.map((c) => c.name)
    assert.ok(names.indexOf('editProvider') < names.indexOf('clearProviderStatus'))
  } finally {
    await r.close()
  }
})

test('after a save with a balance to read: ok with and without what remains, bad_key, unreachable', async () => {
  const r = await rig()
  try {
    const cases: [any, string, string][] = [
      [{ remaining: 12.345, error: null }, 'ok', 'Key works. $12.35 left.'],
      [{ remaining: null, error: null }, 'ok', 'Key works.'],
      [{ error: null }, 'ok', 'Key works.'],
      [{ remaining: 0, error: 'bad_key' }, 'bad_key', 'OpenRouter refused this key.'],
      [{ remaining: 5, error: 'timeout' }, 'unreachable', 'Saved. Couldn’t reach OpenRouter to check the key.'],
      [null, 'unreachable', 'Saved. Couldn’t reach OpenRouter to check the key.'],
    ]
    for (const [balance, state, text] of cases) {
      r.views.set('or1', { balance })
      r.clock.t += 1000
      const reply = await r.ask('PUT', '/v1/providers/or1', { token: D, body: { keyChanged: true } })
      assert.equal(reply.status, 200)
      assert.deepEqual(reply.body.check, { state, text, models: null, balance, checkedAt: r.clock.t })
      assert.deepEqual(reply.body.provider, { id: 'or1', name: 'OpenRouter', kind: 'openrouter', hasKey: true, balance })
    }
    assert.ok(r.of('providerSaved').every((a) => a[0] === 'or1' && a[1] === true))
    assert.equal(r.of('providerSaved').length, cases.length)
    assert.equal(r.called('checkProvider'), false)
  } finally {
    await r.close()
  }
})

test('after a save of a custom provider with an address: its check, and a refused key noted', async () => {
  const r = await rig({
    checkProvider: async (o: any) => ({ state: o.apiKey === 'bad' ? 'bad_key' : 'ok', text: o.apiKey === 'bad' ? 'Refused.' : 'Works.', models: ['m'], balance: null, checkedAt: 9 }),
  })
  try {
    let reply = await r.ask('POST', '/v1/providers', { token: D, body: { id: 'n1', name: 'Mine', kind: 'custom', baseUrl: 'https://gw.example.org', apiKey: 'good', keyChanged: true } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body.check, { state: 'ok', text: 'Works.', models: ['m'], balance: null, checkedAt: 9 })
    assert.deepEqual(r.of('checkProvider')[0], [{ kind: 'custom', name: 'Mine', baseUrl: 'https://gw.example.org', apiKey: 'good' }])
    assert.equal(r.called('providerKeyRefused'), false)
    assert.equal(r.called('clearProviderStatus'), false, 'POST does not clear a status')
    assert.ok(!reply.text.includes('good'))
    reply = await r.ask('POST', '/v1/providers', { token: D, body: { id: 'n2', name: 'Bad', kind: 'custom', baseUrl: 'https://gw.example.org', apiKey: 'bad', addressChanged: true } })
    assert.equal(reply.body.check.state, 'bad_key')
    assert.deepEqual(r.of('providerKeyRefused'), [['n2', 'Refused.']])
    // A custom one with no address: no verdict.
    reply = await r.ask('POST', '/v1/providers', { token: D, body: { id: 'n3', name: 'NoUrl', kind: 'custom', keyChanged: true } })
    assert.equal(reply.body.check, null)
    assert.equal(r.of('checkProvider').length, 2)
    assert.deepEqual(r.broadcasts().map((b) => b.t), ['providers', 'providers', 'providers'])
  } finally {
    await r.close()
  }
})

test('editProvider’s refusals pass, and nothing is told', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('PUT', '/v1/providers/zzz', { token: D, body: {} })
    assert.equal(reply.status, 404)
    assert.deepEqual(reply.body, err('no_provider', 'That provider isn’t set up on this Mac.'))
    assert.equal(r.called('broadcast'), false)
    assert.equal((await r.ask('PUT', '/v1/providers/bad.id', { token: D, body: {} })).status, 404)
    assert.equal(r.of('editProvider').length, 1)
    // A body that isn't an object is taken as {}.
    await r.ask('POST', '/v1/providers', { token: D, body: [1, 2] })
    assert.deepEqual(r.of('editProvider').at(-1), [{}])
  } finally {
    await r.close()
  }
})

test('DELETE /v1/providers/<id>: not found, can’t delete, deleted', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('DELETE', '/v1/providers/nope', { token: D })
    assert.equal(reply.status, 404)
    assert.deepEqual(reply.body, err('no_provider', 'That provider isn’t set up on this Mac.'))
    reply = await r.ask('DELETE', '/v1/providers/anthropic', { token: D })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('cannot_delete', 'This provider can’t be deleted.'))
    assert.equal(r.called('clearProviderStatus'), false)
    reply = await r.ask('DELETE', '/v1/providers/c1', { token: D })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { ok: true })
    assert.deepEqual(r.of('clearProviderStatus'), [['c1']])
    assert.deepEqual(r.of('noteProviderRemoved'), [['c1']])
    await until(() => r.called('providerSaved'))
    assert.deepEqual(r.of('providerSaved'), [['c1', false]])
    assert.deepEqual(r.broadcasts(), [{ t: 'providers', providers: [{ id: 'anthropic', name: 'Anthropic', kind: 'anthropic', hasKey: false }, { id: 'or1', name: 'OpenRouter', kind: 'openrouter', hasKey: true }] }])
  } finally {
    await r.close()
  }
})

test('DELETE: a failing background providerSaved doesn’t change the answer', async () => {
  const r = await rig({ providerSaved: async () => { throw new Error('later') } })
  try {
    const reply = await r.ask('DELETE', '/v1/providers/c1', { token: D })
    assert.deepEqual(reply.body, { ok: true })
  } finally {
    await r.close()
  }
})

test('POST /v1/providers/check: the order of its refusals and what it checks', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/v1/providers/check', { token: D })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('bad_kind', 'Choose OpenRouter or Custom.'))
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { kind: 'anthropic', baseUrl: 'https://x.org' } })
    assert.deepEqual(reply.body, err('bad_kind', 'Choose OpenRouter or Custom.'))
    // The kind comes from the saved provider: anthropic isn't checkable.
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { id: 'anthropic' } })
    assert.deepEqual(reply.body, err('bad_kind', 'Choose OpenRouter or Custom.'))
    // An unknown id with no kind: the kind is said first.
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { id: 'ghost' } })
    assert.deepEqual(reply.body, err('bad_kind', 'Choose OpenRouter or Custom.'))
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { id: 'ghost', kind: 'custom', baseUrl: 'https://x.org' } })
    assert.equal(reply.status, 404)
    assert.deepEqual(reply.body, err('no_provider', 'That provider isn’t set up on this Mac.'))
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { kind: 'custom', baseUrl: '   ' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('missing_url', 'A custom provider needs a base URL.'))
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { kind: 'custom', baseUrl: 'ftp://x' } })
    assert.deepEqual(reply.body, err('bad_url', 'That isn’t an address.'), 'cleanBaseUrl’s refusal passes')
    assert.equal(r.called('checkProvider'), false)

    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { kind: 'openrouter' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body.check.echo, { kind: 'openrouter', name: null, baseUrl: 'https://openrouter.ai/api', hasKey: false })
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { kind: 'custom', name: 'X', baseUrl: 'https://x.org/', apiKey: ' k ' } })
    assert.deepEqual(r.of('checkProvider').at(-1), [{ kind: 'custom', name: 'X', baseUrl: 'https://x.org', apiKey: 'k' }])
    assert.deepEqual(Object.keys(reply.body), ['check'])
    // A saved one: its kind, name and address.
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { id: 'c1' } })
    assert.deepEqual(r.of('checkProvider').at(-1), [{ kind: 'custom', name: 'My Gateway', baseUrl: 'https://api.example.com/v1', apiKey: 'sk-custom-SAVED-SECRET' }])
    assert.ok(!reply.text.includes('SAVED-SECRET'))
    // The body's kind wins over the saved one's.
    reply = await r.ask('POST', '/v1/providers/check', { token: D, body: { id: 'c1', kind: 'openrouter', name: 'Other' } })
    assert.deepEqual((r.of('checkProvider').at(-1)![0] as any).kind, 'openrouter')
    assert.deepEqual((r.of('checkProvider').at(-1)![0] as any).name, 'Other')
    assert.equal(r.called('editProvider'), false, 'nothing saved')
  } finally {
    await r.close()
  }
})

test('POST /v1/providers/<id>/check reads a balance now', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/v1/providers/c1/check', { token: D })
    assert.equal(reply.status, 409)
    assert.deepEqual(reply.body, err('no_balance', 'This provider has no balance to read.'))
    reply = await r.ask('POST', '/v1/providers/ghost/check', { token: D })
    assert.equal(reply.status, 409)
    assert.equal(r.called('checkBalance'), false)
    r.views.set('or1', { balance: { remaining: 3, error: null } })
    reply = await r.ask('POST', '/v1/providers/or1/check', { token: D })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { provider: { id: 'or1', name: 'OpenRouter', kind: 'openrouter', hasKey: true, balance: { remaining: 3, error: null } } })
    assert.deepEqual(r.of('checkBalance'), [['or1', true]])
    assert.equal((await r.ask('GET', '/v1/providers/or1/check', { token: D })).status, 404)
  } finally {
    await r.close()
  }
})
