// Change 1: the names clients see. Every shape a phone gets has exactly the new keys, in the wire order,
// and every word it carries is a new one; the server's own lists (claudeModelsNow, claudeChoicesNow) keep today's names.
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { afterEach, mock, test } from 'node:test'
import { openBalances } from '../../src/providers/balance.ts'
import { openProviderCheck } from '../../src/providers/check.ts'
import type { BalanceHost, CheckInput, LlmList, LlmChoice, ModelsHost, BackendBalance, BackendTrial, BackendRecord } from '../../src/providers/contract.ts'
import { readKeyInfo } from '../../src/providers/keys.ts'
import { CLAUDE_BUILTIN, joinLists, openModels, catalogueChoices, settingsLlms } from '../../src/providers/models.ts'
import { assertClean, guard, json, keyFor, logSink, namedError, backendUrl, secret, standInFetch, type Canned } from './helpers.ts'

guard()
afterEach(() => mock.timers.reset())

const CHECK_KEYS = ['condition', 'content', 'llms', 'credit', 'verifiedTime']
const BALANCE_KEYS = ['leftOver', 'spentToday', 'freeRemaining', 'freeCap', 'verifiedTime', 'trouble']
const LIST_KEYS = ['backendRef', 'comesFrom', 'llms', 'verifiedTime', 'trouble']
const SUB_LIST_KEYS = [...LIST_KEYS, 'setDefault']
const ROW_KEYS = ['setTo', 'llm', 'about', 'windowTokens', 'cost', 'earlierVersions', 'seat', 'handle']
const COST_KEYS = ['promptRate', 'replyRate']
const SET_DEFAULT_KEYS = ['setTo', 'llm', 'handle']

/** Every key name a phone used to see and no longer may (`setDefault` stays). */
const OLD_KEYS = ['state', 'text', 'models', 'balance', 'checkedAt', 'remaining', 'usedToday', 'freeLeft', 'freeLimit', 'error',
  'providerId', 'source', 'value', 'model', 'description', 'context', 'price', 'older', 'slot', 'name']

const BASE = 'https://openrouter.ai/api'
const OR_KEY = keyFor('sk-or-wire-WWW', `${BASE}/v1/key`)
const GW_BASE = 'https://gw.example.com/wire'
const GW_KEY = keyFor('sk-gw-wire-VVV', `${GW_BASE}/v1/models`)
const LABEL = secret('wire label ZZZ')

const keyBody = { data: { label: LABEL, limit: 10, limit_remaining: 4.2, usage_daily: 0.31, free_model_daily_requests: { used: 13, limit: 50, remaining: 37 } } }

/** Every key of every object in `v`, at any depth. */
function allKeys(v: unknown, out = new Set<string>()): Set<string> {
  if (Array.isArray(v)) for (const x of v) allKeys(x, out)
  else if (typeof v === 'object' && v !== null) for (const [k, x] of Object.entries(v)) { out.add(k); allKeys(x, out) }
  return out
}

function noOldKeys(v: unknown, what: string): void {
  const keys = allKeys(v)
  for (const k of OLD_KEYS) assert.ok(!keys.has(k), `${what} still has ${k}`)
}

function assertCheck(r: BackendTrial, what: string): void {
  assert.deepEqual(Object.keys(r), CHECK_KEYS, what)
  if (r.credit !== null) assertBalance(r.credit, `${what} credit`)
  noOldKeys(r, what)
}

function assertBalance(b: BackendBalance, what: string): void {
  assert.deepEqual(Object.keys(b), BALANCE_KEYS, what)
  noOldKeys(b, what)
}

function assertRow(o: LlmChoice, what: string): void {
  assert.deepEqual(Object.keys(o), ROW_KEYS, what)
  if (o.cost !== null) assert.deepEqual(Object.keys(o.cost), COST_KEYS, `${what} cost`)
}

