// B. Carrying on by itself after signing in again. One server for the file; every test starts clean
// (signed in, the clock at the real time, no deliveries, no carry-on records, the setting absent) and
// makes sessions of its own, which are ended afterwards so they can't touch the next test.

import { after, afterEach, before, beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { appendFile, mkdir, writeFile } from 'node:fs/promises'
import { dirname, join } from 'node:path'
import { flush, prepareEnvironment, realAfter, removeScratch, sleep, view, waitFor } from './helpers/env.ts'

const scratch = await prepareEnvironment(join(import.meta.dirname, '..', 'fixtures', 'fake-claude.sh'))

const hub = await import('../../src/hub.ts')
const account = await import('../../src/account.ts')
const store = await import('../../src/store.ts')
const blockers = await import('../../src/blockers.ts')
const resume = await import('../../src/resume.ts')
const normalize = await import('../../src/normalize.ts')

// ---- the carrying on's clock and deliveries -------------------------------------------------------

const SECOND = 1_000
const MIN = 60 * SECOND
const HOUR = 60 * MIN

let now = Date.now()
type Answer = 'ok' | 'retry' | 'typing' | 'no'
let answer: Answer = 'ok'
type Delivery = { id: string; text: string; answer: Answer; at: number }
const deliveries: Delivery[] = []

resume.swapClock(() => now, () => 0.5)
resume.swapDelivery(async (s, text) => {
  deliveries.push({ id: s.id, text, answer, at: now })
  return answer
})

/** What was sent (delivered and answered `ok`), to `id` or to anyone. */
const sent = (id?: string) => deliveries.filter((d) => d.answer === 'ok' && (id === undefined || d.id === id))

/** Time passing: the clock moves ahead, then two looks. */
async function passTime(ms: number) {
  now += ms
  await resume.tick()
  await resume.tick()
}

// ---- the account ----------------------------------------------------------------------------------

const SIGNED_IN_MAX = { loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: 'max' }
/** Signed in again: no `now` is passed, so the account dates it by the real clock, never by ours. */
const signIn = () => account.applySigninCheck(SIGNED_IN_MAX, true)
const condition = () => account.getIdentity().condition

const LAPSED_WORDS =
  'Please run /login · API Error: 401 {"type":"error","error":{"type":"authentication_error","message":"OAuth token has expired. Please obtain a new token or refresh your existing token."}}'

/**
 * The lost sign-in stops session `id` at `at`; the clock moves there if it is behind. By default `at` is one
 * ms after the later of the clock's now and the real time, so it is always after every sign-in so far (sign-ins
 * are dated by the real clock: the account ignores a lost-sign-in block dated at or before the latest moment it
 * knew the sign-in worked). A stop may be ahead of the real time; nothing saying "worked" may be.
 */
function stop(id: string, at?: number): number {
  if (at === undefined) at = Math.max(now, Date.now()) + 1
  if (at > now) now = at
  hub.stallChat(id, blockers.classifyApiError({ error: 'authentication_failed', status: 401, text: LAPSED_WORDS, builtIn: true, at }), at)
  return at
}

const LIMIT_ZONE = 'Pacific/Auckland'

/** The reset as Claude Code shows it: `3:40am`, in `LIMIT_ZONE`. */
function shownTime(ms: number): string {
  const parts = new Intl.DateTimeFormat('en-US', { timeZone: LIMIT_ZONE, hour: 'numeric', minute: '2-digit', hour12: true }).formatToParts(ms)
  const part = (type: string) => parts.find((p) => p.type === type)?.value ?? ''
  return `${part('hour')}:${part('minute')}${part('dayPeriod').toLowerCase()}`
}

/**
 * A five-hour usage limit stops session `id` now; returns the reset in epoch ms. The words are Claude Code's own
 * for it: they start with the limit itself (nothing before `You've hit your`) and give the reset's time and zone.
 */
function stopByFiveHourLimit(id: string): number {
  const at = now
  const resetsAtSeconds = Math.floor((at + HOUR) / 1000)
  const words = `You've hit your session limit · resets ${shownTime(resetsAtSeconds * 1000)} (${LIMIT_ZONE})`
  hub.stallChat(
    id,
    blockers.classifyApiError({
      error: 'rate_limit',
      apiError: 'usage_limit_reached',
      status: 429,
      text: words,
      rateLimitInfo: { status: 'rejected', rateLimitType: 'five_hour', resetsAt: resetsAtSeconds },
      builtIn: true,
      at,
    }),
    at,
  )
  return resetsAtSeconds * 1000
}

// ---- sessions -------------------------------------------------------------------------------------

/** Every session made by the running test, ended after it. */
const made = new Set<string>()

async function folderFor(id: string) {
  const cwd = join(scratch.work, id)
  await mkdir(cwd, { recursive: true })
  return cwd
}

/** A session the server started, on the person's own sign-in unless `providerId` says otherwise. */
async function managedSession(providerId = 'anthropic'): Promise<string> {
  const id = randomUUID()
  made.add(id)
  const cwd = await folderFor(id)
  store.storeManaged({ id, cwd, providerId, model: null, permissionMode: 'default', createdAt: now, engine: 'sdk' })
  hub.upsertChat(id, { workFolder: cwd, startedIn: 'this_app', backendRef: providerId, condition: 'resting' })
  return id
}

type Line = Record<string, unknown>
const iso = (ms: number) => new Date(ms).toISOString()
function promptLine(words: string, at: number, parentUuid: string | null): Line {
  return {
    type: 'user',
    uuid: randomUUID(),
    parentUuid,
    timestamp: iso(at),
    isSidechain: false,
    message: { role: 'user', content: words },
  }
}
const toText = (lines: Line[]) => lines.map((l) => JSON.stringify(l) + '\n').join('')

/** A terminal session whose transcript holds one prompt from `promptAt`; returns its id and transcript. */
async function terminalSession(promptAt: number): Promise<{ id: string; transcript: string; lastUuid: string }> {
  const id = randomUUID()
  made.add(id)
  const cwd = await folderFor(id)
  const transcript = hub.transcriptFile(cwd, id)
  await mkdir(dirname(transcript), { recursive: true })
  const first = promptLine('Rename the helper in lighthouse.ts and update its callers', promptAt, null)
  await writeFile(transcript, toText([first]))
  const rec = hub.upsertChat(id, {
    workFolder: cwd,
    transcriptPath: transcript,
    startedIn: 'tty',
    backendRef: 'anthropic',
    condition: 'resting',
    tty: { ref: `tty-tests-${id.slice(0, 8)}`, computerCols: 1, handsetCols: 0 },
  })
  hub.readerFor(rec)
  return { id, transcript, lastUuid: String(first.uuid) }
}

const chat = (id: string) => hub.listChats().find((c) => c.ref === id)
const heldUp = (id: string) => chat(id)?.heldUp ?? null
const pickUp = (id: string) => view(heldUp(id)?.pickUp)
const show = (id: string) => JSON.stringify({ heldUp: heldUp(id), carryOn: resume.carryOnFor(id) })

// ---- the file's own setup ------------------------------------------------------------------------

/** The other provider, for B21. */
let otherProvider = ''

before(() => {
  otherProvider = store.saveBackend({
    name: 'Router for carry-on tests',
    kind: 'openrouter',
    apiKey: 'made-up-key-for-tests-only-b',
    models: { default: 'tests-vendor/tests-model' },
  }).id
})

beforeEach(async () => {
  signIn()
  await sleep(5)
  now = Date.now()
  deliveries.length = 0
  answer = 'ok'
  delete store.settings.loginContinue
  resume.forgetCarryOn()
})

afterEach(() => {
  for (const id of made) {
    try {
      hub.upsertChat(id, { condition: 'over', dialog: null })
    } catch {
      // a session the server already let go of
    }
  }
  made.clear()
  answer = 'ok'
})

after(async () => {
  try {
    account.cancelSignin()
    if (otherProvider) store.deleteBackend(otherProvider)
  } finally {
    await sleep(300)
    await removeScratch(scratch)
  }
})

// ---- the tests ----------------------------------------------------------------------------------

test('B1: a session stopped by the lost sign-in carries on by itself once, a little after signing in again', async () => {
  const id = await managedSession()
  stop(id)
  await flush()
  assert.equal(condition(), 'signed_out')
  assert.equal(heldUp(id)?.cause, 'signed_out')

  await passTime(2 * MIN)
  assert.equal(deliveries.length, 0, 'nothing is sent while signed out')

  signIn()
  await flush()
  assert.equal(heldUp(id), null, `nothing holds it up once signed in: ${show(id)}`)
  assert.equal(deliveries.length, 0, 'nothing is sent at the moment of signing in')

  await passTime(30 * SECOND)
  assert.deepEqual(sent().map((d) => [d.id, d.text]), [[id, blockers.CARRY_ON_TEXT.login]], show(id))

  await passTime(5 * MIN)
  await passTime(20 * MIN)
  assert.equal(sent(id).length, 1, 'never sent again')
  assert.equal(deliveries.length, 1)

  const ts = now
  assert.deepEqual(normalize.userPost('row-tests-1', ts, blockers.CARRY_ON_TEXT.login), {
    id: 'row-tests-1',
    kind: 'notice',
    ts,
    text: 'Continued by itself after signing in again',
    tone: 'info',
  })
  assert.equal(blockers.autoContinueOf(blockers.CARRY_ON_TEXT.loginManual), 'login_manual')
  assert.deepEqual(normalize.userPost('row-tests-2', ts, blockers.CARRY_ON_TEXT.loginManual), {
    id: 'row-tests-2',
    kind: 'notice',
    ts,
    text: 'Continued after signing in again',
    tone: 'info',
  })
})

test('B2: the words typed after signing in again ask to rerun failed agents without repeating finished work', () => {
  const words = blockers.CARRY_ON_TEXT.login.toLowerCase()
  assert.match(words, /continue/, words)
  assert.match(words, /agents?\b/, words)
  assert.match(words, /fail/, words)
  assert.ok(words.includes('sendmessage'), words)
  assert.ok(words.includes('run them again'), words)
  assert.ok(words.includes('do not repeat work that is already complete'), words)
})

test('B3: with carrying on turned off, the session waits for Continue, whose words say it signed in again', async () => {
  store.settings.loginContinue = false
  const id = await managedSession()
  const untouched = await managedSession()
  stop(id)
  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)

  assert.equal(deliveries.length, 0)
  assert.equal(heldUp(id)?.cause, 'signed_in', show(id))
  assert.equal(pickUp(id).condition, 'due', show(id))
  assert.equal(resume.continueText(id), blockers.CARRY_ON_TEXT.loginManual)
  assert.equal(resume.continueText(untouched), blockers.CARRY_ON_TEXT.manual)
})

