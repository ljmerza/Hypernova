import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { CodexRefused } from '../../src/codex/core.ts'
import { rig, until, pause, linesOf } from './helpers.ts'

const stateOf = (dir: string) => JSON.parse(fs.readFileSync(path.join(dir, 'codex-state.json'), 'utf8'))

test('turning on connects; the state file while on and off', async () => {
  const r = await rig({ codexOn: false })
  try {
    let changes = 0
    let turnedOn = 0
    r.codex.onConnectionChange(() => changes++)
    r.codex.onTurnedOn(() => turnedOn++)
    r.codex.startLink()
    assert.deepEqual(stateOf(r.host.stateDir), { ok: false, socket: null, binary: null, version: null })
    assert.equal(r.fake.count('initialize'), 0)

    r.codex.setEnabled(true)
    assert.equal(r.host.codexOn, true)
    assert.equal(turnedOn, 1)
    await until(() => r.codex.isLinked())
    const s = stateOf(r.host.stateDir)
    assert.deepEqual(Object.keys(s).sort(), ['binary', 'ok', 'socket', 'version'])
    assert.deepEqual(s, { ok: true, socket: r.fake.socketPath, binary: r.bin, version: '0.164.0' })
    assert.equal(r.codex.socketInUse(), r.fake.socketPath)
    assert.ok(r.host.logs.includes(`codex: connected 0.164.0 ${r.fake.socketPath}`))
    assert.ok(r.host.traces.some((t) => t.area === 'proc' && t.event === 'codex-connected'))
    assert.ok(changes >= 2)
    assert.equal(r.codex.describe()!.linked, true)

    r.codex.setEnabled(true) // same value: nothing
    assert.equal(turnedOn, 1)

    r.codex.setEnabled(false)
    assert.equal(r.host.codexOn, false)
    assert.equal(r.codex.isLinked(), false)
    assert.equal(r.codex.liveLink(), null)
    assert.deepEqual(stateOf(r.host.stateDir), { ok: false, socket: null, binary: null, version: null })
    assert.equal(r.codex.describe()!.identity, null)
    await until(() => r.fake.connections === 0)
  } finally { await r.done() }
})

test('refusals: codex_missing, codex_outdated (only --version runs), codex_disabled', async () => {
  const r = await rig({ version: '0.162.0' })
  try {
    const old = await r.codex.needLink().catch((e) => e)
    assert.ok(old instanceof CodexRefused)
    assert.equal(old.status, 409)
    assert.equal(old.code, 'codex_outdated')
    assert.equal(old.message, 'Hypernova needs Codex 0.163.0 or later (this one is 0.162.0). Run `codex update`.')
    assert.deepEqual(linesOf(path.join(r.binDir, 'calls.log')), [])
    assert.equal(r.fake.count('initialize'), 0)
    const d = r.codex.describe()!
    assert.equal(d.present, false)
    assert.equal(d.issue, 'Hypernova needs Codex 0.163.0 or later (this one is 0.162.0).')
    const start = await r.codex.startConversation({ cwd: '/w', prompt: 'hi' }).catch((e) => e)
    assert.equal(start.code, 'codex_missing')
    assert.equal(start.message, 'Codex isn’t installed on this computer, or it’s too old for Hypernova.')

    process.env.HYPERNOVA_CODEX = path.join(r.binDir, 'missing')
    const none = await r.codex.needLink().catch((e) => e)
    assert.equal(none.status, 409)
    assert.equal(none.code, 'codex_missing')
    assert.equal(none.message, 'Codex isn’t installed on this computer.')
    assert.equal(r.codex.describe(), null)

    r.host.codexOn = false
    const off = await r.codex.needLink().catch((e) => e)
    assert.equal(off.status, 409)
    assert.equal(off.code, 'codex_disabled')
    assert.equal(off.message, 'Codex is turned off for Hypernova. On your computer, run hypernova codex on.')
  } finally { await r.done() }
})

test('connecting twice at once makes one attempt', async () => {
  const r = await rig()
  try {
    const [a, b] = await Promise.all([r.codex.needLink(), r.codex.needLink()])
    assert.equal(a, b)
    assert.equal(r.fake.count('initialize'), 1)
    assert.equal(await r.codex.needLink(), a)
    assert.equal(r.fake.count('initialize'), 1)
  } finally { await r.done() }
})

test('a dropped connection is retried with a doubling backoff up to its limit; turning off stops it', async () => {
  // The backoff is injectable (openCodex's optional second argument); here 25 ms doubling to 100 ms.
  const r = await rig({ timing: { retryBaseMs: 25, retryMaxMs: 100 } })
  try {
    await r.codex.needLink()
    r.fake.refuse = true
    const from = r.fake.upgrades.length
    r.fake.dropConnections()
    await until(() => r.fake.upgrades.length >= from + 5, 3000, 'retries')
    const times = r.fake.upgrades.slice(from, from + 5)
    const gaps = times.slice(1).map((t, i) => t - times[i]!)
    // expected 50, 100, 100, 100 (the first retry came 25 ms after the drop)
    assert.ok(gaps[0]! >= 45 && gaps[0]! < 95, `gaps ${gaps}`)
    for (const g of gaps.slice(1)) assert.ok(g >= 95 && g < 180, `gaps ${gaps}`)
    assert.match(r.codex.problem()!, /^Couldn’t reach Codex: /)
    assert.equal(r.codex.describe()!.issue, r.codex.problem())
    assert.ok(r.host.logs.includes('codex: disconnected'))
    assert.deepEqual(stateOf(r.host.stateDir).ok, false)
    const err = await r.codex.needLink().catch((e) => e)
    assert.equal(err.status, 503)
    assert.equal(err.code, 'codex_unreachable')
    assert.match(err.message, /^Couldn’t reach Codex: /)

    // back up: reconnects by itself, the backoff starts over
    r.fake.refuse = false
    await until(() => r.codex.isLinked(), 2000, 'reconnect')
    assert.equal(r.codex.problem(), null)

    r.fake.refuse = true
    const n = r.fake.upgrades.length
    const dropAt = Date.now()
    r.fake.dropConnections()
    await until(() => r.fake.upgrades.length > n, 1000, 'first retry')
    assert.ok(r.fake.upgrades[n]! - dropAt < 70, 'the backoff started over at its base')
    r.codex.setEnabled(false)
    const m = r.fake.upgrades.length
    await pause(250)
    assert.equal(r.fake.upgrades.length, m)
    assert.deepEqual(stateOf(r.host.stateDir), { ok: false, socket: null, binary: null, version: null })
    assert.equal(r.codex.problem(), null)
  } finally { await r.done() }
})

test('a connection made after being turned off is dropped', async () => {
  const r = await rig({ timing: { retryBaseMs: 20, retryMaxMs: 40 } })
  try {
    r.fake.handlers['initialize'] = () => new Promise((res) => setTimeout(() => res({}), 80))
    const p = r.codex.needLink().catch((e) => e)
    await r.fake.waitFor('initialize')
    r.codex.setEnabled(false)
    const err = await p
    assert.ok(err instanceof CodexRefused)
    assert.equal(err.code, 'codex_disabled')
    assert.equal(err.message, 'Codex is turned off for Hypernova.')
    assert.equal(r.codex.problem(), null)
    assert.equal(r.codex.isLinked(), false)
    await until(() => r.fake.connections === 0)
    await pause(100)
    assert.equal(r.fake.count('initialize'), 1)
    assert.equal(stateOf(r.host.stateDir).ok, false)
  } finally { await r.done() }
})
