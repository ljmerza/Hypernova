// What connects waiting messages to the daemon (deferred-link.ts): the session view from the hub,
// the hub's changes reaching the store, the send path's refusals as results, send-now, and the
// notification, all with a stand-in for the send. A real session's "when this finishes" is checked by hand.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-deferred-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.HOME = join(scratch, 'home')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.CODEX_HOME = join(scratch, 'codex')

import type { SessionState } from '../src/hub.ts'
const hub = await import('../src/hub.ts')
const { deferred, sendNow, startDeferred, useDeferredOps } = await import('../src/deferred-link.ts')

const sent: { id: string; text: string }[] = []
let refuse: { code: string; message: string } | null = null
useDeferredOps({
  current: (id) => id,
  send: async (id, text) => {
    if (refuse) throw Object.assign(new Error(refuse.message), { code: refuse.code })
    sent.push({ id, text })
  },
})
const feed: any[] = []
hub.addClient({ send: (s) => void feed.push(JSON.parse(s)), phone: true })
startDeferred()
const settle = () => new Promise((ok) => setTimeout(ok, 30))

const SESSION = 'session-one'
const fresh = (id: string, state: SessionState = 'working') => hub.upsertSession(id, { cwd: scratch, origin: 'terminal', title: 'T', state })
const statusOf = (id: string) => deferred().list().find((i) => i.id === id)?.status

after(() => {
  deferred().stop()
  rmSync(scratch, { recursive: true, force: true })
})

test('a session finishing its turn sends what waits for it, once, and clients hear each change', async () => {
  fresh(SESSION)
  const item = deferred().add({ sessionId: SESSION, text: 'After this.', when: { kind: 'idle' } })
  assert.equal(statusOf(item.id), 'waiting', 'still working: it waits')
  assert.ok(feed.some((m) => m.t === 'deferred' && m.items.some((i: any) => i.id === item.id)), 'clients heard it')
  await settle()
  assert.equal(sent.length, 0)
  hub.setState(SESSION, 'idle')
  await settle()
  assert.deepEqual(sent, [{ id: SESSION, text: 'After this.' }])
  assert.equal(statusOf(item.id), 'sent')
  hub.setState(SESSION, 'working')
  hub.setState(SESSION, 'idle')
  await settle()
  assert.equal(sent.length, 1, 'never again')
  deferred().cancel(item.id)
})

test('the session view: an open approval or menu needs the person; held until it clears', async () => {
  sent.length = 0
  const id = 'session-ask'
  hub.upsertSession(id, { cwd: scratch, origin: 'terminal', title: 'T', state: 'needs_you' })
  const item = deferred().add({ sessionId: id, text: 'Later.', when: { kind: 'at', at: Date.now() } })
  await settle()
  assert.equal(statusOf(item.id), 'held')
  assert.equal(deferred().list().find((i) => i.id === item.id)!.why, 'needs_person')
  assert.equal(sent.length, 0)
  hub.setState(id, 'idle')
  await settle()
  assert.deepEqual(sent, [{ id, text: 'Later.' }])
  deferred().cancel(item.id)
})

test('a limit stop: held with its reset, an item naming no time goes when the limit is over', async () => {
  sent.length = 0
  const id = 'session-limit'
  fresh(id, 'idle')
  const resetsAt = Date.now() + 3600_000
  hub.upsertSession(id, { blocked: { kind: 'limit', text: 'limit', resetsAt, autoResumeAt: null } })
  const item = deferred().add({ sessionId: id, text: 'Go.', when: { kind: 'at', at: Date.now() } })
  await settle()
  assert.equal(statusOf(item.id), 'held')
  assert.equal(deferred().list().find((i) => i.id === item.id)!.why, 'limited')
  assert.equal(sent.length, 0)
  hub.upsertSession(id, { blocked: null })
  await settle()
  assert.deepEqual(sent, [{ id, text: 'Go.' }])
  deferred().cancel(item.id)
})

test('a session that has gone is failed, and the notification names no words of the message', async () => {
  sent.length = 0
  const id = 'session-gone'
  fresh(id, 'working')
  const item = deferred().add({ sessionId: id, text: 'secret words here', when: { kind: 'idle' } })
  await settle()
  const notes = feed.filter((m) => m.t === 'note').length
  hub.forgetSession(id)
  await settle()
  assert.equal(statusOf(item.id), 'failed')
  const added = feed.filter((m) => m.t === 'note').slice(notes)
  assert.equal(added.length, 1)
  assert.ok(!JSON.stringify(added[0]).includes('secret words'))
  assert.equal(sent.length, 0)
  deferred().cancel(item.id)
})

test('a limit reset: the account coming out of its limit sends what waited for it', async () => {
  sent.length = 0
  const id = 'session-reset'
  fresh(id, 'idle')
  hub.upsertSession(id, { blocked: { kind: 'limit', text: 'limit', resetsAt: Date.now() + 3600_000, autoResumeAt: null } })
  const item = deferred().add({ sessionId: id, text: 'After the reset.', when: { kind: 'limit' } })
  await settle()
  assert.equal(statusOf(item.id), 'waiting')
  hub.broadcast({ t: 'account', account: { state: 'limited' } })
  hub.broadcast({ t: 'account', account: { state: 'ok' } })
  await settle()
  assert.deepEqual(sent, [{ id, text: 'After the reset.' }])
  deferred().cancel(item.id)
})

test('the send path’s refusals: needs_answer holds until it can try again', async () => {
  sent.length = 0
  const id = 'session-refuse'
  fresh(id, 'idle')
  refuse = { code: 'needs_answer', message: 'Answer it first.' }
  const item = deferred().add({ sessionId: id, text: 'Try.', when: { kind: 'at', at: Date.now() } })
  await settle()
  assert.equal(deferred().list().find((i) => i.id === item.id)!.why, 'needs_person')
  refuse = null
  deferred().retry(item.id)
  await settle()
  assert.deepEqual(sent, [{ id, text: 'Try.' }])
  deferred().cancel(item.id)
})

test('send-now: a waiting one-time item goes as soon as the session is free; a repeat gets a copy and keeps its schedule', async () => {
  sent.length = 0
  const id = 'session-now'
  fresh(id, 'working')
  const repeat = deferred().add({ sessionId: id, text: 'Daily.', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  const copy = sendNow(repeat.id)
  assert.notEqual(copy.id, repeat.id)
  assert.equal(statusOf(repeat.id), 'waiting', 'the schedule stays')
  await settle()
  assert.equal(sent.length, 0, 'the session is busy')
  hub.setState(id, 'idle')
  await settle()
  assert.deepEqual(sent, [{ id, text: 'Daily.' }])
  deferred().cancel(repeat.id)
  deferred().cancel(copy.id)
})
