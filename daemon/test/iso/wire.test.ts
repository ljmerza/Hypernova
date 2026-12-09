// Isolated sessions on the wire for the apps (docs/PROTOCOL.md, "Isolated sessions"): the server's isolated settings as
// data (GET and PUT /api/isolated/setup), building the image from here (POST /api/isolated/image), a session's end checks
// (GET /api/chats/{chat}/isolated-checks) and Restore (POST …/{check}/restore), each confirm the server's own.
// No Docker: the image's builder is a stand-in.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon, throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-iso-wire-', { real: true, ports: true, make: ['home/proj/.claude'] })
const { settings } = await import('../../src/store.ts')
const { CHECKS_FILE, QUARANTINE_DIR } = await import('../../src/iso/paths.ts')
const setup = await import('../../src/iso/setup.ts')
const { storeToken } = await import('../../src/iso/token.ts')
const daemon = await pairedDaemon({ token: 'iso-wire-test-device-token-0123456789' })
const call = daemon.call
const S = settings as Record<string, unknown>
const proj = join(place.home, 'proj')

let builds = 0
let canBuild = true
setup.useImageBuilder({ canBuild: () => canBuild, build: async () => { builds++ } })

const fieldOf = (j: any, f: string) => j.fields.find((x: any) => x.field === f)

test('setup: off by default, with why and how; the fields as data, no token value anywhere', async () => {
  delete S.isolated
  const r = await call('GET', '/api/isolated/setup')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.isReady, false)
  assert.equal(r.json.obstacle, 'isolated_off')
  assert.match(r.json.guidance, /off/)
  assert.deepEqual(r.json.fields.map((f: any) => [f.field, f.widget]), [['isolated', 'toggle'], ['token', 'status'], ['image', 'status'], ['isolatedHostPorts', 'ports']])
  assert.equal(fieldOf(r.json, 'isolated').setTo, false)
  assert.equal(fieldOf(r.json, 'token').condition, 'absent')
  assert.equal(fieldOf(r.json, 'token').invocation, 'hypernova isolated token --setup')
  assert.equal(fieldOf(r.json, 'image').condition, 'absent')
  assert.deepEqual(fieldOf(r.json, 'isolatedHostPorts').setTo, [8123])
  storeToken('sk-fake-wire-secret-value')
  const again = await call('GET', '/api/isolated/setup')
  assert.equal(fieldOf(again.json, 'token').condition, 'stored')
  assert.ok(!JSON.stringify(again.json).includes('sk-fake-wire-secret-value'), 'never the value')
})

test('turning it on asks the server’s confirm; off doesn’t', async () => {
  delete S.isolated
  const ask = await call('PUT', '/api/isolated/setup', { field: 'isolated', setTo: true })
  assert.equal(ask.status, 403, JSON.stringify(ask.json))
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.match(ask.json.refusal.sentence, /every permission ask skipped/)
  assert.equal(S.isolated, undefined, 'nothing changed')
  const on = await call('PUT', '/api/isolated/setup', { field: 'isolated', setTo: true, sure: true })
  assert.equal(on.status, 200, JSON.stringify(on.json))
  assert.equal(S.isolated, true)
  assert.equal(fieldOf(on.json, 'isolated').setTo, true)
  assert.notEqual(on.json.obstacle, 'isolated_off')
  const off = await call('PUT', '/api/isolated/setup', { field: 'isolated', setTo: false })
  assert.equal(off.status, 200)
  assert.equal(S.isolated, false)
})

test('ports: a new one asks; taking one away doesn’t; bad lists and other fields refused', async () => {
  delete S.isolatedHostPorts
  const ask = await call('PUT', '/api/isolated/setup', { field: 'isolatedHostPorts', setTo: [8123, 1883] })
  assert.equal(ask.status, 403)
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.match(ask.json.refusal.sentence, /1883/)
  assert.equal((await call('PUT', '/api/isolated/setup', { field: 'isolatedHostPorts', setTo: [8123, 1883], sure: true })).status, 200)
  assert.deepEqual(S.isolatedHostPorts, [8123, 1883])
  assert.equal((await call('PUT', '/api/isolated/setup', { field: 'isolatedHostPorts', setTo: [1883] })).status, 200, 'fewer: no confirm')
  assert.deepEqual(S.isolatedHostPorts, [1883])
  for (const setTo of [[0], [70000], ['80'], 'x', Array.from({ length: 17 }, (_, i) => i + 1)]) {
    const r = await call('PUT', '/api/isolated/setup', { field: 'isolatedHostPorts', setTo, sure: true })
    assert.equal(r.status, 400, JSON.stringify(setTo))
    assert.equal(r.json.refusal.cause, 'setting_wrong')
  }
  for (const field of ['token', 'image', 'isolatedHomeAddresses', 'nope']) {
    assert.equal((await call('PUT', '/api/isolated/setup', { field, setTo: true, sure: true })).json.refusal.cause, 'setting_wrong', field)
  }
})

