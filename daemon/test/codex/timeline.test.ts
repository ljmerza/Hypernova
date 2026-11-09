import { test } from 'node:test'
import assert from 'node:assert/strict'
import { parseUnifiedDiff, rowsOfItem, rowOfTurnEnd, rowsOfHistory } from '../../src/codex/timeline.ts'
import { makeHost } from './host-stub.ts'

const host = makeHost()
const h = { toolRow: host.toolRow, userRow: host.userRow, joinFiles: host.joinFiles, maskSecrets: host.maskSecrets, keepTail: host.keepTail }
test.after(() => host.cleanup())

test('parseUnifiedDiff counts, several hunks, and null without hunks', () => {
  const patch = [
    'diff --git a/x b/x', '--- a/x', '+++ b/x',
    '@@ -1,3 +1,4 @@', ' keep', '-old', '+new', '+added', '\\ No newline at end of file',
    'garbage line',
    '@@ -10 +11 @@', '-gone', '+here',
  ].join('\n')
  const d = parseUnifiedDiff('x', patch)!
  assert.equal(d.path, 'x')
  assert.equal(d.added, 3)
  assert.equal(d.removed, 2)
  assert.equal(d.hunks.length, 2)
  assert.deepEqual(d.hunks[0], { oldStart: 1, oldLines: 3, newStart: 1, newLines: 4, lines: [' keep', '-old', '+new', '+added', '\\ No newline at end of file'] })
  assert.deepEqual(d.hunks[1], { oldStart: 10, oldLines: 1, newStart: 11, newLines: 1, lines: ['-gone', '+here'] })
  assert.equal(parseUnifiedDiff('x', '--- a\n+++ b\n+x'), null)
})

test('userMessage: text, files, clientId', () => {
  const item = { id: 'i1', type: 'userMessage', clientId: 'c1', content: [
    { type: 'text', text: 'hello' }, { type: 'text', text: 'world' },
    { type: 'mention', name: 'a', path: '/a.ts' }, { type: 'localImage', path: '/p.png' }, { type: 'mention', name: 'bad', path: 5 },
  ] }
  const [ev] = rowsOfItem(item, 7, h)
  assert.equal(ev!.id, 'u:c1')
  assert.equal(ev!.kind, 'user')
  assert.equal(ev!.text, 'hello\nworld')
  assert.deepEqual(ev!.files.map((f: any) => f.path), ['/a.ts', '/p.png'])
  assert.equal(ev!.clientId, 'c1')
  assert.equal(ev!.ts, 7)
  const [noClient] = rowsOfItem({ id: 'i2', type: 'userMessage', content: [{ type: 'text', text: 'x' }] }, 1, h)
  assert.equal(noClient!.id, 'u:i2')
  assert.equal('clientId' in noClient!, false)
  const [auto] = rowsOfItem({ id: 'i3', type: 'userMessage', clientId: 'c3', content: [{ type: 'text', text: '[auto-continue]' }] }, 1, h)
  assert.equal(auto!.kind, 'notice')
  assert.equal('clientId' in auto!, false)
  assert.deepEqual(rowsOfItem({ type: 'userMessage' }, 1, h), [])
})

test('agentMessage and reasoning, live and finished', () => {
  assert.deepEqual(rowsOfItem({ id: 'a', type: 'agentMessage', text: 'hi' }, 3, h, true), [{ id: 't:a', kind: 'assistant', ts: 3, text: 'hi', streaming: true }])
  assert.deepEqual(rowsOfItem({ id: 'a', type: 'agentMessage' }, 3, h), [{ id: 't:a', kind: 'assistant', ts: 3, text: '', streaming: false }])
  assert.deepEqual(rowsOfItem({ id: 'r', type: 'reasoning', summary: ['ab', 'c'], content: ['de'] }, 1, h), [{ id: 'th:r', kind: 'thinking', ts: 1, chars: 5 }])
  assert.deepEqual(rowsOfItem({ id: 'r', type: 'reasoning' }, 1, h), [])
  assert.deepEqual(rowsOfItem({ id: 'r', type: 'reasoning' }, 1, h, true), [{ id: 'th:r', kind: 'thinking', ts: 1, chars: 0 }])
})

