import assert from 'node:assert/strict'
import { test } from 'node:test'
import { openProviderCheck } from '../../src/providers/check.ts'
import type { ProviderKind } from '../../src/providers/contract.ts'
import { assertClean, guard, json, keyFor, logSink, namedError, secret, standInFetch, text, type Answer } from './helpers.ts'

guard()

const OR_BASE = 'https://openrouter.ai/api'
const OR_KEY = keyFor('sk-or-check-111', `${OR_BASE}/v1/key`)
const GW_BASE = 'https://gw.example.com/anthropic'
const GW_KEY = keyFor('sk-gw-check-222', `${GW_BASE}/v1/models`)
const LABEL = secret('my key label 42')

function setup(answer: Answer) {
  const sink = logSink()
  const fetch = standInFetch(() => answer)
  const { checkProvider } = openProviderCheck({ fetch, log: sink.log })   // taken off the object
  return { fetch, sink, checkProvider }
}

const orKeyBody = { data: { label: LABEL, limit: 10, limit_remaining: 4.2, usage_daily: 0.31, free_model_daily_requests: { used: 13, limit: 50, remaining: 37 }, effective_budget: null } }

test('OpenRouter: reads {baseUrl}/v1/key with Bearer and no redirect; fine with the credit', async () => {
  const { fetch, checkProvider } = setup(() => json(200, orKeyBody))
  const r = await checkProvider({ kind: 'openrouter', name: '  ', baseUrl: OR_BASE, apiKey: OR_KEY }, 77)
  assert.equal(fetch.calls.length, 1)
  const c = fetch.calls[0]!
  assert.equal(c.url.href, `${OR_BASE}/v1/key`)
  assert.equal(c.init.redirect, 'error')
  assert.equal(c.init.method, 'GET')
  assert.ok(c.init.signal instanceof AbortSignal)
  assert.deepEqual(c.headers, { accept: 'application/json', authorization: `Bearer ${OR_KEY}` })
  assert.deepEqual(r, {
    condition: 'fine', content: 'Key works. $4.20 left.', llms: null,
    credit: { leftOver: 4.2, spentToday: 0.31, freeRemaining: 37, freeCap: 50, verifiedTime: 77, trouble: null }, verifiedTime: 77,
  })
  assertClean(r)
})

test('OpenRouter: no key is key_refused at once, nothing sent', async () => {
  for (const apiKey of [null, '', '   ']) {
    const { fetch, checkProvider } = setup(() => json(200, orKeyBody))
    const r = await checkProvider({ kind: 'openrouter', baseUrl: OR_BASE, apiKey }, 1)
    assert.equal(fetch.calls.length, 0)
    assert.deepEqual(r, { condition: 'key_refused', content: 'OpenRouter refused this key.', llms: null, credit: null, verifiedTime: 1 })
  }
})

test('OpenRouter: 2xx without a balance shape is nothing_there; fine with unknown leftOver says Key works.', async () => {
  let r = await setup(() => json(200, { data: [] })).checkProvider({ kind: 'openrouter', baseUrl: OR_BASE, apiKey: OR_KEY }, 1)
  assert.equal(r.condition, 'nothing_there')
  assert.equal(r.content, 'Something answers there, but not as an Anthropic-compatible API. Check the address.')
  assert.equal(r.credit, null)
  r = await setup(() => text(200)).checkProvider({ kind: 'openrouter', baseUrl: OR_BASE, apiKey: OR_KEY }, 1)
  assert.equal(r.condition, 'nothing_there')
  r = await setup(() => json(200, { data: { limit_remaining: null, label: LABEL } })).checkProvider({ kind: 'openrouter', baseUrl: OR_BASE, apiKey: OR_KEY }, 3)
  assert.equal(r.condition, 'fine')
  assert.equal(r.content, 'Key works.')
  assert.equal(r.credit?.leftOver, null)
  assertClean(r)
})

test('custom: /v1/models with the key both ways and the version; models listed', async () => {
  const { fetch, checkProvider } = setup(() => json(200, { data: [{ id: 'gateway-large' }, { id: 'gateway-small' }] }))
  const r = await checkProvider({ kind: 'custom', name: 'Gate', baseUrl: GW_BASE, apiKey: GW_KEY }, 1800000000000)
  const c = fetch.calls[0]!
  assert.equal(c.url.href, `${GW_BASE}/v1/models`)
  assert.equal(c.init.redirect, 'error')
  assert.deepEqual(c.headers, { accept: 'application/json', authorization: `Bearer ${GW_KEY}`, 'x-api-key': GW_KEY, 'anthropic-version': '2023-06-01' })
  // Exactly the server's fixture.
  assert.deepEqual({ trial: r }, { trial: { condition: 'fine', content: 'Key works. 2 models.', llms: ['gateway-large', 'gateway-small'], credit: null, verifiedTime: 1800000000000 } })
})

test('custom: no key sends none of the three headers', async () => {
  for (const kind of ['custom', 'anthropic'] as ProviderKind[]) {
    const { fetch, checkProvider } = setup(() => json(200, { data: [{ id: 'one' }] }))
    const r = await checkProvider({ kind, baseUrl: 'http://localhost:4000', apiKey: null }, 1)
    assert.deepEqual(fetch.calls[0]!.headers, { accept: 'application/json' })
    assert.equal(fetch.calls[0]!.url.href, 'http://localhost:4000/v1/models')
    assert.equal(r.content, 'Key works. 1 model.')
  }
})

