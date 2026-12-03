import assert from 'node:assert/strict'
import { afterEach, mock, test } from 'node:test'
import { openBalances } from '../../src/providers/balance.ts'
import type { BalanceHost, BackendRecord, BackendStatus } from '../../src/providers/contract.ts'
import {
  assertClean, deferred, flush, guard, json, keyFor, logSink, namedError, backendUrl, secret, standInFetch, text,
  type Canned, type Recorded,
} from './helpers.ts'

guard()
afterEach(() => mock.timers.reset())

const BASE = 'https://openrouter.ai/api'
const KEY_URL = `${BASE}/v1/key`
const KEY = keyFor('sk-or-bal-AAA', KEY_URL)
const KEY2 = keyFor('sk-or-bal-BBB', KEY_URL)
const KEY3 = keyFor('sk-or-bal-CCC', 'https://or2.example.com/v1/key')
const LABEL = secret('balance key label xyz')

function orProvider(over: Partial<BackendRecord> = {}): BackendRecord {
  return { id: 'or', name: 'OpenRouter', kind: 'openrouter', baseUrl: BASE, apiKey: KEY, models: {}, builtIn: false, ...over }
}

function keyBody(remaining: number | null, usedToday = 0.31): unknown {
  return { data: { label: LABEL, limit: 10, limit_remaining: remaining, usage_daily: usedToday, free_model_daily_requests: { used: 13, limit: 50, remaining: 37 }, effective_budget: null } }
}

type Stand = {
  host: BalanceHost
  providers: Map<string, BackendRecord>
  statuses: Map<string, BackendStatus>
  sessions: { state: string; providerId: string }[]
  fetch: ReturnType<typeof standInFetch>
  lines: string[]
  cleared: string[]
  refused: { id: string; text: string; at: number }[]
  published: number[]
  setAnswer(a: (c: Recorded) => Canned | Promise<Canned>): void
}

function stand(list: BackendRecord[] = [orProvider()]): Stand {
  const providers = new Map(list.map(p => [p.id, p]))
  const statuses = new Map<string, BackendStatus>()
  const sessions: { state: string; providerId: string }[] = []
  const cleared: string[] = []
  const refused: { id: string; text: string; at: number }[] = []
  const published: number[] = []
  let answer: (c: Recorded) => Canned | Promise<Canned> = () => () => json(200, keyBody(4.2))
  const fetch = standInFetch(c => answer(c))
  const sink = logSink()
  const host: BalanceHost = {
    findProvider: id => providers.get(id) ?? null,
    listProviders: () => [...providers.values()].map(p => ({ id: p.id })),
    providerUrl: backendUrl,
    listSessions: () => sessions,
    providerStatus: id => statuses.get(id) ?? null,
    clearProviderStatus: id => { cleared.push(id); statuses.delete(id) },
    providerKeyRefused: (id, words, at) => {
      refused.push({ id, text: words, at })
      statuses.set(id, { state: 'bad_key', text: words, since: at, resetsAt: null, budget: false })
    },
    publishProviders: () => { published.push(Date.now()) },
    fetch,
    log: sink.log,
  }
  return { host, providers, statuses, sessions, fetch, lines: sink.lines, cleared, refused, published, setAnswer: a => { answer = a } }
}

function noCredit(since: number, budget: boolean): BackendStatus {
  return { state: 'no_credit', text: 'out', since, resetsAt: null, budget }
}

test('a read: {baseUrl}/v1/key with Bearer, accept, redirect error; kept and published', async () => {
  const s = stand()
  const { checkBalance, balanceOf } = openBalances(s.host)   // members off the object
  const before = Date.now()
  const r = await checkBalance('or', false, 1000)
  assert.equal(s.fetch.calls.length, 1)
  const c = s.fetch.calls[0]!
  assert.equal(c.url.href, KEY_URL)
  assert.equal(c.init.redirect, 'error')
  assert.deepEqual(c.headers, { accept: 'application/json', authorization: `Bearer ${KEY}` })
  assert.deepEqual({ ...r!, verifiedTime: 0 }, { leftOver: 4.2, spentToday: 0.31, freeRemaining: 37, freeCap: 50, verifiedTime: 0, trouble: null })
  assert.ok(r!.verifiedTime >= before)
  assert.deepEqual(balanceOf('or'), r)
  assert.equal(s.published.length, 1)
  assertClean(r)
  assertClean(balanceOf('or'))
  assert.equal(balanceOf('nobody'), null)
})

