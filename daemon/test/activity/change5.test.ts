// Change 5: a call Claude Code skipped (the turn paused on a question) isn't a tool run.
process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { utimesSync } from 'node:fs'
import { agentPath, HOUR, L, ledger, MIN, prompt, replyLine, sessionPath, tmp, user, writeLines } from './helpers.ts'

const NOW = L(2026, 3, 10, 20, 0)
const S = L(2026, 3, 10, 9, 0)
const SKIP = '[Tool call skipped: the turn paused before this call ran. Nothing refused it and it had no effects; re-run it if still needed.]'

type ResultOpts = { isError?: unknown; content?: unknown; sid?: string; useResult?: unknown }
/** A user line holding one tool result for `id`. */
function result(ts: number, id: string, o: ResultOpts = {}): object {
  const item: Record<string, unknown> = { type: 'tool_result', tool_use_id: id, content: o.content ?? 'ok' }
  if (o.isError !== undefined) item.is_error = o.isError
  return user(ts, [item], { sid: o.sid, extra: { toolUseResult: o.useResult ?? (typeof item.content === 'string' ? item.content : { ok: true }) } })
}
const skipped = (ts: number, id: string, sid?: string): object => result(ts, id, { isError: true, content: SKIP, sid })
const answered = (ts: number, id: string, sid?: string): object => result(ts, id, { content: 'User answered: yes', sid })

async function report(lines: object[]) {
  const t = tmp()
  writeLines(sessionPath(t.home, 'p', 's1'), lines)
  return ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
}

test('change 5: a question beside a Bash call: one tool run, AskUserQuestion; busy time unchanged', async () => {
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Bash', id: 'b1', input: { command: 'ls' } }] }),
    answered(S + 5 * MIN, 'q1'),
    skipped(S + 6 * MIN, 'b1'),
  ])
  assert.equal(r.toolRuns.overall, 1)
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }])
  assert.equal(r.timeUse.summedMs, 6 * MIN, 'the skipped result line still ends the turn')
  assert.equal(r.prompted.overall, 1)
})

test('change 5: the skipped result is recognised from an array content, and in the same line as the answer', async () => {
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Bash', id: 'b1' }, { name: 'Read', id: 'r1' }] }),
    user(S + 2 * MIN, [
      { type: 'tool_result', tool_use_id: 'q1', content: 'answered' },
      { type: 'tool_result', tool_use_id: 'b1', is_error: true, content: [{ type: 'text', text: '  ' + SKIP }] },
      { type: 'tool_result', tool_use_id: 'r1', is_error: true, content: [{ type: 'text', text: '[Tool call ' }, { type: 'text', text: 'skipped: x' }] },
    ], { extra: { toolUseResult: 'x' } }),
  ])
  // r1's texts are joined with a newline, so they don't start with the words: it stays counted
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }, { function: 'Read', tally: 1 }])
})

test('change 5: a skipped Edit whose path nothing else touched changes no file; an Edit that ran on another path does', async () => {
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'Edit', id: 'e1', input: { file_path: '/ran.ts' } }] }),
    result(S + 2 * MIN, 'e1'),
    replyLine(S + 3 * MIN, 'm2', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Edit', id: 'e2', input: { file_path: '/skipped.ts' } }] }),
    answered(S + 4 * MIN, 'q1'),
    skipped(S + 4 * MIN, 'e2'),
  ])
  assert.equal(r.distinctFilesChanged, 1)
  assert.equal(r.toolRuns.overall, 2)
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }, { function: 'Edit', tally: 1 }])
})

