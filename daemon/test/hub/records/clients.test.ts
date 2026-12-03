// Clients and messages: broadcast, taps, counts and resync.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openRecords } from '../../../src/hub/records/records.ts'
import { stand, hostPart } from './host.ts'

test('broadcast: taps first, in the order added, then every feed gets the JSON', () => {
  const s = stand()
  const recs = openRecords(hostPart(s))
  const order: string[] = []
  recs.addClient({ send: (m) => order.push(`feed1 ${m}`) })
  recs.addClient({ send: (m) => order.push(`feed2 ${m}`) })
  recs.tapBroadcast((m) => order.push(`tap1 ${(m as any).t}`))
  recs.tapBroadcast((m) => order.push(`tap2 ${(m as any).t}`))
  recs.broadcast({ t: 'x', n: 1 })
  assert.deepEqual(order, ['tap1 x', 'tap2 x', 'feed1 {"t":"x","n":1}', 'feed2 {"t":"x","n":1}'])
})

test('broadcast: a throwing tap is logged and the rest go on; a throwing feed is skipped silently', () => {
  const s = stand()
  const recs = openRecords(hostPart(s))
  const got: string[] = []
  const err = new Error('tap broke')
  recs.tapBroadcast(() => { throw err })
  recs.tapBroadcast((m) => got.push(`tap ${(m as any).t}`))
  recs.addClient({ send: () => { throw new Error('dead socket') } })
  recs.addClient({ send: (m) => got.push(m) })
  recs.broadcast({ t: 'y' })
  assert.deepEqual(got, ['tap y', '{"t":"y"}'])
  assert.deepEqual(s.logs, [['broadcast tap failed', err]])
})

test('broadcast: the message is stringified once', (t) => {
  const recs = openRecords(hostPart(stand()))
  for (let i = 0; i < 3; i++) recs.addClient({ send() {} })
  const spy = t.mock.method(JSON, 'stringify')
  recs.broadcast({ t: 'z' })
  assert.equal(spy.mock.callCount(), 1)
})

test('addClient returns its remover; clientCount and phoneCount', () => {
  const recs = openRecords(hostPart(stand()))
  const got: string[] = []
  const offA = recs.addClient({ send: (m) => got.push(`a ${m}`), phone: true })
  const offB = recs.addClient({ send: (m) => got.push(`b ${m}`) })
  recs.addClient({ send() {}, phone: false })
  recs.addClient({ send() {}, phone: true })
  assert.equal(recs.clientCount(), 4)
  assert.equal(recs.phoneCount(), 2)
  offA()
  assert.equal(recs.clientCount(), 3)
  assert.equal(recs.phoneCount(), 1)
  offB()
  recs.broadcast({ t: 'q' })
  assert.deepEqual(got, [])
})

test('resyncClients calls resync on every feed that has one', () => {
  const recs = openRecords(hostPart(stand()))
  const r: string[] = []
  recs.addClient({ send() {}, resync: () => r.push('a') })
  recs.addClient({ send() {} })
  recs.addClient({ send() {}, phone: true, resync: () => r.push('c') })
  recs.resyncClients()
  assert.deepEqual(r, ['a', 'c'])
})