test('B4: turning carrying on off after signing in, before its moment, stops it', async () => {
  const id = await managedSession()
  stop(id)
  signIn()
  await flush()
  store.settings.loginContinue = false
  await passTime(30 * SECOND)
  await passTime(5 * MIN)

  assert.equal(deliveries.length, 0)
  assert.equal(pickUp(id).condition, 'due', show(id))
})

test('B5: only the session the lost sign-in stopped carries on', async () => {
  const quietA = await managedSession()
  const quietB = await managedSession()
  const stopped = await managedSession()
  stop(stopped)
  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)

  assert.equal(sent(stopped).length, 1)
  assert.equal(sent(quietA).length, 0)
  assert.equal(sent(quietB).length, 0)
  assert.equal(deliveries.length, 1)
})

test("B6: signing in again leaves a session stopped by a usage limit to its limit's own schedule", async () => {
  const limited = await managedSession()
  const lost = await managedSession()
  const reset = stopByFiveHourLimit(limited)
  stop(lost)
  await flush()
  const planned = { ...pickUp(limited) }
  assert.equal(planned.condition, 'scheduled', show(limited))

  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)

  assert.equal(sent(limited).length, 0, 'nothing is sent to the limited session')
  assert.deepEqual({ ...pickUp(limited) }, planned, 'its plan is unchanged')

  account.tickIdentity(reset + SECOND)
  assert.equal(condition(), 'fine', 'the account is clean for the next tests')
})

