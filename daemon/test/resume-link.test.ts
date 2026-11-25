// The connecting file over resume/ (resume.ts): what the sealed tests can't see from their side.
// The real hub, account, store and screen readers, on Claude Code's own screens and on a resume.json
// written before the rewrite. No real terminal is touched: terminals are stand-ins and every
// continuation goes to a list.
import { test, after, beforeEach } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const home = mkdtempSync(join(tmpdir(), 'hn-resume-link-'))
process.env.HYPERNOVA_SUPPORT = join(home, 'support')
process.env.HYPERNOVA_LOGS = join(home, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(home, 'claude')
process.env.HOME = join(home, 'home')
for (const d of [process.env.HOME, process.env.CLAUDE_CONFIG_DIR, process.env.HYPERNOVA_SUPPORT]) mkdirSync(d, { recursive: true })

const started = Date.now()
const kept = (sid: string, rest: object) => ({
  sid, providerId: 'anthropic', since: started - 60_000, kind: 'limit', text: 'stopped', resetsAt: started + 3_600_000, state: 'off', at: started + 3_600_000,
  by: 'claude', why: null, rearms: 0, createdAt: started - 60_000, noticed: true, noticeAt: started - 59_000, firedAt: null, liftedAt: null, ...rest,
})
// Written as the code before this rewrite wrote them, one of each state a restart can find.
writeFileSync(join(process.env.HYPERNOVA_SUPPORT, 'resume.json'), JSON.stringify([
  kept('kept-armed', { providerId: 'kept-provider', kind: 'provider', by: 'hypernova', state: 'armed', at: started + 30_000 }),
  kept('kept-off', { state: 'off', why: 'cancelled' }),
  kept('kept-ready', { state: 'ready', why: 'dropped', at: started - 1000, liftedAt: started - 1000 }),
  kept('kept-fired', { state: 'fired', by: 'hypernova', firedAt: started - 1000 }),
  { sid: 'kept-claude', providerId: 'anthropic', since: started, kind: 'limit', text: 'stopped', resetsAt: null, state: 'armed', at: started + 5000, by: 'claude', why: null, rearms: 0, createdAt: started, noticed: true, noticeAt: started, firedAt: null, liftedAt: null },
]))

const { classifyApiError, CONTINUE_TEXT } = await import('../src/blockers.ts')
const hub = await import('../src/hub.ts')
const store = await import('../src/store.ts')
const account = await import('../src/account.ts')
const resume = await import('../src/resume.ts')
const { ResumeRefusal } = await import('../src/resume/contract.ts')

after(() => rmSync(home, { recursive: true, force: true }))

let clockAt = started
resume.useClock(() => clockAt, () => 0.5)
const typed: Array<{ id: string; text: string }> = []
resume.useDeliver(async (s, text) => {
  typed.push({ id: s.id, text })
  return 'ok'
})

const other = store.saveProvider({ name: 'Elsewhere', kind: 'openrouter', apiKey: 'test-only-not-a-key', models: {} })
let count = 0
function fresh(providerId: string = other.id): string {
  const id = `link-${++count}`
  store.saveManaged({ id, cwd: home, providerId, model: null, permissionMode: 'default', createdAt: clockAt, engine: 'sdk' })
  hub.upsertSession(id, { workFolder: home, startedIn: 'this_app', backendRef: providerId, condition: 'resting' })
  return id
}
const blockedOf = (id: string) => hub.listSessions().find((s) => s.ref === id)!.heldUp as any
const limitedError = (ms: number, at: number) => classifyApiError({ error: 'rate_limit', status: 429, text: `API Error: 429 Please try again in ${Math.round(ms / 60_000)} minutes.`, builtIn: false, at })

beforeEach(() => {
  typed.length = 0
})

test('a resume.json from before the rewrite comes back as it was, and what was armed carries on once', async () => {
  for (const sid of ['kept-off', 'kept-ready', 'kept-claude', 'kept-fired']) hub.upsertSession(sid, { workFolder: home, startedIn: 'this_app', backendRef: 'anthropic', condition: 'resting' })
  hub.upsertSession('kept-armed', { workFolder: home, startedIn: 'this_app', backendRef: 'kept-provider', condition: 'resting', tty: { ref: 't-kept', computerCols: 1, handsetCols: 0 } })
  assert.deepEqual(resume.resumeFor('kept-armed'), { condition: 'scheduled', moment: started + 30_000, actor: 'this_app', canAbort: true, canSchedule: false, because: null })
  assert.deepEqual(resume.resumeFor('kept-off'), { condition: 'inactive', moment: started + 3_600_000, actor: 'claude', canAbort: false, canSchedule: false, because: 'called_off' })
  assert.equal(resume.resumeFor('kept-ready')?.because, 'discarded')
  assert.equal(resume.resumeFor('kept-claude')?.condition, 'scheduled')
  assert.equal(resume.resumeFor('kept-fired'), null)
  assert.equal(blockedOf('kept-armed')?.pickUp?.condition, 'scheduled', 'the block clients see carries it')
  clockAt = started + 31_000
  await resume.tick()
  await resume.tick()
  assert.deepEqual(typed.map((t) => t.id), ['kept-armed'])
  assert.equal(typed[0]!.text, CONTINUE_TEXT.provider)
  assert.ok(JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'resume.json'), 'utf8')).every((e: { sid?: unknown }) => typeof e.sid === 'string'), 'the file is written back in the same shape')
})

