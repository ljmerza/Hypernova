// How many isolated sessions `hypernova isolated run` may have running at once (docs/PROTOCOL.md, "From the server's command",
// "How many at once"; docs/SECURITY-MODEL.md, risk 28): 1, 3, 5, 10 or unlimited, 1 unless the owner sets it, set from a paired
// app or from `hypernova isolated limit`, kept over a restart. Through the real routes, terminals and command, with a stand-in
// for Docker and Claude Code (command-kit.ts): nothing here reaches the real ones. The restart has its own part at the end of
// command-restart.test.ts.
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, readFileSync, readdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon } from '../helpers/kit.ts'
import { LINUX_ONLY, adminToken, asAdmin, clearWorld, hypernova, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 240_000 }, fn)
const w = await isolatedWorld('hn-iso-limit-')
const { proj, place } = w
const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const { scanTtys, watchDialogs } = await import('../../src/terms.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-limit-test-device-token-0123456789' })
const phone = daemon.call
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
  await iso.endAll('test_over')
  await clearWorld(w)
})

const RUNS = '/api/isolated/runs'
const SETUP = '/api/isolated/setup'
const FIELD = 'isolatedCommandLimit'
const turnOn = () => {
  S.isolated = true
  S.isolatedCommand = true
}
/** A folder of its own for the n-th session: two running ones never share one. */
const folder = (n: number): string => {
  const d = join(place.home, `p${n}`)
  mkdirSync(d, { recursive: true })
  return d
}
const start = (n: number, more: Record<string, unknown> = {}) => admin('POST', RUNS, { folder: folder(n), task: '[Hypernova test] tidy the parser', ...more })
const steps = async (id: string) => (await admin('GET', `${RUNS}/${id}/steps?after=0`)).json
const stop = (id: string) => admin('POST', `${RUNS}/${id}/stop`, {})
/** Sets the limit from a paired app, as its slider does. */
const setFromApp = (setTo: unknown) => phone('PUT', SETUP, { field: FIELD, setTo })
const status = async () => (await admin('GET', '/api/isolated')).json
/** Starts [count] sessions, in folders [from]…, one after the other; their ids. */
async function startMany(count: number, from = 0): Promise<string[]> {
  w.scenario([{ says: 'Done.' }])
  const ids: string[] = []
  for (let i = from; i < from + count; i++) {
    const r = await start(i)
    assert.equal(r.status, 200, `the ${i + 1}th: ${JSON.stringify(r.json)}`)
    ids.push(r.json.ref)
  }
  return ids
}
const stopAll = async () => {
  await iso.endAll('ended')
  delete S.isolatedCommandLimit
  w.scenario([{ says: 'Done.' }])
  for (const f of readdirSync(proj)) if (f !== 'src') rmSync(join(proj, f), { recursive: true, force: true })
}
afterEach(stopAll)

test('1 unless set: the field says so, a second start is refused as it ever was, and nothing about it was kept', async () => {
  turnOn()
  const f = (await phone('GET', SETUP)).json.fields.find((x: any) => x.field === FIELD)
  assert.ok(f, 'the field is there')
  assert.equal(f.widget, 'stops')
  assert.deepEqual(f.stops, [1, 3, 5, 10, 'unlimited'])
  assert.equal(f.setTo, 1)
  assert.equal(f.heading, 'Isolated sessions at once')
  assert.equal((await status()).commandLimit, 1)
  const [first] = await startMany(1)
  const again = await start(1)
  assert.equal(again.status, 409, JSON.stringify(again.json))
  assert.equal(again.json.refusal.cause, 'isolated_run_busy')
  assert.match(again.json.refusal.sentence, /^One isolated session at a time from this command: .* still runs\./)
  assert.equal(again.json.refusal.runningIn, first)
  assert.deepEqual(again.json.refusal.running, [first])
  assert.equal(w.containers().length, 1)
})

test('set to 3 from an app: three start, the fourth is refused with the three ids and in words that say 3', async () => {
  turnOn()
  const set = await setFromApp(3)
  assert.equal(set.status, 200, JSON.stringify(set.json))
  assert.equal(set.json.fields.find((x: any) => x.field === FIELD).setTo, 3)
  assert.equal(S[FIELD], 3)
  const ids = await startMany(3)
  assert.equal(new Set(ids).size, 3)
  assert.equal(w.containers().length, 3)
  const fourth = await start(3)
  assert.equal(fourth.status, 409, JSON.stringify(fourth.json))
  assert.equal(fourth.json.refusal.cause, 'isolated_run_busy')
  assert.match(fourth.json.refusal.sentence, /^Three isolated sessions at a time from this command: /)
  for (const id of ids) assert.ok(fourth.json.refusal.sentence.includes(id), id)
  assert.deepEqual([...fourth.json.refusal.running].sort(), [...ids].sort())
  assert.equal(w.containers().length, 3, 'nothing was started')
})

