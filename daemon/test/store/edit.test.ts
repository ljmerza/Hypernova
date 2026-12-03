import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openStore, OPENROUTER_BASE, type ProviderRecord, type Store } from '../../src/store/core.ts'
import { setup, refuses, sameSecret } from './helpers.ts'
import type { TestHost } from './host.ts'

const KEY_A = 'sk-test-key-aaaaaaaaaaaaaaaa'
const KEY_B = 'sk-test-key-bbbbbbbbbbbbbbbb'
const B64URL6 = /^[A-Za-z0-9_-]{8}$/

function fresh(t: Parameters<typeof setup>[0], machine = 'server'): { h: TestHost; s: Store } {
  const h = setup(t, { machine })
  return { h, s: openStore(h.host) }
}

const fileList = (h: TestHost) => h.readJsonFile('providers.json') as ProviderRecord[]

test('adding a custom provider', t => {
  const { h, s } = fresh(t)
  const r = s.editProvider({ kind: 'custom', name: '  My   Gateway ', baseUrl: 'https://gw.example/v1/messages', apiKey: `  ${KEY_A}\n`, models: { default: ' m1 ', opus: '', bogus: 'x' } as never })
  assert.match(r.provider.id, B64URL6)
  assert.equal(r.provider.name, 'My Gateway')
  assert.equal(r.provider.baseUrl, 'https://gw.example')
  sameSecret(r.provider.apiKey, KEY_A, 'key stored trimmed')
  assert.deepEqual(r.provider.models, { default: 'm1' })
  assert.equal(r.provider.builtIn, false)
  assert.deepEqual(Object.keys(r.provider).sort(), ['apiKey', 'baseUrl', 'builtIn', 'id', 'kind', 'models', 'name'])
  assert.equal(r.addressChanged, true)
  assert.equal(r.keyChanged, true)
  assert.equal(r.keyDropped, false)
  assert.deepEqual(fileList(h).map(p => p.id), ['anthropic', r.provider.id])
  assert.equal(h.mode('providers.json'), 0o600)
  assert.equal(s.findProvider(r.provider.id), r.provider)
})

test('adding without a key: keyChanged false; saveProvider returns the record', t => {
  const { s } = fresh(t)
  const r = s.editProvider({ kind: 'custom', baseUrl: 'https://gw.example' })
  assert.equal(r.keyChanged, false)
  assert.equal(r.provider.apiKey, null)
  assert.equal(r.provider.name, 'Provider')
  assert.deepEqual(r.provider.models, {})
  const p = s.saveProvider({ kind: 'openrouter' })
  assert.equal(p.kind, 'openrouter')
  assert.equal(p.baseUrl, OPENROUTER_BASE)
  assert.equal(p.name, 'Provider 2')
})