test('a rate limit through the real hub and account arms at its reset and types the provider words', async () => {
  const id = fresh()
  const at = clockAt
  hub.blockSession(id, limitedError(5 * 60_000, at), at)
  const r = blockedOf(id)!.pickUp!
  assert.equal(r.condition, 'scheduled')
  assert.equal(r.actor, 'this_app')
  clockAt = r.moment! + 1
  account.tickAccount(clockAt)
  await resume.tick()
  assert.deepEqual(typed, [{ id, text: CONTINUE_TEXT.provider }])
  assert.equal(blockedOf(id), null)
})

test('a session a rewind replaced is never carried on: it would come back to Home', async () => {
  const id = fresh()
  const at = clockAt
  hub.blockSession(id, limitedError(3 * 60_000, at), at)
  assert.equal(blockedOf(id)?.pickUp?.condition, 'scheduled')
  hub.replaceSession(id, fresh(), null)
  clockAt += 10 * 60_000
  account.tickAccount(clockAt)
  await resume.tick()
  assert.deepEqual(typed, [])
  assert.equal(hub.getSession(id), undefined)
})

test('a refusal is the ResumeError the routes catch, with its status and code', async () => {
  await assert.rejects(resume.setAutoContinue('no-such-session', true), (e: unknown) => {
    assert.ok(e instanceof resume.ResumeError)
    assert.ok(e instanceof ResumeRefusal)
    assert.equal(e.status, 404)
    assert.equal(e.code, 'chat_missing')
    return true
  })
})

test('the per-server setting is what login continuation reads, stored as before', () => {
  assert.equal(store.settings.loginContinue, undefined)
  resume.setLoginContinue(false)
  assert.equal(store.settings.loginContinue, false)
  resume.setLoginContinue(true)
  assert.equal(store.settings.loginContinue, true)
})

// Claude Code's screens as test/fixtures/limit-screens hold them, read by the real findBox, boxWords,
// looksBusy and findMenu, which the sealed tests stood in for.
const screenLines = (name: string) => readFileSync(join(import.meta.dirname, 'fixtures', 'limit-screens', `${name}.txt`), 'utf8').replace(/\n$/, '').split('\n')
function standIn(names: string[]) {
  const screens = names.map(screenLines)
  let i = 0
  const pressed: string[] = []
  const lines: string[] = []
  const chosen: number[] = []
  const term = {
    screen: async () => screens[Math.min(i, screens.length - 1)]!.join('\n'),
    press: (d: string) => { pressed.push(d); i++ },
    type: async (t: string) => { lines.push(t); i++; return { ok: true } },
    choose: async (_menu: string, index: number) => { chosen.push(index); i++; return true },
    sleep: async () => {},
  }
  return { term, pressed, lines, chosen }
}

test('the screen readers find the box and the menu on real screens: armed means the newest line', () => {
  assert.deepEqual(resume.armedOnScreen(screenLines('armed')), { armed: true, time: '4:30pm (America/Toronto)', count: 1 })
  assert.equal(resume.armedOnScreen(screenLines('cancelled')).armed, false)
  assert.deepEqual(resume.armedOnScreen(screenLines('rearmed')), { armed: true, time: '4:30pm (America/Toronto)', count: 2 })
  assert.equal(resume.armedOnScreen(screenLines('fired-working')).armed, false)
  assert.equal(resume.armedOnScreen(screenLines('stale-prefill')).armed, false)
})

test('Don’t on the real screens: Esc once, confirmed by the cancelled line', async () => {
  const t = standIn(['armed', 'cancelled'])
  assert.deepEqual(await resume.drive(t.term, false, () => false), { ok: true })
  assert.deepEqual([t.pressed, t.lines, t.chosen], [['\x1b'], [], []])
})

test('Continue automatically on the real screens: the menu is found and its option picked', async () => {
  const t = standIn(['cancelled', 'menu-arm', 'rearmed'])
  assert.deepEqual(await resume.drive(t.term, true, () => false), { ok: true, time: '4:30pm (America/Toronto)' })
  assert.deepEqual([t.pressed, t.lines, t.chosen], [[], ['/rate-limit-options'], [1]])
})

test('nothing is pressed while the real screen shows Claude working', async () => {
  const t = standIn(['fired-working'])
  assert.deepEqual(await resume.drive(t.term, false, () => false), { ok: false, code: 'working' })
  assert.deepEqual(t.pressed, [])
})

test('Continue clears Claude Code’s own “continue” and no other text, as the /continue route calls it', async () => {
  let box = 'continue'
  const pressed: string[] = []
  const lines: string[] = []
  const type = async (text: string) => {
    if (box) return { ok: false, reason: 'busy_input' as const, text: box }
    lines.push(text)
    return { ok: true }
  }
  const io = { type, keys: (d: string) => { pressed.push(d); box = '' }, sleep: async () => {} }
  assert.deepEqual(await resume.typeContinue(io, CONTINUE_TEXT.manual), { ok: true })
  assert.deepEqual([pressed, lines], [['\x7f'.repeat('continue'.length)], [CONTINUE_TEXT.manual]])
  box = 'continue with the parser'
  pressed.length = 0
  assert.deepEqual(await resume.typeContinue(io, CONTINUE_TEXT.manual), { ok: false, reason: 'busy_input', text: 'continue with the parser' })
  assert.deepEqual(pressed, [])
})
