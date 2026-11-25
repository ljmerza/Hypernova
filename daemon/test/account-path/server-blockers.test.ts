// SPEC.md, B: what stops a session, through the server's real hub, store, account, hooks and runner, in one
// process with a throwaway home.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { after, describe, test } from 'node:test'
import { waiter } from '../helpers/e2e.ts'
import { endWorld, makeWorld, view } from './helpers/world.ts'

const fixtures = join(import.meta.dirname, '..', 'fixtures')
const world = await makeWorld('hn-server-blockers-', join(fixtures, 'fake-claude.sh'))

// The product, only after the environment.
const hub = await import('../../src/hub.ts')
const { classifyApiError } = await import('../../src/blockers.ts')
const store = await import('../../src/store.ts')
const account = await import('../../src/account.ts')
const { handleHook } = await import('../../src/hooks.ts')
const runner = await import('../../src/runner.ts')

/** Everything the server told its apps, parsed, in order. */
const told: Record<string, any>[] = []
const removeClient = hub.addClient({
  send(s: string) {
    told.push(JSON.parse(s))
  },
})

after(async () => {
  removeClient()
  await endWorld(world, account.cancelLogin)
})

const lines: Record<string, any> = JSON.parse(readFileSync(join(fixtures, 'account-lines', 'lines.json'), 'utf8'))
const limitText: string = lines.limit.message.content[0].text

const MINUTE = 60_000
/** The words the apps see for the person's account's condition (the protocol's names). */
const ACCOUNT_CONDITIONS = ['fine', 'capped', 'credit_out', 'signed_out', 'plan_absent', 'paused_now', 'unclear']
/** The account's condition now, checked to be one of the protocol's words (so comparing two never passes on two undefineds). */
function accountCondition(): string {
  const c = account.getAccount().condition
  assert.ok(ACCOUNT_CONDITIONS.includes(c), `the account's condition is one of the protocol's words: ${JSON.stringify(account.getAccount())}`)
  return c
}
const DAY = 24 * 60 * MINUTE

/** A folder inside the scratch folder for one test's sessions. */
function workFolder(name: string): string {
  const dir = join(world.scratch, 'projects', name)
  mkdirSync(dir, { recursive: true })
  return dir
}

/** A provider other than the person's own sign-in, with a key that says it's for tests. */
function otherProvider(name: string) {
  return store.saveProvider({ name, kind: 'openrouter', apiKey: 'test-only-fake-openrouter-key' })
}

/** A session's record, in the protocol's names (checked by its `ref`, so a missing `heldUp` never passes on old names). */
const session = (id: string): Record<string, any> => {
  const s = hub.getSession(id)
  assert.ok(s, `no session ${id}`)
  const v = view(s)
  assert.equal(v.ref, id, `the session's record is in the protocol's names: ${JSON.stringify(v)}`)
  return v
}
/** A provider as the server keeps it (the server's own names: `id`, `status`). */
const providerEntry = (id: string): Record<string, any> | undefined => store.listProviders().map(view).find((p) => p.id === id)
const heldUpCause = (id: string): unknown => view(hub.getSession(id))?.heldUp?.cause
const until = waiter({ ms: 5000, every: 50 })

