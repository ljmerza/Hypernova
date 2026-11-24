import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, start, end, T0, shellOf, tempDir, writeOutput } from './host.ts'

const tmp = tempDir()
after(tmp.cleanup)

function one(status: string, summary: string | null) {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.notified('S', end('b1', status, summary), T0 + 500)
  return { t, s: shellOf(t, 'S', 'b1') }
}

test('completed with exit code 0', () => {
  const { s } = one('completed', 'Background command "x" completed (exit code 0)')
  assert.equal(s.progress, 'finished')
  assert.equal(s.exitStatus, 0)
  assert.equal(s.closeTime, T0 + 500)
})

test('failed with exit code 3', () => {
  const { s } = one('failed', 'Background command "x" failed with exit code 3')
  assert.equal(s.progress, 'broke')
  assert.equal(s.exitStatus, 3)
})

test('killed and stopped are stopped, no exit code', () => {
  for (const w of ['killed', 'stopped', 'cancelled', 'canceled', 'skipped']) {
    const { s } = one(w, 'Background command "x" was stopped')
    assert.equal(s.progress, 'halted', w)
    assert.equal(s.exitStatus, null)
  }
})

test('other words of the table', () => {
  assert.equal(one('done', null).s.progress, 'finished')
  assert.equal(one('success', null).s.progress, 'finished')
  assert.equal(one('error', null).s.progress, 'broke')
})

test('a word not understood, or still going, counts as stopped', () => {
  for (const w of ['weird', 'running', 'pending', 'queued', 'paused', '']) {
    const { s } = one(w, null)
    assert.equal(s.progress, 'halted', w)
    assert.notEqual(s.closeTime, null)
  }
})

test('exit code -1, or no digits, gives no code', () => {
  assert.equal(one('failed', 'failed with exit code -1').s.exitStatus, null)
  assert.equal(one('failed', 'failed with exit code unknown').s.exitStatus, null)
  assert.equal(one('failed', null).s.exitStatus, null)
  assert.equal(one('failed', 'exit code 137').s.exitStatus, 137)
})

test('a notification before the start is applied at the start', () => {
  const t = makeHost()
  t.shells.notified('S', end('b1', 'failed', 'Background command "x" failed with exit code 3'), T0 + 500)
  assert.deepEqual(t.shells.list('S'), [])
  assert.equal(t.sent.length, 0)
  t.shells.started('S', start('b1'), T0)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'broke')
  assert.equal(s.exitStatus, 3)
  assert.equal(s.closeTime, T0 + 500)
  assert.equal(t.sent.length, 1, 'sent once, already ended')
  assert.equal(t.sent[0]!.progress, 'broke')
  // Applied once only.
  t.shells.listed('S', [{ id: 'b1', type: 'shell', status: 'running' }], T0 + 600)
  t.shells.started('S', start('b1'), T0)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'broke')
})

test('a notification kept is per session', () => {
  const t = makeHost({ S: 'working', R: 'working' })
  t.shells.notified('R', end('b1', 'completed', null), T0 + 500)
  t.shells.started('S', start('b1'), T0)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'in_flight')
})

test('at most 200 kept: the 201st drops all those kept first', () => {
  const t = makeHost()
  for (let i = 0; i < 200; i++) t.shells.notified('S', end(`b${i}`, 'completed', null), T0 + 1)
  t.shells.started('S', start('b0'), T0)
  assert.equal(shellOf(t, 'S', 'b0').progress, 'finished', 'the first 200 are all kept')
  t.shells.notified('S', end('b0x', 'completed', null), T0 + 1)  // 200 kept again
  t.shells.notified('S', end('bnew', 'completed', null), T0 + 1)  // the 201st: all dropped first
  t.shells.started('S', start('b5'), T0)
  t.shells.started('S', start('b0x'), T0)
  t.shells.started('S', start('bnew'), T0)
  assert.equal(shellOf(t, 'S', 'b5').progress, 'in_flight')
  assert.equal(shellOf(t, 'S', 'b0x').progress, 'in_flight')
  assert.equal(shellOf(t, 'S', 'bnew').progress, 'finished')
})

const DIDNT = 'Background command "x" didn’t finish before the previous session ended'

test("didn't finish before the previous session ended: a running one is unknown", () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.notified('S', end('b1', 'stopped', DIDNT), T0 + 500)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'unclear')
  assert.equal(s.closeTime, null)
  assert.equal(s.exitStatus, null)
  // Any character for the apostrophe.
  const t2 = makeHost()
  t2.shells.started('S', start('b1'), T0)
  t2.shells.notified('S', end('b1', 'stopped', "didn't finish before the previous session ended"), T0 + 500)
  assert.equal(shellOf(t2, 'S', 'b1').progress, 'unclear')
})

