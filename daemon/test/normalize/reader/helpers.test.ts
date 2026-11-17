// Part 2: task notifications, finishing launchers, background starts and links.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeReader, J } from './ports.ts'

const { r } = makeReader()

const note = (inner: string) => `  <task-notification>\n${inner}\n</task-notification>`

test('readTaskEnd: every field', () => {
  const t = note(`<task-id>a123</task-id>
<tool-use-id>toolu_1</tool-use-id>
<status>completed</status>
<summary>Agent "x" finished</summary>
<result> The report </result>
<usage><total_tokens>900</total_tokens><tool_uses>4</tool_uses><duration_ms>1234</duration_ms><agent_count>2</agent_count><agents_error>1</agents_error></usage>`)
  assert.equal(J(r.readTaskEnd(t)), J({
    taskId: 'a123', toolUseId: 'toolu_1', status: 'completed', summary: 'Agent "x" finished', result: 'The report',
    tokens: 900, toolUses: 4, durationMs: 1234, agentCount: 2, agentsError: 1, waiting: false,
  }))
})

test('readTaskEnd: required tags, missing and non-numeric numbers', () => {
  assert.equal(r.readTaskEnd(note('<status>completed</status>')), null)
  assert.equal(r.readTaskEnd(note('<task-id>a1</task-id>')), null)
  assert.equal(r.readTaskEnd(note('<task-id>a1</task-id><status>done</status>')), null)
  assert.equal(r.readTaskEnd('text <task-notification><task-id>a</task-id><status>failed</status></task-notification>'), null)
  assert.equal(r.readTaskEnd(42), null)
  assert.equal(r.readTaskEnd(note('<task-id>a1<status>failed</status>')), null) // no closing task-id
  for (const s of ['completed', 'failed', 'killed', 'stopped']) assert.equal(r.readTaskEnd(note(`<task-id>b1</task-id><status>${s}</status>`))!.status, s)
  const e = r.readTaskEnd(note('<task-id>b1</task-id><tool-use-id> </tool-use-id><status>killed</status><usage><total_tokens>12k</total_tokens><tool_uses>-1</tool_uses><duration_ms> 50 </duration_ms></usage>'))!
  assert.equal(e.toolUseId, null)
  assert.equal(e.summary, null)
  assert.equal(e.result, null)
  assert.equal(e.tokens, null)
  assert.equal(e.toolUses, null)
  assert.equal(e.durationMs, 50)
  assert.equal(e.agentCount, null)
  assert.equal(e.waiting, null)
  const noUsage = r.readTaskEnd(note('<task-id>b1</task-id><status>killed</status><total_tokens>5</total_tokens>'))!
  assert.equal(noUsage.tokens, null)
})

test('readTaskEnd: subagent_tokens against total_tokens', () => {
  const both = r.readTaskEnd(note('<task-id>w1</task-id><status>completed</status><usage><subagent_tokens>70</subagent_tokens><total_tokens>100</total_tokens></usage>'))!
  assert.equal(both.tokens, 70)
  const badSub = r.readTaskEnd(note('<task-id>w1</task-id><status>completed</status><usage><subagent_tokens>n/a</subagent_tokens><total_tokens>100</total_tokens></usage>'))!
  assert.equal(badSub.tokens, null) // the tag is there at all
  const total = r.readTaskEnd(note('<task-id>w1</task-id><status>completed</status><usage><total_tokens>100</total_tokens></usage>'))!
  assert.equal(total.tokens, 100)
})

test('readWaitingWords: each wording', () => {
  assert.equal(r.readWaitingWords('Agent is waiting on its own background work', null), true)
  assert.equal(r.readWaitingWords(null, 'there is background work of its own still running'), true)
  assert.equal(r.readWaitingWords('finished', 'background work of its own still running'), true)
  assert.equal(r.readWaitingWords(null, 'no live background children'), false)
  assert.equal(r.readWaitingWords('no live background children', null), false)
  assert.equal(r.readWaitingWords('Agent "x" finished  \n', null), false)
  assert.equal(r.readWaitingWords('unfinished', null), null)
  assert.equal(r.readWaitingWords('finished early', null), null)
  assert.equal(r.readWaitingWords(null, 'finished'), null)
  assert.equal(r.readWaitingWords(null, null), null)
  const t = r.readTaskEnd(note('<task-id>a1</task-id><status>completed</status><note>Agent is waiting on its own background work</note>'))!
  assert.equal(t.waiting, true)
})