test('refusals with codes and exact messages, in order, writing nothing', t => {
  const { h, s } = fresh(t, 'Mac')
  const p = s.saveProvider({ kind: 'custom', name: 'G', baseUrl: 'https://gw.example', apiKey: KEY_A })
  const before = h.writes.length
  const list = JSON.stringify(s.listProviders())

  refuses(() => s.editProvider({ kind: 'custom' }, 'nope'), 404, 'no_provider', 'That provider isn’t set up on this Mac.')
  // 404 comes before the kind check
  refuses(() => s.editProvider({ kind: 'bogus' as never }, 'nope'), 404, 'no_provider', 'That provider isn’t set up on this Mac.')
  refuses(() => s.editProvider({}), 400, 'bad_kind', 'Choose OpenRouter or Custom.')
  refuses(() => s.editProvider({ kind: 'anthropic' }), 400, 'bad_kind', 'Choose OpenRouter or Custom.')
  refuses(() => s.editProvider({ kind: 'bogus' as never, baseUrl: 'nope' }), 400, 'bad_kind', 'Choose OpenRouter or Custom.')
  refuses(() => s.editProvider({ kind: 'custom' }), 400, 'missing_url', 'A custom provider needs a base URL.')
  refuses(() => s.editProvider({ kind: 'custom', baseUrl: '   ' }), 400, 'missing_url', 'A custom provider needs a base URL.')
  refuses(() => s.editProvider({ kind: 'custom', baseUrl: 'gw.example', apiKey: 'bad key', name: 'x'.repeat(41) }), 400, 'bad_url', 'That isn’t a web address, like https://example.com/api.')
  refuses(() => s.editProvider({ kind: 'custom', baseUrl: 'http://gw.example', apiKey: 'bad key' }), 400, 'insecure_url', 'The key would travel unencrypted. Use the https:// address.')
  refuses(() => s.editProvider({ kind: 'custom', baseUrl: 'https://gw.example', apiKey: 'bad key', name: 'x'.repeat(41) }), 400, 'bad_key_format', 'That key has characters a key can’t have. Copy it again.')
  refuses(() => s.editProvider({ kind: 'custom', baseUrl: 'https://gw.example', name: 'x'.repeat(41) }), 400, 'bad_name', 'A name of 40 characters at most.')

  // on a change too
  refuses(() => s.editProvider({ baseUrl: 'http://203.0.113.5/api' }, p.id), 400, 'insecure_url', 'The key would travel unencrypted. Use the https:// address.')
  refuses(() => s.editProvider({ kind: 'anthropic' }, p.id), 400, 'bad_kind', 'Choose OpenRouter or Custom.')
  refuses(() => s.editProvider({ name: 'y'.repeat(41) }, p.id), 400, 'bad_name', 'A name of 40 characters at most.')
  refuses(() => s.editProvider({ apiKey: 'é' }, p.id), 400, 'bad_key_format', 'That key has characters a key can’t have. Copy it again.')

  assert.equal(h.writes.length, before, 'no refusal wrote anything')
  assert.equal(JSON.stringify(s.listProviders()), list, 'no refusal changed anything')
})

test('the machine word comes from the host', t => {
  const { s } = fresh(t, 'server')
  refuses(() => s.editProvider({}, 'x'), 404, 'no_provider', 'That provider isn’t set up on this server.')
})

test('openrouter turned custom keeps its existing address', t => {
  const { s } = fresh(t)
  const p = s.saveProvider({ kind: 'openrouter' })
  // the stored address belongs to openrouter but a custom keeps the existing address
  const r = s.editProvider({ kind: 'custom' }, p.id)
  assert.equal(r.provider.baseUrl, OPENROUTER_BASE)
  assert.equal(r.provider.kind, 'custom')
})

test('same host, another path: the key is kept', t => {
  const { s } = fresh(t)
  const p = s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example/a', apiKey: KEY_A })
  const r = s.editProvider({ baseUrl: 'https://GW.example/b/v1' }, p.id)
  assert.equal(r.provider.baseUrl, 'https://gw.example/b')
  sameSecret(r.provider.apiKey, KEY_A, 'key kept')
  assert.equal(r.keyDropped, false)
  assert.equal(r.addressChanged, true)
  assert.equal(r.keyChanged, false)
})

test('another host without a key: the key is dropped and it says so', t => {
  const { h, s } = fresh(t)
  const p = s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example', apiKey: KEY_A })
  const r = s.editProvider({ baseUrl: 'https://evil.example' }, p.id)
  assert.equal(r.keyDropped, true)
  assert.equal(r.provider.apiKey, null)
  assert.equal(r.addressChanged, true)
  assert.equal(r.keyChanged, false)
  assert.ok(!h.read('providers.json').includes(KEY_A), 'the dropped key is gone from the file')
})

test('another port is another host', t => {
  const { s } = fresh(t)
  const p = s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example', apiKey: KEY_A })
  const r = s.editProvider({ baseUrl: 'https://gw.example:8443' }, p.id)
  assert.equal(r.keyDropped, true)
  assert.equal(r.provider.apiKey, null)
})

test('another host with a new key keeps the new key', t => {
  const { s } = fresh(t)
  const p = s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example', apiKey: KEY_A })
  const r = s.editProvider({ baseUrl: 'https://other.example', apiKey: KEY_B }, p.id)
  assert.equal(r.keyDropped, false)
  sameSecret(r.provider.apiKey, KEY_B, 'new key')
  assert.equal(r.keyChanged, true)
})

test('another host with no old key: nothing dropped', t => {
  const { s } = fresh(t)
  const p = s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example' })
  const r = s.editProvider({ baseUrl: 'https://other.example' }, p.id)
  assert.equal(r.keyDropped, false)
})