test('one ends, or is stopped, and another can start; the others are never touched', async () => {
  turnOn()
  assert.equal((await setFromApp(3)).status, 200)
  const [a, b, c] = await startMany(3)
  assert.equal((await start(3)).json.refusal.cause, 'isolated_run_busy')
  assert.equal((await stop(b)).status, 200)
  assert.equal(w.containers().length, 2, 'only its own container went')
  assert.equal((await steps(b)).ended.cause, 'closed')
  assert.equal((await steps(a)).ended, null)
  assert.equal((await steps(c)).ended, null)
  const d = await start(3)
  assert.equal(d.status, 200, JSON.stringify(d.json))
  assert.equal(w.containers().length, 3)
  assert.equal((await start(4)).json.refusal.cause, 'isolated_run_busy', 'full again')
  // One that ends by itself, at its time limit, frees its place and no other.
  iso.checkTimeLimits(Date.now() + 31 * 60_000)
  await until('all to end at their limit', () => iso.liveRuns().length === 0, { ms: 60_000 })
  assert.equal((await steps(a)).ended.cause, 'time_limit')
})

test('a start refused for the count leaves no run behind, and two asked at once never pass the limit', async () => {
  turnOn()
  assert.equal((await setFromApp(3)).status, 200)
  w.scenario([{ says: 'Done.' }])
  const six = await Promise.all([0, 1, 2, 3, 4, 5].map((n) => start(n)))
  const ok = six.filter((r) => r.status === 200)
  assert.ok(ok.length >= 1 && ok.length <= 3, six.map((r) => r.status).join())
  for (const r of six.filter((x) => x.status !== 200)) assert.equal(r.json.refusal.cause, 'isolated_run_busy')
  assert.equal(w.containers().length, ok.length)
  assert.equal(iso.liveRuns().length, ok.length)
})

test('10: ten start and the eleventh is refused; unlimited never refuses for the count', async () => {
  turnOn()
  assert.equal((await setFromApp(10)).status, 200)
  const ten = await startMany(10)
  const eleventh = await start(10)
  assert.equal(eleventh.json.refusal.cause, 'isolated_run_busy')
  assert.match(eleventh.json.refusal.sentence, /^Ten isolated sessions at a time from this command: /)
  assert.equal(eleventh.json.refusal.running.length, 10)
  assert.equal((await setFromApp('unlimited')).status, 200)
  assert.equal(S[FIELD], 'unlimited')
  assert.equal((await status()).commandLimit, 'unlimited')
  const more = await startMany(2, 10)
  assert.equal(w.containers().length, 12)
  assert.equal((await status()).running.length, 12)
  assert.equal(new Set([...ten, ...more]).size, 12)
})

test('5: five start and the sixth is refused, saying Five', async () => {
  turnOn()
  assert.equal((await setFromApp(5)).status, 200)
  await startMany(5)
  const sixth = await start(5)
  assert.match(sixth.json.refusal.sentence, /^Five isolated sessions at a time from this command: /)
})

test('only 1, 3, 5, 10 and unlimited are taken, from an app, from the command’s route and from the command', async () => {
  turnOn()
  assert.equal((await setFromApp(5)).status, 200)
  const wrong: unknown[] = [0, 2, 4, 6, 7, 11, 100, -1, 3.5, '3', '10', 'Unlimited', 'UNLIMITED', 'none', 'many', '', null, true, false, [3], { n: 3 }]
  for (const setTo of wrong) {
    const r = await setFromApp(setTo)
    assert.equal(r.status, 400, JSON.stringify(setTo))
    assert.equal(r.json.refusal.cause, 'setting_wrong', JSON.stringify(setTo))
    const c = await admin('POST', '/api/isolated/limit', { limit: setTo })
    assert.equal(c.status, 400, JSON.stringify(setTo))
    assert.equal(c.json.refusal.cause, 'setting_wrong', JSON.stringify(setTo))
  }
  assert.equal((await setFromApp(undefined)).json.refusal.cause, 'setting_wrong')
  assert.equal(S[FIELD], 5, 'none of them changed it')
  assert.equal((await status()).commandLimit, 5)
  for (const word of ['2', '0', 'many', 'Unlimited', '-1', '3x', '03']) {
    const r = await hypernova(w, ['limit', word])
    assert.equal(r.code, 2, word)
    assert.match(r.err, /usage: hypernova isolated/)
  }
  assert.equal((await hypernova(w, ['limit', '3', '5'])).code, 2)
  assert.equal(S[FIELD], 5)
})

