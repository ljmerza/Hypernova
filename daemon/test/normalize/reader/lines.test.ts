// Part 5: reading lines.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeReader, J, ts, at, user, assistant, qop } from './ports.ts'

test('openState: fields in order, no popCatch', () => {
  const { r } = makeReader()
  const st = r.openState()
  assert.deepEqual(Object.keys(st), ['events', 'byId', 'changed', 'dropped', 'title', 'firstPrompt', 'lastText', 'model', 'modelAt', 'queue', 'queueChanged', 'absorbed', 'claim', 'claimRewritten', 'links', 'turnAt', 'builtIn', 'movedAt', 'builtInBefore', 'blocker', 'account'])
  assert.equal(J(st), J({ events: [], byId: {}, changed: {}, dropped: [], title: null, firstPrompt: null, lastText: null, model: null, modelAt: 0, queue: [], queueChanged: false, absorbed: {}, claim: null, claimRewritten: null, links: [], turnAt: 0, builtIn: true, movedAt: 0, builtInBefore: true, blocker: null, account: [] }))
  assert.ok(st.byId instanceof Map && st.changed instanceof Set && st.absorbed instanceof Map)
  assert.equal('popCatch' in st, false)
})

test('titles', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, { type: 'ai-title', aiTitle: 'AI one' })
  assert.equal(st.title, 'AI one')
  r.readLine(st, { type: 'ai-title', aiTitle: 'AI two' })
  assert.equal(st.title, 'AI one')
  r.readLine(st, { type: 'custom-title', customTitle: 'Mine' })
  assert.equal(st.title, 'Mine')
  r.readLine(st, { type: 'custom-title', customTitle: '' })
  r.readLine(st, { type: 'ai-title', aiTitle: 'AI three' })
  assert.equal(st.title, 'Mine')
  const st2 = r.openState()
  r.readLine(st2, { type: 'ai-title', aiTitle: '' })
  assert.equal(st2.title, null)
})

test('system: compaction, meta, local commands', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, { type: 'system', subtype: 'compact_boundary', uuid: 's1', timestamp: ts(1) })
  r.readLine(st, { type: 'system', subtype: 'compact_boundary', timestamp: ts(2) })
  assert.equal(J(st.events), J([
    { id: 's1', kind: 'notice', ts: at(1), text: 'Conversation compacted', tone: 'info' },
    { id: `c:${at(2)}`, kind: 'notice', ts: at(2), text: 'Conversation compacted', tone: 'info' },
  ]))
  r.readLine(st, { type: 'system', subtype: 'local_command', isMeta: true, uuid: 's3', content: '<command-name>/x</command-name>', timestamp: ts(3) })
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 's4', content: ['<command-name>/x</command-name>'], timestamp: ts(3) })
  assert.equal(st.events.length, 2)
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 's5', parentUuid: 'p0', content: '<command-name>/model</command-name><command-args>haiku</command-args>', timestamp: ts(4) })
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 's6', parentUuid: 's5', content: '<local-command-stdout>Set model to Haiku 9 (claude-haiku-9)</local-command-stdout>', timestamp: ts(5) })
  r.readLine(st, { type: 'system', subtype: 'local_command', parentUuid: 7, content: '<local-command-stdout>Login successful</local-command-stdout>', timestamp: ts(6) })
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 's8', content: 'just words', timestamp: ts(7) })
  assert.equal(J(st.events.slice(2)), J([
    { id: 's5', kind: 'user', ts: at(4), text: '/model haiku', command: { name: '/model', args: 'haiku', kind: 'local' } },
    { id: 's6', kind: 'notice', ts: at(5), text: 'Set model to Haiku 9 (claude-haiku-9)', tone: 'info', command: 's5' },
    { id: `u:${at(6)}`, kind: 'notice', ts: at(6), text: 'Login successful', tone: 'info' },
  ]))
  assert.equal(st.model, 'claude-haiku-9')
  assert.equal(st.modelAt, at(5))
  assert.equal(J(st.account), J([{ kind: 'login', at: at(6) }]))
  assert.equal(r.derivedTitle(st), '/model haiku') // the first command's title
})