test('addressChanged and keyChanged on a change', t => {
  const { s } = fresh(t)
  const p = s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example', apiKey: KEY_A })
  let r = s.editProvider({ name: 'Renamed' }, p.id)
  assert.equal(r.addressChanged, false)
  assert.equal(r.keyChanged, false)
  assert.equal(r.provider.baseUrl, 'https://gw.example')
  r = s.editProvider({ baseUrl: 'https://gw.example/v1/' }, p.id)
  assert.equal(r.addressChanged, false, 'cleans to the same text')
  r = s.editProvider({ apiKey: KEY_A }, p.id)
  assert.equal(r.keyChanged, false, 'same key')
  r = s.editProvider({ apiKey: KEY_B }, p.id)
  assert.equal(r.keyChanged, true)
  r = s.editProvider({ apiKey: '   ' }, p.id)
  assert.equal(r.keyChanged, false, 'blank means no new key')
  sameSecret(r.provider.apiKey, KEY_B, 'blank keeps the key')
  r = s.editProvider({ apiKey: null }, p.id)
  sameSecret(r.provider.apiKey, KEY_B, 'null keeps the key')
})

test('OpenRouter addresses', t => {
  const { s } = fresh(t)
  const p = s.saveProvider({ kind: 'openrouter', name: 'OR', apiKey: KEY_A })
  assert.equal(p.baseUrl, OPENROUTER_BASE)
  // an openrouter one with its own address keeps it when none is given
  const q = s.saveProvider({ kind: 'openrouter', baseUrl: 'https://proxy.example/api/v1' })
  assert.equal(s.saveProvider({ name: 'Q' }, q.id).baseUrl, 'https://proxy.example/api')
  // a custom one turned openrouter gets OPENROUTER_URL, and its key moves host so is dropped
  const c = s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example', apiKey: KEY_A })
  const r = s.editProvider({ kind: 'openrouter' }, c.id)
  assert.equal(r.provider.baseUrl, OPENROUTER_BASE)
  assert.equal(r.keyDropped, true)
})

test('the built-in record changes only its models', t => {
  const { h, s } = fresh(t)
  const r = s.editProvider({ kind: 'custom', name: 'Hacked', baseUrl: 'https://evil.example', apiKey: KEY_A, builtIn: false, models: { default: ' claude-opus-5-5 ', haiku: '  ', extra: 'x' } as never }, 'anthropic')
  assert.deepEqual(r, {
    provider: { id: 'anthropic', name: 'Claude (your subscription)', kind: 'anthropic', baseUrl: null, apiKey: null, models: { default: 'claude-opus-5-5' }, builtIn: true },
    keyDropped: false, addressChanged: false, keyChanged: false,
  })
  assert.equal(r.provider, s.getProvider(null))
  assert.deepEqual(fileList(h)[0], r.provider)
  // models absent: kept
  s.editProvider({ name: 'x' }, 'anthropic')
  assert.deepEqual(s.getProvider('anthropic').models, { default: 'claude-opus-5-5' })
  // bad values on the built-in are not checked at all
  s.editProvider({ kind: 'bogus' as never, baseUrl: 'ftp://x', apiKey: 'a b', name: 'z'.repeat(99) }, 'anthropic')
  assert.equal(s.getProvider('anthropic').name, 'Claude (your subscription)')
})

test('models cleaned; absent keeps the old ones', t => {
  const { s } = fresh(t)
  const p = s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example', models: { default: ' a ', opus: ' b', sonnet: 7, haiku: '\n', x: 'y' } as never })
  assert.deepEqual(p.models, { default: 'a', opus: 'b' })
  assert.deepEqual(s.saveProvider({ name: 'n' }, p.id).models, { default: 'a', opus: 'b' })
  assert.deepEqual(s.saveProvider({ models: { haiku: 'h' } }, p.id).models, { haiku: 'h' })
  assert.deepEqual(s.saveProvider({ models: 'nonsense' as never }, p.id).models, {})
})

