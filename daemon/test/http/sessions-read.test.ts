// Read-only routes about a session, end to end over loopback.
import assert from 'node:assert/strict'
import { join } from 'node:path'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const NO_SESSION = { status: 404, code: 'chat_missing', message: 'That session no longer exists.' }
const UNSUPPORTED = { status: 409, code: 'engine_cannot', message: 'Codex sessions can’t do this.' }
const METHOD = { status: 405, code: 'wrong_verb', message: 'That isn’t how this is asked for.' }
const UNKNOWN = { status: 404, code: 'nothing_there', message: 'Unknown endpoint.' }

test('GET tool-servers: 401 before chat_missing, then chat_missing, not_claude, and 200 sessionMcp(workFolder)', async () => {
  assert.equal(err(await r.ask('GET', '/api/chats/nope/tool-servers')).code, 'not_signed')
  assert.deepEqual(err(await r.ask('GET', '/api/chats/nope/tool-servers', { as: 'p' })), NO_SESSION)
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual(err(await r.ask('GET', '/api/chats/cx/tool-servers', { as: 'p' })), { status: 409, code: 'not_claude', message: 'Codex keeps its MCP servers elsewhere.' })
  r.fake.addSession({ ref: 's1' })
  const ok = await r.ask('GET', '/api/chats/s1/tool-servers', { as: 'p' })
  assert.equal(ok.status, 200)
  assert.deepEqual(ok.body, { servers: [], cwd: r.fake.dir })
  assert.equal(ok.headers['content-type'], 'application/json; charset=utf-8')
  // another method isn't this route's
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/tool-servers', { as: 'p' })), UNKNOWN)
})

test('tool-servers connected: GET with recheck, GET tool-list with handle, POST acts and broadcasts, other methods fall through', async () => {
  const live = await r.ask('GET', '/api/chats/s1/tool-servers/connected?recheck=1', { as: 'p' })
  assert.deepEqual(live.body, { live: true })
  await r.ask('GET', '/api/chats/s1/tool-servers/connected?recheck=true', { as: 'p' })
  assert.deepEqual(r.fake.of('sessionMcpLive'), [['s1', { fresh: true }], ['s1', { fresh: false }]])
  const tools = await r.ask('GET', '/api/chats/s1/tool-servers/connected/tool-list?handle=github', { as: 'p' })
  assert.deepEqual(tools.body, { tools: [], name: 'github' })
  await r.ask('GET', '/api/chats/s1/tool-servers/connected/tool-list', { as: 'p' })
  assert.deepEqual(r.fake.of('sessionMcpTools')[1], ['s1', ''])
  r.fake.set('sessionMcpAct', async () => ({ response: { engine: 'codex' }, connections: ['a'] }))
  const act = await r.ask('POST', '/api/chats/s1/tool-servers/connected', { as: 'p', body: { intent: 'switch_off', handle: 'a' } })
  assert.deepEqual(act.body, { response: { engine: 'codex' }, connections: ['a'] })
  assert.deepEqual(r.fake.of('sessionMcpAct'), [['s1', 'switch_off', 'a']])
  assert.deepEqual(r.fake.of('broadcast'), [[{ topic: 'preferences.changed', engine: 'codex' }]])
  assert.deepEqual(err(await r.ask('PUT', '/api/chats/s1/tool-servers/connected', { as: 'p' })), UNKNOWN)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/tool-servers/connected/tool-list', { as: 'p' })), UNKNOWN)
})

test('workers: chat_missing, 200 listAgents', async () => {
  assert.deepEqual(err(await r.ask('GET', '/api/chats/x/workers')), NO_SESSION)
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/workers')).body, { agents: [], id: 's1' })
})

test('worker posts: chat_missing first, most defaults and bounds, fromMark, engine_missing words', async () => {
  // no_session before the id is even looked at
  assert.deepEqual(err(await r.ask('GET', '/api/chats/x/workers/..%2Fz/posts')), NO_SESSION)
  r.fake.addSession({ ref: 's1' })
  const limits: [string, number][] = [['', 200], ['?most=abc', 200], ['?most=0', 200], ['?most=-4', 1], ['?most=5000', 1000], ['?most=50', 50], ['?limit=50', 200]]
  for (const [qs] of limits) await r.ask('GET', `/api/chats/s1/workers/ab12/posts${qs}`)
  assert.deepEqual(r.fake.of('agentEvents').map(a => a[2]), limits.map(l => l[1]))
  assert.deepEqual(r.fake.of('agentEvents')[0], ['s1', 'ab12', 200, null])
  r.fake.set('agentEvents', () => null)
  assert.deepEqual(err(await r.ask('GET', '/api/chats/s1/workers/ab12/posts')), { status: 404, code: 'engine_missing', message: 'That agent’s transcript isn’t on the Mac.' })
  r.fake.set('machine', 'server')
  assert.equal(err(await r.ask('GET', '/api/chats/s1/workers/ab12/posts')).message, 'That agent’s transcript isn’t on the server.')
})

test('spend: Codex usage, the 1M model from the record or the saved record, else the record’s', async () => {
  assert.deepEqual(err(await r.ask('GET', '/api/chats/x/spend')), NO_SESSION)
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual((await r.ask('GET', '/api/chats/cx/spend')).body, { spend: { codex: 'cx' } })
  r.fake.addSession({ ref: 's1', llm: 'claude-x' })
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/spend')).body, { spend: { llm: 'claude-x' } })
  r.fake.set('getManagedModel', () => 'claude-x[1M]')
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/spend')).body, { spend: { llm: 'claude-x[1M]' } })
  r.fake.sessions.get('s1')!.llm = 'opus[1m]'
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/spend')).body, { spend: { llm: 'opus[1m]' } })
})

