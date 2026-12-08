// The guard every read of an isolated session's own files goes through (docs/PROTOCOL.md, "Isolated sessions",
// "What the server reads"). The session can write anything in its folder, so a link, a fifo, a huge file or a
// folder swapped for a link must never make the server read something else, hang or run out of memory.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { closeSync, mkdirSync, mkdtempSync, symlinkSync, truncateSync, writeFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { openRecordFile, readSmall, listRealDir, splitCapped, TRANSCRIPT_MAX, LINE_MAX } from '../../src/iso/guard.ts'

const ID = '0f1e2d3c-4b5a-4968-8778-695a4b3c2d1e'
function root(): string {
  const r = mkdtempSync(join(tmpdir(), 'iso-guard-'))
  mkdirSync(join(r, 'projects', '-p'), { recursive: true })
  return r
}

test('a plain transcript opens, with its size', () => {
  const r = root()
  writeFileSync(join(r, 'projects', '-p', `${ID}.jsonl`), '{"a":1}\n')
  const f = openRecordFile(r, ['projects', '-p'], `${ID}.jsonl`)
  assert.ok(f && 'fd' in f, 'opened')
  assert.equal(f.size, 8)
  closeSync(f.fd)
  rmSync(r, { recursive: true })
})

test('a transcript that is a link is refused, wherever it points', () => {
  const r = root()
  const secret = join(r, 'secret.txt')
  writeFileSync(secret, 'key')
  symlinkSync(secret, join(r, 'projects', '-p', `${ID}.jsonl`))
  assert.deepEqual(openRecordFile(r, ['projects', '-p'], `${ID}.jsonl`), { refused: 'not_regular' })
  rmSync(r, { recursive: true })
})

test('a folder on the way that is a link is refused', () => {
  const r = mkdtempSync(join(tmpdir(), 'iso-guard-'))
  const elsewhere = mkdtempSync(join(tmpdir(), 'iso-guard-other-'))
  mkdirSync(join(elsewhere, '-p'))
  writeFileSync(join(elsewhere, '-p', `${ID}.jsonl`), '{}\n')
  symlinkSync(elsewhere, join(r, 'projects'))
  assert.deepEqual(openRecordFile(r, ['projects', '-p'], `${ID}.jsonl`), { refused: 'folder_link' })
  rmSync(join(r, 'projects'))
  mkdirSync(join(r, 'projects'))
  symlinkSync(join(elsewhere, '-p'), join(r, 'projects', '-p'))
  assert.deepEqual(openRecordFile(r, ['projects', '-p'], `${ID}.jsonl`), { refused: 'folder_link' })
  rmSync(r, { recursive: true })
  rmSync(elsewhere, { recursive: true })
})

test('a fifo is refused at once, without waiting for a writer', () => {
  const r = root()
  execFileSync('mkfifo', [join(r, 'projects', '-p', `${ID}.jsonl`)])
  const t0 = Date.now()
  assert.deepEqual(openRecordFile(r, ['projects', '-p'], `${ID}.jsonl`), { refused: 'not_regular' })
  assert.ok(Date.now() - t0 < 1000, 'no wait')
  rmSync(r, { recursive: true })
})

test('a transcript past the cap is refused', () => {
  const r = root()
  const p = join(r, 'projects', '-p', `${ID}.jsonl`)
  writeFileSync(p, '')
  truncateSync(p, TRANSCRIPT_MAX + 1)
  assert.deepEqual(openRecordFile(r, ['projects', '-p'], `${ID}.jsonl`), { refused: 'too_big' })
  rmSync(r, { recursive: true })
})

test('names and folders that could leave the root are refused before anything is opened', () => {
  const r = root()
  assert.deepEqual(openRecordFile(r, ['projects', '..'], `${ID}.jsonl`), { refused: 'bad_name' })
  assert.deepEqual(openRecordFile(r, ['projects', '-p'], '../x.jsonl'), { refused: 'bad_name' })
  assert.deepEqual(openRecordFile(r, ['projects', 'a/b'], `${ID}.jsonl`), { refused: 'bad_name' })
  assert.deepEqual(openRecordFile(r, ['projects', '-p'], 'notes.jsonl', /^[0-9a-f-]{36}\.jsonl$/), { refused: 'bad_name' })
  rmSync(r, { recursive: true })
})

test('small reads: a link, a fifo or a file past the cap is null', () => {
  const r = root()
  writeFileSync(join(r, 'ok.json'), '{"pid":7}')
  assert.equal(readSmall(join(r, 'ok.json'), 1024)?.toString(), '{"pid":7}')
  symlinkSync(join(r, 'ok.json'), join(r, 'link.json'))
  assert.equal(readSmall(join(r, 'link.json'), 1024), null)
  execFileSync('mkfifo', [join(r, 'fifo.json')])
  assert.equal(readSmall(join(r, 'fifo.json'), 1024), null)
  assert.equal(readSmall(join(r, 'ok.json'), 3), null)
  rmSync(r, { recursive: true })
})

test('listing a folder never crosses a link', () => {
  const r = root()
  writeFileSync(join(r, 'projects', '-p', 'a.json'), '')
  assert.deepEqual(listRealDir(r, ['projects', '-p']), ['a.json'])
  const elsewhere = mkdtempSync(join(tmpdir(), 'iso-guard-other-'))
  symlinkSync(elsewhere, join(r, 'projects', 'linked'))
  assert.equal(listRealDir(r, ['projects', 'linked']), null)
  rmSync(r, { recursive: true })
  rmSync(elsewhere, { recursive: true })
})

test('lines past the line cap are cut out and counted, the rest kept', () => {
  const long = Buffer.alloc(LINE_MAX + 1, 0x61)
  const data = Buffer.concat([Buffer.from('{"a":1}\n'), long, Buffer.from('\n{"b":2}\npartial')])
  const r = splitCapped(data)
  assert.deepEqual(r.lines.map((l) => l.toString()), ['{"a":1}', '{"b":2}'])
  assert.equal(r.dropped, 1)
  assert.equal(r.rest.toString(), 'partial')
})
