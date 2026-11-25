// What a form may say (mcp-edit.ts), checked on the server whatever the app sends. Nothing here runs Claude Code:
// mcp-e2e.test.ts does, where it's installed.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-mcp-edit-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')

const { changesWhatRuns, cliWords, commandLine, formConfig, loginFinish, McpRefused, scopeOf } = await import('../src/mcp-edit.ts')
const { MASK } = await import('../src/mcp-view.ts')
const { codexAdd, useCodex } = await import('../src/mcp-codex.ts')

const refused = (f: () => unknown, code: string) => assert.throws(f, (e: any) => e instanceof McpRefused && e.code === code, code)
const stdio = { handle: 'tiny', connectVia: 'stdio', launcher: 'node', arguments: ['a.js'] }

test('a name, a type, a command and arguments are checked here, not only in the app', () => {
  assert.deepEqual(formConfig(stdio).config, { type: 'stdio', command: 'node', args: ['a.js'] })
  for (const name of ['', '-rm', '../x', 'a b', 'a.b', 'x'.repeat(65), 7, undefined]) refused(() => formConfig({ ...stdio, handle: name }), 'handle_wrong')
  for (const transport of ['ws', 'claudeai-proxy', 'sdk', undefined]) refused(() => formConfig({ ...stdio, connectVia: transport }), 'bad_transport')
  for (const command of ['', '   ', 'a\nb', 'x'.repeat(1025), 3]) refused(() => formConfig({ ...stdio, launcher: command }), 'bad_command')
  for (const args of ['x', [1], ['a\nb'], Array(65).fill('a')]) refused(() => formConfig({ ...stdio, arguments: args }), 'bad_args')
})

test('env and headers: names by their rule, values with no line breaks; keep needs something to keep', () => {
  assert.deepEqual(formConfig({ ...stdio, variables: [{ handle: 'A_B', setTo: 'x' }] }).config.env, { A_B: 'x' })
  for (const name of ['1A', 'A B', 'A=B', '', 3]) refused(() => formConfig({ ...stdio, variables: [{ handle: name, setTo: 'x' }] }), 'bad_pair_name')
  refused(() => formConfig({ ...stdio, variables: [{ handle: 'A', setTo: 'x\ny' }] }), 'bad_pair_value')
  refused(() => formConfig({ ...stdio, variables: 'A=B' }), 'bad_pairs')
  refused(() => formConfig({ ...stdio, variables: [{ handle: 'A', retain: true }] }), 'nothing_to_keep')
  const web = { handle: 'web', connectVia: 'http', link: 'https://x.example/m' }
  assert.deepEqual(formConfig({ ...web, headers: [{ handle: 'Authorization', setTo: 'Bearer z' }] }).config.headers, { Authorization: 'Bearer z' })
  refused(() => formConfig({ ...web, headers: [{ handle: 'A B', setTo: 'x' }] }), 'bad_pair_name')
  refused(() => formConfig({ ...web, headers: [{ handle: 'A', setTo: 'x\r\nEvil: y' }] }), 'bad_pair_value')
  assert.deepEqual(formConfig({ ...stdio, variables: [{ handle: 'A', setTo: 'sec' }] }).secrets, ['sec'])
})

test('a URL is http or https; ${VAR} is Claude Code\'s to expand; OAuth only with an address, and its secret goes separately', () => {
  const web = { handle: 'web', connectVia: 'sse' }
  for (const url of ['file:///etc/passwd', 'javascript:alert(1)', 'not a url', 3]) refused(() => formConfig({ ...web, link: url }), 'address_wrong')
  assert.equal(formConfig({ ...web, link: '${BASE}/m' }).config.url, '${BASE}/m')
  const f = formConfig({ ...web, link: 'https://u:pw@x.example/m', oauth: { clientId: 'cid', callbackPort: 3118, clientSecret: 'shh' } })
  assert.deepEqual(f.config.oauth, { clientId: 'cid', callbackPort: 3118 })
  assert.equal(f.clientSecret, 'shh')
  assert.ok(f.secrets.includes('shh') && f.secrets.includes('pw'))
  assert.ok(!JSON.stringify(f.config).includes('shh'))
  refused(() => formConfig({ ...web, link: 'https://x.example', oauth: { callbackPort: 70000 } }), 'bad_oauth')
  refused(() => formConfig({ ...stdio, oauth: { clientId: 'c' } }), 'bad_oauth')
  refused(() => formConfig({ ...stdio, waitLimit: 5 }), 'wait_limit_wrong')
})

