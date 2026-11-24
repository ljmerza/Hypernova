import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { afterEach, mock, test } from 'node:test'
import type { ModelList, ModelOption, Models, ModelsHost, ProviderRecord } from '../../src/providers/contract.ts'
import { CLAUDE_BUILTIN, mergeLists, openModels, parseCatalogue, plainDescription, settingsModels } from '../../src/providers/models.ts'
import {
  assertClean, deferred, flush, guard, json, keyFor, logSink, namedError, providerUrl, standInFetch, text,
  type Answer, type Call,
} from './helpers.ts'

guard()
afterEach(() => mock.timers.reset())

const OR_BASE = 'https://openrouter.ai/api'
const CAT_URL = `${OR_BASE}/v1/models`
// Keys of these providers have homes only at their key address: the catalogue (or anything else) must never get one.
const OR_KEY = keyFor('sk-or-models-KKK', `${OR_BASE}/v1/key`)
const GW_KEY = keyFor('sk-gw-models-LLL', 'https://gw.example.com/v1/models')

const CC_2_1_302 = [
  { value: 'default', resolvedModel: 'claude-opus-5-5', displayName: 'Default (recommended)', description: 'Opus 5.5 · Best for everyday, complex tasks' },
  { value: 'opus', resolvedModel: 'claude-opus-5-5', displayName: 'Opus 5.5', description: 'For complex work and everyday tasks' },
  { value: 'fable', resolvedModel: 'claude-fable-5-1', displayName: 'Fable 5.1', description: 'For your toughest challenges' },
  { value: 'sonnet', resolvedModel: 'claude-sonnet-5-5', displayName: 'Sonnet 5.5', description: 'Most efficient for simpler tasks' },
  { value: 'haiku', resolvedModel: 'claude-haiku-5-5', displayName: 'Haiku 5.5', description: 'Fastest for quick answers' },
  { value: 'claude-haiku-4-5-20251001', resolvedModel: 'claude-haiku-4-5-20251001', displayName: 'Haiku 4.5', description: 'Fastest for quick answers' },
  { value: 'claude-opus-4-6', resolvedModel: 'claude-opus-4-6', displayName: 'Opus 4.6', description: 'Best for everyday, complex tasks' },
  { value: 'opus', displayName: 'Opus again' },
  { nope: true },
]

const INFO: Record<string, { name: string; window: number }> = {
  'claude-opus-5-5': { name: 'Opus 5.5', window: 1_000_000 },
  'claude-fable-5-1': { name: 'Fable 5.1', window: 1_000_000 },
  'claude-sonnet-5-5': { name: 'Sonnet 5.5', window: 1_000_000 },
  'claude-haiku-5-5': { name: 'Haiku 5.5', window: 1_000_000 },
  'claude-haiku-4-5-20251001': { name: 'Haiku 4.5', window: 200_000 },
  'claude-opus-4-6': { name: 'Opus 4.6', window: 200_000 },
}

const SUB: ProviderRecord = { id: 'anthropic', name: 'Claude', kind: 'anthropic', baseUrl: null, apiKey: null, models: {}, builtIn: true }
const OR: ProviderRecord = { id: 'or', name: 'OpenRouter', kind: 'openrouter', baseUrl: OR_BASE, apiKey: OR_KEY, models: { default: 'openai/gpt-5', sonnet: 'anthropic/claude-sonnet-4.5' }, builtIn: false }
const GW: ProviderRecord = { id: 'gw', name: 'Gate', kind: 'custom', baseUrl: 'https://gw.example.com', apiKey: GW_KEY, models: { default: 'local/coder', haiku: 'small' }, builtIn: false }

