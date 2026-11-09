import { test } from 'node:test'
import assert from 'node:assert/strict'
import { json, newReader } from './fakes.ts'

const { r } = newReader()

test('callSummary for each tool', () => {
  assert.equal(r.callSummary('Bash', { command: 'ls -la\necho hi' }), 'ls -la')
  assert.equal(r.callSummary('Bash', {}), '')
  assert.equal(r.callSummary('Bash', undefined as any), '')
  assert.equal(r.callSummary('Read', { file_path: '/a/b/c.ts' }), 'b/c.ts')
  assert.equal(r.callSummary('Write', { file_path: '/c.ts' }), 'c.ts')
  assert.equal(r.callSummary('Edit', { file_path: 'c.ts' }), 'c.ts')
  assert.equal(r.callSummary('MultiEdit', { file_path: 'x/c.ts' }), 'x/c.ts')
  assert.equal(r.callSummary('NotebookEdit', { notebook_path: '/n/b.ipynb' }), 'n/b.ipynb')
  assert.equal(r.callSummary('Read', { file_path: 3 }), '')
  assert.equal(r.callSummary('Grep', { pattern: 'foo', path: '/src/lib' }), '“foo” in src/lib')
  assert.equal(r.callSummary('Grep', { pattern: 'foo' }), '“foo”')
  assert.equal(r.callSummary('Grep', {}), '“”')
  assert.equal(r.callSummary('Glob', { pattern: '**/*.ts' }), '**/*.ts')
  assert.equal(r.callSummary('WebFetch', { url: 'https://x' }), 'https://x')
  assert.equal(r.callSummary('WebSearch', { query: 'q' }), 'q')
  assert.equal(r.callSummary('Task', { description: 'Look', subagent_type: 'Explore' }), 'Look')
  assert.equal(r.callSummary('Agent', { subagent_type: 'Explore' }), 'Explore')
  assert.equal(r.callSummary('Agent', {}), 'subagent')
  assert.equal(r.callSummary('Workflow', { name: ' flow ' }), 'flow')
  assert.equal(r.callSummary('TodoWrite', {}), 'Update the to-do list')
  assert.equal(r.callSummary('AskUserQuestion', {}), 'A question for you')
  assert.equal(r.callSummary('ExitPlanMode', {}), 'Plan ready for review')
  assert.equal(r.callSummary('mcp__github__create_issue', {}), 'github · create_issue')
  assert.equal(r.callSummary('Other', {}), 'Other')
})

