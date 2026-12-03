// Part 6: the queue.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { OwnedText, UpcomingEntry } from '../../../src/normalize/contract.ts'
import { makeReader, J, ts, at, user, qop } from './ports.ts'

const P = (x: string) => `<pasted_content id="abcd">\n${x}\n</pasted_content id="abcd">`

test('enqueue: the person’s own text, ids from q:1, other text, task notifications', () => {
  const { r } = makeReader()
  const st = r.openState()
  const q0 = st.queue
  r.readLine(st, qop('enqueue', 1, 'first'))
  assert.notEqual(st.queue, q0) // replaced
  assert.equal(st.queueChanged, true)
  r.readLine(st, qop('enqueue', 2, `look ${P('pasted')}`))
  r.readLine(st, qop('enqueue', 3, `${P('a\nb')}`))
  assert.equal(J(st.queue), J([
    { id: 'q:1', content: 'first', at: at(1), clientId: null },
    { id: 'q:2', content: 'look pasted', at: at(2), clientId: null },
    { id: 'q:3', content: 'a\nb', at: at(3), clientId: null },
  ]))
  st.queueChanged = false
  const q1 = st.queue
  r.readLine(st, qop('enqueue', 4, '<other-tool>text</other-tool>'))
  r.readLine(st, qop('enqueue', 4, '   '))
  r.readLine(st, qop('enqueue', 4, 5))
  r.readLine(st, qop('enqueue', 4, '<pasted_content id="abcd">\nunclosed'))
  assert.equal(st.queue, q1)
  assert.equal(st.queueChanged, false)
  r.readLine(st, qop('enqueue', 5, '<task-notification><task-id>b7</task-id><status>completed</status></task-notification>'))
  assert.equal(st.queue, q1)
  assert.equal(J(st.links), J([{ kind: 'end', ts: at(5), taskId: 'b7', toolUseId: null, status: 'completed', summary: null, result: null, tokens: null, toolUses: null, durationMs: null, agentCount: null, agentsError: null, waiting: null }]))
  // each state counts its own ids
  const st2 = r.openState()
  r.readLine(st2, qop('enqueue', 1, 'x'))
  assert.equal(st2.queue[0].id, 'q:1')
})

test('enqueue: claims, bash, and lent entries reclaimed', () => {
  const { r } = makeReader()
  const st = r.openState()
  const asked: [string | null, number][] = []
  let answer: OwnedText | null = { clientId: 'phone-1', bash: true, text: 'ls -la' }
  st.claim = (content, t) => { asked.push([content, t]); return answer }
  // no content: a lent entry, keys in order
  r.readLine(st, qop('enqueue', 1))
  assert.equal(J(st.queue[0]), J({ id: 'q:1', content: 'ls -la', at: at(1), clientId: 'phone-1', lent: true, bash: true }))
  assert.equal(st.queueChanged, true)
  answer = null
  st.queueChanged = false
  const q = st.queue
  r.readLine(st, qop('enqueue', 2, null))
  r.readLine(st, qop('enqueue', 3, ''))
  assert.notEqual(st.queue, q)
  assert.equal(st.queueChanged, false) // unclaimed: not a change
  assert.equal(J(st.queue.slice(1)), J([{ id: 'q:2', content: '', at: at(2), clientId: null }, { id: 'q:3', content: '', at: at(3), clientId: null }]))
  // the text comes: no claim, so the lent entry is reclaimed
  r.readLine(st, qop('enqueue', 4, 'ls  -la'))
  assert.equal(J(st.queue), J([
    { id: 'q:1', content: '', at: at(1), clientId: null },
    { id: 'q:2', content: '', at: at(2), clientId: null },
    { id: 'q:3', content: '', at: at(3), clientId: null },
    { id: 'q:4', content: 'ls  -la', at: at(4), clientId: 'phone-1', bash: true },
  ]))
  assert.deepEqual(asked, [[null, at(1)], [null, at(2)], [null, at(3)], ['ls  -la', at(4)]])
  // a claim for the text
  answer = { clientId: 'phone-2', bash: false, text: 'hello' }
  r.readLine(st, qop('enqueue', 5, 'hello'))
  assert.equal(J(st.queue.at(-1)), J({ id: 'q:5', content: 'hello', at: at(5), clientId: 'phone-2' }))
  // without st.claim: a lent entry with no clientId isn't reclaimed
  const st2 = r.openState()
  st2.queue = [{ id: 'q:7', content: 'x', at: 1, clientId: null, lent: true }]
  r.readLine(st2, qop('enqueue', 6, 'x'))
  assert.equal(st2.queue.length, 2)
  assert.equal(st2.queue[1].clientId, null)
})