const GPT5 = { id: 'openai/gpt-5', name: 'OpenAI: GPT-5', context_length: 400000, pricing: { prompt: '0.00000125', completion: '0.00001' }, supported_parameters: ['tools'] }
const CATALOGUE_ROWS = [
  GPT5,
  { id: 'x/no-tools', name: 'X: No Tools', supported_parameters: ['temperature'] },
  { id: 'openrouter/auto', name: 'Auto Router', context_length: 2000000, pricing: { prompt: '-1', completion: '-1' } },
  { id: 'bad id', name: 'Spaces' },
  { id: 'openai/gpt-5', name: 'Twice' },
  { id: 'deepseek/deepseek-chat-v3:free', name: 'DeepSeek: V3 (free)', context_length: 163840, pricing: { prompt: '0', completion: '0' }, supported_parameters: ['tools'] },
  { id: 'anthropic/claude-fable-5.1', name: 'Anthropic: Claude Fable 5.1', created: 1790000000, context_length: 1000000, supported_parameters: ['tools'] },
  { id: 'anthropic/claude-fable-5.1:batch', name: 'Anthropic: Claude Fable 5.1 (batch)', created: 1790000001, context_length: 1000000, supported_parameters: ['tools'] },
]

type Stand = {
  host: ModelsHost
  m: Models
  fetch: ReturnType<typeof standInFetch>
  lines: string[]
  asks: number
  saved: { value: unknown; throws?: boolean }
  setAsk(f: () => Promise<unknown>): void
  setAnswer(a: (c: Call) => Answer | Promise<Answer>): void
  providers: ProviderRecord[]
}

function stand(providers: ProviderRecord[] = [SUB, OR, GW]): Stand {
  const sink = logSink()
  let answer: (c: Call) => Answer | Promise<Answer> = () => () => json(200, { data: CATALOGUE_ROWS })
  const fetch = standInFetch(c => answer(c))
  let ask: () => Promise<unknown> = () => Promise.reject(new Error('no Claude Code here'))
  const saved: { value: unknown; throws?: boolean } = { value: undefined }
  const s = {} as Stand
  const host: ModelsHost = {
    listProviders: () => s.providers,
    providerUrl,
    modelInfo: model => (model ? INFO[model] ?? null : null),
    askClaude: () => { s.asks++; return ask() },
    savedClaudeModel: () => { if (saved.throws) throw new Error('unreadable'); return saved.value },
    fetch,
    log: sink.log,
  }
  Object.assign(s, {
    host, fetch, lines: sink.lines, asks: 0, saved, providers,
    m: openModels(host),
    setAsk: (f: () => Promise<unknown>) => { ask = f },
    setAnswer: (a: (c: Call) => Answer | Promise<Answer>) => { answer = a },
  })
  return s
}

const row = (o: ModelOption) => [o.setTo, o.handle, o.llm, o.earlierVersions, o.windowTokens]

test('fromClaude: the 2.1.302 list', () => {
  const { m } = stand()
  const { fromClaude } = m   // off the object
  const list = fromClaude(CC_2_1_302)
  assert.deepEqual(list.map(row), [
    [null, 'Default', 'claude-opus-5-5', false, 1000000],
    ['opus', 'Opus 5.5', 'claude-opus-5-5', false, 1000000],
    ['fable', 'Fable 5.1', 'claude-fable-5-1', false, 1000000],
    ['sonnet', 'Sonnet 5.5', 'claude-sonnet-5-5', false, 1000000],
    ['haiku', 'Haiku 5.5', 'claude-haiku-5-5', false, 1000000],
    ['claude-haiku-4-5-20251001', 'Haiku 4.5', 'claude-haiku-4-5-20251001', true, 200000],
    ['claude-opus-4-6', 'Opus 4.6', 'claude-opus-4-6', true, 200000],
  ])
  assert.equal(list[0]!.about, 'Best for everyday, complex tasks')
  assert.equal(list[2]!.about, 'For your toughest challenges')
  for (const o of list) {
    assert.deepEqual(Object.keys(o), ['setTo', 'llm', 'about', 'windowTokens', 'cost', 'earlierVersions', 'seat', 'handle'])
    assert.equal(o.cost, null)
    assert.equal(o.seat, null)
  }
  assert.deepEqual(fromClaude('nope'), [])
  assert.deepEqual(fromClaude(null), [])
})

