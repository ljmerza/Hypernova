// An isolated session's start and what may come in between (docs/SECURITY-MODEL.md, risk 28): the ten-minute look at the home's
// address, and anything that ends the run. The look never disturbs a start, and Claude Code never starts behind a firewall
// without the newest address; whatever ends a run while its container is being made, no container, volume or folder of it is
// left. The order is held by hand, at each call to Docker a start makes (command-kit.ts, hold), so it's the same every time.
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon } from '../helpers/kit.ts'
import { LINUX_ONLY, SETTINGS, asAdmin, clearWorld, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 60_000 }, fn)
const w = await isolatedWorld('hn-iso-prepare-')
const { place, proj } = w
// One folder of the owner's, so a start makes a volume.
mkdirSync(join(place.claude!, 'skills'), { recursive: true })
const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const { scanTtys, ttyOf } = await import('../../src/terms.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-prepare-test-device-token-0123456789' })
const S = settings as Record<string, unknown>
const timers: NodeJS.Timeout[] = []
const HOLDS = ['volume', 'run', 'ready', 'firewall']
const refuseFirewall = place.at('docker', 'refuse-firewall')
const realNow = Date.now
before(async () => {
  if (LINUX_ONLY) return
  await daemon.open()
  Object.assign(S, { isolated: true, isolatedCommand: true })
  timers.push(setInterval(hub.scanRegistry, 300), setInterval(scanTtys, 300))
})
afterEach(async () => {
  Date.now = realNow
  for (const what of HOLDS) rmSync(place.at('docker', `hold-${what}`), { force: true })
  rmSync(refuseFirewall, { force: true })
  S.isolatedHomeAddresses = SETTINGS.isolatedHomeAddresses
  await iso.endAll('ended')
  // What a failed test left isn't the next one's.
  for (const what of ['containers', 'volumes']) if (existsSync(place.at('docker', what))) for (const f of readdirSync(place.at('docker', what))) rmSync(join(place.at('docker', what), f), { force: true })
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await iso.endAll('test_over')
  await clearWorld(w)
})

const start = () => daemon.call('POST', '/api/chats', { workspacePath: proj, prompt: '[Hypernova test] x', isIsolated: true, confirmIsolated: true })
const claudeCalls = () => w.calls().filter((c) => c.includes('/opt/claude/claude'))
const nothingLeft = async (when: string) => {
  assert.deepEqual([w.containers(), w.volumes(), w.runFolders()], [[], [], []], when)
  // Nor does anything come after it.
  await new Promise((r) => setTimeout(r, 300))
  assert.deepEqual([w.containers(), w.volumes(), w.runFolders()], [[], [], []], `${when}, a moment later`)
  assert.equal(iso.liveRuns().length, 0)
}

for (const at of ['run', 'ready']) {
  test(`the look at the home’s address leaves a start alone (held at ${at}), and the start has the new address before Claude Code runs`, async () => {
    const n = w.calls().length
    const held = w.hold(at)
    const started = start()
    await held.held()
    S.isolatedHomeAddresses = ['203.0.113.10']
    await iso.refreshHomePublic()
    held.go()
    const r = await started
    assert.equal(r.status, 200, JSON.stringify(r.json))
    await until('Claude Code', () => w.calls().slice(n).some((c) => c.includes('/opt/claude/claude')))
    const calls = w.calls().slice(n)
    assert.ok(calls.find((c) => c[0] === 'run')!.includes('ISO_HOME_PUBLIC=203.0.113.9'), 'made with the address it had')
    const pushed = calls.findIndex((c) => c.includes('/iso-image/firewall.sh') && c.at(-1) === '203.0.113.10')
    assert.ok(pushed > 0 && pushed < calls.findIndex((c) => c.includes('/opt/claude/claude')), 'brought up to date first')
    assert.equal(iso.liveRuns().length, 1)
  })
}

test('the address changes again while the new one goes in: that one goes in too', async () => {
  const n = w.calls().length
  const run = w.hold('run')
  const started = start()
  await run.held()
  const firewall = w.hold('firewall')
  S.isolatedHomeAddresses = ['203.0.113.10']
  run.go()
  await firewall.held()
  S.isolatedHomeAddresses = ['203.0.113.11']
  await iso.refreshHomePublic()
  firewall.go()
  assert.equal((await started).status, 200)
  assert.deepEqual(w.calls().slice(n).filter((c) => c.includes('/iso-image/firewall.sh')).map((c) => c.at(-1)), ['203.0.113.10', '203.0.113.11'])
})

test('its firewall doesn’t take the new address, or no address is known any more: no start, and nothing is left', async () => {
  for (const [now, code] of [[['203.0.113.10'], 'isolated_failed'], [['no.such.name.invalid'], 'isolated_address_unknown']] as const) {
    const n = claudeCalls().length
    const held = w.hold('run')
    writeFileSync(refuseFirewall, '')
    const started = start()
    await held.held()
    S.isolatedHomeAddresses = now
    held.go()
    const r = await started
    assert.equal(r.json.refusal?.cause, code, JSON.stringify(r.json))
    assert.equal(claudeCalls().length, n, 'Claude Code never started')
    await nothingLeft(code)
    rmSync(refuseFirewall)
    S.isolatedHomeAddresses = SETTINGS.isolatedHomeAddresses
  }
})

test('a start that takes long isn’t ended for never having begun, nor by the first look of a server that’s been idle', async () => {
  const held = w.hold('run')
  const started = start()
  await held.held()
  Date.now = () => realNow() + 11 * 60_000
  await new Promise((r) => setTimeout(r, 1500))
  Date.now = realNow
  held.go()
  const r = await started
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(iso.liveRuns().length, 1)
})

for (const at of ['volume', 'run', 'ready']) {
  test(`ended while its container is being made (held at ${at}): nothing of it is left, whoever is first`, async () => {
    const n = claudeCalls().length
    for (const order of ['the end is asked while Docker waits', 'the end is asked as Docker goes on']) {
      const held = w.hold(at)
      const started = start()
      await held.held()
      let ended: Promise<void>
      if (order.includes('while')) {
        ended = iso.endAll('ended')
        await new Promise((r) => setTimeout(r, 300))
        held.go()
      } else {
        held.go()
        ended = iso.endAll('ended')
      }
      await ended
      await nothingLeft(`${order}: once it says it ended`)
      const r = await started
      assert.equal(r.json.refusal?.cause, 'isolated_failed', JSON.stringify(r.json))
    }
    assert.equal(claudeCalls().length, n, 'Claude Code never started')
  })
}

test('a session that comes back and is ended while its new container is being made: nothing is left either', async () => {
  const r = await start()
  const id = r.json.chat.ref
  await until('its terminal', () => ttyOf(id))
  await iso.endAll('ended')
  await until('it to be over', () => hub.getChat(id)?.condition === 'over' && !ttyOf(id))
  const held = w.hold('run')
  assert.equal((await daemon.call('POST', `/api/chats/${id}/say`, { content: 'again' })).status, 200)
  await held.held()
  const ended = iso.endAll('ended')
  await new Promise((r) => setTimeout(r, 300))
  held.go()
  await ended
  await nothingLeft('a resume')
})
