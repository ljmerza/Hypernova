// An isolated session started by the server's command meets a one-time question of Claude Code's that nobody answers (docs/PROTOCOL.md, "Claude Code's own
// one-time questions"): through the real routes, terminals and command, with a stand-in for Docker and Claude Code (command-kit.ts), as command.test.ts. The
// wait is shortened (useNoticeWait). Nothing here reaches a real container, server or Claude Code.
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { readdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon } from '../helpers/kit.ts'
import { LINUX_ONLY, asAdmin, clearWorld, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 120_000 }, fn)
const w = await isolatedWorld('hn-iso-notice-e2e-')
const { proj } = w
const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const { useNoticeWait } = await import('../../src/iso/notice.ts')
const { scanTtys, watchDialogs } = await import('../../src/terms.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-notice-test-device-token-0123456789' })
const admin = asAdmin(w)
const S = settings as Record<string, unknown>
const timers: NodeJS.Timeout[] = []
before(async () => {
  if (LINUX_ONLY) return
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 300), setInterval(hub.scanTranscripts, 200), setInterval(scanTtys, 300), setInterval(watchDialogs, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  useNoticeWait()
  await iso.endAll('test_over')
  await clearWorld(w)
})
afterEach(async () => {
  await iso.endAll('ended')
  w.scenario([{ says: 'Done.' }])
  for (const f of readdirSync(proj)) if (f !== 'src') rmSync(join(proj, f), { recursive: true, force: true })
})

const WAIT = 1500
const RUNS = '/api/isolated/runs'
const steps = async (id: string) => (await admin('GET', `${RUNS}/${id}/steps?after=0`)).json
const menuOf = (id: string) => until('its question', async () => (await steps(id)).menu, { ms: 20_000 })
async function startWith(scenario: object[]): Promise<string> {
  S.isolated = true
  S.isolatedCommand = true
  useNoticeWait(WAIT)
  w.scenario(scenario)
  const r = await admin('POST', RUNS, { folder: proj, task: '[Hypernova test] tidy the parser' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  return r.json.ref
}

test('a one-time question with a choice that keeps things as they are, nobody answering: said at once, answered with that choice after the wait, and said again as a step', async () => {
  const id = await startWith([{ menu: { title: 'A new way to read long files', body: ['You can turn this off at any time in /config.'], options: ['Turn it on', 'Not now'] }, atStart: true }, { says: 'Off we go.' }])
  const m = await menuOf(id)
  assert.equal(m.isOneTime, true)
  assert.deepEqual(m.answer, { number: 2, caption: 'Not now' })
  assert.ok(m.answersAt > Date.now() - 5000 && m.answersAt < Date.now() + WAIT + 5000, 'when')
  await until('the answer to go in', async () => JSON.stringify((await steps(id)).steps).includes('Chosen: Not now'), { ms: 30_000 })
  const s = await steps(id)
  const said = s.steps.find((x: any) => x.step === 'settled')
  assert.ok(said, JSON.stringify(s.steps))
  assert.match(said.content, /A new way to read long files.*2\. Not now/)
  assert.equal(s.menu, null)
})

test('one with no choice that keeps things: said to be one, never answered, however long it waits', async () => {
  const id = await startWith([{ menu: { title: 'Experimental thing', body: ['It can behave differently.'], options: ['No, start without it', 'Yes, turn it on'] }, atStart: true }, { says: 'Off we go.' }])
  const m = await menuOf(id)
  assert.equal(m.isOneTime, true)
  assert.equal(m.answer, undefined)
  await new Promise((r) => setTimeout(r, WAIT * 3))
  const s = await steps(id)
  assert.ok(s.menu, 'still asking')
  assert.deepEqual(s.steps.filter((x: any) => x.step === 'settled'), [])
  assert.ok(!JSON.stringify(s.steps).includes('Chosen:'))
})

test('Claude’s own question of the task, waiting with an app too, is never one, and is never answered', async () => {
  const q = { question: 'Which way?', header: 'Way', multiSelect: false, options: [{ label: 'Keep it', description: 'k' }, { label: 'Change it', description: 'c' }] }
  const id = await startWith([{ says: 'Hm.' }, { ask: { tool: 'AskUserQuestion', input: { questions: [q] } }, menu: { title: 'Which way?', options: ['Keep it', 'Change it'] } }, { says: 'Done.' }])
  await until('the app’s question', () => hub.pendingPermits().some((p) => p.chatRef === id && p.category === 'inquiry'), { ms: 20_000 })
  const m = await menuOf(id)
  assert.equal(m.isOneTime, undefined)
  await new Promise((r) => setTimeout(r, WAIT * 3))
  assert.ok((await steps(id)).menu, 'still asking')
  assert.ok(hub.pendingPermits().some((p) => p.chatRef === id), 'for the person')
  assert.deepEqual((await steps(id)).steps.filter((x: any) => x.step === 'settled'), [])
})