test("didn't finish: its output file is believed when it says how it ended", () => {
  const t = makeHost()
  const path = writeOutput(tmp.dir, 'bfile1', 'hello\n[exited with code 4]\n', T0 + 300)
  t.shells.started('S', start('bfile1', { output: path }), T0)
  t.shells.settle('S', true)  // first look reads it already…
  // …so make it running again via a list, then the notification must look again.
  t.shells.listed('S', [{ id: 'bfile1', type: 'shell', status: 'running' }], T0 + 400)
  assert.equal(shellOf(t, 'S', 'bfile1').progress, 'in_flight')
  t.shells.notified('S', end('bfile1', 'stopped', DIDNT), T0 + 500)
  const s = shellOf(t, 'S', 'bfile1')
  assert.equal(s.progress, 'broke')
  assert.equal(s.exitStatus, 4)
  assert.equal(s.closeTime, T0 + 300)
})

test("didn't finish leaves an ended command as it was", () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.notified('S', end('b1', 'completed', 'exit code 0'), T0 + 100)
  t.shells.notified('S', end('b1', 'stopped', DIDNT), T0 + 500)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'finished')
  assert.equal(s.exitStatus, 0)
})

test("didn't finish before the start: applied at the start", () => {
  const t = makeHost()
  t.shells.notified('S', end('b1', 'stopped', DIDNT), T0 + 500)
  t.shells.started('S', start('b1'), T0)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'unclear')
})

test("Claude Code's word over a guess", () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.listed('S', [], T0 + 3000) // a guess: done
  let s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'finished')
  assert.equal(s.closeTime, T0 + 3000)
  t.shells.notified('S', end('b1', 'failed', 'failed with exit code 2'), T0 + 4000)
  s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'broke')
  assert.equal(s.exitStatus, 2)
  assert.equal(s.closeTime, T0 + 3000, 'endedAt kept from the first end')
})

test("Claude Code's word over an unknown", () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.gone('S')
  t.shells.notified('S', end('b1', 'killed', null), T0 + 4000)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'halted')
  assert.equal(s.closeTime, T0 + 4000)
})

test("Claude Code's word over its earlier word; endedAt and exitCode kept", () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.notified('S', end('b1', 'failed', 'failed with exit code 3'), T0 + 100)
  t.shells.notified('S', end('b1', 'killed', 'was stopped'), T0 + 900)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'halted')
  assert.equal(s.closeTime, T0 + 100)
  assert.equal(s.exitStatus, 3, 'kept when the later end has none')
})

test("a guess never over Claude Code's word", () => {
  const tmpPath = writeOutput(tmp.dir, 'bguess', '[killed]\n', T0 + 50)
  const t = makeHost()
  t.shells.started('S', start('bguess', { output: tmpPath }), T0)
  t.shells.notified('S', end('bguess', 'completed', 'completed (exit code 0)'), T0 + 100)
  t.shells.gone('S')                       // forced file look: [killed]
  t.shells.settle('S', false)
  t.shells.listed('S', [{ id: 'bguess', type: 'shell', status: 'running' }], T0 + 200) // never runs again
  t.shells.notified('S', end('bguess', 'stopped', DIDNT), T0 + 300)
  const s = shellOf(t, 'S', 'bguess')
  assert.equal(s.progress, 'finished')
  assert.equal(s.exitStatus, 0)
  assert.equal(s.closeTime, T0 + 100)
})

test('endedAt is never before startedAt', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0 + 1000)
  t.shells.notified('S', end('b1', 'completed', null), T0)
  assert.equal(shellOf(t, 'S', 'b1').closeTime, T0 + 1000)
})

test('stopped: TaskStop is Claude Code\'s word', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.gone('S')
  t.shells.stopped('S', 'b1', T0 + 700)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'halted')
  assert.equal(s.closeTime, T0 + 700)
  assert.equal(s.exitStatus, null)
  t.shells.listed('S', [{ id: 'b1', type: 'shell', status: 'running' }], T0 + 800)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'halted')
})

test('ended: the SDK\'s word, that status', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.started('S', start('b2'), T0)
  t.shells.ended('S', 'b1', 'error', T0 + 10)
  t.shells.ended('S', 'b2', 'done', T0 + 20)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'broke')
  assert.equal(shellOf(t, 'S', 'b1').exitStatus, null)
  assert.equal(shellOf(t, 'S', 'b2').progress, 'finished')
  t.shells.listed('S', [{ id: 'b1', type: 'shell', status: 'running' }], T0 + 800)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'broke')
})

test('stopped and ended for an unknown id: nothing', () => {
  const t = makeHost()
  t.shells.stopped('S', 'bnope', T0)
  t.shells.ended('S', 'bnope', 'done', T0)
  t.shells.started('S', start('b1'), T0)
  t.take()
  t.shells.stopped('S', 'bnope', T0)
  t.shells.ended('S', 'bnope', 'done', T0)
  t.shells.stopped('X', 'b1', T0)
  assert.deepEqual(t.shells.list('S').map(s => s.ref), ['b1'])
  assert.equal(t.sent.length, 0)
  // A stopped/ended before the start is not kept either.
  t.shells.started('S', start('bnope'), T0)
  assert.equal(shellOf(t, 'S', 'bnope').progress, 'in_flight')
})
