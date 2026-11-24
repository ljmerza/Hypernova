import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, start, end, T0, shellOf, tempDir, writeOutput } from './host.ts'

const tmp = tempDir()
after(tmp.cleanup)

test('a Monitor past its end plus 5 s is stopped at its end time; a persistent one is not', () => {
  const t = makeHost()
  t.shells.started('S', start('bmon', { monitor: true, until: T0 + 60_000 }), T0)
  t.shells.started('S', start('bpers', { monitor: true, until: Infinity }), T0)
  t.shells.started('S', start('bnone', { monitor: true, until: 0 }), T0)
  t.clock.now = T0 + 65_000
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'bmon').progress, 'in_flight', 'not past by more than 5 s yet')
  t.clock.now = T0 + 65_001
  t.shells.settle('S', true)
  const s = shellOf(t, 'S', 'bmon')
  assert.equal(s.progress, 'halted')
  assert.equal(s.closeTime, T0 + 60_000)
  assert.equal(s.exitStatus, null)
  t.clock.now = T0 + 100 * 24 * 3600_000
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'bpers').progress, 'in_flight')
  assert.equal(shellOf(t, 'S', 'bnone').progress, 'in_flight')
})

test("a Monitor's own end is a guess: its notification still decides", () => {
  const t = makeHost()
  t.shells.started('S', start('bmon', { monitor: true, until: T0 + 1000 }), T0)
  t.clock.now = T0 + 10_000
  t.shells.settle('S', true)
  t.shells.notified('S', end('bmon', 'failed', 'exit code 2'), T0 + 9000)
  assert.equal(shellOf(t, 'S', 'bmon').progress, 'broke')
  assert.equal(shellOf(t, 'S', 'bmon').closeTime, T0 + 1000)
})

test('the output file comes before the own end time', () => {
  const t = makeHost()
  const path = writeOutput(tmp.dir, 'bmf', '[exited with code 0]\n', T0 + 500)
  t.shells.started('S', start('bmf', { monitor: true, until: T0 + 1000, output: path }), T0)
  t.clock.now = T0 + 10_000
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'bmf').progress, 'finished')
  assert.equal(shellOf(t, 'S', 'bmf').closeTime, T0 + 500)
})

test('an ended session makes running commands unknown', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.started('S', start('b2'), T0)
  t.shells.notified('S', end('b2', 'completed', 'exit code 0'), T0 + 10)
  t.clock.now = T0 + 5000
  t.shells.settle('S', false)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'unclear')
  assert.equal(s.closeTime, null)
  assert.equal(shellOf(t, 'S', 'b2').progress, 'finished')
})

test('a live session with no process known keeps its running commands', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.clock.now = T0 + 3600_000
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'in_flight')
})

test('a newer process start makes an unnamed older command unknown', () => {
  const t = makeHost()
  t.shells.started('S', start('bold'), T0)
  t.shells.started('S', start('bnew'), T0 + 2000)
  t.shells.noteProcess('S', T0 + 1000)
  t.clock.now = T0 + 3000
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'bold').progress, 'unclear')
  assert.equal(shellOf(t, 'S', 'bnew').progress, 'in_flight')
})

test('a list naming it after that process start keeps it running', () => {
  const t = makeHost()
  t.shells.started('S', start('bold'), T0)
  t.shells.noteProcess('S', T0 + 1000)
  t.shells.listed('S', [{ id: 'bold', type: 'shell', status: 'running' }], T0 + 1500)
  t.clock.now = T0 + 3000
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'bold').progress, 'in_flight')
  // A list before the process start does not count.
  const t2 = makeHost()
  t2.shells.started('S', start('bold'), T0)
  t2.shells.listed('S', [{ id: 'bold', type: 'shell', status: 'running' }], T0 + 500)
  t2.shells.noteProcess('S', T0 + 1000)
  t2.clock.now = T0 + 3000
  t2.shells.settle('S', true)
  assert.equal(shellOf(t2, 'S', 'bold').progress, 'unclear')
})

test('noteProcess ignores anything but a finite number', () => {
  const t = makeHost()
  t.shells.started('S', start('bold'), T0)
  for (const v of ['1', null, undefined, NaN, Infinity, {}]) t.shells.noteProcess('S', v)
  t.clock.now = T0 + 3000
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'bold').progress, 'in_flight')
})

test('an unknown command runs again when the process is back', () => {
  const t = makeHost()
  t.shells.noteProcess('S', T0)
  t.shells.started('S', start('b1'), T0 + 100)
  t.shells.gone('S')
  assert.equal(shellOf(t, 'S', 'b1').progress, 'unclear')
  t.take()
  t.shells.settle('S', false)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'unclear', 'not when the session has ended')
  t.shells.settle('S', true)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'in_flight')
  assert.equal(s.closeTime, null)
  assert.equal(t.sent.length, 1)
  assert.equal(t.sent[0]!.progress, 'in_flight')
})

test('an unknown command older than the process start stays unknown; no process known: stays', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.gone('S')
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'unclear')
  t.shells.noteProcess('S', T0 + 1)
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'unclear')
})

test('gone: running commands are unknown, except what the output file says', () => {
  const t = makeHost()
  const path = writeOutput(tmp.dir, 'bgf', 'x\n[exited with code 0]\n', T0 + 400)
  t.shells.started('S', start('bgf', { output: path }), T0)
  t.shells.started('S', start('bgu'), T0)
  t.shells.started('S', start('bgd'), T0)
  t.shells.notified('S', end('bgd', 'failed', 'exit code 1'), T0 + 10)
  t.shells.gone('S')
  assert.equal(shellOf(t, 'S', 'bgf').progress, 'finished')
  assert.equal(shellOf(t, 'S', 'bgf').closeTime, T0 + 400)
  assert.equal(shellOf(t, 'S', 'bgu').progress, 'unclear')
  assert.equal(shellOf(t, 'S', 'bgu').closeTime, null)
  assert.equal(shellOf(t, 'S', 'bgd').progress, 'broke')
})

test('gone publishes the counts', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.recount('S')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 1, monitorsRunning: undefined })
  t.shells.gone('S')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: undefined, monitorsRunning: undefined })
  assert.equal(t.shells.running('S'), 0)
})
