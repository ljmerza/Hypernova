// Isolated sessions on the wire for the apps (docs/PROTOCOL.md, "Isolated sessions"): the server's isolated settings as
// data (GET and PUT /api/isolated/setup), building the image from here (POST /api/isolated/image), a session's end checks
// (GET /api/chats/{chat}/isolated-checks) and Restore (POST …/{check}/restore), each confirm the server's own.
// No Docker: the image's builder is a stand-in.
import { test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon, throwaway } from '../helpers/kit.ts'

// Isolated sessions run on a Linux server only (iso/here.ts, iso/here.test.ts): elsewhere their routes answer feature_missing,
// so these are skipped.
const LINUX_ONLY = process.platform !== 'linux' && 'isolated sessions run on a Linux server only'
const test = (name: string, fn: () => void | Promise<void>) => anyTest(name, { skip: LINUX_ONLY }, fn)

const place = await throwaway('hn-iso-wire-', { real: true, ports: true, make: ['home/proj/.claude'] })
// Settings an older server wrote: its list of server ports, which this one ignores and drops at the next save.
mkdirSync(place.support, { recursive: true })
writeFileSync(join(place.support, 'settings.json'), JSON.stringify({ isolatedHostPorts: [9000, 9001] }))
const { settings } = await import('../../src/store.ts')
const { CHECKS_FILE, IMAGE_FILE, QUARANTINE_DIR } = await import('../../src/iso/paths.ts')
const setup = await import('../../src/iso/setup.ts')
const { storeToken } = await import('../../src/iso/token.ts')
const daemon = await pairedDaemon({ token: 'iso-wire-test-device-token-0123456789' })
const call = daemon.call
const S = settings as Record<string, unknown>
const proj = join(place.home, 'proj')

let builds = 0
let canBuild = true
let isCurrent = true
/** What the stand-in does for a build; by default nothing is recorded, as if none were there after it. */
let building = async (): Promise<void> => {}
setup.useImageBuilder({ canBuild: () => canBuild, isCurrent: () => isCurrent, build: () => { builds++; return building() } })
const haveImage = () => writeFileSync(IMAGE_FILE, JSON.stringify({ id: `sha256:${'a'.repeat(64)}`, builtTime: 1, from: '/opt/server' }))
const settle = () => new Promise((r) => setTimeout(r, 50))

const fieldOf = (j: any, f: string) => j.fields.find((x: any) => x.field === f)

