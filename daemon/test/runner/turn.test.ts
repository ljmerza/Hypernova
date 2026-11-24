import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, setup, settle } from './support.ts'

test('a new conversation: sessionId, no resume; the exact options', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1', { cwd: '/proj', permissionMode: 'acceptEdits' })
  runner.sendPrompt('s1', 'hi')
  await settle(runner.isRunning, 's1')
  const o = fq.calls[0]!.options
  assert.equal(o.cwd, '/proj')
  assert.equal(o.sessionId, 's1')
  assert.ok(!('resume' in o) && !('forkSession' in o) && !('extraArgs' in o) && !('effort' in o) && !('systemPrompt' in o))
  assert.ok('model' in o)
  assert.equal(o.model, undefined)
  assert.equal(o.permissionMode, 'acceptEdits')
  assert.equal(o.allowDangerouslySkipPermissions, true)
  assert.deepEqual(o.settingSources, ['user', 'project', 'local'])
  assert.equal(o.includePartialMessages, true)
  assert.equal(o.pathToClaudeCodeExecutable, host.program)
  assert.ok(o.abortController instanceof AbortController)
  assert.equal(typeof o.canUseTool, 'function')
  assert.deepEqual(o.env, { PATH: '/usr/bin', HOME: host.env.HOME, PROVIDER: 'anthropic', HYPERNOVA_MANAGED: '1' })
  // trace
  assert.equal(host.traces.length, 1)
  assert.equal(host.traces[0]!.program, host.program)
  assert.deepEqual(host.traces[0]!.fields, { via: 'sdk', session: 's1', mode: 'acceptEdits', prompt: 'hi' })
  assert.deepEqual(host.traces[0]!.ends, [0])
  // stderr
  o.stderr('  ' + 'x'.repeat(600) + '\n')
  const line = host.of('log').at(-1)!
  assert.equal(line[0], '[claude]')
  assert.equal(line[1], 's1')
  assert.equal(line[2], 'x'.repeat(500))
})

test('an existing transcript resumes; model, effort and context when set; root blocks bypass', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 'session-long-id', { model: 'sonnet', effort: 'high', context: 'from codex' })
  host.existing.add(host.sessions.get('session-long-id')!.transcriptPath)
  host.rootBlocked = true
  runner.sendPrompt('session-long-id', 'hi')
  await settle(runner.isRunning, 'session-long-id')
  const o = fq.calls[0]!.options
  assert.equal(o.resume, 'session-long-id')
  assert.ok(!('sessionId' in o) && !('forkSession' in o))
  assert.equal(o.model, 'sonnet')
  assert.equal(o.effort, 'high')
  assert.deepEqual(o.systemPrompt, { type: 'preset', preset: 'claude_code', append: 'from codex' })
  assert.equal(o.allowDangerouslySkipPermissions, false)
  o.stderr('oops')
  assert.deepEqual(host.of('log').at(-1), ['[claude]', 'session-', 'oops'])
})

test('the provider environment goes through childEnv', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1', { providerId: 'or' })
  runner.sendPrompt('s1', 'hi')
  await settle(runner.isRunning, 's1')
  const env = fq.calls[0]!.options.env
  assert.equal(env.ANTHROPIC_BASE_URL, 'https://openrouter.example')
  assert.equal(env.PROVIDER, 'or')
  assert.equal(env.HYPERNOVA_MANAGED, '1')
  assert.ok(!('CLAUDECODE' in env) && !('ANTHROPIC_MODEL' in env) && !('EMPTY' in env))
})

test('approved MCP only: extraArgs with settings and strict as null; "{}" left out', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1', { approvedMcpOnly: true, cwd: '/mcp' })
  runner.sendPrompt('s1', 'one')
  await settle(runner.isRunning, 's1')
  assert.deepEqual(host.of('approvedMcp'), [['/mcp']])
  assert.deepEqual(fq.calls[0]!.options.extraArgs, { settings: '{"mcpServers":{}}', 'strict-mcp-config': null })
  host.mcp = { settings: '{}', strict: true }
  runner.sendPrompt('s1', 'two')
  await settle(runner.isRunning, 's1')
  assert.deepEqual(fq.calls[1]!.options.extraArgs, { 'strict-mcp-config': null })
  host.mcp = { settings: '{}', strict: false }
  runner.sendPrompt('s1', 'three')
  await settle(runner.isRunning, 's1')
  assert.deepEqual(fq.calls[2]!.options.extraArgs, {})
})

test('no Claude Code: the error notice, state error, query never called; the next prompt still runs', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  host.claudePath = null
  runner.sendPrompt('s1', 'a')
  runner.sendPrompt('s1', 'b')
  await settle(runner.isRunning, 's1')
  assert.deepEqual(host.of('notice').map((n) => n.slice(1)), [
    ['Claude Code stopped with an error: Claude Code is not installed on this server', 'error'],
    ['Claude Code stopped with an error: Claude Code is not installed on this server', 'error'],
  ])
  assert.equal(host.sessions.get('s1')!.state, 'error')
  assert.equal(fq.calls.length, 0)
  assert.ok(host.of('log').some((l) => l.includes('s1')))
})

