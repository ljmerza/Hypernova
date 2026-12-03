import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openSessionUsage } from '../../../src/usage/session/session.ts'
import { MAX_PENDING, MAX_READ, TranscriptFile } from '../../../src/usage/session/transcript.ts'
import { append, replyLine, fakeHost, layout, prompt, tempDir } from './helpers.ts'

const M = 'claude-opus-5-5'
const MB = 1024 * 1024
/** Bounded memory between calls: about a megabyte and a half at most. */
const HELD_LIMIT = 1.5 * MB

/** An assistant line padded to about `bytes`, its usage near the end as Claude Code writes it. */
function bigAssistant(id: string, bytes: number, usage: Record<string, unknown>, extra: Record<string, unknown> = {}): string {
  const pad = 'x'.repeat(Math.max(0, bytes - 400))
  return JSON.stringify({
    parentUuid: 'p', isSidechain: false, type: 'assistant', ...extra,
    message: { id, type: 'message', role: 'assistant', model: M, content: [{ type: 'tool_use', name: 'Write', input: { file_path: '/a', content: pad, usage: { input_tokens: 999999 } } }], usage },
    uuid: 'u', timestamp: '2026-10-16T08:00:01.000Z', sessionId: 'S', cwd: '/work/repo', version: '2.1.301',
  }) + '\n'
}

test('reading only what was added: an appended line is counted once', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, prompt() + replyLine('m1', M, { input_tokens: 10 }))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 10)
  append(l.transcript, replyLine('m2', M, { input_tokens: 5 }))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 15)
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 15)
  append(l.transcript, replyLine('m3', M, { input_tokens: 1 }))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 16)
})

test('reading only what was added: bytes before the offset are never read again', (t) => {
  const dir = tempDir(t)
  const p = path.join(dir, 'a.jsonl')
  fs.writeFileSync(p, prompt('z'.repeat(2000)) + replyLine('m1', M, { input_tokens: 10 }))
  const f = new TranscriptFile(p, true)
  f.update()
  assert.equal(f.tokens.input, 10)
  // Overwrite the old bytes in place with a same-length line that would count differently
  // (beyond the head bytes checked for replacement), then append: only the new line counts.
  const old = fs.readFileSync(p, 'utf8')
  const altered = old.replace('"input_tokens":10', '"input_tokens":90')
  assert.notEqual(altered, old)
  fs.writeFileSync(p, altered + replyLine('m2', M, { input_tokens: 1 }))
  f.update()
  assert.equal(f.tokens.input, 11)
})

test('a replaced file (another inode) starts over', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, replyLine('m1', M, { input_tokens: 10 }) + replyLine('m2', M, { input_tokens: 20 }))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 30)
  // A longer file renamed over it.
  const tmp = l.transcript + '.new'
  fs.writeFileSync(tmp, replyLine('m1', M, { input_tokens: 1 }) + replyLine('m9', M, { input_tokens: 2 }) + replyLine('m8', M, { input_tokens: 4 }))
  fs.renameSync(tmp, l.transcript)
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 7)
})

test('a file that got shorter starts over', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, replyLine('m1', M, { input_tokens: 10 }) + replyLine('m2', M, { input_tokens: 20 }))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 30)
  fs.truncateSync(l.transcript, 0)
  fs.appendFileSync(l.transcript, replyLine('m1', M, { input_tokens: 3 }))
  const r = u.sessionUsage(l.rec)
  assert.equal(r.units.promptUnits, 3, 'the old message ids are forgotten too')
  assert.equal(r.windowTokens?.consumed, 3)
})

test('a file rewritten in place with the same inode and a different start starts over', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, replyLine('m1', M, { input_tokens: 10 }))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 10)
  const fd = fs.openSync(l.transcript, 'r+')
  const other = replyLine('zz', M, { input_tokens: 2 }) + replyLine('zy', M, { input_tokens: 4 })
  fs.writeSync(fd, other, 0)
  fs.closeSync(fd)
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 6)
})

test('a half-written last line is kept, and counted once when finished', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const line = replyLine('m1', M, { input_tokens: 10, output_tokens: 3 })
  append(l.transcript, replyLine('m0', M, { input_tokens: 1 }) + line.slice(0, 40))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 1)
  append(l.transcript, line.slice(40, 90))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 1)
  append(l.transcript, line.slice(90, line.length - 1))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 1, 'not yet: no newline')
  append(l.transcript, '\n')
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 11)
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 11)
})

test('a half-written line split inside a multi-byte character', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const line = JSON.stringify({ type: 'assistant', message: { id: 'é€😀', model: M, content: 'é€😀', usage: { input_tokens: 4 } } }) + '\n'
  const bytes = Buffer.from(line)
  const cut = bytes.indexOf(Buffer.from('€')) + 1
  fs.writeFileSync(l.transcript, bytes.subarray(0, cut))
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 0)
  fs.appendFileSync(l.transcript, bytes.subarray(cut))
  fs.appendFileSync(l.transcript, line)
  assert.equal(u.sessionUsage(l.rec).units.promptUnits, 4, 'the id decoded whole: the repeat adds nothing')
})

test('lines that are not JSON, or not of a kind that counts, count nothing', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  append(l.transcript, [
    'not json',
    '[1,2,3]',
    '"assistant"',
    '{"type":"assistant","message":{"id":"x","model":"claude-opus-5-5","usage":{"input_tokens":5}}',
    JSON.stringify({ type: 'user', message: { id: 'u', model: M, usage: { input_tokens: 100 } } }),
    JSON.stringify({ type: 'assistant', message: { id: 'v', model: M, usage: [1] } }),
    JSON.stringify({ type: 'assistant', message: { id: 'w', model: M } }),
    JSON.stringify({ type: 'assistant', usage: { input_tokens: 100 } }),
    '',
    '\r',
    JSON.stringify({ type: 'assistant', message: { id: 'ok', model: M, usage: { input_tokens: 1 } } }) + '\r',
  ].join('\n') + '\n')
  const r = u.sessionUsage(l.rec)
  assert.deepEqual(r.units, { promptUnits: 1, replyUnits: 0, reusedUnits: 0, storedUnits: 0 })
})