test('commandExecution: read, search, bash, statuses, output', () => {
  const read = rowsOfItem({ id: 'c', type: 'commandExecution', command: 'cat a', commandActions: [{ type: 'read', path: '/a', command: 'cat a' }], status: 'completed' }, 1, h)[0]!
  assert.equal(read.name, 'Read')
  assert.deepEqual(read.input, { file_path: '/a' })
  assert.equal(read.status, 'done')
  const search = rowsOfItem({ id: 'c', type: 'commandExecution', command: 'rg x', commandActions: [{ type: 'search', query: 'x', path: 'src', command: 'rg x src' }], status: 'inProgress' }, 1, h, true)[0]!
  assert.equal(search.name, 'Grep')
  assert.deepEqual(search.input, { pattern: 'x', path: 'src' })
  assert.equal(search.status, 'running')
  const search2 = rowsOfItem({ id: 'c', type: 'commandExecution', commandActions: [{ type: 'search', command: 'rg' }], status: 'completed' }, 1, h)[0]!
  assert.deepEqual(search2.input, { pattern: 'rg' })
  const bash = rowsOfItem({
    id: 'c', type: 'commandExecution', command: 'echo sk-secret && ls', commandActions: [{ type: 'read', path: 'a', command: 'cat a' }, { type: 'unknown', command: 'ls' }],
    status: 'failed', aggregatedOutput: 'out sk-secret', exitCode: 2, durationMs: 40,
  }, 1, h)[0]!
  assert.equal(bash.name, 'Bash')
  assert.deepEqual(bash.input, { command: 'echo *** && ls' })
  assert.equal(bash.status, 'error')
  assert.equal(bash.output, 'out ***')
  assert.equal(bash.exitCode, 2)
  assert.equal(bash.durationMs, 40)
  const single = rowsOfItem({ id: 'c', type: 'commandExecution', command: 'make', commandActions: [{ type: 'unknown', command: 'make all' }], status: 'declined', aggregatedOutput: '' }, 1, h)[0]!
  assert.deepEqual(single.input, { command: 'make all' })
  assert.equal(single.status, 'error')
  assert.equal(single.output, null)
  assert.equal(single.exitCode, null)
  const big = rowsOfItem({ id: 'c', type: 'commandExecution', command: 'x', status: 'completed', aggregatedOutput: 'y'.repeat(70000) }, 1, h)[0]!
  assert.equal(big.output.length, 65536 + 2)
  assert.equal(rowsOfItem({ id: 'c', type: 'commandExecution', command: 'x', status: 'inProgress' }, 1, h, false)[0]!.status, 'running')
})

test('fileChange: one row per change', () => {
  const rows = rowsOfItem({ id: 'f', type: 'fileChange', status: 'completed', changes: [
    { path: '/new.ts', kind: { type: 'add' }, diff: '@@ -0,0 +1 @@\n+sk-secret' },
    { path: '/old.ts', kind: { type: 'update' } },
  ] }, 4, h)
  assert.equal(rows.length, 2)
  assert.equal(rows[0]!.id, 'f')
  assert.equal(rows[0]!.name, 'Write')
  assert.deepEqual(rows[0]!.input, { file_path: '/new.ts' })
  assert.equal(rows[0]!.diff.added, 1)
  assert.deepEqual(rows[0]!.diff.hunks[0].lines, ['+***'])
  assert.equal(rows[0]!.path, '/new.ts')
  assert.equal(rows[1]!.id, 'f#1')
  assert.equal(rows[1]!.name, 'Edit')
  assert.equal(rows[1]!.diff, null)
  assert.equal(rowsOfItem({ id: 'f', type: 'fileChange', status: 'inProgress', changes: [{ path: 'a', kind: { type: 'update' } }] }, 1, h, true)[0]!.status, 'running')
})

