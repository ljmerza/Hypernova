// agentEvents: windows, cursors, stamps, readings kept, failures.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openAgentView } from '../../../src/agents/files/view.ts'
import type { AgentEvents } from '../../../src/agents/files/contract.ts'
import { A1, A2, L, RUN, jsonl, makeHost, put, session, tmp } from './helpers.ts'

const NAME = `agent-${A1}.jsonl`

function setup() {
  const t = tmp()
  const host = makeHost()
  const { sub } = session(t.dir, host)
  const file = path.join(sub, NAME)
  const view = openAgentView(host)
  const append = (...lines: unknown[]) => fs.appendFileSync(file, jsonl(...lines))
  return { t, host, sub, file, view, append }
}

const ids = (a: AgentEvents | null) => a!.posts.map((e) => e.id)
const CURSOR = /^[0-9a-f]{8}\.[0-9]+$/
const gen = (c: string) => c.split('.')[0]
const num = (c: string) => Number(c.split('.')[1])

function conversation() {
  return [
    L.task('u1', 'Read parser.ts and review it.'),
    L.text('u2', 'msg_01', 'Reading the parser.'),
    L.toolUse('u3', 'msg_01', 'tu-read'),
    L.toolResult('u4', 'tu-read'),
    L.thinking('u5', 'msg_02', 'hmm'),
  ]
}

test('agentEvents: the whole window', () => {
  const { t, view, file } = setup()
  try {
    put(file, jsonl(...conversation()))
    const a = view.agentEvents('S1', A1)!
    assert.equal(a.whole, true)
    assert.equal(a.launching, undefined)
    assert.ok(!('launching' in a))
    assert.match(a.pageMark, CURSOR)
    assert.deepEqual(ids(a), ['u1', 't:msg_01', 'tu-read', 'th:msg_02'])
    assert.equal(a.posts[2]!.status, 'done')
    assert.equal(a.posts[0]!.text, 'Read parser.ts and review it.')
    assert.equal(a.posts[0]!.kind, 'user')
    // The answer serialises in the shape the route sends.
    const sent = JSON.parse(JSON.stringify(a))
    assert.deepEqual(Object.keys(sent), ['posts', 'pageMark', 'whole'])
  } finally { t.done() }
})

test('agentEvents: limit 1 still has the task first; limit below 1 counts as 1', () => {
  const { t, view, file } = setup()
  try {
    put(file, jsonl(...conversation()))
    assert.deepEqual(ids(view.agentEvents('S1', A1, 1)), ['u1', 'th:msg_02'])
    assert.deepEqual(ids(view.agentEvents('S1', A1, 0)), ['u1', 'th:msg_02'])
    assert.deepEqual(ids(view.agentEvents('S1', A1, -5)), ['u1', 'th:msg_02'])
    assert.deepEqual(ids(view.agentEvents('S1', A1, 2)), ['u1', 'tu-read', 'th:msg_02'])
    // The task already in the window isn't repeated.
    assert.deepEqual(ids(view.agentEvents('S1', A1, 4)), ['u1', 't:msg_01', 'tu-read', 'th:msg_02'])
    assert.deepEqual(ids(view.agentEvents('S1', A1, 1000)), ['u1', 't:msg_01', 'tu-read', 'th:msg_02'])
  } finally { t.done() }
})

test('agentEvents: no task in the file, the window is just the last n', () => {
  const { t, view, file } = setup()
  try {
    put(file, jsonl(L.text('u2', 'm1', 'a'), L.text('u3', 'm2', 'b')))
    assert.deepEqual(ids(view.agentEvents('S1', A1, 1)), ['t:m2'])
  } finally { t.done() }
})

test('agentEvents: a second request with nothing new: same events, nothing read twice', () => {
  const { t, host, view, file } = setup()
  try {
    put(file, jsonl(...conversation()))
    const a = view.agentEvents('S1', A1)!
    const lines = host.lines
    assert.equal(lines, 5)
    const b = view.agentEvents('S1', A1)!
    assert.equal(host.lines, lines)
    assert.equal(host.readers, 1)
    assert.deepEqual(ids(b), ids(a))
    assert.equal(b.pageMark, a.pageMark)
    assert.equal(new Set(ids(b)).size, b.posts.length)
  } finally { t.done() }
})

