// Change 1: six readings made exact.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeReader, J, ts, at } from './ports.ts'

const { r } = makeReader()

test('change 1: backgroundStart output path needs a name before .output', () => {
  const out = (text: string) => r.backgroundStart('Bash', {}, null, { backgroundTaskId: 'b' }, text, 1)!.output
  assert.equal(out('Output is being written to: .output'), null)
  assert.equal(out('Output is being written to: x.output'), 'x.output')
  assert.equal(out('Output is being written to: /t/b1.output.outputx more'), '/t/b1.output.output')
})

test('change 1: a timestamp that does not read as a date gives NaN', () => {
  const { r } = makeReader()
  const st = r.openState()
  st.movedAt = at(100)
  r.readLine(st, { type: 'user', uuid: 'a1', timestamp: ts(5), message: { role: 'user', content: 'first' } })
  r.readLine(st, { type: 'user', timestamp: 'not a date', message: { role: 'user', content: 'second' } })
  const bad = st.byId.get('u:NaN')
  assert.ok(bad, 'event id u:NaN')
  assert.ok(Number.isNaN(bad!.ts))
  // The latest time seen does not change: a line without a timestamp takes ts(5).
  r.readLine(st, { type: 'user', timestamp: null, message: { role: 'user', content: 'third' } })
  assert.ok(st.byId.has(`u:${at(5)}`))
  // Not inherited: an assistant answer with an unreadable time makes its account note even though
  // the latest time seen (before movedAt) would have made it inherited.
  r.readLine(st, { type: 'assistant', uuid: 'a9', timestamp: 'garbage', message: { id: 'r9', model: 'm', content: [{ type: 'text', text: 'hi' }] } })
  assert.equal(st.account.length, 1)
  assert.equal(st.account[0].kind, 'healthy')
})

test('change 1: Task and Agent summaries fall back to the word subagent', () => {
  assert.equal(r.callSummary('Agent', {}), 'subagent')
  assert.equal(r.callSummary('Task', { subagent: 'helper' }), 'subagent')
  assert.equal(r.callSummary('Task', { subagent_type: 'explorer' }), 'explorer')
})

test('change 1: an MCP row with no hint is the server name', () => {
  assert.equal(r.rowSummary('mcp__srv__do_thing', {}), 'srv')
  assert.equal(r.rowSummary('mcp__', {}), 'mcp__')
  assert.equal(r.rowSummary('mcp____x', {}), 'mcp____x')
})

test('change 1: input that cannot be made into JSON', () => {
  const cyclic: any = { a: 1 }
  cyclic.self = cyclic
  assert.throws(() => r.shrinkInput({ ok: 'fine', c: cyclic }))
  const arr: any[] = []
  arr.push(arr)
  assert.throws(() => r.shrinkInput({ arr }))
  const ev = r.makeToolEvent('t1', 'Bash', { command: 'ls', c: cyclic } as any, 1)
  assert.deepEqual(ev.input, {})
  assert.deepEqual(r.shrinkInput('x' as any), {})
  assert.deepEqual(r.shrinkInput(5 as any), {})
})

test('change 1: linksFromResult rows 4 and 7', () => {
  const stop = r.makeToolEvent('tS', 'TaskStop', { task_id: 'given', shell_id: 'sh' }, 1)
  const want = J([{ kind: 'stop', ts: 9, taskId: 'given' }])
  for (const s of [null, undefined, [1, 2], 'text', { other: 1 }]) assert.equal(J(r.linksFromResult(stop, 'tS', s, 9)), want)
  const empty = r.makeToolEvent('tS', 'TaskStop', { task_id: '', shell_id: 'sh' }, 1)
  assert.deepEqual(r.linksFromResult(empty, 'tS', null, 9), [])
  const shell = r.makeToolEvent('tS', 'TaskStop', { shell_id: 'sh' }, 1)
  assert.equal(J(r.linksFromResult(shell, 'tS', null, 9)), J([{ kind: 'stop', ts: 9, taskId: 'sh' }]))

  const wf = r.makeToolEvent('tW', 'Workflow', {}, 1)
  wf.summary = ''
  assert.equal((r.linksFromResult(wf, 'tW', { runId: 'r1' }, 9)[0] as any).name, '')
  wf.summary = '  spaced '
  assert.equal((r.linksFromResult(wf, 'tW', { runId: 'r1', workflowName: ' ' }, 9)[0] as any).name, '  spaced ')
  assert.equal((r.linksFromResult(wf, 'tW', { runId: 'r1', workflowName: ' N ' }, 9)[0] as any).name, 'N')
})