test('an edited record moves to the end, keeps its id, drops old extra fields', t => {
  const { h, s } = fresh(t)
  const a = s.saveProvider({ kind: 'custom', name: 'A', baseUrl: 'https://a.example' })
  const b = s.saveProvider({ kind: 'custom', name: 'B', baseUrl: 'https://b.example' })
  const c = s.saveProvider({ kind: 'custom', name: 'C', baseUrl: 'https://c.example' })
  s.saveProvider({ name: 'A2' }, a.id)
  assert.deepEqual(s.listProviders().map(p => p.id), ['anthropic', b.id, c.id, a.id])
  assert.deepEqual(fileList(h).map(p => p.id), ['anthropic', b.id, c.id, a.id])
  assert.equal(s.findProvider(a.id)?.name, 'A2')
})

test('editing a record from the file drops its paid field and unknown fields', t => {
  const h = setup(t)
  h.put('providers.json', JSON.stringify([{ id: 'p1', name: 'P', kind: 'custom', baseUrl: 'https://p.example', apiKey: null, models: {}, builtIn: false, paid: true, x: 1 }]))
  const s = openStore(h.host)
  const r = s.saveProvider({ name: 'P' }, 'p1')
  assert.deepEqual(Object.keys(r).sort(), ['apiKey', 'baseUrl', 'builtIn', 'id', 'kind', 'models', 'name'])
})

test('unique names', t => {
  const { s } = fresh(t)
  const add = (name: unknown) => s.saveProvider({ kind: 'openrouter', name: name as string }).name
  assert.equal(add('OpenRouter'), 'OpenRouter')
  assert.equal(add('OpenRouter'), 'OpenRouter 2')
  assert.equal(add('openrouter'), 'openrouter 3', 'case ignored')
  assert.equal(add('OPENROUTER 2'), 'OPENROUTER 2 2')
  assert.equal(add('claude (YOUR subscription)'), 'claude (YOUR subscription) 2', 'the built-in name counts')
  assert.equal(add(undefined), 'Provider')
  assert.equal(add('   '), 'Provider 2')
  assert.equal(add(42), 'Provider 3')
  assert.equal(add(' a \t\n b '), 'a b')

  const forty = 'N'.repeat(40)
  assert.equal(add(forty), forty)
  const second = add(forty)
  assert.equal(second, `${'N'.repeat(38)} 2`)
  assert.equal(second.length, 40)
  assert.equal(add(forty), `${'N'.repeat(38)} 3`)
  assert.equal(add(`${'M'.repeat(35)}      ${'M'.repeat(4)}`), `${'M'.repeat(35)} ${'M'.repeat(4)}`, 'whitespace collapsed before the limit')

  const p = s.saveProvider({ kind: 'custom', name: 'Mine', baseUrl: 'https://m.example' })
  assert.equal(s.saveProvider({ name: 'Mine' }, p.id).name, 'Mine', 'renaming to its own name keeps it')
  assert.equal(s.saveProvider({ name: 'MINE' }, p.id).name, 'MINE', 'its own name in another case')
  assert.equal(s.saveProvider({}, p.id).name, 'MINE', 'no name keeps the existing one')
  assert.equal(s.saveProvider({ name: 'OpenRouter' }, p.id).name, 'OpenRouter 4')
  refuses(() => add('x'.repeat(41)), 400, 'bad_name', 'A name of 40 characters at most.')
})

test('unique names past 9 cut one more character', t => {
  const { s } = fresh(t)
  const forty = 'Z'.repeat(40)
  const names = Array.from({ length: 11 }, () => s.saveProvider({ kind: 'openrouter', name: forty }).name)
  assert.equal(names[8], `${'Z'.repeat(38)} 9`)
  assert.equal(names[9], `${'Z'.repeat(37)} 10`)
  assert.equal(names[10], `${'Z'.repeat(37)} 11`)
})

test('a failed write leaves providers as they were', t => {
  const { h, s } = fresh(t)
  const p = s.saveProvider({ kind: 'custom', name: 'P', baseUrl: 'https://p.example' })
  h.failWrites.on = true
  assert.throws(() => s.saveProvider({ kind: 'openrouter' }), /disk full/)
  assert.throws(() => s.saveProvider({ name: 'Q' }, p.id), /disk full/)
  assert.throws(() => s.saveProvider({ models: { default: 'x' } }, 'anthropic'), /disk full/)
  assert.throws(() => s.deleteProvider(p.id), /disk full/)
  assert.deepEqual(s.listProviders().map(x => [x.id, x.name]), [['anthropic', 'Claude (your subscription)'], [p.id, 'P']])
  assert.deepEqual(s.getProvider(null).models, {})
})