test('agentEvents: appended lines are read incrementally, never the file again from the start', () => {
  const { t, host, view, file, append } = setup()
  try {
    put(file, jsonl(...conversation()))
    const a = view.agentEvents('S1', A1)!
    assert.equal(host.lines, 5)
    append(L.text('u6', 'msg_03', 'Done.'), L.toolUse('u7', 'msg_03', 'tu-2'))
    const b = view.agentEvents('S1', A1)!
    assert.equal(host.lines, 7) // only the two new lines
    assert.equal(host.readers, 1)
    assert.deepEqual(ids(b), ['u1', 't:msg_01', 'tu-read', 'th:msg_02', 't:msg_03', 'tu-2'])
    assert.equal(gen(b.pageMark), gen(a.pageMark))
    assert.ok(num(b.pageMark) > num(a.pageMark))
  } finally { t.done() }
})

test('agentEvents: a last line without its newline waits; blank and malformed lines are skipped', () => {
  const { t, host, view, file } = setup()
  try {
    const half = JSON.stringify(L.text('u2', 'msg_01', 'Reading.'))
    put(file, jsonl(L.task('u1', 'go')) + '\n   \n' + '{"type":"user", broken\n' + 'null\n' + '[1,2]\n' + half.slice(0, 20))
    const a = view.agentEvents('S1', A1)!
    assert.deepEqual(ids(a), ['u1'])
    assert.equal(host.lines, 3) // the task, null and [1,2]; the broken one never reaches the reader
    fs.appendFileSync(file, half.slice(20))
    assert.deepEqual(ids(view.agentEvents('S1', A1)), ['u1'])
    assert.equal(host.lines, 3)
    fs.appendFileSync(file, '\r\n')
    const b = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.deepEqual(ids(b), ['t:msg_01'])
    assert.equal(b.whole, false)
    assert.equal(b.posts[0]!.text, 'Reading.')
    assert.equal(host.lines, 4)
  } finally { t.done() }
})

test('agentEvents: a cursor answer has only the new and changed events, in order; empty when nothing changed', () => {
  const { t, view, file, append } = setup()
  try {
    put(file, jsonl(L.task('u1', 'go'), L.text('u2', 'm1', 'Hello'), L.toolUse('u3', 'm1', 'tu-1'), L.toolUse('u4', 'm1', 'tu-2')))
    const a = view.agentEvents('S1', A1)!
    const same = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.deepEqual(same, { posts: [], pageMark: a.pageMark, whole: false })

    // A result for the first tool (changed in place), a new event, then more text for m1 (changed in place).
    append(L.toolResult('u5', 'tu-1'), L.toolUse('u6', 'm2', 'tu-3'), L.text('u7', 'm1', ' world'))
    const b = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.equal(b.whole, false)
    assert.deepEqual(ids(b), ['t:m1', 'tu-1', 'tu-3']) // in their order in events, not stamp order
    assert.equal(b.posts[0]!.text, 'Hello world')
    assert.equal(b.posts[1]!.status, 'done')
    assert.ok(num(b.pageMark) > num(a.pageMark))

    // Only what changed since b.
    append(L.toolResult('u8', 'tu-2'))
    const c = view.agentEvents('S1', A1, 200, b.pageMark)!
    assert.deepEqual(ids(c), ['tu-2'])
    assert.equal(c.posts[0]!.status, 'done')
    // And from a's cursor, everything since a.
    const c2 = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.deepEqual(ids(c2), ['t:m1', 'tu-1', 'tu-2', 'tu-3'])
    assert.equal(c2.whole, false)
  } finally { t.done() }
})

