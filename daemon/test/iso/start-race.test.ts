// Isolated starts at the same moment (docs/PROTOCOL.md, "Isolated sessions"): each session runs in the container made for it,
// with its own folders, network and time limit, however many start at once, in whatever order they go on, and also when
// one fails or never starts; and an ordinary start in between is no part of any. The order is held here, at the point
// where a start's container is ready and its session not yet begun, so a swap would happen every time. A stand-in for
// Docker (command-kit.ts).
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import type { Exchange, Route } from '../../src/http/kit.ts'
import { pairedDaemon } from '../helpers/kit.ts'
import { LINUX_ONLY, asAdmin, clearWorld, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 60_000 }, fn)
const w = await isolatedWorld('hn-iso-race-')
const { place } = w
const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const { isolatedStartRoute } = await import('../../src/iso/route.ts')
const { isolatedCommandRoute } = await import('../../src/iso/command.ts')
const { Refusal, answer } = await import('../../src/http/kit.ts')
const { createSharedChat, scanTtys } = await import('../../src/terms.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-race-test-device-token-0123456789' })
const S = settings as Record<string, unknown>
const timers: NodeJS.Timeout[] = []
before(async () => {
  if (LINUX_ONLY) return
  await daemon.open()
  Object.assign(S, { isolated: true, isolatedCommand: true, isolatedLocalNetwork: true })
  timers.push(setInterval(hub.scanRegistry, 300), setInterval(scanTtys, 300))
})
afterEach(async () => {
  rmSync(place.at('docker', 'refuse-run'), { force: true })
  // One a failed test still holds.
  for (const h of holding.splice(0)) {
    h.go('refuse')
    await h.done.catch(() => {})
  }
  await iso.endAll('ended')
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await iso.endAll('test_over')
  await clearWorld(w)
})

const folder = (name: string): string => {
  const at = join(place.home, name)
  mkdirSync(at, { recursive: true })
  return at
}

type Held = { done: Promise<any>; ready: Promise<void>; go: (how?: 'start' | 'refuse') => void }
const holding: Held[] = []
/** A start whose container is made and whose session begins only at [go]: through the real routes, only the last step held. */
function held(start: (next: Route) => Promise<any>): Held {
  let isReady = (): void => {}
  let go = (_how?: 'start' | 'refuse'): void => {}
  const ready = new Promise<void>((r) => { isReady = r })
  const gate = new Promise<'start' | 'refuse'>((r) => { go = (how = 'start') => r(how) })
  const done = start(async (call) => {
    isReady()
    if ((await gate) === 'refuse') throw new Refusal(400, 'words_missing', 'Never begun.')
    const b = await call.body()
    answer(call.res, 200, { chat: { ref: createSharedChat({ cwd: b.workspacePath, prompt: b.prompt }) } })
    return true
  })
  done.catch(() => {})
  // One refused before its container is ready says so, rather than being waited for.
  const h: Held = { done, ready: Promise.race([ready, done.then(() => {})]), go }
  h.ready.catch(() => {})
  holding.push(h)
  return h
}

async function through(route: Route, path: string, body: unknown, admin: boolean): Promise<any> {
  let text = ''
  const res = { statusCode: 200, setHeader: () => res, end: (t: string) => void (text = t) }
  const call = { req: {}, res, url: new URL(path, 'http://local'), method: 'POST', path, deviceId: admin ? null : 'phone', admin, lan: !admin, body: async () => body }
  await route(call as unknown as Exchange)
  return JSON.parse(text)
}
const phoneStart = (cwd: string, reads: string[]): Held => held(async (next) =>
  (await through(isolatedStartRoute({ next, on: () => true, localNetwork: () => true }), '/api/chats', {
    workspacePath: cwd, prompt: 'the phone’s', isIsolated: true, confirmIsolated: true, isolatedNetwork: 'lan', isolatedFolders: reads.map((location) => ({ location, isWritable: true })),
  }, false)).chat.ref)
const commandStart = (cwd: string): Held => held(async (next) =>
  (await through(isolatedCommandRoute({ next, send: async () => ({ queued: false }), condition: () => null, isSession: () => false, menu: async () => null, pick: async () => false, log: () => {} }), '/api/isolated/runs', { folder: cwd, task: 'the command’s', minutes: 20 }, true)).ref)