test('dequeue, prompts taking entries, [image], empty entries with promptSource and dequeues', () => {
  const { r } = makeReader()
  const st = r.openState()
  st.queue = [
    { id: 'q:1', content: 'see the [image] here', at: 1, clientId: 'c-img' },
    { id: 'q:2', content: '', at: 2, clientId: 'c-empty' },
    { id: 'q:3', content: 'fix it', at: 3, clientId: 'c-fix' },
  ]
  // a plain match, through compare keys
  r.readLine(st, user('u1', null, 1, '  fix   it '))
  assert.equal((st.byId.get('u1') as any).clientId, 'c-fix')
  assert.deepEqual(st.queue.map(e => e.id), ['q:1', 'q:2'])
  // a prompt with [image] matching the entry without it
  st.queue = [{ id: 'q:4', content: 'see the  here', at: 4, clientId: 'c-img2' }, ...st.queue]
  r.readLine(st, user('u2', 'u1', 2, [{ type: 'text', text: 'see the' }, { type: 'image' }, { type: 'text', text: 'here' }]))
  assert.equal(st.byId.get('u2')!.kind, 'user')
  assert.equal((st.byId.get('u2') as any).text, 'see the\n[image]\nhere')
  assert.equal((st.byId.get('u2') as any).clientId, 'c-img') // a plain match comes first
  r.readLine(st, user('u2b', 'u2', 2, [{ type: 'text', text: 'see the' }, { type: 'image' }, { type: 'text', text: 'here' }]))
  assert.equal((st.byId.get('u2b') as any).clientId, 'c-img2') // then the match without [image]
  // no match, no dequeue, no promptSource: the empty entry stays
  r.readLine(st, user('u3', 'u2b', 3, 'unrelated'))
  assert.equal('clientId' in st.byId.get('u3')!, false)
  assert.deepEqual(st.queue.map(e => e.id), ['q:2'])
  // a waiting dequeue lets the empty one be taken
  r.readLine(st, qop('dequeue', 4))
  r.readLine(st, user('u4', 'u3', 5, 'something new'))
  assert.equal((st.byId.get('u4') as any).clientId, 'c-empty')
  assert.deepEqual(st.queue, [])
  // promptSource queued or sdk does too
  st.queue = [{ id: 'q:8', content: '', at: 8, clientId: 'c-sdk' }, { id: 'q:9', content: '', at: 9, clientId: 'c-q' }]
  r.readLine(st, user('u5', 'u4', 6, 'from sdk', { promptSource: 'sdk' }))
  r.readLine(st, user('u6', 'u5', 7, 'queued one', { promptSource: 'queued' }))
  r.readLine(st, user('u7', 'u6', 8, 'typed', { promptSource: 'typed' }))
  assert.equal(J(['u5', 'u6', 'u7'].map(i => (st.byId.get(i) as any).clientId ?? null)), J(['c-sdk', 'c-q', null]))
  // commands match as typed
  st.queue = [{ id: 'q:10', content: '/review  pr', at: 10, clientId: 'c-cmd' }, { id: 'q:11', content: '!ls', at: 11, clientId: 'c-sh', bash: true }]
  r.readLine(st, user('u8', 'u7', 9, '<command-message>review</command-message><command-name>/review</command-name><command-args>pr</command-args>'))
  r.readLine(st, user('u9', 'u8', 10, '<bash-input>ls</bash-input>'))
  assert.equal((st.byId.get('u8') as any).clientId, 'c-cmd')
  assert.equal((st.byId.get('u9') as any).clientId, 'c-sh')
})