test('agentEvents: stamps follow the content rules (text, thinking, tool_result, uuid fallback, changed)', () => {
  const { t, host, view, file, append } = setup()
  try {
    put(file, jsonl(L.task('u1', 'go'), L.thinking('u2', 'm1', 'a'), L.text('u3', 'm1', 'x'), L.toolUse('u4', 'm1', 'tu-1')))
    const a = view.agentEvents('S1', A1)!
    // A thinking line for m1 changes th:m1 in place.
    append(L.thinking('u5', 'm1', 'b'))
    const b = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.deepEqual(ids(b), ['th:m1'])
    assert.equal(b.posts[0]!.text, 'ab')
    // A text line without message.id: the reader keys it by uuid, and so do the stamps.
    append({ type: 'assistant', uuid: 'u6', message: { role: 'assistant', content: [{ type: 'text', text: 'solo' }] } })
    const c = view.agentEvents('S1', A1, 200, b.pageMark)!
    assert.deepEqual(ids(c), ['t:u6'])
    // The reader marks events changed: those are stamped; an id it marks that isn't in byId isn't.
    append(L.touch('u1', 'ghost'))
    const d = view.agentEvents('S1', A1, 200, c.pageMark)!
    assert.deepEqual(ids(d), ['u1'])
    assert.equal(d.posts[0]!.touched, true)
    assert.equal(num(d.pageMark), num(c.pageMark) + 1)
    // A tool_result for an unknown tool stamps nothing.
    append(L.toolResult('u7', 'nope'))
    const e = view.agentEvents('S1', A1, 200, d.pageMark)!
    assert.deepEqual(e, { posts: [], pageMark: d.pageMark, whole: false })
    assert.equal(host.logs.length, 0)
  } finally { t.done() }
})

test('agentEvents: the first stamp is 1 and the cursor before any is <generation>.0', () => {
  const { t, view, file, append } = setup()
  try {
    put(file, '')
    const a = view.agentEvents('S1', A1)!
    assert.deepEqual(a.posts, [])
    assert.equal(a.whole, true)
    assert.equal(num(a.pageMark), 0)
    assert.match(a.pageMark, /^[0-9a-f]{8}\.0$/)
    append(L.task('u1', 'go'))
    const b = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.equal(b.pageMark, `${gen(a.pageMark)}.1`)
    assert.deepEqual(ids(b), ['u1'])
    assert.equal(b.whole, false)
  } finally { t.done() }
})

test('agentEvents: cursors not this reading\'s, malformed, past the latest stamp, or with too many changes: full', () => {
  const { t, view, file, append } = setup()
  try {
    put(file, jsonl(...conversation()))
    const a = view.agentEvents('S1', A1, 200)!
    const g = gen(a.pageMark)
    const other = g === '00000000' ? '11111111' : '00000000'
    const n = num(a.pageMark)
    const bad = [
      `${other}.${n}`,          // another generation
      `${g}.${n + 1}`,          // past the latest stamp
      `${g.toUpperCase()}X.1`,
      `${g}.`, `${g}.-1`, `${g}.1.2`, `${g}.1e2`, `${g}. 1`, ` ${g}.1`, `${g}.1\n`,
      `${g}.${'0'.repeat(16)}`, // 16 digits
      g.slice(0, 7) + '.1', g + '0.1', '', 'cursor', '.', null, undefined,
    ]
    for (const c of bad) {
      const r = view.agentEvents('S1', A1, 200, c as string | null)!
      assert.equal(r.whole, true, String(c))
      assert.deepEqual(ids(r), ids(a), String(c))
      assert.equal(r.pageMark, a.pageMark)
    }
    // 15 digits with leading zeros is a well-formed cursor.
    const ok = view.agentEvents('S1', A1, 200, `${g}.${String(n).padStart(15, '0')}`)!
    assert.deepEqual(ok, { posts: [], pageMark: a.pageMark, whole: false })
    // More changes than the limit: full; exactly the limit: not.
    append(L.toolUse('x1', 'm9', 'tu-a'), L.toolUse('x2', 'm9', 'tu-b'), L.toolUse('x3', 'm9', 'tu-c'))
    const two = view.agentEvents('S1', A1, 2, a.pageMark)!
    assert.equal(two.whole, true)
    assert.deepEqual(ids(two), ['u1', 'tu-b', 'tu-c'])
    const three = view.agentEvents('S1', A1, 3, a.pageMark)!
    assert.equal(three.whole, false)
    assert.deepEqual(ids(three), ['tu-a', 'tu-b', 'tu-c'])
  } finally { t.done() }
})

