// C. Across a restart: the server starts with account.json (signed in) and resume.json (four sessions
// stopped by a lost sign-in, each at a different step) already there, and carries on only those it should.

import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import { prepareEnvironment, removeScratch, sleep, view } from './helpers/env.ts'

const SECOND = 1_000
const MIN = 60 * SECOND

const T0 = Date.now()
const BLOCKED_AT = T0 - 10 * MIN
const LAPSED_WORDS =
  'Please run /login · API Error: 401 {"type":"error","error":{"type":"authentication_error","message":"OAuth token has expired. Please obtain a new token or refresh your existing token."}}'

const FIRED = randomUUID()
const ARMED = randomUUID()
const HIDDEN = randomUUID()
const READY = randomUUID()
const names: Record<string, string> = { [FIRED]: 'fired', [ARMED]: 'armed', [HIDDEN]: 'hidden', [READY]: 'ready' }

/** A lost-sign-in record as the server writes it, made ten minutes ago. */
function record(sid: string, state: string, times: { at: number | null; firedAt: number | null; liftedAt: number | null }) {
  return {
    sid,
    providerId: 'anthropic',
    since: BLOCKED_AT,
    kind: 'logged_out',
    text: LAPSED_WORDS,
    resetsAt: null,
    state,
    at: times.at,
    by: 'hypernova',
    why: null,
    rearms: 0,
    createdAt: BLOCKED_AT,
    noticed: false,
    noticeAt: 0,
    firedAt: times.firedAt,
    liftedAt: times.liftedAt,
    login: true,
  }
}

const SIGNED_IN_AT = T0 - 30 * SECOND

const scratch = await prepareEnvironment(join(import.meta.dirname, '..', 'fixtures', 'fake-claude.sh'), {
  'account.json': {
    account: {
      state: 'ok',
      providerId: 'anthropic',
      plan: 'max',
      limit: null,
      reason: null,
      text: null,
      since: null,
      sessionId: null,
      checkedAt: SIGNED_IN_AT,
      loginExpiresAt: null,
    },
    okAt: SIGNED_IN_AT,
    replyAt: 0,
    clearedAt: SIGNED_IN_AT,
    byCheck: true,
    under: null,
    providers: {},
  },
  'resume.json': [
    record(FIRED, 'fired', { at: T0 - 20 * SECOND, firedAt: T0 - 20 * SECOND, liftedAt: SIGNED_IN_AT }),
    record(ARMED, 'armed', { at: T0 - 1 * SECOND, firedAt: null, liftedAt: SIGNED_IN_AT }),
    record(HIDDEN, 'hidden', { at: null, firedAt: null, liftedAt: null }),
    record(READY, 'ready', { at: T0 - 20 * SECOND, firedAt: null, liftedAt: T0 - 20 * SECOND }),
  ],
})

const hub = await import('../../src/hub.ts')
const account = await import('../../src/account.ts')
const store = await import('../../src/store.ts')
const blockers = await import('../../src/blockers.ts')
const resume = await import('../../src/resume.ts')

after(async () => {
  try {
    account.cancelSignin()
  } finally {
    await sleep(300)
    await removeScratch(scratch)
  }
})

let now = Date.now()
const deliveries: { id: string; text: string }[] = []
resume.swapClock(() => now, () => 0.5)
resume.swapDelivery(async (s, text) => {
  deliveries.push({ id: s.id, text })
  return text === blockers.CARRY_ON_TEXT.login ? 'ok' : 'no'
})

for (const id of [FIRED, ARMED, HIDDEN, READY]) {
  const cwd = join(scratch.work, names[id]!)
  await mkdir(cwd, { recursive: true })
  store.storeManaged({ id, cwd, providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: BLOCKED_AT - 5 * MIN, engine: 'sdk' })
  hub.upsertChat(id, { workFolder: cwd, startedIn: 'this_app', backendRef: 'anthropic', condition: 'resting' })
}

const sentTo = () => deliveries.map((d) => names[d.id] ?? d.id).sort()

test('C1: after a restart only the armed and the hidden sessions carry on, once each, and the ready one waits for Continue', async () => {
  await resume.tick()

  now += 2 * MIN
  await resume.tick()
  await resume.tick()

  assert.deepEqual(sentTo(), ['armed', 'hidden'], `sent to: ${JSON.stringify(deliveries.map((d) => names[d.id]))}`)
  for (const d of deliveries) assert.equal(d.text, blockers.CARRY_ON_TEXT.login, 'the words typed after signing in again')

  const ready = hub.listChats().find((c) => c.ref === READY)
  assert.ok(ready, 'the ready session is listed')
  assert.equal(view(ready.heldUp?.pickUp).condition, 'due', JSON.stringify(ready.heldUp))

  now += 2 * MIN
  await resume.tick()
  assert.deepEqual(sentTo(), ['armed', 'hidden'], 'still two sends, never to the fired or the ready one')
})