test('B7: a session that ended after the stop does not carry on', async () => {
  const id = await managedSession()
  stop(id)
  hub.upsertChat(id, { condition: 'over' })
  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)

  assert.equal(deliveries.length, 0)
  assert.equal(resume.carryOnFor(id), null)
})

test("B8: a session waiting for the person's answer is not typed into", async () => {
  const id = await managedSession()
  stop(id)
  hub.upsertChat(id, { condition: 'your_turn' })
  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)
  await passTime(20 * MIN)

  assert.equal(deliveries.length, 0)
})

test('B9: an open menu holds the carrying on back until it closes', async () => {
  const { id } = await terminalSession(Date.now() - 2 * MIN)
  stop(id)
  hub.upsertChat(id, {
    dialog: { id: 'menu-tests-b9', title: 'Choose a model for this session', options: ['First choice', 'Second choice'] } as never,
  })
  signIn()
  await passTime(30 * SECOND)
  await passTime(2 * MIN)
  assert.equal(deliveries.filter((d) => d.id === id && d.answer === 'ok').length, 0, 'nothing is sent while the menu is open')

  hub.upsertChat(id, { dialog: null })
  await passTime(1 * MIN)
  await passTime(5 * MIN)
  assert.deepEqual(
    sent(id).map((d) => d.text),
    [blockers.CARRY_ON_TEXT.login],
    `sent once after the menu closed: ${show(id)}`,
  )
})

