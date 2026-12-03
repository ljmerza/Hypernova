// Part 2: summaries, workflows, the tool event and results.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { ToolPost } from '../../../src/normalize/contract.ts'
import { makeReader, J, KEEP_DEFAULT } from './ports.ts'

const { r } = makeReader()

test('callSummary: every tool row', () => {
  assert.equal(r.callSummary('Bash', { command: 'ls -la\nrm x' }), 'ls -la')
  assert.equal(r.callSummary('Bash', {}), '')
  assert.equal(r.callSummary('Bash', { command: null }), '')
  for (const t of ['Read', 'Write', 'Edit', 'MultiEdit']) assert.equal(r.callSummary(t, { file_path: '/srv/app/src/main.ts' }), 'src/main.ts')
  assert.equal(r.callSummary('NotebookEdit', { notebook_path: '/a/b/n.ipynb' }), 'b/n.ipynb')
  assert.equal(r.callSummary('Read', { file_path: null, notebook_path: '/x/y.ipynb' }), 'x/y.ipynb')
  assert.equal(r.callSummary('Read', { file_path: '/main.ts' }), 'main.ts') // folder at the root
  assert.equal(r.callSummary('Read', { file_path: './main.ts' }), 'main.ts') // folder `.`
  assert.equal(r.callSummary('Read', { file_path: 'main.ts' }), 'main.ts')
  assert.equal(r.callSummary('Read', { file_path: 12 }), '')
  assert.equal(r.callSummary('Grep', { pattern: 'TODO' }), '“TODO”')
  assert.equal(r.callSummary('Grep', { pattern: 'TODO', path: '/srv/app/src' }), '“TODO” in app/src')
  assert.equal(r.callSummary('Glob', { pattern: '**/*.ts' }), '**/*.ts')
  assert.equal(r.callSummary('WebFetch', { url: 'https://e.com' }), 'https://e.com')
  assert.equal(r.callSummary('WebSearch', { query: 'node test' }), 'node test')
  assert.equal(r.callSummary('Task', { description: 'Find it', subagent_type: 'x' }), 'Find it')
  assert.equal(r.callSummary('Agent', { subagent_type: 'explorer' }), 'explorer')
  assert.equal(r.callSummary('Agent', { description: null, subagent: 'helper' }), 'subagent')
  assert.equal(r.callSummary('Agent', {}), 'subagent')
  assert.equal(r.callSummary('Workflow', { script: "export const meta = { name: 'review' }" }), 'review')
  assert.equal(r.callSummary('TodoWrite', {}), 'Update the to-do list')
  assert.equal(r.callSummary('AskUserQuestion', {}), 'A question for you')
  assert.equal(r.callSummary('ExitPlanMode', {}), 'Plan ready for review')
  assert.equal(r.callSummary('mcp__files__read_doc', {}), 'files · read_doc')
  assert.equal(r.callSummary('mcp__a__b__c', {}), 'a · b · c')
  assert.equal(r.callSummary('Something', {}), 'Something')
  assert.equal(r.callSummary('Glob', { pattern: 42 }), '42') // values as they are
  assert.equal(r.callSummary('WebSearch', { query: true }), 'true')
})

test('mcpHint: preferred keys in order, each kind of value', () => {
  assert.equal(r.mcpHint({ title: 'T', entity_id: 'light.kitchen' }), 'light.kitchen')
  assert.equal(r.mcpHint({ id: 42 }), '42')
  assert.equal(r.mcpHint({ id: Infinity, name: 'n' }), 'n')
  assert.equal(r.mcpHint({ path: ['a.txt', 'b.txt', 'c.txt'] }), 'a.txt +2')
  assert.equal(r.mcpHint({ path: ['a.txt'] }), 'a.txt')
  assert.equal(r.mcpHint({ path: [[7, 8], 'x'] }), '7 +1 +1')
  assert.equal(r.mcpHint({ path: [] }), null)
  assert.equal(r.mcpHint({ query: '\n\n   first   real\tline \nsecond' }), 'first real line')
  assert.equal(r.mcpHint({ query: 'x'.repeat(130) }), 'x'.repeat(79) + '…') // preferred: long strings read
  assert.equal(r.mcpHint({ query: { a: 1 }, url: true, name: 'ok' }), 'ok')
  assert.equal(r.mcpHint({ query: '   \n  ' }), null)
})

