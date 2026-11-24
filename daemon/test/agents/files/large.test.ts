// Large files: pieces of 8 MB, at most 512 MB per request, bytes kept whole across pieces.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openAgentView } from '../../../src/agents/files/view.ts'
import { A1, L, jsonl, makeHost, put, session, tmp } from './helpers.ts'

const NAME = `agent-${A1}.jsonl`
const PIECE = 8 * 1024 * 1024

test('a line, and a multi-byte character, split across the 8 MB piece boundary read whole', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const file = path.join(sub, NAME)
    const task = jsonl(L.task('u1', 'go'))
    const head = '{"type":"user","uuid":"big","message":{"role":"user","content":"'
    const tail = '"}}\n'
    const euros = '€'.repeat(2000) // 3 bytes each
    // The euros start 3001 bytes before the boundary: the boundary falls 1 byte into a '€'.
    const start = PIECE - 3001
    const padOpen = '{"type":"pad","x":"'
    const padClose = '"}\n'
    const pad = padOpen + 'a'.repeat(start - Buffer.byteLength(task) - Buffer.byteLength(head) - padOpen.length - padClose.length) + padClose
    const big = head + euros + tail
    const content = task + pad + big + jsonl(L.text('u3', 'm', 'after'))
    const buf = Buffer.from(content)
    assert.equal(buf.indexOf(Buffer.from('€')), start)
    assert.equal((PIECE - start) % 3, 1) // mid-character
    fs.writeFileSync(file, buf)

    const a = openAgentView(host).agentEvents('S1', A1)!
    assert.deepEqual(a.posts.map((e) => e.id), ['u1', 'big', 't:m'])
    assert.equal(a.posts[1]!.text, euros)
    assert.equal(host.lines, 4)
  } finally { t.done() }
})

test('small pieces: every split point of lines and characters reads the same', () => {
  const t = tmp()
  try {
    const content = jsonl(L.task('u1', 'héllo wörld €𝄞'), L.text('u2', 'm', 'ünïcødé 𝄞𝄞'), L.toolUse('u3', 'm', 'tu'))
    for (const piece of [1, 2, 3, 5, 7, 64]) {
      const host = makeHost()
      const { sub } = session(path.join(t.dir), host, `S${piece}`)
      put(path.join(sub, NAME), content)
      const a = openAgentView(host, { pieceBytes: piece }).agentEvents(`S${piece}`, A1)!
      assert.deepEqual(a.posts.map((e) => e.id), ['u1', 't:m', 'tu'], `piece ${piece}`)
      assert.equal(a.posts[0]!.text, 'héllo wörld €𝄞')
      assert.equal(a.posts[1]!.text, 'ünïcødé 𝄞𝄞')
    }
  } finally { t.done() }
})

test('one request reads at most its byte budget; the rest waits for the next', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const lines = Array.from({ length: 10 }, (_, i) => jsonl(L.toolUse(`u${i}`, `m${i}`, `tu-${i}`)))
    const size = Buffer.byteLength(lines[0]!)
    assert.ok(lines.every((l) => Buffer.byteLength(l) === size))
    put(path.join(sub, NAME), lines.join(''))
    // A budget of 3.5 lines, read in pieces of 7 bytes.
    const view = openAgentView(host, { pieceBytes: 7, requestBytes: Math.floor(size * 3.5) })
    const a = view.agentEvents('S1', A1)!
    assert.equal(a.posts.length, 3)
    const b = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.deepEqual(b.posts.map((e) => e.id), ['tu-3', 'tu-4', 'tu-5', 'tu-6'])
    const c = view.agentEvents('S1', A1, 200, b.pageMark)!
    assert.deepEqual(c.posts.map((e) => e.id), ['tu-7', 'tu-8', 'tu-9'])
    const d = view.agentEvents('S1', A1, 200, c.pageMark)!
    assert.deepEqual(d.posts, [])
    assert.equal(host.lines, 10)
    assert.equal(host.readers, 1)
  } finally { t.done() }
})

test('a file shorter than what was read, counting a carried unfinished line, starts over', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const file = path.join(sub, NAME)
    put(file, jsonl(L.task('u1', 'go')) + '{"type":"user","uuid":"half"')
    const view = openAgentView(host)
    const a = view.agentEvents('S1', A1)!
    fs.writeFileSync(file, jsonl(L.task('u1', 'go'))) // shorter than what was read
    const b = view.agentEvents('S1', A1, 200, a.pageMark)!
    assert.equal(b.whole, true)
    assert.notEqual(b.pageMark.split('.')[0], a.pageMark.split('.')[0])
    assert.deepEqual(b.posts.map((e) => e.id), ['u1'])
  } finally { t.done() }
})
