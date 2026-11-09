import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Claim } from '../../src/normalize/contract.ts'
import { iso, json, newReader, T0 } from './fakes.ts'

const enqueue = (at: number, content?: unknown) => ({ type: 'queue-operation', operation: 'enqueue', timestamp: iso(at), ...(content === undefined ? {} : { content }) })
const dequeue = (at: number) => ({ type: 'queue-operation', operation: 'dequeue', timestamp: iso(at) })
const remove = (at: number, content: string, reason?: string, commandUuid?: string) => ({ type: 'queue-operation', operation: 'remove', timestamp: iso(at), content, reason, commandUuid })
const popAll = (at: number, content?: string) => ({ type: 'queue-operation', operation: 'popAll', timestamp: iso(at), content })
const user = (uuid: string, at: number, content: unknown, extra: Record<string, unknown> = {}) =>
  ({ type: 'user', uuid, parentUuid: null, timestamp: iso(at), message: { content }, ...extra })
const queued = (uuid: string | undefined, at: number, prompt: unknown, extra: Record<string, unknown> = {}) =>
  ({ type: 'attachment', uuid, timestamp: iso(at), attachment: { type: 'queued_command', prompt, source_uuid: extra.source_uuid, commandMode: 'prompt', origin: { kind: 'human' }, ...extra } })

function claims(table: Record<string, Claim>) {
  const calls: [string | null, number][] = []
  const fn = (content: string | null, ts: number): Claim | null => {
    calls.push([content, ts])
    return table[content ?? '<null>'] ?? null
  }
  return { fn, calls }
}

test('enqueue with claims, the owner text rule, and a dequeued prompt', () => {
  const { r } = newReader()
  const st = r.openState()
  const c = claims({ 'fix it': { clientId: 'phone', bash: false, text: 'fix it' }, 'ls': { clientId: 'desk', bash: true, text: 'ls' } })
  st.claim = c.fn
  r.readLine(st, enqueue(10, 'fix it'))
  r.readLine(st, enqueue(11, 'ls'))
  r.readLine(st, enqueue(12, '<task-notification><task-id>b1</task-id><status>completed</status></task-notification>'))
  r.readLine(st, enqueue(13, '<other-session>hi</other-session>'))
  r.readLine(st, enqueue(14, '  '))
  r.readLine(st, enqueue(15, '<pasted_content id="abcd">\npasted words\n</pasted_content id="abcd">'))
  assert.deepEqual(c.calls, [['fix it', T0 + 10], ['ls', T0 + 11], ['pasted words', T0 + 15]])
  assert.equal(JSON.stringify(st.queue), JSON.stringify([
    { id: 'q:1', content: 'fix it', at: T0 + 10, clientId: 'phone' },
    { id: 'q:2', content: 'ls', at: T0 + 11, clientId: 'desk', bash: true },
    { id: 'q:3', content: 'pasted words', at: T0 + 15, clientId: null },
  ]))
  assert.equal(st.queueChanged, true)
  assert.deepEqual(json(st.links), [{ kind: 'end', ts: T0 + 12, taskId: 'b1', toolUseId: null, status: 'completed', summary: null, result: null, tokens: null, toolUses: null, durationMs: null, agentCount: null, agentsError: null, waiting: null }])
  assert.deepEqual(r.queueForClients(st.queue), [
    { id: 'q:1', text: 'fix it', at: T0 + 10, clientId: 'phone' },
    { id: 'q:2', text: '!ls', at: T0 + 11, clientId: 'desk' },
    { id: 'q:3', text: 'pasted words', at: T0 + 15, clientId: null },
  ])
  st.queueChanged = false
  r.readLine(st, dequeue(20))
  r.readLine(st, user('u1', 21, ' fix  it ', { promptSource: 'queued' }))
  assert.equal(JSON.stringify(st.byId.get('u1')), JSON.stringify({ id: 'u1', kind: 'user', ts: T0 + 21, text: 'fix  it', clientId: 'phone' }))
  assert.deepEqual(st.queue.map((e) => e.id), ['q:2', 'q:3'])
  assert.equal(st.queueChanged, true)
  // the ! command takes its entry by its typed text
  r.readLine(st, user('u2', 22, '<bash-input>ls</bash-input>'))
  assert.equal((st.byId.get('u2') as any).clientId, 'desk')
  assert.deepEqual(st.queue.map((e) => e.id), ['q:3'])
})

