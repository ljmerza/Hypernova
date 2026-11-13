// Read-only routes about a session, end to end over loopback.
import assert from 'node:assert/strict'
import { join } from 'node:path'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const NO_SESSION = { status: 404, code: 'no_session', message: 'That session no longer exists.' }
const UNSUPPORTED = { status: 409, code: 'unsupported_for_agent', message: 'Codex sessions can’t do this.' }
const METHOD = { status: 405, code: 'method', message: 'That isn’t how this is asked for.' }
const UNKNOWN = { status: 404, code: 'not_found', message: 'Unknown endpoint.' }

test('GET mcp: 401 before no_session, then no_session, not_claude, and 200 sessionMcp(cwd)', async () => {
  assert.equal(err(await r.ask('GET', '/v1/sessions/nope/mcp')).code, 'unauthorized')
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/nope/mcp', { as: 'p' })), NO_SESSION)
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/cx/mcp', { as: 'p' })), { status: 409, code: 'not_claude', message: 'Codex keeps its MCP servers elsewhere.' })
  r.fake.addSession({ id: 's1' })
  const ok = await r.ask('GET', '/v1/sessions/s1/mcp', { as: 'p' })
  assert.equal(ok.status, 200)
  assert.deepEqual(ok.body, { servers: [], cwd: r.fake.dir })
  assert.equal(ok.headers['content-type'], 'application/json; charset=utf-8')
  // another method isn't this route's
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/mcp', { as: 'p' })), UNKNOWN)
})

test('mcp live: GET with fresh, GET tools with name, POST acts and broadcasts, other methods fall through', async () => {
  const live = await r.ask('GET', '/v1/sessions/s1/mcp/live?fresh=1', { as: 'p' })
  assert.deepEqual(live.body, { live: true })
  await r.ask('GET', '/v1/sessions/s1/mcp/live?fresh=true', { as: 'p' })
  assert.deepEqual(r.fake.of('sessionMcpLive'), [['s1', { fresh: true }], ['s1', { fresh: false }]])
  const tools = await r.ask('GET', '/v1/sessions/s1/mcp/live/tools?name=github', { as: 'p' })
  assert.deepEqual(tools.body, { tools: [], name: 'github' })
  await r.ask('GET', '/v1/sessions/s1/mcp/live/tools', { as: 'p' })
  assert.deepEqual(r.fake.of('sessionMcpTools')[1], ['s1', ''])
  r.fake.set('sessionMcpAct', async () => ({ reply: { agent: 'codex' }, servers: ['a'] }))
  const act = await r.ask('POST', '/v1/sessions/s1/mcp/live', { as: 'p', body: { action: 'disable', name: 'a' } })
  assert.deepEqual(act.body, { reply: { agent: 'codex' }, servers: ['a'] })
  assert.deepEqual(r.fake.of('broadcast'), [[{ t: 'agent_settings', agent: 'codex' }]])
  assert.deepEqual(err(await r.ask('PUT', '/v1/sessions/s1/mcp/live', { as: 'p' })), UNKNOWN)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/mcp/live/tools', { as: 'p' })), UNKNOWN)
})

test('agents: no_session, 200 listAgents', async () => {
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/x/agents')), NO_SESSION)
  r.fake.addSession({ id: 's1' })
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/agents')).body, { agents: [], id: 's1' })
})

test('agent events: no_session first, limit defaults and bounds, after, no_agent words', async () => {
  // no_session before the id is even looked at
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/x/agents/..%2Fz/events')), NO_SESSION)
  r.fake.addSession({ id: 's1' })
  const limits: [string, number][] = [['', 200], ['?limit=abc', 200], ['?limit=0', 200], ['?limit=-4', 1], ['?limit=5000', 1000], ['?limit=50', 50]]
  for (const [qs] of limits) await r.ask('GET', `/v1/sessions/s1/agents/ab12/events${qs}`)
  assert.deepEqual(r.fake.of('agentEvents').map(a => a[2]), limits.map(l => l[1]))
  assert.deepEqual(r.fake.of('agentEvents')[0], ['s1', 'ab12', 200, null])
  r.fake.set('agentEvents', () => null)
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/s1/agents/ab12/events')), { status: 404, code: 'no_agent', message: 'That agent’s transcript isn’t on the Mac.' })
  r.fake.set('machine', 'server')
  assert.equal(err(await r.ask('GET', '/v1/sessions/s1/agents/ab12/events')).message, 'That agent’s transcript isn’t on the server.')
})

test('usage: Codex usage, the 1M model from the record or the saved record, else the record’s', async () => {
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/x/usage')), NO_SESSION)
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual((await r.ask('GET', '/v1/sessions/cx/usage')).body, { usage: { codex: 'cx' } })
  r.fake.addSession({ id: 's1', model: 'claude-x' })
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/usage')).body, { usage: { model: 'claude-x' } })
  r.fake.set('getManagedModel', () => 'claude-x[1M]')
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/usage')).body, { usage: { model: 'claude-x[1M]' } })
  r.fake.sessions.get('s1')!.model = 'opus[1m]'
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/usage')).body, { usage: { model: 'opus[1m]' } })
})