test('the gap: 10 s when asked, 60 s otherwise, from when the last read started', async () => {
  const s = stand()
  const b = openBalances(s.host)
  const first = await b.checkBalance('or', false, 100_000)
  assert.equal(s.fetch.calls.length, 1)
  assert.deepEqual(await b.checkBalance('or', true, 109_999), first)
  assert.deepEqual(await b.checkBalance('or', false, 159_999), first)
  assert.equal(s.fetch.calls.length, 1)
  await b.checkBalance('or', true, 110_000)
  assert.equal(s.fetch.calls.length, 2)
  await b.checkBalance('or', false, 169_999)
  assert.equal(s.fetch.calls.length, 2)
  await b.checkBalance('or', false, 170_000)
  assert.equal(s.fetch.calls.length, 3)
})

test('providers without a balance: null, nothing sent', async () => {
  const s = stand([
    orProvider({ id: 'custom', kind: 'custom', baseUrl: 'https://gw.example.com' }),
    orProvider({ id: 'nokey', apiKey: null }),
    orProvider({ id: 'nobase', baseUrl: null }),
    { id: 'anthropic', name: 'Claude', kind: 'anthropic', baseUrl: null, apiKey: null, models: {}, builtIn: true },
  ])
  const b = openBalances(s.host)
  for (const id of ['custom', 'nokey', 'nobase', 'anthropic', 'missing']) {
    assert.equal(await b.checkBalance(id, true), null)
    b.noteNoCredit(id, true)
    await b.providerSaved(id, true)
    assert.equal(b.balanceOf(id), null)
  }
  await flush()
  assert.equal(s.fetch.calls.length, 0)
  assert.equal(b.hasBalance(null), false)
  assert.equal(b.hasBalance(undefined), false)
  assert.equal(b.hasBalance(orProvider()), true)
  assert.equal(b.hasBalance(orProvider({ kind: 'custom' })), false)
  assert.equal(b.keyUrl(BASE)?.href, KEY_URL)
  assert.equal(b.keyUrl('https://u:p@openrouter.ai/api'), null)
})

test('two at once share one request', async () => {
  const s = stand()
  const gate = deferred<Canned>()
  s.setAnswer(() => gate.promise)
  const b = openBalances(s.host)
  const p1 = b.checkBalance('or', false, 1)
  const p2 = b.checkBalance('or', true, 2)
  assert.equal(p1, p2)
  gate.resolve(json(200, keyBody(1)))
  const [r1, r2] = await Promise.all([p1, p2])
  assert.equal(r1, r2)
  assert.equal(s.fetch.calls.length, 1)
})

test('401: key_refused, the refusal (a bad_key status) recorded with its words (name, or The provider)', async () => {
  for (const [name, words] of [['My Router', 'My Router refused the key'], ['', 'The provider refused the key'], ['  ', 'The provider refused the key']]) {
    const s = stand([orProvider({ name: name! })])
    s.setAnswer(() => () => json(401, { error: { message: LABEL } }))
    const b = openBalances(s.host)
    const before = Date.now()
    const r = await b.checkBalance('or', false, 5)
    assert.equal(r?.trouble, 'key_refused')
    assert.equal(r?.leftOver, null)
    assert.ok(r!.verifiedTime >= before)
    assert.equal(s.refused.length, 1)
    assert.equal(s.refused[0]!.id, 'or')
    assert.equal(s.refused[0]!.text, words)
    assert.ok(s.refused[0]!.at >= before && s.refused[0]!.at <= Date.now())
    assert.deepEqual(s.lines, [])
  }
})