test('mcpHint: preferences and rules', () => {
  assert.equal(r.mcpHint({ title: 'T', query: 'Q', entity_id: 'E' }), 'E')
  assert.equal(r.mcpHint({ title: 'T', query: 'Q' }), 'Q')
  assert.equal(r.mcpHint({ zzz: 'other', title: 'T' }), 'T')
  assert.equal(r.mcpHint({ id: 42 }), '42')
  assert.equal(r.mcpHint({ id: Infinity, other: 'x' }), 'x')
  assert.equal(r.mcpHint({ other: 42 }), null) // numbers only for preferred keys
  assert.equal(r.mcpHint({ id: ['a', 'b', 'c'] }), 'a +2')
  assert.equal(r.mcpHint({ id: ['a'] }), 'a')
  assert.equal(r.mcpHint({ id: [] , name: 'n' }), 'n')
  assert.equal(r.mcpHint({ id: [[7, 8], 9] }), '7 +1 +1')
  assert.equal(r.mcpHint({ other: ['a'] }), null)
  // secret-looking keys are skipped
  assert.equal(r.mcpHint({ api_key: 'k', Token: 't', passwd: 'p', SECRET: 's', authHeader: 'a', cookie: 'c', credentials: 'c', bearer: 'b', signature: 's', privateThing: 'p', ok: 'fine' }), 'fine')
  // tidying and the first non-empty line
  assert.equal(r.mcpHint({ query: '\n   \n  hello    world \nsecond' }), 'hello world')
  assert.equal(r.mcpHint({ query: '   ' }), null)
  assert.equal(r.mcpHint({ other: 'a\nb' }), null) // line break, not preferred
  assert.equal(r.mcpHint({ other: 'x'.repeat(121) }), null)
  assert.equal(r.mcpHint({ other: 'word '.repeat(24) }), ('word '.repeat(16)).slice(0, 79) + '…')
  assert.equal(r.mcpHint({ query: 'word '.repeat(30) }), ('word '.repeat(16)).slice(0, 79) + '…')
  assert.equal(r.mcpHint({ url: 'data:image/png;base64,AAAA' }), null)
  assert.equal(r.mcpHint({ id: 'A1'.repeat(20) }), null) // a blob
  assert.equal(r.mcpHint({ path: '/' + 'abcdefghij1'.repeat(4) }), '/' + 'abcdefghij1'.repeat(4)) // starts with /
  assert.equal(r.mcpHint({ path: 'abcdefghij1'.repeat(4) }), null)
  assert.equal(r.mcpHint({ id: 'XY'.repeat(20) }), 'XY'.repeat(20)) // no digit
  assert.equal(r.mcpHint({ query: 'token=abc12345' }), 'token=•••')
  assert.equal(r.mcpHint({ query: 'sk-' + 'a'.repeat(30), title: 'T' }), 'T') // only a mask
  assert.equal(r.mcpHint('nope' as any), null)
  assert.equal(r.mcpHint(null as any), null)
})

test('rowSummary', () => {
  assert.equal(r.rowSummary('Read', { file_path: '/a/b' }), 'a/b')
  assert.equal(r.rowSummary('mcp__srv__do_thing', { query: 'q' }), 'q')
  assert.equal(r.rowSummary('mcp__srv__do_thing', {}), 'srv')
  assert.equal(r.rowSummary('mcp__', {}), 'mcp__')
})

test('workflow names', () => {
  assert.equal(r.nameOfWorkflow({ script: 'export const meta = { name: "  Big run  ", x: 1 }' }), 'Big run')
  assert.equal(r.nameOfWorkflow({ script: "meta = {name:'a\\'b'}" }), "a'b")
  assert.equal(r.nameOfWorkflow({ script: 'meta = {name: `' + 'n'.repeat(100) + '`}' }), 'n'.repeat(80))
  assert.equal(r.nameOfWorkflow({ script: ' '.repeat(8000) + 'name: "late"', name: 'given' }), 'given')
  assert.equal(r.nameOfWorkflow({ script: 'rename: "x"', name: 'given' }), 'given') // word boundary
  assert.equal(r.nameOfWorkflow({ script: 'name: "  "', name: '  ' , scriptPath: '/w/flows/deploy.flow.js' }), 'deploy.flow')
  assert.equal(r.nameOfWorkflow({ scriptPath: '' }), 'workflow')
  assert.equal(r.nameOfWorkflow({}), 'workflow')
})

test('workflow phases', () => {
  assert.deepEqual(r.phasesOfWorkflow(42), [])
  assert.deepEqual(r.phasesOfWorkflow('no phases here'), [])
  assert.deepEqual(r.phasesOfWorkflow('phases: [ {title: "A"}'), []) // no matching ]
  const script = `meta = { phases: [
    { title: "Scan ]", detail: 'look [here]' },
    { detail: "before", title: 'Fix' },
    { title: \`Nested\`, extra: [1, [2]], more: "}" },
    { title: "  " },
    { title: x },
  ], after: [ { title: "Not a phase" } ] }`
  assert.deepEqual(r.phasesOfWorkflow(script), [
    { title: 'Scan ]', detail: 'look [here]' },
    { title: 'Fix', detail: 'before' },
    { title: 'Nested', detail: null },
  ])
  // detail belongs to its own object only
  assert.deepEqual(r.phasesOfWorkflow('phases: [{title: "A"}, {title: "B", detail: "b"}]'), [{ title: 'A', detail: null }, { title: 'B', detail: 'b' }])
  // limits
  const many = 'phases: [' + Array.from({ length: 25 }, (_, i) => `{title: "P${i}"}`).join(',') + ']'
  assert.equal(r.phasesOfWorkflow(many).length, 20)
  const long = r.phasesOfWorkflow(`phases: [{title: "${'t'.repeat(70)}", detail: " ${'d'.repeat(250)} "}]`)
  assert.deepEqual(long, [{ title: 't'.repeat(60), detail: 'd'.repeat(200) }])
  assert.deepEqual(r.phasesOfWorkflow(' '.repeat(20000) + 'phases: [{title: "A"}]'), [])
  assert.deepEqual(r.phasesOfWorkflow(' '.repeat(19985) + 'phases: [{title: "A"}]'), []) // ] beyond 20000
})