/** Session [id] as it really runs: the container its Claude Code was started in, and what that container was given. */
async function really(id: string): Promise<{ network: string; folders: string[]; hasLimit: boolean; said: unknown }> {
  const claude = await until(`Claude Code of ${id}`, () => w.calls().find((c) => c[0] === 'exec' && c.includes('/opt/claude/claude') && c.includes(id)))
  const name = claude.find((a) => /^iso-[0-9a-f]{10}-/.test(a))!
  const run = w.started().find((c) => c.includes(name))!
  const live = iso.liveRuns().find((r) => r.name === name)!
  assert.deepEqual(live.ids, [id], 'its container is its alone')
  return {
    network: run.find((a) => a.startsWith('ISO_NETWORK='))!.slice('ISO_NETWORK='.length),
    folders: JSON.parse(run.find((a) => a.startsWith('ISO_FOLDERS='))!.slice('ISO_FOLDERS='.length)),
    hasLimit: live.endBy !== null,
    said: iso.isolationOf(id),
  }
}
const asPhones = (cwd: string, reads: string[]) => ({
  network: 'lan', folders: [cwd, ...reads], hasLimit: false, said: { network: 'lan', directories: [cwd, ...reads].map((location) => ({ location, isWritable: true })) },
})
const asCommands = (cwd: string) => ({ network: 'internet', folders: [cwd], hasLimit: true, said: { network: 'internet', directories: [{ location: cwd, isWritable: true }] } })

const [a, b, c, shared] = ['a', 'b', 'c', 'shared'].map(folder)

test('a phone’s start and the command’s at once, the phone’s container ready first: neither gets the other’s', async () => {
  const phone = phoneStart(a, [shared])
  await phone.ready
  const command = commandStart(b)
  await command.ready
  phone.go()
  const phoneId = await phone.done
  assert.deepEqual(await really(phoneId), asPhones(a, [shared]))
  command.go()
  const commandId = await command.done
  assert.deepEqual(await really(commandId), asCommands(b))
  // The limit ends the command's and leaves the phone's.
  iso.checkTimeLimits(Date.now() + 21 * 60_000)
  await until('the command’s end', () => !iso.liveRuns().some((r) => r.ids.includes(commandId)))
  assert.ok(iso.liveRuns().some((r) => r.ids.includes(phoneId) && !r.ending))
})

test('the same with the command’s container ready first', async () => {
  const command = commandStart(b)
  await command.ready
  const phone = phoneStart(a, [shared])
  await phone.ready
  command.go()
  const commandId = await command.done
  phone.go()
  const phoneId = await phone.done
  assert.deepEqual(await really(commandId), asCommands(b))
  assert.deepEqual(await really(phoneId), asPhones(a, [shared]))
})

test('four at once, going on in the opposite order', async () => {
  const d = folder('d')
  const phones = [a, b, c].map((at) => ({ at, start: phoneStart(at, []) }))
  for (const p of phones) await p.start.ready
  const command = commandStart(d)
  await command.ready
  for (const p of [...phones].reverse()) {
    p.start.go()
    await p.start.done
  }
  command.go()
  for (const p of phones) assert.deepEqual(await really(await p.start.done), asPhones(p.at, []))
  assert.deepEqual(await really(await command.done), asCommands(d))
})

test('one that never begins its session takes nothing from another: that one still runs in its container, never on the server itself', async () => {
  for (const [first, second, at, want] of [
    [() => phoneStart(a, []), () => commandStart(b), a, asPhones(a, [])],
    [() => commandStart(b), () => phoneStart(a, []), b, asCommands(b)],
  ] as const) {
    const stays = first()
    await stays.ready
    const goes = second()
    await goes.ready
    goes.go('refuse')
    await assert.rejects(goes.done, /Never begun/)
    stays.go()
    const id = await stays.done
    assert.ok(iso.isIsolated(id), `${at} runs in a container`)
    assert.deepEqual(await really(id), want)
    await iso.endAll('ended')
  }
})

test('one that fails while its container is made takes nothing from another', async () => {
  const phone = phoneStart(a, [shared])
  await phone.ready
  const refuse = place.at('docker', 'refuse-run')
  writeFileSync(refuse, '')
  const command = commandStart(b)
  await assert.rejects(command.done, /couldn’t start/)
  rmSync(refuse)
  phone.go()
  assert.deepEqual(await really(await phone.done), asPhones(a, [shared]))
  assert.equal(iso.liveRuns().length, 1, 'nothing of the failed one is left')
})

test('an ordinary start in between isn’t taken into a container, nor is the server’s own state changed for it', async () => {
  const command = commandStart(b)
  await command.ready
  const ordinary = createSharedChat({ cwd: a, prompt: 'an ordinary one' })
  assert.equal(iso.isIsolated(ordinary), false)
  assert.equal(iso.startArmed(), false, 'only within the start itself')
  command.go()
  assert.deepEqual(await really(await command.done), asCommands(b))
})

test('both at once over the real routes', async () => {
  const [p, r] = await Promise.all([
    daemon.call('POST', '/api/chats', { workspacePath: a, prompt: 'x', isIsolated: true, confirmIsolated: true, isolatedNetwork: 'lan', isolatedFolders: [{ location: shared, isWritable: true }] }),
    asAdmin(w)('POST', '/api/isolated/runs', { folder: b, task: 'y' }),
  ])
  assert.equal(p.status, 200, JSON.stringify(p.json))
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual(await really(p.json.chat.ref), asPhones(a, [shared]))
  assert.deepEqual(await really(r.json.ref), asCommands(b))
})
