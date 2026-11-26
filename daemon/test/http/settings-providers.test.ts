// Providers ("backends" on the wire), end to end: saving and its verdict, deleting, checking without saving,
// reading a balance. The stand-in's providers keep the store's names; the answers are in the wire's.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'
import { until } from './settings-wait.ts'

const D = DEVICE('d1')
const err = (cause: string, sentence: string) => ({ refusal: { cause, sentence } })
/** A balance as the wire shows it. */
const credit = (b: any) => (b === null ? null : Object.fromEntries(Object.entries(b).map(([k, v]) => k === 'remaining' ? ['leftOver', v] : k === 'error' ? ['trouble', v === 'bad_key' ? 'key_refused' : v] : [k, v])))

test('GET /api/backends lists the views', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('GET', '/api/backends', { token: D })
    assert.deepEqual(reply.body.backends, [
      { ref: 'anthropic', handle: 'Anthropic', category: 'anthropic', secretStored: false },
      { ref: 'or1', handle: 'OpenRouter', category: 'openrouter', secretStored: true },
      { ref: 'c1', handle: 'My Gateway', category: 'self_hosted', secretStored: true },
    ])
    assert.ok(!reply.text.includes('SECRET'))
  } finally {
    await r.close()
  }
})

test('after a save: no verdict for a built-in provider or when neither key nor address changed', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('PUT', '/api/backends/anthropic', { token: D, body: { keyChanged: true } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { backend: { ref: 'anthropic', handle: 'Anthropic', category: 'anthropic', secretStored: false }, trial: null, keyLost: false })
    reply = await r.ask('PUT', '/api/backends/c1', { token: D, body: { keyDropped: true } })
    assert.equal(reply.body.trial, null)
    assert.equal(reply.body.keyLost, true)
    assert.equal(r.called('checkProvider'), false)
    assert.equal(r.called('providerSaved'), false)
    assert.deepEqual(r.of('clearProviderStatus'), [['anthropic'], ['c1']])
    assert.equal(r.broadcasts().length, 2)
    assert.deepEqual(r.broadcasts()[1], { topic: 'backends.changed', backends: (await r.ask('GET', '/api/backends')).body.backends })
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
      [{ remaining: 12.345, error: null }, 'fine', 'Key works. $12.35 left.'],
      [{ remaining: null, error: null }, 'fine', 'Key works.'],
      [{ error: null }, 'fine', 'Key works.'],
      [{ remaining: 0, error: 'bad_key' }, 'key_refused', 'OpenRouter refused this key.'],
      [{ remaining: 5, error: 'timeout' }, 'no_route', 'Saved. Couldn’t reach OpenRouter to check the key.'],
      [null, 'no_route', 'Saved. Couldn’t reach OpenRouter to check the key.'],
    ]
    for (const [balance, state, text] of cases) {
      r.views.set('or1', { balance })
      r.clock.t += 1000
      const reply = await r.ask('PUT', '/api/backends/or1', { token: D, body: { keyChanged: true } })
      assert.equal(reply.status, 200)
      assert.deepEqual(reply.body.trial, { condition: state, content: text, llms: null, credit: credit(balance), verifiedTime: r.clock.t })
      assert.deepEqual(reply.body.backend, { ref: 'or1', handle: 'OpenRouter', category: 'openrouter', secretStored: true, credit: credit(balance) })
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
    checkProvider: async (o: any) => ({ condition: o.apiKey === 'bad' ? 'key_refused' : 'fine', content: o.apiKey === 'bad' ? 'Refused.' : 'Works.', llms: ['m'], credit: null, verifiedTime: 9 }),
  })
  try {
    let reply = await r.ask('POST', '/api/backends', { token: D, body: { ref: 'n1', handle: 'Mine', category: 'self_hosted', endpoint: 'https://gw.example.org', secretKey: 'good', keyChanged: true } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body.trial, { condition: 'fine', content: 'Works.', llms: ['m'], credit: null, verifiedTime: 9 })
    assert.deepEqual(r.of('checkProvider')[0], [{ kind: 'custom', name: 'Mine', baseUrl: 'https://gw.example.org', apiKey: 'good' }])
    assert.equal(r.called('providerKeyRefused'), false)
    assert.equal(r.called('clearProviderStatus'), false, 'POST does not clear a status')
    assert.ok(!reply.text.includes('good'))
    reply = await r.ask('POST', '/api/backends', { token: D, body: { ref: 'n2', handle: 'Bad', category: 'self_hosted', endpoint: 'https://gw.example.org', secretKey: 'bad', addressChanged: true } })
    assert.equal(reply.body.trial.condition, 'key_refused')
    assert.deepEqual(r.of('providerKeyRefused'), [['n2', 'Refused.']])
    // A custom one with no address: no verdict.
    reply = await r.ask('POST', '/api/backends', { token: D, body: { ref: 'n3', handle: 'NoUrl', category: 'self_hosted', keyChanged: true } })
    assert.equal(reply.body.trial, null)
    assert.equal(r.of('checkProvider').length, 2)
    assert.deepEqual(r.broadcasts().map((b) => b.topic), ['backends.changed', 'backends.changed', 'backends.changed'])
  } finally {
    await r.close()
  }
})

test('editProvider’s refusals pass, and nothing is told', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('PUT', '/api/backends/zzz', { token: D, body: {} })
    assert.equal(reply.status, 404)
    assert.deepEqual(reply.body, err('backend_missing', 'That provider isn’t set up on this Mac.'))
    assert.equal(r.called('broadcast'), false)
    assert.equal((await r.ask('PUT', '/api/backends/bad.id', { token: D, body: {} })).status, 404)
    assert.equal(r.of('editProvider').length, 1)
    // A body that isn't an object is taken as {}.
    await r.ask('POST', '/api/backends', { token: D, body: [1, 2] })
    assert.deepEqual(r.of('editProvider').at(-1), [{}])
  } finally {
    await r.close()
  }
})

