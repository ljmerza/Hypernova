import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, userLine, replyLine, toolUseLine, toolResultLine, reader, T0 } from './host.ts'
import type { Ev } from '../../../src/hub/transcripts/contract.ts'

function setup(lines: object[] = [userLine('u1', null, 'hello'), replyLine('a1', 'u1', 'm1', 'hi')]) {
  const s = makeHost()
  const path = s.transcript('e1', lines)
  const r = s.rec('e1', { transcriptPath: path })
  return { s, r, path }
}

const notice = (id: string, text = 'note'): Ev => ({ ref: id, category: 'heads_up', stamp: 1, content: text, mood: 'plain' })

test('putEvent appends a new event, replaces a known one where it stood, and tells every phone', () => {
  const { s, r } = setup()
  try {
    s.t.putEvent('e1', notice('n:a', 'one'))
    const st = r.parse!
    assert.deepEqual(st.events.map((e) => e.ref), ['u1', 't:m1', 'n:a'])
    const replacement = notice('u1', 'replaced')
    s.t.putEvent('e1', replacement)
    assert.deepEqual(st.events.map((e) => e.ref), ['u1', 't:m1', 'n:a'])
    assert.equal(st.events[0], replacement)
    assert.equal(st.byId.get('u1'), replacement)
    assert.deepEqual(s.sent.filter((m) => m.topic === 'post.added'), [
      { topic: 'post.added', chatRef: 'e1', post: notice('n:a', 'one') },
      { topic: 'post.added', chatRef: 'e1', post: replacement },
    ])
    s.t.putEvent('nobody', notice('n:b'))
    assert.equal(s.sent.filter((m) => m.topic === 'post.added').length, 2, 'an unknown session: nothing')
  } finally {
    s.close()
  }
})

test('putEvent of a tool event refreshes the turn, and of a to-do tool the to-do list too', () => {
  const { s } = setup()
  try {
    s.t.ensureParsed(s.recs.get('e1')!)
    s.calls.length = 0
    s.t.putEvent('e1', reader.makeToolEvent('toolu_t', 'TodoWrite', { todos: [] }, 1))
    assert.equal(s.of('refreshTodo').length, 1)
    assert.equal(s.of('refreshTurn').length, 1)
    s.calls.length = 0
    s.t.putEvent('e1', reader.makeToolEvent('toolu_b', 'Bash', { command: 'ls' }, 1))
    assert.equal(s.of('refreshTodo').length, 0)
    assert.equal(s.of('refreshTurn').length, 1)
    s.calls.length = 0
    s.t.putEvent('e1', notice('n:x'))
    assert.equal(s.of('refreshTurn').length, 0)
  } finally {
    s.close()
  }
})

test('emitEvent sends the event as the reading holds it, and tool results for tool events except Codex', () => {
  const { s, r } = setup([userLine('u1', null, 'go'), toolUseLine('a1', 'u1', 'm1', 'toolu_1', 'TodoWrite', { todos: [] })])
  try {
    s.t.emitEvent('e1', 'toolu_1')
    assert.equal(s.sent.length, 0, 'no reading yet: nothing')
    s.t.ensureParsed(r)
    s.calls.length = 0
    s.t.emitEvent('e1', 'toolu_1')
    assert.deepEqual(s.sent.at(-1), { topic: 'post.added', chatRef: 'e1', post: r.parse!.byId.get('toolu_1') })
    assert.deepEqual(s.of('sawToolResult'), [['e1', 'toolu_1']])
    assert.equal(s.of('refreshTodo').length, 1)
    assert.equal(s.of('refreshTurn').length, 1)
    r.engine = 'codex'
    s.calls.length = 0
    s.t.emitEvent('e1', 'toolu_1')
    assert.deepEqual(s.of('sawToolResult'), [])
    s.t.emitEvent('e1', 'unknown-id')
    assert.equal(s.sent.filter((m) => m.post?.ref === 'unknown-id').length, 0)
  } finally {
    s.close()
  }
})

test('notice makes an n: event with its mood, plain by default', (t) => {
  const { s, r } = setup()
  try {
    t.mock.method(Date, 'now', () => 777)
    s.t.notice('e1', 'Heads up')
    s.t.notice('e1', 'Bad', 'error')
    const [a, b] = r.parse!.events.slice(-2) as any[]
    assert.match(a.ref, /^n:[0-9a-f-]{36}$/)
    assert.deepEqual({ ...a, ref: 'x' }, { ref: 'x', category: 'heads_up', stamp: 777, content: 'Heads up', mood: 'plain' })
    assert.equal(b.mood, 'error')
    assert.notEqual(a.ref, b.ref)
  } finally {
    s.close()
  }
})

test('dropEvent takes a known event out and tells phones; an unknown one does nothing', () => {
  const { s, r } = setup()
  try {
    s.t.notice('e1', 'temporary')
    const id = r.parse!.events.at(-1)!.ref
    s.sent.length = 0
    s.t.dropEvent('e1', id)
    assert.equal(r.parse!.byId.has(id), false)
    assert.equal(r.parse!.events.some((e) => e.ref === id), false)
    assert.deepEqual(s.sent, [{ topic: 'post.gone', chatRef: 'e1', ref: id }])
    s.t.dropEvent('e1', 'n:never')
    s.t.dropEvent('nobody', id)
    assert.equal(s.sent.length, 1)
  } finally {
    s.close()
  }
})

