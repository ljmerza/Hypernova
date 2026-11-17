// Each state is independent; a state made by hand works; odd input never throws.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { TranscriptReader, TranscriptState } from '../../../src/normalize/contract.ts'
import { makeReader, ts, user, assistant, qop } from './ports.ts'

const note = (id: string) => `<task-notification><task-id>${id}</task-id><tool-use-id>L-${id}</tool-use-id><status>completed</status><usage><duration_ms>9</duration_ms></usage></task-notification>`

// Every kind of per-state memory: latest time, when the person last asked, the first command's title,
// queue ids, dequeues, token counts, notifications, workflow scripts, inherited lines and rewinds.
function transcript(tag: string): any[] {
  return [
    user(`${tag}c`, 'p0', 1, '<command-name>/init</command-name>'),
    qop('enqueue', 2, `queued ${tag}`),
    qop('enqueue', 2),
    qop('dequeue', 3),
    user(`${tag}u1`, `${tag}c`, 4, `queued ${tag}`),
    { type: 'assistant', uuid: `${tag}a1`, parentUuid: `${tag}u1`, message: { id: `${tag}r1`, model: 'm', content: [{ type: 'text', text: `reply ${tag}` }, { type: 'tool_use', id: `L-a${tag}`, name: 'Agent', input: {} }, { type: 'tool_use', id: `W${tag}`, name: 'Workflow', input: { script: `name: '${tag}', phases: [{ title: 'P${tag}' }]` } }], usage: { output_tokens: 40 } } },
    user(`${tag}x`, `${tag}a1`, 6, [{ type: 'tool_result', tool_use_id: `L-a${tag}`, content: 'started' }], { toolUseResult: { status: 'async_launched', agentId: `a${tag}` } }),
    user(`${tag}y`, `${tag}x`, 6, [{ type: 'tool_result', tool_use_id: `W${tag}`, content: 'started' }], { toolUseResult: { status: 'async_launched', runId: `run${tag}` } }),
    { type: 'assistant', uuid: `${tag}a2`, parentUuid: `${tag}y`, message: { id: `${tag}r1`, model: 'm', content: [], usage: { output_tokens: 70 } } },
    user(`${tag}n`, `${tag}a2`, 7, note(`a${tag}`)),
    user(`${tag}n2`, `${tag}n`, 8, note(`a${tag}`)),
    { type: 'assistant', uuid: `${tag}f`, parentUuid: `${tag}n2`, forkedFrom: { x: 1 }, timestamp: ts(9), isApiErrorMessage: true, message: { content: 'usage limit' } },
    user(`${tag}u2`, `${tag}c`, 10, 'rewound prompt'),
    qop('remove', 11, 'gone', { reason: 'absorbed_mid_turn', commandUuid: `${tag}held` }),
    qop('popAll', 12),
  ]
}

function snapshot(r: TranscriptReader, st: TranscriptState) {
  return JSON.stringify({
    ...st,
    byId: [...st.byId.keys()],
    changed: [...st.changed],
    absorbed: [...st.absorbed],
    tokens: r.tokensThisTurn(st),
    title: r.derivedTitle(st),
    visible: r.visibleQueue(st),
  })
}

test('two states through one reader, interleaved, each the same as read alone', () => {
  const alone = makeReader()
  const A = alone.r.openState()
  for (const l of transcript('A')) alone.r.readLine(A, l)
  const B = alone.r.openState()
  for (const l of transcript('B')) alone.r.readLine(B, l)

  const { r } = makeReader()
  const a = r.openState()
  const b = r.openState()
  const la = transcript('A')
  const lb = transcript('B')
  // B starts first and they alternate
  for (let i = 0; i < Math.max(la.length, lb.length); i++) {
    if (lb[i]) r.readLine(b, lb[i])
    if (la[i]) r.readLine(a, la[i])
  }
  assert.equal(snapshot(r, a), snapshot(alone.r, A))
  assert.equal(snapshot(r, b), snapshot(alone.r, B))
  // and the readings themselves are what they should be
  assert.equal(a.queue.length, 0)
  assert.equal(a.links.filter(l => l.kind === 'end').length, 1)
  assert.equal(r.tokensThisTurn(a), 0) // a new turn began at the rewound prompt
  assert.equal(r.derivedTitle(a), 'queued A') // a rewind leaves the first prompt
  assert.deepEqual(a.dropped.slice(0, 2), ['Au1', 't:Ar1'])
  assert.equal(a.blocker, null)
  assert.equal(JSON.stringify(a.links.find(l => l.kind === 'workflow')), JSON.stringify({ kind: 'workflow', ts: Date.UTC(2026, 2, 2, 10, 0, 6), toolUseId: 'WA', runId: 'runA', taskId: null, name: 'A', summary: null, phases: [{ title: 'PA', detail: null }] }))
})

test('time without a timestamp is the latest time seen in that state only', () => {
  const { r } = makeReader()
  const a = r.openState()
  const b = r.openState()
  r.readLine(a, user('a1', null, 30, 'late'))
  r.readLine(b, user('b1', null, 5, 'early'))
  r.readLine(a, { type: 'system', subtype: 'compact_boundary' })
  r.readLine(b, { type: 'system', subtype: 'compact_boundary' })
  assert.equal(a.events[1].ts, Date.UTC(2026, 2, 2, 10, 0, 30))
  assert.equal(b.events[1].ts, Date.UTC(2026, 2, 2, 10, 0, 5))
  r.readLine(a, user('a2', 'a1', 10, 'out of order'))
  r.readLine(a, { type: 'system', subtype: 'compact_boundary', uuid: 'c2' })
  assert.equal(a.byId.get('c2')!.ts, Date.UTC(2026, 2, 2, 10, 0, 30)) // the largest so far
})