test('mcpHint: other keys, secrets skipped, only short one-line strings', () => {
  assert.equal(r.mcpHint({ count: 5, flag: true, note: 'hello  there' }), 'hello there')
  assert.equal(r.mcpHint({ apiKey: 'visible?', Auth_header: 'x', my_TOKEN: 'y', password: 'p', client_secret: 's', session_cookie: 'c', credentials: 'c', bearer: 'b', signature: 's', private_thing: 'p', label: 'shown' }), 'shown')
  assert.equal(r.mcpHint({ body: 'two\nlines', text: 'y'.repeat(121), other: 'ok' }), 'ok')
  assert.equal(r.mcpHint({ list: ['a'], n: 3 }), null)
  assert.equal(r.mcpHint({ text: 'y'.repeat(120) }), 'y'.repeat(79) + '…')
  assert.equal(r.mcpHint({ text: 'y'.repeat(80) }), 'y'.repeat(80))
  assert.equal(r.mcpHint({ text: 'y'.repeat(81) }), 'y'.repeat(79) + '…')
})

test('mcpHint: blobs, data: and masking refused or applied', () => {
  assert.equal(r.mcpHint({ query: 'data:image/png;base64,AAAA' }), null)
  assert.equal(r.mcpHint({ query: 'QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVo0MTIzNDU2Nzg5' }), null) // a blob
  assert.equal(r.mcpHint({ query: 'abcdefghijklmnopqrstuvwxyzabcdefghijklmnop' }), 'abcdefghijklmnopqrstuvwxyzabcdefghijklmnop') // no digit
  assert.equal(r.mcpHint({ path: '/abcdefghijklmnopqrstuvwxyz0123456789abcdef' }), '/abcdefghijklmnopqrstuvwxyz0123456789abcdef')
  assert.equal(r.mcpHint({ query: 'short1' }), 'short1')
  assert.equal(r.mcpHint({ query: 'sk-abcdefghijklmnopqrstuvwxyz', name: 'fallback' }), 'fallback') // only masks
  assert.equal(r.mcpHint({ query: 'use sk-abcdefghijklmnopqrstuvwxyz now' }), 'use ••• now')
  assert.equal(r.mcpHint(null as any), null)
  assert.equal(r.mcpHint('x' as any), null)
})

test('rowSummary: MCP hint, else the server name; others callSummary', () => {
  assert.equal(r.rowSummary('mcp__files__read_doc', { path: '/a/b' }), '/a/b')
  assert.equal(r.rowSummary('mcp__files__read_doc', {}), 'files')
  assert.equal(r.rowSummary('mcp__', {}), 'mcp__')
  assert.equal(r.rowSummary('Bash', { command: 'echo hi' }), 'echo hi')
})

test('nameOfWorkflow: literals of each quote, escapes, non-literal values, limits', () => {
  assert.equal(r.nameOfWorkflow({ script: "meta = { name: 'single' }" }), 'single')
  assert.equal(r.nameOfWorkflow({ script: 'meta = { name : "double" }' }), 'double')
  assert.equal(r.nameOfWorkflow({ script: 'meta = { name:`back`}' }), 'back')
  assert.equal(r.nameOfWorkflow({ script: "meta = { name: 'it\\'s \\\\ ok' }" }), "it's \\ ok")
  assert.equal(r.nameOfWorkflow({ script: "meta = { name: '  padded  ' }" }), 'padded')
  assert.equal(r.nameOfWorkflow({ script: "meta = { name: NAME, x: { name: 'later' } }", name: 'from input' }), 'from input')
  assert.equal(r.nameOfWorkflow({ script: "meta = { filename: 'no', name: 'yes' }" }), 'yes')
  assert.equal(r.nameOfWorkflow({ script: "meta = { name: '   ' }", name: ' in ' }), 'in')
  assert.equal(r.nameOfWorkflow({ script: `{ name: '${'n'.repeat(100)}' }` }), 'n'.repeat(80))
  assert.equal(r.nameOfWorkflow({ script: ' '.repeat(7990) + "name: 'cut off'" }), 'workflow')
  assert.equal(r.nameOfWorkflow({ script: ' '.repeat(7970) + "name: 'fits'" }), 'fits')
  assert.equal(r.nameOfWorkflow({ script: "name: 'unterminated" }), 'workflow')
})

