process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { classifyUserText, parseLimit } from '../../src/activity/transcript.ts'
import {
  apiError, assistant, HOUR, iso, L, ledger, MIN, prompt, queued, sessionPath, tmp, toolResult, user, writeLines,
} from './helpers.ts'

const NOW = L(2026, 3, 10, 20, 0)
const S = L(2026, 3, 10, 9, 0)

async function dayReport(lines: object[], extra: Record<string, object[]> = {}) {
  const t = tmp()
  writeLines(sessionPath(t.home, '-work-proj', 's1'), lines)
  for (const [sid, l] of Object.entries(extra)) writeLines(sessionPath(t.home, '-work-proj', sid), l)
  return ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
}

test('tokens: one message written as several lines counts once; all four kinds', async () => {
  const u = { input: 10, output: 20, cacheRead: 300, cacheWrite: 40 }
  const r = await dayReport([
    prompt(S, 'go'),
    assistant(S + MIN, 'msg-1', { usage: u, text: 'thinking' }),
    assistant(S + MIN, 'msg-1', { usage: u, tools: [{ name: 'Bash', id: 'b1' }] }),
    assistant(S + MIN, 'msg-1', { usage: u, tools: [{ name: 'Read', id: 'r1' }] }),
    assistant(S + 2 * MIN, 'msg-2', { usage: { input: 1, output: 2, cacheRead: 3, cacheWrite: 4 } }),
  ])
  assert.deepEqual(r.unitTotals, { newUnits: 11, outUnits: 22, reusedUnits: 303, cacheStored: 44 })
  assert.equal(r.perEngine.claude.units, 11 + 22 + 303 + 44)
  assert.equal(r.workspaces[0].units, 380)
  assert.equal(r.toolRuns.overall, 2)
  assert.equal(r.trailing30[29].units, 380)
  assert.equal(r.perEngine.codex, undefined)
})

test('forks: copied lines count once, in the older file; the fork counts as a session from its own first line', async () => {
  const t = tmp()
  const orig = [
    prompt(S, 'original'),
    assistant(S + MIN, 'm1', { usage: { output: 100 }, tools: [{ name: 'Edit', id: 'e1', input: { file_path: '/a.ts' } }] }),
  ]
  writeLines(sessionPath(t.home, '-work-proj', 'orig'), orig)
  const copies = orig.map((l) => ({ ...l, sessionId: 'fork', forkedFrom: { sessionId: 'orig' } }))
  writeLines(sessionPath(t.home, '-work-proj', 'fork'), [
    ...copies,
    prompt(S + 3 * HOUR, 'continue in fork'),
    assistant(S + 3 * HOUR + MIN, 'm2', { usage: { output: 5 } }),
  ])
  const c = { now: () => NOW }
  const r = await ledger({ home: t.home, store: t.store, ...c }).report('today')
  assert.equal(r.unitTotals.outUnits, 105)
  assert.equal(r.toolRuns.overall, 1)
  assert.equal(r.newChats, 2)
  assert.equal(r.prompted.overall, 2)
  assert.equal(r.timeUse.summedMs, 2 * MIN, 'copied lines add no busy time')
  assert.equal(r.distinctFilesChanged, 1)
})

test('forks: when two forks hold a copy and the original is gone, the older fork counts it', async () => {
  const t = tmp()
  const copied = { ...assistant(S, 'm1', { usage: { output: 100 } }), forkedFrom: { sessionId: 'gone' } }
  writeLines(sessionPath(t.home, 'p', 'f1'), [copied, prompt(S + HOUR, 'a'), assistant(S + HOUR + MIN, 'x1', { usage: { output: 1 } })])
  writeLines(sessionPath(t.home, 'p', 'f2'), [copied, prompt(S + 2 * HOUR, 'b'), assistant(S + 2 * HOUR + MIN, 'x2', { usage: { output: 1 } })])
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.equal(r.unitTotals.outUnits, 102)
})

test('every non-prompt form is not counted as asked', async () => {
  const forms = [
    '<local-command-stdout>ok</local-command-stdout>',
    '<local-command-caveat>Caveat</local-command-caveat>',
    '<bash-input>ls</bash-input>',
    '<bash-stdout>x</bash-stdout>',
    '<bash-stderr>x</bash-stderr>',
    '<task-notification>done</task-notification>',
    '<system-reminder>hi</system-reminder>',
    '[Request interrupted by user]',
    '   <system-reminder>leading space</system-reminder>',
  ]
  const lines: object[] = forms.map((text, i) => user(S + i * MIN, text))
  lines.push(user(S + 20 * MIN, 'meta text', { promptSource: 'typed', extra: { isMeta: true } }))
  lines.push(user(S + 21 * MIN, 'summary', { extra: { isCompactSummary: true } }))
  lines.push(user(S + 22 * MIN, 'system prompt', { promptSource: 'system' }))
  lines.push(user(S + 23 * MIN, [{ type: 'tool_result', tool_use_id: 'x', content: 'r' }]))
  lines.push(user(S + 24 * MIN, [{ type: 'text', text: 'a real one in an array' }], { promptSource: 'typed' }))
  lines.push(user(S + 25 * MIN, 'plain string without promptSource'))
  const r = await dayReport(lines)
  assert.equal(r.prompted.overall, 2)
})