test('system: informational lines, limit notices applied to blockers', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'warning', uuid: 'i1', content: '\x1b[33m  Disk nearly full \x1b[0m', timestamp: ts(1) })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'error', content: 'Broken', timestamp: ts(2) })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'warning', content: '   ', timestamp: ts(3) })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', content: 'just a notice', timestamp: ts(3) })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'info', content: 'LIMIT reset', timestamp: ts(3) })
  r.readLine(st, { type: 'system', subtype: 'other', content: 'x', timestamp: ts(3) })
  assert.equal(J(st.events), J([
    { id: 'i1', kind: 'notice', ts: at(1), text: 'Disk nearly full', tone: 'warn' },
    { id: `i:${at(2)}`, kind: 'notice', ts: at(2), text: 'Broken', tone: 'error' },
  ]))
  assert.deepEqual(st.account, [])
  // a limit blocker from an API error
  r.readLine(st, assistant('e1', null, 10, 'm1', [{ type: 'text', text: 'You reached your usage limit' }], { isApiErrorMessage: true }))
  assert.equal(J(st.blocker), J({ id: 'e1', at: at(10), blocked: { kind: 'limit', text: 'You hit the limit', resetsAt: 5_000_000, autoResumeAt: null } }))
  const before = st.blocker
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'warning', uuid: 'i2', content: 'LIMIT armed at 7', timestamp: ts(11) })
  assert.equal(J(st.events.at(-1)), J({ id: 'i2', kind: 'notice', ts: at(11), text: 'Will resume by itself', tone: 'warn' }))
  assert.equal(J(st.blocker), J({ id: 'e1', at: at(10), blocked: { kind: 'limit', text: 'You hit the limit', resetsAt: 5_000_000, autoResumeAt: 7_000_000 } }))
  assert.notEqual(st.blocker, before) // a copy
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', uuid: 'i3', content: 'LIMIT armed', timestamp: ts(12) })
  assert.equal(J(st.events.at(-1)), J({ id: 'i3', kind: 'notice', ts: at(12), text: 'Will resume by itself', tone: 'info' }))
  assert.equal(st.blocker!.blocked.autoResumeAt, 5_000_000) // armed without a moment: the reset time
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'error', content: 'LIMIT off', timestamp: ts(13) })
  assert.equal(st.blocker!.blocked.autoResumeAt, null)
  assert.equal((st.events.at(-1) as any).tone, 'error')
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', content: 'LIMIT reset', timestamp: ts(14) })
  assert.equal(st.blocker, null)
  assert.equal(J(st.account.map((n: any) => n.kind === 'notice' ? n.notice.kind : n.kind)), J(['blocker', 'armed', 'armed', 'off', 'reset']))
  assert.equal(J(st.account[1]), J({ kind: 'notice', at: at(11), notice: { kind: 'armed', autoResumeAt: 7_000_000, text: 'Will resume by itself' } }))
  // other blockers aren't touched by limit notices
  r.readLine(st, assistant('e2', null, 15, 'm2', [{ type: 'text', text: 'you are logged out' }], { isApiErrorMessage: true }))
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', content: 'LIMIT reset', timestamp: ts(16) })
  assert.equal(st.blocker!.blocked.kind, 'logged_out')
  // a login clears it
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 'L', content: '<local-command-stdout>Login successful for x@y</local-command-stdout>', timestamp: ts(17) })
  assert.equal(st.blocker, null)
})

test('API errors: facts given, notices, blockers, built in before and after a move', () => {
  const { r, ports } = makeReader()
  const st = r.openState()
  st.builtIn = false
  st.builtInBefore = true
  st.movedAt = at(10)
  r.readLine(st, { type: 'assistant', isApiErrorMessage: true, uuid: 'x1', timestamp: ts(5), error: 'rate_limit', apiError: { a: 1 }, apiErrorStatus: 429, apiErrorParams: { rate_limit_info: { r: 2 } }, apiErrorIsTransient: false, message: { id: 'mx', content: [{ type: 'text', text: '  usage limit hit ' }] } })
  assert.equal(J(ports.errorFacts[0]), J({ error: 'rate_limit', apiError: { a: 1 }, status: 429, text: '  usage limit hit ', rateLimitInfo: { r: 2 }, transient: false, builtIn: true, at: at(5) }))
  // before movedAt: inherited, so no blocker and no account note
  assert.equal(st.blocker, null)
  assert.deepEqual(st.account, [])
  assert.equal(J(st.events[0]), J({ id: 'x1', kind: 'notice', ts: at(5), text: 'usage limit hit', tone: 'error', blocker: 'limit' }))
  r.readLine(st, { type: 'assistant', isApiErrorMessage: true, timestamp: ts(20), message: { id: 'my', content: 'odd failure' } })
  assert.equal(ports.errorFacts[1].builtIn, false)
  assert.equal(J(st.events[1]), J({ id: 't:my', kind: 'notice', ts: at(20), text: 'odd failure', tone: 'warn' }))
  assert.equal(st.blocker, null) // no kind: only a notice
  assert.equal(J(st.account), J([{ kind: 'blocker', at: at(20), blocker: { kind: null, tone: 'warn', text: 'Something went wrong', resetsAt: null } }]))
  r.readLine(st, { type: 'assistant', isApiErrorMessage: true, timestamp: ts(21), message: { content: [] } })
  assert.equal(J(st.events[2]), J({ id: `t:${at(21)}`, kind: 'notice', ts: at(21), text: 'Something went wrong', tone: 'warn' }))
  // a forked line is inherited too
  r.readLine(st, { type: 'assistant', isApiErrorMessage: true, forkedFrom: { s: 1 }, uuid: 'x4', timestamp: ts(22), message: { content: 'usage limit' } })
  assert.equal(st.blocker, null)
  assert.equal(st.account.length, 2)
  r.readLine(st, { type: 'assistant', isApiErrorMessage: true, uuid: 'x5', timestamp: ts(23), message: { content: 'usage limit' } })
  assert.equal(J(st.blocker), J({ id: 'x5', at: at(23), blocked: { kind: 'limit', text: 'You hit the limit', resetsAt: 5_000_000, autoResumeAt: null } }))
})