test('nameOfWorkflow: script paths and the three extension cases', () => {
  assert.equal(r.nameOfWorkflow({ scriptPath: '/w/review.js' }), 'review')
  assert.equal(r.nameOfWorkflow({ scriptPath: '/w/a.b.js' }), 'a.b')
  assert.equal(r.nameOfWorkflow({ scriptPath: '/w/.hidden' }), '')
  assert.equal(r.nameOfWorkflow({ scriptPath: '/w/name.' }), 'name.')
  assert.equal(r.nameOfWorkflow({ scriptPath: 'plain' }), 'plain')
  assert.equal(r.nameOfWorkflow({ scriptPath: '' }), 'workflow')
  assert.equal(r.nameOfWorkflow({ name: '  ' }), 'workflow')
  assert.equal(r.nameOfWorkflow({}), 'workflow')
  assert.equal(r.nameOfWorkflow(null as any), 'workflow')
})

test('phasesOfWorkflow: phases, details in and out of their object', () => {
  const s = `export const meta = {
    name: 'x',
    phases: [
      { title: 'Scan', detail: 'grep logs' },
      { title: "Fix [all]", note: 'no detail here' },
      { detail: 'before the title', title: \`Verify\` },
      { title: '   ' },
      { title: 'Last', detail: '   ' },
    ],
  }
  const other = { detail: 'outside' }`
  assert.equal(J(r.phasesOfWorkflow(s)), J([
    { title: 'Scan', detail: 'grep logs' },
    { title: 'Fix [all]', detail: null },
    { title: 'Verify', detail: 'before the title' },
    { title: 'Last', detail: null },
  ]))
})

test('phasesOfWorkflow: non-strings, missing, nested brackets, strings with brackets', () => {
  assert.deepEqual(r.phasesOfWorkflow(undefined), [])
  assert.deepEqual(r.phasesOfWorkflow(12), [])
  assert.deepEqual(r.phasesOfWorkflow('no phases'), [])
  assert.deepEqual(r.phasesOfWorkflow('phases: PHASES, more: { phases: [{ title: "B" }] }'), [{ title: 'B', detail: null }])
  assert.deepEqual(r.phasesOfWorkflow('phases: [ { title: "A", tags: [1, [2]] }, { title: "]" } '), [])
  const nested = 'phases: [ { title: "A", tags: [1, [2]], detail: "d]" }, { title: "B" } ] , after: { title: "C" }'
  assert.deepEqual(r.phasesOfWorkflow(nested), [{ title: 'A', detail: 'd]' }, { title: 'B', detail: null }])
  // detail of the next object isn't this one's
  assert.deepEqual(r.phasesOfWorkflow('phases: [ { title: "A" }, { title: "B", detail: "b" } ]'), [{ title: 'A', detail: null }, { title: 'B', detail: 'b' }])
  // no braces at all: the body's start and end bound the object
  assert.deepEqual(r.phasesOfWorkflow('phases: [ title: "A", detail: "x" ]'), [{ title: 'A', detail: 'x' }])
})

