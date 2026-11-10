import { test } from 'node:test'
import assert from 'node:assert/strict'
import { CONTINUE_LIMIT, iso, json, newReader, T0 } from './fakes.ts'

const user = (uuid: string, at: number, content: unknown, extra: Record<string, unknown> = {}) =>
  ({ type: 'user', uuid, parentUuid: null, timestamp: iso(at), isSidechain: false, message: { role: 'user', content }, ...extra })
const reply = (uuid: string, at: number, id: string, content: unknown[], extra: Record<string, unknown> = {}, usage: unknown = { output_tokens: 1 }) =>
  ({ type: 'assistant', uuid, parentUuid: null, timestamp: iso(at), message: { id, model: 'claude-test-1', content, usage }, ...extra })

test('titles', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, { type: 'ai-title', aiTitle: 'AI one' })
  assert.equal(st.title, 'AI one')
  r.readLine(st, { type: 'custom-title', customTitle: 'Mine' })
  r.readLine(st, { type: 'ai-title', aiTitle: 'AI two' })
  r.readLine(st, { type: 'custom-title', customTitle: '' })
  assert.equal(st.title, 'Mine')
})

test('openState', () => {
  const { r } = newReader()
  const st = r.openState()
  assert.equal(JSON.stringify(st), JSON.stringify({
    events: [], byId: {}, changed: {}, dropped: [], title: null, firstPrompt: null, lastText: null, model: null, modelAt: 0, queue: [], queueChanged: false,
    absorbed: {}, claim: null, claimRewritten: null, links: [], turnAt: 0, builtIn: true, movedAt: 0, builtInBefore: true, blocker: null, account: [],
  }))
  assert.equal('popCatch' in st, false)
})

test('a prompt, a reply with thinking and a tool call, and reading the same lines twice', () => {
  const { r } = newReader()
  const st = r.openState()
  const lines = [
    user('u1', 0, 'Please fix the bug'),
    reply('a1', 1000, 'msg1', [{ type: 'thinking', thinking: 'hmm' }, { type: 'text', text: 'Looking.' }]),
    reply('a2', 1500, 'msg1', [{ type: 'thinking', thinking: 'more' }, { type: 'text', text: 'Found it.' }, { type: 'tool_use', id: 'tu1', name: 'Read', input: { file_path: '/src/a.ts' } }]),
    user('u2', 2000, [{ type: 'tool_result', tool_use_id: 'tu1', content: 'one\ntwo' }], { toolUseResult: { type: 'text' } }),
  ]
  for (const l of lines) r.readLine(st, l)
  for (const l of lines) r.readLine(st, structuredClone(l))
  assert.deepEqual(st.events.map((e) => e.id), ['u1', 'th:msg1', 't:msg1', 'tu1'])
  assert.deepEqual(json(st.events[0]), { id: 'u1', kind: 'user', ts: T0, text: 'Please fix the bug' })
  assert.deepEqual(json(st.events[1]), { id: 'th:msg1', kind: 'thinking', ts: T0 + 1000, chars: 14 })
  assert.deepEqual(json(st.events[2]), { id: 't:msg1', kind: 'assistant', ts: T0 + 1000, text: 'Looking.\n\nFound it.', streaming: false })
  const tool = st.byId.get('tu1') as any
  assert.deepEqual([tool.status, tool.output, tool.durationMs, tool.summary], ['done', '2 lines', 500, 'src/a.ts'])
  assert.equal(st.firstPrompt, 'Please fix the bug')
  assert.equal(st.lastText, 'Found it.')
  assert.equal(st.model, 'claude-test-1')
  assert.equal(st.turnAt, T0)
  assert.equal(r.derivedTitle(st), 'Please fix the bug')
})

test('readReplyBlock directly: streaming, empty texts', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readReplyBlock(st, 'm', { type: 'text', text: '' }, 1, true)
  r.readReplyBlock(st, 'm', { type: 'text', text: 'Hi' }, 2, true)
  r.readReplyBlock(st, 'm', { type: 'text', text: 'Hi' }, 3, false)
  r.readReplyBlock(st, 'm', null, 3, false)
  r.readReplyBlock(st, 'm', { type: 'tool_use', name: 'Bash' }, 3, false) // no id
  r.readReplyBlock(st, 'm', { type: 'thinking' }, 4, false)
  assert.deepEqual(json(st.events), [{ id: 't:m', kind: 'assistant', ts: 1, text: 'Hi', streaming: false }, { id: 'th:m', kind: 'thinking', ts: 4, chars: 0 }])
  assert.equal(st.lastText, 'Hi')
})

