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
const { ENCLOSURE_DIR: ATTACH_DIR, reapEnclosures: reapAttachments, withEnclosures: withAttachments } = await import('../src/attachments.ts')

const sent: { id: string; text: string }[] = []
const started: { agent: string; folder: string; permissionMode: string; prompt: string; title: string | null; mcpArgs?: string[]; id: string }[] = []
let refuse: { code: string; message: string } | null = null
useDeferredOps({
  current: (id) => id,
  send: async (id, text) => {
    if (refuse) throw Object.assign(new Error(refuse.message), { code: refuse.code })
    sent.push({ id, text })
  },
  start: async (o) => {
    if (refuse) throw Object.assign(new Error(refuse.message), { code: refuse.code })
    const id = `new-${started.length + 1}`
    hub.upsertChat(id, { workFolder: o.folder, startedIn: 'this_app', heading: 'T', condition: 'launching' })
    started.push({ ...o, id })
    return id
  },
})
const feed: any[] = []
hub.joinClient({ send: (s) => void feed.push(JSON.parse(s)), phone: true })
startDeferred()
const settle = () => new Promise((ok) => setTimeout(ok, 30))

const SESSION = 'session-one'
const fresh = (id: string, state: SessionState = 'busy') => hub.upsertChat(id, { workFolder: scratch, startedIn: 'tty', heading: 'T', condition: state })
const statusOf = (id: string) => deferred().list().find((i) => i.id === id)?.status

after(() => {
  deferred().stop()
  rmSync(scratch, { recursive: true, force: true })
})

test('a session finishing its turn sends what waits for it, once, and clients hear each change', async () => {
  fresh(SESSION)
  const item = deferred().add({ sessionId: SESSION, text: 'After this.', when: { kind: 'idle' } })
  assert.equal(statusOf(item.id), 'waiting', 'still working: it waits')
  assert.ok(feed.some((m) => m.topic === 'later.changed' && m.scheduled.some((i: any) => i.ref === item.id)), 'clients heard it')
  await settle()
  assert.equal(sent.length, 0)
  hub.setCondition(SESSION, 'resting')
  await settle()
  assert.deepEqual(sent, [{ id: SESSION, text: 'After this.' }])
  assert.equal(statusOf(item.id), 'sent')
  hub.setCondition(SESSION, 'busy')
  hub.setCondition(SESSION, 'resting')
  await settle()
  assert.equal(sent.length, 1, 'never again')
  deferred().cancel(item.id)
})

test('the session view: an open approval or menu needs the person; held until it clears', async () => {
  sent.length = 0
  const id = 'session-ask'
  hub.upsertChat(id, { workFolder: scratch, startedIn: 'tty', heading: 'T', condition: 'your_turn' })
  const item = deferred().add({ sessionId: id, text: 'Later.', when: { kind: 'at', at: Date.now() } })
  await settle()
  assert.equal(statusOf(item.id), 'held')
  assert.equal(deferred().list().find((i) => i.id === item.id)!.why, 'needs_person')
  assert.equal(sent.length, 0)
  hub.setCondition(id, 'resting')
  await settle()
  assert.deepEqual(sent, [{ id, text: 'Later.' }])
  deferred().cancel(item.id)
})

test('a limit stop: held with its reset, an item naming no time goes when the limit is over', async () => {
  sent.length = 0
  const id = 'session-limit'
  fresh(id, 'resting')
  const resetsAt = Date.now() + 3600_000
  hub.upsertChat(id, { heldUp: { cause: 'cap_hit', content: 'limit', refillTime: resetsAt, wakeTime: null } })
  const item = deferred().add({ sessionId: id, text: 'Go.', when: { kind: 'at', at: Date.now() } })
  await settle()
  assert.equal(statusOf(item.id), 'held')
  assert.equal(deferred().list().find((i) => i.id === item.id)!.why, 'limited')
  assert.equal(sent.length, 0)
  hub.upsertChat(id, { heldUp: null })
  await settle()
  assert.deepEqual(sent, [{ id, text: 'Go.' }])
  deferred().cancel(item.id)
})

