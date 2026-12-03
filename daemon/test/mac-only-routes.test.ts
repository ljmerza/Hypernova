// The Mac-only features' routes on a Linux server (docs/PROTOCOL.md, "Mac-only features"): asked
// anyway, each answers 501 `unavailable` naming its feature, with the snapshot's sentence, rather
// than failing: a terminal window on the server's screen (POST …/open, signing in "on the Mac"). On
// a Mac these open windows, so the file runs on Linux only.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, scratchDir, usePorts } from './helpers/e2e.ts'

const LINUX = process.platform === 'linux'
const scratch = scratchDir('hn-maconly-', false)
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
// Plain Linux, not WSL (whose sentences differ: platform/platform.test.ts).
process.env.HYPERNOVA_WSL = '0'
mkdirSync(process.env.HOME, { recursive: true })
const fakeClaude = join(scratch, 'claude-bin')
writeFileSync(fakeClaude, '#!/bin/sh\necho "9.9.9 (Claude Code)"\n')
chmodSync(fakeClaude, 0o755)
process.env.CLAUDE_BIN = fakeClaude

const { api: API } = await usePorts()

const { openListeners: startServers } = await import('../src/http.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const hub = await import('../src/hub.ts')
const { MISSING_HERE: UNAVAILABLE } = await import('../src/platform.ts')
settings.lanAccess = false
const TOKEN = 'maconly-test-device-token-0123456789abcdef'
addPhone(addDevice, TOKEN, { name: 'Pixel', model: 'Pixel 9' })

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
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

async function call(method: string, path: string, body?: unknown): Promise<{ status: number; json: any }> {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, {
    method,
    headers: { authorization: `Bearer ${TOKEN}`, protocol: '2', ...(body === undefined ? {} : { 'content-type': 'application/json' }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: r.status, json: await r.json() }
}

const skip = !LINUX && 'a Mac has these features'

test('POST …/show-window on Linux: 501 feature_missing {capability: "showWindow"} with its sentence; a session with no shared terminal is 409 no_terminal first', { skip }, async () => {
  // A session in a shared terminal (its holder needn't run: the feature is checked before the terminal is looked up).
  hub.upsertChat('sess-term', { workFolder: scratch, startedIn: 'tty', heading: 'In a terminal', condition: 'resting', tty: { ref: 'f0f0f0f0f0', computerCols: 0, handsetCols: 0 } })
  const r = await call('POST', '/api/chats/sess-term/show-window', {})
  assert.equal(r.status, 501)
  assert.equal(r.json.refusal.cause, 'feature_missing')
  assert.equal(r.json.refusal.capability, 'showWindow')
  assert.equal(r.json.refusal.sentence, UNAVAILABLE.showWindow)
  assert.match(r.json.refusal.sentence, /hn attach/)

  hub.upsertChat('sess-sdk', { workFolder: scratch, startedIn: 'this_app', heading: 'No terminal', condition: 'resting' })
  const none = await call('POST', '/api/chats/sess-sdk/show-window', {})
  assert.equal(none.status, 409)
  assert.equal(none.json.refusal.cause, 'tty_missing')
  assert.equal((await call('POST', '/api/chats/no-such/show-window', {})).json.refusal.cause, 'chat_missing')

  // The snapshot says so before anyone asks: the phone hides the button.
  const snap = await call('GET', '/api/overview')
  assert.equal(snap.json.computer.missingFeatures.showWindow, UNAVAILABLE.showWindow)
})

test('signing in "on the Mac" on Linux: 501 feature_missing {capability: "showWindow"}; a bad where is 400', { skip }, async () => {
  const r = await call('POST', '/api/identity/signin', { place: 'computer' })
  assert.equal(r.status, 501)
  assert.equal(r.json.refusal.cause, 'feature_missing')
  assert.equal(r.json.refusal.capability, 'showWindow')
  assert.equal((await call('POST', '/api/identity/signin', { place: 'tv' })).json.refusal.cause, 'place_wrong')
})

test('the snapshot on Linux: no battery, and the Mac-only features each named', { skip }, async () => {
  const snap = await call('GET', '/api/overview')
  assert.equal(snap.json.computer.power, null)
  assert.deepEqual(Object.keys(snap.json.computer.missingFeatures).sort(), ['power', 'showWindow'])
})

test('Stay awake is gone: its route is an unknown endpoint and the snapshot has no field for it, which is what an older app reads as a server without it', async () => {
  for (const [method, body] of [['GET', undefined], ['POST', { mode: 'working' }], ['POST', { extend: true }]] as const) {
    const r = await call(method, '/api/computer/awake', body)
    assert.equal(r.status, 404, `${method} ${JSON.stringify(body)}`)
    assert.equal(r.json.refusal.cause, 'nothing_there')
  }
  assert.equal('awake' in (await call('GET', '/api/overview')).json.computer, false)
})