function assertList(l: LlmList, sub: boolean, what: string): void {
  assert.deepEqual(Object.keys(l), sub ? SUB_LIST_KEYS : LIST_KEYS, what)
  for (const o of l.llms) assertRow(o, `${what} row ${o.handle}`)
  if (l.setDefault) assert.deepEqual(Object.keys(l.setDefault), SET_DEFAULT_KEYS, `${what} setDefault`)
  noOldKeys(l, what)
}

// ---- The key check ----

test('a check: exactly condition, content, llms, credit, verifiedTime, on every path', async () => {
  const cases: [string, Canned, CheckInput][] = [
    ['fine with models', json(200, { data: [{ id: 'a' }] }), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['fine with credit', json(200, keyBody), { kind: 'openrouter', baseUrl: BASE, apiKey: OR_KEY }],
    ['refused before asking', json(200, {}), { kind: 'openrouter', baseUrl: BASE, apiKey: null }],
    ['bad address', json(200, {}), { kind: 'custom', baseUrl: 'ftp://x', apiKey: GW_KEY }],
    ['an answer row', json(429, {}), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['thrown', namedError('TimeoutError'), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
  ]
  for (const [what, answer, input] of cases) {
    const { checkProvider } = openProviderCheck({ fetch: standInFetch(() => answer), log: logSink().log })
    const r = await checkProvider(input, 7)
    assertCheck(r, what)
    assert.equal(r.verifiedTime, 7)
    assertClean(r)
  }
  // The never-throws fallback, built on its own.
  const { checkProvider } = openProviderCheck({ fetch: standInFetch(() => json(200, {})), log: () => {} })
  const odd = { get kind(): never { throw new Error('odd input') }, baseUrl: GW_BASE, apiKey: null } as unknown as CheckInput
  const r = await checkProvider(odd, 8)
  assert.deepEqual(r, { condition: 'no_route', content: 'Nothing answers at this address.', llms: null, credit: null, verifiedTime: 8 })
  assertCheck(r, 'fallback')
})

test('a check: each condition word in its case', async () => {
  const rows: [string, Canned, CheckInput][] = [
    ['fine', json(200, { data: [] }), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['key_refused', json(401, {}), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['key_refused', json(403, {}), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['key_refused', json(200, keyBody), { kind: 'openrouter', baseUrl: BASE, apiKey: '  ' }],
    ['credit_out', json(402, {}), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['capped', json(429, {}), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['nothing_there', json(404, {}), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['nothing_there', json(405, {}), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['nothing_there', json(200, { data: [] }), { kind: 'openrouter', baseUrl: BASE, apiKey: OR_KEY }],
    ['no_route', json(500, {}), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['no_route', namedError('TypeError'), { kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }],
    ['no_route', json(200, {}), { kind: 'custom', baseUrl: 'not a url', apiKey: GW_KEY }],
  ]
  for (const [want, answer, input] of rows) {
    const { checkProvider } = openProviderCheck({ fetch: standInFetch(() => answer), log: logSink().log })
    assert.equal((await checkProvider(input, 1)).condition, want, `${want} ${input.kind}`)
  }
})

// ---- Balances ----

function balanceStand(answer: () => Canned) {
  const or: BackendRecord = { id: 'or', name: 'OpenRouter', kind: 'openrouter', baseUrl: BASE, apiKey: OR_KEY, models: {}, builtIn: false }
  let current = answer
  const host: BalanceHost = {
    findProvider: id => (id === 'or' ? or : null), listProviders: () => [or], providerUrl: backendUrl, listSessions: () => [], providerStatus: () => null,
    clearProviderStatus: () => {}, providerKeyRefused: () => {}, publishProviders: () => {}, log: logSink().log,
    fetch: standInFetch(() => current()),
  }
  return { b: openBalances(host), set: (a: () => Canned) => { current = a } }
}

test('a balance: exactly leftOver, spentToday, freeRemaining, freeCap, verifiedTime, trouble, from every path', async () => {
  assertBalance(readKeyInfo(keyBody, 3)!, 'parseKey')
  const s = balanceStand(() => json(200, keyBody))
  const good = await s.b.checkBalance('or', false, 0)
  assertBalance(good!, 'a good read')
  assertBalance(s.b.balanceOf('or')!, 'balanceOf')
  s.set(() => json(500, {}))
  const kept = await s.b.checkBalance('or', false, 60_000)
  assertBalance(kept!, 'a failure keeping the last numbers')
  assert.deepEqual(kept, { ...good!, trouble: 'no_route' })
  const none = balanceStand(() => namedError('TimeoutError'))
  assertBalance((await none.b.checkBalance('or', false, 0))!, 'a failure with nothing before')
})

test('a balance: each trouble word in its case', async () => {
  const rows: [BackendBalance['trouble'], () => Canned][] = [
    [null, () => json(200, keyBody)],
    ['key_refused', () => json(401, {})],
    ['no_route', () => json(403, {})],
    ['no_route', () => json(500, {})],
    ['no_route', () => json(200, { data: [] })],
    ['no_route', () => namedError('TimeoutError')],
  ]
  for (const [want, answer] of rows) {
    const s = balanceStand(answer)
    assert.equal((await s.b.checkBalance('or', false, 0))?.trouble, want, String(want))
  }
})

// ---- Model lists ----

const SUB: BackendRecord = { id: 'anthropic', name: 'Claude', kind: 'anthropic', baseUrl: null, apiKey: null, models: {}, builtIn: true }
const OR: BackendRecord = { id: 'or', name: 'OpenRouter', kind: 'openrouter', baseUrl: BASE, apiKey: OR_KEY, models: { default: 'openai/gpt-5', haiku: 'x/small' }, builtIn: false }
const GW: BackendRecord = { id: 'gw', name: 'Gate', kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY, models: { opus: 'local/big' }, builtIn: false }
const GPT5 = { id: 'openai/gpt-5', name: 'OpenAI: GPT-5', context_length: 400000, pricing: { prompt: '0.00000125', completion: '0.00001' }, supported_parameters: ['tools'] }
const CC = [
  { value: 'default', resolvedModel: 'claude-opus-5-5', displayName: 'Default', description: 'Opus 5.5 · Best for everyday tasks' },
  { value: 'sonnet', resolvedModel: 'claude-sonnet-5-5', displayName: 'Sonnet' },
  { value: 'claude-opus-4-6', resolvedModel: 'claude-opus-4-6', displayName: 'Opus 4.6' },
]

function modelsStand(providers: BackendRecord[], catalogue: () => Canned = () => json(200, { data: [GPT5] })) {
  let ask: () => Promise<unknown> = () => Promise.reject(new Error('no Claude Code here'))
  let saved: unknown = 'sonnet'
  const host: ModelsHost = {
    listProviders: () => providers, providerUrl: backendUrl,
    modelInfo: m => (m === 'claude-opus-5-5' ? { name: 'Opus 5.5', window: 1_000_000 } : m === 'claude-opus-4-6' ? { name: 'Opus 4.6', window: 200_000 } : null),
    askClaude: () => ask(), savedClaudeModel: () => saved, fetch: standInFetch(() => catalogue()), log: logSink().log,
  }
  return { m: openModels(host), setAsk: (f: () => Promise<unknown>) => { ask = f }, setSaved: (v: unknown) => { saved = v } }
}

test('a row: exactly setTo, llm, about, windowTokens, cost, earlierVersions, seat, handle, from every maker', () => {
  const s = modelsStand([SUB])
  const makers: [string, readonly LlmChoice[]][] = [
    ['CLAUDE_BUILTIN', CLAUDE_BUILTIN],
    ['fromClaude', s.m.fromClaude(CC)],
    ['parseCatalogue', catalogueChoices({ data: [GPT5, { id: 'v/plain' }] })],
    ['settingsModels', settingsLlms(OR, catalogueChoices({ data: [GPT5] }))],
    ['settingsModels with none', settingsLlms({ id: 'x', kind: 'custom', baseUrl: null, models: {} })],
    ['mergeLists', joinLists(settingsLlms(OR), catalogueChoices({ data: [GPT5] }))],
  ]
  for (const [what, rows] of makers) {
    assert.ok(rows.length > 0, what)
    for (const o of rows) assertRow(o, `${what} ${o.handle}`)
  }
  // Every slot word stays.
  const seats = settingsLlms({ id: 'x', kind: 'custom', baseUrl: null, models: { default: 'a', opus: 'b', sonnet: 'c', haiku: 'd' } }).map(o => o.seat)
  assert.deepEqual(seats, ['default', 'opus', 'sonnet', 'haiku'])
  // A row as a phone gets it, whole.
  assert.deepEqual(catalogueChoices({ data: [GPT5] })[0], {
    setTo: 'openai/gpt-5', llm: 'openai/gpt-5', about: null, windowTokens: 400000, cost: { promptRate: 1.25, replyRate: 10 },
    earlierVersions: false, seat: null, handle: 'GPT-5',
  })
})

test('a model list: exactly backendRef, comesFrom, llms, verifiedTime, trouble (setDefault on the subscription only), and each source and trouble word', async () => {
  // stock + no_route: Claude Code doesn't answer.
  const a = modelsStand([SUB])
  const [stock] = await a.m.listModels()
  assertList(stock!, true, 'stock')
  assert.deepEqual([stock!.comesFrom, stock!.trouble], ['stock', 'no_route'])
  assert.deepEqual(stock!.setDefault, { setTo: 'sonnet', llm: 'claude-sonnet-5-5', handle: 'Sonnet 5.5' })

  // claude + null.
  const b = modelsStand([SUB, OR, GW])
  b.m.noteClaudeModels(CC, 99)
  const lists = await b.m.listModels()
  assert.deepEqual(lists.map(l => [l.backendRef, l.comesFrom, l.trouble]), [
    ['anthropic', 'claude', null], ['or', 'openrouter', null], ['gw', 'config_file', null],
  ])
  assertList(lists[0]!, true, 'claude')
  assertList(lists[1]!, false, 'openrouter')
  assertList(lists[2]!, false, 'config_file')
  assert.equal(lists[0]!.verifiedTime, 99)
  assertClean(lists)

  // The subscription's own default, from the list and from modelInfo.
  b.setSaved('claude-opus-4-6')
  assert.deepEqual(b.m.claudeSetDefault(CLAUDE_BUILTIN), { setTo: 'claude-opus-4-6', llm: 'claude-opus-4-6', handle: 'Opus 4.6' })
  assert.deepEqual(Object.keys(b.m.claudeSetDefault(CLAUDE_BUILTIN)!), SET_DEFAULT_KEYS)
  assert.deepEqual(Object.keys(b.m.claudeSetDefault(lists[0]!.llms)!), SET_DEFAULT_KEYS)

  // openrouter + no_route: the catalogue fails.
  const c = modelsStand([OR], () => json(503, {}))
  const [failed] = await c.m.listModels()
  assertList(failed!, false, 'openrouter failed')
  assert.deepEqual([failed!.comesFrom, failed!.trouble], ['openrouter', 'no_route'])

  // config_file + no_route: no usable address.
  const d = modelsStand([{ ...OR, baseUrl: 'ftp://x' }])
  const [noAddress] = await d.m.listModels()
  assertList(noAddress!, false, 'config_file without an address')
  assert.deepEqual([noAddress!.comesFrom, noAddress!.trouble], ['config_file', 'no_route'])

  // The fallback after an unexpected throw.
  const odd = { ...OR, get baseUrl(): never { throw new Error('odd record') } } as unknown as BackendRecord
  const e = modelsStand([odd])
  const [fallback] = await e.m.listModels()
  assertList(fallback!, false, 'fallback')
  assert.deepEqual([fallback!.comesFrom, fallback!.trouble], ['config_file', 'no_route'])
})

test('claudeModelsNow and claudeChoicesNow keep today\'s names: { model, name } and { value, name }', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 1_000 })
  const s = modelsStand([SUB])
  s.setAsk(() => new Promise(() => {}))
  for (const phase of ['built-in', 'Claude Code']) {
    const models = s.m.claudeModelsNow()
    const choices = s.m.claudeChoicesNow()
    assert.ok(models.length > 0 && choices.length > 0, phase)
    for (const x of models) assert.deepEqual(Object.keys(x), ['model', 'name'], phase)
    for (const x of choices) assert.deepEqual(Object.keys(x), ['value', 'name'], phase)
    s.m.noteClaudeModels(CC)
  }
  assert.deepEqual(s.m.claudeModelsNow(), [
    { model: 'claude-sonnet-5-5', name: 'Sonnet' }, { model: 'claude-opus-4-6', name: 'Opus 4.6' }, { model: 'claude-opus-5-5', name: 'Default' },
  ])
  assert.deepEqual(s.m.claudeChoicesNow(), [{ value: 'sonnet', name: 'Sonnet' }, { value: 'claude-opus-4-6', name: 'Opus 4.6' }])
})

// ---- The fixtures, key order included ----

test('the fixtures match byte for byte once serialised, so the key order is the wire order too', async () => {
  const dir = new URL('../../../protocol/fixtures/', import.meta.url)
  const read = async (f: string) => JSON.parse(await readFile(new URL(f, dir), 'utf8'))

  const check = (await read('rest-provider-check.json')).trial
  const { checkProvider } = openProviderCheck({ fetch: standInFetch(() => json(200, { data: [{ id: 'gateway-large' }, { id: 'gateway-small' }] })), log: () => {} })
  const r = await checkProvider({ kind: 'custom', baseUrl: GW_BASE, apiKey: GW_KEY }, check.verifiedTime)
  assert.equal(JSON.stringify(r), JSON.stringify(check))

  const credit = (await read('rest-provider-balance.json')).backend.credit
  const s = balanceStand(() => json(200, keyBody))
  const got = await s.b.checkBalance('or')
  assert.equal(JSON.stringify({ ...got, verifiedTime: credit.verifiedTime }), JSON.stringify(credit))

  const fixture = await read('rest-models.json')
  const host: ModelsHost = {
    listProviders: () => [SUB], providerUrl: backendUrl, askClaude: async () => {}, savedClaudeModel: () => 'sonnet', fetch: standInFetch(() => json(200, {})), log: () => {},
    modelInfo: m => (m === 'claude-opus-5-5' || m === 'claude-sonnet-5-5' || m === 'claude-sonnet-5-5[1m]' ? { name: 'x', window: 1_000_000 } : null),
  }
  const m = openModels(host)
  m.noteClaudeModels([
    { value: 'default', resolvedModel: 'claude-opus-5-5', displayName: 'Default', description: 'Opus 5.5 · Best for everyday tasks' },
    { value: 'sonnet', resolvedModel: 'claude-sonnet-5-5', displayName: 'Sonnet' },
    { value: 'sonnet[1m]', resolvedModel: 'claude-sonnet-5-5[1m]', displayName: 'Sonnet (1M context)' },
  ], 1800000000000)
  assert.equal(JSON.stringify({ backends: await m.listModels() }), JSON.stringify(fixture))
})

// ---- Change 2: a row's cost is { promptRate, replyRate }; a list from the saved models comes from config_file ----

test('change 2: a priced row from the catalogue has cost with exactly promptRate, replyRate, in that order, and the same numbers', async () => {
  const PRICED = { id: 'v/priced', name: 'V: Priced', pricing: { prompt: 0.000003, completion: '0.000015' }, supported_parameters: ['tools'] }
  const FREE = { id: 'v/free', pricing: { prompt: '0', completion: '0' } }
  const rows = catalogueChoices({ data: [GPT5, PRICED, FREE] })
  const cost = (id: string) => rows.find(o => o.llm === id)!.cost
  for (const id of ['openai/gpt-5', 'v/priced', 'v/free']) assert.deepEqual(Object.keys(cost(id)!), ['promptRate', 'replyRate'], id)
  assert.deepEqual(cost('openai/gpt-5'), { promptRate: 1.25, replyRate: 10 })
  assert.deepEqual(cost('v/priced'), { promptRate: 3, replyRate: 15 })
  assert.deepEqual(cost('v/free'), { promptRate: 0, replyRate: 0 })

  // A saved model priced from the catalogue gets its own cost object, same keys and numbers.
  const own = settingsLlms(OR, rows)
  assert.deepEqual(Object.keys(own[0]!.cost!), ['promptRate', 'replyRate'])
  assert.deepEqual(own[0]!.cost, { promptRate: 1.25, replyRate: 10 })
  assert.notEqual(own[0]!.cost, cost('openai/gpt-5'))

  // And as listModels gives it: copies, each with its own cost object.
  const s = modelsStand([OR])
  const [list] = await s.m.listModels()
  const priced = list!.llms.filter(o => o.cost !== null)
  assert.ok(priced.length > 0)
  for (const o of priced) {
    assert.deepEqual(Object.keys(o.cost!), ['promptRate', 'replyRate'], o.handle)
    assert.deepEqual(o.cost, { promptRate: 1.25, replyRate: 10 }, o.handle)
  }
  priced[0]!.cost!.promptRate = 99
  const [again] = await s.m.listModels()
  assert.deepEqual(again!.llms.find(o => o.cost !== null)!.cost, { promptRate: 1.25, replyRate: 10 })
})

test('change 2: the list made from a provider\'s saved models comes from config_file, with and without a reachable address', async () => {
  const s = modelsStand([GW, { ...GW, id: 'gw-none', baseUrl: null }, { ...OR, id: 'or-bad', baseUrl: 'ftp://x' }, { ...OR, id: 'or-none', baseUrl: null }])
  const lists = await s.m.listModels()
  assert.deepEqual(lists.map(l => [l.backendRef, l.comesFrom, l.trouble]), [
    ['gw', 'config_file', null], ['gw-none', 'config_file', null], ['or-bad', 'config_file', 'no_route'], ['or-none', 'config_file', 'no_route'],
  ])
  for (const l of lists) assertList(l, false, l.backendRef)
  assert.deepEqual(lists[0]!.llms.map(o => [o.seat, o.llm]), [['default', null], ['opus', 'local/big']])

  // The unexpected-throw fallback too.
  const odd = { ...OR, get baseUrl(): never { throw new Error('odd record') } } as unknown as BackendRecord
  const [fallback] = await modelsStand([odd]).m.listModels()
  assert.deepEqual([fallback!.comesFrom, fallback!.trouble], ['config_file', 'no_route'])
})

test('change 2: no row or list holds input or output as cost keys, or settings as its source', async () => {
  const noOld = (l: LlmList, what: string) => {
    assert.notEqual(l.comesFrom as string, 'settings', what)
    for (const o of l.llms) {
      if (o.cost === null) continue
      assert.ok(!('input' in o.cost) && !('output' in o.cost), `${what} ${o.handle}`)
    }
  }
  const rowsOnly = (rows: readonly LlmChoice[], what: string) => noOld({ backendRef: what, comesFrom: 'stock', llms: [...rows], verifiedTime: null, trouble: null }, what)

  const catalogue = catalogueChoices({ data: [GPT5, { id: 'v/x', pricing: { prompt: '0.000001', completion: '0.000002' } }] })
  rowsOnly(CLAUDE_BUILTIN, 'CLAUDE_BUILTIN')
  rowsOnly(modelsStand([SUB]).m.fromClaude(CC), 'fromClaude')
  rowsOnly(catalogue, 'parseCatalogue')
  rowsOnly(settingsLlms(OR, catalogue), 'settingsModels')
  rowsOnly(joinLists(settingsLlms(OR, catalogue), catalogue), 'mergeLists')

  const good = modelsStand([SUB, OR, GW, { ...OR, id: 'or-bad', baseUrl: 'ftp://x' }])
  good.m.noteClaudeModels(CC, 5)
  const failed = modelsStand([SUB, OR], () => json(503, {}))
  const all = [...await good.m.listModels(), ...await failed.m.listModels()]
  assert.ok(all.some(l => l.llms.some(o => o.cost !== null)), 'some priced row was looked at')
  for (const l of all) noOld(l, l.backendRef)
  const text = JSON.stringify(all)
  assert.ok(!/"input"|"output"|"settings"/.test(text), text)
})