test("API errors: a helper's line gives an account note only", () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, { type: 'assistant', isApiErrorMessage: true, isSidechain: true, uuid: 'h1', timestamp: ts(5), message: { content: 'usage limit' } })
  assert.equal(st.events.length, 0)
  assert.equal(st.blocker, null)
  assert.equal(st.account.length, 1)
  const agent = r.openState(true)
  r.readLine(agent, { type: 'assistant', isApiErrorMessage: true, isSidechain: true, uuid: 'h1', timestamp: ts(5), message: { content: 'usage limit' } })
  assert.equal(agent.events.length, 1)
  assert.equal(agent.blocker!.blocked.kind, 'limit')
})

test('models and healthy notes', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, assistant('a0', null, 1, 'r0', [{ type: 'text', text: 'no ask yet' }]))
  assert.equal(J(st.account), J([{ kind: 'healthy', at: at(1), model: 'm' }]))
  r.readLine(st, user('u1', 'a0', 5, 'hello'))
  r.readLine(st, assistant('e', 'u1', 6, 'r9', [{ type: 'text', text: 'usage limit' }], { isApiErrorMessage: true }))
  assert.ok(st.blocker)
  r.readLine(st, assistant('a1', 'e', 8, 'r1', [], {}, { model: 'opus-x' }))
  assert.equal(st.model, 'opus-x')
  assert.ok(st.blocker) // no content blocks: not cleared
  r.readLine(st, assistant('a2', 'a1', 9, 'r2', [{ type: 'text', text: 'hi' }], {}, { model: 'opus-y' }))
  assert.equal(st.blocker, null)
  assert.equal(J(st.account.at(-1)), J({ kind: 'healthy', at: at(5), model: 'opus-y' }))
  assert.equal(st.account.length, 3) // healthy, blocker, healthy
  // a healthy note after a healthy note replaces it when not earlier
  r.readLine(st, user('u2', 'a2', 20, 'again'))
  r.readLine(st, assistant('a3', 'u2', 21, 'r3', [{ type: 'text', text: 'x' }]))
  assert.equal(st.account.length, 3)
  assert.equal(J(st.account.at(-1)), J({ kind: 'healthy', at: at(20), model: 'm' }))
  // synthetic and empty models change nothing
  r.readLine(st, assistant('a4', 'a3', 22, 'r4', [{ type: 'text', text: 'y' }], {}, { model: '<synthetic>' }))
  r.readLine(st, assistant('a5', 'a4', 23, 'r5', [{ type: 'text', text: 'z' }], {}, { model: '' }))
  assert.equal(st.model, 'm')
  assert.equal(st.modelAt, at(21))
  // an earlier line keeps modelAt the later of the two
  r.readLine(st, assistant('a6', 'a5', 2, 'r6', [{ type: 'text', text: 'w' }], {}, { model: 'older' }))
  assert.equal(st.model, 'older')
  assert.equal(st.modelAt, at(21))
  // a helper's line in a session's state: ignored
  r.readLine(st, assistant('h', 'a6', 30, 'rh', [{ type: 'text', text: 'helper words' }], { isSidechain: true }, { model: 'helper-model' }))
  assert.equal(st.model, 'older')
  assert.equal(st.byId.has('t:rh'), false)
})

test('account notes: at most 200, none for inherited lines, earlier healthy dropped', () => {
  const { r } = makeReader()
  const st = r.openState()
  for (let i = 0; i < 205; i++) r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', content: 'LIMIT cancelled', timestamp: ts(i % 60) })
  assert.equal(st.account.length, 200)
  st.account = []
  r.readLine(st, user('u', null, 50, 'hi'))
  r.readLine(st, assistant('a', 'u', 51, 'r', [{ type: 'text', text: 'x' }]))
  r.readLine(st, assistant('b', 'a', 40, 'r2', [{ type: 'text', text: 'x' }], { forkedFrom: 'other' }))
  assert.equal(st.account.length, 1)
  const st2 = r.openState()
  r.readLine(st2, assistant('a', null, 50, 'r', [{ type: 'text', text: 'x' }]))
  r.readLine(st2, assistant('b', 'a', 40, 'r2', [{ type: 'text', text: 'x' }]))
  assert.equal(J(st2.account), J([{ kind: 'healthy', at: at(50), model: 'm' }]))
})