test('dequeues: used by hidden lines and meta lines with promptSource; turnAt raised', () => {
  const { r } = makeReader()
  const st = r.openState()
  st.queue = [{ id: 'q:1', content: '', at: 1, clientId: 'c1' }]
  r.readLine(st, qop('dequeue', 1))
  r.readLine(st, user('h1', null, 5, '<system-reminder>x</system-reminder>', { promptSource: 'queued' }))
  assert.equal(st.turnAt, at(5))
  r.readLine(st, user('u1', 'h1', 6, 'plain'))
  assert.equal('clientId' in st.byId.get('u1')!, false) // the dequeue was used by the hidden line
  r.readLine(st, qop('dequeue', 7))
  r.readLine(st, user('m1', 'u1', 8, 'meta words', { isMeta: true, promptSource: 'x' }))
  assert.equal(st.turnAt, at(8))
  r.readLine(st, user('u2', 'm1', 9, 'plain two'))
  assert.equal('clientId' in st.byId.get('u2')!, false)
  // a meta line takes a matching entry, but never an empty one
  st.queue = [{ id: 'q:5', content: '', at: 1, clientId: 'c5' }, { id: 'q:6', content: 'expanded skill text', at: 1, clientId: 'c6' }]
  r.readLine(st, qop('dequeue', 10))
  r.readLine(st, user('m2', 'u2', 11, [{ type: 'text', text: 'expanded skill' }, { type: 'text', text: 'text' }], { isMeta: true }))
  assert.deepEqual(st.queue.map(e => e.id), ['q:5'])
  r.readLine(st, user('m3', 'm2', 12, 'no match', { isMeta: true, promptSource: 'queued' }))
  assert.deepEqual(st.queue.map(e => e.id), ['q:5'])
  // outputs don't raise turnAt
  r.readLine(st, user('o1', 'm3', 30, '<local-command-stdout>ok</local-command-stdout>'))
  assert.equal(st.turnAt, at(12))
})

test("a rewritten prompt's sender", () => {
  const { r } = makeReader()
  const st = r.openState()
  const asked: number[] = []
  st.claimRewritten = t => { asked.push(t); return { clientId: 'rewriter', bash: false, text: '' } }
  r.readLine(st, user('u1', null, 1, 'expanded words', { promptRewritten: true }))
  assert.equal((st.byId.get('u1') as any).clientId, 'rewriter')
  assert.deepEqual(asked, [at(1)])
  r.readLine(st, user('u2', 'u1', 2, 'not rewritten'))
  r.readLine(st, user('u3', 'u2', 3, '<command-name>/x</command-name>', { promptRewritten: true }))
  assert.deepEqual(asked, [at(1)])
  st.claimRewritten = () => null
  r.readLine(st, user('u4', 'u3', 4, 'rewritten, unknown', { promptRewritten: true }))
  assert.equal('clientId' in st.byId.get('u4')!, false)
})