test('pathOfCall, shrinkInput and makeToolEvent', () => {
  assert.equal(r.pathOfCall('Read', { file_path: '/x' }), '/x')
  assert.equal(r.pathOfCall('NotebookEdit', { notebook_path: '/n' }), '/n')
  assert.equal(r.pathOfCall('Bash', { file_path: '/x' }), null)
  assert.equal(r.pathOfCall('Read', { file_path: 1 }), null)
  const big = { a: 'x'.repeat(9000) }
  const arr = Array.from({ length: 1000 }, () => 'abcdefghij')
  const shrunk = r.shrinkInput({ content: 'c'.repeat(5000), command: 'b'.repeat(3000), small: { a: 1 }, big, arr, n: 5, z: null })
  assert.equal((shrunk.content as string).length, 4000)
  assert.equal((shrunk.command as string).length, 2000)
  assert.deepEqual(Object.keys(shrunk), ['content', 'command', 'small', 'big', 'arr', 'n', 'z'])
  assert.deepEqual(shrunk.small, { a: 1 })
  assert.equal(shrunk.big, '{…}')
  assert.equal(shrunk.arr, '[1000 items]')
  assert.equal(shrunk.n, 5)
  assert.equal(shrunk.z, null)
  assert.deepEqual(r.shrinkInput(undefined as any), {})
  const ev = r.makeToolEvent('tu1', 'Read', { file_path: '/a/b.ts' }, 5)
  assert.equal(JSON.stringify(ev), JSON.stringify({
    id: 'tu1', kind: 'tool', ts: 5, toolUseId: 'tu1', name: 'Read', summary: 'a/b.ts', input: { file_path: '/a/b.ts' },
    status: 'running', output: null, exitCode: null, durationMs: null, diff: null, path: '/a/b.ts',
  }))
  const loop: any = {}
  loop.self = loop
  assert.deepEqual(r.makeToolEvent('t', 'X', { loop }, 0).input, {})
  assert.ok(r.agentStarters.has('Agent') && r.agentStarters.has('Task') && r.agentStarters.size === 2)
  assert.ok(r.startsAgents('Workflow') && r.startsAgents('Task') && !r.startsAgents('Bash'))
})

test('recordResult: background agent launches', () => {
  const ev = r.makeToolEvent('w1', 'Workflow', { name: 'w' }, 0)
  r.recordResult(ev, { content: 'Launched' }, { status: 'async_launched', workflowName: 'Deploy' }, 10)
  assert.equal(ev.status, 'running')
  assert.equal(ev.output, null)
  assert.equal(ev.summary, 'Deploy')
  assert.equal(ev.durationMs, null)
  const a = r.makeToolEvent('a1', 'Agent', { description: 'd' }, 0)
  r.recordResult(a, { content: 'x' }, { status: 'remote_launched', workflowName: 'nope' }, 10)
  assert.equal(a.summary, 'd')
  assert.equal(a.status, 'running')
  // an error isn't a launch
  const b = r.makeToolEvent('a2', 'Agent', {}, 0)
  r.recordResult(b, { content: 'bad', is_error: true }, { status: 'async_launched' }, 10)
  assert.equal(b.status, 'error')
  assert.equal(b.exitCode, null)
})