test('a session that has gone is failed, and the notification names no words of the message', async () => {
  sent.length = 0
  const id = 'session-gone'
  fresh(id, 'busy')
  const item = deferred().add({ sessionId: id, text: 'secret words here', when: { kind: 'idle' } })
  await settle()
  const notes = feed.filter((m) => m.topic === 'notice.raised').length
  hub.forgetSession(id)
  await settle()
  assert.equal(statusOf(item.id), 'failed')
  const added = feed.filter((m) => m.topic === 'notice.raised').slice(notes)
  assert.equal(added.length, 1)
  assert.ok(!JSON.stringify(added[0]).includes('secret words'))
  assert.equal(sent.length, 0)
  deferred().cancel(item.id)
})

test('a limit reset: the account coming out of its limit sends what waited for it', async () => {
  sent.length = 0
  const id = 'session-reset'
  fresh(id, 'resting')
  hub.upsertChat(id, { heldUp: { cause: 'cap_hit', content: 'limit', refillTime: Date.now() + 3600_000, wakeTime: null } })
  const item = deferred().add({ sessionId: id, text: 'After the reset.', when: { kind: 'limit' } })
  await settle()
  assert.equal(statusOf(item.id), 'waiting')
  hub.fanOut({ topic: 'identity.changed', identity: { condition: 'capped' } })
  hub.fanOut({ topic: 'identity.changed', identity: { condition: 'fine' } })
  await settle()
  assert.deepEqual(sent, [{ id, text: 'After the reset.' }])
  deferred().cancel(item.id)
})

test('the send path’s refusals: needs_answer holds until it can try again', async () => {
  sent.length = 0
  const id = 'session-refuse'
  fresh(id, 'resting')
  refuse = { code: 'permit_open', message: 'Answer it first.' }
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
  fresh(id, 'busy')
  const path = attached('shot.png')
  const item = deferred().add({ sessionId: id, text: withAttachments('Look at this.', [path]), when: { kind: 'idle' } })
  const view = deferredView(item)
  assert.equal(view.content, 'Look at this.')
  assert.deepEqual(view.documents, [{ location: path, handle: 'shot.png', mediaType: 'image/png', byteCount: 8 }])
  const heard = feed.filter((m) => m.topic === 'later.changed').at(-1)
  const said = heard.scheduled.find((i: any) => i.ref === item.id)
  assert.equal(said.content, 'Look at this.')
  assert.deepEqual(said.documents.map((f: any) => f.location), [path])
  assert.ok(!JSON.stringify(heard).includes('@"'), 'no mention on the feed')
  deferred().cancel(item.id)
})