test('B10: a prompt the person typed after the stop means it does not carry on', async () => {
  const term = await terminalSession(Date.now() - 3 * MIN)
  const at = stop(term.id)
  // Typed after the stop, but dated by the real clock (no transcript line may be ahead of it).
  const typedAt = await realAfter(at)
  const typedAfter = promptLine('Never mind, show me the failing test output instead', typedAt, term.lastUuid)
  now = Math.max(now, typedAt)
  await appendFile(term.transcript, toText([typedAfter]))
  hub.scanTranscripts()

  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)

  assert.equal(deliveries.length, 0)
  assert.equal(resume.carryOnFor(term.id), null)
})

test("B11: /login typed in the session's own terminal signs the account in, and the session carries on once", async () => {
  const term = await terminalSession(Date.now() - 4 * MIN)
  const at = stop(term.id)
  await flush()
  assert.equal(condition(), 'signed_out')

  // Both lines come after the stop and are dated by the real clock: a "Login successful" dated ahead of it
  // would make the account ignore every lost-sign-in block until the real time caught up.
  const commandAt = await realAfter(at)
  const loginAt = await realAfter(commandAt)
  const command = promptLine(
    '<command-name>/login</command-name>\n<command-message>login</command-message>\n<command-args></command-args>',
    commandAt,
    term.lastUuid,
  )
  const result: Line = {
    type: 'system',
    subtype: 'local_command',
    level: 'info',
    isMeta: false,
    uuid: randomUUID(),
    parentUuid: command.uuid,
    timestamp: iso(loginAt),
    content: '<local-command-stdout>Login successful</local-command-stdout>',
  }
  now = Math.max(now, loginAt)
  await appendFile(term.transcript, toText([command, result]))
  hub.scanTranscripts()

  try {
    await waitFor('the account to be fine from the transcript', () => condition() === 'fine', () => account.getIdentity(), 10_000)

    await passTime(30 * SECOND)
    await passTime(5 * MIN)
    assert.deepEqual(sent(term.id).map((d) => d.text), [blockers.CARRY_ON_TEXT.login], show(term.id))
  } finally {
    // The "Login successful" line asked for a status check: let one finish before the next test.
    await account.askSigninCheck(true)
    await sleep(200)
  }
})

test('B12: a session that is already working by itself a few seconds after signing in is left alone', async () => {
  const id = await managedSession()
  stop(id)
  signIn()
  await flush()
  now += 3 * SECOND
  hub.upsertChat(id, { condition: 'busy' })
  await passTime(30 * SECOND)
  await passTime(5 * MIN)

  assert.equal(deliveries.length, 0)
})