test('recordResult: foreground agent report and timing', () => {
  const ev = r.makeToolEvent('a1', 'Task', {}, 100)
  r.recordResult(ev, { content: 'ignored' }, { status: 'completed', content: [{ type: 'text', text: 'Report' }, { type: 'image' }], totalDurationMs: 50 }, 9999)
  assert.equal(ev.output, 'Report\n[image]')
  assert.equal(ev.durationMs, 50)
  assert.equal(ev.status, 'done')
  const other = r.makeToolEvent('x', 'Workflow', {}, 100)
  r.recordResult(other, { content: 'own' }, { status: 'completed', content: [{ type: 'text', text: 'R' }], totalDurationMs: 50 }, 300)
  assert.equal(other.output, 'own')
  assert.equal(other.durationMs, 200)
  const back = r.makeToolEvent('y', 'Bash', {}, 500)
  r.recordResult(back, { content: 'ok' }, null, 100)
  assert.equal(back.durationMs, 0)
})

test('recordResult: diffs', () => {
  const ev = r.makeToolEvent('w', 'Write', { file_path: '/p/new.txt' }, 0)
  r.recordResult(ev, { content: 'ok' }, { type: 'create', content: 'a\nb' }, 1)
  assert.deepEqual(ev.diff, { path: '/p/new.txt', added: 2, removed: 0, hunks: [{ oldStart: 0, oldLines: 0, newStart: 1, newLines: 2, lines: ['+a', '+b'] }] })
  const many = r.makeToolEvent('w2', 'Write', { file_path: '/p' }, 0)
  r.recordResult(many, { content: 'ok' }, { type: 'create', filePath: '/q', content: 'x\n'.repeat(500) }, 1)
  assert.equal(many.diff!.path, '/q')
  assert.equal(many.diff!.added, 400)
  assert.equal(many.diff!.hunks[0].lines.length, 400)
  const ed = r.makeToolEvent('e', 'Edit', { file_path: '/p/e.ts' }, 0)
  const hunk = (i: number) => ({ oldStart: i, oldLines: 2, newStart: i, newLines: 2, lines: [' ctx', '-old', '+new', '+more'], junk: 1 })
  r.recordResult(ed, { content: 'ok' }, { filePath: '/p/e.ts', structuredPatch: Array.from({ length: 45 }, (_, i) => hunk(i)) }, 1)
  assert.equal(ed.diff!.hunks.length, 40)
  assert.equal(ed.diff!.added, 80)
  assert.equal(ed.diff!.removed, 40)
  assert.deepEqual(Object.keys(ed.diff!.hunks[0]), ['oldStart', 'oldLines', 'newStart', 'newLines', 'lines'])
  const longHunk = r.makeToolEvent('e2', 'Edit', { file_path: '/p/e.ts' }, 0)
  r.recordResult(longHunk, { content: 'ok' }, { structuredPatch: [{ oldStart: 1, oldLines: 1, newStart: 1, newLines: 1, lines: Array(450).fill('+x') }, { oldStart: 9 }] }, 1)
  assert.equal(longHunk.diff!.added, 400)
  assert.deepEqual(longHunk.diff!.hunks[1].lines, [])
  assert.equal(longHunk.diff!.path, '/p/e.ts')
  // no diff: left alone
  const keep = r.makeToolEvent('k', 'Edit', {}, 0)
  keep.diff = { path: 'kept', added: 0, removed: 0, hunks: [] }
  r.recordResult(keep, { content: 'ok' }, { structuredPatch: [] }, 1)
  assert.equal(keep.diff.path, 'kept')
  const nopath = r.makeToolEvent('np', 'Bash', {}, 0)
  r.recordResult(nopath, { content: 'ok' }, { type: 'create', content: '' }, 1)
  assert.equal(nopath.diff!.path, '')
})

