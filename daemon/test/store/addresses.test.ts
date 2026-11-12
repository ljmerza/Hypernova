import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  localHost, cleanBaseUrl, cleanKey, providerUrl, providerEnv, OPENROUTER_URL, REMOVED_TEXT, NAME_MAX,
  CLAUDE_EFFORTS, isClaudeEffort, ProviderError, type ProviderRecord,
} from '../../src/store/core.ts'
import { refuses } from './helpers.ts'

test('plain exports', () => {
  assert.equal(REMOVED_TEXT, 'Its provider was removed. Move this session to another provider.')
  assert.equal(OPENROUTER_URL, 'https://openrouter.ai/api')
  assert.equal(NAME_MAX, 40)
  assert.deepEqual(CLAUDE_EFFORTS, ['low', 'medium', 'high', 'xhigh', 'max'])
  for (const e of CLAUDE_EFFORTS) assert.equal(isClaudeEffort(e), true)
  for (const e of ['', 'LOW', 'huge', null, undefined, 3, {}]) assert.equal(isClaudeEffort(e), false)
  const err = new ProviderError(418, 'teapot', 'Short and stout.')
  assert.ok(err instanceof Error)
  assert.equal(err.status, 418)
  assert.equal(err.code, 'teapot')
  assert.equal(err.message, 'Short and stout.')
})

test('localHost', () => {
  const yes = [
    'localhost', 'LOCALHOST', 'app.localhost', 'printer.local', 'box.tail1234.ts.net', 'host.docker.internal',
    '::1', '[::1]', 'fd12:3456::1', '[fc00:1::2]', 'FDab:1::1', 'fe80::1', '[fe80::abcd]',
    '127.0.0.1', '127.255.255.254', '10.0.0.1', '10.255.255.255', '172.16.0.1', '172.31.255.255',
    '192.168.0.1', '192.168.255.255', '100.64.0.1', '100.127.255.255', '169.254.0.1', '169.254.255.255',
  ]
  const no = [
    'example.com', 'localhost.example.com', 'local', 'ts.net.evil.com', 'docker.internal', '::2', '2001:db8::1',
    'fc1:2::', 'fe81::1', 'f000::1',
    '172.32.0.1', '172.15.255.255', '100.128.0.1', '100.63.255.255', '203.0.113.5', '192.169.0.1', '169.253.0.1',
    '8.8.8.8', '11.0.0.1', '128.0.0.1', '1.2.3', '256.0.0.1', '10.0.0.1.5', '',
  ]
  for (const h of yes) assert.equal(localHost(h), true, h)
  for (const h of no) assert.equal(localHost(h), false, h)
})

test('cleanBaseUrl: examples', () => {
  const cases: [string, string][] = [
    ['https://openrouter.ai/api/v1', 'https://openrouter.ai/api'],
    [' https://openrouter.ai/api/v1/ \n', 'https://openrouter.ai/api'],
    ['https://gw.example/v1/messages', 'https://gw.example'],
    ['https://gw.example/anthropic/v1/messages/', 'https://gw.example/anthropic'],
    ['https://gw.example//', 'https://gw.example'],
    ['https://gw.example:8443/x?y=1#z', 'https://gw.example:8443/x'],
    ['https://GW.Example:443/API/V1/MESSAGES', 'https://gw.example/API'],
    ['https://gw.example/x/messages', 'https://gw.example/x'],
    ['https://gw.example/x/v1/', 'https://gw.example/x'],
    ['https://gw.example', 'https://gw.example'],
    ['http://localhost:4000/v1', 'http://localhost:4000'],
    ['http://[::1]:8080/a', 'http://[::1]:8080/a'],
  ]
  for (const [raw, want] of cases) assert.equal(cleanBaseUrl(raw), want, raw)
})

test('cleanBaseUrl: http to each private range, and refused just outside them', () => {
  for (const h of ['127.0.0.1', '10.1.2.3', '172.16.0.1', '172.31.0.1', '192.168.1.1', '100.64.0.1', '169.254.1.1', 'nas.local', 'x.ts.net', 'host.docker.internal', '[fd00::1]', '[fe80::1]']) {
    assert.equal(cleanBaseUrl(`http://${h}/api`), `http://${h}/api`, h)
  }
  for (const h of ['172.32.0.1', '100.128.0.1', '203.0.113.5', 'example.com']) {
    refuses(() => cleanBaseUrl(`http://${h}/api`), 400, 'insecure_url', 'The key would travel unencrypted. Use the https:// address.')
  }
})

test('cleanBaseUrl: refusals in order', () => {
  const notAddress = 'That isn’t a web address, like https://example.com/api.'
  for (const raw of ['', '   ', 'openrouter.ai/api', '/v1', 'http://', null, undefined, 42, {}]) {
    refuses(() => cleanBaseUrl(raw), 400, 'bad_url', notAddress)
  }
  for (const raw of ['ftp://example.com', 'file:///etc', 'ws://localhost', 'javascript:alert(1)']) {
    refuses(() => cleanBaseUrl(raw), 400, 'bad_url', 'The address starts with https://.')
  }
  const creds = 'Put the key in its own field, not in the address.'
  refuses(() => cleanBaseUrl('https://user:pw@example.com'), 400, 'bad_url', creds)
  refuses(() => cleanBaseUrl('https://user@example.com'), 400, 'bad_url', creds)
  refuses(() => cleanBaseUrl('https://:pw@example.com'), 400, 'bad_url', creds)
  // credentials are checked before plain-http
  refuses(() => cleanBaseUrl('http://u:p@example.com'), 400, 'bad_url', creds)
})