test('remove: matching, empty fallbacks, absorbed prompts, dropped notices', () => {
  const { r, ports } = makeReader()
  const st = r.openState()
  st.queue = [{ id: 'q:1', content: 'one', at: 1, clientId: 'c1' }, { id: 'q:2', content: '', at: 2, clientId: 'c2' }, { id: 'q:3', content: 'three', at: 3, clientId: null, bash: true }]
  r.readLine(st, qop('remove', 1, 'one'))
  assert.deepEqual(st.queue.map(e => e.id), ['q:2', 'q:3'])
  st.queueChanged = false
  r.readLine(st, qop('remove', 2, 'unknown'))
  r.readLine(st, qop('remove', 2, '<x>tagged</x>', { reason: 'absorbed_mid_turn' }))
  assert.equal(st.queueChanged, false)
  // absorbed mid-turn, the empty entry taking the text
  ports.clock.t = 777
  r.readLine(st, qop('remove', 3, 'held words', { reason: 'absorbed_mid_turn', commandUuid: 'cmd-1' }))
  assert.equal(J(st.absorbed.get('cmd-1')), J({ clientId: 'c2', content: 'held words', entry: { id: 'q:2', content: 'held words', at: 2, clientId: 'c2' }, ts: at(3), seenAt: 777 }))
  assert.deepEqual(st.queue.map(e => e.id), ['q:3'])
  // absorbed with nothing taken
  r.readLine(st, qop('remove', 4, 'nothing queued', { reason: 'absorbed_mid_turn', commandUuid: 'cmd-2' }))
  assert.equal(J(st.absorbed.get('cmd-2')), J({ clientId: null, content: 'nothing queued', entry: null, ts: at(4), seenAt: 777 }))
  // an id that is already an event isn't absorbed
  r.readLine(st, user('ev1', null, 5, 'already here'))
  r.readLine(st, qop('remove', 6, 'already here', { reason: 'absorbed_mid_turn', commandUuid: 'ev1' }))
  assert.equal(st.absorbed.has('ev1'), false)
  // cleared on cancel: a dropped notice
  const n = st.events.length
  r.readLine(st, qop('remove', 7, 'three', { reason: 'cleared_on_cancel' }))
  assert.equal(J(st.events.at(-1)), J({ id: `qn:${at(7)}:${n}`, kind: 'notice', ts: at(7), text: 'A queued message wasn’t sent.', tone: 'warn', unsent: { reason: 'dropped', prompts: [{ text: '!three', clientId: null }] } }))
  st.queue = [{ id: 'q:9', content: '', at: 9, clientId: 'c9' }]
  r.readLine(st, qop('remove', 8, 'hook said no', { reason: 'dropped_by_hook' }))
  assert.equal(J((st.events.at(-1) as any).unsent), J({ reason: 'dropped', prompts: [{ text: 'hook said no', clientId: 'c9' }] }))
  // other reasons don't fall back to empty entries
  st.queue = [{ id: 'q:10', content: '', at: 10, clientId: null }]
  const len = st.events.length
  r.readLine(st, qop('remove', 9, 'no match', { reason: 'other' }))
  r.readLine(st, qop('remove', 9, 'no match either', { reason: 'cleared_on_cancel' }))
  assert.equal(st.events.length, len + 1)
  assert.equal(st.queue.length, 0)
  r.readLine(st, qop('remove', 9, 'empty queue', { reason: 'cleared_on_cancel' }))
  assert.equal(st.events.length, len + 1)
})