test('recordResult: Bash output, background notes, exit codes', () => {
  const a = r.makeToolEvent('b1', 'Bash', { command: 'x' }, 0)
  r.recordResult(a, { content: 'ignored' }, { stdout: 'out', stderr: 'err' }, 5)
  assert.equal(a.output, 'out\nerr')
  assert.equal(a.exitCode, 0)
  assert.equal(a.status, 'done')
  const b = r.makeToolEvent('b2', 'Bash', {}, 0)
  r.recordResult(b, { content: 'x' }, { stdout: '', stderr: 'err' }, 5)
  assert.equal(b.output, 'err')
  const c = r.makeToolEvent('b3', 'Bash', {}, 0)
  r.recordResult(c, { content: 'Started.\nCommand running in background with ID: bg7. Output at /tmp/x' }, { stdout: '', stderr: '', backgroundTaskId: 'bg7' }, 5)
  assert.equal(c.output, 'Command running in background with ID: bg7. Output at /tmp/x')
  const d = r.makeToolEvent('b4', 'Bash', {}, 0)
  r.recordResult(d, { content: 'nothing' }, { stdout: 'hello', backgroundTaskId: 'bg8' }, 5)
  assert.equal(d.output, 'hello\nCommand running in background with ID: bg8.')
  const e = r.makeToolEvent('b5', 'Bash', {}, 0)
  r.recordResult(e, { content: 'x' }, { stdout: 'see bg9 here', backgroundTaskId: 'bg9' }, 5)
  assert.equal(e.output, 'see bg9 here\nCommand running in background with ID: bg9.')
  const f = r.makeToolEvent('b6', 'Bash', {}, 0)
  r.recordResult(f, { is_error: true, content: [{ type: 'text', text: 'Exit code 3\nfail Exit code 4' }] }, 'Error: x', 5)
  assert.equal(f.exitCode, 3)
  assert.equal(f.status, 'error')
  const g = r.makeToolEvent('b7', 'Bash', {}, 0)
  r.recordResult(g, { is_error: true, content: 'boom' }, undefined, 5)
  assert.equal(g.exitCode, 1)
  const h = r.makeToolEvent('b8', 'Grep', {}, 0)
  r.recordResult(h, { is_error: true, content: 'Exit code 2' }, undefined, 5)
  assert.equal(h.exitCode, 2)
  const i = r.makeToolEvent('b9', 'Grep', {}, 0)
  r.recordResult(i, { content: 'Exit code 2' }, undefined, 5)
  assert.equal(i.exitCode, null)
  const big = r.makeToolEvent('b10', 'Bash', {}, 0)
  r.recordResult(big, { content: 'y'.repeat(70000) }, undefined, 5)
  assert.equal(big.output!.length, 65536 + 2)
})

test('recordResult: Read', () => {
  const a = r.makeToolEvent('r1', 'Read', { file_path: '/x/a.ts' }, 0)
  r.recordResult(a, { content: 'l1\nl2\nl3' }, { type: 'text', file: {} }, 5)
  assert.equal(a.output, '3 lines')
  const b = r.makeToolEvent('r2', 'Read', { file_path: '/tmp/s/tasks/b_7-x.output' }, 0)
  r.recordResult(b, { content: 'z'.repeat(5000) }, undefined, 5)
  assert.equal(b.output, '…\n' + 'z'.repeat(4096))
  const c = r.makeToolEvent('r3', 'Read', { file_path: '/x' }, 0)
  r.recordResult(c, { content: '' }, undefined, 5)
  assert.equal(c.output, '')
})

