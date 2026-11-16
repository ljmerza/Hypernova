import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openSessionUsage } from '../../../src/usage/session/session.ts'
import { append, assistant, compaction, fakeHost, FIVE, layout, prompt, setMtime, SEVEN, writeStatus } from './helpers.ts'

const AGENT = 'agent-a0123456789abcdef.jsonl'

function workedExample(t: Parameters<typeof layout>[0]) {
  const l = layout(t)
  append(l.transcript, prompt())
  append(l.transcript, assistant('msg_1', 'claude-opus-5-5', { input_tokens: 10, output_tokens: 50, cache_read_input_tokens: 20000, cache_creation_input_tokens: 5000 }))
  append(l.transcript, assistant('msg_1', 'claude-opus-5-5', { input_tokens: 10, output_tokens: 100, cache_read_input_tokens: 20000, cache_creation_input_tokens: 5000 }))
  append(l.transcript, assistant('msg_2', 'claude-opus-5-5', { input_tokens: 5, output_tokens: 10, cache_read_input_tokens: 30000, cache_creation_input_tokens: 0 }))
  append(path.join(l.subagents, AGENT), assistant('msg_g', 'claude-haiku-4-5-20251001', { input_tokens: 1000, output_tokens: 1000 }, { isSidechain: true }))
  return l
}

test('the worked example: a session and its agent, then a compaction, a reply and a status line', (t) => {
  const l = workedExample(t)
  const host = fakeHost(l.statusFolder)
  const u = openSessionUsage(host)

  let r = u.sessionUsage(l.rec)
  assert.deepEqual(r.tokens, { input: 1015, output: 1110, cacheRead: 50000, cacheWrite: 5000 })
  assert.equal(r.agentTokens, 2000)
  assert.equal(r.model, 'claude-opus-5-5')
  assert.equal(r.modelName, 'Opus 5.5')
  assert.deepEqual(r.context, { used: 30005, window: 1000000, pct: 3, exact: false })
  assert.equal(r.costExact, false)
  assert.equal(r.costUsd, 0.0433)
  assert.equal(r.fiveHour, FIVE)
  assert.equal(r.sevenDay, SEVEN)
  assert.equal(r.usageSource, 'official')
  assert.deepEqual(Object.keys(r).sort(), ['agentTokens', 'context', 'costExact', 'costUsd', 'fiveHour', 'model', 'modelName', 'sevenDay', 'tokens', 'updatedAt', 'usageSource'])

  // Asking again with nothing new changes nothing.
  assert.deepEqual(u.sessionUsage(l.rec), r)

  append(l.transcript, compaction())
  r = u.sessionUsage(l.rec)
  assert.equal(r.context, null)
  assert.equal(r.model, 'claude-opus-5-5', 'a compaction keeps the model')
  assert.equal(r.costUsd, 0.0433)

  append(l.transcript, assistant('msg_3', 'claude-opus-5-5', { input_tokens: 3, output_tokens: 3, cache_read_input_tokens: 9000 }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.context?.used, 9003)
  assert.deepEqual(r.tokens, { input: 1018, output: 1113, cacheRead: 59000, cacheWrite: 5000 })

  writeStatus(l.statusFolder, 'S', {
    session_id: 'S', model: { id: 'claude-opus-5-5', display_name: 'Opus 5.5' },
    cost: { total_cost_usd: 1.25 }, context_window: { context_window_size: 200000 },
  })
  r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 1.25)
  assert.equal(r.costExact, true)
  assert.equal(r.context?.window, 200000)
  assert.equal(r.context?.exact, true)
  assert.equal(r.context?.pct, 5)
})

test('a fork: the inherited line counts no tokens and no cost, but sets the model and the context', (t) => {
  const l = layout(t, 'F')
  const fork = JSON.stringify({ parentUuid: null, isSidechain: false, type: 'assistant', forkedFrom: { sessionId: 'x', messageUuid: 'y' }, message: { id: 'msg_old', model: 'claude-opus-5-5', role: 'assistant', content: [{ type: 'text', text: 'Old.' }], usage: { input_tokens: 100, output_tokens: 100, cache_read_input_tokens: 40000 } }, uuid: 'a1' }) + '\n'
  append(l.transcript, fork)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  let r = u.sessionUsage(l.rec)
  assert.deepEqual(r.tokens, { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 })
  assert.equal(r.agentTokens, 0)
  assert.equal(r.costUsd, 0)
  assert.equal(r.model, 'claude-opus-5-5')
  assert.equal(r.context?.used, 40100)

  // The fork's own reply then counts as usual.
  append(l.transcript, assistant('msg_new', 'claude-opus-5-5', { input_tokens: 1, output_tokens: 2, cache_read_input_tokens: 40100 }))
  r = u.sessionUsage(l.rec)
  assert.deepEqual(r.tokens, { input: 1, output: 2, cacheRead: 40100, cacheWrite: 0 })
  assert.equal(r.context?.used, 40101)

  // An inherited line of an unknown model doesn't make the price unknown.
  const l2 = layout(t, 'F2')
  append(l2.transcript, assistant('m', 'mystery-model', { input_tokens: 5 }, { forkedFrom: { sessionId: 'x' } }))
  assert.equal(openSessionUsage(fakeHost(l2.statusFolder)).sessionUsage(l2.rec).costUsd, 0)
})