test('failed reads keep the last numbers and their verifiedTime; each failure row', async () => {
  const s = stand()
  const b = openBalances(s.host)
  const good = await b.checkBalance('or', false, 0)
  const rows: [Canned | (() => Canned), string, string | null][] = [
    [() => json(500, { error: LABEL }), 'no_route', 'balance check: provider or answered 500'],
    [() => json(403, {}), 'no_route', 'balance check: provider or answered 403'],
    [() => json(302, {}), 'no_route', 'balance check: provider or answered 302'],
    [() => text(200), 'no_route', null],
    [() => json(200, { data: [] }), 'no_route', null],
    [namedError('TimeoutError'), 'no_route', 'balance check: provider or unreachable TimeoutError'],
    [namedError('TypeError'), 'no_route', 'balance check: provider or unreachable TypeError'],
    [() => json(401, {}), 'key_refused', null],
  ]
  let t = 0
  for (const [answer, trouble, line] of rows) {
    s.lines.length = 0
    s.setAnswer(() => answer as Canned)
    t += 60_000
    const r = await b.checkBalance('or', false, t)
    assert.deepEqual(r, { ...good!, trouble }, String(line))
    assert.deepEqual(s.lines, line ? [line] : [])
    assert.deepEqual(b.balanceOf('or'), r)
    assertClean(r)
  }
})

test('no keyUrl (a bad address): failed no_route, nothing sent', async () => {
  const s = stand([orProvider({ baseUrl: 'https://user:pw@openrouter.ai/api' }), orProvider({ id: 'ftp', baseUrl: 'ftp://openrouter.ai/api' })])
  const b = openBalances(s.host)
  const r = await b.checkBalance('or', false, 1)
  assert.equal(r?.trouble, 'no_route')
  assert.equal(r?.leftOver, null)
  assert.equal((await b.checkBalance('ftp', false, 1))?.trouble, 'no_route')
  assert.equal(s.fetch.calls.length, 0)
})

test('a provider deleted meanwhile: nothing kept, null', async () => {
  const s = stand()
  const gate = deferred<Canned>()
  s.setAnswer(() => gate.promise)
  const b = openBalances(s.host)
  const p = b.checkBalance('or', false, 1)
  s.providers.delete('or')
  gate.resolve(json(200, keyBody(3)))
  assert.equal(await p, null)
  assert.equal(b.balanceOf('or'), null)
  assert.equal(s.published.length, 0)
})

test('status: a bad key set before the read is cleared by a good read', async () => {
  const s = stand()
  s.statuses.set('or', { state: 'bad_key', text: 'x', since: 1000, resetsAt: null, budget: false })
  const b = openBalances(s.host)
  await b.checkBalance('or', false, 1000)
  assert.deepEqual(s.cleared, ['or'])
  assert.equal(s.published.length, 0)
})

test('status: a read that started before the status was set clears nothing', async () => {
  const s = stand()
  const gate = deferred<Canned>()
  s.setAnswer(() => gate.promise)
  const b = openBalances(s.host)
  const p = b.checkBalance('or', false, 1000)
  s.statuses.set('or', { state: 'bad_key', text: 'x', since: 1001, resetsAt: null, budget: false })
  gate.resolve(json(200, keyBody(5)))
  await p
  assert.deepEqual(s.cleared, [])
  // Same for budget credit.
  const s2 = stand()
  const gate2 = deferred<Canned>()
  s2.setAnswer(() => gate2.promise)
  const b2 = openBalances(s2.host)
  const p2 = b2.checkBalance('or', false, 1000)
  s2.statuses.set('or', noCredit(1500, true))
  gate2.resolve(json(200, keyBody(5)))
  await p2
  assert.deepEqual(s2.cleared, [])
})

test('status: budget credit back above $0.01 clears (logged); at $0.01 or below, or unknown, it does not', async () => {
  for (const [remaining, clears] of [[0.02, true], [5, true], [0.01, false], [0.005, false], [0, false], [null, false]] as [number | null, boolean][]) {
    const s = stand()
    s.statuses.set('or', noCredit(10, true))
    s.setAnswer(() => () => json(200, keyBody(remaining)))
    const b = openBalances(s.host)
    await b.checkBalance('or', false, 10)
    assert.deepEqual(s.cleared, clears ? ['or'] : [], String(remaining))
    assert.deepEqual(s.lines, clears ? ['provider or has credit again'] : [])
    assert.equal(s.published.length, clears ? 0 : 1)
  }
})