test('change 5: a skipped Edit on a path a call that ran also touched: the path stays', async () => {
  // a call that ran before
  const before = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'Write', id: 'w1', input: { file_path: '/a.ts' } }] }),
    result(S + 2 * MIN, 'w1'),
    replyLine(S + 3 * MIN, 'm2', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Edit', id: 'e2', input: { file_path: '/a.ts' } }] }),
    answered(S + 4 * MIN, 'q1'),
    skipped(S + 4 * MIN, 'e2'),
  ])
  assert.equal(before.distinctFilesChanged, 1)
  assert.deepEqual(before.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }, { function: 'Write', tally: 1 }])
  // a call that ran after the skipped one named the path, before its result arrived
  const since = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Edit', id: 'e1', input: { file_path: '/b.ts' } }] }),
    answered(S + 2 * MIN, 'q1'),
    replyLine(S + 3 * MIN, 'm2', { tools: [{ name: 'MultiEdit', id: 'me', input: { file_path: '/b.ts' } }] }),
    result(S + 4 * MIN, 'me'),
    skipped(S + 5 * MIN, 'e1'),
  ])
  assert.equal(since.distinctFilesChanged, 1)
  assert.equal(since.toolRuns.overall, 2)
  assert.deepEqual(since.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }, { function: 'MultiEdit', tally: 1 }])
})

test('change 5: a skipped NotebookEdit takes back its notebook path', async () => {
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'NotebookEdit', id: 'n1', input: { notebook_path: '/n.ipynb' } }] }),
    answered(S + 2 * MIN, 'q1'),
    skipped(S + 2 * MIN, 'n1'),
  ])
  assert.equal(r.distinctFilesChanged, 0)
  assert.equal(r.toolRuns.overall, 1)
})

test('change 5: other failures, the words in a non-error, and the words further in are all still counted', async () => {
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [
      { name: 'AskUserQuestion', id: 'q1' },
      { name: 'Bash', id: 'b1' },
      { name: 'Edit', id: 'e1', input: { file_path: '/x.ts' } },
      { name: 'Write', id: 'w1', input: { file_path: '/y.ts' } },
      { name: 'Grep', id: 'g1' },
    ] }),
    answered(S + 2 * MIN, 'q1'),
    result(S + 2 * MIN, 'b1', { isError: true, content: 'Exit code 1: command failed' }),
    result(S + 2 * MIN, 'e1', { content: SKIP }), // not an error
    result(S + 2 * MIN, 'w1', { isError: true, content: 'Error: ' + SKIP }), // the words further in
    result(S + 2 * MIN, 'g1', { isError: 'true', content: SKIP }), // is_error isn't exactly true
  ])
  assert.equal(r.toolRuns.overall, 5)
  assert.equal(r.distinctFilesChanged, 2)
})

test('change 5: a skipped mcp__ call is taken back from MCP; a name at zero is gone', async () => {
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'mcp__srv__ran', id: 'x1' }] }),
    result(S + 2 * MIN, 'x1'),
    replyLine(S + 3 * MIN, 'm2', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'mcp__srv__do', id: 'x2' }, { name: 'Glob', id: 'gl' }] }),
    answered(S + 4 * MIN, 'q1'),
    skipped(S + 4 * MIN, 'x2'),
    skipped(S + 4 * MIN, 'gl'),
  ])
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }, { function: 'MCP', tally: 1 }])
  const gone = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'mcp__srv__do', id: 'x2' }] }),
    answered(S + 2 * MIN, 'q1'),
    skipped(S + 2 * MIN, 'x2'),
  ])
  assert.deepEqual(gone.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }])
})

test('change 5: a second skipped result for the same call, or one for a call never counted, takes nothing back', async () => {
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Bash', id: 'b1' }, { name: 'Bash', id: 'b2' }] }),
    answered(S + 2 * MIN, 'q1'),
    skipped(S + 2 * MIN, 'b1'),
    skipped(S + 3 * MIN, 'b1'),
    skipped(S + 3 * MIN, 'nobody'),
  ])
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }, { function: 'Bash', tally: 1 }])
})

test('change 5: a call already answered is not taken back by a later skipped result', async () => {
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'Bash', id: 'b1' }] }),
    result(S + 2 * MIN, 'b1'),
    skipped(S + 3 * MIN, 'b1'),
  ])
  assert.equal(r.toolRuns.overall, 1)
})