test('DELETE /api/backends/<id>: not found, can’t delete, deleted', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('DELETE', '/api/backends/nope', { token: D })
    assert.equal(reply.status, 404)
    assert.deepEqual(reply.body, err('backend_missing', 'That provider isn’t set up on this Mac.'))
    reply = await r.ask('DELETE', '/api/backends/anthropic', { token: D })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('built_in_stays', 'This provider can’t be deleted.'))
    assert.equal(r.called('clearProviderStatus'), false)
    reply = await r.ask('DELETE', '/api/backends/c1', { token: D })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { success: true })
    assert.deepEqual(r.of('clearProviderStatus'), [['c1']])
    assert.deepEqual(r.of('noteProviderRemoved'), [['c1']])
    await until(() => r.called('providerSaved'))
    assert.deepEqual(r.of('providerSaved'), [['c1', false]])
    assert.deepEqual(r.broadcasts(), [{ topic: 'backends.changed', backends: [{ ref: 'anthropic', handle: 'Anthropic', category: 'anthropic', secretStored: false }, { ref: 'or1', handle: 'OpenRouter', category: 'openrouter', secretStored: true }] }])
  } finally {
    await r.close()
  }
})

test('DELETE: a failing background providerSaved doesn’t change the answer', async () => {
  const r = await rig({ providerSaved: async () => { throw new Error('later') } })
  try {
    const reply = await r.ask('DELETE', '/api/backends/c1', { token: D })
    assert.deepEqual(reply.body, { success: true })
  } finally {
    await r.close()
  }
})

test('POST /api/backends/try: the order of its refusals and what it checks', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/api/backends/try', { token: D })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('unknown_category', 'Choose OpenRouter or Custom.'))
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { category: 'anthropic', endpoint: 'https://x.org' } })
    assert.deepEqual(reply.body, err('unknown_category', 'Choose OpenRouter or Custom.'))
    // The kind comes from the saved provider: anthropic isn't checkable.
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { ref: 'anthropic' } })
    assert.deepEqual(reply.body, err('unknown_category', 'Choose OpenRouter or Custom.'))
    // An unknown id with no kind: the kind is said first.
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { ref: 'ghost' } })
    assert.deepEqual(reply.body, err('unknown_category', 'Choose OpenRouter or Custom.'))
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { ref: 'ghost', category: 'self_hosted', endpoint: 'https://x.org' } })
    assert.equal(reply.status, 404)
    assert.deepEqual(reply.body, err('backend_missing', 'That provider isn’t set up on this Mac.'))
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { category: 'self_hosted', endpoint: '   ' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('endpoint_missing', 'A custom provider needs a base URL.'))
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { category: 'self_hosted', endpoint: 'ftp://x' } })
    assert.deepEqual(reply.body, err('bad_url', 'That isn’t an address.'), 'cleanBaseUrl’s refusal passes')
    // Only the wire's words are kinds: the store's `custom` is no kind on the wire.
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { category: 'custom', endpoint: 'https://x.org' } })
    assert.deepEqual(reply.body, err('unknown_category', 'Choose OpenRouter or Custom.'))
    assert.equal(r.called('checkProvider'), false)

    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { category: 'openrouter' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body.trial.echo, { kind: 'openrouter', name: null, baseUrl: 'https://openrouter.ai/api', hasKey: false })
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { category: 'self_hosted', handle: 'X', endpoint: 'https://x.org/', secretKey: ' k ' } })
    assert.deepEqual(r.of('checkProvider').at(-1), [{ kind: 'custom', name: 'X', baseUrl: 'https://x.org', apiKey: 'k' }])
    assert.deepEqual(Object.keys(reply.body), ['trial'])
    // A saved one: its kind, name and address.
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { ref: 'c1' } })
    assert.deepEqual(r.of('checkProvider').at(-1), [{ kind: 'custom', name: 'My Gateway', baseUrl: 'https://api.example.com/v1', apiKey: 'sk-custom-SAVED-SECRET' }])
    assert.ok(!reply.text.includes('SAVED-SECRET'))
    // The body's kind wins over the saved one's.
    reply = await r.ask('POST', '/api/backends/try', { token: D, body: { ref: 'c1', category: 'openrouter', handle: 'Other' } })
    assert.deepEqual((r.of('checkProvider').at(-1)![0] as any).kind, 'openrouter')
    assert.deepEqual((r.of('checkProvider').at(-1)![0] as any).name, 'Other')
    assert.equal(r.called('editProvider'), false, 'nothing saved')
  } finally {
    await r.close()
  }
})

test('POST /api/backends/<id>/try reads a balance now', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/api/backends/c1/try', { token: D })
    assert.equal(reply.status, 409)
    assert.deepEqual(reply.body, err('credit_unknown', 'This provider has no balance to read.'))
    reply = await r.ask('POST', '/api/backends/ghost/try', { token: D })
    assert.equal(reply.status, 409)
    assert.equal(r.called('checkBalance'), false)
    r.views.set('or1', { balance: { remaining: 3, error: null } })
    reply = await r.ask('POST', '/api/backends/or1/try', { token: D })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { backend: { ref: 'or1', handle: 'OpenRouter', category: 'openrouter', secretStored: true, credit: { leftOver: 3, trouble: null } } })
    assert.deepEqual(r.of('checkBalance'), [['or1', true]])
    assert.equal((await r.ask('GET', '/api/backends/or1/try', { token: D })).status, 404)
  } finally {
    await r.close()
  }
})