test('each message once: only the growth of each count, never less', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const m = 'claude-sonnet-4-5' // input 3, output 15, read 0.3, write5m 3.75
  append(l.transcript, assistant('msg_a', m, { input_tokens: 100, output_tokens: 10, cache_read_input_tokens: 1000, cache_creation_input_tokens: 0 }))
  append(l.transcript, assistant('msg_a', m, { input_tokens: 100, output_tokens: 30, cache_read_input_tokens: 1000, cache_creation_input_tokens: 0 }))
  append(l.transcript, assistant('msg_a', m, { input_tokens: 100, output_tokens: 60, cache_read_input_tokens: 1000, cache_creation_input_tokens: 500 }))
  let r = u.sessionUsage(l.rec)
  assert.deepEqual(r.tokens, { input: 100, output: 60, cacheRead: 1000, cacheWrite: 500 })
  const cost = (100 * 3 + 60 * 15 + 1000 * 0.3 + 500 * 3.75) / 1e6
  assert.equal(r.costUsd, Math.round(cost * 1e4) / 1e4)

  // A later, smaller repeat adds nothing, in tokens or in cost.
  append(l.transcript, assistant('msg_a', m, { input_tokens: 50, output_tokens: 5, cache_read_input_tokens: 10, cache_creation_input_tokens: 0 }))
  r = u.sessionUsage(l.rec)
  assert.deepEqual(r.tokens, { input: 100, output: 60, cacheRead: 1000, cacheWrite: 500 })
  assert.equal(r.costUsd, Math.round(cost * 1e4) / 1e4)
  // ... and its prompt still is the context the reply worked in.
  assert.equal(r.context?.used, 60)

  // Growth of one count only adds that growth, even with others smaller.
  append(l.transcript, assistant('msg_a', m, { input_tokens: 0, output_tokens: 1060, cache_read_input_tokens: 0 }))
  r = u.sessionUsage(l.rec)
  assert.deepEqual(r.tokens, { input: 100, output: 1060, cacheRead: 1000, cacheWrite: 500 })

  // A different message id counts in full; a line without an id counts on its own.
  append(l.transcript, assistant('msg_b', m, { input_tokens: 1, output_tokens: 1 }))
  const noId = JSON.stringify({ type: 'assistant', isSidechain: false, message: { model: m, usage: { input_tokens: 7 } } }) + '\n'
  append(l.transcript, noId + noId)
  r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 115)
})

test('each message once: a message spread over many lines with other messages between', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  let text = ''
  for (let i = 0; i < 40; i++) text += assistant('msg_' + i, 'claude-opus-5-5', { input_tokens: 1, output_tokens: 1 })
  // msg_39 seen again (the last 32 ids are remembered): nothing added.
  text += assistant('msg_39', 'claude-opus-5-5', { input_tokens: 1, output_tokens: 1 })
  text += assistant('msg_8', 'claude-opus-5-5', { input_tokens: 1, output_tokens: 1 })
  append(l.transcript, text)
  const r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 40)
  assert.equal(r.tokens.output, 40)
})

test('unpriced: an unknown model is counted once per message, and the price is unknown only while nothing is priced', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, assistant('m1', 'mystery-model', { input_tokens: 10, output_tokens: 1 }))
  append(l.transcript, assistant('m1', 'mystery-model', { input_tokens: 10, output_tokens: 5 }))
  let r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, null)
  assert.equal(r.costExact, false)
  assert.equal(r.model, 'mystery-model')
  assert.equal(r.modelName, null)
  assert.deepEqual(r.tokens, { input: 10, output: 5, cacheRead: 0, cacheWrite: 0 })
  assert.deepEqual(r.context, { used: 10, window: 200000, pct: 0, exact: false })

  append(l.transcript, assistant('m2', 'claude-opus-5-5', { input_tokens: 1_000_000 }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 4)
})