test('readWaitingWords and readTaskEnd', () => {
  assert.equal(r.readWaitingWords('Agent is waiting on its own background work', null), true)
  assert.equal(r.readWaitingWords(null, 'has background work of its own still running'), true)
  assert.equal(r.readWaitingWords('x', 'no live background children'), false)
  assert.equal(r.readWaitingWords('Agent "x" finished  ', null), false)
  assert.equal(r.readWaitingWords('unfinished', null), null)
  assert.equal(r.readWaitingWords('finished early', null), null)
  assert.equal(r.readWaitingWords(null, null), null)

  assert.equal(r.readTaskEnd(5), null)
  assert.equal(r.readTaskEnd('hello <task-notification>'), null)
  assert.equal(r.readTaskEnd('<task-notification><task-id>a1</task-id><status>running</status></task-notification>'), null)
  assert.equal(r.readTaskEnd('<task-notification><task-id> </task-id><status>completed</status></task-notification>'), null)
  const text = `  <task-notification>
<task-id>a12</task-id>
<tool-use-id></tool-use-id>
<status> completed </status>
<summary>Agent "x" finished</summary>
<result>All done</result>
<usage><subagent_tokens>1200</subagent_tokens><tool_uses>7</tool_uses><duration_ms>12x</duration_ms><agent_count></agent_count></usage>
</task-notification>`
  assert.equal(JSON.stringify(r.readTaskEnd(text)), JSON.stringify({
    taskId: 'a12', toolUseId: null, status: 'completed', summary: 'Agent "x" finished', result: 'All done',
    tokens: 1200, toolUses: 7, durationMs: null, agentCount: null, agentsError: null, waiting: false,
  }))
  const total = r.readTaskEnd('<task-notification><task-id>w1</task-id><tool-use-id>tu</tool-use-id><status>failed</status><note>waiting on its own background work</note><usage><total_tokens>5</total_tokens><agents_error>2</agents_error><agent_count>3</agent_count></usage></task-notification>')!
  assert.equal(total.tokens, 5)
  assert.equal(total.toolUseId, 'tu')
  assert.equal(total.summary, null)
  assert.equal(total.agentCount, 3)
  assert.equal(total.agentsError, 2)
  assert.equal(total.waiting, true)
})

test('finishLauncher', () => {
  const ev = r.makeToolEvent('a', 'Agent', {}, 100)
  assert.equal(r.finishLauncher(ev, { status: 'completed', summary: 's', durationMs: null }, 400), true)
  assert.deepEqual([ev.status, ev.output, ev.durationMs], ['done', null, 300])
  assert.equal(r.finishLauncher(ev, { status: 'failed', summary: null, durationMs: 1 }, 400), false)
  const f = r.makeToolEvent('b', 'Agent', {}, 100)
  r.finishLauncher(f, { status: 'failed', summary: null, durationMs: 7 }, 50)
  assert.deepEqual([f.status, f.output, f.durationMs], ['error', 'Failed', 7])
  const k = r.makeToolEvent('c', 'Agent', {}, 100)
  r.finishLauncher(k, { status: 'killed', summary: null, durationMs: null }, 50)
  assert.deepEqual([k.status, k.output, k.durationMs], ['done', 'Stopped', 0])
  const s = r.makeToolEvent('d', 'Agent', {}, 100)
  r.finishLauncher(s, { status: 'stopped', summary: 'By you', durationMs: null }, 150)
  assert.equal(s.output, 'By you')
})

