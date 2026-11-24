// Change 2: the names clients see. Each test carries its own expectations (nothing here reads outside work/).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import path from 'node:path'
import { CodexRefused } from '../../src/codex/core.ts'
import { rig, until } from './helpers.ts'

// The state's keys as clients see them, in order (the server adds `upgrade` after `startMode` itself).
const STATE_KEYS = ['present', 'isOn', 'linked', 'release', 'lower', 'location', 'issue', 'identity', 'allowance', 'startMode']
const IDENTITY_KEYS = ['loggedIn', 'variety', 'tier']
const ALLOWANCE_KEYS = ['shortWindow', 'weeklyWindow', 'capped', 'seenTime']
const WINDOW_KEYS = ['percentUsed', 'refillTime']
const MODEL_KEYS = ['setTo', 'handle', 'about', 'thinkingLevels', 'usualEffort', 'isUsual']

const OLD_STATE_WORDS = ['available', 'enabled', 'connected', 'version', 'min', 'path', 'problem', 'account', 'usage', 'signedIn', 'planType', 'fiveHour', 'sevenDay', 'limited', 'observedAt', 'pct', 'resetsAt']

/** Every key of a JSON value, at any depth. */
function keysOf(v: unknown, out = new Set<string>()): Set<string> {
  if (Array.isArray(v)) for (const x of v) keysOf(x, out)
  else if (v && typeof v === 'object') for (const [k, x] of Object.entries(v)) { out.add(k); keysOf(x, out) }
  return out
}

test('the state: exactly the new keys, in order, with a signed-in account and usage windows inside', async () => {
  const r = await rig()
  try {
    await r.codex.needLink()
    await until(() => r.codex.describe()?.identity !== null && r.codex.describe()?.allowance !== null)
    const d: any = r.codex.describe()
    assert.deepEqual(Object.keys(d), STATE_KEYS)
    assert.deepEqual(Object.keys(d.identity), IDENTITY_KEYS)
    assert.deepEqual(d.identity, { loggedIn: true, variety: 'chatgpt', tier: 'plus' })
    assert.deepEqual(Object.keys(d.allowance), ALLOWANCE_KEYS)
    assert.deepEqual(Object.keys(d.allowance.shortWindow), WINDOW_KEYS)
    assert.deepEqual(Object.keys(d.allowance.weeklyWindow), WINDOW_KEYS)
    assert.equal(d.allowance.shortWindow.percentUsed, 12)
    assert.equal(d.allowance.weeklyWindow.percentUsed, 40)
    assert.equal(d.allowance.capped, false)
    assert.equal(typeof d.allowance.seenTime, 'number')
    assert.equal(d.startMode, 'default', 'the start mode word stays')
    for (const w of OLD_STATE_WORDS) assert.ok(!keysOf(d).has(w), `no ${w}`)

    // off: the same keys, nothing inside
    r.codex.setEnabled(false)
    const off: any = r.codex.describe()
    assert.deepEqual(Object.keys(off), STATE_KEYS)
    assert.equal(off.isOn, false)
    assert.equal(off.identity, null)
    assert.equal(off.allowance, null)
  } finally { await r.done() }
})

test('the message: exactly topic and codex, topic codex.changed', async () => {
  const r = await rig({ codexOn: false })
  try {
    r.codex.announce()
    r.codex.setEnabled(true)
    await until(() => r.host.broadcasts.some((b) => b.codex?.identity !== null && b.codex?.allowance !== null))
    assert.ok(r.host.broadcasts.length >= 2)
    for (const b of r.host.broadcasts) {
      assert.deepEqual(Object.keys(b), ['topic', 'codex'])
      assert.equal(b.topic, 'codex.changed')
      assert.deepEqual(Object.keys(b.codex), STATE_KEYS)
    }
    assert.deepEqual(r.host.broadcasts.at(-1).codex, r.codex.describe())
  } finally { await r.done() }
})