const forkLines = (sid: string): object[] => [
  prompt(S, 'original', { sid }),
  replyLine(S + MIN, 'm1', { sid, tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Edit', id: 'e1', input: { file_path: '/f.ts' } }, { name: 'Bash', id: 'b1' }] }),
  answered(S + 2 * MIN, 'q1', sid),
  skipped(S + 2 * MIN, 'e1', sid),
  skipped(S + 2 * MIN, 'b1', sid),
]

test("change 5: a fork's unmarked copy of the lines: counted once and taken back once", async () => {
  const t = tmp()
  const o = forkLines('a')
  writeLines(sessionPath(t.home, 'p', 'a'), o)
  const fPath = sessionPath(t.home, 'p', 'b')
  writeLines(fPath, [
    ...o.map((l) => ({ ...l, sessionId: 'b' })),
    prompt(S + HOUR, 'more', { sid: 'b' }),
    replyLine(S + HOUR + MIN, 'm2', { sid: 'b', tools: [{ name: 'Bash', id: 'b2' }] }),
    result(S + HOUR + 2 * MIN, 'b2', { sid: 'b' }),
  ])
  utimesSync(fPath, new Date(NOW - 5 * HOUR), new Date(NOW - 5 * HOUR)) // the fork is read first
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }, { function: 'Bash', tally: 1 }])
  assert.equal(r.distinctFilesChanged, 0)
})

test('change 5: marked forks of a vanished original: the older fork counts the calls once and takes them back once', async () => {
  const t = tmp()
  const o = forkLines('gone').map((l) => ({ ...l, forkedFrom: { sessionId: 'gone' } }))
  writeLines(sessionPath(t.home, 'p', 'f1'), [...o.map((l) => ({ ...l, sessionId: 'f1' })), prompt(S + HOUR, 'a', { sid: 'f1' }), replyLine(S + HOUR + MIN, 'x1', { sid: 'f1' })])
  writeLines(sessionPath(t.home, 'p', 'f2'), [...o.map((l) => ({ ...l, sessionId: 'f2' })), prompt(S + 2 * HOUR, 'b', { sid: 'f2' }), replyLine(S + 2 * HOUR + MIN, 'x2', { sid: 'f2' })])
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }])
  assert.equal(r.distinctFilesChanged, 0)
})

test('change 5: the skipped result arriving in a later increment of the same reading still takes the call back', async () => {
  const t = tmp()
  const f = sessionPath(t.home, 'p', 's1')
  writeLines(f, [prompt(S, 'go'), replyLine(S + MIN, 'm1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Edit', id: 'e1', input: { file_path: '/z.ts' } }] })])
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const first = await l.report('today', { fresh: true })
  assert.equal(first.toolRuns.overall, 2)
  assert.equal(first.distinctFilesChanged, 1)
  writeLines(f, [answered(S + 3 * MIN, 'q1'), skipped(S + 3 * MIN, 'e1')], true)
  const second = await l.report('today', { fresh: true })
  assert.deepEqual(second.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }])
  assert.equal(second.distinctFilesChanged, 0)
  assert.equal(second.timeUse.summedMs, 3 * MIN)
})

test('change 5: a skipped call in a sub-agent file is taken back too', async () => {
  const t = tmp()
  writeLines(sessionPath(t.home, 'p', 's1'), [prompt(S, 'go'), replyLine(S + MIN, 'm1')])
  writeLines(agentPath(t.home, 'p', 's1', 'x'), [
    user(S + MIN, 'task', { extra: { isSidechain: true, agentId: 'x' } }),
    replyLine(S + 2 * MIN, 'am1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Bash', id: 'b1' }], extra: { agentId: 'x' } }),
    answered(S + 3 * MIN, 'q1'),
    skipped(S + 3 * MIN, 'b1'),
  ])
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'AskUserQuestion', tally: 1 }])
})

test('change 5: a huge skipped-looking result line is only scanned and takes nothing back', async () => {
  const huge = result(S + 2 * MIN, 'b1', { isError: true, content: SKIP + 'y'.repeat(100_000) }) as any
  const r = await report([
    prompt(S, 'go'),
    replyLine(S + MIN, 'm1', { tools: [{ name: 'AskUserQuestion', id: 'q1' }, { name: 'Bash', id: 'b1' }] }),
    answered(S + 2 * MIN, 'q1'),
    huge,
  ])
  assert.equal(r.toolRuns.overall, 2)
  assert.equal(r.timeUse.summedMs, 2 * MIN)
})