test('output tokens across replies and turns', () => {
  const { r } = makeReader()
  const st = r.openState()
  const usage = (n: unknown) => ({ usage: { output_tokens: n } })
  assert.equal(r.tokensThisTurn(st), 0)
  r.readLine(st, user('u1', null, 1, 'go'))
  assert.equal(st.turnAt, at(1))
  r.readLine(st, assistant('a1', 'u1', 2, 'r1', [{ type: 'text', text: 'x' }], {}, usage(10)))
  r.readLine(st, assistant('a2', 'a1', 3, 'r1', [{ type: 'tool_use', id: 't1', name: 'Bash', input: {} }], {}, usage(25)))
  r.readLine(st, assistant('a3', 'a2', 3, 'r1', [], {}, usage(20))) // lower: no change
  assert.equal(r.tokensThisTurn(st), 25)
  r.readLine(st, assistant('a4', 'a3', 4, 'r2', [], {}, usage(5)))
  assert.equal(r.tokensThisTurn(st), 30)
  r.readLine(st, assistant('a5', 'a4', 4, 'r2', [], {}, usage(0)))
  r.readLine(st, assistant('a6', 'a5', 4, 'r3', [], {}, usage(-4)))
  r.readLine(st, assistant('a7', 'a6', 4, 'r3', [], {}, usage('9')))
  assert.equal(r.tokensThisTurn(st), 30)
  r.readLine(st, assistant('a8', 'a7', 4, 'r2', [], {}, usage(8)))
  assert.equal(r.tokensThisTurn(st), 33)
  // a new turn: 0 until the next count
  r.readLine(st, user('u2', 'a8', 10, 'next'))
  assert.equal(r.tokensThisTurn(st), 0)
  r.readLine(st, assistant('b1', 'u2', 11, 'r2', [], {}, usage(0)))
  assert.equal(r.tokensThisTurn(st), 0)
  r.readLine(st, assistant('b2', 'b1', 11, 'r4', [], {}, usage(7)))
  assert.equal(r.tokensThisTurn(st), 7)
  // turnAt set by other code
  st.turnAt = 1
  assert.equal(r.tokensThisTurn(st), 0)
})

test('reply blocks: text added, not doubled, streaming; thinking; tools; odd blocks', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readReplyBlock(st, 'm1', { type: 'text', text: 'Hello' }, 5, true)
  r.readReplyBlock(st, 'm1', { type: 'text', text: 'World' }, 6, false)
  r.readReplyBlock(st, 'm1', { type: 'text', text: 'World' }, 7, false)
  assert.equal(J(st.events), J([{ id: 't:m1', kind: 'assistant', ts: 5, text: 'Hello\n\nWorld', streaming: false }]))
  assert.equal(st.lastText, 'World')
  assert.ok(st.changed.has('t:m1'))
  r.readReplyBlock(st, 'm1', { type: 'text', text: '   ' }, 8, true)
  assert.equal(st.lastText, 'World')
  assert.equal((st.events[0] as any).streaming, true)
  r.readReplyBlock(st, 'm1', { type: 'thinking', thinking: 'abc' }, 9, false)
  r.readReplyBlock(st, 'm1', { type: 'thinking', thinking: 'de' }, 10, false)
  r.readReplyBlock(st, 'm2', { type: 'thinking', thinking: { x: 1 } }, 11, false)
  assert.equal(J(st.events.slice(1)), J([{ id: 'th:m1', kind: 'thinking', ts: 9, chars: 5 }, { id: 'th:m2', kind: 'thinking', ts: 11, chars: 0 }]))
  r.readReplyBlock(st, 'm1', { type: 'tool_use', id: 'tu1', name: 'Read', input: { file_path: '/a/b/c.ts' } }, 12, false)
  r.readReplyBlock(st, 'm1', { type: 'tool_use', id: 'tu1', name: 'Read', input: { file_path: '/other' } }, 13, false)
  r.readReplyBlock(st, 'm1', { type: 'tool_use', id: 'tu2', name: 5, input: 'x' }, 13, false)
  r.readReplyBlock(st, 'm1', { type: 'tool_use', name: 'Bash' }, 13, false)
  r.readReplyBlock(st, 'm1', null, 13, false)
  r.readReplyBlock(st, 'm1', undefined, 13, false)
  r.readReplyBlock(st, 'm1', { type: 'image' }, 13, false)
  r.readReplyBlock(st, 'm1', { type: 'text', text: 7 }, 13, false)
  assert.equal(st.events.length, 5)
  assert.equal((st.events[3] as any).summary, 'b/c.ts')
  assert.equal(J((st.events[4] as any).input), '{}')
  assert.equal((st.events[4] as any).name, '')
  // in a session's file, a report tool is just a tool
  r.readReplyBlock(st, 'm1', { type: 'tool_use', id: 'tu3', name: 'SubagentHandback', input: { message: 'done' } }, 14, false)
  assert.equal(st.byId.get('tu3')!.kind, 'tool')
})