test('delivery: what reaches the session is what a normal send with those files types, words or none', async () => {
  sent.length = 0
  const id = 'session-send-files'
  fresh(id, 'resting')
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
  fresh(other, 'resting')
  const alone = deferred().add({ sessionId: other, text: normal('', [one]), when: { kind: 'at', at: Date.now() } })
  assert.equal(deferredView(alone).content, '', 'no words to show')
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
  fresh(id, 'resting')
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
  fresh(id, 'busy')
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
  hub.setCondition(id, 'resting')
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
  fresh(id, 'busy')
  const repeat = deferred().add({ sessionId: id, text: 'Daily.', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  const copy = sendNow(repeat.id)
  assert.notEqual(copy.id, repeat.id)
  assert.equal(statusOf(repeat.id), 'waiting', 'the schedule stays')
  await settle()
  assert.equal(sent.length, 0, 'the session is busy')
  hub.setCondition(id, 'resting')
  await settle()
  assert.deepEqual(sent, [{ id, text: 'Daily.' }])
  deferred().cancel(repeat.id)
  deferred().cancel(copy.id)
})

// ── A new session (docs/PROTOCOL.md, "Deferred messages"): the store's rules are its own tests'; here it's what's connected. ──

let folders2 = 0
/** A folder of its own, with [mcp] as its `.mcp.json` when given. */
function aFolder(mcp?: Record<string, unknown>): string {
  const dir = join(scratch, `project-${++folders2}`)
  mkdirSync(dir, { recursive: true })
  if (mcp) writeFileSync(join(dir, '.mcp.json'), JSON.stringify({ mcpServers: mcp }))
  return dir
}
const newOf = (folder: string, permissionMode: string | null = null, agent: 'claude' | 'codex' = 'claude', title: string | null = null) => ({ folder, agent, permissionMode, title })
const now = () => ({ kind: 'at' as const, at: Date.now() })
const itemOf = (id: string) => deferred().list().find((i) => i.id === id)!
/**
 * Until [cond] holds. A new session reads the folder's `.mcp.json` and Claude Code's files first, which on a busy machine takes longer
 * than [settle]: a start still on its way then lands in the next test's `started`. So each waits for its own items to be done.
 */
async function until(cond: () => boolean, what: string): Promise<void> {
  const end = Date.now() + 10_000
  while (!cond()) {
    if (Date.now() > end) assert.fail(`timed out waiting for ${what}`)
    await new Promise((ok) => setTimeout(ok, 5))
  }
}
const delivered = (...ids: string[]) => until(() => ids.every((id) => itemOf(id).status === 'sent'), `${ids.join(', ')} to be sent`)
/** Until the start of [id] has been tried and answered: no longer waiting for its turn, or waiting again after a failure. */
const answered = (id: string) => until(() => {
  const i = itemOf(id)
  return i.failuresInARow > 0 || (i.status !== 'waiting' && i.status !== 'ready')
}, `${id} to be answered`)

test('a new session: it starts in the folder with the words and a mode, and says which session it started', async () => {
  started.length = 0
  const folder = aFolder()
  const item = deferred().add({ newSession: newOf(folder, 'acceptEdits', 'claude', 'Nightly'), text: 'Do the thing.', when: now() })
  await delivered(item.id)
  assert.deepEqual(started, [{ agent: 'claude', folder, permissionMode: 'acceptEdits', prompt: 'Do the thing.', title: 'Nightly', mcpArgs: [], id: 'new-1' }])
  const after = itemOf(item.id)
  assert.equal(after.status, 'sent')
  assert.equal(after.lastSessionId, 'new-1')
  const view = feed.filter((m) => m.topic === 'later.changed').at(-1).scheduled.find((i: any) => i.ref === item.id)
  assert.deepEqual(view.startChat, { directory: folder, engine: 'claude', askMode: 'acceptEdits', heading: 'Nightly' }, 'clients hear where it goes')
  assert.equal(view.lastChatRef, 'new-1', 'and what it started')
  assert.equal(view.chatRef, null)
  deferred().cancel(item.id)
})

test('a new session with no mode is the agent’s own default as New session offers it, and never Bypass', async () => {
  started.length = 0
  const claudeDir = process.env.CLAUDE_CONFIG_DIR!
  mkdirSync(claudeDir, { recursive: true })
  // The owner's own default says Bypass: a form never opens on that, and nor does this.
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ permissions: { defaultMode: 'bypassPermissions' } }))
  const claudeItem = deferred().add({ newSession: newOf(aFolder()), text: 'Claude’s default.', when: now() })
  const codexItem = deferred().add({ newSession: newOf(aFolder(), null, 'codex'), text: 'Codex’s default.', when: now() })
  await delivered(claudeItem.id, codexItem.id)
  assert.equal(started[0]!.permissionMode, 'default', 'a Bypass default is Ask here')
  assert.equal(started[1]!.permissionMode, 'read-only')
  assert.equal(started[1]!.mcpArgs, undefined, 'Codex has no folder of servers to hold back')
  rmSync(join(claudeDir, 'settings.json'))
  deferred().cancel(claudeItem.id)
  deferred().cancel(codexItem.id)
})

test('files go as an existing session’s do: the same mentions before the words', async () => {
  started.length = 0
  const path = attached('plan.txt')
  const item = deferred().add({ newSession: newOf(aFolder()), text: withAttachments('Read it.', [path]), when: now() })
  await delivered(item.id)
  assert.equal(started[0]!.prompt, `@"${path}"\n\nRead it.`)
  deferred().cancel(item.id)
})

