// The job's rules across all three pieces, and proof that the guard every test file runs under actually catches breaks.
import assert from 'node:assert/strict'
import { readFile, readdir } from 'node:fs/promises'
import { test } from 'node:test'
import { openBalances } from '../../src/providers/balance.ts'
import { openProviderCheck } from '../../src/providers/check.ts'
import type { BalanceHost, HttpGet, ModelsHost, BackendRecord } from '../../src/providers/contract.ts'
import { openModels } from '../../src/providers/models.ts'
import {
  assertClean, BODY_MARKER, flush, guard, json, KEY_HOMES, keyFor, logSink, backendUrl, requestProblems, secret, violations,
} from './helpers.ts'

guard()

const BASE = 'https://openrouter.ai/api'
const KEY = keyFor('sk-or-safety-SSS', `${BASE}/v1/key`)
const GW_KEY = keyFor('sk-gw-safety-TTT', 'https://gw.example.com/v1/models')
const LABEL = secret('safety label QQQ')
const EVIL = 'https://evil.example.net/steal'

test('the guard: a key to another address, another redirect, non-plain or upper-case headers are all caught', () => {
  const ok: RequestInit = { method: 'GET', redirect: 'error', signal: AbortSignal.timeout(8000), headers: { accept: 'application/json', authorization: `Bearer ${KEY}` } }
  assert.deepEqual(requestProblems(new URL(`${BASE}/v1/key`), ok), [])
  assert.ok(requestProblems(new URL(`${BASE}/v1/models`), ok).some(p => p.includes('key sent to')))
  assert.ok(requestProblems(new URL(EVIL), { ...ok, headers: { 'x-api-key': KEY } }).some(p => p.includes('key sent to')))
  assert.ok(requestProblems(new URL(`${BASE}/v1/key`), { ...ok, redirect: 'follow' }).some(p => p.includes('redirect')))
  assert.ok(requestProblems(new URL(`${BASE}/v1/key`), { ...ok, redirect: undefined }).some(p => p.includes('redirect')))
  assert.ok(requestProblems(new URL(`${BASE}/v1/key`), { ...ok, headers: new Headers({ accept: 'x' }) }).some(p => p.includes('plain')))
  assert.ok(requestProblems(new URL(`${BASE}/v1/key`), { ...ok, headers: { Accept: 'x' } }).some(p => p.includes('lower-case')))
  assert.ok(requestProblems(new URL(`${BASE}/v1/key`), { ...ok, signal: undefined }).some(p => p.includes('time limit')))
  assert.ok(requestProblems(new URL('https://u:p@openrouter.ai/api/v1/key'), ok).some(p => p.includes('user name')))
  const sink = logSink()
  const before = violations.length
  sink.log('a line with', { k: GW_KEY })
  assert.equal(violations.length, before + 1)
  violations.length = before   // the deliberate break above is not a real one
})

/**
 * A stand-in for the real fetch's redirect handling: a provider address that answers 307 to another address.
 * With `redirect: 'error'` the real fetch throws a TypeError and never asks the target; anything else would follow it.
 */
function redirectingFetch(seen: { url: string; headers: Record<string, string> }[]): HttpGet {
  return async (url, init) => {
    const headers = (init.headers ?? {}) as Record<string, string>
    seen.push({ url: url.href, headers })
    if (url.href !== EVIL) {
      if (init.redirect === 'error') throw new TypeError('fetch failed')
      seen.push({ url: EVIL, headers })   // what following it would have done
      throw new TypeError('followed')
    }
    return json(200, {})
  }
}

test('redirects: no piece follows one, so a key never reaches the address it points to', async () => {
  const seen: { url: string; headers: Record<string, string> }[] = []
  const fetch = redirectingFetch(seen)
  const sink = logSink()
  const or: BackendRecord = { id: 'or', name: 'OpenRouter', kind: 'openrouter', baseUrl: BASE, apiKey: KEY, models: {}, builtIn: false }

  const { checkProvider } = openProviderCheck({ fetch, log: sink.log })
  assert.equal((await checkProvider({ kind: 'openrouter', baseUrl: BASE, apiKey: KEY })).condition, 'no_route')
  assert.equal((await checkProvider({ kind: 'custom', baseUrl: 'https://gw.example.com', apiKey: GW_KEY })).condition, 'no_route')

  const bhost: BalanceHost = {
    findProvider: () => or, listProviders: () => [or], providerUrl: backendUrl, listSessions: () => [], providerStatus: () => null,
    clearProviderStatus: () => {}, providerKeyRefused: () => {}, publishProviders: () => {}, fetch, log: sink.log,
  }
  assert.equal((await openBalances(bhost).checkBalance('or'))?.trouble, 'no_route')

  const mhost: ModelsHost = {
    listProviders: () => [or], providerUrl: backendUrl, modelInfo: () => null, askClaude: async () => {}, savedClaudeModel: () => undefined, fetch, log: sink.log,
  }
  assert.equal((await openModels(mhost).listModels())[0]!.trouble, 'no_route')

  assert.equal(seen.length, 4)
  assert.equal(seen.filter(s => s.url === EVIL).length, 0)
  assert.deepEqual(sink.lines, [
    'provider check: unreachable TypeError', 'provider check: unreachable TypeError',
    'balance check: provider or unreachable TypeError', 'model list: catalogue unreachable TypeError',
  ])
})