test('absorbed prompts: lines that come, visibleQueue, releaseHeld', () => {
  const { r, ports } = makeReader()
  const st = r.openState()
  st.queue = [{ id: 'q:1', content: 'alpha', at: 1, clientId: 'cA' }, { id: 'q:2', content: 'beta', at: 2, clientId: 'cB' }, { id: 'q:3', content: 'gamma', at: 3, clientId: null }]
  ports.clock.t = 100
  r.readLine(st, qop('remove', 1, 'alpha', { reason: 'absorbed_mid_turn', commandUuid: 'A' }))
  ports.clock.t = 200
  r.readLine(st, qop('remove', 2, 'beta', { reason: 'absorbed_mid_turn', commandUuid: 'B' }))
  r.readLine(st, qop('remove', 3, 'not queued', { reason: 'absorbed_mid_turn', commandUuid: 'C' }))
  assert.deepEqual(r.visibleQueue(st).map(e => e.id), ['q:1', 'q:2', 'q:3'])
  assert.deepEqual(st.queue.map(e => e.id), ['q:3'])
  // the line for A arrives: its sender is the absorbed one's
  st.queueChanged = false
  r.readLine(st, user('A', null, 4, 'alpha'))
  assert.equal((st.byId.get('A') as any).clientId, 'cA')
  assert.equal(st.queueChanged, true)
  assert.deepEqual(r.visibleQueue(st).map(e => e.id), ['q:2', 'q:3'])
  // releaseHeld: those seen at or before the moment
  st.queueChanged = false
  assert.deepEqual(r.releaseHeld(st, 150), [])
  assert.deepEqual(r.releaseHeld(st, 200), ['B', 'C'])
  assert.equal(J(st.byId.get('B')), J({ id: 'B', kind: 'user', ts: at(2), text: 'beta', clientId: 'cB' }))
  assert.equal(J(st.byId.get('C')), J({ id: 'C', kind: 'user', ts: at(3), text: 'not queued' }))
  assert.equal(st.queueChanged, true)
  assert.equal(st.absorbed.size, 0)
  assert.equal(r.visibleQueue(st), st.queue) // itself when none held
  // not a prompt, or already an event: released but not applied
  st.absorbed.set('D', { clientId: null, content: '<command-name>/x</command-name>', entry: null, ts: 1, seenAt: 1 })
  st.absorbed.set('A', { clientId: null, content: 'alpha', entry: null, ts: 1, seenAt: 1 })
  st.queueChanged = false
  assert.deepEqual(r.releaseHeld(st, 1), [])
  assert.equal(st.absorbed.size, 0)
  assert.equal(st.queueChanged, false)
})

test('popAll: each case, with and without popCatch', () => {
  const { r } = makeReader()
  const e = (id: string, content: string, extra: Partial<UpcomingEntry> = {}): UpcomingEntry => ({ id, content, at: 1, clientId: `c-${id}`, ...extra })
  const fresh = (q: UpcomingEntry[]) => { const st = r.openState(); st.queue = q; return st }
  // empty queue: nothing
  const s0 = fresh([])
  r.readLine(s0, qop('popAll', 1, 'x'))
  assert.equal(s0.events.length + Number(s0.queueChanged), 0)
  // no content: all come back
  const s1 = fresh([e('1', 'one'), e('2', ''), e('3', 'three', { bash: true })])
  r.readLine(s1, qop('popAll', 2))
  assert.deepEqual(s1.queue, [])
  assert.equal(J(s1.events), J([{ id: `qn:${at(2)}:0`, kind: 'notice', ts: at(2), text: '3 queued messages went back to the terminal’s input box.', tone: 'info', unsent: { reason: 'returned', prompts: [{ text: 'one', clientId: 'c-1' }, { text: '!three', clientId: 'c-3' }] } }]))
  // a matching entry alone
  const s2 = fresh([e('1', 'one'), e('2', 'two')])
  r.readLine(s2, qop('popAll', 3, ' two '))
  assert.deepEqual(s2.queue.map(x => x.id), ['1'])
  assert.equal((s2.events[0] as any).text, 'A queued message went back to the terminal’s input box.')
  // contained ones and empty ones
  const s3 = fresh([e('1', 'one'), e('2', ''), e('3', 'three'), e('4', 'zzz')])
  r.readLine(s3, qop('popAll', 4, 'one\nthree\nmore'))
  assert.deepEqual(s3.queue.map(x => x.id), ['4'])
  assert.equal((s3.events[0] as any).unsent.prompts.length, 2)
  assert.equal((s3.events[0] as any).text, '3 queued messages went back to the terminal’s input box.')
  // the contained ones run together equal the text: just those
  const s4 = fresh([e('1', 'one'), e('2', ''), e('3', 'three')])
  r.readLine(s4, qop('popAll', 5, 'one\nthree'))
  assert.deepEqual(s4.queue.map(x => x.id), ['2'])
  // exactly one empty comes back: it takes the text
  const s5 = fresh([e('1', ''), e('2', 'other')])
  r.readLine(s5, qop('popAll', 6, 'typed text'))
  assert.equal(J((s5.events[0] as any).unsent), J({ reason: 'returned', prompts: [{ text: 'typed text', clientId: 'c-1' }] }))
  assert.deepEqual(s5.queue.map(x => x.id), ['2'])
  // nothing comes back: no notice, queue unchanged
  const s6 = fresh([e('1', 'one')])
  r.readLine(s6, qop('popAll', 7, 'unrelated'))
  assert.equal(s6.events.length, 0)
  assert.equal(s6.queueChanged, false)
  // popCatch: added to it, no notice
  const s7 = fresh([e('1', 'one'), e('2', '')])
  const caught: UpcomingEntry[] = [e('0', 'earlier')]
  s7.popCatch = caught
  r.readLine(s7, qop('popAll', 8))
  assert.equal(s7.popCatch, caught)
  assert.deepEqual(caught.map(x => x.id), ['0', '1', '2'])
  assert.equal(s7.events.length, 0)
  assert.equal(s7.queueChanged, true)
  const s8 = fresh([e('1', '')])
  s8.popCatch = []
  r.readLine(s8, qop('popAll', 9, P('pasted')))
  assert.equal(J(s8.popCatch), J([{ id: '1', content: 'pasted', at: 1, clientId: 'c-1' }]))
  // popCatch null: a notice
  const s9 = fresh([e('1', 'one')])
  s9.popCatch = null
  r.readLine(s9, qop('popAll', 10))
  assert.equal(s9.events.length, 1)
})