test('set from the command: it says it with no word, sets with one, and an app sees it', async () => {
  turnOn()
  const none = await hypernova(w, ['limit'])
  assert.equal(none.code, 0, none.err)
  assert.match(none.out, /Isolated sessions at once from this command: 1\n/)
  const three = await hypernova(w, ['limit', '3'])
  assert.equal(three.code, 0, three.err)
  assert.match(three.out, /Isolated sessions at once from this command: 3\n/)
  assert.equal(S[FIELD], 3)
  assert.equal((await phone('GET', SETUP)).json.fields.find((x: any) => x.field === FIELD).setTo, 3)
  assert.match((await hypernova(w, ['limit'])).out, /: 3\n/)
  const all = await hypernova(w, ['limit', 'unlimited'])
  assert.match(all.out, /Isolated sessions at once from this command: unlimited\n/)
  assert.equal((await phone('GET', SETUP)).json.fields.find((x: any) => x.field === FIELD).setTo, 'unlimited')
  assert.equal((await hypernova(w, ['limit', '1'])).code, 0)
  assert.equal(S[FIELD], 1)
})

test('kept with the server’s other settings, on disk, and read back from there', async () => {
  turnOn()
  assert.equal((await setFromApp(5)).status, 200)
  const file = () => JSON.parse(readFileSync(join(place.support, 'settings.json'), 'utf8'))
  assert.equal(file()[FIELD], 5)
  assert.equal((await hypernova(w, ['limit', 'unlimited'])).code, 0)
  assert.equal(file()[FIELD], 'unlimited')
  assert.equal(file().isolatedCommand, true, 'beside the others, which stand')
  const { commandLimit } = await import('../../src/iso/setup.ts')
  assert.equal(commandLimit(), 'unlimited')
  // What a settings file by hand could hold: anything else is the default.
  for (const v of [2, '3', 0, null, true, 'x']) {
    S[FIELD] = v
    assert.equal(commandLimit(), 1, JSON.stringify(v))
  }
})

test('lowering it below how many run stops none; it only refuses until fewer run', async () => {
  turnOn()
  assert.equal((await setFromApp(5)).status, 200)
  const ids = await startMany(3)
  assert.equal((await setFromApp(1)).status, 200)
  assert.equal(w.containers().length, 3, 'none was stopped')
  assert.equal(iso.liveRuns().length, 3)
  for (const id of ids) assert.equal((await steps(id)).ended, null)
  const refused = await start(3)
  assert.equal(refused.json.refusal.cause, 'isolated_run_busy')
  assert.match(refused.json.refusal.sentence, /^One isolated session at a time from this command: /)
  assert.equal(refused.json.refusal.running.length, 3)
  assert.match((await hypernova(w, ['limit'])).out, /: 1\n.*3 run now.*none is stopped/s)
  await stop(ids[0])
  assert.equal((await start(3)).json.refusal.cause, 'isolated_run_busy', '2 run, 1 is the limit')
  await stop(ids[1])
  assert.equal((await start(3)).json.refusal.cause, 'isolated_run_busy', '1 runs, 1 is the limit')
  await stop(ids[2])
  assert.equal((await start(3)).status, 200, 'none runs')
})

test('raising it takes effect at once, for the next start', async () => {
  turnOn()
  await startMany(1)
  assert.equal((await start(1)).json.refusal.cause, 'isolated_run_busy')
  assert.equal((await hypernova(w, ['limit', '3'])).code, 0)
  assert.equal((await start(1)).status, 200)
})