test('fromClaude: names and models fall back; bad values skipped', () => {
  const { m } = stand()
  const list = m.fromClaude([
    { value: '  ' }, { value: 3 }, { value: 'x'.repeat(121) }, null, 'opus',
    { value: 'claude-opus-4-6' },
    { value: 'CLAUDE-custom', resolvedModel: '  ' },
    { value: 'sonnet[1m]', resolvedModel: 'claude-sonnet-5-5[1m]', displayName: '  ' },
    { value: 'default' },
  ])
  assert.deepEqual(list.map(row), [
    ['claude-opus-4-6', 'Opus 4.6', 'claude-opus-4-6', true, 200000],
    ['CLAUDE-custom', 'CLAUDE-custom', 'CLAUDE-custom', true, null],
    ['sonnet[1m]', 'sonnet[1m]', 'claude-sonnet-5-5[1m]', false, null],
    [null, 'Default', null, false, null],
  ])
})

test('plainDescription', () => {
  assert.equal(plainDescription('Opus 5.5 · Best for everyday, complex tasks'), 'Best for everyday, complex tasks')
  assert.equal(plainDescription('For your toughest challenges'), 'For your toughest challenges')
  assert.equal(plainDescription('A   ·    B  ·  last one '), 'last one')
  assert.equal(plainDescription('Opus ·   '), null)
  assert.equal(plainDescription('   '), null)
  assert.equal(plainDescription(null), null)
  assert.equal(plainDescription(4), null)
})

test('CLAUDE_BUILTIN exactly', () => {
  assert.deepEqual(CLAUDE_BUILTIN.map(o => [o.setTo, o.handle, o.llm, o.about, o.windowTokens]), [
    [null, 'Default', 'claude-opus-5-5', 'Claude Code’s own choice', 1000000],
    ['opus', 'Opus 5.5', 'claude-opus-5-5', 'For complex work and everyday tasks', 1000000],
    ['fable', 'Fable 5.1', 'claude-fable-5-1', 'For your toughest challenges', 1000000],
    ['sonnet', 'Sonnet 5.5', 'claude-sonnet-5-5', 'Most efficient for simpler tasks', 1000000],
    ['haiku', 'Haiku 5.5', 'claude-haiku-5-5', 'Fastest for quick answers', 1000000],
  ])
  for (const o of CLAUDE_BUILTIN) assert.deepEqual([o.cost, o.earlierVersions, o.seat], [null, false, null])
})

test('parseCatalogue: the rows and their order', () => {
  const list = parseCatalogue({ data: CATALOGUE_ROWS })
  assert.deepEqual(list.map(o => o.setTo), ['anthropic/claude-fable-5.1', 'deepseek/deepseek-chat-v3:free', 'openai/gpt-5', 'openrouter/auto'])
  const by = (id: string) => list.find(o => o.setTo === id)!
  assert.deepEqual([by('openai/gpt-5').setTo, by('openai/gpt-5').handle, by('openai/gpt-5').windowTokens, by('openai/gpt-5').cost], ['openai/gpt-5', 'GPT-5', 400000, { promptRate: 1.25, replyRate: 10 }])
  assert.deepEqual([by('openrouter/auto').handle, by('openrouter/auto').windowTokens, by('openrouter/auto').cost], ['Auto Router', 2000000, null])
  assert.deepEqual([by('deepseek/deepseek-chat-v3:free').handle, by('deepseek/deepseek-chat-v3:free').windowTokens, by('deepseek/deepseek-chat-v3:free').cost], ['V3 (free)', 163840, { promptRate: 0, replyRate: 0 }])
  assert.deepEqual([by('anthropic/claude-fable-5.1').handle, by('anthropic/claude-fable-5.1').windowTokens, by('anthropic/claude-fable-5.1').cost], ['Claude Fable 5.1', 1000000, null])
  for (const o of list) {
    assert.equal(o.llm, o.setTo)
    assert.deepEqual([o.about, o.earlierVersions, o.seat], [null, false, null])
  }
  assert.deepEqual(parseCatalogue({ nope: 1 }), [])
  assert.deepEqual(parseCatalogue(null), [])
})