test('finishLauncher', () => {
  const ev = r.makeToolEvent('t1', 'Agent', {}, 1000)
  assert.equal(r.finishLauncher(ev, { status: 'completed', summary: 's', durationMs: 77 }, 5000), true)
  assert.equal(J([ev.status, ev.output, ev.durationMs]), J(['done', null, 77]))
  assert.equal(r.finishLauncher(ev, { status: 'failed', summary: null, durationMs: null }, 5000), false) // not running
  assert.equal(ev.status, 'done')
  const f = r.makeToolEvent('t2', 'Agent', {}, 1000)
  r.finishLauncher(f, { status: 'failed', summary: null, durationMs: null }, 5000)
  assert.equal(J([f.status, f.output, f.durationMs]), J(['error', 'Failed', 4000]))
  const k = r.makeToolEvent('t3', 'Workflow', {}, 1000)
  r.finishLauncher(k, { status: 'killed', summary: '', durationMs: null }, 500)
  assert.equal(J([k.status, k.output, k.durationMs]), J(['done', 'Stopped', 0]))
  const s = r.makeToolEvent('t4', 'Workflow', {}, 1000)
  r.finishLauncher(s, { status: 'stopped', summary: 'Stopped by you', durationMs: null }, 1500)
  assert.equal(J([s.status, s.output, s.durationMs]), J(['done', 'Stopped by you', 500]))
  assert.equal(r.finishLauncher(null as any, null as any, 0), false)
})

test('backgroundStart: Monitor and Bash, each until, the output path', () => {
  const content = 'Started.\nOutput is being written to: /tmp/x/tasks/b1.output. Use Read.'
  const bash = r.backgroundStart('Bash', { command: 'npm test\n--watch', description: '  tests  ' }, 'tu1', { backgroundTaskId: 'b1' }, content, 100)
  assert.equal(J(bash), J({ taskId: 'b1', toolUseId: 'tu1', monitor: false, command: 'npm test', description: 'tests', until: 0, output: '/tmp/x/tasks/b1.output' }))
  const persistent = r.backgroundStart('Monitor', {}, null, { taskId: 'm1', persistent: true, timeoutMs: 5 }, [{ type: 'text', text: 'nothing' }], 100)
  assert.equal(J(persistent), J({ taskId: 'm1', toolUseId: null, monitor: true, command: null, description: null, until: null, output: null }))
  assert.equal(persistent!.until, Infinity)
  assert.equal(r.backgroundStart('Monitor', {}, null, { taskId: 'm1', timeoutMs: 500 }, '', 100)!.until, 600)
  assert.equal(r.backgroundStart('Monitor', {}, null, { taskId: 'm1', timeoutMs: -5 }, '', 100)!.until, 0)
  assert.equal(r.backgroundStart('Monitor', {}, null, { taskId: 'm1', timeoutMs: '5' }, '', 100)!.until, 0)
  assert.equal(r.backgroundStart('Bash', {}, null, { backgroundTaskId: 'b2', persistent: true }, '', 100)!.until, 0)
  assert.equal(r.backgroundStart('Bash', {}, null, { taskId: 'b2' }, '', 100), null)
  assert.equal(r.backgroundStart('Monitor', {}, null, { backgroundTaskId: 'b2' }, '', 100), null)
  assert.equal(r.backgroundStart('Bash', {}, null, { backgroundTaskId: '' }, '', 100), null)
  assert.equal(r.backgroundStart('Bash', {}, null, [{ backgroundTaskId: 'x' }], '', 100), null)
  assert.equal(r.backgroundStart('Read', {}, null, { backgroundTaskId: 'x' }, '', 100), null)
  // the longest run ending in .output; none: null
  assert.equal(r.backgroundStart('Bash', {}, null, { backgroundTaskId: 'b' }, 'Output is being written to: /a.output/b.output.txt', 1)!.output, '/a.output/b.output')
  assert.equal(r.backgroundStart('Bash', {}, null, { backgroundTaskId: 'b' }, 'Output is being written to: /a/log.txt', 1)!.output, null)
  assert.equal(r.backgroundStart('Bash', {}, null, { backgroundTaskId: 'b' }, 'Output is being written to:  /a.output', 1)!.output, null)
})