test('tell and stop act on the right one, and watch follows each by its id', async () => {
  turnOn()
  assert.equal((await setFromApp(3)).status, 200)
  const [a, b, c] = await startMany(3)
  for (const id of [a, b, c]) await until('its turn', async () => (await steps(id)).waiting === 'message', { ms: 30_000 })
  const told = await hypernova(w, ['tell', b, 'only for the second'])
  assert.equal(told.code, 0, told.err)
  await until('its answer', async () => JSON.stringify((await steps(b)).steps).includes('You said: only for the second'), { ms: 30_000 })
  for (const id of [a, c]) assert.ok(!JSON.stringify((await steps(id)).steps).includes('only for the second'), id)
  // Each is watched on its own: its own words, its own end.
  const watchA = hypernova(w, ['watch', a])
  const watchC = hypernova(w, ['watch', c])
  const stopped = await hypernova(w, ['stop', a])
  assert.equal(stopped.code, 0, stopped.err)
  assert.equal(w.containers().length, 2, 'only the first one’s container is gone')
  const ra = await watchA
  assert.equal(ra.code, 0, ra.err)
  assert.match(ra.out, / ended +it was closed/)
  assert.ok(!ra.out.includes('only for the second'))
  assert.equal((await steps(b)).ended, null)
  assert.equal((await steps(c)).ended, null)
  assert.equal((await admin('POST', `${RUNS}/${a}/tell`, { content: 'x' })).json.refusal.cause, 'isolated_run_ended')
  assert.equal((await admin('POST', `${RUNS}/${c}/tell`, { content: 'x' })).status, 200, 'the others take messages still')
  assert.equal((await stop(c)).status, 200)
  const rc = await watchC
  assert.equal(rc.code, 0, rc.err)
  assert.equal(w.containers().length, 1)
  assert.equal(iso.liveRuns().length, 1)
})

test('status lists every one that runs, each by its id, and says the limit', async () => {
  turnOn()
  assert.equal((await setFromApp(3)).status, 200)
  const ids = await startMany(3)
  const j = await status()
  assert.equal(j.commandLimit, 3)
  assert.equal(j.runCount, 3)
  assert.deepEqual(j.running.map((r: any) => r.ref).sort(), [...ids].sort())
  const out = (await hypernova(w, ['status'])).out
  for (const id of ids) assert.match(out, new RegExp(`^  ${id}  .*internet only`, 'm'))
  assert.match(out, /Starting from this command: on; at a time: 3\n/)
  assert.match(out, /running 3/)
  await stop(ids[1])
  assert.deepEqual((await status()).running.map((r: any) => r.ref).sort(), [ids[0], ids[2]].sort())
  await hypernova(w, ['limit', 'unlimited'])
  assert.match((await hypernova(w, ['status'])).out, /Starting from this command: on; at a time: unlimited\n/)
  await hypernova(w, ['limit', '1'])
  assert.match((await hypernova(w, ['status'])).out, /Starting from this command: on; at a time: 1\n/)
})

test('a start that fails ends only itself, with others running', async () => {
  turnOn()
  assert.equal((await setFromApp(3)).status, 200)
  const [a, b] = await startMany(2)
  const { writeFileSync } = await import('node:fs')
  const refuse = place.at('docker', 'refuse-run')
  writeFileSync(refuse, '')
  const r = await start(2)
  rmSync(refuse)
  assert.equal(r.json.refusal.cause, 'isolated_failed', JSON.stringify(r.json))
  assert.equal(w.containers().length, 2)
  for (const id of [a, b]) assert.equal((await steps(id)).ended, null, id)
  assert.equal((await start(2)).status, 200, 'and the next goes')
})

test('the one whose session isn’t found after a start is ended alone: another that runs stays', async () => {
  turnOn()
  assert.equal((await setFromApp(3)).status, 200)
  const [a] = await startMany(1)
  const { isolatedCommandRoute } = await import('../../src/iso/command.ts')
  const { answer } = await import('../../src/http/kit.ts')
  // A sending piece that answers with no session: the start was taken, and no session of it is known.
  const route = isolatedCommandRoute({
    next: async (call) => {
      answer(call.res, 200, { chat: {} })
      return true
    },
    send: async () => ({ queued: false }), condition: () => null, isSession: () => false, menu: async () => null, pick: async () => false, log: () => {},
  })
  let body = ''
  let code = 0
  const res = { statusCode: 200, setHeader: () => res, end: (t?: string) => { body = t ?? ''; return res } }
  const call = {
    method: 'POST', path: RUNS, url: new URL(`http://127.0.0.1${RUNS}`), admin: true, deviceId: null, res, headers: {},
    body: async () => ({ folder: folder(1), task: 'x' }),
  } as any
  try {
    await route(call)
  } catch (e: any) {
    code = e.status
    body = e.code
  }
  assert.equal(code, 500)
  assert.equal(body, 'isolated_failed')
  assert.equal(w.containers().length, 1, 'only the one that went wrong')
  assert.equal((await steps(a)).ended, null, 'the other still runs')
  assert.equal(iso.liveRuns().filter((r) => !r.ending).length, 1)
})

test('the command’s routes want the admin token, for the limit too', async () => {
  const { callDaemon } = await import('../helpers/e2e.ts')
  const noToken = await callDaemon(place.local!, 'not-the-token', 'POST', '/api/isolated/limit', { limit: 3 })
  assert.notEqual(noToken.status, 200)
  assert.notEqual(S[FIELD], 3)
  void adminToken
})