test('placeholders, loans and reclaims', () => {
  const { r } = newReader()
  const st = r.openState()
  let lend: Claim | null = { clientId: 'phone', bash: true, text: 'npm test' }
  st.claim = (content) => (content === null ? lend : null)
  r.readLine(st, enqueue(10)) // a prompt logged with no text: lent the send being typed
  lend = null
  r.readLine(st, enqueue(11, '')) // unknown, no claim
  assert.equal(JSON.stringify(st.queue), JSON.stringify([
    { id: 'q:1', content: 'npm test', at: T0 + 10, clientId: 'phone', lent: true, bash: true },
    { id: 'q:2', content: '', at: T0 + 11, clientId: null },
  ]))
  assert.deepEqual(r.queueForClients(st.queue).map((q) => q.text), ['!npm test'])
  // now the text itself is logged: the loan comes back as a claim
  r.readLine(st, enqueue(12, 'npm  test'))
  assert.equal(JSON.stringify(st.queue), JSON.stringify([
    { id: 'q:1', content: '', at: T0 + 10, clientId: null },
    { id: 'q:2', content: '', at: T0 + 11, clientId: null },
    { id: 'q:3', content: 'npm  test', at: T0 + 12, clientId: 'phone', bash: true },
  ]))
  // the same text queued again: no loan left
  r.readLine(st, enqueue(13, 'npm test'))
  assert.equal(st.queue[3].clientId, null)
  // the same text twice: taken in order
  r.readLine(st, user('u1', 20, 'npm test'))
  r.readLine(st, user('u2', 21, 'npm test'))
  assert.deepEqual([(st.byId.get('u1') as any).clientId, (st.byId.get('u2') as any).clientId], ['phone', undefined])
  // a dequeue with no text match takes the first unknown entry
  r.readLine(st, dequeue(30))
  r.readLine(st, user('u3', 31, 'something else'))
  assert.deepEqual(st.queue.map((e) => e.id), ['q:2'])
  // without a dequeue, nothing
  r.readLine(st, user('u4', 32, 'another'))
  assert.deepEqual(st.queue.map((e) => e.id), ['q:2'])
  // but a queued/sdk source takes an unknown entry
  r.readLine(st, user('u5', 33, 'sdk one', { promptSource: 'sdk' }))
  assert.deepEqual(st.queue, [])
})

test('images in a prompt still find their entry', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, enqueue(1, 'look at this'))
  st.queue[0].clientId = 'c'
  r.readLine(st, user('u1', 2, [{ type: 'image', source: {} }, { type: 'text', text: 'look at this' }]))
  assert.equal((st.byId.get('u1') as any).clientId, 'c')
  assert.equal(st.queue.length, 0)
})

test('remove: absorbed then its attachment; cancelled; dropped', () => {
  const { r, clock } = newReader()
  const st = r.openState()
  st.claim = (content) => (content ? { clientId: `c-${content}`, bash: false, text: content } : null)
  r.readLine(st, enqueue(1, 'one'))
  r.readLine(st, enqueue(2, 'two'))
  r.readLine(st, enqueue(3, 'three'))
  r.readLine(st, enqueue(4))
  clock.now = 5555
  r.readLine(st, remove(5, 'one', 'absorbed_mid_turn', 'cmd-1'))
  assert.equal(JSON.stringify(st.absorbed.get('cmd-1')), JSON.stringify({ clientId: 'c-one', content: 'one', entry: { id: 'q:1', content: 'one', at: T0 + 1, clientId: 'c-one' }, ts: T0 + 5, seenAt: 5555 }))
  assert.deepEqual(r.visibleQueue(st).map((e) => e.id), ['q:1', 'q:2', 'q:3', 'q:4'])
  assert.deepEqual(r.queueForClients(r.visibleQueue(st)).map((e) => e.id), ['q:1', 'q:2', 'q:3'])
  st.queueChanged = false
  r.readLine(st, queued('att-1', 6, 'one', { source_uuid: 'cmd-1' }))
  assert.equal(st.queueChanged, true)
  assert.equal(st.absorbed.size, 0)
  assert.equal(JSON.stringify(st.byId.get('cmd-1')), JSON.stringify({ id: 'cmd-1', kind: 'user', ts: T0 + 6, text: 'one', clientId: 'c-one' }))
  // the user line with the same id adds nothing
  r.readLine(st, user('cmd-1', 7, 'one'))
  assert.equal(st.events.length, 1)
  assert.equal(r.visibleQueue(st), st.queue)

  r.readLine(st, remove(8, 'two', 'cleared_on_cancel'))
  assert.equal(JSON.stringify(st.events[1]), JSON.stringify({
    id: `qn:${T0 + 8}:1`, kind: 'notice', ts: T0 + 8, text: 'A queued message wasn’t sent.', tone: 'warn',
    unsent: { reason: 'dropped', prompts: [{ text: 'two', clientId: 'c-two' }] },
  }))
  // dropped by a hook: the unknown entry is filled in with the text
  r.readLine(st, remove(9, 'four', 'dropped_by_hook'))
  assert.deepEqual(json((st.events[2] as any).unsent), { reason: 'dropped', prompts: [{ text: 'four', clientId: null }] })
  // another reason only takes a matching entry, and says nothing
  r.readLine(st, remove(10, 'three', 'other'))
  r.readLine(st, remove(10, 'missing', 'cleared_on_cancel'))
  assert.equal(st.events.length, 3)
  assert.deepEqual(st.queue, [])
  // tags in the text: not the owner's
  r.readLine(st, remove(11, '<x>y</x>', 'absorbed_mid_turn', 'cmd-x'))
  assert.equal(st.absorbed.size, 0)
})

