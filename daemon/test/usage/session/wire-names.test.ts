/** CHANGE-3: the names clients see. Behaviour is unchanged; only the strip's keys and source words are new. */
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openSessionUsage } from '../../../src/usage/session/session.ts'
import type { UsageHost, Bucket } from '../../../src/usage/session/contract.ts'
import { append, replyLine, compaction, fakeHost, layout, prompt, STRIP_KEYS, UNITS_KEYS, WINDOW_KEYS, WINDOW_TOKENS_KEYS, writeStatus } from './helpers.ts'

const OLD_NAMES = ['model', 'modelName', 'context', 'tokens', 'agentTokens', 'costUsd', 'costExact', 'fiveHour', 'sevenDay', 'usageSource',
  'updatedAt', 'used', 'window', 'pct', 'exact', 'input', 'output', 'cacheRead', 'cacheWrite', 'resetsAt', 'official', 'none', 'stale']

/** Every key of a JSON value, at any depth. */
function allKeys(v: unknown, out: string[] = []): string[] {
  if (Array.isArray(v)) for (const x of v) allKeys(x, out)
  else if (typeof v === 'object' && v !== null) for (const [k, x] of Object.entries(v)) { out.push(k); allKeys(x, out) }
  return out
}

/** A session with one counted reply of 30,005 prompt tokens; its strip has a known context window. */
function withReply(t: { after(fn: () => void): void }) {
  const l = layout(t)
  append(l.transcript, prompt() + replyLine('m1', 'claude-opus-5-5', { input_tokens: 5, output_tokens: 10, cache_read_input_tokens: 30_000 }))
  return l
}

test('change 3: a strip with a known context window has exactly the new keys, in order, at every level', (t) => {
  const l = withReply(t)
  const r = openSessionUsage(fakeHost(l.statusFolder)).sessionUsage(l.rec)
  assert.deepEqual(Object.keys(r), STRIP_KEYS)
  assert.ok(r.windowTokens !== null)
  assert.deepEqual(Object.keys(r.windowTokens), WINDOW_TOKENS_KEYS)
  assert.deepEqual(Object.keys(r.units), UNITS_KEYS)
  assert.deepEqual(Object.keys(r.shortWindow!), WINDOW_KEYS)
  assert.deepEqual(Object.keys(r.weeklyWindow!), WINDOW_KEYS)
  assert.deepEqual(r.windowTokens, { consumed: 30_005, bucket: 1_000_000, percentUsed: 3, precise: false })
  assert.deepEqual(r.units, { promptUnits: 5, replyUnits: 10, reusedUnits: 30_000, storedUnits: 0 })
  assert.equal(r.llm, 'claude-opus-5-5')
  assert.equal(r.modelCaption, 'Opus 5.5')
  assert.equal(r.workerUnits, 0)
  // As JSON, the way a phone receives it: none of the old names anywhere, and the same key order.
  const wire = JSON.parse(JSON.stringify({ spend: r }))
  assert.deepEqual(Object.keys(wire.spend), STRIP_KEYS)
  for (const k of allKeys(wire)) assert.ok(!OLD_NAMES.includes(k), `old key ${k}`)
  assert.ok(!OLD_NAMES.includes(wire.spend.allowanceFrom))
})

test('change 3: a strip with an exact window (status line) keeps the same keys and order', (t) => {
  const l = withReply(t)
  writeStatus(l.statusFolder, 'S', { session_id: 'S', model: { id: 'claude-opus-5-5', display_name: 'Opus 5.5' }, cost: { total_cost_usd: 1.5 }, context_window: { context_window_size: 500_000 } })
  const r = openSessionUsage(fakeHost(l.statusFolder)).sessionUsage(l.rec)
  assert.deepEqual(Object.keys(r), STRIP_KEYS)
  assert.deepEqual(r.windowTokens, { consumed: 30_005, bucket: 500_000, percentUsed: 6, precise: true })
  assert.deepEqual(Object.keys(r.windowTokens!), WINDOW_TOKENS_KEYS)
  assert.equal(r.dollars, 1.5)
  assert.equal(r.preciseCost, true)
})

