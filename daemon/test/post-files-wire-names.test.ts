// A prompt sent with a file reaches the phone with the file in the wire's names (the Attachment rows: location,
// handle, mediaType, byteCount), the way the app's Wire.attachment reads it: in the chat's posts and in a terminal
// session's upcoming prompts. The transcript reader keeps its own names for a prompt's files (path, name, mime, size:
// normalize.ts); posts.ts renames `files` to `documents` and hub.ts's queueView `files` to `documents`, but both pass
// each file as it is, so the phone reads no `location` and drops every file: the words show, the attachment doesn't.
// Driven through the hub as a terminal session's transcript is read: Claude Code's own transcript lines, read by the
// hub, then the posts route's postsOut and the session as the hub shows it.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync, mkdtempSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'

const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-post-files-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
Object.assign(process.env, { HYPERNOVA_SUPPORT: join(scratch, 'support'), HYPERNOVA_LOGS: join(scratch, 'logs'), CLAUDE_CONFIG_DIR: join(scratch, 'claude'), HOME: join(scratch, 'home') })

const { ATTACH_DIR } = await import('../src/attachments.ts')
const { postsOut, messageOut } = await import('../src/posts.ts')
const hub = await import('../src/hub.ts')

after(() => rmSync(scratch, { recursive: true, force: true }))

const ID = '6e61266a-4a4c-4d66-bbba-b42456a9f5f8'
const CWD = join(scratch, 'home', 'Projects', 'app')
mkdirSync(CWD, { recursive: true })

// The files as the attachments piece saved them, and the prompts as Claude Code wrote them (the @"path" mention the
// daemon puts before the words: attachments.ts withAttachments).
mkdirSync(join(ATTACH_DIR, 'u1'), { recursive: true })
const shot = join(ATTACH_DIR, 'u1', 'shot.png')
writeFileSync(shot, 'a picture')
const notes = join(ATTACH_DIR, 'u1', 'notes.txt')
writeFileSync(notes, 'some notes')
const wire = (file: string, handle: string, mediaType: string, byteCount: number) => ({ location: file, handle, mediaType, byteCount })

const path = hub.transcriptPathFor(CWD, ID)
mkdirSync(dirname(path), { recursive: true })
const line = (o: object) => JSON.stringify(o) + '\n'
writeFileSync(path, line({
  type: 'user', uuid: '73a37986-65b7-4ad7-9780-5f977d94ea77', parentUuid: null, isSidechain: false,
  timestamp: new Date().toISOString(), sessionId: ID, promptSource: 'typed',
  message: { role: 'user', content: `@"${shot}"\n\n[Hypernova test] look at this` },
}))
hub.upsertSession(ID, { workFolder: CWD, transcriptPath: path, startedIn: 'tty', heading: 'Look at this', condition: 'busy', recentTime: Date.now() })
const rec = hub.getSession(ID)!

test('the posts route sends a prompt’s file as location, handle, mediaType and byteCount', () => {
  const posts = postsOut(hub.ensureParsed(rec).events) as Record<string, any>[]
  const prompt = posts.find((p) => p.category === 'user')
  assert.ok(prompt, 'the prompt is a post')
  assert.equal(prompt.content, '[Hypernova test] look at this')
  assert.deepEqual(prompt.documents, [wire(shot, 'shot.png', 'image/png', 9)])
})

test('post.added on the live feed carries the same file in the wire’s names', () => {
  const ev = hub.ensureParsed(rec).events.find((e) => e.kind === 'user')
  const msg = messageOut({ topic: 'post.added', chatRef: ID, post: ev }) as { post: Record<string, any> }
  const text = JSON.stringify(msg.post.documents)
  for (const old of ['"path"', '"name"', '"mime"', '"size"']) assert.ok(!text.includes(old), old)
  assert.equal(msg.post.documents?.[0]?.location, shot)
})

test('a prompt typed with a file while Claude works waits in upcoming with its file in the wire’s names', () => {
  hub.ensureParsed(rec)
  appendFileSync(path, line({ type: 'queue-operation', operation: 'enqueue', timestamp: new Date().toISOString(), sessionId: ID, content: `@"${notes}"\n\n[Hypernova test] and read these` }))
  hub.pollTranscripts()
  const s = hub.listSessions().find((x) => (x as unknown as { ref: string }).ref === ID) as unknown as { upcoming: Record<string, any>[] }
  assert.equal(s.upcoming.length, 1, 'the typed prompt waits')
  assert.equal(s.upcoming[0]!.content, '[Hypernova test] and read these')
  assert.deepEqual(s.upcoming[0]!.documents, [wire(notes, 'notes.txt', 'text/plain', 10)])
})