test('parseCatalogue: fallbacks, limits, odd entries', () => {
  const list = parseCatalogue({ data: [
    null, 7, { id: 'a/BATCH:Batch' }, { id: 'z/x:BATCH' }, { id: 'v/plain', context_length: 12.9, pricing: { prompt: 0.000003, completion: 'varies' } },
    { id: 'noslash', name: '  ' }, { id: 'w/named', name: 'A very very very very long vendor name here: Model' },
    { id: '  t/trim  ', created: 5, pricing: { prompt: 0.000003, completion: 0.000015 }, context_length: -1 },
    { id: 'u/', created: 'x' },
  ] })
  assert.deepEqual(list.map(o => [o.setTo, o.handle, o.windowTokens, o.cost]), [
    ['t/trim', 'trim', null, { promptRate: 3, replyRate: 15 }],
    ['noslash', 'noslash', null, null],
    ['u/', 'u/', null, null],
    ['v/plain', 'plain', 12, null],
    ['w/named', 'A very very very very long vendor name here: Model', null, null],
  ])
  const many = { data: Array.from({ length: 900 }, (_, i) => ({ id: `m/${String(i).padStart(4, '0')}`, created: i })) }
  assert.equal(parseCatalogue(many).length, 800)
  assert.equal(parseCatalogue(many)[0]!.setTo, 'm/0899')
  assert.deepEqual(parseCatalogue(many, 2).map(o => o.setTo), ['m/0899', 'm/0898'])
})

test('settingsModels and mergeLists: the table', () => {
  const known = parseCatalogue({ data: [GPT5, { id: 'z-ai/glm-5', name: 'Z.ai: GLM 5' }] })
  const own = settingsModels(OR, known)
  assert.deepEqual(own.map(o => [o.setTo, o.handle, o.llm, o.seat, o.windowTokens]), [
    [null, 'GPT-5', 'openai/gpt-5', 'default', 400000],
    ['sonnet', 'claude-sonnet-4.5', 'anthropic/claude-sonnet-4.5', 'sonnet', null],
  ])
  assert.deepEqual(own[0]!.cost, { promptRate: 1.25, replyRate: 10 })
  assert.equal(own[1]!.cost, null)
  assert.deepEqual(mergeLists(own, known).map(o => o.llm), ['openai/gpt-5', 'anthropic/claude-sonnet-4.5', 'z-ai/glm-5'])
  assert.deepEqual(settingsModels({ id: 'x', kind: 'custom', baseUrl: null, models: {} }).map(o => [o.setTo, o.handle, o.llm, o.seat, o.windowTokens]), [[null, 'Default', null, 'default', null]])
  assertClean(own)
})

test('settingsModels: every slot in order, blanks none; mergeLists keeps model-less options', () => {
  const list = settingsModels({ id: 'x', kind: 'custom', baseUrl: null, models: { haiku: ' small ', opus: 'v/big', sonnet: '  ', default: '' } })
  assert.deepEqual(list.map(o => [o.setTo, o.handle, o.llm, o.seat]), [
    [null, 'Default', null, 'default'], ['opus', 'big', 'v/big', 'opus'], ['haiku', 'small', 'small', 'haiku'],
  ])
  const noModel = { ...list[0]!, setTo: 'x', seat: null }
  assert.deepEqual(mergeLists(list, [noModel, { ...list[1]! }]).length, 4)
})