test('remove absorbed then releaseHeld', () => {
  const { r, clock } = newReader()
  const st = r.openState()
  r.readLine(st, enqueue(1, 'held one'))
  r.readLine(st, enqueue(2, 'held two'))
  st.queue[1].clientId = 'cl'
  clock.now = 100
  r.readLine(st, remove(3, 'held one', 'absorbed_mid_turn', 'k1'))
  clock.now = 200
  r.readLine(st, remove(4, 'held two', 'absorbed_mid_turn', 'k2'))
  r.readLine(st, remove(4, 'held three', 'absorbed_mid_turn', 'k3')) // no entry: still held
  assert.equal(st.absorbed.get('k3')!.entry, null)
  st.queueChanged = false
  assert.deepEqual(r.releaseHeld(st, 150), ['k1'])
  assert.equal(st.queueChanged, true)
  assert.deepEqual(r.releaseHeld(st, 200), ['k2', 'k3'])
  assert.equal(JSON.stringify(st.events), JSON.stringify([
    { id: 'k1', kind: 'user', ts: T0 + 3, text: 'held one' },
    { id: 'k2', kind: 'user', ts: T0 + 4, text: 'held two', clientId: 'cl' },
    { id: 'k3', kind: 'user', ts: T0 + 4, text: 'held three' },
  ]))
  assert.equal(st.firstPrompt, 'held one')
  // already seen ids aren't held
  r.readLine(st, remove(5, 'x', 'absorbed_mid_turn', 'k1'))
  assert.equal(st.absorbed.size, 0)
})

test('popAll: a single match, several in one text, placeholders, popCatch', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, popAll(0, 'nothing queued'))
  assert.equal(st.events.length, 0)
  for (const [i, t] of ['alpha', 'beta', 'gamma'].entries()) r.readLine(st, enqueue(i + 1, t))
  r.readLine(st, enqueue(4))
  // one entry matches the whole text
  r.readLine(st, popAll(5, 'beta'))
  assert.deepEqual(st.queue.map((e) => e.id), ['q:1', 'q:3', 'q:4'])
  assert.equal(JSON.stringify(st.events[0]), JSON.stringify({
    id: `qn:${T0 + 5}:0`, kind: 'notice', ts: T0 + 5, text: 'A queued message went back to the terminal’s input box.', tone: 'info',
    unsent: { reason: 'returned', prompts: [{ text: 'beta', clientId: null }] },
  }))
  // several in one text: only the held ones when they make up the text
  const before = st.queue
  r.readLine(st, popAll(6, 'alpha\ngamma'))
  assert.notEqual(st.queue, before)
  assert.deepEqual(st.queue.map((e) => e.id), ['q:4'])
  assert.equal((st.events[1] as any).text, '2 queued messages went back to the terminal’s input box.')
  // placeholders counted when the held ones don't make up the text
  r.readLine(st, enqueue(7, 'delta'))
  r.readLine(st, popAll(8, 'delta and more'))
  assert.deepEqual(st.queue, [])
  assert.deepEqual(json((st.events[2] as any).unsent), { reason: 'returned', prompts: [{ text: 'delta', clientId: null }] })
  assert.equal((st.events[2] as any).text, '2 queued messages went back to the terminal’s input box.')
  // a lone placeholder takes the text
  r.readLine(st, enqueue(9))
  r.readLine(st, popAll(10, 'typed later'))
  assert.deepEqual(json((st.events[3] as any).unsent.prompts), [{ text: 'typed later', clientId: null }])
  // no text: everything goes back, into popCatch when it's a list
  r.readLine(st, enqueue(11, 'e1'))
  r.readLine(st, enqueue(12))
  st.popCatch = []
  r.readLine(st, popAll(13))
  assert.deepEqual(st.popCatch.map((e) => e.id), ['q:7', 'q:8'])
  assert.equal(st.events.length, 4)
  assert.deepEqual(st.queue, [])
  st.popCatch = null
  r.readLine(st, enqueue(14, 'f1'))
  r.readLine(st, popAll(15, '<tagged>x</tagged>'))
  assert.equal(st.events.length, 5)
  assert.deepEqual(r.unsentList([{ id: 'x', content: '@"/attach/a.png"\nhi', at: 0, clientId: 'c', bash: true }]), [{ text: '!hi', clientId: 'c' }])
  assert.equal(r.unsentWords('dropped', 3), '3 queued messages weren’t sent.')
  assert.equal(r.unsentWords('returned', 0), '0 queued messages went back to the terminal’s input box.')
})