test('phasesOfWorkflow: at most 20, cuts, the 20,000 limit', () => {
  const many = 'phases: [' + Array.from({ length: 25 }, (_, i) => `{ title: 'P${i}' }`).join(',') + ']'
  const got = r.phasesOfWorkflow(many)
  assert.equal(got.length, 20)
  assert.equal(got[19].title, 'P19')
  const long = `phases: [{ title: '${'t'.repeat(70)}', detail: '${'d'.repeat(250)}' }]`
  assert.deepEqual(r.phasesOfWorkflow(long), [{ title: 't'.repeat(60), detail: 'd'.repeat(200) }])
  assert.deepEqual(r.phasesOfWorkflow(' '.repeat(19990) + "phases: [{ title: 'A' }]"), [])
  assert.deepEqual(r.phasesOfWorkflow(' '.repeat(19970) + "phases: [{title:'A'}]"), [{ title: 'A', detail: null }])
})

test('pathOfCall and shrinkInput', () => {
  assert.equal(r.pathOfCall('Read', { file_path: '/a/b.ts' }), '/a/b.ts')
  assert.equal(r.pathOfCall('NotebookEdit', { notebook_path: '/n.ipynb' }), '/n.ipynb')
  assert.equal(r.pathOfCall('Read', { file_path: 3 }), null)
  assert.equal(r.pathOfCall('Bash', { file_path: '/a' }), null)
  const big = { content: 'c'.repeat(5000), new_string: 'n'.repeat(4000), other: 'o'.repeat(2500), arr: Array.from({ length: 3000 }, (_, i) => i), obj: { s: 'x'.repeat(9000) }, small: { a: [1] }, n: 5, b: null }
  const s = r.shrinkInput(big)
  assert.deepEqual(Object.keys(s), Object.keys(big))
  assert.equal((s.content as string).length, 4000)
  assert.ok((s.content as string).endsWith('…'))
  assert.equal(s.new_string, 'n'.repeat(4000))
  assert.equal((s.other as string).length, 2000)
  assert.equal(s.arr, '[3000 items]')
  assert.equal(s.obj, '{…}')
  assert.deepEqual(s.small, { a: [1] })
  assert.equal(s.n, 5)
  assert.equal(s.b, null)
  const cyclic: any = {}
  cyclic.self = cyclic
  assert.throws(() => r.shrinkInput({ c: cyclic }))
  assert.deepEqual(r.shrinkInput(null as any), {})
})

test('makeToolEvent: keys in order', () => {
  const ev = r.makeToolEvent('tu1', 'Read', { file_path: '/srv/a/b.ts' }, 100)
  assert.equal(J(ev), J({ id: 'tu1', kind: 'tool', ts: 100, toolUseId: 'tu1', name: 'Read', summary: 'a/b.ts', input: { file_path: '/srv/a/b.ts' }, status: 'running', output: null, exitCode: null, durationMs: null, diff: null, path: '/srv/a/b.ts' }))
  const mcp = r.makeToolEvent('tu2', 'mcp__x__y', { query: 'q' }, 1)
  assert.equal(mcp.summary, 'q')
  assert.deepEqual(r.makeToolEvent('tu3', 'Bash', null as any, 1).input, {})
  assert.equal(r.agentStarters.has('Agent') && r.agentStarters.has('Task') && r.agentStarters.size === 2, true)
  assert.equal(r.startsAgents('Workflow'), true)
  assert.equal(r.startsAgents('Agent'), true)
  assert.equal(r.startsAgents('Bash'), false)
})

const tool = (name: string, input: Record<string, unknown> = {}, at = 1000): ToolPost => r.makeToolEvent('tu', name, input, at)

test('recordResult: launched in the background', () => {
  const ev = tool('Agent', { description: 'd' })
  r.recordResult(ev, { content: 'Launched' }, { status: 'async_launched', agentId: 'a1' }, 2000)
  assert.equal(ev.status, 'running')
  assert.equal(ev.output, null)
  assert.equal(ev.durationMs, null)
  const wf = tool('Workflow', { script: "name: 'x'" })
  r.recordResult(wf, { content: 'ok' }, { status: 'remote_launched', workflowName: 'Big review' }, 2000)
  assert.equal(wf.status, 'running')
  assert.equal(wf.summary, 'Big review')
  const wf2 = tool('Workflow', { script: "name: 'x'" })
  r.recordResult(wf2, { content: 'ok' }, { status: 'async_launched', workflowName: '' }, 2000)
  assert.equal(wf2.summary, 'x')
  // an error isn't a launch
  const failed = tool('Task')
  r.recordResult(failed, { content: 'boom', is_error: true }, { status: 'async_launched' }, 1500)
  assert.equal(failed.status, 'error')
  assert.equal(failed.output, 'boom')
})