test('custom: 2xx with no models or no JSON is fine with []', async () => {
  let r = await setup(() => text(200)).checkProvider({ kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }, 1)
  assert.deepEqual([r.condition, r.content, r.llms], ['fine', 'Key works.', []])
  r = await setup(() => new Response(null, { status: 204 })).checkProvider({ kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }, 1)
  assert.deepEqual([r.condition, r.llms], ['fine', []])
})

test('the URL: base path kept, query and fragment dropped; not a URL or a bad one is no_route with nothing sent', async () => {
  const base = 'https://gw2.example.com/a/b?x=1#frag'
  const key = keyFor('sk-gw2-333', 'https://gw2.example.com/a/b/v1/models')
  const ok = setup(() => json(200, { data: [] }))
  await ok.checkProvider({ kind: 'custom', baseUrl: base, apiKey: key }, 1)
  assert.equal(ok.fetch.calls[0]!.url.href, 'https://gw2.example.com/a/b/v1/models')
  for (const baseUrl of ['not a url', '', 'ftp://gw.example.com', 'https://user:pw@gw.example.com', 'https://user@gw.example.com', 'file:///etc', 'javascript:alert(1)']) {
    const s = setup(() => json(200, { data: [] }))
    const r = await s.checkProvider({ kind: 'custom', baseUrl, apiKey: GW_KEY }, 9)
    assert.equal(s.fetch.calls.length, 0, baseUrl)
    assert.deepEqual(r, { condition: 'no_route', content: 'Nothing answers at this address.', llms: null, credit: null, verifiedTime: 9 })
    const o = setup(() => json(200, orKeyBody))
    assert.equal((await o.checkProvider({ kind: 'openrouter', baseUrl, apiKey: OR_KEY }, 9)).condition, 'no_route')
    assert.equal(o.fetch.calls.length, 0)
  }
})

const statusRows: [number, string, string][] = [
  [401, 'key_refused', 'Gate refused this key.'],
  [403, 'key_refused', 'Gate refused this key.'],
  [402, 'credit_out', 'Gate is out of credits.'],
  [429, 'capped', 'Gate is rate limiting this key. Try again in a minute.'],
  [404, 'nothing_there', 'Something answers there, but not as an Anthropic-compatible API. Check the address.'],
  [405, 'nothing_there', 'Something answers there, but not as an Anthropic-compatible API. Check the address.'],
  [500, 'no_route', 'Nothing answers at this address.'],
  [302, 'no_route', 'Nothing answers at this address.'],
]

test('every answer row, both kinds', async () => {
  for (const [status, state, words] of statusRows) {
    for (const kind of ['custom', 'openrouter'] as ProviderKind[]) {
      const s = setup(() => json(status, { error: { message: LABEL } }))
      const key = kind === 'openrouter' ? OR_KEY : GW_KEY
      const r = await s.checkProvider({ kind, name: ' Gate ', baseUrl: kind === 'openrouter' ? OR_BASE : GW_BASE, apiKey: key }, 4)
      assert.deepEqual(r, { condition: state, content: words, llms: null, credit: null, verifiedTime: 4 }, `${status} ${kind}`)
      if (state === 'no_route') assert.deepEqual(s.sink.lines, [`provider check: answered ${status}`])
      else assert.deepEqual(s.sink.lines, [])
    }
  }
})

test('names: none given is OpenRouter or The provider', async () => {
  const r1 = await setup(() => json(401, {})).checkProvider({ kind: 'openrouter', name: null, baseUrl: OR_BASE, apiKey: OR_KEY })
  assert.equal(r1.content, 'OpenRouter refused this key.')
  const r2 = await setup(() => json(401, {})).checkProvider({ kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY })
  assert.equal(r2.content, 'The provider refused this key.')
  const r3 = await setup(() => json(402, {})).checkProvider({ kind: 'custom', name: 'My Gate', baseUrl: GW_BASE, apiKey: GW_KEY })
  assert.equal(r3.content, 'My Gate is out of credits.')
  assert.ok(Math.abs(r3.verifiedTime - Date.now()) < 5000)
})

test('fetch throws (timeout, redirect refused): no_route, the error name only logged', async () => {
  for (const name of ['TimeoutError', 'TypeError', 'AbortError']) {
    const s = setup(namedError(name))
    const r = await s.checkProvider({ kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }, 2)
    assert.equal(r.condition, 'no_route')
    assert.equal(r.content, 'Nothing answers at this address.')
    assert.deepEqual(s.sink.lines, [`provider check: unreachable ${name}`])
  }
  // A thrown thing whose name carries a secret: logged as a plain Error.
  const odd = namedError(`x ${GW_KEY}`)
  const s = setup(odd)
  await s.checkProvider({ kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }, 2)
  assert.deepEqual(s.sink.lines, ['provider check: unreachable Error'])
})

test('a redirect is never followed: the key never reaches the other address', async () => {
  // A stand-in of fetch with redirect: 'error': a 3xx answer is a TypeError, the target never asked.
  const s = setup(() => namedError('TypeError'))
  const r = await s.checkProvider({ kind: 'openrouter', baseUrl: OR_BASE, apiKey: OR_KEY }, 1)
  assert.equal(r.condition, 'no_route')
  assert.equal(s.fetch.calls.length, 1)
  assert.equal(s.fetch.calls[0]!.init.redirect, 'error')
})

test('never throws: a failing log or fetch and odd input still answer', async () => {
  const fetch = standInFetch(() => namedError('TypeError'))
  const { checkProvider } = openProviderCheck({ fetch, log: () => { throw new Error('log down') } })
  const r = await checkProvider({ kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }, 3)
  assert.equal(r.condition, 'no_route')
  const r2 = await checkProvider({ kind: 'custom', baseUrl: undefined as unknown as string, apiKey: null }, 3)
  assert.equal(r2.condition, 'no_route')
})