test('agentEvents: a file rewritten shorter starts a new generation, read from the start', () => {
  const { t, host, view, file } = setup()
  try {
    put(file, jsonl(...conversation()))
    const a = view.agentEvents('S1', A1)!
    fs.writeFileSync(file, jsonl(L.task('n1', 'new task')))
    const b = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.equal(b.whole, true)
    assert.notEqual(gen(b.pageMark), gen(a.pageMark))
    assert.equal(num(b.pageMark), 1)
    assert.deepEqual(ids(b), ['n1'])
    assert.equal(host.readers, 2)
    // The new generation's cursor works.
    fs.appendFileSync(file, jsonl(L.text('n2', 'mm', 'hi')))
    const c = view.agentEvents('S1', A1, 200, b.pageMark)!
    assert.deepEqual(ids(c), ['t:mm'])
    assert.equal(c.whole, false)
  } finally { t.done() }
})

test('agentEvents: a different file for the same agent makes a new reading', () => {
  const { t, host, view, file, sub } = setup()
  try {
    put(file, jsonl(L.task('u1', 'first')))
    const a = view.agentEvents('S1', A1)!
    // The board now places the agent in a run, whose folder has its own file.
    put(path.join(sub, 'workflows', RUN, NAME), jsonl(L.task('r1', 'in run'), L.text('r2', 'm', 'x')))
    host.board.set(`S1/${A1}`, { workflowId: RUN, status: 'running', startedAt: host.clock })
    const b = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.equal(b.whole, true)
    assert.notEqual(gen(b.pageMark), gen(a.pageMark))
    assert.deepEqual(ids(b), ['r1', 't:m'])
  } finally { t.done() }
})

test('agentEvents: links and changed are emptied after reading', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const readings: ReturnType<typeof host.openReader>[] = []
    const open = host.openReader
    host.openReader = () => { const r = open(); readings.push(r); return r }
    put(path.join(sub, NAME), jsonl(L.task('u1', 'go'), L.link(), L.text('u2', 'm', 'a'), L.text('u3', 'm', 'b'), L.link()))
    const view = openAgentView(host)
    view.agentEvents('S1', A1)
    assert.equal(readings.length, 1)
    assert.deepEqual(readings[0]!.links, [])
    assert.equal(readings[0]!.changed.size, 0)
    // The same arrays are kept (emptied in place).
    const links = readings[0]!.links
    fs.appendFileSync(path.join(sub, NAME), jsonl(L.link(), L.text('u4', 'm', 'c')))
    view.agentEvents('S1', A1)
    assert.equal(readings[0]!.links, links)
    assert.equal(links.length, 0)
    assert.equal(readings[0]!.changed.size, 0)
  } finally { t.done() }
})

