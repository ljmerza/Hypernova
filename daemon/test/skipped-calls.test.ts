// Claude Code 2.1.345 never runs a call that shares a reply with a question: the question pauses the reply, and the
// call's result is an error starting "[Tool call skipped:" (docs/PROTOCOL.md, "Reading transcripts", "Hidden
// entries"). It had no effects, so the chat leaves it out: its row, its result, and the activity totals. The fixture
// is a real transcript of Claude Code 2.1.345 against the fake provider (a question and `touch sibling.txt` in one
// reply, the question answered through the hook), every id faked (fixtures/skipped-calls).
process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { throwaway } from './helpers/kit.ts'
import { ledger, sessionPath, tmp, writeLines } from './activity/helpers.ts'

const { dir: scratch } = await throwaway('hn-skipped-')

const hub = await import('../src/hub.ts')
const { wholeTranscript, freshReadState, readOneLine } = await import('../src/normalize.ts')

const FIX = join(import.meta.dirname, 'fixtures', 'skipped-calls', 'question-and-bash-2.1.345.jsonl')
const text = readFileSync(FIX, 'utf8')
const lines = text.split('\n').filter(Boolean)
const objs = lines.map((l) => JSON.parse(l))
const ASK = 'toolu_test0000000000000001'
const BASH = 'toolu_test0000000000000002'
const SKIPPED = '[Tool call skipped: the turn paused before this call ran. Nothing refused it and it had no effects; re-run it if still needed.]'
const resultAt = objs.findIndex((o) => o.type === 'user' && JSON.stringify(o.message?.content).includes(SKIPPED))

test('the fixture is what Claude Code 2.1.345 wrote: the Bash call, then its skipped result as an error', () => {
  assert.ok(objs.some((o) => o.type === 'assistant' && o.message.content.some((b: any) => b.type === 'tool_use' && b.id === BASH && b.name === 'Bash')))
  const r = objs[resultAt].message.content[0]
  assert.equal(r.tool_use_id, BASH)
  assert.equal(r.is_error, true)
  assert.equal(r.content, SKIPPED)
  assert.equal(objs[resultAt].version, '2.1.345')
})

test('read whole, the skipped call isn’t in the chat; the question and the reply are', () => {
  const st = wholeTranscript(text)
  assert.equal(st.byId.get(BASH), undefined)
  assert.ok(!st.events.some((e) => e.id === BASH))
  const ask = st.byId.get(ASK) as any
  assert.equal(ask?.kind, 'tool')
  assert.equal(ask.status, 'done')
  assert.deepEqual(st.events.map((e) => e.kind), ['user', 'tool', 'assistant'])
  assert.equal(st.lastText, 'Side noted.')
})

test('read a line at a time, the call shows running until its skipped result, which takes it out and names it', () => {
  const st = freshReadState()
  for (const o of objs.slice(0, resultAt)) readOneLine(st, o)
  assert.equal((st.byId.get(BASH) as any)?.status, 'running', 'nothing says it will be skipped before its result')
  assert.deepEqual(st.dropped, [])
  readOneLine(st, objs[resultAt])
  assert.deepEqual(st.dropped, [BASH])
  assert.equal(st.byId.get(BASH), undefined)
  assert.ok(!st.events.some((e) => e.id === BASH))
  assert.ok(!st.changed.has(BASH))
})

test('a call that really failed still shows as failed, and the words alone, not an error, are no skip', () => {
  const at = (s: number) => new Date(Date.UTC(2026, 11, 11, 12, 0, s)).toISOString()
  const call = (id: string, s: number) => ({ type: 'assistant', uuid: `a-${id}`, parentUuid: 'p1', timestamp: at(s), message: { id: `m-${id}`, model: 'm', content: [{ type: 'tool_use', id, name: 'Bash', input: { command: 'false' } }] } })
  const result = (id: string, s: number, content: string, isError: boolean) => ({ type: 'user', uuid: `r-${id}`, parentUuid: `a-${id}`, timestamp: at(s), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content, ...(isError ? { is_error: true } : {}) }] } })
  const st = freshReadState()
  for (const o of [
    { type: 'user', uuid: 'p1', parentUuid: null, timestamp: at(0), message: { role: 'user', content: 'go' } },
    call('failed', 1), result('failed', 2, 'Exit code 1', true),
    call('said', 3), result('said', 4, SKIPPED, false),
    call('later', 5), result('later', 6, `Exit code 2\n${SKIPPED}`, true),
  ]) readOneLine(st, o)
  assert.equal((st.byId.get('failed') as any)?.status, 'error')
  assert.equal((st.byId.get('said') as any)?.status, 'done', 'not an error: shown as it is')
  assert.equal((st.byId.get('later') as any)?.status, 'error', 'the words not at the start: shown as it is')
  assert.deepEqual(st.dropped, [])
})