test('every key sent goes only to its own provider’s key or models address; the catalogue never gets one', async () => {
  const sent: { url: string; headers: Record<string, string> }[] = []
  const fetch: HttpGet = async (url, init) => {
    sent.push({ url: url.href, headers: init.headers as Record<string, string> })
    assert.deepEqual(requestProblems(url, init), [])
    if (url.pathname.endsWith('/v1/key')) return json(200, { data: { label: LABEL, limit_remaining: 3 } })
    return json(200, { data: [{ id: 'openai/gpt-5', name: 'OpenAI: GPT-5', supported_parameters: ['tools'] }] })
  }
  const sink = logSink()
  const or: BackendRecord = { id: 'or', name: 'OpenRouter', kind: 'openrouter', baseUrl: BASE, apiKey: KEY, models: { default: 'openai/gpt-5' }, builtIn: false }
  const b = openBalances({
    findProvider: () => or, listProviders: () => [or], providerUrl: backendUrl, listSessions: () => [], providerStatus: () => null,
    clearProviderStatus: () => {}, providerKeyRefused: () => {}, publishProviders: () => {}, fetch, log: sink.log,
  })
  const m = openModels({ listProviders: () => [or], providerUrl: backendUrl, modelInfo: () => null, askClaude: async () => {}, savedClaudeModel: () => undefined, fetch, log: sink.log })
  const c = openProviderCheck({ fetch, log: sink.log })
  const results = [
    await b.checkBalance('or'), b.balanceOf('or'),
    await c.checkProvider({ kind: 'openrouter', baseUrl: BASE, apiKey: KEY }),
    await c.checkProvider({ kind: 'custom', baseUrl: 'https://gw.example.com', apiKey: GW_KEY }),
  ]
  const lists = await m.listModels()
  await flush()
  for (const s of sent) {
    for (const [key, homes] of KEY_HOMES) {
      if (JSON.stringify(s.headers).includes(key)) assert.ok(homes.has(s.url), `${s.url} got a key`)
    }
  }
  const catalogue = sent.filter(s => s.url === `${BASE}/v1/models`)
  assert.equal(catalogue.length, 1)
  assert.deepEqual(catalogue[0]!.headers, { accept: 'application/json' })
  // Neither the key's label nor anything else of a body comes back.
  assertClean(results, 'results')
  assertClean(lists, 'lists')
  assert.ok(!JSON.stringify(results).includes(BODY_MARKER))
  assertClean(sink.lines, 'log')
})

test('the modules never use the global fetch, start no process, and only ever say redirect: error', async () => {
  const dir = new URL('../../src/providers/', import.meta.url)
  const files = (await readdir(dir)).filter(f => f.endsWith('.ts'))
  assert.deepEqual(files.sort(), ['balance.ts', 'check.ts', 'contract.ts', 'http.ts', 'keys.ts', 'models.ts'])
  for (const f of files) {
    const src = await readFile(new URL(f, dir), 'utf8')
    const code = src.replace(/\/\/.*$/gm, '').replace(/\/\*[\s\S]*?\*\//g, '')
    assert.ok(!/(^|[^.\w])fetch\s*\(/.test(code), `${f} calls a global fetch`)
    assert.ok(!/globalThis\.fetch/.test(code), `${f} touches globalThis.fetch`)
    assert.ok(!/child_process|spawn|execFile|\bexec\(|process\.kill/.test(code), `${f} starts or signals a process`)
    assert.ok(!/console\./.test(code), `${f} logs around the host`)
    for (const m of code.matchAll(/redirect:\s*'([^']*)'/g)) assert.equal(m[1], 'error', f)
    for (const m of code.matchAll(/from '([^']+)'/g)) assert.ok(m[1]!.startsWith('./'), `${f} imports ${m[1]}`)
  }
})

test('the fixtures: what a check and a balance look like to a phone', async () => {
  const dir = new URL('../../../protocol/fixtures/', import.meta.url)
  const check = JSON.parse(await readFile(new URL('rest-provider-check.json', dir), 'utf8')).trial
  const balance = JSON.parse(await readFile(new URL('rest-provider-balance.json', dir), 'utf8')).backend.credit
  const { checkProvider } = openProviderCheck({ fetch: async () => json(200, { data: [{ id: 'gateway-large' }, { id: 'gateway-small' }] }), log: () => {} })
  assert.deepEqual(await checkProvider({ kind: 'custom', baseUrl: 'https://gw.example.com', apiKey: null }, check.verifiedTime), check)

  const or: BackendRecord = { id: 'prov-openrouter', name: 'OpenRouter', kind: 'openrouter', baseUrl: 'https://openrouter.ai/api', apiKey: KEY, models: {}, builtIn: false }
  const b = openBalances({
    findProvider: () => or, listProviders: () => [or], providerUrl: backendUrl, listSessions: () => [], providerStatus: () => null,
    clearProviderStatus: () => {}, providerKeyRefused: () => {}, publishProviders: () => {}, log: () => {},
    fetch: async () => json(200, { data: { label: LABEL, limit: 10, limit_remaining: 4.2, usage_daily: 0.31, free_model_daily_requests: { used: 13, limit: 50, remaining: 37 } } }),
  })
  const r = await b.checkBalance('prov-openrouter')
  assert.deepEqual(Object.keys(r!), Object.keys(balance))   // the same keys in the same order
  assert.deepEqual({ ...r, verifiedTime: balance.verifiedTime }, balance)
})