test('B13: a signed-out block from hours before the lost sign-in does not carry on', async () => {
  const old = await managedSession()
  const recent = await managedSession()
  // The lost sign-in first stops the other session, dated a few hours ahead of the real time (our clock
  // follows it there)...
  stop(recent, Date.now() + 3 * HOUR)
  await flush()
  assert.equal(condition(), 'signed_out')
  // ...then the old block, dated a second ahead of the real time: after the last sign-in, so it shows while
  // signed out, but hours before the sign-out began.
  hub.setHoldUp(
    old,
    { cause: 'signed_out', content: 'Not logged in · Please run /login', refillTime: null, wakeTime: null },
    Date.now() + SECOND,
  )
  await flush()
  assert.equal(heldUp(old)?.cause, 'signed_out', 'the old block shows at first')

  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)

  assert.equal(sent(old).length, 0, 'nothing is sent to the old block')
  assert.deepEqual(
    sent().map((d) => d.id),
    [recent],
    'exactly one send, to the session stopped by the lost sign-in',
  )
})

test('B14: under a usage limit, the session stopped by the lost sign-in waits for the reset, then carries on once', async () => {
  const limited = await managedSession()
  const lost = await managedSession()
  const reset = stopByFiveHourLimit(limited)
  stop(lost)

  signIn()
  await flush()
  assert.equal(condition(), 'capped')

  await passTime(30 * MIN)
  assert.equal(sent(lost).length, 0, 'nothing is sent while the limit holds')
  assert.equal(heldUp(lost), null, show(lost))

  now = Math.max(now, reset + SECOND)
  account.tickIdentity(reset + SECOND)
  assert.equal(condition(), 'fine')

  // After a usage limit's reset, carrying on is planned 30 to 90 s after the reset by the dice (60 s with
  // ours at 0.5), so the clock goes at least two minutes past the reset before the check. The first step is
  // the one the second run measured (the plan was made by then, its moment still ahead); the second takes
  // the clock to two minutes past the reset, with two ticks.
  await passTime(30 * SECOND)
  await passTime(Math.max(0, reset + 2 * MIN - now))
  assert.ok(now >= reset + 2 * MIN, `the clock is at least two minutes past the reset (${now - reset} ms)`)
  assert.equal(sent(lost).length, 1, `sent once after the reset: ${show(lost)}`)
  assert.equal(sent(lost)[0]?.text, blockers.CARRY_ON_TEXT.login)
  await passTime(5 * MIN)
  await passTime(20 * MIN)
  assert.equal(sent(lost).length, 1, 'still once')
})

test('B15: only a check right after a sign-in, with a plan, lets it carry on', async () => {
  const id = await managedSession()
  stop(id)

  account.applySigninCheck(SIGNED_IN_MAX, false)
  assert.equal(condition(), 'signed_out', 'a check not after a sign-in does not count')
  account.applySigninCheck({ loggedIn: false, authMethod: 'none', apiProvider: 'firstParty', subscriptionType: null }, false)
  assert.equal(condition(), 'signed_out')

  await passTime(30 * SECOND)
  await passTime(5 * MIN)
  assert.equal(deliveries.length, 0)
  assert.equal(heldUp(id)?.cause, 'signed_out')

  account.applySigninCheck({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: null }, true)
  assert.equal(condition(), 'plan_absent')
  await passTime(30 * SECOND)
  await passTime(5 * MIN)
  assert.equal(deliveries.length, 0)
})

test('B16: losing the sign-in again before the moment waits for the next sign-in, then carries on once', async () => {
  const first = await managedSession()
  const second = await managedSession()
  const third = await managedSession()
  stop(first)
  signIn()
  await flush()
  stop(second)
  await flush()
  assert.equal(condition(), 'signed_out')

  await passTime(30 * SECOND)
  await passTime(5 * MIN)
  assert.equal(sent(first).length, 0, 'nothing is sent while signed out again')

  signIn()
  await flush()
  stop(third)
  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)
  assert.equal(sent(first).length, 1, show(first))
})

test('B17: stopped again right after it carried on, it waits for Continue instead of carrying on again', async () => {
  const id = await managedSession()
  stop(id)
  signIn()
  await passTime(30 * SECOND)
  assert.equal(sent(id).length, 1)
  const sentAt = sent(id)[0]!.at

  for (let round = 1; round <= 3; round++) {
    hub.upsertChat(id, { condition: 'resting' })
    stop(id, sentAt + SECOND)
    signIn()
    await passTime(1 * MIN)
    assert.equal(sent(id).length, 1, `round ${round}: still one send`)
    assert.equal(heldUp(id)?.cause, 'signed_in', `round ${round}: ${show(id)}`)
    assert.equal(pickUp(id).condition, 'due', `round ${round}: ${show(id)}`)
  }
})