test('status: the account’s own credit (no budget) is never cleared; a failed read clears nothing', async () => {
  const s = stand()
  s.statuses.set('or', noCredit(0, false))
  const b = openBalances(s.host)
  await b.checkBalance('or', false, 10)
  assert.deepEqual(s.cleared, [])
  const s2 = stand()
  s2.statuses.set('or', { state: 'bad_key', text: 'x', since: 0, resetsAt: null, budget: false })
  s2.setAnswer(() => () => json(500, {}))
  await openBalances(s2.host).checkBalance('or', false, 10)
  assert.deepEqual(s2.cleared, [])
})

test('publishProviders only when the reading changed (verifiedTime aside)', async () => {
  const s = stand()
  const b = openBalances(s.host)
  await b.checkBalance('or', false, 0)
  assert.equal(s.published.length, 1)
  await b.checkBalance('or', false, 60_000)
  assert.equal(s.published.length, 1)
  s.setAnswer(() => () => json(200, keyBody(4.1)))
  await b.checkBalance('or', false, 120_000)
  assert.equal(s.published.length, 2)
  s.setAnswer(() => () => json(500, {}))
  await b.checkBalance('or', false, 180_000)     // trouble now: changed
  assert.equal(s.published.length, 3)
  await b.checkBalance('or', false, 240_000)     // same trouble: unchanged
  assert.equal(s.published.length, 3)
})

test('noteNoCredit: reads now, the gap ignored; without budget no watch', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'setInterval', 'Date'], now: 1_000_000 })
  const s = stand()
  const b = openBalances(s.host)
  await b.checkBalance('or', false, Date.now())
  assert.equal(s.fetch.calls.length, 1)
  s.statuses.set('or', noCredit(Date.now(), false))
  b.noteNoCredit('or')
  await flush()
  assert.equal(s.fetch.calls.length, 2)
  for (let i = 0; i < 40; i++) { mock.timers.tick(60_000); await flush() }
  assert.equal(s.fetch.calls.length, 2)
})

async function minutes(n: number): Promise<void> {
  for (let i = 0; i < n; i++) { mock.timers.tick(60_000); await flush(4) }
}

test('noteNoCredit with budget: a watch every 2 minutes for half an hour, then every 15, ended by the status', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'setInterval', 'Date'], now: 0 })
  const s = stand()
  s.setAnswer(() => () => json(200, keyBody(0.001)))
  const b = openBalances(s.host)
  s.statuses.set('or', noCredit(0, true))
  b.noteNoCredit('or', true)
  b.noteNoCredit('or', true)   // one watch per provider; this joins the read under way
  await flush()
  assert.equal(s.fetch.calls.length, 1)
  const times = () => s.fetch.calls.map(() => 0)
  const at: number[] = [0]
  let seen = 1
  for (let m = 1; m <= 75; m++) {
    await minutes(1)
    while (seen < s.fetch.calls.length) { at.push(m); seen++ }
  }
  void times
  assert.deepEqual(at, [0, 2, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 28, 30, 45, 60, 75])
  // Credit back: the next read clears the status and the watch ends.
  s.setAnswer(() => () => json(200, keyBody(3)))
  await minutes(15)
  assert.equal(s.fetch.calls.length, 20)
  assert.deepEqual(s.cleared, ['or'])
  await minutes(60)
  assert.equal(s.fetch.calls.length, 20)
})