test('queueForClients: files and shortening', () => {
  const { r } = newReader()
  const out = r.queueForClients([
    { id: 'a', content: '', at: 1, clientId: null },
    { id: 'b', content: '@"/attach/p.png"\n' + 'w'.repeat(400), at: 2, clientId: 'c' },
  ])
  assert.equal(JSON.stringify(out), JSON.stringify([{ id: 'b', text: 'w'.repeat(299) + '…', files: [{ path: '/attach/p.png', name: 'p.png', mime: null, size: 0 }], at: 2, clientId: 'c' }]))
})

test('rewritten claims and turn accounting', () => {
  const { r } = newReader()
  const st = r.openState()
  const calls: number[] = []
  st.claimRewritten = (ts) => {
    calls.push(ts)
    return { clientId: 'rw', bash: false, text: 'x' }
  }
  r.readLine(st, user('u1', 10, 'rewritten words', { promptRewritten: true }))
  assert.equal((st.byId.get('u1') as any).clientId, 'rw')
  assert.deepEqual(calls, [T0 + 10])
  r.readLine(st, user('u2', 11, 'plain', { promptRewritten: false }))
  assert.equal((st.byId.get('u2') as any).clientId, undefined)
  // a queue match wins over a rewritten claim
  r.readLine(st, enqueue(12, 'queued words'))
  st.queue[0].clientId = 'q'
  r.readLine(st, user('u3', 13, 'queued words', { promptRewritten: true }))
  assert.equal((st.byId.get('u3') as any).clientId, 'q')
  assert.equal(calls.length, 1)

  // hidden prompts with a promptSource use a dequeue up and start a turn
  r.readLine(st, enqueue(20, 'hidden one'))
  r.readLine(st, dequeue(21))
  r.readLine(st, user('m1', 22, '<system-reminder>internal</system-reminder>', { promptSource: 'system' }))
  assert.equal(st.turnAt, T0 + 22)
  assert.equal(st.queue.length, 1) // the dequeue was used up by the hidden line
  r.readLine(st, user('m2', 23, 'other text'))
  assert.equal(st.queue.length, 1)
  // a meta line takes its prompt out by text
  r.readLine(st, user('m3', 24, [{ type: 'text', text: 'hidden one' }], { isMeta: true }))
  assert.equal(st.queue.length, 0)
  assert.equal(st.turnAt, T0 + 23)
})

test('attachments: modes, origins and duplicates', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, enqueue(1, 'from phone'))
  st.queue[0].clientId = 'ph'
  r.readLine(st, queued('a1', 2, 'from phone', { source_uuid: 's1' }))
  assert.equal(JSON.stringify(st.byId.get('s1')), JSON.stringify({ id: 's1', kind: 'user', ts: T0 + 2, text: 'from phone', clientId: 'ph' }))
  r.readLine(st, user('s1', 3, 'from phone'))
  r.readLine(st, queued('a1', 3, 'from phone', { source_uuid: 's1' }))
  assert.equal(st.events.length, 1)
  r.readLine(st, queued('a2', 4, 'meta', { isMeta: true }))
  r.readLine(st, queued('a3', 4, 'other', { origin: { kind: 'agent' } }))
  r.readLine(st, queued('a4', 4, 'bash mode', { commandMode: 'bash' }))
  r.readLine(st, queued('a5', 4, '<system-reminder>x</system-reminder>'))
  r.readLine(st, queued('a6', 4, 'side', { }))
  r.readLine(st, { ...queued('a7', 4, 'sub'), isSidechain: true })
  r.readLine(st, { type: 'attachment', uuid: 'a8', timestamp: iso(4), attachment: { type: 'file' } })
  r.readLine(st, queued(undefined, 5, [{ type: 'text', text: 'blocks' }], { origin: undefined, commandMode: undefined }))
  assert.deepEqual(st.events.map((e) => e.id), ['s1', 'a6', `q:${T0 + 5}`])
})