test('agentEvents: the starting answer, exactly, and null otherwise', () => {
  const t = tmp()
  try {
    const host = makeHost()
    session(t.dir, host)
    const view = openAgentView(host)
    const starting = JSON.parse(fs.readFileSync(path.join(import.meta.dirname, '..', '..', '..', '..', 'protocol', 'fixtures', 'rest-agent-events-starting.json'), 'utf8'))
    host.board.set(`S1/${A1}`, { workflowId: null, status: 'running', startedAt: host.clock - 119_999 })
    assert.deepEqual(view.agentEvents('S1', A1), { posts: [], pageMark: '', whole: true, launching: true })
    assert.deepEqual(JSON.parse(JSON.stringify(view.agentEvents('S1', A1))), starting)
    assert.deepEqual(Object.keys(view.agentEvents('S1', A1)!), Object.keys(starting)) // same key order
    // Also in a run whose folder isn't there yet.
    host.board.set(`S1/${A1}`, { workflowId: RUN, status: 'running', startedAt: host.clock })
    assert.deepEqual(view.agentEvents('S1', A1), starting)
    // Two minutes old: null.
    host.board.set(`S1/${A1}`, { workflowId: null, status: 'running', startedAt: host.clock - 120_000 })
    assert.equal(view.agentEvents('S1', A1), null)
    // Young but not running: null.
    for (const status of ['done', 'failed', 'Running', '']) {
      host.board.set(`S1/${A1}`, { workflowId: null, status, startedAt: host.clock })
      assert.equal(view.agentEvents('S1', A1), null, status)
    }
    // Not on the board: null.
    host.board.clear()
    assert.equal(view.agentEvents('S1', A1), null)
    // Running and young but its file is a link out: still only "starting", never the file.
    host.board.set(`S1/${A1}`, { workflowId: null, status: 'running', startedAt: host.clock })
    put(path.join(t.dir, 'secret.jsonl'), jsonl(L.task('s', 'SECRET')))
    fs.symlinkSync(path.join(t.dir, 'secret.jsonl'), path.join(t.dir, 'proj', 'S1', 'subagents', NAME))
    assert.deepEqual(view.agentEvents('S1', A1), starting)
    assert.equal(host.lines, 0)
  } finally { t.done() }
})

test('agentEvents: at most 8 readings, the oldest asked dropped', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const view = openAgentView(host)
    const agents = Array.from({ length: 9 }, (_, i) => `a${String(i + 1).repeat(16)}`)
    const cursors = new Map<string, string>()
    for (const a of agents.slice(0, 8)) {
      put(path.join(sub, `agent-${a}.jsonl`), jsonl(L.task(`t-${a}`, 'go')))
      cursors.set(a, view.agentEvents('S1', a)!.pageMark)
      host.clock += 1000
    }
    // Ask the first again: now the second is the oldest asked.
    assert.equal(view.agentEvents('S1', agents[0]!, 200, cursors.get(agents[0]!))!.whole, false)
    host.clock += 1000
    put(path.join(sub, `agent-${agents[8]}.jsonl`), jsonl(L.task('t9', 'go')))
    view.agentEvents('S1', agents[8]!)
    assert.equal(host.readers, 9)
    // The second was dropped: its old cursor gets a full answer from a new reading.
    const second = view.agentEvents('S1', agents[1]!, 200, cursors.get(agents[1]!))!
    assert.equal(second.whole, true)
    assert.notEqual(gen(second.pageMark), gen(cursors.get(agents[1]!)!))
    assert.equal(host.readers, 10)
    // That pushed out the third; the first is still kept.
    assert.equal(view.agentEvents('S1', agents[0]!, 200, cursors.get(agents[0]!))!.whole, false)
    assert.equal(host.readers, 10)
  } finally { t.done() }
})

test('agentEvents: prune drops readings not asked for in 10 minutes; a request drops them too', () => {
  const { t, host, view, file, sub } = setup()
  try {
    put(file, jsonl(L.task('u1', 'go')))
    put(path.join(sub, `agent-${A2}.jsonl`), jsonl(L.task('v1', 'go')))
    const a = view.agentEvents('S1', A1)!
    const b = view.agentEvents('S1', A2)!
    host.clock += 600_000
    view.prune(host.clock) // exactly 10 minutes: kept
    assert.equal(view.agentEvents('S1', A1, 200, a.pageMark)!.whole, false)
    host.clock += 1
    view.prune(host.clock)
    // A1 was asked a moment ago, A2 more than 10 minutes ago.
    assert.equal(view.agentEvents('S1', A1, 200, a.pageMark)!.whole, false)
    const b2 = view.agentEvents('S1', A2, 200, b.pageMark)!
    assert.equal(b2.whole, true)
    assert.notEqual(gen(b2.pageMark), gen(b.pageMark))
    // Without prune: a request itself drops the stale reading.
    host.clock += 600_001
    const a2 = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.equal(a2.whole, true)
    assert.notEqual(gen(a2.pageMark), gen(a.pageMark))
  } finally { t.done() }
})