test('timestamps: missing ones use the latest seen', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, user('u1', 5000, 'one'))
  r.readLine(st, { type: 'user', uuid: 'u2', message: { content: 'two' } })
  assert.equal(st.byId.get('u2')!.ts, T0 + 5000)
  r.readLine(st, { type: 'user', message: { content: 'three' }, timestamp: 'not a date' })
  assert.ok(st.byId.has('u:NaN'))
})

test('system lines: compaction, local commands, informational levels', () => {
  const { r, classify, limitLines } = newReader()
  const st = r.openState()
  r.readLine(st, { type: 'system', subtype: 'compact_boundary', uuid: 's1', timestamp: iso(1), content: 'Conversation compacted' })
  r.readLine(st, { type: 'system', subtype: 'compact_boundary', timestamp: iso(2) })
  r.readLine(st, { type: 'system', subtype: 'compact_boundary', uuid: 'side', timestamp: iso(2), isSidechain: true })
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 's2', parentUuid: 'p', timestamp: iso(3), content: '<command-name>/cost</command-name><command-message>cost</command-message><command-args></command-args>' })
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 's3', parentUuid: 's2', timestamp: iso(4), content: '<local-command-stdout>Total cost: $0</local-command-stdout>' })
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 's4', timestamp: iso(4), content: 'just words' })
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 's5', timestamp: iso(4), content: '<local-command-stdout>x</local-command-stdout>', isMeta: true })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'warning', uuid: 's6', timestamp: iso(5), content: '  \x1b[33mDisk is low\x1b[0m ' })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'error', timestamp: iso(6), content: 'Broken' })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'info', uuid: 's7', timestamp: iso(7), content: 'quiet' })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', uuid: 's8', timestamp: iso(7), content: 'a notice' })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'warning', uuid: 's9', timestamp: iso(7), content: '   ' })
  assert.deepEqual(json(st.events), [
    { id: 's1', kind: 'notice', ts: T0 + 1, text: 'Conversation compacted', tone: 'info' },
    { id: `c:${T0 + 2}`, kind: 'notice', ts: T0 + 2, text: 'Conversation compacted', tone: 'info' },
    { id: 's2', kind: 'user', ts: T0 + 3, text: '/cost', command: { name: '/cost', args: '', kind: 'local' } },
    { id: 's3', kind: 'notice', ts: T0 + 4, text: 'Total cost: $0', tone: 'info', command: 's2' },
    { id: 's6', kind: 'notice', ts: T0 + 5, text: 'Disk is low', tone: 'warn' },
    { id: `i:${T0 + 6}`, kind: 'notice', ts: T0 + 6, text: 'Broken', tone: 'error' },
  ])
  assert.deepEqual(limitLines.map((l) => l.text), ['Disk is low', 'Broken', 'a notice'])
  assert.equal(r.derivedTitle(st), '/cost')

  // limit lines
  classify.limit = (text) => (text.includes('limit') ? { kind: 'armed', autoResumeAt: null, text: 'Will resume' } : null)
  st.blocker = { id: 'b', at: 1, blocked: { kind: 'limit', text: 'Limit reached', resetsAt: 777, autoResumeAt: null, resume: { x: 1 } } }
  const before = st.blocker
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', uuid: 'L1', timestamp: iso(8), content: 'usage limit \x1b[1mhit' })
  assert.deepEqual(json(st.byId.get('L1')), { id: 'L1', kind: 'notice', ts: T0 + 8, text: 'Will resume', tone: 'info' })
  assert.deepEqual(json(st.blocker), { id: 'b', at: 1, blocked: { kind: 'limit', text: 'Limit reached', resetsAt: 777, autoResumeAt: 777, resume: { x: 1 } } })
  assert.notEqual(st.blocker, before)
  assert.equal(before.blocked.autoResumeAt, null)
  assert.deepEqual(json(st.account.at(-1)), { kind: 'notice', at: T0 + 8, notice: { kind: 'armed', autoResumeAt: null, text: 'Will resume' } })
  classify.limit = () => ({ kind: 'cancelled', text: 'Cancelled' })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'warning', uuid: 'L2', timestamp: iso(9), content: 'limit off' })
  assert.deepEqual(json(st.byId.get('L2')), { id: 'L2', kind: 'notice', ts: T0 + 9, text: 'Cancelled', tone: 'warn' })
  assert.equal(st.blocker!.blocked.autoResumeAt, null)
  classify.limit = () => ({ kind: 'reset', text: 'Reset' })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', uuid: 'L3', timestamp: iso(10), content: 'limit reset' })
  assert.equal(st.blocker, null)
  // a blocker of another kind isn't touched
  st.blocker = { id: 'b', at: 1, blocked: { kind: 'logged_out', text: 'x', resetsAt: null, autoResumeAt: 5 } }
  classify.limit = () => ({ kind: 'armed', autoResumeAt: 9, text: 'Armed' })
  r.readLine(st, { type: 'system', subtype: 'informational', level: 'notice', uuid: 'L4', timestamp: iso(11), content: 'limit' })
  assert.equal(st.blocker.blocked.autoResumeAt, 5)
})