test('a model row: exactly the new keys, in order; the effort words stay', async () => {
  const r = await rig()
  try {
    const rows = await r.codex.listModels()
    assert.ok(rows.length >= 2)
    for (const row of rows) assert.deepEqual(Object.keys(row), MODEL_KEYS)
    assert.deepEqual(rows[0], { setTo: 'gpt-test', handle: 'GPT Test', about: 'The test model', thinkingLevels: ['low', 'high'], usualEffort: 'low', isUsual: true })
    // the token book still finds a model's display name
    assert.equal((r.codex.usageStrip({ id: 'x', model: 'gpt-test' })).modelCaption, 'GPT Test')
  } finally { await r.done() }
})

test('the token book still gets today’s window names', async () => {
  const r = await rig()
  try {
    await r.codex.needLink()
    await until(() => r.codex.describe()?.allowance !== null)
    const d: any = r.codex.describe()
    // tokens.ts reads `pct`/`resetsAt` under `fiveHour`/`sevenDay` from limits(); the strip
    // shows those numbers under its own names, so they come through only if limits() used today's names
    const strip = r.codex.usageStrip({ id: 'none', model: 'gpt-test' })
    assert.equal(typeof d.allowance.shortWindow.percentUsed, 'number')
    assert.equal(typeof d.allowance.weeklyWindow.refillTime, 'number')
    assert.deepEqual(strip.shortWindow, { percentUsed: d.allowance.shortWindow.percentUsed, refillTime: d.allowance.shortWindow.refillTime })
    assert.deepEqual(strip.weeklyWindow, { percentUsed: d.allowance.weeklyWindow.percentUsed, refillTime: d.allowance.weeklyWindow.refillTime })
    assert.equal(strip.allowanceFrom, 'from_anthropic')
    // off: no windows for the strip either
    r.codex.setEnabled(false)
    const off = r.codex.usageStrip({ id: 'none', model: 'gpt-test' })
    assert.equal(off.shortWindow, null)
    assert.equal(off.weeklyWindow, null)
    assert.equal(off.allowanceFrom, 'nothing')
  } finally { await r.done() }
})

/** The refusal a promise ends with. */
async function refusal(p: Promise<unknown>): Promise<CodexRefused> {
  const e = await p.then(() => assert.fail('expected a refusal'), (x) => x)
  assert.ok(e instanceof CodexRefused, String(e))
  return e
}

test('each renamed code is the one thrown in its case', async () => {
  // words_missing, chat_missing, never_begun, codex_said_no
  {
    const r = await rig()
    try {
      assert.equal((await refusal(r.codex.startConversation({ cwd: '/w', prompt: '  ' }))).code, 'words_missing')
      assert.equal((await refusal(r.codex.sendPrompt('nope', 'x'))).code, 'chat_missing')
      const now = Date.now()
      r.codex.saveRecord({ id: 'never-1', cwd: '/w', title: 'x', model: null, effort: null, mode: 'read-only', createdAt: now, lastActivityAt: now, origin: 'hypernova', started: false })
      r.codex.restoreOnBoot()
      assert.equal((await refusal(r.codex.sendPrompt('never-1', 'x'))).code, 'never_begun')
      r.fake.handlers['thread/start'] = () => { throw { code: -32000, message: 'no' } }
      assert.equal((await refusal(r.codex.startConversation({ cwd: '/w', prompt: 'hi' }))).code, 'codex_said_no')
    } finally { await r.done() }
  }
  // codex_unreachable, codex_disabled
  {
    const r = await rig({ timing: { retryBaseMs: 1000, retryMaxMs: 1000 } })
    try {
      r.fake.refuse = true
      const e = await refusal(r.codex.needLink())
      assert.equal(e.code, 'codex_unreachable')
      assert.equal(e.status, 503)
      r.codex.setEnabled(false)
      assert.equal((await refusal(r.codex.needLink())).code, 'codex_disabled')
    } finally { await r.done() }
  }
  // codex_outdated, codex_missing
  {
    const r = await rig({ version: '0.162.0' })
    try {
      assert.equal((await refusal(r.codex.needLink())).code, 'codex_outdated')
      assert.equal((await refusal(r.codex.startConversation({ cwd: '/w', prompt: 'hi' }))).code, 'codex_missing')
      process.env.HYPERNOVA_CODEX = path.join(r.binDir, 'missing')
      assert.equal((await refusal(r.codex.needLink())).code, 'codex_missing')
    } finally { await r.done() }
  }
})