test('change 3: a strip with no context window (none yet, after a compaction, another provider) has the same keys in order', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const empty = u.sessionUsage(l.rec)
  assert.deepEqual(Object.keys(empty), STRIP_KEYS)
  assert.deepEqual(Object.keys(empty.units), UNITS_KEYS)
  assert.equal(empty.windowTokens, null)

  append(l.transcript, prompt() + replyLine('m1', 'claude-opus-5-5', { input_tokens: 10 }) + compaction())
  const compacted = u.sessionUsage(l.rec)
  assert.deepEqual(Object.keys(compacted), STRIP_KEYS)
  assert.equal(compacted.windowTokens, null)
  assert.equal(compacted.llm, 'claude-opus-5-5')

  const other = u.sessionUsage({ ...l.rec, providerId: 'bedrock' })
  assert.deepEqual(Object.keys(other), STRIP_KEYS)
  assert.deepEqual(Object.keys(other.units), UNITS_KEYS)
  assert.equal(other.shortWindow, null)
  assert.equal(other.weeklyWindow, null)
  for (const k of allKeys(JSON.parse(JSON.stringify(other)))) assert.ok(!OLD_NAMES.includes(k), `old key ${k}`)
})

test('change 3: each source word, as the host gives it, reaches the strip', (t) => {
  const l = withReply(t)
  const short: Bucket = { percentUsed: 100, refillTime: 1_800_000_000_000 }
  const weekly: Bucket = { percentUsed: 62, refillTime: 1_800_100_000_000 }
  const cases = [
    { comesFrom: 'from_anthropic' as const, shortWindow: short, weeklyWindow: weekly },
    { comesFrom: 'outdated' as const, shortWindow: short, weeklyWindow: weekly },
    { comesFrom: 'nothing' as const, shortWindow: null, weeklyWindow: null },
  ]
  for (const c of cases) {
    const host: UsageHost = {
      statusLineFolder: l.statusFolder,
      windowsFile: path.join(l.root, 'w.json'),
      isSubscription: () => true,
      // The server's answer has more fields than the module uses.
      usage: () => ({ ...c, perLlm: [{ caption: 'Sonnet', percentUsed: 12, refillTime: 1_800_000_000_000 }], perModelSeenTime: 1_800_000_000_000, perModelOld: false, sampler: { success: true, beganTime: null }, seenTime: 1_800_000_000_000 }),
    }
    const r = openSessionUsage(host).sessionUsage(l.rec)
    assert.equal(r.allowanceFrom, c.comesFrom, c.comesFrom)
    assert.deepEqual(r.shortWindow, c.shortWindow, c.comesFrom)
    assert.deepEqual(r.weeklyWindow, c.weeklyWindow, c.comesFrom)
    assert.deepEqual(Object.keys(r), STRIP_KEYS, c.comesFrom)
  }
  // Another provider: 'nothing', whatever the host says, and the host isn't asked.
  let asked = 0
  const host: UsageHost = {
    statusLineFolder: l.statusFolder,
    windowsFile: path.join(l.root, 'w.json'),
    isSubscription: () => false,
    usage: () => { asked++; return { comesFrom: 'from_anthropic', shortWindow: short, weeklyWindow: weekly } },
  }
  const r = openSessionUsage(host).sessionUsage(l.rec)
  assert.equal(r.allowanceFrom, 'nothing')
  assert.equal(asked, 0)
})

test('change 3: what doesn\'t change: contextOf\'s figure and the learned windows file keep today\'s names', (t) => {
  const l = withReply(t)
  const windowsFile = path.join(l.root, 'learned.json')
  writeStatus(l.statusFolder, 'OTHER', { session_id: 'OTHER', model: { id: 'claude-x-1' }, context_window: { context_window_size: 400_000 } })
  const u = openSessionUsage(fakeHost(l.statusFolder, true, windowsFile))
  assert.deepEqual(u.contextOf({ id: 'Q', model: 'claude-x-1', used: 100_000, asked: null }), { window: 400_000, pct: 25, exact: false })
  const saved = JSON.parse(fs.readFileSync(windowsFile, 'utf8'))
  assert.deepEqual(Object.keys(saved), ['version', 'windows'])
  assert.deepEqual(Object.keys(saved.windows['claude-x-1']), ['window', 'from'])
  assert.equal(saved.windows['claude-x-1'].window, 400_000)
})