test('the image: built from here only after the confirm, and never from a git checkout', async () => {
  canBuild = false
  const refused = await call('POST', '/api/isolated/image', { sure: true })
  assert.equal(refused.status, 409)
  assert.equal(refused.json.refusal.cause, 'isolated_image_source')
  assert.equal(fieldOf((await call('GET', '/api/isolated/setup')).json, 'image').canBuild, false)
  canBuild = true
  const ask = await call('POST', '/api/isolated/image', {})
  assert.equal(ask.status, 403)
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.equal(builds, 0)
  const go = await call('POST', '/api/isolated/image', { sure: true })
  assert.equal(go.status, 202, JSON.stringify(go.json))
  assert.ok(['building', 'absent', 'built'].includes(fieldOf(go.json, 'image').condition))
  await new Promise((r) => setTimeout(r, 50))
  assert.equal(builds, 1)
})

// An end check as iso/sessions.ts keeps it, with a quarantined file to restore.
const SESSION = '0f1e2d3c-4b5a-4968-8778-695a4b3c2d1e'
function seedCheck(): string {
  const q = join(QUARANTINE_DIR, 'abcdefghij', '0')
  mkdirSync(join(q, '.claude'), { recursive: true })
  writeFileSync(join(q, '.mcp.json'), '{"mcpServers":{"wanted":{"command":"node"}}}\n')
  writeFileSync(join(q, '.claude', 'settings.local.json'), '{}\n')
  writeFileSync(join(proj, '.mcp.json'), '{"mcpServers":{}}\n')
  writeFileSync(CHECKS_FILE, JSON.stringify([{
    ref: 'abcdefghij', sessionIds: [SESSION], endedTime: 1_700_000_000_000, why: 'ended',
    folders: [{ path: proj, quarantine: q, quarantined: [{ path: '.mcp.json', what: 'changed' }, { path: '.claude/settings.local.json', what: 'new' }],
      restored: ['.envrc'], stripped: ['bin/tool'], outsideLinks: ['out'], specials: ['pipe'], watchedChanges: [{ path: 'docker-compose.yml', what: 'changed' }],
      claudeMdChanges: [{ path: 'CLAUDE.md', what: 'changed' }], cut: false }],
  }]))
  return q
}

test('a session’s end checks, as the wire has them; none for another session', async () => {
  seedCheck()
  const r = await call('GET', `/api/chats/${SESSION}/isolated-checks`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual(r.json.checks, [{
    ref: 'abcdefghij', endedTime: 1_700_000_000_000, cause: 'closed',
    directories: [{ location: proj, quarantined: [{ location: '.mcp.json', edit: 'changed', restoredTime: null }, { location: '.claude/settings.local.json', edit: 'new', restoredTime: null }],
      putBack: ['.envrc'], stripped: ['bin/tool'], outsideLinks: ['out'], specials: ['pipe'], watchedChanges: [{ location: 'docker-compose.yml', edit: 'changed' }],
      claudeMdChanges: [{ location: 'CLAUDE.md', edit: 'changed' }], isCut: false }],
  }])
  assert.ok(!JSON.stringify(r.json).includes('quarantine/'), 'the server’s own folders stay on the server')
  assert.deepEqual((await call('GET', '/api/chats/11111111-2222-4333-8444-555555555555/isolated-checks')).json.checks, [])
})

test('Restore: the server’s confirm first, then the file goes back and is marked; twice, or a bad path, refused', async () => {
  const q = seedCheck()
  const at = `/api/chats/${SESSION}/isolated-checks/abcdefghij/restore`
  const ask = await call('POST', at, { directory: proj, location: '.mcp.json' })
  assert.equal(ask.status, 403)
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.match(ask.json.refusal.sentence, /may run code/)
  assert.equal(readFileSync(join(proj, '.mcp.json'), 'utf8'), '{"mcpServers":{}}\n', 'nothing moved')
  const done = await call('POST', at, { directory: proj, location: '.mcp.json', sure: true })
  assert.equal(done.status, 200, JSON.stringify(done.json))
  assert.match(readFileSync(join(proj, '.mcp.json'), 'utf8'), /wanted/)
  assert.ok(!existsSync(join(q, '.mcp.json')))
  assert.equal(typeof done.json.checks[0].directories[0].quarantined[0].restoredTime, 'number')
  assert.equal((await call('POST', at, { directory: proj, location: '.mcp.json', sure: true })).json.refusal.cause, 'restore_refused', 'twice')
  assert.equal((await call('POST', at, { directory: proj, location: '../x', sure: true })).json.refusal.cause, 'restore_refused')
  assert.equal((await call('POST', at, { directory: '/etc', location: '.mcp.json', sure: true })).json.refusal.cause, 'restore_refused', 'not its folder')
  assert.equal((await call('POST', `/api/chats/${SESSION}/isolated-checks/zzzzzzzzzz/restore`, { directory: proj, location: '.mcp.json', sure: true })).status, 404)
})