test('a folder that’s gone fails it, and what New session refuses otherwise is tried again', async () => {
  started.length = 0
  refuse = { code: 'workspace_missing', message: 'That project folder doesn’t exist.' }
  const gone = deferred().add({ newSession: newOf(aFolder()), text: 'Gone.', when: now() })
  await answered(gone.id)
  assert.deepEqual([itemOf(gone.id).status, itemOf(gone.id).why], ['failed', 'folder_gone'])
  refuse = { code: 'computer_privacy', message: 'macOS hasn’t let it.' }
  const refused = deferred().add({ newSession: newOf(aFolder()), text: 'Refused.', when: now() })
  await answered(refused.id)
  assert.deepEqual([itemOf(refused.id).status, itemOf(refused.id).failuresInARow], ['waiting', 1])
  refuse = null
  assert.equal(started.length, 0)
  deferred().cancel(gone.id)
  deferred().cancel(refused.id)
})

test('a repeat starts a session of its own each time, and its copy keeps the schedule', async () => {
  started.length = 0
  const folder = aFolder()
  const repeat = deferred().add({ newSession: newOf(folder), text: 'Every day.', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  const one = sendNow(repeat.id)
  await delivered(one.id)
  const two = sendNow(repeat.id)
  await delivered(two.id)
  assert.equal(started.length, 2, 'one each')
  assert.notEqual(started[0]!.id, started[1]!.id)
  assert.equal(itemOf(repeat.id).status, 'waiting', 'the schedule stays')
  assert.equal(itemOf(one.id).newSession?.folder, folder, 'the copy starts one too')
  for (const i of [repeat.id, one.id, two.id]) deferred().cancel(i)
})

test('only approved MCP servers: the unapproved one is named to be left out, with no question, and it says so', async () => {
  started.length = 0
  const claudeDir = process.env.CLAUDE_CONFIG_DIR!
  mkdirSync(claudeDir, { recursive: true })
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ enabledMcpjsonServers: ['okay'], disabledMcpjsonServers: ['nope'] }))
  const folder = aFolder({ okay: { command: 'true' }, waiting: { command: 'true' }, nope: { command: 'true' } })
  const notesBefore = feed.filter((m) => m.topic === 'notice.raised').length
  const one = deferred().add({ newSession: newOf(folder), text: 'private words here', when: now() })
  await delivered(one.id)
  assert.deepEqual(JSON.parse(started[0]!.mcpArgs![1]!).disabledMcpjsonServers.sort(), ['nope', 'waiting'], 'what’s not approved is off; what is, stays')
  assert.equal(started[0]!.mcpArgs!.includes('--strict-mcp-config'), false)
  const said = feed.filter((m) => m.topic === 'notice.raised').slice(notesBefore)
  assert.equal(said.length, 1)
  assert.match(said[0].notice.content, /waiting/, 'it names what was held back')
  assert.doesNotMatch(said[0].notice.content, /nope/, 'one the owner turned down isn’t news')
  assert.ok(!JSON.stringify(said[0]).includes('private words'), 'the notice has none of the words')
  const chatOf = (id: string) => [...hub.readerFor(hub.getChat(id)!).byId.values()].filter((e: any) => e.kind === 'notice').map((e: any) => e.text as string)
  assert.match(chatOf(started[0]!.id).join(' '), /waiting/, 'the session’s own chat says so too')
  deferred().cancel(one.id)
  // A repeat fires over and over: the phone isn't told the same thing each time, the chat is.
  const two = deferred().add({ newSession: newOf(folder), text: 'again', when: now() })
  await delivered(two.id)
  assert.equal(feed.filter((m) => m.topic === 'notice.raised').slice(notesBefore).length, 1, 'same words, same folder: not said again')
  assert.match(chatOf(started[1]!.id).join(' '), /waiting/)
  deferred().cancel(two.id)
  // The words change: said again.
  writeFileSync(join(folder, '.mcp.json'), JSON.stringify({ mcpServers: { other: { command: 'true' } } }))
  const three = deferred().add({ newSession: newOf(folder), text: 'changed', when: now() })
  await delivered(three.id)
  const noted = feed.filter((m) => m.topic === 'notice.raised').slice(notesBefore)
  assert.equal(noted.length, 2, 'different words')
  assert.match(noted[1].notice.content, /other/)
  deferred().cancel(three.id)
  rmSync(join(claudeDir, 'settings.json'))
})