test('mcpToolCall, webSearch, imageView, plan, contextCompaction, unknown', () => {
  const mcp = rowsOfItem({ id: 'm', type: 'mcpToolCall', server: 'git', tool: 'log', arguments: { n: 1 }, status: 'completed', result: { content: [{ type: 'text', text: 'a' }, { type: 'image' }, { type: 'text', text: 'b' }] }, durationMs: 9 }, 1, h)[0]!
  assert.equal(mcp.name, 'mcp__git__log')
  assert.deepEqual(mcp.input, { n: 1 })
  assert.equal(mcp.output, 'a\nb')
  assert.equal(mcp.durationMs, 9)
  const failed = rowsOfItem({ id: 'm', type: 'mcpToolCall', server: 's', tool: 't', arguments: [1], status: 'failed', error: { message: 'bad sk-secret' } }, 1, h)[0]!
  assert.deepEqual(failed.input, {})
  assert.equal(failed.output, 'bad ***')
  assert.equal(failed.status, 'error')
  const empty = rowsOfItem({ id: 'm', type: 'mcpToolCall', server: 's', tool: 't', status: 'inProgress' }, 1, h, true)[0]!
  assert.equal(empty.output, null)
  assert.equal(empty.status, 'running')

  const ws = rowsOfItem({ id: 'w', type: 'webSearch', query: 'q' }, 1, h, true)[0]!
  assert.equal(ws.name, 'WebSearch')
  assert.deepEqual(ws.input, { query: 'q' })
  assert.equal(ws.status, 'running')
  assert.equal(rowsOfItem({ id: 'w', type: 'webSearch', query: 'q' }, 1, h)[0]!.status, 'done')
  const img = rowsOfItem({ id: 'v', type: 'imageView', path: '/i.png' }, 1, h, true)[0]!
  assert.equal(img.name, 'Read')
  assert.equal(img.status, 'done')
  assert.deepEqual(img.input, { file_path: '/i.png' })

  assert.deepEqual(rowsOfItem({ id: 'p', type: 'plan', text: 'do it' }, 1, h, true), [])
  assert.deepEqual(rowsOfItem({ id: 'p', type: 'plan', text: '' }, 1, h), [])
  assert.deepEqual(rowsOfItem({ id: 'p', type: 'plan', text: 'do it' }, 1, h), [{ id: 'p:p', kind: 'notice', ts: 1, text: 'do it', tone: 'info' }])
  assert.deepEqual(rowsOfItem({ id: 'c', type: 'contextCompaction' }, 1, h, true), [])
  assert.deepEqual(rowsOfItem({ id: 'c', type: 'contextCompaction' }, 1, h), [{ id: 'c:c', kind: 'notice', ts: 1, text: 'Codex compacted the conversation to fit its context.', tone: 'info' }])
  assert.deepEqual(rowsOfItem({ id: 'x', type: 'somethingNew' }, 1, h), [])
  assert.deepEqual(rowsOfItem(null, 1, h), [])
})

test('rowOfTurnEnd for each status', () => {
  assert.equal(rowOfTurnEnd(null, 1), null)
  assert.equal(rowOfTurnEnd({ id: 't', status: 'inProgress' }, 1), null)
  assert.deepEqual(rowOfTurnEnd({ id: 't', status: 'interrupted' }, 5), { id: 'r:t', kind: 'notice', ts: 5, text: 'Stopped.', tone: 'info' })
  assert.deepEqual(rowOfTurnEnd({ id: 't', status: 'completed', durationMs: 30 }, 5), { id: 'r:t', kind: 'result', ts: 5, ok: true, durationMs: 30, costUsd: null, turns: 1, error: null })
  assert.deepEqual(rowOfTurnEnd({ id: 't', status: 'failed', error: { message: 'Out of credits' } }, 5), { id: 'r:t', kind: 'result', ts: 5, ok: false, durationMs: 0, costUsd: null, turns: 1, error: 'Out of credits' })
  assert.equal(rowOfTurnEnd({ id: 't', status: 'failed' }, 5)!.error, 'Codex stopped with an error.')
})

test('rowsOfHistory ordering and times with several turns', () => {
  const thread = { turns: [
    { id: 't1', status: 'completed', startedAt: 100, completedAt: 105, durationMs: 5000, items: [
      { id: 'u1', type: 'userMessage', content: [{ type: 'text', text: 'one' }] },
      { id: 'r1', type: 'reasoning' },
      { id: 'a1', type: 'agentMessage', text: 'answer one' },
    ] },
    { id: 't2', status: 'interrupted', startedAt: 200, items: [
      { id: 'u2', type: 'userMessage', content: [{ type: 'text', text: 'two' }] },
      { id: 'c2', type: 'commandExecution', command: 'ls', status: 'inProgress' },
    ] },
    { id: 't3', status: 'inProgress', items: [{ id: 'a3', type: 'agentMessage', text: 'going' }] },
  ] }
  const rows = rowsOfHistory(thread, h)
  assert.deepEqual(rows.map((r) => [r.id, r.ts]), [
    ['u:u1', 100000], ['t:a1', 100002], ['r:t1', 105000],
    ['u:u2', 200000], ['c2', 200001], ['r:t2', 200002],
    ['t:a3', 0],
  ])
  assert.equal(rows.find((r) => r.id === 't:a1')!.streaming, false)
  assert.deepEqual(rowsOfHistory({}, h), [])
})
