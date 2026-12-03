// P2. The transcript of a hidden session is deleted exactly: that one file, only for a session id that is
// a UUID, never through a symbolic link, and its folder taken away only when the hidden session made it.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { existsSync, lstatSync, mkdirSync, readdirSync, readFileSync, symlinkSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { throwawayWorld } from './world.ts'

const world = throwawayWorld('hn-hidden-transcript-')

const { dropConcealedLog: deleteHiddenTranscript, concealedDir: hiddenDir, concealedCwd: isHiddenCwd, transcriptFolders: transcriptDirs } = await import('../../src/term/hidden.ts')

after(() => world.remove())

const configDir = join(world.scratch, 'cc config')
const projects = join(configDir, 'projects')
mkdirSync(projects, { recursive: true })

/** Claude Code's folder name for a cwd: every character but an ASCII letter or digit turned into `-`. */
const encode = (cwd: string): string => cwd.replace(/[^A-Za-z0-9]/g, '-')

let made = 0
/** A fresh hidden cwd (its name has a space and a dot) and the folder its transcripts go in, not yet made. */
function hiddenPlace(): { cwd: string; dir: string } {
  made++
  const cwd = hiddenDir(join(world.scratch, `hidden work ${made}.d`))
  assert.equal(isHiddenCwd(cwd), true, `${cwd} is a hidden folder`)
  return { cwd, dir: join(projects, encode(cwd)) }
}
/** Writes [file] (and its folder) with [text]. */
function put(file: string, text: string): string {
  mkdirSync(join(file, '..'), { recursive: true })
  writeFileSync(file, text)
  return file
}
const line = (id: string): string => `${JSON.stringify({ type: 'user', sessionId: id, message: { role: 'user', content: '/usage' } })}\n`

test('the folders a transcript can be in are the cwd turned into a name, and its real path\'s when it differs', () => {
  const { cwd, dir } = hiddenPlace()
  assert.deepEqual(transcriptDirs(configDir, cwd), [dir])
  const link = join(world.scratch, `link to work ${made}`)
  symlinkSync(cwd, link)
  assert.deepEqual([...transcriptDirs(configDir, link)].sort(), [join(projects, encode(link)), dir].sort())
})

test('only the hidden session\'s transcript is deleted, not a file beside it nor a same-named file in projects', () => {
  const { cwd, dir } = hiddenPlace()
  const id = randomUUID()
  const transcript = put(join(dir, `${id}.jsonl`), line(id))
  const beside = put(join(dir, `${randomUUID()}.jsonl`), line('someone else'))
  const sameName = put(join(projects, `${id}.jsonl`), 'not a transcript of this folder\n')

  assert.equal(deleteHiddenTranscript(configDir, cwd, id, { [dir]: true }), true)
  assert.equal(existsSync(transcript), false, 'the transcript is gone')
  assert.equal(readFileSync(beside, 'utf8'), line('someone else'), 'the other file in its folder stays')
  assert.equal(readFileSync(sameName, 'utf8'), 'not a transcript of this folder\n', 'the same-named file directly in projects stays')
})

test('a session id that is not a UUID deletes nothing, even one reaching up out of the folder', () => {
  const { cwd, dir } = hiddenPlace()
  const id = randomUUID()
  const outside = put(join(projects, `${id}.jsonl`), 'up one folder\n')
  const own = put(join(dir, `${id}.jsonl`), line(id))
  const named = put(join(dir, 'notes.jsonl'), 'a file named like a session\n')

  for (const bad of [`../${id}`, 'notes', `${id}/../${id}`, `${id}x`, '']) {
    assert.equal(deleteHiddenTranscript(configDir, cwd, bad, {}), false, `session id ${JSON.stringify(bad)} deletes nothing`)
  }
  assert.equal(readFileSync(outside, 'utf8'), 'up one folder\n')
  assert.equal(readFileSync(own, 'utf8'), line(id))
  assert.equal(readFileSync(named, 'utf8'), 'a file named like a session\n')
  assert.deepEqual(readdirSync(dir).sort(), [`${id}.jsonl`, 'notes.jsonl'].sort())
})

test('a transcript that is not there deletes nothing and answers false', () => {
  const { cwd, dir } = hiddenPlace()
  const other = put(join(dir, `${randomUUID()}.jsonl`), 'another session\n')
  assert.equal(deleteHiddenTranscript(configDir, cwd, randomUUID(), { [dir]: true }), false)
  assert.equal(deleteHiddenTranscript(configDir, hiddenPlace().cwd, randomUUID(), {}), false, 'nor when its folder isn\'t there at all')
  assert.equal(readFileSync(other, 'utf8'), 'another session\n')
})

test('a folder that was there before the hidden session stays, even when it is empty after', () => {
  const { cwd, dir } = hiddenPlace()
  const id = randomUUID()
  put(join(dir, `${id}.jsonl`), line(id))
  assert.equal(deleteHiddenTranscript(configDir, cwd, id, { [dir]: true }), true)
  assert.equal(existsSync(join(dir, `${id}.jsonl`)), false)
  assert.ok(existsSync(dir), 'the folder stays')
  assert.deepEqual(readdirSync(dir), [])
})

test('a folder the hidden session made stays while it still holds another file', () => {
  const { cwd, dir } = hiddenPlace()
  const id = randomUUID()
  put(join(dir, `${id}.jsonl`), line(id))
  const other = put(join(dir, `${randomUUID()}.jsonl`), 'came in meanwhile\n')
  assert.equal(deleteHiddenTranscript(configDir, cwd, id, { [dir]: false }), true)
  assert.equal(existsSync(join(dir, `${id}.jsonl`)), false)
  assert.equal(readFileSync(other, 'utf8'), 'came in meanwhile\n', 'the folder and the other file stay')
})

test('a folder the hidden session made is taken away when it is empty after', () => {
  const { cwd, dir } = hiddenPlace()
  const id = randomUUID()
  put(join(dir, `${id}.jsonl`), line(id))
  assert.equal(deleteHiddenTranscript(configDir, cwd, id, {}), true, 'a folder missing from dirExisted was not there before')
  assert.equal(existsSync(dir), false, 'the folder is gone')
  assert.ok(existsSync(projects), 'projects itself stays')
})

test('a transcript under the cwd\'s real path is found when the cwd is given through a link', () => {
  const { cwd, dir } = hiddenPlace()
  const link = join(world.scratch, `another link ${made}`)
  symlinkSync(cwd, link)
  const id = randomUUID()
  put(join(dir, `${id}.jsonl`), line(id))
  assert.equal(deleteHiddenTranscript(configDir, link, id, { [dir]: true }), true)
  assert.equal(existsSync(join(dir, `${id}.jsonl`)), false)
})

test('a symbolic link in the transcript\'s place is neither followed nor deleted', () => {
  const { cwd, dir } = hiddenPlace()
  const id = randomUUID()
  const target = put(join(world.scratch, 'precious', `${id}.jsonl`), 'someone\'s own file\n')
  mkdirSync(dir, { recursive: true })
  const link = join(dir, `${id}.jsonl`)
  symlinkSync(target, link)

  assert.equal(deleteHiddenTranscript(configDir, cwd, id, {}), false)
  assert.ok(lstatSync(link).isSymbolicLink(), 'the link stays where it was')
  assert.equal(readFileSync(target, 'utf8'), 'someone\'s own file\n', 'what it points at is untouched')
})
