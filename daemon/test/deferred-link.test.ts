// What connects waiting messages to the daemon (deferred-link.ts): the session view from the hub,
// the hub's changes reaching the store, the send path's refusals as results, send-now, and the
// notification, all with a stand-in for the send. A real session's "when this finishes" is checked by hand.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, rmSync, utimesSync, writeFileSync } from 'node:fs'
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
const { deferred, deferredView, editedText, sendNow, startDeferred, useDeferredOps, waitingAttachments } = await import('../src/deferred-link.ts')
const { ATTACH_DIR, reapAttachments, withAttachments } = await import('../src/attachments.ts')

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

/** A file as an upload leaves one, in its own folder, made long ago when [days] says so. */
let folders = 0
function attached(name: string, days = 0): string {
  const dir = join(ATTACH_DIR, (++folders).toString(16).padStart(12, '0'))
  mkdirSync(dir, { recursive: true })
  const path = join(dir, name)
  writeFileSync(path, 'contents')
  const then = new Date(Date.now() - days * 24 * 3600_000)
  utimesSync(dir, then, then)
  return path
}

test('files: a client sees them apart from the words, on the feed too, and never a mention', async () => {
  const id = 'session-files'
  fresh(id, 'working')
  const path = attached('shot.png')
  const item = deferred().add({ sessionId: id, text: withAttachments('Look at this.', [path]), when: { kind: 'idle' } })
  const view = deferredView(item)
  assert.equal(view.text, 'Look at this.')
  assert.deepEqual(view.files, [{ path, name: 'shot.png', mime: 'image/png', size: 8 }])
  const heard = feed.filter((m) => m.t === 'deferred').at(-1)
  const said = heard.items.find((i: any) => i.id === item.id)
  assert.equal(said.text, 'Look at this.')
  assert.deepEqual(said.files.map((f: any) => f.path), [path])
  assert.ok(!JSON.stringify(heard).includes('@"'), 'no mention on the feed')
  deferred().cancel(item.id)
})

test('delivery: what reaches the session is what a normal send with those files types, words or none', async () => {
  sent.length = 0
  const id = 'session-send-files'
  fresh(id, 'idle')
  const one = attached('a.png')
  const two = attached('b.txt')
  // As http.ts builds a normal send's prompt.
  const normal = (text: string, files: string[]) => withAttachments(text.trim(), files)
  const worded = deferred().add({ sessionId: id, text: normal('  Read both.  ', [one, two]), when: { kind: 'at', at: Date.now() } })
  await settle()
  assert.deepEqual(sent, [{ id, text: `@"${one}" @"${two}"\n\nRead both.` }])
  assert.equal(statusOf(worded.id), 'sent')
  sent.length = 0
  // Its own session: one message at a time goes to a session, until it has been seen to take the last.
  const other = 'session-send-files-only'
  fresh(other, 'idle')
  const alone = deferred().add({ sessionId: other, text: normal('', [one]), when: { kind: 'at', at: Date.now() } })
  assert.equal(deferredView(alone).text, '', 'no words to show')
  await settle()
  // The store trims what it keeps; the space a prompt of files alone ends in comes back at delivery.
  assert.deepEqual(sent, [{ id: other, text: `@"${one}" ` }])
  deferred().cancel(worded.id)
  deferred().cancel(alone.id)
})

test('an edit: the words alone keep the files, the files alone keep the words, and nothing left is refused', () => {
  const path = attached('kept.png')
  const other = attached('other.png')
  const item = deferred().add({ sessionId: 'session-edit', text: withAttachments('The words.', [path]), when: { kind: 'idle' } })
  assert.equal(editedText(item, '  New words.  '), `@"${path}"\n\nNew words.`)
  assert.equal(editedText(item, undefined, [other]), `@"${other}"\n\nThe words.`)
  assert.equal(editedText(item, undefined, []), 'The words.', 'every file removed: the words stay')
  assert.equal(editedText(item, ''), `@"${path}" `, 'words removed: the file stays')
  const blank = deferred().add({ sessionId: 'session-edit', text: withAttachments('', [path]), when: { kind: 'idle' } })
  assert.equal(editedText(blank, undefined, []), '', 'neither left: the store refuses it')
  assert.throws(() => deferred().edit(blank.id, { text: editedText(blank, undefined, []) as string }), /text must be/)
  deferred().cancel(item.id)
  deferred().cancel(blank.id)
})

test('a file gone at delivery: the message doesn’t go without it, and the store is told so', async () => {
  sent.length = 0
  const id = 'session-file-gone'
  fresh(id, 'idle')
  const path = attached('gone.pdf')
  rmSync(join(path, '..'), { recursive: true })
  const item = deferred().add({ sessionId: id, text: withAttachments('Read it.', [path]), when: { kind: 'at', at: Date.now() } })
  await settle()
  assert.equal(sent.length, 0, 'never sent without it')
  const after = deferred().list().find((i) => i.id === item.id)!
  assert.equal(after.status, 'waiting', 'a refusal, to be tried again')
  assert.equal(after.failuresInARow, 1)
  deferred().cancel(item.id)
})

test('the 30-day cleanup: an unfinished message keeps its old file, a sent or cancelled one doesn’t, and others go as before', async () => {
  sent.length = 0
  const id = 'session-reap'
  fresh(id, 'working')
  const waiting = attached('waiting.png', 40)
  const going = attached('going.png', 40)
  const cancelled = attached('cancelled.png', 40)
  const unused = attached('unused.png', 40)
  const young = attached('young.png', 2)
  const keepItem = deferred().add({ sessionId: id, text: withAttachments('', [waiting]), when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  const goItem = deferred().add({ sessionId: id, text: withAttachments('Go.', [going]), when: { kind: 'idle' } })
  const cancelItem = deferred().add({ sessionId: id, text: withAttachments('Gone.', [cancelled]), when: { kind: 'idle' } })
  assert.deepEqual(waitingAttachments().sort(), [cancelled, going, waiting].sort())
  reapAttachments(waitingAttachments())
  for (const p of [waiting, going, cancelled]) assert.ok(existsSync(p), `${p} is kept while its message waits`)
  assert.ok(!existsSync(unused), 'nothing waits for this one: the cleanup goes on')
  assert.ok(existsSync(young), 'and leaves what isn’t old')
  deferred().cancel(cancelItem.id)
  hub.setState(id, 'idle')
  await settle()
  assert.equal(statusOf(goItem.id), 'sent')
  reapAttachments(waitingAttachments())
  assert.ok(existsSync(waiting), 'a repeat is never done')
  assert.ok(!existsSync(going), 'sent: no longer kept')
  assert.ok(!existsSync(cancelled), 'cancelled: no longer kept')
  deferred().cancel(keepItem.id)
  deferred().cancel(goItem.id)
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