test('assistant API errors: notices, blockers, sub-agents, inherited lines, builtIn', () => {
  const { r, classify, errors } = newReader()
  const st = r.openState()
  classify.error = { kind: 'limit', tone: 'warn', text: 'Usage limit reached', resetsAt: 123 }
  const apiError = (uuid: string | undefined, at: number, extra: Record<string, unknown> = {}) => ({
    type: 'assistant', uuid, timestamp: iso(at), isApiErrorMessage: true, error: 'rate_limit', apiError: { e: 1 }, apiErrorStatus: 429,
    apiErrorParams: { rate_limit_info: { r: 2 } }, apiErrorIsTransient: false,
    message: { id: 'mE', model: '<synthetic>', content: [{ type: 'text', text: 'API Error: 429' }] }, ...extra,
  })
  r.readLine(st, apiError('e1', 10))
  assert.equal(JSON.stringify(errors[0]), JSON.stringify({ error: 'rate_limit', apiError: { e: 1 }, status: 429, text: 'API Error: 429', rateLimitInfo: { r: 2 }, transient: false, builtIn: true, at: T0 + 10 }))
  assert.deepEqual(json(st.byId.get('e1')), { id: 'e1', kind: 'notice', ts: T0 + 10, text: 'API Error: 429', tone: 'warn', blocker: 'limit' })
  assert.deepEqual(json(st.blocker), { id: 'e1', at: T0 + 10, blocked: { kind: 'limit', text: 'Usage limit reached', resetsAt: 123, autoResumeAt: null } })
  assert.deepEqual(json(st.account), [{ kind: 'blocker', at: T0 + 10, blocker: classify.error }])

  // no kind: no blocker key, and the blocker stays as it was
  classify.error = { kind: null, tone: 'error', text: 'Overloaded', resetsAt: null }
  r.readLine(st, apiError(undefined, 20, { message: { content: [] } }))
  assert.deepEqual(json(st.byId.get(`t:${T0 + 20}`)), { id: `t:${T0 + 20}`, kind: 'notice', ts: T0 + 20, text: 'Overloaded', tone: 'error' })
  assert.equal(st.blocker!.id, 'e1')

  // a sub-agent's error only tells the account
  classify.error = { kind: 'model', tone: 'error', text: 'Model gone', resetsAt: null }
  r.readLine(st, apiError('e3', 30, { isSidechain: true }))
  assert.equal(st.byId.has('e3'), false)
  assert.equal(st.account.length, 3)
  assert.equal(st.blocker!.id, 'e1')

  // inherited lines add a notice but no blocker and no account note
  r.readLine(st, apiError('e4', 40, { forkedFrom: { sessionId: 's' } }))
  assert.ok(st.byId.has('e4'))
  assert.equal(st.blocker!.id, 'e1')
  assert.equal(st.account.length, 3)
  st.movedAt = T0 + 100
  st.builtIn = false
  st.builtInBefore = true
  r.readLine(st, apiError('e5', 50))
  assert.equal((errors.at(-1) as any).builtIn, true)
  assert.equal(st.blocker!.id, 'e1')
  assert.equal(st.account.length, 3)
  r.readLine(st, apiError('e6', 150))
  assert.equal((errors.at(-1) as any).builtIn, false)
  assert.equal(st.blocker!.id, 'e6')
  assert.equal(st.account.length, 4)
})