test('the watch ends after a day, or when the provider is gone, or the status changes', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'setInterval', 'Date'], now: 0 })
  const s = stand()
  s.setAnswer(() => () => json(200, keyBody(0)))
  const b = openBalances(s.host)
  s.statuses.set('or', noCredit(0, true))
  b.noteNoCredit('or', true)
  await flush()
  await minutes(24 * 60 + 60)
  // 0..30 by 2 (16 reads), then 45..1425 by 15 (93 reads); none at or after 24 h.
  assert.equal(s.fetch.calls.length, 16 + 93)

  // A new watch can start once the last ended.
  b.noteNoCredit('or', true)
  await flush()
  assert.equal(s.fetch.calls.length, 110)
  await minutes(2)
  assert.equal(s.fetch.calls.length, 111)
  s.providers.delete('or')
  await minutes(30)
  assert.equal(s.fetch.calls.length, 111)

  // The status changed to something else.
  const s2 = stand()
  s2.setAnswer(() => () => json(200, keyBody(0)))
  const b2 = openBalances(s2.host)
  s2.statuses.set('or', noCredit(Date.now(), true))
  b2.noteNoCredit('or', true)
  await flush()
  await minutes(2)
  assert.equal(s2.fetch.calls.length, 2)
  s2.statuses.set('or', { state: 'limited', text: 'x', since: Date.now(), resetsAt: null, budget: false })
  await minutes(30)
  assert.equal(s2.fetch.calls.length, 2)
})

test('providerSaved: a new key is read at once and waited for; a gone provider is forgotten', async () => {
  const s = stand()
  const b = openBalances(s.host)
  await b.checkBalance('or', false, Date.now())
  assert.equal(s.fetch.calls.length, 1)
  s.providers.set('or', orProvider({ apiKey: KEY2 }))
  const gate = deferred<Canned>()
  s.setAnswer(() => gate.promise)
  let done = false
  const saved = b.providerSaved('or', true).then(() => { done = true })
  await flush()
  assert.equal(s.fetch.calls.length, 2)
  assert.equal(s.fetch.calls[1]!.headers.authorization, `Bearer ${KEY2}`)
  assert.equal(done, false)
  gate.resolve(json(200, keyBody(1.5)))
  await saved
  assert.equal(b.balanceOf('or')?.leftOver, 1.5)

  // Saved without a new key: nothing sent.
  await b.providerSaved('or', false)
  assert.equal(s.fetch.calls.length, 2)

  // Gone: its reading and its last-read time forgotten.
  s.providers.delete('or')
  await b.providerSaved('or', false)
  assert.equal(b.balanceOf('or'), null)
  s.providers.set('or', orProvider({ apiKey: KEY2 }))
  s.setAnswer(() => () => json(200, keyBody(2)))
  await b.checkBalance('or', false, Date.now())   // would be within the gap had it been kept
  assert.equal(s.fetch.calls.length, 3)
})

test('providerSaved: a new key while an old read is under way gets its own read, not the old numbers', async () => {
  const s = stand()
  const old = deferred<Canned>()
  s.setAnswer(() => old.promise)
  const b = openBalances(s.host)
  const p = b.checkBalance('or', false, Date.now())
  s.providers.set('or', orProvider({ apiKey: KEY2 }))
  const saved = b.providerSaved('or', true)
  s.setAnswer(() => () => json(500, {}))
  old.resolve(json(200, keyBody(9)))
  await p
  await saved
  assert.equal(s.fetch.calls.length, 2)
  assert.equal(s.fetch.calls[1]!.headers.authorization, `Bearer ${KEY2}`)
  assert.deepEqual({ ...b.balanceOf('or')!, verifiedTime: 0 }, { leftOver: null, spentToday: null, freeRemaining: null, freeCap: null, verifiedTime: 0, trouble: 'no_route' })
})