test('cleanKey', () => {
  const bad = (raw: unknown) => refuses(() => cleanKey(raw), 400, 'bad_key_format', 'That key has characters a key can’t have. Copy it again.')
  assert.equal(cleanKey(null), null)
  assert.equal(cleanKey(undefined), null)
  assert.equal(cleanKey(''), null)
  assert.equal(cleanKey('  \n\t'), null)
  assert.equal(cleanKey('  sk-or-abc_123~!  \n'), 'sk-or-abc_123~!')
  assert.equal(cleanKey('k'.repeat(1000)), 'k'.repeat(1000))
  bad('k'.repeat(1001))
  bad('abc\ndef')
  bad('abc def')
  bad('abcé')
  bad('ab c')
  bad('ab\tc')
  bad('ab\x7fc')
})

test('providerUrl', () => {
  assert.equal(providerUrl('https://openrouter.ai/api', 'key')?.href, 'https://openrouter.ai/api/v1/key')
  assert.equal(providerUrl('https://openrouter.ai/api/', 'models')?.href, 'https://openrouter.ai/api/v1/models')
  assert.equal(providerUrl('https://gw.example', 'models')?.href, 'https://gw.example/v1/models')
  assert.equal(providerUrl('https://gw.example//', 'key')?.href, 'https://gw.example/v1/key')
  assert.equal(providerUrl('http://localhost:4000/x?q=1#f', 'key')?.href, 'http://localhost:4000/x/v1/key')
  assert.ok(providerUrl('https://gw.example', 'key') instanceof URL)
  assert.equal(providerUrl('not a url', 'key'), null)
  assert.equal(providerUrl('ftp://gw.example', 'key'), null)
  assert.equal(providerUrl('https://u:p@gw.example', 'key'), null)
  assert.equal(providerUrl('https://u@gw.example', 'models'), null)
})

const rec = (over: Partial<ProviderRecord>): ProviderRecord => ({
  id: 'x', name: 'X', kind: 'custom', baseUrl: null, apiKey: null, models: {}, builtIn: false, ...over,
})

test('providerEnv: the subscription', () => {
  assert.deepEqual(providerEnv(rec({ id: 'anthropic', kind: 'anthropic', builtIn: true })), {})
  assert.deepEqual(
    providerEnv(rec({ id: 'anthropic', kind: 'anthropic', builtIn: true, models: { default: 'claude-opus-5-5', opus: 'o', haiku: 'h' }, apiKey: 'should-not-leak', baseUrl: 'https://x.example' })),
    { ANTHROPIC_MODEL: 'claude-opus-5-5' },
  )
})

test('providerEnv: a keyless gateway gets the placeholder, never nothing', () => {
  const env = providerEnv(rec({ baseUrl: 'http://localhost:4000', models: { default: 'd', opus: 'o', sonnet: 's', haiku: 'h' } }))
  assert.deepEqual(env, {
    ANTHROPIC_API_KEY: '',
    ANTHROPIC_BASE_URL: 'http://localhost:4000',
    ANTHROPIC_AUTH_TOKEN: 'hypernova-no-key',
    ANTHROPIC_MODEL: 'd',
    ANTHROPIC_DEFAULT_OPUS_MODEL: 'o',
    ANTHROPIC_DEFAULT_SONNET_MODEL: 's',
    ANTHROPIC_DEFAULT_HAIKU_MODEL: 'h',
    ANTHROPIC_SMALL_FAST_MODEL: 'h',
  })
  assert.equal(providerEnv(rec({ apiKey: '' })).ANTHROPIC_AUTH_TOKEN, 'hypernova-no-key')
})

test('providerEnv: a keyed gateway with every model set', () => {
  const key = 'sk-or-test-key-value'
  const env = providerEnv(rec({ kind: 'openrouter', baseUrl: OPENROUTER_URL, apiKey: key, models: { default: 'd', opus: 'o', sonnet: 's', haiku: 'h' } }))
  assert.deepEqual(Object.keys(env).sort(), [
    'ANTHROPIC_API_KEY', 'ANTHROPIC_AUTH_TOKEN', 'ANTHROPIC_BASE_URL', 'ANTHROPIC_DEFAULT_HAIKU_MODEL',
    'ANTHROPIC_DEFAULT_OPUS_MODEL', 'ANTHROPIC_DEFAULT_SONNET_MODEL', 'ANTHROPIC_MODEL', 'ANTHROPIC_SMALL_FAST_MODEL',
  ])
  assert.ok(env.ANTHROPIC_AUTH_TOKEN === key, 'the key is the auth token')
  assert.equal(env.ANTHROPIC_API_KEY, '')
  assert.equal(env.ANTHROPIC_BASE_URL, OPENROUTER_URL)
  assert.equal(env.ANTHROPIC_MODEL, 'd')
  assert.equal(env.ANTHROPIC_SMALL_FAST_MODEL, 'h')
  // no model set: no model variables
  assert.deepEqual(Object.keys(providerEnv(rec({ apiKey: key }))).sort(), ['ANTHROPIC_API_KEY', 'ANTHROPIC_AUTH_TOKEN'])
})