test("helper reports in an agent's own file", () => {
  const { r } = makeReader()
  const st = r.openState(true)
  r.readLine(st, assistant('a1', null, 1, 'r1', [{ type: 'text', text: 'working' }, { type: 'tool_use', id: 'h1', name: 'SubagentHandback', input: { message: 'Final report' } }], { isSidechain: true }))
  assert.equal(J(st.events), J([{ id: 't:r1', kind: 'assistant', ts: at(1), text: 'working', streaming: false }, { id: 't:h1', kind: 'assistant', ts: at(1), text: 'Final report', streaming: false }]))
  assert.equal(st.lastText, 'Final report')
  r.readLine(st, assistant('a2', 'a1', 2, 'r2', [{ type: 'tool_use', id: 's1', name: 'StructuredOutput', input: { summary: '  ' } }]))
  assert.equal(st.byId.get('t:s1')!.kind, 'assistant')
  assert.equal(st.lastText, 'Final report')
  r.readLine(st, assistant('a3', 'a2', 3, 'r3', [{ type: 'tool_use', id: 'h2', name: 'SubagentHandback', input: { message: 9 } }]))
  assert.equal(st.byId.get('h2')!.kind, 'tool') // no report: a tool event
  // helpers' lines are read in an agent's own file
  r.readLine(st, user('u1', 'a3', 4, 'more', { isSidechain: true }))
  assert.equal(st.byId.get('u1')!.kind, 'user')
})

test('results and links', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('u1', null, 1, 'go'))
  r.readLine(st, assistant('a1', 'u1', 2, 'r1', [
    { type: 'tool_use', id: 'b1', name: 'Bash', input: { command: 'npm run dev', run_in_background: true } },
    { type: 'tool_use', id: 'b2', name: 'Bash', input: { command: 'ls' } },
  ]))
  // two results on one line: neither starts agents, so no links
  r.readLine(st, user('u2', 'a1', 4, [
    { type: 'tool_result', tool_use_id: 'b1', content: 'Command running in background with ID: bg1. Output is being written to: /t/tasks/bg1.output' },
    { type: 'tool_result', tool_use_id: 'b2', content: 'a\nb' },
  ], { toolUseResult: { stdout: '', stderr: '', backgroundTaskId: 'bg1' } }))
  assert.equal(st.links.length, 0)
  assert.equal((st.byId.get('b2') as any).status, 'done')
  assert.ok(st.changed.has('b1') && st.changed.has('b2'))
  r.readLine(st, assistant('a2', 'u2', 5, 'r2', [{ type: 'tool_use', id: 'b3', name: 'Bash', input: { command: 'serve' } }]))
  r.readLine(st, user('u3', 'a2', 6, [{ type: 'tool_result', tool_use_id: 'b3', content: 'Output is being written to: /t/tasks/bg3.output' }], { toolUseResult: { stdout: '', backgroundTaskId: 'bg3' } }))
  assert.equal(J(st.links), J([{ kind: 'shell', ts: at(6), taskId: 'bg3', toolUseId: 'b3', monitor: false, command: 'serve', description: null, until: 0, output: '/t/tasks/bg3.output' }]))
  // a result with no event, alone on its line
  r.readLine(st, user('u4', 'u3', 7, [{ type: 'tool_result', tool_use_id: 'zz', content: 'x' }], { toolUseResult: { resumedAgentId: 'a9' } }))
  assert.equal(J(st.links.at(-1)), J({ kind: 'resume', ts: at(7), agentId: 'a9' }))
  // workflow: the script remembered by id, and forgotten after
  const script = "export const meta = { name: 'audit', phases: [{ title: 'One', detail: 'first' }] }"
  r.readLine(st, assistant('a3', 'u4', 8, 'r3', [{ type: 'tool_use', id: 'w1', name: 'Workflow', input: { script } }, { type: 'tool_use', id: 'g1', name: 'Grep', input: { pattern: 'x' } }]))
  r.readLine(st, user('u5', 'a3', 9, [
    { type: 'tool_result', tool_use_id: 'g1', content: 'found' },
    { type: 'tool_result', tool_use_id: 'w1', content: 'launched' },
  ], { toolUseResult: { status: 'async_launched', runId: 'run1', taskId: 'w77', workflowName: 'Audit run' } }))
  assert.equal(J(st.links.at(-1)), J({ kind: 'workflow', ts: at(9), toolUseId: 'w1', runId: 'run1', taskId: 'w77', name: 'Audit run', summary: null, phases: [{ title: 'One', detail: 'first' }] }))
  assert.equal(st.links.length, 3)
  assert.equal((st.byId.get('w1') as any).status, 'running')
  assert.equal((st.byId.get('w1') as any).summary, 'Audit run')
  // a result line does nothing more: no prompt event
  assert.equal(st.events.filter(e => e.kind === 'user').length, 1)
})