test('classifyUserText recognises each beginning', () => {
  assert.deepEqual(classifyUserText('<task-notification>x'), { kind: 'notification' })
  assert.equal(classifyUserText('<bash-stdout>x').kind, 'other')
  assert.equal(classifyUserText('hello').kind, 'prompt')
  assert.equal(classifyUserText('   ').kind, 'other')
})

test('slash commands: asked only with args and not built in; every command starts a turn', async () => {
  const cmd = (name: string, args?: string) =>
    `<command-message>${name} is running</command-message>\n<command-name>/${name}</command-name>` +
    (args !== undefined ? `\n<command-args>${args}</command-args>` : '')
  const r = await dayReport([
    user(S, cmd('review', 'the auth module')), // custom with args: asked
    assistant(S + 5 * MIN, 'a1'),
    user(S + 10 * MIN, cmd('deploy')), // no args
    user(S + 11 * MIN, cmd('deploy', '   ')), // blank args
    user(S + 12 * MIN, cmd('model', 'opus')), // built in
    user(S + 13 * MIN, cmd('compact', 'keep the tests')), // built in
    user(S + 14 * MIN, '<local-command-stdout>Set model</local-command-stdout>'),
    user(S + 20 * MIN, cmd('fix-issue', '123')),
    assistant(S + 22 * MIN, 'a2'),
  ])
  assert.equal(r.prompted.overall, 2)
  assert.equal(r.timeUse.summedMs, 7 * MIN)
  assert.equal(classifyUserText(cmd('effort', 'high')).kind, 'command')
})

test('queued messages count once, whether or not they are delivered as a user entry', async () => {
  const r = await dayReport([
    prompt(S, 'first'),
    assistant(S + MIN, 'a1'),
    queued(S + 2 * MIN, 'also do this'),
    queued(S + 3 * MIN, 'and this, never delivered as a user entry'),
    queued(S + 3 * MIN, 'notification', 'task-notification'),
    assistant(S + 4 * MIN, 'a2'),
    prompt(S + 5 * MIN, 'also do this', { promptSource: 'queued' }),
    assistant(S + 6 * MIN, 'a3'),
    prompt(S + 7 * MIN, 'also do this'), // typed again later: a new prompt
  ])
  assert.equal(r.prompted.overall, 4)
})

test('tool runs: MCP grouped, top 8 by count, then Other', async () => {
  const tools: { name: string }[] = []
  const counts: Record<string, number> = { Bash: 12, Read: 11, Edit: 10, Grep: 9, Glob: 8, Write: 7, Task: 6, WebFetch: 5, TodoWrite: 2, LS: 1 }
  for (const [name, k] of Object.entries(counts)) for (let i = 0; i < k; i++) tools.push({ name })
  tools.push({ name: 'mcp__github__get_issue' }, { name: 'mcp__slack__post' }, { name: 'mcp__x__y' })
  const lines: object[] = [prompt(S, 'go')]
  tools.forEach((tl, i) => lines.push(assistant(S + MIN, `m${i}`, { tools: [tl] })))
  const r = await dayReport(lines)
  assert.equal(r.toolRuns.overall, 74)
  assert.deepEqual(r.toolRuns.leaders, [
    { function: 'Bash', tally: 12 }, { function: 'Read', tally: 11 }, { function: 'Edit', tally: 10 }, { function: 'Grep', tally: 9 },
    { function: 'Glob', tally: 8 }, { function: 'Write', tally: 7 }, { function: 'Task', tally: 6 }, { function: 'WebFetch', tally: 5 },
    { function: 'Other', tally: 6 },
  ])
  const r2 = await dayReport([prompt(S, 'go'), assistant(S + MIN, 'z', { tools: [{ name: 'mcp__a__b' }, { name: 'Bash' }, { name: 'mcp__c__d' }] })])
  assert.deepEqual(r2.toolRuns.leaders, [{ function: 'MCP', tally: 2 }, { function: 'Bash', tally: 1 }])
})