test('nothing to hold back: no flags; a .mcp.json that can’t be read: no MCP servers at all', async () => {
  started.length = 0
  const clear = deferred().add({ newSession: newOf(aFolder()), text: 'Clear.', when: now() })
  await delivered(clear.id)
  assert.deepEqual(started[0]!.mcpArgs, [])
  const folder = aFolder()
  mkdirSync(join(folder, '.mcp.json'))
  const unread = deferred().add({ newSession: newOf(folder), text: 'Unread.', when: now() })
  await delivered(unread.id)
  assert.ok(started[1]!.mcpArgs!.includes('--strict-mcp-config'), 'nothing it can’t see the name of may start')
  deferred().cancel(clear.id)
  deferred().cancel(unread.id)
})

test('the account’s limit holds a new session', async () => {
  started.length = 0
  const account = await import('../src/account.ts')
  const resetsAt = Date.now() + 3600_000
  account.noteObstacle({ kind: 'limit', tone: 'warn', text: 'limit', account: { state: 'limited', reason: null, limit: { window: 'five_hour', resetsAt, usingCredits: false } as any }, provider: null, resetsAt, check: false }, { at: Date.now(), sessionId: null, providerId: 'anthropic' })
  assert.equal(account.getIdentity().condition, 'capped')
  const item = deferred().add({ newSession: newOf(aFolder()), text: 'After it.', when: now() })
  await answered(item.id)
  assert.deepEqual([itemOf(item.id).status, itemOf(item.id).why], ['held', 'limited'])
  assert.equal(started.length, 0, 'nothing started under a limit')
  deferred().cancel(item.id)
  account.noteBackendFine('anthropic', Date.now(), 'claude-x')
})

test('held and failed notices of a new-session item have none of its words', async () => {
  refuse = { code: 'workspace_missing', message: 'gone' }
  const before = feed.filter((m) => m.topic === 'notice.raised').length
  const item = deferred().add({ newSession: newOf(aFolder(), null, 'claude', 'Secret title'), text: 'secret words here', when: now() })
  await answered(item.id)
  refuse = null
  const heard = feed.filter((m) => m.topic === 'notice.raised').slice(before)
  assert.ok(heard.length >= 1)
  for (const n of heard) {
    assert.ok(!JSON.stringify(n).includes('secret words'))
    assert.ok(!JSON.stringify(n).includes('Secret title'))
  }
  assert.equal(heard.at(-1).notice.handle, 'Scheduled session')
  deferred().cancel(item.id)
})


// Batch wire-last: what a client sees of a held, failed or limit-waiting message is in the wire's words, and a model's
// own limit (heldUp.cause llm_capped) with a reset holds a message as the session's limit does.
test('the view says stalled, capped, broke, chat_gone, resting and cap_hit in the wire’s words', async () => {
  sent.length = 0
  const id = 'session-llm-cap'
  fresh(id, 'resting')
  const resetsAt = Date.now() + 3600_000
  hub.upsertChat(id, { heldUp: { cause: 'llm_capped', content: 'Opus limit', refillTime: resetsAt, wakeTime: null } })
  const item = deferred().add({ sessionId: id, text: 'Go.', when: { kind: 'at', at: Date.now() } })
  const after = deferred().add({ sessionId: id, text: 'Then.', when: { kind: 'limit' } })
  await settle()
  const v = deferredView(deferred().list().find((i) => i.id === item.id)!)
  assert.equal(v.progress, 'stalled')
  assert.equal(v.because, 'capped')
  assert.deepEqual(deferredView(deferred().list().find((i) => i.id === after.id)!).schedule, { category: 'cap_hit' })
  assert.equal(sent.length, 0, 'a model’s own limit with a reset holds it')
  deferred().cancel(item.id)
  deferred().cancel(after.id)

  const gone = 'session-gone-view'
  fresh(gone, 'busy')
  const g = deferred().add({ sessionId: gone, text: 'x', when: { kind: 'idle' } })
  await settle()
  assert.deepEqual(deferredView(deferred().list().find((i) => i.id === g.id)!).schedule, { category: 'resting' })
  hub.forgetSession(gone)
  await settle()
  const gv = deferredView(deferred().list().find((i) => i.id === g.id)!)
  assert.equal(gv.progress, 'broke')
  assert.equal(gv.because, 'chat_gone')
  deferred().cancel(g.id)
})
