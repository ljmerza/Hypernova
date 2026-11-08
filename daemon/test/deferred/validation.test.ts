import { test } from 'node:test'
import assert from 'node:assert/strict'
import { DeferredError } from '../../src/deferred/deferred.ts'
import { harness, MIN } from './helpers.ts'

function code(fn: () => unknown, c: string) {
  assert.throws(fn, (e: unknown) => e instanceof DeferredError && e.code === c)
}

test('text is trimmed and must be 1 to 100,000 characters', () => {
  const h = harness()
  code(() => h.store.add({ sessionId: 's', text: '   ', when: { kind: 'idle' } }), 'bad_text')
  code(() => h.store.add({ sessionId: 's', text: '', when: { kind: 'idle' } }), 'bad_text')
  code(() => h.store.add({ sessionId: 's', text: 42 as unknown as string, when: { kind: 'idle' } }), 'bad_text')
  code(() => h.store.add({ sessionId: 's', text: 'x'.repeat(100_001), when: { kind: 'idle' } }), 'bad_text')
  const ok = h.store.add({ sessionId: 's', text: '  ' + 'x'.repeat(100_000) + '  ', when: { kind: 'at', at: h.clock.t + MIN } })
  assert.equal(ok.text.length, 100_000)
})

test('sessionId must be non-empty', () => {
  const h = harness()
  code(() => h.store.add({ sessionId: '', text: 'hi', when: { kind: 'idle' } }), 'not_found')
})

test('when is validated', () => {
  const h = harness()
  const bad: unknown[] = [
    null, {}, { kind: 'soon' }, { kind: 'at' }, { kind: 'at', at: 'tomorrow' }, { kind: 'at', at: NaN },
    { kind: 'repeat', days: [], time: '09:00' },
    { kind: 'repeat', days: [1, 1], time: '09:00' },
    { kind: 'repeat', days: [7], time: '09:00' },
    { kind: 'repeat', days: [1.5], time: '09:00' },
    { kind: 'repeat', days: [1], time: '24:00' },
    { kind: 'repeat', days: [1], time: '9:00' },
    { kind: 'repeat', days: [1], time: '09:60' },
    { kind: 'repeat', days: [1] },
  ]
  for (const when of bad) code(() => h.store.add({ sessionId: 's', text: 'hi', when: when as never }), 'bad_when')
  const r = h.store.add({ sessionId: 's', text: 'hi', when: { kind: 'repeat', days: [0, 6], time: '23:59' } })
  assert.equal(r.status, 'waiting')
})

test('an at time more than a minute in the past is in_the_past; within a minute goes at once', () => {
  const h = harness()
  code(() => h.store.add({ sessionId: 's', text: 'hi', when: { kind: 'at', at: h.clock.t - MIN - 1 } }), 'in_the_past')
  const r = h.store.add({ sessionId: 's', text: 'hi', when: { kind: 'at', at: h.clock.t - MIN + 1 } })
  assert.equal(r.status, 'ready')
})

test('at most 20 unfinished per session and 200 altogether', () => {
  const h = harness()
  const at = { kind: 'at' as const, at: h.clock.t + 60 * MIN }
  for (let i = 0; i < 20; i++) h.store.add({ sessionId: 'a', text: `m${i}`, when: at })
  code(() => h.store.add({ sessionId: 'a', text: 'one more', when: at }), 'too_many')
  for (let s = 0; s < 9; s++) for (let i = 0; i < 20; i++) h.store.add({ sessionId: `s${s}`, text: 'm', when: at })
  assert.equal(h.store.list().length, 200)
  code(() => h.store.add({ sessionId: 'fresh', text: 'm', when: at }), 'too_many')
  h.store.cancel(h.store.list('a')[0].id)
  h.store.add({ sessionId: 'a', text: 'room now', when: at })
})

test('sent items do not count toward the limits', async () => {
  const h = harness()
  h.store.start()
  for (let i = 0; i < 20; i++) {
    h.store.add({ sessionId: 'a', text: `m${i}`, when: { kind: 'idle' } })
    await h.advance(0)
    h.store.sessionWentIdle('a')
    await h.advance(0)
  }
  assert.equal(h.store.list('a').filter(d => d.status === 'sent').length, 20)
  h.store.add({ sessionId: 'a', text: 'still room', when: { kind: 'at', at: h.clock.t + MIN } })
})

test('edit, cancel and retry of unknown ids', () => {
  const h = harness()
  code(() => h.store.edit('nope', { text: 'x' }), 'not_found')
  code(() => h.store.retry('nope'), 'not_found')
  assert.equal(h.store.cancel('nope'), false)
  const r = h.store.add({ sessionId: 's', text: 'hi', when: { kind: 'at', at: h.clock.t + MIN } })
  code(() => h.store.edit(r.id, { text: ' ' }), 'bad_text')
  code(() => h.store.edit(r.id, { when: { kind: 'at', at: h.clock.t - 2 * MIN } }), 'in_the_past')
  code(() => h.store.edit(r.id, { when: { kind: 'repeat', days: [], time: '10:00' } }), 'bad_when')
  assert.equal(h.store.list()[0].text, 'hi')
})

test('list is oldest first and filters by session; returned objects are copies', () => {
  const h = harness()
  const a = h.store.add({ sessionId: 'a', text: '1', when: { kind: 'at', at: h.clock.t + MIN } })
  h.clock.t += 1
  const b = h.store.add({ sessionId: 'b', text: '2', when: { kind: 'at', at: h.clock.t + MIN } })
  h.clock.t += 1
  const c = h.store.add({ sessionId: 'a', text: '3', when: { kind: 'at', at: h.clock.t + MIN } })
  assert.deepEqual(h.store.list().map(d => d.id), [a.id, b.id, c.id])
  assert.deepEqual(h.store.list('a').map(d => d.id), [a.id, c.id])
  const got = h.store.list()[0]
  got.text = 'mutated'
  assert.equal(h.store.list()[0].text, '1')
})