test('listModels: Claude Code failing gives the built-in list, unreachable, asked once', async () => {
  const s = stand([SUB])
  const gate = deferred<unknown>()
  s.setAsk(() => gate.promise)
  const { listModels } = s.m
  const p1 = listModels()
  const p2 = listModels('anthropic')
  await flush()
  assert.equal(s.asks, 1)
  gate.reject(new Error('spawn failed'))
  const [l1, l2] = await Promise.all([p1, p2])
  for (const l of [l1![0]!, l2![0]!]) {
    assert.equal(l.comesFrom, 'stock')
    assert.equal(l.trouble, 'no_route')
    assert.equal(l.verifiedTime, null)
    assert.deepEqual(l.llms, CLAUDE_BUILTIN.map(o => ({ ...o })))
    assert.equal(l.setDefault, null)
    assert.ok('setDefault' in l)
  }
  assert.equal(s.asks, 1)
  assert.deepEqual(s.lines, ['model list: Claude Code didn’t answer spawn failed'])
})

test('listModels: Claude Code answering gives its list, then kept for an hour, re-asked behind after', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 1_000_000 })
  const s = stand([SUB])
  s.setAsk(async () => { s.m.noteClaudeModels(CC_2_1_302) })
  const [l] = await s.m.listModels()
  assert.equal(l!.comesFrom, 'claude')
  assert.equal(l!.trouble, null)
  assert.equal(l!.verifiedTime, 1_000_000)
  assert.equal(l!.llms.find(o => o.setTo === 'fable')?.handle, 'Fable 5.1')
  assert.equal(s.asks, 1)
  mock.timers.tick(59 * 60_000)
  await s.m.listModels()
  assert.equal(s.asks, 1)
  mock.timers.tick(60_000)   // an hour old: answered at once, asked again behind
  const gate = deferred<unknown>()
  s.setAsk(() => gate.promise)
  const [l2] = await s.m.listModels()
  assert.equal(l2!.verifiedTime, 1_000_000)
  assert.equal(s.asks, 2)
  await s.m.listModels()
  assert.equal(s.asks, 2)   // the ask under way is joined
  s.m.noteClaudeModels(CC_2_1_302.slice(0, 2))
  gate.resolve(undefined)
  await flush()
  const [l3] = await s.m.listModels()
  assert.equal(l3!.llms.length, 2)
  assert.equal(l3!.verifiedTime, 1_000_000 + 60 * 60_000)
})

test('listModels: an ask that never ends is waited for 15 s only', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 0 })
  const s = stand([SUB])
  s.setAsk(() => new Promise(() => {}))
  const box: { got: ModelList[] | null } = { got: null }
  const p = s.m.listModels().then(l => { box.got = l })
  await flush()
  mock.timers.tick(14_999)
  await flush()
  assert.equal(box.got, null)
  mock.timers.tick(1)
  await p
  assert.equal(box.got![0]!.comesFrom, 'stock')
  // A second list joins the same ask.
  const p2 = s.m.listModels()
  await flush()
  mock.timers.tick(15_000)
  await p2
  assert.equal(s.asks, 1)
})

test('noteClaudeModels: an empty or bad list changes nothing; forgetModelLists forgets', async () => {
  const s = stand([SUB])
  s.m.noteClaudeModels(CC_2_1_302, 42)
  s.m.noteClaudeModels([], 50)
  s.m.noteClaudeModels('x', 50)
  s.setAsk(async () => {})
  const [l] = await s.m.listModels()
  assert.deepEqual([l!.comesFrom, l!.verifiedTime], ['claude', 42])
  s.m.forgetModelLists()
  const [l2] = await s.m.listModels()
  assert.equal(l2!.comesFrom, 'stock')
})