test('backgroundStart', () => {
  assert.equal(r.backgroundStart('Bash', {}, 't', null, '', 0), null)
  assert.equal(r.backgroundStart('Bash', {}, 't', { backgroundTaskId: '' }, '', 0), null)
  assert.equal(r.backgroundStart('Read', {}, 't', { backgroundTaskId: 'b1' }, '', 0), null)
  assert.equal(r.backgroundStart('Bash', {}, 't', { taskId: 'b1' }, '', 0), null)
  assert.equal(JSON.stringify(r.backgroundStart('Bash', { command: 'npm test\nmore', description: '  Run tests ' }, 'tu', { backgroundTaskId: 'b1' },
    [{ type: 'text', text: 'Output is being written to: /tmp/tasks/b1.output now' }], 10)), JSON.stringify({
    taskId: 'b1', toolUseId: 'tu', monitor: false, command: 'npm test', description: 'Run tests', until: 0, output: '/tmp/tasks/b1.output',
  }))
  const m = r.backgroundStart('Monitor', { description: ' ' }, null, { taskId: 'm1', timeoutMs: 500 }, 'none', 10)!
  assert.deepEqual([m.monitor, m.until, m.command, m.description, m.output, m.toolUseId], [true, 510, null, null, null, null])
  assert.equal(r.backgroundStart('Monitor', {}, null, { taskId: 'm1', persistent: true, timeoutMs: 5 }, '', 10)!.until, Infinity)
  assert.equal(r.backgroundStart('Monitor', {}, null, { taskId: 'm1', timeoutMs: -5 }, '', 10)!.until, 0)
  assert.equal(r.backgroundStart('Monitor', undefined, null, { taskId: 'm1' }, '', 10)!.command, null)
})