test('seedFrom gives a fork copies of its parent\'s events before its own, with no messages', () => {
  const s = makeHost()
  try {
    const pp = s.transcript('parent', [userLine('p1', null, 'parent prompt'), replyLine('pa', 'p1', 'pm', 'parent reply')])
    const fp = s.transcript('fork', [userLine('f1', null, 'fork prompt', T0 + 100)])
    const parent = s.rec('parent', { transcriptPath: pp })
    const fork = s.rec('fork', { transcriptPath: fp })
    s.sent.length = 0
    s.t.seedFrom('fork', 'parent')
    const evMsgs = () => s.sent.filter((m) => m.topic === 'post.added' || m.topic === 'post.gone')
    assert.deepEqual(fork.parse!.events.map((e) => e.ref), ['p1', 't:pm', 'f1'])
    assert.notEqual(fork.parse!.events[0], parent.parse!.events[0], 'copies, not the same objects')
    assert.deepEqual(fork.parse!.events[0], parent.parse!.events[0])
    assert.equal(fork.parse!.byId.get('p1'), fork.parse!.events[0])
    assert.deepEqual(evMsgs(), [])
    s.t.seedFrom('fork', 'missing')
    assert.equal(fork.parse!.events.length, 3)
  } finally {
    s.close()
  }
})

test('loadHistory puts a history read elsewhere first, keeping only events not among it', () => {
  const { s, r } = setup()
  try {
    const history: Ev[] = [notice('h1'), notice('u1', 'from history')]
    s.sent.length = 0
    s.t.loadHistory('e1', history)
    assert.deepEqual(r.parse!.events.map((e) => e.ref), ['h1', 'u1', 't:m1'])
    assert.equal((r.parse!.byId.get('u1') as any).content, 'from history')
    assert.deepEqual(s.sent.filter((m) => m.topic === 'post.added' || m.topic === 'post.gone'), [])
  } finally {
    s.close()
  }
})

test('eventsFor gives the last events up to its limit, 400 by default, and [] for an unknown session', () => {
  const ls: object[] = []
  for (let i = 0; i < 450; i++) ls.push(replyLine(`a${i}`, null, `m${i}`, `reply ${i}`))
  const { s } = setup(ls)
  try {
    assert.equal(s.t.eventsFor('e1').length, 400)
    assert.equal(s.t.eventsFor('e1')[0].ref, 't:m50')
    assert.deepEqual(s.t.eventsFor('e1', 2).map((e) => e.ref), ['t:m448', 't:m449'])
    assert.deepEqual(s.t.eventsFor('nobody'), [])
  } finally {
    s.close()
  }
})

test('toolRunning looks back for a running tool, stopping at a prompt or result, passing over background launches', () => {
  const { s, r, path } = setup([userLine('u1', null, 'go'), toolUseLine('a1', 'u1', 'm1', 'toolu_1', 'Bash', { command: 'make' })])
  try {
    s.t.ensureParsed(r)
    assert.equal(s.t.toolRunning('e1'), true)
    s.append(path, [toolResultLine('r1', 'a1', 'toolu_1', 'ok')])
    s.t.readQueueNow('e1')
    assert.equal(s.t.toolRunning('e1'), false)
    s.append(path, [toolUseLine('a2', 'r1', 'm2', 'toolu_2', 'Agent', { description: 'look' })])
    s.t.readQueueNow('e1')
    assert.equal(s.t.toolRunning('e1'), true)
    s.opts.launchedBg.add('toolu_2')
    assert.equal(s.t.toolRunning('e1'), false)
    r.parse!.events.push({ ...reader.makeToolEvent('old', 'Bash', {}, 1) })
    r.parse!.events.push({ ref: 'uu', category: 'user', stamp: 1, content: 'later' })
    assert.equal(s.t.toolRunning('e1'), false, 'a prompt after it: false')
    assert.equal(s.t.toolRunning('nobody'), false)
  } finally {
    s.close()
  }
})

test('startTool notes the start, adds the event once, and returns what the reading holds', (t) => {
  const { s, r } = setup()
  try {
    t.mock.method(Date, 'now', () => 5000)
    const ev = s.t.startTool('e1', 'toolu_9', 'Read', { file_path: '/a/b/c.ts' })
    assert.deepEqual(s.of('noteToolStart'), [['e1', 'toolu_9', 5000]])
    assert.equal(ev, r.parse!.byId.get('toolu_9'))
    assert.equal(ev.progress, 'in_flight')
    assert.equal(ev.gist, 'b/c.ts')
    assert.equal(s.sent.filter((m) => m.topic === 'post.added').length, 1)
    const again = s.t.startTool('e1', 'toolu_9', 'Read', { file_path: '/a/b/c.ts' })
    assert.equal(again, ev)
    assert.equal(s.sent.filter((m) => m.topic === 'post.added').length, 1, 'known: no second event')
  } finally {
    s.close()
  }
})