test('B18: losing the sign-in again more than 15 minutes after carrying on carries on again', async () => {
  const id = await managedSession()
  stop(id)
  signIn()
  await passTime(30 * SECOND)
  assert.equal(sent(id).length, 1)

  await passTime(16 * MIN)
  hub.upsertChat(id, { condition: 'resting' })
  stop(id)
  signIn()
  await passTime(30 * SECOND)
  await passTime(5 * MIN)
  assert.equal(sent(id).length, 2, show(id))
})

test('B19: several sessions carry on in the order they were stopped, at least 2 seconds apart', async () => {
  const ids = [await managedSession(), await managedSession(), await managedSession(), await managedSession()]
  const first = Math.max(now, Date.now()) + 1
  ids.forEach((id, i) => stop(id, first + i))
  signIn()
  await flush()

  const moments = ids.map((id) => {
    const plan = resume.carryOnFor(id)
    assert.ok(plan, `a carry-on is planned for each: ${show(id)}`)
    assert.equal(typeof plan.moment, 'number', show(id))
    return plan.moment as number
  })
  assert.ok(moments[0]! > now, `the first comes after the clock's now (${moments[0]} > ${now})`)
  for (let i = 1; i < moments.length; i++) {
    assert.ok(moments[i]! - moments[i - 1]! >= 2 * SECOND, `session ${i + 1} comes 2 s or more after session ${i}: ${moments.join(', ')}`)
  }

  await passTime(1 * MIN)
  await passTime(5 * MIN)
  for (const id of ids) assert.equal(sent(id).length, 1, show(id))
})

test('B20: each session carries on at its own moment, in order', async () => {
  const first = await managedSession()
  const second = await managedSession()
  stop(first)
  stop(second)
  signIn()
  await flush()
  const m1 = resume.carryOnFor(first)?.moment
  const m2 = resume.carryOnFor(second)?.moment
  assert.equal(typeof m1, 'number', show(first))
  assert.equal(typeof m2, 'number', show(second))

  now = Math.max(now, m1!)
  await resume.tick()
  await resume.tick()
  assert.deepEqual(sent().map((d) => d.id), [first], 'at the first moment only the first is sent')

  now = Math.max(now, m2!)
  await resume.tick()
  await resume.tick()
  assert.deepEqual(sent().map((d) => d.id), [first, second], 'at the second moment both, in order')
})

test("B21: a session stopped by another provider's refused key is not carried on by signing in", async () => {
  const onProvider = await managedSession(otherProvider)
  const own = await managedSession()
  try {
    const at = now
    hub.stallChat(
      onProvider,
      blockers.classifyApiError({
        error: 'authentication_failed',
        status: 401,
        text: '401 {"error":{"message":"User not found.","code":401}}',
        builtIn: false,
        at,
      }),
      at,
    )
    stop(own)
    await flush()
    assert.equal(heldUp(onProvider)?.cause, 'backend', show(onProvider))

    signIn()
    await passTime(30 * SECOND)
    await passTime(5 * MIN)
    assert.equal(sent(onProvider).length, 0, 'nothing is sent to the provider session')
    assert.equal(heldUp(onProvider)?.cause, 'backend', show(onProvider))
    assert.equal(sent(own).length, 1, 'the session on the own sign-in did carry on')
  } finally {
    account.clearBackendStatus(otherProvider)
  }
})

test("B22: the person's own unsent text in the way leaves the session waiting for Continue, discarded", async () => {
  answer = 'typing'
  const id = await managedSession()
  stop(id)
  signIn()
  await passTime(30 * SECOND)

  assert.equal(sent(id).length, 0)
  assert.equal(heldUp(id)?.cause, 'signed_in', show(id))
  assert.equal(pickUp(id).condition, 'due', show(id))
  assert.equal(pickUp(id).because, 'discarded', show(id))
})

test('B23: nowhere to type the words leaves the session waiting for Continue', async () => {
  answer = 'no'
  const id = await managedSession()
  stop(id)
  signIn()
  await passTime(30 * SECOND)

  assert.equal(sent(id).length, 0)
  assert.equal(heldUp(id)?.cause, 'signed_in', show(id))
  assert.equal(pickUp(id).condition, 'due', show(id))
})