test('the server takes the skipped call back from every client and never sends it again', () => {
  const sid = '00000000-0000-4000-8000-000000000999'
  const cwd = join(scratch, 'proj')
  mkdirSync(cwd, { recursive: true })
  const path = hub.transcriptFile(cwd, sid)
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, lines.slice(0, resultAt).join('\n') + '\n')
  hub.upsertChat(sid, { workFolder: cwd, condition: 'busy' })
  hub.readerFor(hub.getChat(sid)!)
  assert.ok(hub.postsFor(sid).some((e) => e.id === BASH), 'shown while its result hasn’t come')
  const out: any[] = []
  const leave = hub.joinClient({ send: (s) => out.push(JSON.parse(s)) })
  try {
    appendFileSync(path, lines.slice(resultAt).join('\n') + '\n')
    hub.scanTranscripts()
    assert.ok(out.some((m) => m.topic === 'post.gone' && m.chatRef === sid && m.ref === BASH), 'taken back')
    assert.ok(!out.some((m) => m.topic === 'post.added' && m.chatRef === sid && m.post?.ref === BASH), 'not sent again')
    assert.ok(!hub.postsFor(sid).some((e) => e.id === BASH))
    assert.equal(hub.getChat(sid)!.latestWords, 'Side noted.')
  } finally {
    leave()
  }
})

test('the activity totals don’t count the skipped call', async () => {
  const t = tmp()
  writeLines(sessionPath(t.home, '-tmp-hn-test-proj', 's1'), objs)
  const r = await ledger({ home: t.home, store: t.store, now: () => Date.UTC(2026, 11, 11, 20, 0) }).report('today')
  assert.equal(r.toolRuns.overall, 1)
  assert.deepEqual(r.toolRuns.leaders.map((l) => l.function), ['AskUserQuestion'])
})

test('the activity totals don’t count a skipped edit or its file; one that ran counts', async () => {
  const t = tmp()
  const at = (s: number) => new Date(Date.UTC(2026, 11, 11, 12, 0, s)).toISOString()
  const edit = (id: string, file: string) => ({ type: 'tool_use', id, name: 'Edit', input: { file_path: file, old_string: 'a', new_string: 'b' } })
  writeLines(sessionPath(t.home, '-w', 's1'), [
    { type: 'user', uuid: 'p1', timestamp: at(0), message: { role: 'user', content: 'go' } },
    { type: 'assistant', uuid: 'a1', timestamp: at(1), message: { id: 'm1', model: 'm', content: [edit('e1', '/w/ran.ts')] } },
    { type: 'assistant', uuid: 'a2', timestamp: at(1), message: { id: 'm1', model: 'm', content: [{ type: 'tool_use', id: 'q1', name: 'AskUserQuestion', input: {} }] } },
    { type: 'assistant', uuid: 'a3', timestamp: at(1), message: { id: 'm1', model: 'm', content: [edit('e2', '/w/skipped.ts')] } },
    { type: 'user', uuid: 'r1', timestamp: at(2), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'e1', content: 'ok' }] }, toolUseResult: {} },
    { type: 'user', uuid: 'r2', timestamp: at(2), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'q1', content: 'answered' }] }, toolUseResult: {} },
    { type: 'user', uuid: 'r3', timestamp: at(2), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'e2', content: SKIPPED, is_error: true }] }, toolUseResult: SKIPPED },
  ])
  const r = await ledger({ home: t.home, store: t.store, now: () => Date.UTC(2026, 11, 11, 20, 0) }).report('today')
  assert.equal(r.toolRuns.overall, 2)
  assert.deepEqual(r.toolRuns.leaders.map((l) => [l.function, l.tally]).sort(), [['AskUserQuestion', 1], ['Edit', 1]])
  assert.equal(r.distinctFilesChanged, 1)
})
