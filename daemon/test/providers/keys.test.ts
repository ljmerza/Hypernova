import assert from 'node:assert/strict'
import { test } from 'node:test'
import { llmIds, readKeyInfo } from '../../src/providers/keys.ts'
import { assertClean, guard, secret } from './helpers.ts'

guard()

test('parseKey: the full answer gives numbers only, label left behind', () => {
  const label = secret('secret label')
  const body = { data: { label, limit: 10, limit_remaining: 4.2, usage_daily: 0.31, free_model_daily_requests: { used: 13, limit: 50, remaining: 37 }, effective_budget: null } }
  const r = readKeyInfo(body, 5)
  assert.deepEqual(r, { leftOver: 4.2, spentToday: 0.31, freeRemaining: 37, freeCap: 50, verifiedTime: 5, trouble: null })
  assertClean(r)
  assert.deepEqual(Object.keys(r!).sort(), ['freeCap', 'freeRemaining', 'leftOver', 'spentToday', 'trouble', 'verifiedTime'])
})

test('parseKey: the effective budget comes before limit_remaining', () => {
  assert.equal(readKeyInfo({ data: { limit_remaining: 9, effective_budget: { remaining_usd: 1.5 } } })?.leftOver, 1.5)
})

test('parseKey: a key with no cap claims nothing', () => {
  const r = readKeyInfo({ data: { limit_remaining: null, usage_daily: 2 } }, 1)
  assert.equal(r?.leftOver, null)
  assert.equal(r?.spentToday, 2)
  assert.equal(r?.freeRemaining, null)
  assert.equal(r?.freeCap, null)
})

test('parseKey: not that shape gives null', () => {
  for (const b of [{ nope: 1 }, null, { data: [] }, undefined, 'x', 3, [], { data: null }, { data: 'x' }]) assert.equal(readKeyInfo(b), null)
})

test('parseKey: rounding and bounds', () => {
  const r = readKeyInfo({ data: { limit_remaining: 1.234567, usage_daily: 0.000049, free_model_daily_requests: { limit: 50.9, remaining: -1 }, effective_budget: { remaining_usd: 'x' } } }, 0)
  assert.equal(r?.leftOver, 1.2346)
  assert.equal(r?.spentToday, 0)
  assert.equal(r?.freeRemaining, null)
  assert.equal(r?.freeCap, 50)
  assert.equal(readKeyInfo({ data: { limit_remaining: Infinity } })?.leftOver, null)
  assert.equal(readKeyInfo({ data: { limit_remaining: '4' } })?.leftOver, null)
})

test('parseKey: now defaults to the clock', () => {
  const before = Date.now()
  const r = readKeyInfo({ data: {} })
  assert.ok(r && r.verifiedTime >= before && r.verifiedTime <= Date.now())
})

test('modelIds: the rows', () => {
  assert.deepEqual(llmIds({ data: [{ id: 'a b' }, { id: '' }, {}, { id: 'ok' }] }), ['ok'])
  assert.deepEqual(llmIds({ data: [{ id: 'local/coder' }, { id: 'local/chat' }, { id: 'local/coder' }] }), ['local/coder', 'local/chat'])
  assert.deepEqual(llmIds(null), [])
})

test('modelIds: limits and odd shapes', () => {
  assert.deepEqual(llmIds({ data: 'x' }), [])
  assert.deepEqual(llmIds([{ id: 'a' }]), [])
  assert.deepEqual(llmIds({ data: [null, 3, 'a', { id: 7 }, { id: ' ' }, { id: 'x'.repeat(121) }, { id: 'y'.repeat(120) }] }), ['y'.repeat(120)])
  const many = { data: Array.from({ length: 80 }, (_, i) => ({ id: `m${i}` })) }
  const ids = llmIds(many)
  assert.equal(ids.length, 50)
  assert.equal(ids[49], 'm49')
})
