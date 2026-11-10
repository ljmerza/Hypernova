// Account, usage windows, announcements, models.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, until, pause } from './helpers.ts'

const HOUR = 3_600_000

test('describe: account and usage after connecting, and never the email', async () => {
  const r = await rig()
  try {
    await r.codex.needLink()
    await until(() => r.codex.describe()?.usage !== null && r.codex.describe()?.account !== null)
    const d = r.codex.describe()!
    assert.deepEqual(Object.keys(d).sort(), ['account', 'available', 'connected', 'enabled', 'min', 'path', 'problem', 'startMode', 'usage', 'version'])
    assert.deepEqual(d.account, { signedIn: true, type: 'chatgpt', planType: 'plus' })
    assert.equal(d.available, true)
    assert.equal(d.enabled, true)
    assert.equal(d.connected, true)
    assert.equal(d.version, '0.164.0')
    assert.equal(d.min, '0.163.0')
    assert.equal(d.path, r.bin)
    assert.equal(d.problem, null)
    assert.equal(d.startMode, 'default')
    assert.equal(d.usage!.fiveHour!.pct, 12)
    assert.equal(d.usage!.sevenDay!.pct, 40)
    assert.equal(d.usage!.limited, false)
    const everything = JSON.stringify([d, r.host.broadcasts, r.host.sent, r.host.logs, r.host.traces, await r.codex.refreshAccount()])
    assert.ok(!everything.includes('person@example.com'))
    assert.ok(!everything.includes('email'))
    const strip: any = r.codex.usageStrip({ id: 'none', model: 'gpt-test' })
    const now = r.codex.describe()!
    assert.deepEqual(strip, {
      model: 'gpt-test', modelName: null, context: null, tokens: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 },
      agentTokens: 0, costUsd: null, costExact: false, fiveHour: now.usage!.fiveHour, sevenDay: now.usage!.sevenDay, usageSource: 'official', updatedAt: 0,
    })
  } finally { await r.done() }
})

test('usage windows roll forward once their reset has passed', async () => {
  const r = await rig()
  try {
    await r.codex.needLink()
    await until(() => r.codex.describe()?.usage !== null)
    const now = Date.now()
    const past = Math.floor((now - HOUR) / 1000)
    r.fake.notify('account/rateLimits/updated', { rateLimits: { primary: { usedPercent: 90, windowDurationMins: 300, resetsAt: past }, secondary: { usedPercent: 50, windowDurationMins: 10080, resetsAt: past + 7200 }, rateLimitReachedType: 'primary' } })
    await until(() => r.codex.describe()!.usage!.limited === true)
    const d = r.codex.describe(now)!
    assert.deepEqual(d.usage!.fiveHour, { pct: 0, resetsAt: past * 1000 + 5 * HOUR })
    assert.deepEqual(d.usage!.sevenDay, { pct: 50, resetsAt: (past + 7200) * 1000 })
    const later = r.codex.describe(now + 6 * HOUR)!
    assert.deepEqual(later.usage!.fiveHour, { pct: 0, resetsAt: past * 1000 + 10 * HOUR })
    assert.deepEqual(later.usage!.sevenDay, { pct: 0, resetsAt: (past + 7200) * 1000 + 7 * 24 * HOUR })
    assert.equal(r.host.broadcasts.at(-1).codex.usage.limited, true, 'announced')
  } finally { await r.done() }
})

test('announce does not repeat itself; a connection change announces', async () => {
  const r = await rig({ codexOn: false })
  try {
    r.codex.announce()
    r.codex.announce()
    assert.equal(r.host.broadcasts.length, 1)
    assert.equal(r.host.broadcasts[0].t, 'codex')
    assert.equal(r.host.broadcasts[0].codex.enabled, false)
    r.codex.setEnabled(true)
    await until(() => r.host.broadcasts.some((b) => b.codex.connected === true))
    await until(() => r.host.broadcasts.some((b) => b.codex.account !== null))
    const n = r.host.broadcasts.length
    r.codex.announce()
    r.codex.everyFewSeconds()
    assert.equal(r.host.broadcasts.length, n)
    for (let i = 1; i < r.host.broadcasts.length; i++) {
      assert.notEqual(JSON.stringify(r.host.broadcasts[i]), JSON.stringify(r.host.broadcasts[i - 1]))
    }
  } finally { await r.done() }
})

test('everyFewSeconds re-reads the account on its schedule; after a turn and on account/updated too', async () => {
  const r = await rig()
  try {
    await r.codex.needLink()
    await until(() => r.fake.count('account/read') === 1)
    await pause(10)
    const t0 = Date.now()
    r.codex.everyFewSeconds(t0 + 60_000)
    await pause(20)
    assert.equal(r.fake.count('account/read'), 1, 'signed in: not within 10 minutes')
    r.codex.everyFewSeconds(t0 + 11 * 60_000)
    await until(() => r.fake.count('account/read') === 2)
    await until(() => r.fake.count('account/rateLimits/read') === 2)
    await pause(20) // that read finishes before the next one is asked

    // signed out: every 30 seconds, and no rate limits asked
    r.fake.handlers['account/read'] = () => ({ account: null })
    await r.codex.refreshAccount()
    assert.deepEqual(r.codex.describe()!.account, { signedIn: false, type: null, planType: null })
    assert.equal(r.fake.count('account/rateLimits/read'), 2)
    const t1 = Date.now()
    r.codex.everyFewSeconds(t1 + 10_000)
    await pause(20)
    assert.equal(r.fake.count('account/read'), 3)
    r.codex.everyFewSeconds(t1 + 31_000)
    await until(() => r.fake.count('account/read') === 4)

    // one read at a time
    const [a, b] = [r.codex.refreshAccount(), r.codex.refreshAccount()]
    assert.equal(a, b)
    await a
    assert.equal(r.fake.count('account/read'), 5)

    r.fake.notify('account/updated', {})
    await until(() => r.fake.count('account/read') === 6)
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'x' })
    await until(() => r.host.session(id)!.state === 'idle' && r.fake.count('account/read') === 7)
  } finally { await r.done() }
})