test('linksFromResult: each row gives one link', () => {
  const agent = r.makeToolEvent('tA', 'Agent', { description: 'in desc', subagent_type: 'explorer', run_in_background: true }, 1)
  agent.status = 'error'
  assert.equal(J(r.linksFromResult(agent, 'tA', { agentId: 'x', backgroundTaskId: 'b' }, 9)), J([{ kind: 'failed', ts: 9, toolUseId: 'tA' }]))

  const bash = r.makeToolEvent('tB', 'Bash', { command: 'serve' }, 1)
  const shell = r.linksFromResult(bash, 'tB', { backgroundTaskId: 'b5', agentId: 'z', resumedAgentId: 'q' }, 9, undefined, 'Output is being written to: /t/tasks/b5.output')
  assert.equal(J(shell), J([{ kind: 'shell', ts: 9, taskId: 'b5', toolUseId: 'tB', monitor: false, command: 'serve', description: null, until: 0, output: '/t/tasks/b5.output' }]))

  agent.status = 'done'
  const ag = r.linksFromResult(agent, 'tA', { agentId: 'a1', status: 'completed', content: [{ type: 'text', text: 'Done.' }], totalTokens: 50, totalToolUseCount: 3, totalDurationMs: 'x', resolvedModel: ' opus ' }, 9)
  assert.equal(J(ag), J([{ kind: 'agent', ts: 9, toolUseId: 'tA', agentId: 'a1', label: 'in desc', type: 'explorer', model: 'opus', background: true, report: { result: 'Done.', tokens: 50, toolUses: 3, durationMs: null } }]))
  const ag2 = r.linksFromResult(r.makeToolEvent('tC', 'Task', {}, 1), 'tC', { agentId: 'a2', description: ' Own ', agentType: 'kind', status: 'async_launched' }, 9)
  assert.equal(J(ag2), J([{ kind: 'agent', ts: 9, toolUseId: 'tC', agentId: 'a2', label: 'Own', type: 'kind', model: null, background: true, report: null }]))
  const ag3 = r.linksFromResult(r.makeToolEvent('tC', 'Task', {}, 1), 'tC', { agentId: 'a2', isAsync: false, status: 'completed', content: [] }, 9)
  assert.equal(J(ag3), J([{ kind: 'agent', ts: 9, toolUseId: 'tC', agentId: 'a2', label: null, type: null, model: null, background: false, report: { result: null, tokens: null, toolUses: null, durationMs: null } }]))
  const ag4 = r.linksFromResult(r.makeToolEvent('tC', 'Task', {}, 1), 'tC', { agentId: 'a2', isAsync: true }, 9)
  assert.equal((ag4[0] as any).background, true)
  // no event: needs a prompt and a launched or completed status
  assert.equal(r.linksFromResult(undefined, 'tX', { agentId: 'a3', prompt: 'go', status: 'remote_launched' }, 9).length, 1)
  assert.equal(r.linksFromResult(undefined, 'tX', { agentId: 'a3', prompt: 'go', status: 'completed', content: 'x' }, 9).length, 1)
  assert.deepEqual(r.linksFromResult(undefined, 'tX', { agentId: 'a3', status: 'completed' }, 9), [])
  assert.deepEqual(r.linksFromResult(undefined, 'tX', { agentId: 'a3', prompt: 'go', status: 'running' }, 9), [])
  // an event of another tool with agentId: not an agent link
  assert.deepEqual(r.linksFromResult(r.makeToolEvent('tR', 'Read', {}, 1), 'tR', { agentId: 'a3', prompt: 'p', status: 'completed' }, 9), [])

  const wf = r.makeToolEvent('tW', 'Workflow', { script: "name: 'review'" }, 1)
  const script = "phases: [{ title: 'Scan' }]"
  assert.equal(J(r.linksFromResult(wf, 'tW', { runId: 'r1', workflowName: '  ', summary: ' s ', resumedAgentId: 'q' }, 9, script)), J([{ kind: 'workflow', ts: 9, toolUseId: 'tW', runId: 'r1', taskId: null, name: 'review', summary: 's', phases: [{ title: 'Scan', detail: null }] }]))
  assert.equal(J(r.linksFromResult(wf, 'tW', { taskId: 'w9', workflowName: ' Named ', runId: 5 }, 9)), J([{ kind: 'workflow', ts: 9, toolUseId: 'tW', runId: null, taskId: 'w9', name: 'Named', summary: null, phases: [] }]))

  assert.equal(J(r.linksFromResult(undefined, 'tZ', { resumedAgentId: 'a7', task_id: 't', task_type: 'local_agent' }, 9)), J([{ kind: 'resume', ts: 9, agentId: 'a7' }]))
  assert.equal(J(r.linksFromResult(undefined, 'tZ', { task_id: 'w2', task_type: 'local_workflow' }, 9)), J([{ kind: 'stop', ts: 9, taskId: 'w2' }]))
  assert.equal(J(r.linksFromResult(undefined, 'tZ', { task_id: 'a2', task_type: 'local_agent' }, 9)), J([{ kind: 'stop', ts: 9, taskId: 'a2' }]))
  assert.deepEqual(r.linksFromResult(undefined, 'tZ', { task_id: 'b2', task_type: 'local_bash' }, 9), [])
  const stop = r.makeToolEvent('tS', 'TaskStop', { task_id: 'given', shell_id: 'sh' }, 1)
  assert.equal(J(r.linksFromResult(stop, 'tS', { task_id: 'from-result' }, 9)), J([{ kind: 'stop', ts: 9, taskId: 'from-result' }]))
  assert.equal(J(r.linksFromResult(stop, 'tS', { message: 'ok' }, 9)), J([{ kind: 'stop', ts: 9, taskId: 'given' }]))
  const stop2 = r.makeToolEvent('tS', 'TaskStop', { task_id: null, shell_id: 'sh' }, 1)
  assert.equal(J(r.linksFromResult(stop2, 'tS', {}, 9)), J([{ kind: 'stop', ts: 9, taskId: 'sh' }]))
  stop2.status = 'error'
  assert.deepEqual(r.linksFromResult(stop2, 'tS', {}, 9), [])
  // rows 2 to 6 need an object structured
  const wfNo = r.makeToolEvent('tW', 'Workflow', {}, 1)
  assert.deepEqual(r.linksFromResult(wfNo, 'tW', 'text', 9), [])
  assert.deepEqual(r.linksFromResult(wfNo, 'tW', [{ runId: 'x' }], 9), [])
  assert.deepEqual(r.linksFromResult(undefined, 'tZ', null, 9), [])
  assert.deepEqual(r.linksFromResult(null as any, null as any, undefined, 9), [])
})

test('structuredAsText and reportFromCall', () => {
  assert.equal(r.structuredAsText(null), null)
  assert.equal(r.structuredAsText(undefined), null)
  assert.equal(r.structuredAsText('s'), 's')
  assert.equal(r.structuredAsText({ summary: 'sum', x: 1 }), 'sum')
  assert.equal(r.structuredAsText({ summary: 3 }), '{\n  "summary": 3\n}')
  assert.equal(r.structuredAsText([1]), '[\n  1\n]')
  assert.equal(r.structuredAsText(5), '5')
  const c: any = {}
  c.c = c
  assert.equal(r.structuredAsText(c), null)
  assert.equal(r.structuredAsText(() => 1), null)
  assert.equal(r.reportFromCall('SubagentHandback', { message: 'All done' }), 'All done')
  assert.equal(r.reportFromCall('SubagentHandback', { message: 5 }), null)
  assert.equal(r.reportFromCall('SubagentHandback', null), null)
  assert.equal(r.reportFromCall('StructuredOutput', { a: 1 }), '{\n  "a": 1\n}')
  assert.equal(r.reportFromCall('StructuredOutput', { summary: 'S' }), 'S')
  assert.equal(r.reportFromCall('Bash', { message: 'x' }), null)
})