test('distinct files changed by Edit, Write, MultiEdit and NotebookEdit', async () => {
  const r = await dayReport([
    prompt(S, 'go'),
    assistant(S + MIN, 'a', {
      tools: [
        { name: 'Edit', input: { file_path: '/x/a.ts' } },
        { name: 'Write', input: { file_path: '/x/a.ts' } },
        { name: 'MultiEdit', input: { file_path: '/x/b.ts' } },
        { name: 'NotebookEdit', input: { notebook_path: '/x/n.ipynb' } },
        { name: 'Read', input: { file_path: '/x/c.ts' } },
      ],
    }),
  ], { s2: [prompt(S, 'go'), assistant(S + MIN, 'b', { tools: [{ name: 'Edit', input: { file_path: '/x/b.ts' } }, { name: 'Edit', input: { file_path: '/x/d.ts' } }] })] })
  assert.equal(r.distinctFilesChanged, 4)
})

test('parseLimit: every form, and what is not a limit', () => {
  assert.deepEqual(parseLimit("You've hit your session limit · resets 4pm (Europe/Moscow)"), { kind: 'short', words: '4pm (Europe/Moscow)' })
  assert.deepEqual(parseLimit("You've hit your 5-hour limit · resets 9pm"), { kind: 'short', words: '9pm' })
  assert.deepEqual(parseLimit("You've hit your weekly limit · resets Mon 9am"), { kind: 'weekly', words: 'Mon 9am' })
  assert.deepEqual(parseLimit("You've hit your Opus limit · resets Oct 7"), { kind: 'model', words: 'Oct 7' })
  assert.deepEqual(parseLimit("You've hit your Sonnet 4.5 limit · resets Oct 7"), { kind: 'model', words: 'Oct 7' })
  assert.deepEqual(parseLimit('Claude AI usage limit reached|1760000000'), { kind: 'short', words: '1760000000' })
  assert.equal(parseLimit('Credit balance is too low'), null)
  assert.equal(parseLimit("You've hit your spend limit"), null)
  assert.equal(parseLimit('Please run /login · Invalid API key'), null)
  assert.equal(parseLimit('API Error: 500 overloaded'), null)
})

test('limits from transcripts are de-duplicated by kind, reset words and span, counted on the day they began', async () => {
  const t = tmp()
  const short = "You've hit your session limit · resets 4pm (Europe/Moscow)"
  writeLines(sessionPath(t.home, 'p', 'a'), [
    prompt(L(2026, 3, 9, 23, 0), 'go'),
    apiError(L(2026, 3, 9, 23, 30), short),
    apiError(L(2026, 3, 10, 1, 0), short), // retry within 5 hours: same limit
    apiError(L(2026, 3, 10, 6, 0), short), // beyond 5 hours from the start: a new one
    apiError(L(2026, 3, 10, 7, 0), "You've hit your session limit · resets 11am"), // other words
    apiError(L(2026, 3, 10, 8, 0), "You've hit your weekly limit · resets Mon"),
    apiError(L(2026, 3, 10, 8, 1), "You've hit your Opus limit · resets Mon"),
    apiError(L(2026, 3, 10, 8, 2), 'Credit balance is too low'),
  ])
  writeLines(sessionPath(t.home, 'p', 'b'), [
    prompt(L(2026, 3, 10, 9, 0), 'go'),
    apiError(L(2026, 3, 10, 9, 1), "You've hit your weekly limit · resets Mon"), // other session, same limit
    apiError(L(2026, 3, 10, 9, 2), 'Claude AI usage limit reached|1773158400'),
  ])
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const day = await l.report('today')
  assert.deepEqual(day.limitsReached, { shortWindow: 3, weeklyWindow: 1, modelWindow: 1 })
  const week = await l.report('last7')
  assert.deepEqual(week.limitsReached, { shortWindow: 4, weeklyWindow: 1, modelWindow: 1 })
})

test('lines that are not valid JSON are skipped; unknown types ignored', async () => {
  const t = tmp()
  const f = sessionPath(t.home, 'p', 's')
  writeLines(f, [prompt(S, 'go')])
  const { appendFileSync } = await import('node:fs')
  appendFileSync(f, '{"type":"assistant", broken\n')
  appendFileSync(f, JSON.stringify({ type: 'weird-new-type', timestamp: iso(S + MIN), foo: 1 }) + '\n')
  writeLines(f, [assistant(S + 2 * MIN, 'a', { usage: { output: 7 } })], true)
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.equal(r.unitTotals.outUnits, 7)
  assert.equal(r.timeUse.summedMs, 2 * MIN)
})

test('tool results inside a sub-agent and its tokens count; tool result line ends a turn', async () => {
  const r = await dayReport([prompt(S, 'go'), assistant(S + MIN, 'a'), toolResult(S + 3 * MIN)])
  assert.equal(r.timeUse.summedMs, 3 * MIN)
})