test('the sweep: every 60 s, only working sessions’ providers with a balance, only readings 5 minutes old', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'setInterval', 'Date'], now: 10_000_000 })
  const s = stand([
    orProvider(),
    orProvider({ id: 'idle' }),
    orProvider({ id: 'or3', baseUrl: 'https://or2.example.com', apiKey: KEY3 }),
    orProvider({ id: 'custom', kind: 'custom' }),
  ])
  s.sessions.push({ state: 'working', providerId: 'or' }, { state: 'idle', providerId: 'idle' },
    { state: 'working', providerId: 'custom' }, { state: 'working', providerId: 'or' })
  const b = openBalances(s.host)
  // Keep the start reads out of the way: read every provider first, then start.
  b.start()
  b.start()   // once only
  await minutes(1)   // the start reads ran at 5 s
  const startReads = s.fetch.calls.length
  assert.equal(startReads, 3)
  s.fetch.calls.length = 0
  await minutes(3)   // readings are 1..4 minutes old: nothing
  assert.equal(s.fetch.calls.length, 0)
  await minutes(1)   // 5 minutes after the start reads (verifiedTime at 5 s): sweep at 5:00 sees 4:55 old, 6:00 sees 5:55
  await minutes(1)
  assert.deepEqual(s.fetch.calls.map(c => c.headers.authorization), [`Bearer ${KEY}`])
  s.sessions.push({ state: 'working', providerId: 'or3' })
  await minutes(1)
  assert.deepEqual(s.fetch.calls.map(c => c.url.href), [KEY_URL, 'https://or2.example.com/v1/key'])
  await minutes(3)   // +10:00: the 6:00 reading is 4 minutes old
  assert.equal(s.fetch.calls.length, 2)
  await minutes(1)   // +11:00: 5 minutes old, read again
  assert.equal(s.fetch.calls.length, 3)
})

test('the sweep reads a working provider with no reading at once', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'setInterval', 'Date'], now: 0 })
  const s = stand([orProvider()])
  const b = openBalances(s.host)
  b.start()
  s.providers.delete('or')   // the start read finds nothing
  await minutes(1)
  assert.equal(s.fetch.calls.length, 0)
  s.providers.set('or', orProvider())
  s.sessions.push({ state: 'working', providerId: 'or' })
  await minutes(1)
  assert.equal(s.fetch.calls.length, 1)
})

test('at start, 5 s later: each provider with a balance read once; no_credit ones get noteNoCredit with their budget', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'setInterval', 'Date'], now: 0 })
  const s = stand([
    orProvider(),
    orProvider({ id: 'broke', apiKey: KEY2 }),
    orProvider({ id: 'acct', apiKey: KEY2 }),
    orProvider({ id: 'custom', kind: 'custom' }),
  ])
  s.statuses.set('broke', noCredit(0, true))
  s.statuses.set('acct', noCredit(0, false))
  s.setAnswer(() => () => json(200, keyBody(0)))
  openBalances(s.host).start()
  mock.timers.tick(4_999)
  await flush()
  assert.equal(s.fetch.calls.length, 0)
  mock.timers.tick(1)
  await flush()
  assert.equal(s.fetch.calls.length, 3)
  // Only 'broke' has a watch: at 2 minutes only it is read again.
  await minutes(2)
  assert.equal(s.fetch.calls.length, 4)
})

test('timers never keep the process alive', async () => {
  const s = stand()
  s.setAnswer(() => () => json(200, keyBody(0)))   // still out: the watch plans its next read
  const b = openBalances(s.host)
  const realSetInterval = globalThis.setInterval
  const realSetTimeout = globalThis.setTimeout
  const made: { hasRef(): boolean; t: ReturnType<typeof setTimeout> }[] = []
  globalThis.setInterval = ((fn: () => void, ms: number) => { const t = realSetInterval(fn, ms); made.push({ hasRef: () => t.hasRef(), t }); return t }) as typeof setInterval
  globalThis.setTimeout = ((fn: () => void, ms: number) => { const t = realSetTimeout(fn, ms); made.push({ hasRef: () => t.hasRef(), t }); return t }) as typeof setTimeout
  try {
    b.start()
    s.statuses.set('or', noCredit(0, true))
    b.noteNoCredit('or', true)
    await flush()
  } finally {
    globalThis.setInterval = realSetInterval
    globalThis.setTimeout = realSetTimeout
  }
  assert.ok(made.length >= 3)
  for (const m of made) {
    assert.equal(m.hasRef(), false)
    clearTimeout(m.t)
    clearInterval(m.t)
  }
})