test('an assistant line of 3 MB counts', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const big = bigAssistant('m_big', 3 * MB, { input_tokens: 7, output_tokens: 11, cache_read_input_tokens: 1000 })
  assert.ok(big.length > 3 * MB)
  append(l.transcript, big)
  const r = u.sessionUsage(l.rec)
  assert.deepEqual(r.units, { promptUnits: 7, replyUnits: 11, reusedUnits: 1000, storedUnits: 0 })
  assert.equal(r.windowTokens?.consumed, 1007)
  assert.equal(r.llm, M)
})

test('a 3 MB line written in pieces counts once, with bounded memory between calls', (t) => {
  const dir = tempDir(t)
  const p = path.join(dir, 'a.jsonl')
  const big = Buffer.from(bigAssistant('m_big', 3 * MB, { input_tokens: 7, output_tokens: 11 }))
  const f = new TranscriptFile(p, true)
  fs.writeFileSync(p, '')
  const piece = 700 * 1024
  for (let i = 0; i < big.length; i += piece) {
    fs.appendFileSync(p, big.subarray(i, Math.min(big.length, i + piece)))
    assert.equal(f.update(), true)
    assert.ok(f.heldBytes() <= HELD_LIMIT, `held ${f.heldBytes()}`)
    if (i + piece < big.length) assert.equal(f.tokens.input, 0)
  }
  assert.equal(f.tokens.input, 7)
  assert.equal(f.tokens.output, 11)
  // The same message again, as another content block with more output: only the growth.
  fs.appendFileSync(p, bigAssistant('m_big', 2 * MB, { input_tokens: 7, output_tokens: 20 }))
  f.update()
  assert.equal(f.tokens.input, 7)
  assert.equal(f.tokens.output, 20)
  assert.equal(f.heldBytes(), 0)
})

test('8 MB per call: a long transcript seen for the first time catches up over a few calls', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const line = replyLine('', M, { input_tokens: 1 }).replace('"id":""', '"id":"ID"')
  const pad = 'y'.repeat(100_000 - line.length)
  const lines: string[] = []
  for (let i = 0; i < 200; i++) {
    lines.push(JSON.stringify({ type: 'assistant', isSidechain: false, message: { id: 'msg_' + i, model: M, content: pad, usage: { input_tokens: 1 } } }) + '\n')
  }
  const text = lines.join('')
  const size = Buffer.byteLength(text)
  assert.ok(size > 2 * MAX_READ && size < 3 * MAX_READ)
  fs.writeFileSync(l.transcript, text)
  const seen: number[] = []
  for (let i = 0; i < 4; i++) seen.push(u.sessionUsage(l.rec).units.promptUnits)
  assert.ok(seen[0]! > 0 && seen[0]! < 200, `first call ${seen[0]}`)
  assert.ok(seen[1]! > seen[0]! && seen[1]! < 200, `second call ${seen[1]}`)
  assert.equal(seen[2], 200)
  assert.equal(seen[3], 200)
  // About 8 MB worth per call.
  const perLine = size / 200
  assert.equal(seen[0], Math.floor(MAX_READ / perLine))
})

test('a 20 MB assistant line counts, across several calls, holding little memory', (t) => {
  const dir = tempDir(t)
  const p = path.join(dir, 'a.jsonl')
  fs.writeFileSync(p, replyLine('m0', M, { input_tokens: 1 }) +
    bigAssistant('m_huge', 20 * MB, { input_tokens: 3, output_tokens: 5, cache_creation_input_tokens: 2 }) +
    replyLine('m2', M, { input_tokens: 100 }))
  const f = new TranscriptFile(p, true)
  let calls = 0
  for (;;) {
    f.update()
    calls++
    assert.ok(f.heldBytes() <= HELD_LIMIT, `held ${f.heldBytes()}`)
    if (f.tokens.input === 104) break
    assert.ok(calls < 10)
  }
  assert.equal(calls, 3)
  assert.equal(f.tokens.output, 5)
  assert.equal(f.tokens.cacheWrite, 2)
  assert.equal(f.used, 100)
  assert.equal(f.model, M)
})

test('a huge fork line counts nothing; a huge sidechain line does not set the context; a huge compaction empties it', (t) => {
  const dir = tempDir(t)
  const p = path.join(dir, 'a.jsonl')
  fs.writeFileSync(p, bigAssistant('m1', 2 * MB, { input_tokens: 3 }, { forkedFrom: { sessionId: 'x', messageUuid: 'y' } }))
  const f = new TranscriptFile(p, true)
  f.update()
  assert.equal(f.tokens.input, 0)
  assert.equal(f.used, 3)
  fs.appendFileSync(p, bigAssistant('m2', 2 * MB, { input_tokens: 50 }, { isSidechain: true }))
  f.update()
  assert.equal(f.tokens.input, 50)
  assert.equal(f.used, 3)
  fs.appendFileSync(p, JSON.stringify({ isSidechain: false, type: 'system', subtype: 'compact_boundary', content: 'z'.repeat(2 * MB) }) + '\n')
  f.update()
  assert.equal(f.used, null)
})

test('MAX_PENDING stays under the memory bound', () => {
  assert.ok(MAX_PENDING <= HELD_LIMIT)
  assert.equal(MAX_READ, 8 * MB)
})