test('a synthetic line counts nothing and does not change the model', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, assistant('m1', 'claude-opus-5-5', { input_tokens: 10 }))
  append(l.transcript, assistant('m2', '<synthetic>', { input_tokens: 999, output_tokens: 999 }))
  const r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 10)
  assert.equal(r.model, 'claude-opus-5-5')
  assert.equal(r.context?.used, 10)
})

test('model and context: only from the main transcript, not from sidechain lines; a line without a model keeps the one before', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, assistant('m1', 'claude-opus-5-5', { input_tokens: 10 }))
  append(l.transcript, assistant('m2', 'claude-haiku-4-5', { input_tokens: 500 }, { isSidechain: true }))
  append(l.transcript, compaction({ isSidechain: true }))
  let r = u.sessionUsage(l.rec)
  assert.equal(r.model, 'claude-opus-5-5')
  assert.equal(r.context?.used, 10)
  assert.equal(r.tokens.input, 510, 'sidechain lines of the main transcript still count tokens')
  assert.equal(r.agentTokens, 0)

  append(l.transcript, assistant('m3', null, { input_tokens: 20 }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.model, 'claude-opus-5-5')
  assert.equal(r.context?.used, 20)

  // A reply with a zero prompt leaves the context as it was.
  append(l.transcript, assistant('m4', 'claude-sonnet-4-5', { output_tokens: 3 }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.model, 'claude-sonnet-4-5')
  assert.equal(r.context?.used, 20)
  assert.equal(r.context?.window, 200000)
})

test('change 1: an assistant line without usage sets neither the model nor the context', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, prompt('Hello'))
  append(l.transcript, JSON.stringify({ type: 'assistant', isSidechain: false, message: { id: 'm1', role: 'assistant', model: 'claude-opus-5-5', content: [{ type: 'text', text: 'Hi.' }] } }) + '\n')
  append(path.join(l.subagents, 'agent-a1.jsonl'), assistant('g1', 'claude-haiku-4-5', { input_tokens: 7, output_tokens: 5 }, { isSidechain: true }))
  let r = u.sessionUsage(l.rec)
  assert.equal(r.model, null)
  assert.equal(r.modelName, null)
  assert.equal(r.context, null)
  assert.equal(r.tokens.input, 7)
  assert.equal(r.tokens.output, 5)
  assert.equal(r.agentTokens, 12)

  append(l.transcript, assistant('m2', 'claude-sonnet-4-5', { input_tokens: 3 }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.model, 'claude-sonnet-4-5')
  assert.equal(r.modelName, 'Sonnet 4.5')
  assert.equal(r.context?.used, 3)
})

test('agents: subagents/agent-*.jsonl and workflows/<run>/agent-*.jsonl count; other names do not; agents never set model or context', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, assistant('m1', 'claude-opus-5-5', { input_tokens: 10 }))
  const agentLine = (id: string, n: number) => assistant(id, 'claude-haiku-4-5', { input_tokens: n, cache_read_input_tokens: 77777 }, { isSidechain: true })
  append(path.join(l.subagents, 'agent-a1.jsonl'), agentLine('g1', 1))
  append(path.join(l.subagents, 'workflows', 'wf_1a2b', 'agent-a2.jsonl'), agentLine('g2', 2))
  append(path.join(l.subagents, 'workflows', 'wf_9', 'agent-a3.jsonl'), agentLine('g3', 4))
  // Not agents' transcripts:
  append(path.join(l.subagents, 'agent-a1.meta.json'), agentLine('x1', 1000))
  append(path.join(l.subagents, 'other-a4.jsonl'), agentLine('x2', 1000))
  append(path.join(l.subagents, 'workflows', 'agent-a5.jsonl'), agentLine('x3', 1000))
  append(path.join(l.subagents, 'workflows', 'wf_1', 'deeper', 'agent-a6.jsonl'), agentLine('x4', 1000))
  append(path.join(l.subagents, 'agent-dir.jsonl', 'agent-a7.jsonl'), agentLine('x5', 1000))
  append(path.join(l.project, 'agent-a8.jsonl'), agentLine('x6', 1000))
  // An agent's compaction doesn't empty the main context either.
  append(path.join(l.subagents, 'agent-a1.jsonl'), compaction({ isSidechain: false }))
  let r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 17)
  assert.equal(r.tokens.cacheRead, 3 * 77777)
  assert.equal(r.agentTokens, 7 + 3 * 77777)
  assert.equal(r.model, 'claude-opus-5-5')
  assert.equal(r.context?.used, 10)

  // An agent whose file goes away counts nothing; when it comes back it is read from the start.
  const a2 = path.join(l.subagents, 'workflows', 'wf_1a2b', 'agent-a2.jsonl')
  fs.rmSync(a2)
  r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 15)
  append(a2, agentLine('g2', 2))
  r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 17)

  // The same message id in two files counts in each ("in the same file").
  append(path.join(l.subagents, 'agent-a9.jsonl'), agentLine('g1', 1))
  r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 18)
})