test('an unknown session: unknown session', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  runner.sendPrompt('ghost', 'a')
  await settle(runner.isRunning, 'ghost')
  assert.deepEqual(host.of('notice'), [['ghost', 'Claude Code stopped with an error: unknown session', 'error']])
  assert.equal(fq.calls.length, 0)
  // a record without a live session is unknown too
  host.managed.set('half', { id: 'half', cwd: '/', providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 0 })
  const real = host.getSession
  host.getSession = (id: string) => (id === 'half' ? undefined : real(id))
  runner.sendPrompt('half', 'a')
  await settle(runner.isRunning, 'half')
  assert.deepEqual(host.of('notice').at(-1), ['half', 'Claude Code stopped with an error: unknown session', 'error'])
})

test('a deleted provider: user event, Not sent notice with blocker, setBlocked, idle, query never called', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1', { providerId: 'gone' })
  runner.sendPrompt('s1', 'hi')
  await settle(runner.isRunning, 's1')
  const evs = host.events('s1')
  assert.equal(evs[0]!.kind, 'user')
  const n = evs[1]!
  assert.match(n.id, /^e:/)
  assert.deepEqual({ ...n, id: 'x' }, { id: 'x', kind: 'notice', ts: evs[0]!.ts, text: 'Not sent. This provider was removed.', tone: 'error', blocker: 'provider' })
  assert.deepEqual(host.of('setBlocked'), [['s1', { kind: 'provider', text: 'This provider was removed.', resetsAt: null, autoResumeAt: null }, evs[0]!.ts]])
  assert.deepEqual(host.of('setState').at(-1), ['s1', 'idle', null])
  assert.equal(host.of('loadQuery').length, 0)
  assert.equal(fq.calls.length, 0)
  assert.equal(host.of('notice').length, 0)
})

test('the SDK missing (agent_kit_absent): Not sent with its message, idle, query never called; other load errors fail the turn', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 'abcdefghijk')
  host.sdkError = Object.assign(new Error('The Agent SDK is not installed.'), { code: 'agent_kit_absent', cause: 'ENOENT' })
  runner.sendPrompt('abcdefghijk', 'hi')
  await settle(runner.isRunning, 'abcdefghijk')
  const n = host.events('abcdefghijk').find((e) => e.kind === 'notice')!
  assert.equal(n.text, 'Not sent. The Agent SDK is not installed.')
  assert.equal(n.tone, 'error')
  assert.ok(!('blocker' in n))
  assert.deepEqual(host.of('setState').at(-1), ['abcdefghijk', 'idle', null])
  const log = host.of('log').find((l) => l.includes('abcdefgh'))!
  assert.ok(log.includes('ENOENT'))
  assert.equal(fq.calls.length, 0)
  assert.equal(host.traces.length, 0)

  host.sdkError = new Error('load broke')
  runner.sendPrompt('abcdefghijk', 'again')
  await settle(runner.isRunning, 'abcdefghijk')
  assert.deepEqual(host.of('notice').at(-1), ['abcdefghijk', 'Claude Code stopped with an error: load broke', 'error'])
  assert.equal(host.sessions.get('abcdefghijk')!.state, 'error')
})

test('Change 2: agent_kit_absent behaves as sdk_missing did; sdk_missing is now an ordinary load error', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 'abcdefghijk')
  host.sdkError = Object.assign(new Error('No kit.'), { code: 'agent_kit_absent', cause: 'ENOENT' })
  runner.sendPrompt('abcdefghijk', 'hi')
  await settle(runner.isRunning, 'abcdefghijk')
  const evs = host.events('abcdefghijk')
  assert.equal(evs[0]!.kind, 'user')
  const n = evs[1]!
  assert.match(n.id, /^e:/)
  assert.deepEqual({ ...n, id: 'x' }, { id: 'x', kind: 'notice', ts: evs[0]!.ts, text: 'Not sent. No kit.', tone: 'error' })
  assert.equal(evs.length, 2)
  assert.deepEqual(host.of('log'), [['[sdk]', 'abcdefgh', 'prompt not sent: the Agent SDK is not installed', 'ENOENT']])
  assert.deepEqual(host.of('setState').at(-1), ['abcdefghijk', 'idle', null])
  assert.equal(host.of('notice').length, 0)
  assert.equal(host.of('setBlocked').length, 0)
  assert.equal(fq.calls.length, 0)
  assert.equal(host.traces.length, 0)

  // Without a cause, the log line has no cause.
  host.sdkError = Object.assign(new Error('No kit.'), { code: 'agent_kit_absent' })
  runner.sendPrompt('abcdefghijk', 'again')
  await settle(runner.isRunning, 'abcdefghijk')
  assert.deepEqual(host.of('log').at(-1), ['[sdk]', 'abcdefgh', 'prompt not sent: the Agent SDK is not installed'])
  assert.deepEqual(host.of('setState').at(-1), ['abcdefghijk', 'idle', null])

  // The old name no longer means anything: the turn fails like any other load error.
  host.sdkError = Object.assign(new Error('Old code.'), { code: 'sdk_missing', cause: 'ENOENT' })
  const before = host.events('abcdefghijk').length
  runner.sendPrompt('abcdefghijk', 'third')
  await settle(runner.isRunning, 'abcdefghijk')
  assert.ok(!host.events('abcdefghijk').slice(before).some((e) => e.kind === 'notice' && e.text === 'Not sent. Old code.'))
  assert.deepEqual(host.of('notice').at(-1), ['abcdefghijk', 'Claude Code stopped with an error: Old code.', 'error'])
  assert.equal(host.sessions.get('abcdefghijk')!.state, 'error')
  assert.equal(host.of('log').filter((l) => l.includes('prompt not sent: the Agent SDK is not installed')).length, 2)
  assert.equal(fq.calls.length, 0)
})