test('matching through pastes', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, qop('enqueue', 1, `fix ${P('a\nb')} please`))
  assert.equal(st.queue[0].content, 'fix\na\nb\nplease')
  r.readLine(st, user('u1', null, 2, `fix ${P('a\nb')} please`))
  assert.deepEqual(st.queue, [])
  r.readLine(st, qop('enqueue', 3, P('x y')))
  r.readLine(st, qop('remove', 4, P('xy')))
  assert.deepEqual(st.queue, [])
})

test('unsentWords, unsentList, queueForClients', () => {
  const { r } = makeReader()
  assert.equal(r.unsentWords('returned', 1), 'A queued message went back to the terminal’s input box.')
  assert.equal(r.unsentWords('returned', 4), '4 queued messages went back to the terminal’s input box.')
  assert.equal(r.unsentWords('dropped', 1), 'A queued message wasn’t sent.')
  assert.equal(r.unsentWords('dropped', 2), '2 queued messages weren’t sent.')
  const entries: UpcomingEntry[] = [
    { id: 'q:1', content: 'look\n[file: /up/a.png]', at: 5, clientId: 'c1' },
    { id: 'q:2', content: '', at: 6, clientId: null },
    { id: 'q:3', content: 'ls', at: 7, clientId: null, bash: true },
    { id: 'q:4', content: '!pwd', at: 8, clientId: null, bash: true },
    { id: 'q:5', content: 'w'.repeat(400), at: 9, clientId: null },
  ]
  assert.equal(J(r.unsentList(entries)), J([{ text: 'look', clientId: 'c1' }, { text: '', clientId: null }, { text: '!ls', clientId: null }, { text: '!pwd', clientId: null }, { text: 'w'.repeat(400), clientId: null }]))
  assert.equal(J(r.queueForClients(entries)), J([
    { id: 'q:1', text: 'look', files: [{ path: '/up/a.png', name: 'a.png', mime: null, size: 1 }], at: 5, clientId: 'c1' },
    { id: 'q:3', text: '!ls', at: 7, clientId: null },
    { id: 'q:4', text: '!pwd', at: 8, clientId: null },
    { id: 'q:5', text: 'w'.repeat(299) + '…', at: 9, clientId: null },
  ]))
  assert.deepEqual(r.queueForClients(null as any), [])
  assert.deepEqual(r.unsentList(null as any), [])
})