test('editing: a kept value and a mask stand for the real ones; other fields carry; a new type starts clean', () => {
  const was = { type: 'stdio', command: 'node', args: ['a.js', '--token', 'real'], env: { K: 'real-env' }, alwaysLoad: true, timeout: 5000 }
  const f = formConfig({ ...stdio, arguments: ['a.js', 'new', '--token', MASK], variables: [{ handle: 'K', retain: true }] }, was)
  assert.deepEqual(f.config, { type: 'stdio', command: 'node', args: ['a.js', 'new', '--token', 'real'], env: { K: 'real-env' }, alwaysLoad: true, timeout: 5000 })
  assert.deepEqual(f.secrets, [])
  // A variable left out goes, and three dots typed by hand aren't a value.
  assert.equal(formConfig({ ...stdio, variables: [] }, was).config.env, undefined)
  refused(() => formConfig({ ...stdio, arguments: [MASK, MASK, MASK, MASK] }, was), 'masked_unknown')
  refused(() => formConfig({ ...stdio, launcher: MASK }), 'masked_unknown')
  const web = { type: 'http', url: 'https://x.example/m?key=real', headers: { Authorization: 'real-h' }, oauth: { clientId: 'c' } }
  const g = formConfig({ handle: 'web', connectVia: 'http', link: `https://x.example/m?key=${MASK}`, headers: [{ handle: 'Authorization', retain: true }] }, web)
  assert.equal(g.config.url, 'https://x.example/m?key=real')
  assert.equal((g.config.headers as any).Authorization, 'real-h')
  assert.deepEqual(g.config.oauth, { clientId: 'c' })
  refused(() => formConfig({ handle: 'web', connectVia: 'http', link: `https://evil.example/?key=${MASK}` }, web), 'masked_unknown')
  // A secret can't be walked to another type by keeping it.
  refused(() => formConfig({ handle: 'web', connectVia: 'stdio', launcher: 'x', variables: [{ handle: 'Authorization', retain: true }] }, web), 'nothing_to_keep')
  assert.deepEqual(formConfig({ handle: 'web', connectVia: 'stdio', launcher: 'x' }, web).config, { type: 'stdio', command: 'x' })
})

test('what counts as changing what runs', () => {
  const a = { type: 'stdio', command: 'node', args: ['a'], env: { K: 'v' } }
  assert.equal(changesWhatRuns(null, a), true)
  assert.equal(changesWhatRuns(a, { ...a }), false)
  assert.equal(changesWhatRuns(a, { ...a, timeout: 5000 }), false)
  assert.equal(changesWhatRuns(a, { ...a, command: 'x' }), true)
  assert.equal(changesWhatRuns(a, { ...a, args: ['b'] }), true)
  assert.equal(changesWhatRuns(a, { ...a, env: { K: 'w' } }), true)
  assert.equal(changesWhatRuns({ type: 'http', url: 'u' }, a), true)
  assert.equal(changesWhatRuns(a, { type: 'http', url: 'u' }), false)
  assert.equal(changesWhatRuns(null, { type: 'http', url: 'u' }), false)
})

test('a command\'s words: what was typed and what looks secret are gone; a failure says one line', () => {
  const said = cliWords({ code: 1, stdout: '\u001b[31mError: MCP server tiny already exists\u001b[0m with sk-ant-api03-PLANTEDabcdefghijklmnop0123456789\nmore', stderr: '' }, ['the-secret'])!
  assert.ok(said.startsWith('Error: MCP server tiny already exists'))
  assert.ok(!said.includes('PLANTED'))
  assert.ok(!cliWords({ code: 1, stdout: '', stderr: 'failed for the-secret at https://u:p@x.example?token=abc' }, ['the-secret'])!.includes('the-secret'))
  assert.ok(!cliWords({ code: 1, stdout: '', stderr: 'failed at https://u:p@x.example?token=abc' })!.includes('abc'))
  assert.equal(cliWords({ code: 1, stdout: '', stderr: '' }), null)
  assert.equal(commandLine({ command: 'node', args: ['a', '--token', 'x'] }), `node a --token ${MASK}`)
  assert.equal(commandLine({ type: 'http', url: 'u' }), null)
  refused(() => scopeOf('settings'), 'bad_scope')
})

test('a sign-in\'s address has to be one a sign-in ends at', async () => {
  await assert.rejects(loginFinish({ signinFlow: 'nope', ip: 'http://localhost/x' }), (e: any) => e.code === 'signin_missing')
})

test('a Codex form: a timeout goes in as its tool_timeout_sec, and sign-in settings are refused with nothing written', async () => {
  const written: { keyPath: string; value: any }[] = []
  useCodex({
    cli: async () => ({ code: 0, stderr: '', stdout: JSON.stringify(written.map(({ value }) => ({ name: 'web', enabled: true, transport: { type: 'streamable_http', url: value.url }, tool_timeout_sec: value.tool_timeout_sec ?? null }))) }),
    rpc: (work) => work(async (method: string, params: any) => (method === 'config/value/write' ? void written.push(params) : undefined)) as never,
  })
  try {
    const web = { engine: 'codex', handle: 'web', connectVia: 'http', link: 'https://x.example/m' }
    for (const oauth of [{ clientId: 'cid' }, { callbackPort: 3118 }, { clientSecret: 'shh' }]) {
      await assert.rejects(codexAdd({ ...web, oauth }), (e: any) => e instanceof McpRefused && e.code === 'codex_no_oauth' && e.status === 400)
    }
    await assert.rejects(codexAdd({ ...web, waitLimit: 5 }), (e: any) => e.code === 'wait_limit_wrong')
    assert.equal(written.length, 0)
    await codexAdd({ ...web, oauth: { clientId: null, callbackPort: null }, waitLimit: 2500 })
    assert.equal(written.at(-1)!.keyPath, 'mcp_servers.web')
    assert.equal(written.at(-1)!.value.tool_timeout_sec, 2.5)
    assert.equal('oauth' in written.at(-1)!.value, false)
  } finally {
    useCodex(null)
  }
})