test('skills marked from meta lines', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('c1', null, 1, '<command-message>sk</command-message><command-name>/sk</command-name><command-args>do it</command-args>'))
  assert.equal(st.firstPrompt, '/sk do it') // a prompt command with args
  const st2 = r.openState()
  r.readLine(st2, user('c1', null, 1, '<command-message>sk</command-message><command-name>/sk</command-name>'))
  assert.equal(st2.firstPrompt, null)
  r.readLine(st2, user('m1', 'c1', 2, [{ type: 'text', text: 'Base directory for this skill: /skills/sk' }], { isMeta: true }))
  assert.equal(J(st2.byId.get('c1')), J({ id: 'c1', kind: 'user', ts: at(1), text: '/sk', command: { name: '/sk', args: '', kind: 'skill' } }))
  assert.ok(st2.changed.has('c1'))
  assert.equal(st2.firstPrompt, null) // no args
  assert.equal(r.derivedTitle(st2), '/sk')
  // a local command with args becomes a skill and sets the first prompt
  r.readLine(st2, user('c2', 'm1', 3, '<command-name>/loc</command-name><command-args>with words</command-args>'))
  assert.equal(st2.firstPrompt, null)
  r.readLine(st2, user('m2', 'c2', 4, 'Base directory for this skill: /x', { isMeta: true }))
  assert.equal((st2.byId.get('c2') as any).command.kind, 'skill')
  assert.equal(st2.firstPrompt, '/loc with words')
  // shell commands, skills already, prompts, a source tool id, a non-string parent: nothing
  st2.changed.clear()
  r.readLine(st2, user('c3', 'm2', 5, '<bash-input>ls</bash-input>'))
  r.readLine(st2, user('m3', 'c3', 6, 'Base directory for this skill: /x', { isMeta: true }))
  assert.equal((st2.byId.get('c3') as any).command.kind, 'bash')
  r.readLine(st2, user('m4', 'c2', 6, 'Base directory for this skill: /x', { isMeta: true }))
  r.readLine(st2, user('p5', 'm4', 7, 'a prompt'))
  r.readLine(st2, user('m5', 'p5', 8, 'Base directory for this skill: /x', { isMeta: true }))
  assert.equal('command' in st2.byId.get('p5')!, false)
  r.readLine(st2, user('c6', 'm5', 9, '<command-name>/z</command-name>'))
  r.readLine(st2, user('m6', 'c6', 10, 'Base directory for this skill: /x', { isMeta: true, sourceToolUseID: 'tu' }))
  r.readLine(st2, user('m7', null, 10, 'Base directory for this skill: /x', { isMeta: true }))
  assert.equal((st2.byId.get('c6') as any).command.kind, 'local')
  assert.equal(st2.changed.size, 0)
})

const notif = (id: string, status: string, extra = '') => `<task-notification>\n<task-id>${id}</task-id>\n<tool-use-id>L-${id}</tool-use-id>\n<status>${status}</status>\n<summary>Agent finished</summary>${extra}\n</task-notification>`

test('task notifications: noted once, launchers finished', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('u0', null, 1, 'go'))
  r.readLine(st, assistant('a0', 'u0', 2, 'r0', [{ type: 'tool_use', id: 'L-a1', name: 'Agent', input: { description: 'helper' } }]))
  r.readLine(st, user('u1', 'a0', 3, [{ type: 'tool_result', tool_use_id: 'L-a1', content: 'launched' }], { toolUseResult: { status: 'async_launched', agentId: 'a1', prompt: 'p' } }))
  assert.equal((st.byId.get('L-a1') as any).status, 'running')
  assert.equal(st.links.length, 1)
  st.changed.clear()
  r.readLine(st, user('n1', 'u1', 10, notif('a1', 'completed', '<usage><duration_ms>500</duration_ms></usage>')))
  assert.equal(st.events.length, 2) // hidden: no event
  assert.equal(J(st.links.at(-1)), J({ kind: 'end', ts: at(10), taskId: 'a1', toolUseId: 'L-a1', status: 'completed', summary: 'Agent finished', result: null, tokens: null, toolUses: null, durationMs: 500, agentCount: null, agentsError: null, waiting: false }))
  assert.equal(J([(st.byId.get('L-a1') as any).status, (st.byId.get('L-a1') as any).output, (st.byId.get('L-a1') as any).durationMs]), J(['done', null, 500]))
  assert.ok(st.changed.has('L-a1'))
  // the same end again: not noted
  r.readLine(st, user('n2', 'n1', 11, [{ type: 'text', text: notif('a1', 'completed', '<usage><duration_ms>500</duration_ms></usage>') }]))
  assert.equal(st.links.length, 2)
  // a different duration is a different end
  r.readLine(st, user('n3', 'n2', 12, notif('a1', 'completed', '<usage><duration_ms>600</duration_ms></usage>')))
  assert.equal(st.links.length, 3)
  // without numbers: same as any with the same id, status and waiting
  r.readLine(st, user('n4', 'n3', 13, notif('a1', 'completed')))
  assert.equal(st.links.length, 3)
  r.readLine(st, user('n5', 'n4', 13, notif('a1', 'failed')))
  assert.equal(st.links.length, 4)
  // a resume link forgets the agent's ends: the next counts again
  r.readLine(st, user('u6', 'n5', 14, [{ type: 'tool_result', tool_use_id: 'none', content: 'ok' }], { toolUseResult: { resumedAgentId: 'a1' } }))
  assert.equal(st.links.at(-1)!.kind, 'resume')
  r.readLine(st, user('n6', 'u6', 15, notif('a1', 'completed')))
  assert.equal(st.links.at(-1)!.kind, 'end')
  assert.equal(st.links.length, 6)
})

