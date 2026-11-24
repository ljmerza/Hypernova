// Change 1: a step that read nothing does nothing, and toolRunning never reads.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, writeFileSync } from 'node:fs'
import { makeHost, userLine, replyLine, toolUseLine, toolResultLine, T0 } from './host.ts'

function setup(lines: object[]) {
  const s = makeHost()
  const path = s.transcript('c1', lines)
  const r = s.rec('c1', { transcriptPath: path })
  return { s, r, path }
}

test('a title another piece set survives any number of polls while the transcript does not grow, and the reading\'s title applies again once a line is appended', () => {
  const { s, r, path } = setup([{ type: 'custom-title', customTitle: 'Old name' }, userLine('u1', null, 'hello'), replyLine('a1', 'u1', 'm1', 'hi')])
  try {
    s.t.ensureParsed(r)
    assert.equal(r.heading, 'Old name')
    s.host.upsertSession('c1', { heading: 'Renamed' })
    for (let i = 0; i < 5; i++) s.t.pollTranscripts()
    s.t.readQueueNow('c1')
    s.t.finalRead('c1')
    assert.equal(r.heading, 'Renamed')
    // A line appended (not the rename yet): the reading's title rule applies again.
    s.append(path, [userLine('u2', 'a1', 'more', T0 + 1000)])
    s.t.pollTranscripts()
    assert.equal(r.heading, 'Old name')
    // Claude Code writes the rename's line: the record follows it.
    s.append(path, [{ type: 'custom-title', customTitle: 'Renamed' }])
    s.t.pollTranscripts()
    assert.equal(r.heading, 'Renamed')
  } finally {
    s.close()
  }
})

test('a poll over an unchanged transcript calls none of the after-step work for that record', () => {
  const { s, r } = setup([
    userLine('u1', null, 'run it', T0),
    toolUseLine('a1', 'u1', 'm1', 'toolu_1', 'Bash', { command: 'sleep 100', run_in_background: true }, T0 + 10),
    toolResultLine('r1x', 'a1', 'toolu_1', 'Command running in background with ID: bg1', T0 + 20, { stdout: '', stderr: '', backgroundTaskId: 'bg1' }),
  ])
  try {
    s.t.ensureParsed(r)
    s.calls.length = 0
    s.upserts.length = 0
    s.links.length = 0
    s.sent.length = 0
    for (let i = 0; i < 3; i++) s.t.pollTranscripts()
    for (const fn of ['applyAccount', 'refreshTurn', 'mainActive', 'sawToolResult', 'toolResultSeen']) {
      assert.deepEqual(s.of(fn), [], `${fn} not called`)
    }
    assert.deepEqual(s.links, [], 'applyLinks not called')
    assert.deepEqual(s.upserts, [], 'upsertSession not called')
    assert.deepEqual(s.sent, [], 'nothing sent')
  } finally {
    s.close()
  }
})

test('a step that read only part of a line still does the after-step work', () => {
  const { s, r, path } = setup([userLine('u1', null, 'hello'), replyLine('a1', 'u1', 'm1', 'hi')])
  try {
    s.t.ensureParsed(r)
    s.calls.length = 0
    appendFileSync(path, '{"type":"user","uuid":"u2"')
    s.t.pollTranscripts()
    assert.equal(s.of('applyAccount').length, 1)
    assert.equal(s.of('refreshTurn').length, 1)
  } finally {
    s.close()
  }
})

test('a transcript rewritten in place to the empty file is still taken as a change', () => {
  const { s, r, path } = setup([userLine('u1', null, 'hello'), replyLine('a1', 'u1', 'm1', 'hi')])
  try {
    const old = s.t.ensureParsed(r)
    s.calls.length = 0
    writeFileSync(path, '')
    s.t.pollTranscripts()
    assert.notEqual(r.parse, old)
    assert.deepEqual(r.parse!.events, [])
    assert.equal(s.of('refreshTurn').length, 1)
  } finally {
    s.close()
  }
})

test('toolRunning on a held record with no reading returns false and reads nothing; with a running tool call, true', () => {
  const { s, r } = setup([userLine('u1', null, 'go'), toolUseLine('a1', 'u1', 'm1', 'toolu_1', 'Bash', { command: 'make' })])
  try {
    assert.equal(s.t.toolRunning('c1'), false)
    assert.equal(r.parse, null, 'no reading made')
    assert.deepEqual(s.calls, [], 'nothing called on the host')
    assert.deepEqual(s.sent, [], 'nothing sent')
    assert.deepEqual(s.upserts, [])
    s.t.ensureParsed(r)
    assert.equal(s.t.toolRunning('c1'), true)
  } finally {
    s.close()
  }
})