test('setDefault: the table, only on the subscription list', async () => {
  const s = stand()
  s.m.noteClaudeModels(CC_2_1_302)
  const cases: [unknown, boolean, unknown][] = [
    [undefined, false, null],
    [{ theme: 'dark' }, false, null],
    [42, false, null],
    [null, true, null],
    ['sonnet', false, { setTo: 'sonnet', llm: 'claude-sonnet-5-5', handle: 'Sonnet 5.5' }],
    ['claude-opus-4-6', false, { setTo: 'claude-opus-4-6', llm: 'claude-opus-4-6', handle: 'Opus 4.6' }],
    ['opus[1m]', false, { setTo: 'opus[1m]', llm: null, handle: 'opus[1m]' }],
    ['claude-sonnet-5-5', false, { setTo: 'claude-sonnet-5-5', llm: 'claude-sonnet-5-5', handle: 'Sonnet 5.5' }],
    ['claude-opus-5-5', false, { setTo: 'claude-opus-5-5', llm: 'claude-opus-5-5', handle: 'Opus 5.5' }],
    ['claude-fable-9', false, { setTo: 'claude-fable-9', llm: 'claude-fable-9', handle: 'claude-fable-9' }],
  ]
  for (const [value, throws, want] of cases) {
    s.saved.value = value
    s.saved.throws = throws
    const lists = await s.m.listModels()
    const sub = lists.find(l => l.backendRef === 'anthropic')!
    assert.deepEqual(sub.setDefault, want, String(value))
    assert.equal(sub.llms[0]!.llm, 'claude-opus-5-5')   // the Default row stays Claude Code's
    for (const l of lists.filter(l => l.backendRef !== 'anthropic')) assert.equal('setDefault' in l, false)
  }
  // Known to the server but not in the list: named by modelInfo.
  s.saved.value = 'claude-opus-4-6'
  s.saved.throws = false
  assert.deepEqual(s.m.claudeSetDefault(CLAUDE_BUILTIN), { setTo: 'claude-opus-4-6', llm: 'claude-opus-4-6', handle: 'Opus 4.6' })
})

test('the fixture shape: rest-models.json', async () => {
  const fixture = JSON.parse(await readFile(new URL('../../../protocol/fixtures/rest-models.json', import.meta.url), 'utf8'))
  const s = stand([SUB])
  s.saved.value = 'sonnet'
  const fixed = s.host.modelInfo
  s.host.modelInfo = m => (m === 'claude-sonnet-5-5[1m]' ? { name: 'Sonnet', window: 1_000_000 } : fixed(m))
  const m2 = openModels(s.host)
  m2.noteClaudeModels([
    { value: 'default', resolvedModel: 'claude-opus-5-5', displayName: 'Default', description: 'Opus 5.5 · Best for everyday tasks' },
    { value: 'sonnet', resolvedModel: 'claude-sonnet-5-5', displayName: 'Sonnet' },
    { value: 'sonnet[1m]', resolvedModel: 'claude-sonnet-5-5[1m]', displayName: 'Sonnet (1M context)' },
  ], 1800000000000)
  const providers = await m2.listModels()
  assert.deepEqual(JSON.parse(JSON.stringify({ backends: providers })), fixture)
})

test('OpenRouter: the catalogue read without a key at {baseUrl}/v1/models, kept, merged with the settings', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 5_000 })
  const s = stand([OR])
  const [l] = await s.m.listModels()
  assert.equal(s.fetch.calls.length, 1)
  const c = s.fetch.calls[0]!
  assert.equal(c.url.href, CAT_URL)
  assert.equal(c.init.redirect, 'error')
  assert.deepEqual(c.headers, { accept: 'application/json' })
  assert.equal(l!.comesFrom, 'openrouter')
  assert.equal(l!.trouble, null)
  assert.equal(l!.verifiedTime, 5_000)
  assert.deepEqual(l!.llms.map(o => [o.llm, o.seat]), [
    ['openai/gpt-5', 'default'], ['anthropic/claude-sonnet-4.5', 'sonnet'],
    ['anthropic/claude-fable-5.1', null], ['deepseek/deepseek-chat-v3:free', null], ['openrouter/auto', null],
  ])
  assert.equal(l!.llms[0]!.handle, 'GPT-5')
  assert.equal('setDefault' in l!, false)
  assertClean(l)
  // Asked again: nothing sent; two at once: one read.
  await s.m.listModels('or')
  assert.equal(s.fetch.calls.length, 1)
  mock.timers.tick(6 * 3600_000)
  await s.m.listModels()
  assert.equal(s.fetch.calls.length, 1)
  mock.timers.tick(1)   // more than 6 hours old
  const gate = deferred<Answer>()
  s.setAnswer(() => gate.promise)
  const a = s.m.listModels()
  const b = s.m.listModels()
  await flush()
  assert.equal(s.fetch.calls.length, 2)
  gate.resolve(json(200, { data: [GPT5] }))
  const [[la], [lb]] = await Promise.all([a, b])
  assert.equal(la!.verifiedTime, 5_000 + 6 * 3600_000 + 1)
  assert.deepEqual(lb!.llms.map(o => o.llm), ['openai/gpt-5', 'anthropic/claude-sonnet-4.5'])
})