test('agentEvents: a read failure is logged with the words, not thrown; the answer is what was read before',
  { skip: process.getuid?.() === 0 }, () => {
    const { t, host, view, file, append } = setup()
    try {
      put(file, jsonl(L.task('u1', 'go')))
      const a = view.agentEvents('S1', A1)!
      append(L.text('u2', 'm', 'more'))
      fs.chmodSync(file, 0)
      const b = view.agentEvents('S1', A1, 200, a.pageMark)!
      assert.deepEqual(b, { posts: [], pageMark: a.pageMark, whole: false })
      assert.equal(host.logs.length, 1)
      const [words, where, err] = host.logs[0]!
      assert.equal(words, 'agent transcript read failed')
      assert.equal(where, file)
      assert.ok(err instanceof Error)
      // Readable again: carries on from where it was.
      fs.chmodSync(file, 0o600)
      const c = view.agentEvents('S1', A1, 200, a.pageMark)!
      assert.deepEqual(ids(c), ['t:m'])
      assert.equal(c.whole, false)
    } finally { t.done() }
  })

test('agentEvents: a first read failure answers an empty window', { skip: process.getuid?.() === 0 }, () => {
  const { t, host, view, file } = setup()
  try {
    put(file, jsonl(L.task('u1', 'go')))
    fs.chmodSync(file, 0)
    const a = view.agentEvents('S1', A1)!
    assert.deepEqual(a.posts, [])
    assert.equal(a.whole, true)
    assert.match(a.pageMark, /^[0-9a-f]{8}\.0$/)
    assert.equal(host.logs[0]![0], 'agent transcript read failed')
  } finally { t.done() }
})

test('agentEvents: a reader that throws on a line is logged, the line skipped, and reading goes on', () => {
  const { t, host, view, file } = setup()
  try {
    put(file, jsonl(L.task('u1', 'go'), { type: 'boom' }, L.text('u2', 'm', 'after')))
    assert.deepEqual(ids(view.agentEvents('S1', A1)), ['u1', 't:m'])
    assert.equal(host.logs.length, 1)
  } finally { t.done() }
})

test('agentEvents: readings are per session and agent', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const s1 = session(t.dir, host, 'S1')
    const s2 = session(t.dir, host, 'S2')
    put(path.join(s1.sub, NAME), jsonl(L.task('one', 'go')))
    put(path.join(s2.sub, NAME), jsonl(L.task('two', 'go')))
    const view = openAgentView(host)
    assert.deepEqual(ids(view.agentEvents('S1', A1)), ['one'])
    assert.deepEqual(ids(view.agentEvents('S2', A1)), ['two'])
    assert.equal(host.readers, 2)
  } finally { t.done() }
})

test('every function works when taken off the object', () => {
  const { t, host, file } = setup()
  try {
    put(file, jsonl(L.task('u1', 'go')))
    const { agentFile, agentEvents, prune } = openAgentView(host)
    assert.equal(agentFile('S1', A1), file)
    const a = agentEvents('S1', A1)!
    assert.deepEqual(ids(a), ['u1'])
    const unbound = Reflect.apply(agentEvents, undefined, ['S1', A1, 200, a.pageMark]) as AgentEvents
    assert.equal(unbound.whole, false)
    assert.equal(Reflect.apply(agentFile, null, ['S1', A1]), file)
    prune(host.clock + 600_001)
    assert.equal(agentEvents('S1', A1, 200, a.pageMark)!.whole, true)
  } finally { t.done() }
})

test('the recorded answer has the shape this piece gives', () => {
  const recorded = JSON.parse(fs.readFileSync(path.join(import.meta.dirname, '..', '..', '..', '..', 'protocol', 'fixtures', 'rest-agent-events.json'), 'utf8'))
  assert.deepEqual(Object.keys(recorded).sort(), ['pageMark', 'posts', 'whole'])
  assert.equal(recorded.whole, true)
  assert.equal(typeof recorded.pageMark, 'string')
  assert.ok(Array.isArray(recorded.posts))
  // The posts there are in the phone's names (not this piece's job); the task comes first.
  assert.equal(recorded.posts[0].category, 'user')
})