test('checklist: todosOf or the empty answer', async () => {
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/checklist')).body, { checklist: [], revisedTime: null })
  r.fake.set('todosOf', () => ({ checklist: [{ ref: 'a' }], revisedTime: 5 }))
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/checklist')).body, { checklist: [{ ref: 'a' }], revisedTime: 5 })
})

test('go-back: Codex refused, postRef required, rewindTo with sharedTerminals', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/cx/go-back', { body: { postRef: 'e1' } })), UNSUPPORTED)
  r.fake.addSession({ ref: 's1' })
  const noMsg = { status: 400, code: 'sentence_missing', message: 'Say which message to go back to.' }
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/go-back')), noMsg)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/go-back', { body: { postRef: '' } })), noMsg)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/go-back', { body: { postRef: 7 } })), noMsg)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/go-back', { body: { eventId: 'e1' } })), noMsg)
  r.fake.set('sharedTerminals', async () => false)
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/go-back', { body: { postRef: 'e1' } })).body, { rewound: 'e1', shared: false })
})

test('spend, checklist, go-back: any other method is 405 (after chat_missing)', async () => {
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/spend')), METHOD)
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1/checklist')), METHOD)
  assert.deepEqual(err(await r.ask('GET', '/api/chats/s1/go-back')), METHOD)
  assert.deepEqual(err(await r.ask('PUT', '/api/chats/x/spend')), NO_SESSION)
})

test('git-status: files written by the session’s own tools, resolved against its folder; patch', async () => {
  assert.deepEqual(err(await r.ask('GET', '/api/chats/x/git-status')), NO_SESSION)
  r.fake.addSession({ ref: 's1' })
  r.fake.evs.set('s1', [
    { ref: '1', category: 'call', handle: 'Edit', toolArgs: { file_path: 'src/a.ts' } },
    { ref: '2', category: 'call', handle: 'Read', toolArgs: { file_path: 'src/read.ts' } },
    { ref: '3', category: 'call', handle: 'Write', toolArgs: { file_path: '/abs/b.ts' } },
    { ref: '4', category: 'assistant', handle: 'Edit', toolArgs: { file_path: 'not-a-tool.ts' } },
    { ref: '5', category: 'call', handle: 'Bash', toolArgs: { command: 'ls' } },
    { ref: '6', category: 'call', handle: 'Edit', toolArgs: { file_path: 'src/a.ts' } },
    { ref: '7', category: 'tool', handle: 'Edit', toolArgs: { file_path: 'old-word.ts' } },
  ])
  const res = await r.ask('GET', '/api/chats/s1/git-status?everything=1')
  assert.deepEqual(res.body, { gitStatus: { wrote: [join(r.fake.dir, 'src/a.ts'), '/abs/b.ts'], all: true } })
  assert.equal((await r.ask('GET', '/api/chats/s1/git-status')).body.gitStatus.all, false)
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/git-status/patch?location=src%2Fa.ts')).body, { diff: 'src/a.ts' })
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/git-status/patch')).body, { diff: '' })
  assert.deepEqual(err(await r.ask('GET', '/api/chats/x/git-status/patch')), NO_SESSION)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/git-status')), UNKNOWN)
})

test('rules-in-force: chat_missing, Codex refused', async () => {
  assert.deepEqual(err(await r.ask('GET', '/api/chats/x/rules-in-force')), NO_SESSION)
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual(err(await r.ask('GET', '/api/chats/cx/rules-in-force')), UNSUPPORTED)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/cx/rules-in-force')), UNKNOWN)
})

test('aside: GET aside, POST inquiry as text', async () => {
  assert.deepEqual(err(await r.ask('GET', '/api/chats/x/aside')), NO_SESSION)
  r.fake.addSession({ ref: 's1' })
  r.fake.set('asideOf', () => ({ q: 'why' }))
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/aside')).body, { aside: { q: 'why' } })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/aside', { body: { inquiry: 'how?' } })).body, { aside: { question: 'how?' } })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/aside')).body, { aside: { question: '' } })
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1/aside')), UNKNOWN)
})

test('host errors pass through unchanged, extra included', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('askAside', async () => { throw new HostRefusal(429, 'busy_aside', 'One at a time.', { retryIn: 3 }) })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/aside', { body: { inquiry: 'q' } })), { status: 429, code: 'busy_aside', message: 'One at a time.', retryIn: 3 })
})

test('a bad JSON body is the kit’s refusal', async () => {
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/aside', { raw: '{nope' })), { status: 400, code: 'bad_json', message: 'That request was not valid JSON.' })
})

test('paths that aren’t this piece’s resolve false', async () => {
  r.fake.addSession({ ref: 's1' })
  for (const [m, p] of [['GET', '/api/chats/s1'], ['GET', '/api/chats/s1/unknown'], ['GET', '/api/chats/s%201/workers'], ['GET', '/api/other'], ['POST', '/api/chats/s1/'], ['GET', '/api/permits/a1'], ['GET', '/api/background-jobs/relaunch'], ['POST', '/api/chats/s1/say']] as const) {
    assert.deepEqual(err(await r.ask(m, p)), UNKNOWN, `${m} ${p}`)
  }
})