test('setup: off by default, with why and how; the fields as data, no token value anywhere', async () => {
  delete S.isolated
  const r = await call('GET', '/api/isolated/setup')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.isReady, false)
  assert.equal(r.json.obstacle, 'isolated_off')
  assert.match(r.json.guidance, /off/)
  assert.deepEqual(r.json.fields.map((f: any) => [f.field, f.widget]), [['isolated', 'toggle'], ['token', 'status'], ['image', 'status'], ['isolatedLocalNetwork', 'toggle'], ['isolatedCommand', 'toggle'], ['isolatedNote', 'toggle'], ['isolatedNoteMode', 'choice'], ['isolatedCommandLimit', 'stops']])
  assert.equal(fieldOf(r.json, 'isolated').setTo, false)
  assert.equal(fieldOf(r.json, 'token').condition, 'absent')
  assert.equal(fieldOf(r.json, 'token').invocation, 'hypernova isolated token --setup')
  assert.equal(fieldOf(r.json, 'image').condition, 'absent')
  const net = fieldOf(r.json, 'isolatedLocalNetwork')
  assert.equal(net.heading, 'Allow local network')
  assert.equal(net.setTo, false, 'off by default')
  assert.equal(net.wantsConfirm, true)
  assert.match(net.about, /this server like any of them/)
  assert.ok(!JSON.stringify(r.json).includes('ports'), 'no port list anywhere')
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

const savedSettings = (): Record<string, unknown> => JSON.parse(readFileSync(join(place.support, 'settings.json'), 'utf8'))

test('the local network: turning it on asks the server’s confirm, naming every machine and this server; off doesn’t', async () => {
  delete S.isolatedLocalNetwork
  const ask = await call('PUT', '/api/isolated/setup', { field: 'isolatedLocalNetwork', setTo: true })
  assert.equal(ask.status, 403, JSON.stringify(ask.json))
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.match(ask.json.refusal.sentence, /every machine on this server’s network, this server included/)
  assert.equal(S.isolatedLocalNetwork, undefined, 'nothing changed')
  const on = await call('PUT', '/api/isolated/setup', { field: 'isolatedLocalNetwork', setTo: true, sure: true })
  assert.equal(on.status, 200, JSON.stringify(on.json))
  assert.equal(S.isolatedLocalNetwork, true)
  assert.equal(savedSettings().isolatedLocalNetwork, true, 'saved')
  assert.equal(fieldOf(on.json, 'isolatedLocalNetwork').setTo, true)
  assert.equal((await call('PUT', '/api/isolated/setup', { field: 'isolatedLocalNetwork', setTo: true })).status, 200, 'on again: nothing to confirm')
  const off = await call('PUT', '/api/isolated/setup', { field: 'isolatedLocalNetwork', setTo: false })
  assert.equal(off.status, 200, 'off: no confirm')
  assert.equal(S.isolatedLocalNetwork, false)
  for (const setTo of ['yes', 1, null, [1883]]) {
    const r = await call('PUT', '/api/isolated/setup', { field: 'isolatedLocalNetwork', setTo, sure: true })
    assert.equal(r.status, 400, JSON.stringify(setTo))
    assert.equal(r.json.refusal.cause, 'setting_wrong')
  }
})

test('an older server’s port list is ignored, and gone from the file at the next save', async () => {
  assert.equal(S.isolatedHostPorts, undefined, 'not kept in the running server')
  assert.ok(!JSON.stringify((await call('GET', '/api/isolated/setup')).json).includes('9000'))
  assert.equal((await call('PUT', '/api/isolated/setup', { field: 'isolated', setTo: false })).status, 200)
  assert.equal(savedSettings().isolatedHostPorts, undefined)
})

test('an older app setting ports is told they’re gone; other fields refused; nothing stored', async () => {
  const r = await call('PUT', '/api/isolated/setup', { field: 'isolatedHostPorts', setTo: [1883], sure: true })
  assert.equal(r.status, 400, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'setting_wrong')
  assert.match(r.json.refusal.sentence, /Allow local network/)
  assert.equal(S.isolatedHostPorts, undefined)
  for (const field of ['token', 'image', 'isolatedHomeAddresses', 'nope']) {
    assert.equal((await call('PUT', '/api/isolated/setup', { field, setTo: true, sure: true })).json.refusal.cause, 'setting_wrong', field)
  }
})

test('a start on the local network needs the switch on; an internet one doesn’t', async () => {
  S.isolated = true
  try {
    S.isolatedLocalNetwork = false
    const ask = { workspacePath: proj, prompt: 'x', isIsolated: true, confirmIsolated: true }
    const off = await call('POST', '/api/chats', { ...ask, isolatedNetwork: 'lan' })
    assert.equal(off.status, 403, JSON.stringify(off.json))
    assert.equal(off.json.refusal.cause, 'isolated_network_off')
    assert.match(off.json.refusal.sentence, /Allow local network/)
    // Past the network: what stops it next is the missing image (no Docker here).
    assert.equal((await call('POST', '/api/chats', { ...ask, isolatedNetwork: 'internet' })).json.refusal.cause, 'isolated_image_missing')
    S.isolatedLocalNetwork = true
    assert.equal((await call('POST', '/api/chats', { ...ask, isolatedNetwork: 'lan' })).json.refusal.cause, 'isolated_image_missing')
  } finally {
    delete S.isolated
    delete S.isolatedLocalNetwork
  }
})

test('the ports always closed to a session are the ones this server listens on now', async () => {
  const iso = await import('../../src/iso/sessions.ts')
  const { localnetInfo } = await import('../../src/lan.ts')
  const own = iso.ownPorts()
  assert.ok(own.includes(place.api!) && own.includes(place.local!), JSON.stringify({ own, api: place.api, local: place.local }))
  const lan = localnetInfo()?.listenOn
  if (lan) assert.ok(own.includes(lan), 'the local route’s bound port, not its default')
  assert.ok(own.every((p) => Number.isInteger(p) && p > 0 && p < 65536))
})

test('a resumed session keeps the local network only while the switch is on', async () => {
  const iso = await import('../../src/iso/sessions.ts')
  assert.equal(iso.runNetwork('lan', true), 'lan')
  assert.equal(iso.runNetwork('lan', false), 'internet')
  assert.equal(iso.runNetwork('internet', true), 'internet', 'never widened')
  assert.equal(iso.runNetwork('internet', false), 'internet')
})

test('the image: built from here only after the confirm, and never from a git checkout', async () => {
  builds = 0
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

/** Each case starts with them on, an installed server, no image and no build behind it. */
function fresh(): void {
  S.isolated = true
  delete S.autoUpdate
  canBuild = true
  isCurrent = true
  building = async () => haveImage()
  rmSync(IMAGE_FILE, { force: true })
  setup.forgetBuilds()
  builds = 0
}
const open = async () => (await call('GET', '/api/isolated/setup')).json

test('opening the setup with no image builds it by itself, once, and says so', async () => {
  fresh()
  let done = (): void => {}
  building = () => new Promise<void>((r) => { done = () => { haveImage(); r() } })
  const first = await open()
  assert.equal(fieldOf(first, 'image').condition, 'building')
  if (first.obstacle === 'isolated_image_missing') assert.match(first.guidance, /being built/)
  await open()
  assert.equal(builds, 1, 'one build, however often it is opened')
  done()
  await settle()
  assert.equal(fieldOf(await open(), 'image').condition, 'built')
  assert.equal(builds, 1)
})

test('automatic updates off: the first image is still built by itself', async () => {
  fresh()
  S.autoUpdate = false
  await open()
  assert.equal(builds, 1)
  await settle()
})

test('turning them on builds it too', async () => {
  fresh()
  S.isolated = false
  assert.equal((await call('PUT', '/api/isolated/setup', { field: 'isolated', setTo: true, sure: true })).status, 200)
  assert.equal(builds, 1)
  await settle()
})

test('never by itself while they are off, nor from a git checkout', async () => {
  fresh()
  S.isolated = false
  await open()
  S.isolated = true
  canBuild = false
  await open()
  assert.equal(builds, 0)
})

test('a server update with another recipe: built again on opening while automatic updates are on, the old one kept meanwhile', async () => {
  fresh()
  haveImage()
  await open()
  assert.equal(builds, 0, 'current: nothing to do')
  isCurrent = false
  S.autoUpdate = false
  await open()
  assert.equal(builds, 0, 'automatic updates off: left alone')
  delete S.autoUpdate
  let done = (): void => {}
  building = () => new Promise<void>((r) => { done = r })
  const during = await open()
  assert.equal(builds, 1)
  assert.notEqual(during.obstacle, 'isolated_image_missing', 'the old image still starts sessions')
  isCurrent = true
  done()
  await settle()
  await open()
  assert.equal(builds, 1)
})

test('a failed build is not tried again by itself for an hour; Build still does, and the guidance says it failed', async () => {
  fresh()
  building = async () => { throw new Error('docker build failed: no route') }
  await open()
  await settle()
  const after = await open()
  assert.equal(builds, 1, 'not again at once')
  assert.equal(fieldOf(after, 'image').condition, 'build_failed')
  assert.match(fieldOf(after, 'image').about, /no route/)
  if (after.obstacle === 'isolated_image_missing') assert.match(after.guidance, /couldn’t be built/)
  setup.keepImage(Date.now() + 59 * 60_000)
  assert.equal(builds, 1)
  building = async () => haveImage()
  assert.equal((await call('POST', '/api/isolated/image', { sure: true })).status, 202)
  assert.equal(builds, 2, 'asked for: at once')
  await settle()
  fresh()
  building = async () => { throw new Error('again') }
  await open()
  await settle()
  setup.keepImage(Date.now() + 61 * 60_000)
  assert.equal(builds, 2, 'an hour later: by itself')
  await settle()
  delete S.isolated
  rmSync(IMAGE_FILE, { force: true })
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

test('isolated sessions at once: a field with five stops, 1 by default, set from a device or the command, only to a stop, kept in the settings file', async () => {
  const { callDaemon } = await import('../helpers/e2e.ts')
  const admin = (method: string, path: string, body?: unknown) => callDaemon(place.local!, readFileSync(join(place.support, 'admin-token'), 'utf8').trim(), method, path, body)
  delete S.isolatedCommandLimit
  const f = fieldOf((await call('GET', '/api/isolated/setup')).json, 'isolatedCommandLimit')
  assert.deepEqual([f.heading, f.widget, f.stops, f.setTo], ['Isolated sessions at once', 'stops', [1, 3, 5, 10, 'unlimited'], 1])
  assert.match(f.about, /Lowering it stops none/)
  assert.equal(f.wantsConfirm, undefined, 'no confirm: it caps what runs, and the toggle that allows it asks')
  const file = () => JSON.parse(readFileSync(join(place.support, 'settings.json'), 'utf8'))
  for (const to of [3, 5, 10, 'unlimited', 1]) {
    const r = await call('PUT', '/api/isolated/setup', { field: 'isolatedCommandLimit', setTo: to })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    assert.equal(fieldOf(r.json, 'isolatedCommandLimit').setTo, to)
    assert.equal(file().isolatedCommandLimit, to)
  }
  for (const to of [0, 2, 4, 11, '3', 'Unlimited', null, true, 3.5, [3]]) {
    const r = await call('PUT', '/api/isolated/setup', { field: 'isolatedCommandLimit', setTo: to })
    assert.equal(r.status, 400, JSON.stringify(to))
    assert.equal(r.json.refusal.cause, 'setting_wrong')
    assert.match(r.json.refusal.sentence, /1, 3, 5, 10 or unlimited/)
    assert.equal(file().isolatedCommandLimit, 1, 'unchanged')
  }
  // The command's own route: the admin token, the same five.
  const own = await admin('POST', '/api/isolated/limit', { limit: 5 })
  assert.equal(own.status, 200, JSON.stringify(own.json))
  assert.equal(own.json.commandLimit, 5)
  assert.equal(fieldOf((await call('GET', '/api/isolated/setup')).json, 'isolatedCommandLimit').setTo, 5, 'an app sees it')
  assert.equal((await admin('GET', '/api/isolated')).json.commandLimit, 5)
  assert.equal((await admin('POST', '/api/isolated/limit', { limit: 4 })).json.refusal.cause, 'setting_wrong')
  assert.equal((await admin('POST', '/api/isolated/limit', {})).json.refusal.cause, 'setting_wrong')
  assert.equal((await callDaemon(place.local!, 'not-the-token', 'POST', '/api/isolated/limit', { limit: 10 })).status, 401)
  assert.equal(file().isolatedCommandLimit, 5)
  delete S.isolatedCommandLimit
})

test('the words for allowing starting from the server say how many may run, and that the limit is the owner’s', async () => {
  delete S.isolatedCommand
  const ask = await call('PUT', '/api/isolated/setup', { field: 'isolatedCommand', setTo: true })
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.match(ask.json.refusal.sentence, /as many at a time as the limit you set, 1 unless you change it/)
  assert.ok(!/one at a time/i.test(ask.json.refusal.sentence))
  const about = fieldOf((await call('GET', '/api/isolated/setup')).json, 'isolatedCommand').about
  assert.match(about, /as many at a time as “Isolated sessions at once” says \(1 unless you change it\)/)
  assert.ok(!/one isolated session at a time/i.test(about))
})