test('todos: todosOf or the empty answer', async () => {
  r.fake.addSession({ id: 's1' })
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/todos')).body, { todos: [], updatedAt: null })
  r.fake.set('todosOf', () => ({ todos: [{ t: 'a' }], updatedAt: 5 }))
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/todos')).body, { todos: [{ t: 'a' }], updatedAt: 5 })
})

test('rewind: Codex refused, eventId required, rewindTo with sharedTerminals', async () => {
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/cx/rewind', { body: { eventId: 'e1' } })), UNSUPPORTED)
  r.fake.addSession({ id: 's1' })
  const noMsg = { status: 400, code: 'no_message', message: 'Say which message to go back to.' }
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/rewind')), noMsg)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/rewind', { body: { eventId: '' } })), noMsg)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/rewind', { body: { eventId: 7 } })), noMsg)
  r.fake.set('sharedTerminals', async () => false)
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/rewind', { body: { eventId: 'e1' } })).body, { rewound: 'e1', shared: false })
})

test('usage, todos, rewind: any other method is 405 (after no_session)', async () => {
  r.fake.addSession({ id: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/usage')), METHOD)
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1/todos')), METHOD)
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/s1/rewind')), METHOD)
  assert.deepEqual(err(await r.ask('PUT', '/v1/sessions/x/usage')), NO_SESSION)
})

test('changes: files written by the session’s own tools, resolved against its folder; diff', async () => {
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/x/changes')), NO_SESSION)
  r.fake.addSession({ id: 's1' })
  r.fake.evs.set('s1', [
    { id: '1', kind: 'tool', name: 'Edit', input: { file_path: 'src/a.ts' } },
    { id: '2', kind: 'tool', name: 'Read', input: { file_path: 'src/read.ts' } },
    { id: '3', kind: 'tool', name: 'Write', input: { file_path: '/abs/b.ts' } },
    { id: '4', kind: 'text', name: 'Edit', input: { file_path: 'not-a-tool.ts' } },
    { id: '5', kind: 'tool', name: 'Bash', input: { command: 'ls' } },
    { id: '6', kind: 'tool', name: 'Edit', input: { file_path: 'src/a.ts' } },
  ])
  const res = await r.ask('GET', '/v1/sessions/s1/changes?all=1')
  assert.deepEqual(res.body, { changes: { wrote: [join(r.fake.dir, 'src/a.ts'), '/abs/b.ts'], all: true } })
  assert.equal((await r.ask('GET', '/v1/sessions/s1/changes')).body.changes.all, false)
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/changes/diff?path=src%2Fa.ts')).body, { diff: 'src/a.ts' })
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/changes/diff')).body, { diff: '' })
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/x/changes/diff')), NO_SESSION)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/changes')), UNKNOWN)
})

test('permissions: no_session, Codex refused', async () => {
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/x/permissions')), NO_SESSION)
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/cx/permissions')), UNSUPPORTED)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/cx/permissions')), UNKNOWN)
})

test('btw: GET aside, POST question as text', async () => {
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/x/btw')), NO_SESSION)
  r.fake.addSession({ id: 's1' })
  r.fake.set('asideOf', () => ({ q: 'why' }))
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/btw')).body, { aside: { q: 'why' } })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/btw', { body: { question: 'how?' } })).body, { aside: { question: 'how?' } })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/btw')).body, { aside: { question: '' } })
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1/btw')), UNKNOWN)
})

test('host errors pass through unchanged, extra included', async () => {
  r.fake.addSession({ id: 's1' })
  r.fake.set('askAside', async () => { throw new HostRefusal(429, 'busy_aside', 'One at a time.', { retryIn: 3 }) })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/btw', { body: { question: 'q' } })), { status: 429, code: 'busy_aside', message: 'One at a time.', retryIn: 3 })
})

test('a bad JSON body is the kit’s refusal', async () => {
  r.fake.addSession({ id: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/btw', { raw: '{nope' })), { status: 400, code: 'bad_json', message: 'That request was not valid JSON.' })
})

test('paths that aren’t this piece’s resolve false', async () => {
  r.fake.addSession({ id: 's1' })
  for (const [m, p] of [['GET', '/v1/sessions/s1'], ['GET', '/v1/sessions/s1/unknown'], ['GET', '/v1/sessions/s%201/agents'], ['GET', '/v1/other'], ['POST', '/v1/sessions/s1/'], ['GET', '/v1/approvals/a1'], ['GET', '/v1/jobs/respawn']] as const) {
    assert.deepEqual(err(await r.ask(m, p)), UNKNOWN, `${m} ${p}`)
  }
})
