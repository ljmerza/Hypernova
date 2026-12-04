// A. The account, signing in again through a terminal the server holds, and other providers' troubles.
// One server for the whole file; the tests run in order and each starts where the one before stopped.

import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { mkdir, rm, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { flush, prepareEnvironment, readAllFiles, readStateFile, removeScratch, sleep, view, waitFor } from './helpers/env.ts'

// ---- sample data, fixed before the server starts --------------------------------------------------

const T0 = Date.now()
const MIN = 60_000
const HOUR = 60 * MIN

/** The five-hour limit the older server version left in account.json. */
const LIMIT_SINCE = T0 - 23 * MIN
const LIMIT_RESET = T0 + 3 * HOUR + 40 * MIN
const LIMIT_WORDS = "You've hit your session limit · resets 11:40pm (Atlantic/Reykjavik)"
const LIMIT_SESSION = randomUUID()
/** A moment after the limit's reset, for `tickIdentity`. */
const AFTER_RESET = LIMIT_RESET + 5_000

const OLD_LIMITED = 'provider-tests-old-limited'
const NEW_LIMITED = 'provider-tests-new-limited'
const OLD_BAD_KEY = 'provider-tests-old-bad-key'

const oldAccountFile = {
  account: {
    state: 'limited',
    providerId: 'anthropic',
    plan: 'max',
    limit: {
      window: 'five_hour',
      label: 'session limit',
      resetsAt: LIMIT_RESET,
      autoResumeAt: LIMIT_RESET,
      usingCredits: false,
    },
    reason: null,
    text: LIMIT_WORDS,
    since: LIMIT_SINCE,
    sessionId: LIMIT_SESSION,
    checkedAt: LIMIT_SINCE,
    loginExpiresAt: null,
  },
  okAt: LIMIT_SINCE - 2 * MIN,
  // no replyAt, clearedAt or under: the older version wrote none of them
  byCheck: false,
  providers: {
    // no `until` anywhere: the older version didn't write it
    [OLD_LIMITED]: { state: 'limited', text: 'Rate limit exceeded: tests-only free tier, 20 requests per minute', since: T0 - 4 * HOUR - 10 * MIN },
    [NEW_LIMITED]: { state: 'limited', text: 'Rate limit exceeded: tests-only free tier, 20 requests per minute', since: T0 - 6 * MIN },
    [OLD_BAD_KEY]: { state: 'bad_key', text: '401 {"error":{"message":"No auth credentials found","code":401}}', since: T0 - 5 * HOUR },
  },
}

const scratch = await prepareEnvironment(join(import.meta.dirname, '..', 'fixtures', 'fake-claude.sh'), {
  'account.json': oldAccountFile,
})

const hub = await import('../../src/hub.ts')
const account = await import('../../src/account.ts')
const store = await import('../../src/store.ts')
const blockers = await import('../../src/blockers.ts')

// ---- what the apps are told ----------------------------------------------------------------------

const heard: Record<string, any>[] = []
hub.joinClient({
  send(s: string) {
    try {
      heard.push(JSON.parse(s) as Record<string, any>)
    } catch {
      heard.push({ topic: '(not JSON)', raw: s })
    }
  },
})
const heardSince = (mark: number, topic: string) => heard.slice(mark).filter((m) => m.topic === topic)

after(async () => {
  try {
    account.cancelSignin()
  } finally {
    await sleep(300)
    await removeScratch(scratch)
  }
})

// ---- helpers ------------------------------------------------------------------------------------

const signedInMarker = join(scratch.fakeState, 'signed-in')
const markSignedIn = () => writeFile(signedInMarker, '')
const markSignedOut = () => rm(signedInMarker, { force: true })

const identity = () => account.getIdentity()
const flow = () => view(identity().signinFlow)
const showFlow = () => ({ condition: identity().condition, signinFlow: identity().signinFlow })

const TROUBLE_LINE_TURNED_AWAY = 'That code didn’t work. Copy it again from the sign-in page.'
const TROUBLE_STARTED_OVER =
  'That code didn’t work, so the sign-in started over. Open the sign-in page again and copy the new code.'

/** Makes a terminal session in a working folder of its own. */
async function terminalSession(label: string, condition: 'busy' | 'resting'): Promise<string> {
  const id = randomUUID()
  const cwd = join(scratch.work, label)
  await mkdir(cwd, { recursive: true })
  hub.upsertChat(id, {
    workFolder: cwd,
    startedIn: 'tty',
    backendRef: 'anthropic',
    condition,
    tty: { ref: `tty-${label}`, computerCols: 1, handsetCols: 0 },
  })
  return id
}

/** A sign-in error in session `id`, read by the server with no status check of its own. */
function stopBySigninError(id: string, words: string, at: number) {
  const reading = blockers.classifyApiError({ error: 'authentication_failed', status: 401, text: words, builtIn: true, at })
  hub.stallChat(id, { ...reading, check: false }, at)
}

/** Waits for the sign-in to show its address and returns it with its state. */
async function awaitCode(what: string, extra: (f: Record<string, any>) => boolean = () => true) {
  const f = await waitFor(what, () => (flow().condition === 'code_awaited' && flow().link && extra(flow()) ? flow() : null), showFlow)
  const link = String(f.link)
  const state = account.signInState(link)
  assert.ok(state, `the sign-in address has a state: ${link}`)
  return { link, state, trouble: f.trouble as unknown }
}

async function awaitSignedInAgain(what: string) {
  await waitFor(what, () => identity().signinFlow === null && identity().condition === 'fine', showFlow)
}

function cancelAnySignin() {
  if (identity().signinFlow !== null) account.cancelSignin()
}

/** The coded error a call threw (or rejected with), as a plain view. */
async function codedError(run: () => unknown): Promise<Record<string, any>> {
  try {
    await run()
  } catch (e) {
    return view(e)
  }
  assert.fail('expected the call to fail with a coded error')
}

async function logsSay(words: string) {
  return waitFor(`the logs to say "${words}"`, async () => {
    const all = await readAllFiles(scratch.logs)
    return all.includes(words) ? all : null
  })
}

function assertKeptOut(where: string, text: string, secrets: Record<string, string>) {
  for (const [what, secret] of Object.entries(secrets)) {
    assert.ok(!text.includes(secret), `${where} must not hold ${what} (${secret})`)
  }
}

// ---- the tests ----------------------------------------------------------------------------------

test('A1: an account file from an older version starts capped by its kept five-hour limit, and old provider troubles end by time', async () => {
  assert.equal(hub.getAllowance().shortWindow, null, 'the meter is empty before the account starts')

  account.startIdentity()
  await account.askSigninCheck()

  const id = identity()
  assert.equal(id.condition, 'capped')
  assert.equal(id.tier, 'max')
  assert.equal(id.cap?.bucket, 'short_window')
  assert.equal(id.cap?.refillTime, LIMIT_RESET)
  assert.equal(id.beganTime, LIMIT_SINCE)
  assert.equal(id.chatRef, LIMIT_SESSION)
  assert.equal(id.signinFlow, null)

  const meter = hub.getAllowance()
  assert.deepEqual(meter.shortWindow, { percentUsed: 100, refillTime: LIMIT_RESET })
  assert.equal(meter.comesFrom, 'from_anthropic')

  assert.equal(account.backendStatus(OLD_LIMITED), null, 'a limit with no `until` ends 3 hours after it began')
  assert.equal(account.backendStatus(NEW_LIMITED)?.state, 'limited', 'a limit that began minutes ago still holds')
  const badKey = account.backendStatus(OLD_BAD_KEY)
  assert.equal(badKey?.state, 'bad_key', 'a refused key does not end by time')
  assert.equal(badKey?.budget, false)
})

test('A2: losing the sign-in while over a limit marks the meter outdated, and signing in again brings the limit back', async () => {
  const session = await terminalSession('a2-revoked', 'busy')
  const mark = heard.length
  const at = Date.now()
  stopBySigninError(
    session,
    'Please run /login · API Error: 401 {"type":"error","error":{"type":"authentication_error","message":"OAuth token has been revoked. Please obtain a new token or refresh your existing token."}}',
    at,
  )
  await flush()

  const id = identity()
  assert.equal(id.condition, 'signed_out')
  assert.equal(id.cause, 'withdrawn')
  assert.equal(hub.getAllowance().comesFrom, 'outdated')
  assert.ok(
    heardSince(mark, 'allowance.changed').some((m) => view(m.allowance).comesFrom === 'outdated'),
    'an allowance.changed message said the meter is outdated',
  )
  assert.ok(heardSince(mark, 'identity.changed').length > 0, 'a new identity.changed went out')
  assert.equal(account.allowanceStale(), true)

  const file = await waitFor(
    'account.json to say logged_out',
    async () => {
      const f = await readStateFile(scratch, 'account.json')
      return view(f?.account).state === 'logged_out' ? f : null
    },
    () => null,
    5_000,
  )
  assert.equal(view(file.under).since, LIMIT_SINCE, 'the limit is kept under the lost sign-in')

  account.noteSignin(Date.now())
  await account.askSigninCheck(true)

  const back = identity()
  assert.equal(back.condition, 'capped')
  assert.equal(back.beganTime, LIMIT_SINCE)
  assert.equal(back.content, LIMIT_WORDS)
  assert.equal(hub.getAllowance().comesFrom, 'from_anthropic')
  assert.equal(account.allowanceStale(), false)
  const chat = hub.listChats().find((c) => c.ref === session)
  assert.ok(chat, 'the session is listed')
  assert.equal(chat.heldUp, null)
})

test('A3: signed out by a status check, the phone signs in through the held terminal and nothing secret is written', async () => {
  account.tickIdentity(AFTER_RESET)
  assert.equal(identity().condition, 'fine', 'the limit is over once its reset passed')

  await markSignedOut()
  await account.askSigninCheck(true)
  assert.equal(identity().condition, 'signed_out')
  assert.equal(identity().cause, 'signed_out')

  const mark = heard.length
  const codeFirstPart = 'Qm7Tz2Lw9Kx4Rv8Np3'
  let state = ''
  try {
    account.startSignin('handset')
    const shown = await awaitCode('the sign-in to show its address')
    state = shown.state
    assert.ok(shown.link.startsWith('https://claude.ai/oauth/authorize?'), shown.link)
    const fromUrl = new URL(shown.link).searchParams.get('state')
    assert.ok(fromUrl?.startsWith('FakeState'), `the address's state: ${fromUrl}`)
    assert.equal(state, fromUrl)

    const notWhole = await codedError(() => account.submitSigninCode('Hb5Dc8Ge1Jf6'))
    assert.equal(notWhole.status, 400)
    assert.equal(notWhole.code, 'passcode_wrong')

    await account.submitSigninCode(`${codeFirstPart}#${state}`)
    assert.equal(flow().condition, 'wrapping_up', 'a whole code goes in at once')

    await awaitSignedInAgain('the sign-in to finish')
    assert.equal(identity().tier, 'max')
  } finally {
    cancelAnySignin()
  }

  assert.ok(
    heardSince(mark, 'identity.changed').some((m) => view(view(m.identity).signinFlow).condition === 'code_awaited'),
    'an identity.changed showed the sign-in waiting for its code',
  )

  const needless = await codedError(() => account.startSignin('handset'))
  assert.equal(needless.status, 409)
  assert.equal(needless.code, 'needless')
  assert.match(String(needless.message), /already signed in on this \S+/)

  const logs = await logsSay('sign-in started')
  assertKeptOut('the logs', logs, { "the code's first part": codeFirstPart, 'the state': state, 'the address': 'oauth/authorize' })
  const accountFile = JSON.stringify(await readStateFile(scratch, 'account.json'))
  assertKeptOut('account.json', accountFile, { 'the state': state })
})

test("A4: another provider's refused key shows as key_refused until it answers again", async () => {
  const saved = store.saveBackend({
    name: 'Router used by tests',
    kind: 'openrouter',
    apiKey: 'made-up-key-for-tests-only-a4',
    models: { default: 'tests-vendor/tests-model' },
  })
  try {
    const mark = heard.length
    const at = Date.now()
    account.backendKeyRefused(saved.id, '401 {"error":{"message":"User not found.","code":401}}', at)
    await flush()

    const listed = store.listBackends().find((b) => b.id === saved.id)
    assert.ok(listed, 'the provider is listed')
    assert.equal(listed.status?.state, 'bad_key')

    const told = heardSince(mark, 'backends.changed').some((m) =>
      (Array.isArray(m.backends) ? (m.backends as unknown[]) : []).some((b) => {
        const v = view(b)
        return v.ref === saved.id && view(v.standing).condition === 'key_refused'
      }),
    )
    assert.ok(told, 'a backends.changed message listed it with its key refused')

    account.noteBackendFine(saved.id, at + 1_000, 'tests-vendor/tests-model-v2')
    assert.equal(account.backendStatus(saved.id), null)
  } finally {
    store.deleteBackend(saved.id)
  }
})

test('A5: a refused sign-in is signed in again with a plan sign-in whose success shares the prompt line', async () => {
  cancelAnySignin()
  account.tickIdentity(AFTER_RESET)
  await markSignedIn()
  await account.askSigninCheck()
  assert.equal(identity().condition, 'fine')

  const session = await terminalSession('a5-turned-down', 'resting')
  stopBySigninError(
    session,
    'Please run /login · API Error: 401 {"type":"error","error":{"type":"authentication_error","message":"Invalid authorization header"}}',
    Date.now(),
  )
  await flush()
  assert.equal(identity().condition, 'signed_out')
  assert.equal(identity().cause, 'turned_down')

  // The stand-in only says "signed in" again once the sign-in below has really worked.
  await markSignedOut()

  const mark = heard.length
  const seen: Record<string, any>[] = []
  const codeFirstPart = 'Wy4Hs8Bn1Ce6Gt0Up5'
  let state = ''
  try {
    account.startSignin('handset', { method: 'plan_signin' })
    const shown = await awaitCode('the plan sign-in to show its address')
    state = shown.state
    await account.submitSigninCode(`${codeFirstPart}#${state}`)
    await waitFor(
      'the plan sign-in to finish',
      () => {
        seen.push({ ...flow() })
        return identity().signinFlow === null && identity().condition === 'fine'
      },
      showFlow,
    )
  } finally {
    cancelAnySignin()
  }

  const flows = [
    ...seen,
    ...heardSince(mark, 'identity.changed').map((m) => view(view(m.identity).signinFlow)),
  ]
  assert.ok(!flows.some((f) => f.condition === 'broke'), 'the sign-in never broke')
  assert.ok(!flows.some((f) => f.trouble != null), `the sign-in never had trouble: ${JSON.stringify(flows.find((f) => f.trouble != null))}`)
  assert.equal(identity().condition, 'fine')

  const logs = await readAllFiles(scratch.logs)
  assertKeptOut('the logs', logs, { "the code's first part": codeFirstPart, 'the state': state, 'the address': 'oauth/authorize' })
})

test('A6: with the newer prompt, a pasted web address is turned away and a refused code starts the sign-in over', async () => {
  await markSignedOut()
  await account.askSigninCheck(true)
  assert.equal(identity().condition, 'signed_out')

  process.env.FAKE_CLAUDE_STYLE = '2.1.326'
  try {
    account.startSignin('handset')
    const first = await awaitCode('the sign-in to show its address')

    await account.submitSigninCode(`https://claude.ai/tests/pasted-page/callback#${first.state}`)
    assert.equal(flow().condition, 'wrapping_up', 'the web address is typed in')

    const again = await awaitCode('the sign-in to wait for another code', (f) => f.trouble === TROUBLE_LINE_TURNED_AWAY)
    assert.equal(again.trouble, TROUBLE_LINE_TURNED_AWAY)
    assert.equal(again.link, first.link, 'the same sign-in still waits')

    await account.submitSigninCode(`WrongPx3Yd7Mk#${first.state}`)
    const anew = await awaitCode('a new sign-in after the refused code', (f) => f.link !== first.link)
    assert.notEqual(anew.link, first.link)
    assert.notEqual(anew.state, first.state)
    assert.equal(anew.trouble, TROUBLE_STARTED_OVER)

    await account.submitSigninCode(`Fv2Qa9Zr6Lm#${anew.state}`)
    await awaitSignedInAgain('the new sign-in to finish')
  } finally {
    delete process.env.FAKE_CLAUDE_STYLE
    cancelAnySignin()
  }
})

test("A7: the sign-in's expiry date from a status check reaches the account, its message and its file", async () => {
  const expiresIso = '2029-06-17T08:45:30.000Z'
  const expiresMs = Date.parse(expiresIso)
  await markSignedIn()
  try {
    process.env.FAKE_CLAUDE_LOGIN_EXPIRES = expiresIso
    const mark = heard.length
    await account.askSigninCheck(true)
    assert.equal(identity().condition, 'fine')
    assert.equal(identity().accessLapseTime, expiresMs)
    assert.ok(
      heardSince(mark, 'identity.changed').some((m) => view(m.identity).accessLapseTime === expiresMs),
      'an identity.changed carried the expiry',
    )
    await waitFor(
      "account.json's loginExpiresAt to be the date",
      async () => view((await readStateFile(scratch, 'account.json'))?.account).loginExpiresAt === expiresMs,
      () => null,
      5_000,
    )

    process.env.FAKE_CLAUDE_LOGIN_EXPIRES = 'null'
    await account.askSigninCheck(true)
    assert.equal(identity().condition, 'fine')
    assert.equal(identity().accessLapseTime, null)

    process.env.FAKE_CLAUDE_LOGIN_EXPIRES = expiresIso
    await account.askSigninCheck(true)
    assert.equal(identity().accessLapseTime, expiresMs)

    await markSignedOut()
    await account.askSigninCheck(true)
    assert.equal(identity().condition, 'signed_out')
    assert.equal(identity().accessLapseTime, null)
  } finally {
    delete process.env.FAKE_CLAUDE_LOGIN_EXPIRES
  }
})