test('recordResult: errors and exit codes, duration', () => {
  const b = tool('Bash', { command: 'false' })
  r.recordResult(b, { content: 'Error: Exit code 2\nnope', is_error: true }, null, 1500)
  assert.equal(b.status, 'error')
  assert.equal(b.exitCode, 2)
  assert.equal(b.durationMs, 500)
  const b2 = tool('Bash')
  r.recordResult(b2, { content: 'failed', is_error: 1 }, undefined, 900)
  assert.equal(b2.exitCode, 1)
  assert.equal(b2.durationMs, 0) // never below 0
  const b3 = tool('Bash')
  r.recordResult(b3, { content: [{ type: 'text', text: 'fine' }] }, {}, 1001)
  assert.equal(b3.status, 'done')
  assert.equal(b3.exitCode, 0)
  assert.equal(b3.output, 'fine')
  const g = tool('Grep')
  r.recordResult(g, { content: 'Exit code 3', is_error: true }, null, 1000)
  assert.equal(g.exitCode, 3)
  const g2 = tool('Grep')
  r.recordResult(g2, { content: 'x', is_error: true }, null, 1000)
  assert.equal(g2.exitCode, null)
  const g3 = tool('Grep')
  r.recordResult(g3, { content: 'Exit code 3' }, null, 1000)
  assert.equal(g3.exitCode, null)
  const big = tool('Grep')
  r.recordResult(big, { content: 'y'.repeat(KEEP_DEFAULT + 50) }, null, 1000)
  assert.equal(big.output!.length, KEEP_DEFAULT)
})

test('recordResult: an agent completed with its content and duration', () => {
  const ev = tool('Task', {}, 1000)
  r.recordResult(ev, { content: 'raw' }, { status: 'completed', content: [{ type: 'text', text: 'Report' }, { type: 'text', text: 'more' }], totalDurationMs: 4321 }, 99999)
  assert.equal(ev.status, 'done')
  assert.equal(ev.output, 'Report\nmore')
  assert.equal(ev.durationMs, 4321)
  const ev2 = tool('Agent', {}, 1000)
  r.recordResult(ev2, { content: 'raw' }, { status: 'completed', content: [{ type: 'text', text: 'R' }] }, 3000)
  assert.equal(ev2.durationMs, 2000)
  const ev3 = tool('Agent', {}, 1000)
  r.recordResult(ev3, { content: 'raw' }, { status: 'completed', content: 'not array' }, 3000)
  assert.equal(ev3.output, 'raw')
})

test('recordResult: stdout, stderr and a background id note', () => {
  const ev = tool('Bash')
  r.recordResult(ev, { content: 'ignored' }, { stdout: 'out', stderr: 'err' }, 1000)
  assert.equal(ev.output, 'out\nerr')
  const ev2 = tool('Bash')
  r.recordResult(ev2, { content: 'x' }, { stdout: '', stderr: 'only err' }, 1000)
  assert.equal(ev2.output, 'only err')
  const ev3 = tool('Bash')
  r.recordResult(ev3, { content: 'Started.\nCommand running in background with ID: b77. Output is being written to: /t/tasks/b77.output' }, { stdout: '', stderr: '', backgroundTaskId: 'b77' }, 1000)
  assert.equal(ev3.output, 'Command running in background with ID: b77. Output is being written to: /t/tasks/b77.output')
  const ev4 = tool('Bash')
  r.recordResult(ev4, { content: 'nothing' }, { stdout: 'line', backgroundTaskId: 'b9' }, 1000)
  assert.equal(ev4.output, 'line\nCommand running in background with ID: b9.')
  const ev5 = tool('Bash')
  r.recordResult(ev5, { content: 'started b5 here' }, { stdout: 'already: started b5 here', backgroundTaskId: 'b5' }, 1000)
  assert.equal(ev5.output, 'already: started b5 here')
  const ev6 = tool('Bash')
  r.recordResult(ev6, { content: 'block' }, [{ stdout: 'arr' }], 1000)
  assert.equal(ev6.output, 'block')
})

