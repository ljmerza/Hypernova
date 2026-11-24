// Change 1: the wire's new names (see NOTES.md, "Change 1").

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openUsage } from '../../../src/hub/usage/usage.ts'
import { fakeHost, withClock, H, DAY } from './host.ts'

const T = 1_800_000_000_000
const USAGE_KEYS = [
  'shortWindow',
  'weeklyWindow',
  'pace',
  'perLlm',
  'perModelSeenTime',
  'perModelOld',
  'sampler',
  'comesFrom',
  'seenTime',
].sort()

test('change 1: getUsage() has exactly the new keys, in it and in every object inside it', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.offerUsage({ percentUsed: 40, refillTime: T + H }, { percentUsed: 62, refillTime: T + DAY }, T)
    m.offerModelUsage([{ caption: 'Sonnet', percentUsed: 12, refillTime: T + DAY }], T)
    const u = m.getUsage()
    assert.deepEqual(Object.keys(u).sort(), USAGE_KEYS)
    assert.deepEqual(Object.keys(u.shortWindow!).sort(), ['percentUsed', 'refillTime'])
    assert.deepEqual(Object.keys(u.weeklyWindow!).sort(), ['percentUsed', 'refillTime'])
    assert.deepEqual(Object.keys(u.perLlm![0]!).sort(), ['caption', 'percentUsed', 'refillTime'])
    assert.deepEqual(Object.keys(u.sampler!).sort(), ['beganTime', 'success'])
  })
})

test('change 1: getUsage() signed out has the new keys without pace', () => {
  const u = openUsage(fakeHost({ isStale: true })).getUsage()
  assert.deepEqual(Object.keys(u).sort(), USAGE_KEYS.filter((k) => k !== 'pace'))
})

test('change 1: the comesFrom words are nothing, from_anthropic and outdated', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    assert.equal(m.getUsage().comesFrom, 'nothing')
    m.offerUsage(null, { percentUsed: 62, refillTime: T + DAY }, T)
    assert.equal(m.getUsage().comesFrom, 'from_anthropic')
    h.isStale = true
    assert.equal(m.getUsage().comesFrom, 'outdated')
  })
})

test('change 1: sendUsage() sends exactly the new shape of {t:"usage"} (as wire/after/ws-usage.json)', () => {
  withClock(T, () => {
    const h = fakeHost({ rateValue: { shortWindow: null, weeklyWindow: null, isBusy: true } })
    const m = openUsage(h)
    m.offerUsage(null, { percentUsed: 62, refillTime: T }, T)
    m.offerModelUsage([{ caption: 'Sonnet', percentUsed: 12, refillTime: T }], T)
    h.messages.length = 0
    m.sendUsage()
    assert.equal(h.messages.length, 1)
    assert.deepEqual(h.messages[0], {
      topic: 'allowance.changed',
      allowance: {
        shortWindow: null,
        weeklyWindow: { percentUsed: 62, refillTime: T },
        perLlm: [{ caption: 'Sonnet', percentUsed: 12, refillTime: T }],
        perModelSeenTime: T,
        perModelOld: false,
        sampler: { success: true, beganTime: null },
        comesFrom: 'from_anthropic',
        seenTime: T,
        pace: { shortWindow: null, weeklyWindow: null, isBusy: true },
      },
    })
  })
})