test('task notifications: waiting, shells and launchers already finished', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, assistant('a0', null, 2, 'r0', [{ type: 'tool_use', id: 'L-w1', name: 'Workflow', input: {} }, { type: 'tool_use', id: 'L-b1', name: 'Bash', input: {} }, { type: 'tool_use', id: 'L-a2', name: 'Task', input: {} }]))
  r.readLine(st, user('n1', 'a0', 3, notif('w1', 'killed', '<note>still waiting on its own background work</note>')))
  assert.equal((st.byId.get('L-w1') as any).status, 'running') // waiting
  r.readLine(st, user('n2', 'n1', 4, notif('w1', 'killed')))
  // summary ending "finished": not waiting, so a new end, and the launcher is finished
  assert.equal(J([(st.byId.get('L-w1') as any).status, (st.byId.get('L-w1') as any).output, (st.byId.get('L-w1') as any).durationMs]), J(['done', 'Agent finished', at(4) - at(2)]))
  assert.equal(st.links.length, 2)
  const st2 = r.openState()
  r.readLine(st2, assistant('a0', null, 2, 'r0', [{ type: 'tool_use', id: 'L-w1', name: 'Workflow', input: {} }]))
  r.readLine(st2, user('n1', 'a0', 3, notif('w1', 'stopped').replace('Agent finished', 'Stopped by you')))
  assert.equal(J([(st2.byId.get('L-w1') as any).status, (st2.byId.get('L-w1') as any).output]), J(['done', 'Stopped by you']))
  // a background command (b…) is noted but finishes no launcher
  r.readLine(st, user('n3', 'n2', 5, notif('b1', 'completed')))
  assert.equal((st.byId.get('L-b1') as any).status, 'running')
  assert.equal(st.links.length, 3)
})

test('attachments of each kind', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, assistant('a0', null, 1, 'r0', [{ type: 'tool_use', id: 'L-a5', name: 'Agent', input: {} }]))
  const tn = (prompt: unknown, usage?: unknown, extra = {}) => ({ type: 'attachment', uuid: 'at1', timestamp: ts(5), attachment: { type: 'queued_command', commandMode: 'task-notification', prompt, usage, ...extra } })
  r.readLine(st, tn(notif('a5', 'completed'), { totalTokens: 1200, toolUses: 3, durationMs: 4000 }))
  assert.equal(J(st.links.at(-1)), J({ kind: 'end', ts: at(5), taskId: 'a5', toolUseId: 'L-a5', status: 'completed', summary: 'Agent finished', result: null, tokens: 1200, toolUses: 3, durationMs: 4000, agentCount: null, agentsError: null, waiting: false }))
  assert.equal((st.byId.get('L-a5') as any).durationMs, 4000)
  r.readLine(st, tn([{ type: 'text', text: notif('a6', 'failed') }], { totalTokens: 'x' }))
  assert.equal(J((st.links.at(-1) as any).tokens), 'null')
  assert.equal(st.events.length, 1) // notifications aren't prompts
  // prompts typed while Claude worked
  st.queue = [{ id: 'q:9', content: 'more please', at: 1, clientId: 'phone-1' }]
  r.readLine(st, { type: 'attachment', uuid: 'x1', timestamp: ts(6), parentUuid: 'p', attachment: { type: 'queued_command', prompt: 'more  please', source_uuid: 'src1' } })
  assert.equal(J(st.byId.get('src1')), J({ id: 'src1', kind: 'user', ts: at(6), text: 'more  please', clientId: 'phone-1' }))
  assert.deepEqual(st.queue, [])
  assert.equal(st.firstPrompt, 'more  please')
  r.readLine(st, { type: 'attachment', uuid: 'x2', timestamp: ts(7), attachment: { type: 'queued_command', prompt: [{ type: 'text', text: 'from blocks' }], commandMode: 'prompt', origin: { kind: 'human' } } })
  assert.equal(J(st.byId.get('x2')), J({ id: 'x2', kind: 'user', ts: at(7), text: 'from blocks' }))
  r.readLine(st, { type: 'attachment', timestamp: ts(8), attachment: { type: 'queued_command', prompt: 'no ids' } })
  assert.ok(st.byId.has(`q:${at(8)}`))
  // not the person's, meta, other modes, other types, helpers', not a prompt, an id already seen
  const before = st.events.length
  r.readLine(st, { type: 'attachment', uuid: 'y1', timestamp: ts(9), attachment: { type: 'queued_command', prompt: 'p1', origin: { kind: 'agent' } } })
  r.readLine(st, { type: 'attachment', uuid: 'y2', timestamp: ts(9), attachment: { type: 'queued_command', prompt: 'p2', isMeta: true } })
  r.readLine(st, { type: 'attachment', uuid: 'y3', timestamp: ts(9), attachment: { type: 'queued_command', prompt: 'p3', commandMode: 'bash' } })
  r.readLine(st, { type: 'attachment', uuid: 'y4', timestamp: ts(9), attachment: { type: 'file', prompt: 'p4' } })
  r.readLine(st, { type: 'attachment', uuid: 'y5', timestamp: ts(9), isSidechain: true, attachment: { type: 'queued_command', prompt: 'p5' } })
  r.readLine(st, { type: 'attachment', uuid: 'y6', timestamp: ts(9), attachment: { type: 'queued_command', prompt: '<command-name>/x</command-name>' } })
  r.readLine(st, { type: 'attachment', uuid: 'x2', timestamp: ts(9), attachment: { type: 'queued_command', prompt: 'again' } })
  assert.equal(st.events.length, before)
  // an absorbed prompt: its sender, no take
  st.queue = [{ id: 'q:10', content: 'held', at: 1, clientId: 'other' }]
  st.absorbed.set('ab1', { clientId: 'phone-2', content: 'held', entry: { id: 'q:3', content: 'held', at: 1, clientId: 'phone-2' }, ts: 1, seenAt: 1 })
  st.queueChanged = false
  r.readLine(st, { type: 'attachment', uuid: 'z', timestamp: ts(10), attachment: { type: 'queued_command', prompt: 'held', source_uuid: 'ab1' } })
  assert.equal((st.byId.get('ab1') as any).clientId, 'phone-2')
  assert.equal(st.absorbed.size, 0)
  assert.equal(st.queueChanged, true)
  assert.equal(st.queue.length, 1)
  // an absorbed one stops being absorbed even when the attachment isn't the person's
  st.absorbed.set('ab2', { clientId: null, content: 'x', entry: null, ts: 1, seenAt: 1 })
  st.queueChanged = false
  r.readLine(st, { type: 'attachment', timestamp: ts(10), attachment: { type: 'queued_command', prompt: 'x', source_uuid: 'ab2', origin: { kind: 'system' } } })
  assert.equal(st.absorbed.size, 0)
  assert.equal(st.queueChanged, false) // it carried no entry
})

