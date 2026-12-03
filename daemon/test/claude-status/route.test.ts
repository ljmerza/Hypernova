// GET /v1/agents/status and POST /v1/agents/status/read through the daemon's real HTTP side, with the probe
// over a stand-in terminal (fake-host.ts): who may ask, what's kept and for how long, Read again, and that
// nothing but `/status` is typed. Every folder is a scratch one; no program runs.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, callDaemon, scratchDir, usePorts } from '../helpers/e2e.ts'
import { fakeClock, fakeHost } from './fake-host.ts'

const scratch = scratchDir('hn-status-route-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_WSL = '0'
mkdirSync(process.env.HOME, { recursive: true })
mkdirSync(process.env.CLAUDE_CONFIG_DIR, { recursive: true })
const fakeClaude = join(scratch, 'claude-bin')
writeFileSync(fakeClaude, '#!/bin/sh\necho "9.9.9 (Claude Code)"\n')
chmodSync(fakeClaude, 0o755)
process.env.CLAUDE_BIN = fakeClaude

const { api: API } = await usePorts()
const { openListeners: startServers } = await import('../../src/http.ts')
const { storePhone: addDevice, settings } = await import('../../src/store.ts')
const { useStatusProbe } = await import('../../src/claude-status.ts')
const { openStatusProbe, RETAIN_MS: KEEP_MS } = await import('../../src/claude-status/probe.ts')
settings.lanAccess = false
const TOKEN = 'status-route-test-device-token-0123456789ab'
addPhone(addDevice, TOKEN, { name: 'Pixel', model: 'Pixel 9' })

const clock = fakeClock()
const stand = fakeHost(join(scratch, 'status-probe'), {})
useStatusProbe(openStatusProbe(stand.host, clock))

let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 100; i++) {
    try {
      if ((await fetch(`http://127.0.0.1:${API}/api/health`)).ok) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  useStatusProbe(null)
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

const call = (method: string, path: string, body?: unknown, token: string | null = TOKEN) => callDaemon(API, token, method, path, body)

test('only a paired phone may ask', async () => {
  const none = await call('GET', '/api/engines/health-report?engine=claude', undefined, null)
  assert.equal(none.status, 401)
  const wrong = await call('POST', '/api/engines/health-report/refresh', { engine: 'claude' }, 'not-a-token-of-any-device-0123456789')
  assert.equal(wrong.status, 401)
  assert.equal(stand.seen.started.length, 0, 'nothing started for a refused ask')
})

test('Codex has no status page', async () => {
  const r = await call('GET', '/api/engines/health-report?engine=codex')
  assert.equal(r.status, 400)
  assert.equal(r.json.refusal.cause, 'unknown_engine')
})

test('opening the page reads once and keeps it; Read again reads afresh', async () => {
  const first = await call('GET', '/api/engines/health-report?engine=claude')
  assert.equal(first.status, 200)
  assert.equal(first.json.engine, 'claude')
  assert.equal(first.json.present, true)
  assert.equal(first.json.release, '2.1.327')
  assert.equal(first.json.problemsShown, true)
  assert.equal(first.json.problems.length, 9)
  assert.equal(first.json.moment, clock.now())
  assert.equal(stand.seen.started.length, 1)
  const kept = await call('GET', '/api/engines/health-report')
  assert.equal(kept.json.moment, first.json.moment)
  assert.equal(stand.seen.started.length, 1, 'kept')
  clock.t += 6_000
  const again = await call('POST', '/api/engines/health-report/refresh', { engine: 'claude' })
  assert.equal(again.status, 200)
  assert.equal(stand.seen.started.length, 2)
  assert.ok(again.json.moment > first.json.moment)
  clock.t += KEEP_MS
  await call('GET', '/api/engines/health-report?engine=claude')
  assert.equal(stand.seen.started.length, 3, 'read again once it’s 5 minutes old')
  assert.ok(stand.seen.typed.every((t) => t === '/status'), 'nothing but /status was ever typed')
  assert.ok(stand.seen.keys.every((k) => k === '\x1b'))
})

test('the answer carries no session id, email or organization', async () => {
  const r = await call('GET', '/api/engines/health-report?engine=claude')
  const text = JSON.stringify(r.json)
  for (const never of ['0a1b2c3d-4e5f', 'Session ID', 'Peer address', '"cwd"', 'Email', '"Organization"']) assert.ok(!text.includes(never), never)
})
