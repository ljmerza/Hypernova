import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openStore, type ProviderRecord, type ProviderStatus, type ProviderBalance } from '../../src/store/core.ts'
import { setup, refuses, notInside } from './helpers.ts'

const BUILT_IN = { id: 'anthropic', name: 'Claude (your subscription)', kind: 'anthropic', baseUrl: null, apiKey: null, models: {}, builtIn: true }
const KEY = 'sk-or-v1-secret-provider-key-0001'

function custom(id: string, over: Partial<ProviderRecord> = {}): ProviderRecord {
  return { id, name: `Gateway ${id}`, kind: 'custom', baseUrl: 'https://gw.example', apiKey: null, models: {}, builtIn: false, ...over }
}

test('the built-in provider goes first in memory when the file lacks it', t => {
  const h = setup(t)
  h.put('providers.json', JSON.stringify([custom('p1'), custom('p2')]))
  const s = openStore(h.host)
  assert.deepEqual(s.listProviders().map(p => p.id), ['anthropic', 'p1', 'p2'])
  assert.deepEqual(s.findProvider('anthropic'), BUILT_IN)
  assert.equal(h.writes.filter(w => w.endsWith('providers.json')).length, 0, 'not written on open')
  s.deleteProvider('p2')
  assert.deepEqual((h.readJsonFile('providers.json') as ProviderRecord[]).map(p => p.id), ['anthropic', 'p1'])
  assert.deepEqual((h.readJsonFile('providers.json') as ProviderRecord[])[0], BUILT_IN)
})

test('the built-in record in the file is used as it is, in its place', t => {
  const h = setup(t)
  const mine = { ...BUILT_IN, name: 'My Claude', models: { default: 'claude-opus-5-5' }, extra: 1 }
  h.put('providers.json', JSON.stringify([custom('p1'), mine]))
  const s = openStore(h.host)
  assert.deepEqual(s.listProviders().map(p => p.id), ['p1', 'anthropic'])
  assert.deepEqual(s.getProvider(null), mine)
})

test('getProvider for subscription ids and for a deleted id', t => {
  const h = setup(t)
  h.put('providers.json', JSON.stringify([custom('p1')]))
  const s = openStore(h.host)
  for (const id of [null, undefined, '', 'anthropic']) {
    assert.equal(s.getProvider(id).id, 'anthropic', String(id))
    assert.equal(s.isSubscription(id), true)
    assert.equal(s.providerRemoved(id), false)
    assert.equal(s.useProvider(id).id, 'anthropic')
  }
  assert.equal(s.getProvider('p1').id, 'p1')
  assert.equal(s.isSubscription('p1'), false)
  assert.equal(s.providerRemoved('p1'), false)

  const gone = s.getProvider('gone')
  assert.deepEqual(gone, { id: 'gone', name: 'Removed provider', kind: 'custom', baseUrl: null, apiKey: null, models: {}, builtIn: false, removed: true })
  assert.equal(s.isSubscription('gone'), false, 'a stand-in is never the subscription')
  assert.equal(s.providerRemoved('gone'), true)
  assert.equal(s.findProvider('gone'), null)
  assert.equal(s.findProvider('p1')?.id, 'p1')
  assert.equal(s.listProviders().length, 2, 'stand-in never stored')
  refuses(() => s.useProvider('gone'), 404, 'no_provider', 'That provider was removed. Pick another one.')
})

test('listProviders: no keys, no paid, hasKey, status and balance only for configured ones', t => {
  const h = setup(t)
  h.put('providers.json', JSON.stringify([
    custom('p1', { apiKey: KEY, paid: true, note: 'kept' } as Partial<ProviderRecord>),
    custom('p2', { apiKey: '' }),
  ]))
  const s = openStore(h.host)
  const before = s.listProviders()
  assert.deepEqual(before.map(p => [p.id, p.status, p.balance]), [['anthropic', null, null], ['p1', null, null], ['p2', null, null]])

  const status: ProviderStatus = { state: 'no_credit', text: 'Out of credit', since: 1, resetsAt: null, budget: false }
  const balance: ProviderBalance = { remaining: 3, usedToday: 1, freeLeft: null, freeLimit: null, checkedAt: 2, error: null }
  const asked: string[] = []
  s.providerStatusSource(() => { throw new Error('replaced, must not be called') })
  s.providerStatusSource(id => { asked.push(id); return id === 'p1' ? status : null })
  s.providerBalanceSource(id => (id === 'p2' || id === 'anthropic' ? balance : null))

  const list = s.listProviders()
  assert.ok(!asked.includes('anthropic'), 'the built-in one is not asked')
  const [a, p1, p2] = list as [typeof list[0], typeof list[0], typeof list[0]]
  assert.deepEqual(a, { id: 'anthropic', name: 'Claude (your subscription)', kind: 'anthropic', baseUrl: null, models: {}, builtIn: true, hasKey: false, status: null, balance: null })
  assert.equal(p1.hasKey, true)
  assert.deepEqual(p1.status, status)
  assert.equal(p1.balance, null)
  assert.equal((p1 as Record<string, unknown>).note, 'kept')
  assert.equal(p2.hasKey, false)
  assert.equal(p2.status, null)
  assert.deepEqual(p2.balance, balance)
  for (const p of list) {
    assert.ok(!('apiKey' in p), 'no apiKey field')
    assert.ok(!('paid' in p), 'no paid field')
  }
  notInside(JSON.stringify(list), KEY, 'provider key in listProviders')
  // the list is a copy
  ;(list[1]!.models as Record<string, string>).default = 'changed'
  assert.equal(s.findProvider('p1')!.models.default, undefined)
  // paid stays in the file until the record is next edited
  s.deleteProvider('p2')
  assert.equal((h.readJsonFile('providers.json') as Record<string, unknown>[])[1]!.paid, true)
})

test('deleteProvider', t => {
  const h = setup(t)
  h.put('providers.json', JSON.stringify([custom('p1')]))
  const s = openStore(h.host)
  const before = h.writes.length
  assert.equal(s.deleteProvider('anthropic'), false)
  assert.equal(s.deleteProvider('nope'), false)
  assert.equal(h.writes.length, before, 'refusals write nothing')
  assert.equal(s.deleteProvider('p1'), true)
  assert.equal(s.providerRemoved('p1'), true)
  assert.equal(s.getProvider('p1').removed, true)
  assert.deepEqual(h.readJsonFile('providers.json'), [BUILT_IN])
})

test('a removed flag is never saved', t => {
  const h = setup(t)
  h.put('providers.json', JSON.stringify([{ ...custom('p1'), removed: true }]))
  const s = openStore(h.host)
  assert.equal(s.findProvider('p1')?.removed, undefined)
  s.saveProvider({ kind: 'custom', baseUrl: 'https://b.example' })
  for (const p of h.readJsonFile('providers.json') as Record<string, unknown>[]) assert.ok(!('removed' in p))
})