test('a state made by hand works, with fresh memory', () => {
  const { r } = makeReader()
  const st: TranscriptState = {
    events: [], byId: new Map(), changed: new Set(), dropped: [], title: null, firstPrompt: null, lastText: null,
    model: null, modelAt: 0, queue: [], queueChanged: false, absorbed: new Map(), claim: null, claimRewritten: null,
    links: [], turnAt: 0, builtIn: true, movedAt: 0, builtInBefore: true, blocker: null, account: [],
  }
  assert.equal(r.tokensThisTurn(st), 0)
  assert.equal(r.derivedTitle(st), null)
  r.readLine(st, qop('enqueue', 1, 'hello'))
  assert.equal(st.queue[0].id, 'q:1')
  r.readLine(st, user('u1', null, 2, 'hello'))
  r.readLine(st, assistant('a1', 'u1', 3, 'r1', [{ type: 'text', text: 'hi' }], {}, { usage: { output_tokens: 12 } }))
  assert.equal(st.events.length, 2)
  assert.equal(r.tokensThisTurn(st), 12)
  assert.equal(r.derivedTitle(st), 'hello')
  // a hand-made state is a session's state, not an agent's file
  r.readLine(st, user('h1', 'a1', 4, 'helper', { isSidechain: true }))
  assert.equal(st.byId.has('h1'), false)
})

test('odd input never throws: wrong types in every field of every line kind', () => {
  const { r } = makeReader()
  const weird: unknown[] = [null, undefined, 0, 1, -1, NaN, '', 'x', true, false, [], [null], {}, { a: 1 }, [{}], [{ type: 'text' }], [{ type: 'tool_result' }], [{ type: 'tool_use', id: 5 }], () => 1]
  const types = ['user', 'assistant', 'system', 'attachment', 'queue-operation', 'custom-title', 'ai-title', 'other', 5, null]
  const fields = ['uuid', 'parentUuid', 'timestamp', 'message', 'content', 'subtype', 'level', 'isMeta', 'isSidechain', 'forkedFrom', 'toolUseResult', 'promptSource', 'promptRewritten', 'isApiErrorMessage', 'attachment', 'operation', 'reason', 'commandUuid', 'customTitle', 'aiTitle', 'sourceToolUseID', 'apiErrorParams', 'isCompactSummary']
  const st = r.openState()
  const agent = r.openState(true)
  for (const type of types) {
    for (const f of fields) {
      for (const v of weird) {
        const line: Record<string, unknown> = { type, [f]: v }
        if (type === 'queue-operation') line.operation = f === 'operation' ? v : ['enqueue', 'remove', 'popAll', 'dequeue'][fields.indexOf(f) % 4]
        assert.doesNotThrow(() => r.readLine(st, line))
        assert.doesNotThrow(() => r.readLine(agent, line))
        assert.doesNotThrow(() => r.readLine(st, { type, message: { [f]: v, content: v, id: v, model: v, usage: v } }))
        assert.doesNotThrow(() => r.readLine(st, { type, attachment: { type: 'queued_command', [f]: v, prompt: v, commandMode: v, origin: v, usage: v, source_uuid: v } }))
      }
    }
  }
  for (const v of weird) assert.doesNotThrow(() => r.readLine(st, v))
  assert.doesNotThrow(() => r.readLine(null as any, {}))
  assert.doesNotThrow(() => r.readWhole(null as any))
  assert.doesNotThrow(() => r.readWhole('{"type":"user"}\n[1,2]\n"str"\n{bad'))
})

test('members called with null never throw', () => {
  const { r } = makeReader()
  const N = null as any
  const st = r.openState()
  const calls: (() => unknown)[] = [
    () => r.callSummary(N, N), () => r.mcpHint(N), () => r.rowSummary(N, N), () => r.nameOfWorkflow(N), () => r.phasesOfWorkflow(N),
    () => r.pathOfCall(N, N), () => r.shrinkInput(N), () => r.makeToolEvent(N, N, N, N), () => r.startsAgents(N),
    () => r.recordResult(N, N, N, N), () => r.readWaitingWords(N, N), () => r.readTaskEnd(N), () => r.linksFromResult(N, N, N, N, N, N),
    () => r.backgroundStart(N, N, N, N, N, N), () => r.finishLauncher(N, N, N), () => r.unwrapPasted(N), () => r.readUserContent(N),
    () => r.commandAsTyped(N), () => r.commandInPrompt(N, N), () => r.promptEvent(N, N, N), () => r.titleOfPrompt(N),
    () => r.reportFromCall(N, N), () => r.structuredAsText(N), () => r.derivedTitle(N), () => r.modelNamedIn(N), () => r.compareKey(N),
    () => r.queueForClients(N), () => r.unsentList(N), () => r.unsentWords(N, N), () => r.readLine(N, N), () => r.tokensThisTurn(N),
    () => r.readReplyBlock(N, N, N, N, N), () => r.readReplyBlock(st, N, N, N, N), () => r.readWhole(N), () => r.openState(N),
    () => r.recordResult(r.makeToolEvent('x', 'Bash', {}, 0), N, N, N), () => r.unsentList([N]), () => r.queueForClients([N]),
    () => r.visibleQueue(st), () => r.releaseHeld(st, N),
  ]
  for (const c of calls) assert.doesNotThrow(c)
  assert.equal(r.callSummary(N, N), '')
  assert.equal(r.readUserContent(N), null)
  assert.equal(r.compareKey(N), '')
  assert.equal(r.titleOfPrompt(N), '')
})