test('a sub-agent error in an agent file is a notice', () => {
  const { r, classify } = newReader()
  const st = r.openState(true)
  classify.error = { kind: 'limit', tone: 'warn', text: 'L', resetsAt: null }
  r.readLine(st, { type: 'assistant', uuid: 'x', timestamp: iso(1), isSidechain: true, isApiErrorMessage: true, message: { content: 'boom' } })
  assert.equal(st.byId.get('x')!.kind, 'notice')
  assert.equal(st.blocker!.id, 'x')
})

test('model changes, healthy notes and the account list', () => {
  const { r } = newReader()
  const st = r.openState()
  st.blocker = { id: 'b', at: 0, blocked: { kind: 'limit', text: '', resetsAt: null, autoResumeAt: null } }
  r.readLine(st, reply('a0', 100, 'm0', [], {})) // no blocks: model only
  assert.equal(st.model, 'claude-test-1')
  assert.notEqual(st.blocker, null)
  assert.equal(st.account.length, 0)
  r.readLine(st, user('u1', 200, 'hi'))
  r.readLine(st, reply('a1', 300, 'm1', [{ type: 'text', text: 'x' }]))
  assert.equal(st.blocker, null)
  assert.deepEqual(json(st.account), [{ kind: 'healthy', at: T0 + 200, model: 'claude-test-1' }])
  r.readLine(st, user('u2', 400, 'again'))
  r.readLine(st, { ...reply('a2', 500, 'm2', [{ type: 'text', text: 'y' }]), message: { id: 'm2', model: 'claude-other', content: [{ type: 'text', text: 'y' }] } })
  assert.deepEqual(json(st.account), [{ kind: 'healthy', at: T0 + 400, model: 'claude-other' }])
  r.readLine(st, { ...reply('a3', 50, 'm3', [{ type: 'text', text: 'z' }]), message: { id: 'm3', model: '<synthetic>', content: [{ type: 'text', text: 'z' }] } })
  assert.equal(st.model, 'claude-other')
  assert.equal(st.modelAt, T0 + 500)

  // /model output changes the model when it's at least as recent
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 'o1', timestamp: iso(600), content: '<local-command-stdout>Set model to Fast (claude-fast-2)</local-command-stdout>' })
  assert.equal(st.model, 'claude-fast-2')
  assert.equal(st.modelAt, T0 + 600)
  r.readLine(st, { type: 'system', subtype: 'local_command', uuid: 'o2', timestamp: iso(550), content: '<local-command-stdout>Set model to old-one</local-command-stdout>' })
  assert.equal(st.model, 'claude-fast-2')

  // 200 notes at most; healthy notes fold
  for (let i = 0; i < 250; i++) r.readLine(st, { type: 'system', subtype: 'local_command', uuid: `L${i}`, timestamp: iso(1000 + i), content: '<local-command-stdout>Login successful for x</local-command-stdout>' })
  assert.equal(st.account.length, 200)
  assert.deepEqual(json(st.account[0]), { kind: 'login', at: T0 + 1050 })
})

test('a healthy note earlier than the last one is dropped', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, user('u1', 1000, 'a'))
  r.readLine(st, reply('a1', 1100, 'm1', [{ type: 'text', text: 'x' }]))
  // a later user line moves askedAt; an assistant line then folds into the healthy note
  r.readLine(st, user('u2', 3000, 'b'))
  r.readLine(st, reply('a2', 3100, 'm2', [{ type: 'text', text: 'x' }]))
  assert.deepEqual(json(st.account), [{ kind: 'healthy', at: T0 + 3000, model: 'claude-test-1' }])
})