test('OpenRouter: a failed catalogue keeps the last good one with unreachable, retried after 5 minutes', async () => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 0 })
  const s = stand([OR])
  s.setAnswer(() => () => json(503, { error: 'down' }))
  let [l] = await s.m.listModels()
  assert.deepEqual([l!.comesFrom, l!.trouble, l!.verifiedTime], ['openrouter', 'no_route', null])
  assert.deepEqual(l!.llms.map(o => [o.setTo, o.handle, o.llm]), [[null, 'gpt-5', 'openai/gpt-5'], ['sonnet', 'claude-sonnet-4.5', 'anthropic/claude-sonnet-4.5']])
  assert.deepEqual(s.lines, ['model list: catalogue answered 503'])
  mock.timers.tick(5 * 60_000)
  await s.m.listModels()
  assert.equal(s.fetch.calls.length, 1)
  mock.timers.tick(1)
  s.setAnswer(() => () => json(200, { data: CATALOGUE_ROWS }))
  ;[l] = await s.m.listModels()
  assert.equal(s.fetch.calls.length, 2)
  assert.deepEqual([l!.trouble, l!.verifiedTime], [null, 5 * 60_000 + 1])
  // Good, then 6 hours on a failure: the good list stays, with the error.
  mock.timers.tick(6 * 3600_000 + 1)
  s.setAnswer(() => namedError('TimeoutError'))
  ;[l] = await s.m.listModels()
  assert.deepEqual([l!.trouble, l!.verifiedTime, l!.llms.length], ['no_route', 5 * 60_000 + 1, 5])
  assert.equal(s.lines.at(-1), 'model list: catalogue unreachable TimeoutError')
  // An answer with no models counts as failed too.
  mock.timers.tick(5 * 60_000 + 1)
  s.setAnswer(() => () => json(200, { data: [] }))
  ;[l] = await s.m.listModels()
  assert.equal(l!.trouble, 'no_route')
  mock.timers.tick(5 * 60_000 + 1)
  s.setAnswer(() => () => text(200))
  ;[l] = await s.m.listModels()
  assert.equal(l!.trouble, 'no_route')
  assert.equal(s.fetch.calls.length, 5)
})

test('OpenRouter without a usable address: config_file, unreachable, nothing sent', async () => {
  const s = stand([
    { ...OR, id: 'a', baseUrl: null },
    { ...OR, id: 'b', baseUrl: 'https://user:pass@openrouter.ai/api' },
    { ...OR, id: 'c', baseUrl: 'gopher://openrouter.ai' },
  ])
  const lists = await s.m.listModels()
  assert.equal(s.fetch.calls.length, 0)
  for (const l of lists) {
    assert.deepEqual([l.comesFrom, l.trouble, l.verifiedTime], ['config_file', 'no_route', null])
    assert.deepEqual(l.llms.map(o => o.llm), ['openai/gpt-5', 'anthropic/claude-sonnet-4.5'])
  }
  assert.equal(s.m.catalogueUrl(OR_BASE)?.href, CAT_URL)
  assert.equal(s.m.catalogueUrl('https://u:p@x.example'), null)
})