test('a TaskStop among several results still gives its link', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, assistant('a0', null, 1, 'r0', [{ type: 'tool_use', id: 's1', name: 'TaskStop', input: { task_id: 'w5' } }, { type: 'tool_use', id: 'g1', name: 'Glob', input: { pattern: '*' } }]))
  r.readLine(st, user('u1', 'a0', 2, [{ type: 'tool_result', tool_use_id: 's1', content: 'stopped' }, { type: 'tool_result', tool_use_id: 'g1', content: 'x' }], { toolUseResult: { message: 'ok' } }))
  assert.equal(J(st.links), J([{ kind: 'stop', ts: at(2), taskId: 'w5' }]))
})

test('limits: 2,000 noted ends, 50 remembered workflow scripts, scripts cut to 20,000', () => {
  const { r } = makeReader()
  const st = r.openState()
  const end = (i: number) => `<task-notification><task-id>b${i}</task-id><status>completed</status></task-notification>`
  for (let i = 0; i <= 2000; i++) r.readLine(st, qop('enqueue', 1, end(i)))
  assert.equal(st.links.length, 2001)
  r.readLine(st, qop('enqueue', 1, end(1))) // still remembered
  assert.equal(st.links.length, 2001)
  r.readLine(st, qop('enqueue', 1, end(0))) // the oldest was forgotten
  assert.equal(st.links.length, 2002)

  const s2 = r.openState()
  const script = (i: number) => `name: 'w${i}', phases: [{ title: 'T${i}' }]`
  const blocks = Array.from({ length: 51 }, (_, i) => ({ type: 'tool_use', id: `W${i}`, name: 'Workflow', input: { script: script(i) } }))
  r.readLine(s2, assistant('a', null, 1, 'r', blocks))
  const result = (id: string) => user(`u${id}`, 'a', 2, [{ type: 'tool_result', tool_use_id: id, content: 'ok' }], { toolUseResult: { runId: id } })
  r.readLine(s2, result('W0'))
  r.readLine(s2, result('W50'))
  r.readLine(s2, result('W50')) // forgotten after its result
  assert.equal(J(s2.links.map((l: any) => l.phases)), J([[], [{ title: 'T50', detail: null }], []]))

  const s3 = r.openState()
  const long = ' '.repeat(19990) + "phases: [{ title: 'Late' }]"
  r.readLine(s3, assistant('a', null, 1, 'r', [{ type: 'tool_use', id: 'WL', name: 'Workflow', input: { script: long } }]))
  r.readLine(s3, result('WL'))
  assert.deepEqual((s3.links[0] as any).phases, [])
})