test('B24: a reply in the stopped session proves the sign-in works, and nothing is typed into it', async () => {
  const id = await managedSession()
  const at = stop(id)
  // The reply comes after the stop, dated by the real clock.
  const replyAt = await realAfter(at)
  now = Math.max(now, replyAt)
  hub.chatFine(id, replyAt, 'claude-opus-4-5-20251101')
  await flush()
  assert.equal(condition(), 'fine')

  await passTime(30 * SECOND)
  await passTime(5 * MIN)
  assert.equal(deliveries.length, 0)
})

test('B25: of two stopped sessions, the one that got a reply is left alone and the other carries on', async () => {
  const replied = await managedSession()
  const waiting = await managedSession()
  stop(replied)
  const lastStop = stop(waiting)
  // The reply comes after both stops, dated by the real clock.
  const replyAt = await realAfter(lastStop)
  now = Math.max(now, replyAt)
  hub.chatFine(replied, replyAt, 'claude-sonnet-4-5-20250929')

  await passTime(30 * SECOND)
  await passTime(5 * MIN)
  assert.deepEqual(sent().map((d) => d.id), [waiting], `exactly once, to the other: ${show(waiting)}`)
})

test('B26: a background job blocked by the lost sign-in waits for the person until signed in, then rests', async () => {
  store.settings.claudeAgents = true
  try {
    const jobId = `job-tests-${randomUUID().slice(0, 8)}`
    const jobSession = randomUUID()
    made.add(jobSession)
    const cwd = await folderFor(jobSession)
    const jobDir = join(scratch.claudeDir, 'jobs', jobId)
    await mkdir(jobDir, { recursive: true })
    await writeFile(
      join(jobDir, 'state.json'),
      JSON.stringify({ state: 'blocked', needs: `login required: ${LAPSED_WORDS}` }) + '\n',
    )
    // `pid: null`: `claude agents` lists a job whose process it doesn't know this way
    const listing = [{ id: jobId, sessionId: jobSession, cwd, state: 'blocked', startedAt: now - 10 * MIN, pid: null }]

    const other = await managedSession()
    stop(other)
    await flush()
    assert.equal(condition(), 'signed_out')

    hub.applyAgentList(listing)
    await flush()
    const blocked = hub.getChat(jobSession) ?? chat(jobSession)
    assert.equal(blocked?.condition, 'your_turn', JSON.stringify(blocked))

    signIn()
    await flush()
    hub.applyAgentList(listing)
    await flush()
    const rec = hub.getChat(jobSession)
    assert.equal(rec?.condition, 'resting', JSON.stringify(rec))
    assert.ok(rec?.inquiry == null, `no inquiry: ${JSON.stringify(rec)}`)

    // The job leaves the list: its session (no transcript, not started by the server) is gone.
    hub.applyAgentList([])
    await flush()
    assert.equal(hub.getChat(jobSession), undefined, `no record left: ${JSON.stringify(hub.getChat(jobSession))}`)
    assert.equal(chat(jobSession), undefined, `not listed: ${JSON.stringify(chat(jobSession))}`)
    // gone: the cleanup after the test must not make it again
    made.delete(jobSession)
  } finally {
    store.settings.claudeAgents = false
  }
})

test('B27: a terminal session whose background job has stopped does not carry on', async () => {
  store.settings.claudeAgents = true
  try {
    const term = await terminalSession(Date.now() - 6 * MIN)
    stop(term.id)
    await flush()
    assert.equal(heldUp(term.id)?.cause, 'signed_out')

    const cwd = join(scratch.work, term.id)
    hub.applyAgentList([
      { id: `job-tests-${randomUUID().slice(0, 8)}`, sessionId: term.id, cwd, state: 'stopped', startedAt: now - 20 * MIN },
    ])
    await flush()

    signIn()
    await passTime(30 * SECOND)
    await passTime(5 * MIN)
    assert.equal(sent(term.id).length, 0)
    assert.equal(resume.carryOnFor(term.id), null)
  } finally {
    store.settings.claudeAgents = false
  }
})