test('/login clears a logged-out block; other output does not', () => {
  const { r } = newReader()
  const st = r.openState()
  st.blocker = { id: 'b', at: 0, blocked: { kind: 'logged_out', text: '', resetsAt: null, autoResumeAt: null } }
  r.readLine(st, user('o0', 1, '<local-command-stdout>Login successfully?</local-command-stdout>'))
  assert.notEqual(st.blocker, null)
  r.readLine(st, user('o1', 2, '<local-command-stdout>Login successful</local-command-stdout>'))
  assert.equal(st.blocker, null)
  assert.deepEqual(json(st.account), [{ kind: 'login', at: T0 + 2 }])
  st.blocker = { id: 'b', at: 0, blocked: { kind: 'limit', text: '', resetsAt: null, autoResumeAt: null } }
  r.readLine(st, user('o2', 3, '<local-command-stdout>Login successful.</local-command-stdout>'))
  assert.notEqual(st.blocker, null)
  st.blocker = { id: 'b', at: 0, blocked: { kind: 'no_subscription', text: '', resetsAt: null, autoResumeAt: null } }
  r.readLine(st, user('o3', 4, '<local-command-stdout>Login successful.</local-command-stdout>'))
  assert.equal(st.blocker, null)
})

test('user lines: commands, skills, ! commands, hidden and compact lines', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, user('c1', 1, '<command-message>review</command-message><command-name>/review</command-name><command-args>pr 7</command-args>'))
  r.readLine(st, user('m1', 2, [{ type: 'text', text: 'Base directory for this skill: /x\n\nDo it.' }], { isMeta: true, parentUuid: 'c1' }))
  assert.deepEqual(json(st.byId.get('c1')), { id: 'c1', kind: 'user', ts: T0 + 1, text: '/review pr 7', command: { name: '/review', args: 'pr 7', kind: 'skill' } })
  assert.deepEqual([...st.changed], ['c1'])
  assert.equal(st.firstPrompt, '/review pr 7')

  const s2 = r.openState()
  r.readLine(s2, user('c2', 1, '<command-name>/simplify</command-name><command-message>simplify</command-message><command-args></command-args>'))
  r.readLine(s2, user('m2', 2, 'Base directory for this skill: /y', { isMeta: true, parentUuid: 'c2', sourceToolUseID: 'tu' }))
  assert.equal((s2.byId.get('c2') as any).command.kind, 'local')
  r.readLine(s2, user('m3', 3, 'Base directory for this skill: /y', { isMeta: true, parentUuid: 'c2' }))
  assert.equal((s2.byId.get('c2') as any).command.kind, 'skill')
  assert.equal(s2.firstPrompt, null) // no args

  const s3 = r.openState()
  r.readLine(s3, user('b1', 1, '<bash-input>git status</bash-input>'))
  r.readLine(s3, user('b2', 2, '<bash-stdout>clean</bash-stdout><bash-stderr></bash-stderr>', { parentUuid: 'b1' }))
  r.readLine(s3, user('b3', 3, 'Base directory for this skill: /z', { isMeta: true, parentUuid: 'b1' }))
  assert.deepEqual(json(s3.events), [
    { id: 'b1', kind: 'user', ts: T0 + 1, text: '!git status', command: { name: '!', args: 'git status', kind: 'bash' } },
    { id: 'b2', kind: 'notice', ts: T0 + 2, text: 'clean', tone: 'info', command: 'b1' },
  ])
  assert.equal(s3.firstPrompt, '! git status')
  assert.equal(s3.turnAt, T0 + 1) // output doesn't start a turn

  // the first-command title is kept per state: a fresh state from the same reader has none
  const r2 = r
  assert.equal(r.derivedTitle(r.openState()), null)
  const s4 = r2.openState()
  r2.readLine(s4, user('h1', 1, '<system-reminder>x</system-reminder>'))
  r2.readLine(s4, user('h2', 2, 'This session is being continued...', { isCompactSummary: true }))
  r2.readLine(s4, user('h3', 3, 'x', { isVisibleInTranscriptOnly: true }))
  r2.readLine(s4, user('h4', 4, 'x', { repeatsCompactSummary: true }))
  r2.readLine(s4, user('h5', 5, 'secret', { isSidechain: true }))
  r2.readLine(s4, user('h6', 6, '<command-name>/compact</command-name><command-message>compact</command-message><command-args></command-args>'))
  r2.readLine(s4, user('h7', 7, '<local-command-stdout>Compacted. ctrl+o to see full summary</local-command-stdout>'))
  r2.readLine(s4, user('h8', 8, CONTINUE_LIMIT))
  assert.deepEqual(s4.events.map((e) => [e.id, e.kind]), [['h6', 'user'], ['h7', 'notice'], ['h8', 'notice']])
  assert.equal(s4.firstPrompt, null)
  assert.equal(r2.derivedTitle(s4), '/compact')
})