test('a reconnect re-reads the account', async () => {
  const r = await rig({ timing: { retryBaseMs: 10, retryMaxMs: 20 } })
  try {
    await r.codex.needLink()
    await until(() => r.fake.count('account/read') === 1)
    r.fake.dropConnections()
    await until(() => r.fake.count('initialize') === 2)
    await until(() => r.fake.count('account/read') === 2)
    assert.equal(r.codex.isLinked(), true)
  } finally { await r.done() }
})

// The new-session sheet names the default the owner set (owner-approved 2026-11-09): config.toml's `model` can change
// under the daemon (the Default model card, a /model in Codex's own terminal), so it's read again on every ask.
test('models: the owner’s own default is read again on every ask, while Codex’s list stays cached', async () => {
  const r = await rig()
  try {
    r.fake.handlers['config/read'] = () => ({ config: { model: 'gpt-mini' } })
    assert.deepEqual((await r.codex.listModels()).map((m) => [m.value, m.isDefault]), [['gpt-test', false], ['gpt-mini', true]])
    r.fake.handlers['config/read'] = () => ({ config: { model: 'gpt-test', model_reasoning_effort: 'high' } })
    assert.deepEqual((await r.codex.listModels()).map((m) => [m.value, m.isDefault, m.defaultEffort]), [['gpt-test', true, 'high'], ['gpt-mini', false, 'low']])
    // Taken out: Codex's own default again.
    r.fake.handlers['config/read'] = () => ({ config: {} })
    assert.deepEqual((await r.codex.listModels()).map((m) => [m.value, m.isDefault]), [['gpt-test', true], ['gpt-mini', false]])
    assert.equal(r.fake.count('model/list'), 1, 'the list itself is kept for its hour')
    assert.equal(r.fake.count('config/read'), 3)
    // The config can't be read on a later ask: the rows from before, not an error.
    r.fake.handlers['config/read'] = () => { throw { code: -32000, message: 'gone' } }
    assert.deepEqual((await r.codex.listModels()).map((m) => [m.value, m.isDefault]), [['gpt-test', true], ['gpt-mini', false]])
  } finally { await r.done() }
})

test('models: the owner’s own model and effort, hidden ones gone, an hour’s cache, fresh, no config', async () => {
  const r = await rig()
  try {
    r.fake.handlers['config/read'] = () => ({ config: { model: 'gpt-mini', model_reasoning_effort: 'low' } })
    const rows = await r.codex.listModels()
    assert.deepEqual(rows, [
      { value: 'gpt-test', name: 'GPT Test', description: 'The test model', efforts: ['low', 'high'], defaultEffort: 'low', isDefault: false },
      { value: 'gpt-mini', name: 'GPT Mini', description: null, efforts: ['low'], defaultEffort: 'low', isDefault: true },
    ])
    assert.equal(r.fake.count('turn/start'), 0)
    await r.codex.listModels()
    assert.equal(r.fake.count('model/list'), 1)
    assert.equal((r.codex.usageStrip({ id: 'x', model: 'gpt-mini' }) as any).modelName, 'GPT Mini')

    r.fake.handlers['config/read'] = () => ({ config: { model: 'gpt-test', model_reasoning_effort: 'high' } })
    const fresh = await r.codex.listModels(true)
    assert.equal(r.fake.count('model/list'), 2)
    assert.deepEqual(fresh.map((m) => [m.value, m.isDefault, m.defaultEffort]), [['gpt-test', true, 'high'], ['gpt-mini', false, 'low']])

    // own model not visible: Codex's own default
    r.fake.handlers['config/read'] = () => ({ config: { model: 'gpt-secret', model_reasoning_effort: 'high' } })
    assert.deepEqual((await r.codex.listModels(true)).map((m) => [m.value, m.isDefault, m.defaultEffort]), [['gpt-test', true, 'low'], ['gpt-mini', false, 'low']])
    // an effort the model doesn't take
    r.fake.handlers['config/read'] = () => ({ config: { model: 'gpt-mini', model_reasoning_effort: 'xhigh' } })
    assert.deepEqual((await r.codex.listModels(true)).find((m) => m.value === 'gpt-mini')!.defaultEffort, 'low')
    // no config at all
    r.fake.handlers['config/read'] = () => { throw { code: -32601, message: 'Method not found' } }
    assert.deepEqual((await r.codex.listModels(true)).map((m) => [m.value, m.isDefault]), [['gpt-test', true], ['gpt-mini', false]])
  } finally { await r.done() }
})