test('agents only: no main transcript yet, so no model or context, but tokens and cost', (t) => {
  const l = layout(t)
  append(path.join(l.subagents, 'agent-a1.jsonl'), assistant('g', 'claude-haiku-4-5-20251001', { input_tokens: 1000, output_tokens: 1000 }, { isSidechain: true }))
  const r = openSessionUsage(fakeHost(l.statusFolder)).sessionUsage(l.rec)
  assert.equal(r.model, null)
  assert.equal(r.context, null)
  assert.equal(r.agentTokens, 2000)
  assert.equal(r.costUsd, 0.006)
})

test('the status line: too old, another session\'s, another model\'s, older than the transcript', (t) => {
  const l = workedExample(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const body = (over: Record<string, unknown> = {}) => ({
    session_id: 'S', model: { id: 'claude-opus-5-5[1m]', display_name: 'Opus 5.5 (1M context)' },
    cost: { total_cost_usd: 2.5 }, context_window: { context_window_size: 400000 }, ...over,
  })
  const now = Date.now()

  // Fresh, same model (a trailing [1m] doesn't matter): all used.
  writeStatus(l.statusFolder, 'S', body())
  let r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 2.5)
  assert.equal(r.costExact, true)
  assert.deepEqual(r.context, { used: 30005, window: 400000, pct: 8, exact: true })
  assert.equal(r.modelName, 'Opus 5.5 (1M context)')

  // More than 6 hours old: none.
  writeStatus(l.statusFolder, 'S', body(), now - 6 * 3600_000 - 60_000)
  setMtime(l.transcript, now - 7 * 3600_000)
  r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 0.0433)
  assert.equal(r.costExact, false)
  assert.deepEqual(r.context, { used: 30005, window: 1000000, pct: 3, exact: false })
  assert.equal(r.modelName, 'Opus 5.5')
  setMtime(l.transcript, now)

  // Another session's: none.
  writeStatus(l.statusFolder, 'S', body({ session_id: 'T' }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 0.0433)
  assert.equal(r.context?.exact, false)

  // Another model's: its window and name aren't used (its cost is: Claude Code's count of the session).
  writeStatus(l.statusFolder, 'S', body({ model: { id: 'claude-sonnet-4-5', display_name: 'Sonnet 4.5' } }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.modelName, 'Opus 5.5')
  assert.deepEqual(r.context, { used: 30005, window: 1000000, pct: 3, exact: false })
  assert.equal(r.costUsd, 2.5)
  assert.equal(r.costExact, true)

  // No model id: not the same model either.
  writeStatus(l.statusFolder, 'S', body({ model: { display_name: 'Opus 5.5 X' } }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.modelName, 'Opus 5.5')
  assert.equal(r.context?.exact, false)

  // More than 5 s older than the transcript: its cost isn't used, its window still is.
  writeStatus(l.statusFolder, 'S', body(), now - 10_000)
  setMtime(l.transcript, now)
  r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 0.0433)
  assert.equal(r.costExact, false)
  assert.equal(r.context?.window, 400000)
  assert.equal(r.context?.exact, true)

  // Within 5 s: used.
  writeStatus(l.statusFolder, 'S', body(), now - 4_000)
  r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 2.5)

  // Fields of the wrong type are absent.
  writeStatus(l.statusFolder, 'S', body({ cost: { total_cost_usd: '2.5' }, context_window: { context_window_size: '400000' }, model: { id: 'claude-opus-5-5', display_name: 7 } }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 0.0433)
  assert.equal(r.context?.exact, false)
  assert.equal(r.modelName, 'Opus 5.5')

  // Not JSON: none.
  fs.writeFileSync(path.join(l.statusFolder, 'S.json'), '{not json')
  r = u.sessionUsage(l.rec)
  assert.equal(r.costExact, false)

  // A cost is rounded to 4 decimals.
  writeStatus(l.statusFolder, 'S', body({ cost: { total_cost_usd: 1.234567 } }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.costUsd, 1.2346)
})

test('another provider: no cost, no windows, none', (t) => {
  const l = workedExample(t)
  writeStatus(l.statusFolder, 'S', { session_id: 'S', model: { id: 'claude-opus-5-5' }, cost: { total_cost_usd: 1.25 } })
  const host = fakeHost(l.statusFolder)
  const r = openSessionUsage(host).sessionUsage({ ...l.rec, providerId: 'bedrock' })
  assert.equal(r.costUsd, null)
  assert.equal(r.costExact, false)
  assert.equal(r.fiveHour, null)
  assert.equal(r.sevenDay, null)
  assert.equal(r.usageSource, 'none')
  assert.equal(host.usageCalls, 0)
  // Tokens are still counted.
  assert.equal(r.tokens.input, 1015)
  assert.equal(r.agentTokens, 2000)
})

test('the host\'s windows and source are passed through', (t) => {
  const l = workedExample(t)
  const host = { statusLineFolder: l.statusFolder, windowsFile: path.join(l.root, 'w.json'), isSubscription: () => true, usage: () => ({ fiveHour: null, sevenDay: FIVE, source: 'stale' as const }) }
  const r = openSessionUsage(host).sessionUsage(l.rec)
  assert.equal(r.fiveHour, null)
  assert.equal(r.sevenDay, FIVE)
  assert.equal(r.usageSource, 'stale')
})

test('updatedAt: the latest change of the main transcript and its agents', (t) => {
  const l = workedExample(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const agent = path.join(l.subagents, AGENT)
  setMtime(l.transcript, 1_700_000_000_000)
  setMtime(agent, 1_700_000_005_000)
  assert.equal(u.sessionUsage(l.rec).updatedAt, 1_700_000_005_000)
  setMtime(l.transcript, 1_700_000_009_000)
  assert.equal(u.sessionUsage(l.rec).updatedAt, 1_700_000_009_000)
  // The status line file doesn't count.
  writeStatus(l.statusFolder, 'S', { session_id: 'S' })
  assert.equal(u.sessionUsage(l.rec).updatedAt, 1_700_000_009_000)
  fs.rmSync(l.transcript)
  assert.equal(u.sessionUsage(l.rec).updatedAt, 1_700_000_005_000)
})

test('a missing transcript: all zeros and nulls', (t) => {
  const l = layout(t)
  const r = openSessionUsage(fakeHost(l.statusFolder)).sessionUsage(l.rec)
  assert.deepEqual(r, {
    model: null, modelName: null, context: null,
    tokens: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 }, agentTokens: 0,
    costUsd: 0, costExact: false, fiveHour: FIVE, sevenDay: SEVEN, usageSource: 'official', updatedAt: 0,
  })
})

test('a transcript that goes away is forgotten, and read from the start when it comes back', (t) => {
  const l = workedExample(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  assert.equal(u.sessionUsage(l.rec).tokens.input, 1015)
  const saved = fs.readFileSync(l.transcript)
  fs.rmSync(l.transcript)
  let r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 1000)
  assert.equal(r.model, null)
  assert.equal(r.context, null)
  fs.writeFileSync(l.transcript, saved)
  r = u.sessionUsage(l.rec)
  assert.equal(r.tokens.input, 1015)
  assert.equal(r.model, 'claude-opus-5-5')
})

test('the asked-for model widens the window', (t) => {
  const l = layout(t)
  append(l.transcript, assistant('m', 'claude-sonnet-4-5-20250929', { input_tokens: 50_000 }))
  const u = openSessionUsage(fakeHost(l.statusFolder))
  assert.deepEqual(u.sessionUsage(l.rec).context, { used: 50000, window: 200000, pct: 25, exact: false })
  assert.deepEqual(u.sessionUsage({ ...l.rec, model: 'sonnet[1m]' }).context, { used: 50000, window: 1000000, pct: 5, exact: false })
})

test('two sessions on one host are kept apart', (t) => {
  const a = workedExample(t)
  const b = layout(t, 'B')
  append(b.transcript, assistant('msg_1', 'claude-opus-5-5', { input_tokens: 1 }))
  const u = openSessionUsage(fakeHost(a.statusFolder))
  assert.equal(u.sessionUsage(a.rec).tokens.input, 1015)
  assert.equal(u.sessionUsage(b.rec).tokens.input, 1)
  assert.equal(u.sessionUsage(a.rec).tokens.input, 1015)
})