test('readWhole skips bad lines and reads agent files', () => {
  const { r } = newReader()
  const text = [
    JSON.stringify(user('u1', 1, 'first')),
    '{not json',
    '',
    JSON.stringify({ type: 'user', uuid: 'bad', message: null, timestamp: 5 }),
    JSON.stringify(null),
    JSON.stringify(user('u2', 2, 'side', { isSidechain: true })),
    JSON.stringify(reply('a1', 3, 'm1', [{ type: 'tool_use', id: 'h1', name: 'SubagentHandback', input: { message: 'Final report' } }], { isSidechain: true })),
  ].join('\n')
  const main = r.readWhole(text)
  assert.deepEqual(main.events.map((e) => e.id), ['u1'])
  const agent = r.readWhole(text, true)
  assert.deepEqual(agent.events.map((e) => e.id), ['u1', 'u2', 't:h1'])
  assert.deepEqual(json(agent.byId.get('t:h1')), { id: 't:h1', kind: 'assistant', ts: T0 + 3, text: 'Final report', streaming: false })
  assert.equal(agent.lastText, 'Final report')
})

test('hand-back reports and structured output in agent files', () => {
  const { r } = newReader()
  const st = r.openState(true)
  r.readReplyBlock(st, 'm', { type: 'tool_use', id: 's1', name: 'StructuredOutput', input: { summary: 'Sum', x: 1 } }, 1, false)
  r.readReplyBlock(st, 'm', { type: 'tool_use', id: 's2', name: 'SubagentHandback', input: {} }, 2, false)
  assert.deepEqual(st.events.map((e) => [e.id, e.kind]), [['t:s1', 'assistant'], ['s2', 'tool']])
  assert.equal(st.lastText, 'Sum')
  const main = r.openState()
  r.readReplyBlock(main, 'm', { type: 'tool_use', id: 's1', name: 'StructuredOutput', input: { summary: 'Sum' } }, 1, false)
  assert.equal(main.events[0].kind, 'tool')
})

test('output tokens this turn', () => {
  const { r } = newReader()
  const st = r.openState()
  assert.equal(r.tokensThisTurn(st), 0)
  r.readLine(st, user('u1', 100, 'go'))
  r.readLine(st, reply('a1', 110, 'm1', [{ type: 'text', text: 'a' }], {}, { output_tokens: 5 }))
  r.readLine(st, reply('a2', 120, 'm1', [{ type: 'text', text: 'b' }], {}, { output_tokens: 12 }))
  r.readLine(st, reply('a3', 130, 'm1', [{ type: 'text', text: 'c' }], {}, { output_tokens: 3 }))
  assert.equal(r.tokensThisTurn(st), 12)
  r.readLine(st, reply('a4', 140, 'm2', [], {}, { output_tokens: 20 }))
  r.readLine(st, reply('a5', 150, 'm3', [], {}, { output_tokens: -4 }))
  r.readLine(st, reply('a6', 160, 'm4', [], {}, { output_tokens: 'x' }))
  assert.equal(r.tokensThisTurn(st), 32)
  // tool results and outputs don't start a turn
  r.readLine(st, user('u2', 170, '<local-command-stdout>x</local-command-stdout>'))
  assert.equal(r.tokensThisTurn(st), 32)
  // a new prompt starts a new turn
  r.readLine(st, user('u3', 200, 'next'))
  assert.equal(r.tokensThisTurn(st), 0)
  r.readLine(st, reply('a7', 210, 'm5', [], {}, { output_tokens: 7 }))
  assert.equal(r.tokensThisTurn(st), 7)
  // a mid-turn prompt queued and absorbed (a meta line with a promptSource) moves turnAt
  r.readLine(st, { type: 'queue-operation', operation: 'enqueue', content: 'more', timestamp: iso(220) })
  r.readLine(st, { type: 'queue-operation', operation: 'dequeue', timestamp: iso(225) })
  r.readLine(st, user('u4', 230, 'more', { isMeta: true, promptSource: 'queued' }))
  assert.equal(st.turnAt, T0 + 230)
  assert.equal(st.queue.length, 0)
  assert.equal(r.tokensThisTurn(st), 0)
  r.readLine(st, reply('a8', 240, 'm6', [], {}, { output_tokens: 4 }))
  assert.equal(r.tokensThisTurn(st), 4)
})