test('recordResult: Read of a file and of a task output', () => {
  const ev = tool('Read', { file_path: '/a/b.ts' })
  r.recordResult(ev, { content: 'l1\nl2\nl3\n' }, null, 1000)
  assert.equal(ev.output, '3 lines')
  const t = tool('Read', { file_path: '/tmp/x/tasks/bx_9-a.output' })
  r.recordResult(t, { content: 'z'.repeat(5000) }, null, 1000)
  assert.equal(t.output, 'z'.repeat(4096))
  const empty = tool('Read', { file_path: '/a/b.ts' })
  r.recordResult(empty, { content: '' }, null, 1000)
  assert.equal(empty.output, '')
})

test('recordResult: diffs from a patch and from a create, with their limits', () => {
  const ev = tool('Edit', { file_path: '/a/b.ts' })
  const hunks = Array.from({ length: 45 }, (_, i) => ({ oldStart: i, oldLines: 1, newStart: i, newLines: 2, lines: i === 0 ? [...Array.from({ length: 450 }, () => '+x'), '-y'] : ['-a', '+b', ' c', 7] }))
  r.recordResult(ev, { content: 'ok' }, { filePath: '/real/b.ts', structuredPatch: hunks }, 1000)
  assert.equal(ev.diff!.path, '/real/b.ts')
  assert.equal(ev.diff!.hunks.length, 40)
  assert.equal(ev.diff!.hunks[0].lines.length, 400)
  assert.equal(ev.diff!.added, 400 + 39)
  assert.equal(ev.diff!.removed, 39)
  assert.equal(J(Object.keys(ev.diff!)), J(['path', 'added', 'removed', 'hunks']))
  assert.equal(J(ev.diff!.hunks[1]), J({ oldStart: 1, oldLines: 1, newStart: 1, newLines: 2, lines: ['-a', '+b', ' c', 7] }))
  const w = tool('Write', { file_path: '/a/new.ts' })
  r.recordResult(w, { content: 'ok' }, { type: 'create', content: Array.from({ length: 450 }, (_, i) => `l${i}`).join('\n') }, 1000)
  assert.equal(J(Object.keys(w.diff!)), J(['path', 'added', 'removed', 'hunks']))
  assert.equal(w.diff!.path, '/a/new.ts')
  assert.equal(w.diff!.added, 400)
  assert.equal(w.diff!.removed, 0)
  assert.deepEqual({ ...w.diff!.hunks[0], lines: w.diff!.hunks[0].lines.length }, { oldStart: 0, oldLines: 0, newStart: 1, newLines: 400, lines: 400 })
  assert.equal(w.diff!.hunks[0].lines[0], '+l0')
  const small = tool('Write', {})
  r.recordResult(small, { content: 'ok' }, { type: 'create', content: 'a\nb' }, 1000)
  assert.equal(J(small.diff), J({ path: '', added: 2, removed: 0, hunks: [{ oldStart: 0, oldLines: 0, newStart: 1, newLines: 2, lines: ['+a', '+b'] }] }))
  const keep = tool('Edit', {})
  keep.diff = small.diff
  r.recordResult(keep, { content: 'ok' }, { structuredPatch: [] }, 1000)
  assert.equal(keep.diff, small.diff) // no diff: unchanged
})

test('recordResult: odd input never throws', () => {
  r.recordResult(null as any, null, null, 0)
  const ev = tool('Bash')
  r.recordResult(ev, null, 'str', NaN)
  assert.equal(ev.status, 'done')
  r.recordResult(ev, 5, [1, 2], 0)
})