test('a custom provider’s list is its settings; every list in the providers’ order, none carries a key', async () => {
  const s = stand([SUB, GW, OR])
  s.m.noteClaudeModels(CC_2_1_302)
  const lists = await s.m.listModels()
  assert.deepEqual(lists.map(l => [l.backendRef, l.comesFrom]), [['anthropic', 'claude'], ['gw', 'config_file'], ['or', 'openrouter']])
  const gw = lists[1]!
  assert.deepEqual([gw.trouble, gw.verifiedTime], [null, null])
  assert.deepEqual(gw.llms.map(o => [o.setTo, o.handle, o.llm, o.seat]), [[null, 'coder', 'local/coder', 'default'], ['haiku', 'small', 'small', 'haiku']])
  assert.deepEqual(s.fetch.calls.map(c => c.url.href), [CAT_URL])
  assertClean(lists, 'lists')
  assert.deepEqual(await s.m.listModels('nobody'), [])
  assert.deepEqual((await s.m.listModels('gw')).map(l => l.backendRef), ['gw'])
})

test('claudeModelsNow and claudeChoicesNow: the built-in list, then Claude Code’s', async () => {
  const s = stand([SUB])
  const gate = deferred<unknown>()
  s.setAsk(() => gate.promise)
  const { claudeModelsNow, claudeChoicesNow } = s.m
  assert.deepEqual(claudeModelsNow(), [
    { model: 'claude-opus-5-5', name: 'Opus 5.5' }, { model: 'claude-fable-5-1', name: 'Fable 5.1' },
    { model: 'claude-sonnet-5-5', name: 'Sonnet 5.5' }, { model: 'claude-haiku-5-5', name: 'Haiku 5.5' },
  ])
  assert.deepEqual(claudeChoicesNow(), [
    { value: 'opus', name: 'Opus 5.5' }, { value: 'fable', name: 'Fable 5.1' },
    { value: 'sonnet', name: 'Sonnet 5.5' }, { value: 'haiku', name: 'Haiku 5.5' },
  ])
  await flush()
  assert.equal(s.asks, 1)   // started behind, once
  s.m.noteClaudeModels([
    { value: 'default', resolvedModel: 'claude-opus-9' },
    ...CC_2_1_302.slice(1),
    { value: 'opusplan' },
  ])
  gate.resolve(undefined)
  await flush()
  assert.deepEqual(claudeModelsNow(), [
    { model: 'claude-opus-5-5', name: 'Opus 5.5' }, { model: 'claude-fable-5-1', name: 'Fable 5.1' },
    { model: 'claude-sonnet-5-5', name: 'Sonnet 5.5' }, { model: 'claude-haiku-5-5', name: 'Haiku 5.5' },
    { model: 'claude-haiku-4-5-20251001', name: 'Haiku 4.5' }, { model: 'claude-opus-4-6', name: 'Opus 4.6' },
    { model: 'opusplan', name: 'opusplan' }, { model: 'claude-opus-9', name: 'Default' },
  ])
  assert.deepEqual(claudeChoicesNow().map(c => c.value), ['opus', 'fable', 'sonnet', 'haiku', 'claude-haiku-4-5-20251001', 'claude-opus-4-6', 'opusplan'])
  assert.equal(s.asks, 1)   // fresh: no new ask
})

test('no key, label or body ever in a list, log line or kept catalogue', async () => {
  const s = stand([SUB, OR, GW])
  s.setAnswer(() => () => json(200, { data: [{ ...GPT5, description: 'body text', name: 'OpenAI: GPT-5' }] }))
  s.setAsk(async () => { throw new Error('nope') })
  const lists = await s.m.listModels()
  assertClean(lists)
  assertClean(s.lines)
  for (const c of s.fetch.calls) {
    assert.equal(c.headers.authorization, undefined)
    assert.equal(c.headers['x-api-key'], undefined)
  }
})