test('linksFromResult: every rule', () => {
  const failed = r.makeToolEvent('a', 'Agent', {}, 0)
  failed.status = 'error'
  assert.deepEqual(r.linksFromResult(failed, 'a', { agentId: 'x' }, 5), [{ kind: 'failed', ts: 5, toolUseId: 'a' }])
  // not an object: the stop rule
  assert.deepEqual(r.linksFromResult(undefined, 'a', 'text', 5), [])
  const stop = r.makeToolEvent('s', 'TaskStop', { shell_id: 'b9' }, 0)
  assert.deepEqual(r.linksFromResult(stop, 's', null, 5), [{ kind: 'stop', ts: 5, taskId: 'b9' }])
  assert.deepEqual(r.linksFromResult(stop, 's', [1], 5), [{ kind: 'stop', ts: 5, taskId: 'b9' }])
  assert.deepEqual(r.linksFromResult(stop, 's', { message: 'ok' }, 5), [{ kind: 'stop', ts: 5, taskId: 'b9' }])
  assert.deepEqual(r.linksFromResult(stop, 's', { task_id: 'a7', task_type: 'local_bash' }, 5), [{ kind: 'stop', ts: 5, taskId: 'a7' }])
  const stopErr = r.makeToolEvent('s2', 'TaskStop', { task_id: 'b9' }, 0)
  stopErr.status = 'error'
  assert.deepEqual(r.linksFromResult(stopErr, 's2', null, 5), [])
  // shell
  const bash = r.makeToolEvent('b', 'Bash', { command: 'sleep 9' }, 0)
  assert.equal(JSON.stringify(r.linksFromResult(bash, 'b', { backgroundTaskId: 'bg1' }, 5, undefined, 'x')), JSON.stringify([
    { kind: 'shell', ts: 5, taskId: 'bg1', toolUseId: 'b', monitor: false, command: 'sleep 9', description: null, until: 0, output: null },
  ]))
  // agents
  const ag = r.makeToolEvent('g', 'Agent', { description: ' From input ', subagent_type: 'Explore', run_in_background: true }, 0)
  assert.equal(JSON.stringify(r.linksFromResult(ag, 'g', { agentId: 'ag1', status: 'async_launched', resolvedModel: ' m1 ' }, 5)), JSON.stringify([
    { kind: 'agent', ts: 5, toolUseId: 'g', agentId: 'ag1', label: 'From input', type: 'Explore', model: 'm1', background: true, report: null },
  ]))
  const fg = r.makeToolEvent('g2', 'Task', {}, 0)
  assert.equal(JSON.stringify(r.linksFromResult(fg, 'g2', { agentId: 'ag2', status: 'completed', description: 'D', agentType: 'T', content: [{ type: 'text', text: 'R' }], totalTokens: 9, totalToolUseCount: 2, totalDurationMs: 30 }, 5)), JSON.stringify([
    { kind: 'agent', ts: 5, toolUseId: 'g2', agentId: 'ag2', label: 'D', type: 'T', model: null, background: false, report: { result: 'R', tokens: 9, toolUses: 2, durationMs: 30 } },
  ]))
  const empty = r.linksFromResult(fg, 'g2', { agentId: 'ag2', status: 'completed', isAsync: true }, 5)[0] as any
  assert.deepEqual([empty.background, empty.report], [true, { result: null, tokens: null, toolUses: null, durationMs: null }])
  // no ev: needs a prompt and a launch or completion
  assert.equal(r.linksFromResult(undefined, 'q', { agentId: 'ag3', status: 'completed', prompt: 'p' }, 5)[0].kind, 'agent')
  assert.deepEqual(r.linksFromResult(undefined, 'q', { agentId: 'ag3', status: 'completed' }, 5), [])
  assert.deepEqual(r.linksFromResult(undefined, 'q', { agentId: 'ag3', status: 'other', prompt: 'p' }, 5), [])
  assert.deepEqual(r.linksFromResult(r.makeToolEvent('z', 'Read', {}, 0), 'z', { agentId: 'ag3', status: 'completed', prompt: 'p' }, 5), [])
  // workflows
  const wf = r.makeToolEvent('w', 'Workflow', { name: 'Flow' }, 0)
  const script = 'phases: [{title: "One", detail: "d"}]'
  assert.equal(JSON.stringify(r.linksFromResult(wf, 'w', { runId: 'r1', summary: ' S ' }, 5, script)), JSON.stringify([
    { kind: 'workflow', ts: 5, toolUseId: 'w', runId: 'r1', taskId: null, name: 'Flow', summary: 'S', phases: [{ title: 'One', detail: 'd' }] },
  ]))
  const wl = r.linksFromResult(wf, 'w', { taskId: 'w9', workflowName: ' Named ' }, 5)[0] as any
  assert.deepEqual([wl.runId, wl.taskId, wl.name, wl.summary, wl.phases], [null, 'w9', 'Named', null, []])
  assert.deepEqual(r.linksFromResult(wf, 'w', { status: 'x' }, 5), [])
  // resume and stop
  assert.deepEqual(r.linksFromResult(undefined, 'x', { resumedAgentId: 'ag1' }, 5), [{ kind: 'resume', ts: 5, agentId: 'ag1' }])
  assert.deepEqual(r.linksFromResult(undefined, 'x', { task_id: 'w1', task_type: 'local_workflow' }, 5), [{ kind: 'stop', ts: 5, taskId: 'w1' }])
  assert.deepEqual(r.linksFromResult(undefined, 'x', { task_id: 'a1', task_type: 'local_agent' }, 5), [{ kind: 'stop', ts: 5, taskId: 'a1' }])
  assert.deepEqual(r.linksFromResult(undefined, 'x', { task_id: 'b1', task_type: 'local_bash' }, 5), [])
})

test('reportFromCall and structuredAsText', () => {
  assert.equal(r.reportFromCall('SubagentHandback', { message: 'done' }), 'done')
  assert.equal(r.reportFromCall('SubagentHandback', { message: 1 }), null)
  assert.equal(r.reportFromCall('StructuredOutput', { summary: 'S', x: 1 }), 'S')
  assert.equal(r.reportFromCall('StructuredOutput', { a: 1 }), '{\n  "a": 1\n}')
  assert.equal(r.reportFromCall('Other', { message: 'x' }), null)
  assert.equal(r.structuredAsText(undefined), null)
  assert.equal(r.structuredAsText('s'), 's')
  assert.equal(r.structuredAsText([1]), '[\n  1\n]')
  assert.equal(r.structuredAsText({ summary: 3 }), '{\n  "summary": 3\n}')
  assert.equal(r.structuredAsText({ n: 1n }), null)
  assert.deepEqual(json(r.structuredAsText(5)), '5')
})
