import assert from 'node:assert/strict'
import { test } from 'node:test'
import { modelIds, parseKey } from '../../src/providers/keys.ts'
import { assertClean, guard, secret } from './helpers.ts'

guard()

test('parseKey: the full answer gives numbers only, label left behind', () => {
  const label = secret('secret label')
  const body = { data: { label, limit: 10, limit_remaining: 4.2, usage_daily: 0.31, free_model_daily_requests: { used: 13, limit: 50, remaining: 37 }, effective_budget: null } }
  const r = parseKey(body, 5)
  assert.deepEqual(r, { remaining: 4.2, usedToday: 0.31, freeLeft: 37, freeLimit: 50, checkedAt: 5, error: null })
  assertClean(r)
  assert.deepEqual(Object.keys(r!).sort(), ['checkedAt', 'error', 'freeLeft', 'freeLimit', 'remaining', 'usedToday'])
})

test('parseKey: the effective budget comes before limit_remaining', () => {
  assert.equal(parseKey({ data: { limit_remaining: 9, effective_budget: { remaining_usd: 1.5 } } })?.remaining, 1.5)
})

test('parseKey: a key with no cap claims nothing', () => {
  const r = parseKey({ data: { limit_remaining: null, usage_daily: 2 } }, 1)
  assert.equal(r?.remaining, null)
  assert.equal(r?.usedToday, 2)
  assert.equal(r?.freeLeft, null)
  assert.equal(r?.freeLimit, null)
})

test('parseKey: not that shape gives null', () => {
  for (const b of [{ nope: 1 }, null, { data: [] }, undefined, 'x', 3, [], { data: null }, { data: 'x' }]) assert.equal(parseKey(b), null)
})

test('parseKey: rounding and bounds', () => {
  const r = parseKey({ data: { limit_remaining: 1.234567, usage_daily: 0.000049, free_model_daily_requests: { limit: 50.9, remaining: -1 }, effective_budget: { remaining_usd: 'x' } } }, 0)
  assert.equal(r?.remaining, 1.2346)
  assert.equal(r?.usedToday, 0)
  assert.equal(r?.freeLeft, null)
  assert.equal(r?.freeLimit, 50)
  assert.equal(parseKey({ data: { limit_remaining: Infinity } })?.remaining, null)
  assert.equal(parseKey({ data: { limit_remaining: '4' } })?.remaining, null)
})

test('parseKey: now defaults to the clock', () => {
  const before = Date.now()
  const r = parseKey({ data: {} })
  assert.ok(r && r.checkedAt >= before && r.checkedAt <= Date.now())
})

test('modelIds: the rows', () => {
  assert.deepEqual(modelIds({ data: [{ id: 'a b' }, { id: '' }, {}, { id: 'ok' }] }), ['ok'])
  assert.deepEqual(modelIds({ data: [{ id: 'local/coder' }, { id: 'local/chat' }, { id: 'local/coder' }] }), ['local/coder', 'local/chat'])
  assert.deepEqual(modelIds(null), [])
})

test('modelIds: limits and odd shapes', () => {
  assert.deepEqual(modelIds({ data: 'x' }), [])
  assert.deepEqual(modelIds([{ id: 'a' }]), [])
  assert.deepEqual(modelIds({ data: [null, 3, 'a', { id: 7 }, { id: ' ' }, { id: 'x'.repeat(121) }, { id: 'y'.repeat(120) }] }), ['y'.repeat(120)])
  const many = { data: Array.from({ length: 80 }, (_, i) => ({ id: `m${i}` })) }
  const ids = modelIds(many)
  assert.equal(ids.length, 50)
  assert.equal(ids[49], 'm49')
})