describe('what stops a session, on the server\'s real path', () => {
  test('B1: another provider\'s out-of-credit is its own, not the person\'s account; a reply clears it', async () => {
    const provider = otherProvider('Test OpenRouter (credits)')
    try {
      const before = accountCondition()
      const id = randomUUID()
      const cwd = workFolder('b1')
      hub.upsertSession(id, { workFolder: cwd, startedIn: 'this_app', condition: 'busy', backendRef: provider.id })
      const from = told.length

      const now = Date.now()
      const reading = classifyApiError({ status: 402, text: 'API Error: 402 Insufficient credits', builtIn: false, at: now })
      hub.blockSession(id, reading, now)

      assert.equal(accountCondition(), before, 'the person\'s own account is untouched')
      assert.equal(providerEntry(provider.id)?.status?.state, 'no_credit', JSON.stringify(providerEntry(provider.id)))
      const toldNoCredit = () =>
        told
          .slice(from)
          .some((m) => m.topic === 'backends.changed' && Array.isArray(m.backends) && m.backends.some((p: any) => p?.ref === provider.id && p?.standing?.condition === 'credit_out'))
      await until('the apps to be sent the provider\'s credit_out standing', toldNoCredit, 2000)
      assert.equal(session(id).heldUp?.cause, 'backend', JSON.stringify(session(id).heldUp))

      hub.sessionHealthy(id, now + 1000, 'openai/gpt-5-mini')
      assert.equal(account.providerStatus(provider.id), null)
      assert.equal(providerEntry(provider.id)?.status ?? null, null)
      assert.equal(session(id).heldUp ?? null, null, 'the session isn\'t blocked after a reply')
    } finally {
      store.deleteProvider(provider.id)
    }
  })

  test('B2: a limit whose reset has passed doesn\'t block; one ahead does', () => {
    const id = randomUUID()
    const cwd = workFolder('b2')
    hub.upsertSession(id, { workFolder: cwd, startedIn: 'tty', condition: 'resting' })
    try {
      const now = Date.now()
      hub.setBlocked(id, { cause: 'cap_hit', content: limitText, refillTime: now - 1000, wakeTime: null }, now - MINUTE)
      assert.equal(session(id).heldUp ?? null, null, 'a past reset leaves it unblocked')

      const ahead = Date.now() + MINUTE
      hub.setBlocked(id, { cause: 'cap_hit', content: limitText, refillTime: ahead, wakeTime: null }, Date.now())
      assert.equal(session(id).heldUp?.cause, 'cap_hit')
      assert.equal(session(id).heldUp?.refillTime, ahead)
    } finally {
      // So the limit this began is over for the tests after it.
      hub.setBlocked(id, null)
      account.tickAccount(Date.now() + 2 * DAY)
    }
  })

  test('B3: Claude Code\'s StopFailure hook blocks the session on the limit; a helper\'s doesn\'t', async () => {
    try {
      const cwd = workFolder('b3')
      const words = 'I renamed the loader; next I will update the callers.'
      const id = randomUUID()
      hub.upsertSession(id, { workFolder: cwd, startedIn: 'tty', condition: 'busy', latestWords: words })

      const failure = { session_id: id, hook_event_name: 'StopFailure', cwd, error: 'rate_limit', error_details: '429', last_assistant_message: limitText }
      await handleHook(failure, {} as never, { on() {} } as never)

      const s = session(id)
      assert.equal(s.condition, 'resting')
      assert.equal(s.heldUp?.cause, 'cap_hit', JSON.stringify(s.heldUp))
      assert.equal(typeof s.heldUp?.refillTime, 'number')
      assert.ok(s.heldUp.refillTime > Date.now(), `refillTime ${s.heldUp.refillTime} is in the future`)
      assert.equal(s.latestWords, words, 'the error never becomes the session\'s last words')

      const helperId = randomUUID()
      hub.upsertSession(helperId, { workFolder: cwd, startedIn: 'tty', condition: 'busy', latestWords: words })
      await handleHook({ ...failure, session_id: helperId, agent_id: `helper-${randomUUID().slice(0, 8)}` }, {} as never, { on() {} } as never)
      assert.equal(session(helperId).heldUp ?? null, null, 'a helper\'s StopFailure doesn\'t block the session')
    } finally {
      account.tickAccount(Date.now() + 2 * DAY)
    }
  })

  test('B4: a session moved to another provider: the old sign-in\'s limit in its transcript doesn\'t block it', () => {
    const provider = otherProvider('Test OpenRouter (moved)')
    try {
      const id = randomUUID()
      const cwd = workFolder('b4')
      const now = Date.now()
      const iso = (t: number) => new Date(t).toISOString()

      const prompt = { ...lines.prompt, uuid: randomUUID(), timestamp: iso(now - 2 * MINUTE), sessionId: id, cwd }
      const limitUuid = randomUUID()
      const limit = {
        ...lines.limit,
        uuid: limitUuid,
        parentUuid: prompt.uuid,
        timestamp: iso(now - MINUTE),
        sessionId: id,
        cwd,
        apiErrorParams: { rate_limit_info: { ...lines.limit.apiErrorParams.rate_limit_info, resetsAt: Math.floor((now + 60 * MINUTE) / 1000) } },
      }
      const again = { ...lines.prompt, uuid: randomUUID(), parentUuid: limitUuid, timestamp: iso(now - 1000), sessionId: id, cwd, message: { role: 'user', content: 'Carry on, please' } }

      const path = hub.transcriptPathFor(cwd, id)
      mkdirSync(dirname(path), { recursive: true })
      writeFileSync(path, [prompt, limit, again].map((e) => JSON.stringify(e)).join('\n') + '\n')

      store.saveManaged({
        id,
        cwd,
        providerId: provider.id,
        model: null,
        permissionMode: 'default',
        createdAt: now - 5 * MINUTE,
        engine: 'term',
        providerAt: now - 30_000,
        providerFrom: 'anthropic',
      })
      const record = hub.upsertSession(id, { workFolder: cwd, startedIn: 'this_app', condition: 'resting', backendRef: provider.id })
      const read = hub.ensureParsed(record)

      assert.equal(account.providerStatus(provider.id), null, 'the new provider has no trouble')
      assert.equal(session(id).heldUp ?? null, null, 'the session isn\'t blocked')
      for (const [where, events] of [['ensureParsed', read.events], ['eventsFor', hub.eventsFor(id)]] as const) {
        const notice = events.map(view).find((e) => e.id === limitUuid)
        assert.ok(notice, `${where}: the limit's event is there: ${JSON.stringify(events)}`)
        assert.equal(notice.kind, 'notice', where)
        assert.equal(notice.blocker, 'limit', where)
      }
    } finally {
      store.deleteProvider(provider.id)
    }
  })

  test('B5: a provider deleted under its sessions', async () => {
    const provider = otherProvider('Test OpenRouter (deleted)')
    const before = accountCondition()
    const cwd = workFolder('b5')
    const now = Date.now()

    const terminalId = randomUUID()
    hub.upsertSession(terminalId, { workFolder: cwd, startedIn: 'tty', condition: 'busy', backendRef: provider.id })

    const sdkId = randomUUID()
    store.saveManaged({ id: sdkId, cwd, providerId: provider.id, model: null, permissionMode: 'default', createdAt: now - 10 * MINUTE, engine: 'sdk' })
    hub.upsertSession(sdkId, { workFolder: cwd, startedIn: 'this_app', condition: 'resting', backendRef: provider.id })

    const endedId = randomUUID()
    store.saveManaged({ id: endedId, cwd, providerId: provider.id, model: null, permissionMode: 'default', createdAt: now - 20 * MINUTE, engine: 'term' })
    hub.upsertSession(endedId, { workFolder: cwd, startedIn: 'this_app', condition: 'over', backendRef: provider.id })

    assert.equal(store.deleteProvider(provider.id), true)
    account.noteProviderRemoved(provider.id, Date.now())

    // Who is told.
    assert.equal(session(terminalId).heldUp ?? null, null, 'the terminal session isn\'t blocked')
    assert.equal(session(sdkId).heldUp?.cause, 'backend', JSON.stringify(session(sdkId).heldUp))
    assert.equal(session(sdkId).heldUp?.content, store.REMOVED_TEXT)
    assert.equal(session(endedId).heldUp?.cause, 'backend', JSON.stringify(session(endedId).heldUp))

    // A deleted provider's errors are still its own.
    assert.equal(store.isSubscription(provider.id), false)
    const t402 = Date.now()
    hub.blockSession(terminalId, classifyApiError({ error: 'billing_error', status: 402, text: 'API Error: 402 Insufficient credits.', builtIn: false, at: t402 }), t402)
    const t401 = Date.now()
    hub.blockSession(terminalId, classifyApiError({ error: 'authentication_failed', status: 401, text: 'API Error: 401 invalid x-api-key', builtIn: false, at: t401 }), t401)
    assert.equal(accountCondition(), before, 'the person\'s account is unchanged')
    assert.equal(account.providerStatus(provider.id), null, 'the deleted provider has no status')
    assert.equal(session(terminalId).heldUp?.cause, 'backend', JSON.stringify(session(terminalId).heldUp))

    // Looking again keeps the removed provider's block.
    hub.reviewBlocked()
    assert.equal(session(sdkId).heldUp?.cause, 'backend', 'still blocked after reviewBlocked')

    // No new session on it.
    let refused: unknown
    try {
      await runner.createSession({ cwd, providerId: provider.id, prompt: 'Start something on the deleted provider' })
    } catch (e) {
      refused = e
    }
    assert.ok(refused, 'createSession on a deleted provider is refused')
    assert.equal(view(refused).status, 404, String(refused))
    assert.equal(view(refused).code, 'no_provider', String(refused))

    // A prompt sent anyway is not sent, and says why.
    hub.upsertSession(sdkId, { heldUp: null })
    const words = 'Please summarise what changed today'
    await runner.sendPrompt(sdkId, words)
    await waiter({ ms: 5000, every: 50, detail: () => JSON.stringify(view(hub.getSession(sdkId))?.heldUp) })('the SDK session to be held up by the deleted provider', () => heldUpCause(sdkId) === 'backend')

    const events = hub.eventsFor(sdkId).map(view)
    assert.ok(events.length >= 2, JSON.stringify(events))
    const [prompt, notice] = events.slice(-2)
    assert.equal(prompt.kind, 'user', JSON.stringify(events.slice(-2)))
    assert.equal(prompt.text, words)
    assert.equal(notice.kind, 'notice', JSON.stringify(events.slice(-2)))
    assert.equal(notice.text, `Not sent. ${store.REMOVED_TEXT}`)
    assert.equal(session(sdkId).condition, 'resting')
    assert.equal(accountCondition(), before, 'the person\'s account is still unchanged')
  })
})
