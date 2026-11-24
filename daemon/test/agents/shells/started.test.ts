import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, start, end, T0, shellOf } from './host.ts'

test('a command starts running, its command and description masked', () => {
  const t = makeHost()
  t.shells.started('S', start('bserver01', {
    toolUseId: 'toolu_shell1',
    command: '  API_TOKEN=sk-ant-api03-SECRET npm run dev\nsecond line sk-ant-zzz  ',
    description: '  Dev server sk-ant-abc  ',
  }), T0)
  const s = shellOf(t, 'S', 'bserver01')
  assert.deepEqual(s, {
    ref: 'bserver01', chatRef: 'S', callRef: 'toolu_shell1', category: 'process',
    invocation: 'API_TOKEN=••• npm run dev', about: 'Dev server •••',
    progress: 'in_flight', launchTime: T0, closeTime: null, exitStatus: null,
  })
  assert.ok(!JSON.stringify(t.sent).includes('sk-ant'))
  assert.ok(!JSON.stringify(t.shells.list('S')).includes('second line'))
  assert.equal(t.sent.length, 1, 'a new command is sent at once')
})

test('a Monitor starts as a monitor', () => {
  const t = makeHost()
  t.shells.started('S', start('bmon1', { monitor: true, until: T0 + 60_000 }), T0)
  assert.equal(shellOf(t, 'S', 'bmon1').category, 'monitor')
})

test('kept texts: blank is null, commands cut to 300, descriptions to 120', () => {
  const t = makeHost()
  t.shells.started('S', start('b1', { command: '   ', description: '\n\t' }), T0)
  let s = shellOf(t, 'S', 'b1')
  assert.equal(s.invocation, null)
  assert.equal(s.about, null)
  t.shells.started('S', start('b2', { command: 'x'.repeat(500), description: 'y'.repeat(500) }), T0)
  s = shellOf(t, 'S', 'b2')
  assert.equal(s.invocation!.length, 300)
  assert.ok(s.invocation!.endsWith('…'))
  assert.equal(s.about!.length, 120)
  // A non-string is null too.
  t.shells.started('S', start('b3', { command: 42 as unknown as string, description: null }), T0)
  assert.equal(shellOf(t, 'S', 'b3').invocation, null)
})

test('masking happens before cutting, never on the raw cut text only', () => {
  const t = makeHost()
  const long = 'a'.repeat(290) + ' sk-ant-' + 'S'.repeat(40)
  t.shells.started('S', start('b1', { command: long }), T0)
  const c = shellOf(t, 'S', 'b1').invocation!
  assert.ok(!c.includes('sk-ant') && !c.includes('SSSS'))
  assert.ok(t.masked.includes(long), 'the whole trimmed first line goes through mask')
})

test('a second start fills what was missing and keeps what was there', () => {
  const t = makeHost()
  t.shells.started('S', start('b1', { toolUseId: null, command: null, description: null }), T0)
  t.shells.started('S', start('b1', { toolUseId: 'toolu_x', command: 'npm test', description: 'Tests' }), T0 + 10)
  let s = shellOf(t, 'S', 'b1')
  assert.equal(s.callRef, 'toolu_x')
  assert.equal(s.invocation, 'npm test')
  assert.equal(s.about, 'Tests')
  assert.equal(s.launchTime, T0)
  t.shells.started('S', start('b1', { toolUseId: 'toolu_y', command: 'other', description: 'Other' }), T0 + 20)
  s = shellOf(t, 'S', 'b1')
  assert.equal(s.callRef, 'toolu_x')
  assert.equal(s.invocation, 'npm test')
  assert.equal(s.about, 'Tests')
})

test('a second start never revives an ended command', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.notified('S', end('b1', 'completed', 'Background command "x" completed (exit code 0)'), T0 + 100)
  t.shells.started('S', start('b1'), T0 + 200)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.progress, 'finished')
  assert.equal(s.closeTime, T0 + 100)
  assert.equal(s.exitStatus, 0)
})

test('a second start never revives an unknown command either', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.gone('S')
  t.shells.started('S', start('b1'), T0)
  assert.equal(shellOf(t, 'S', 'b1').progress, 'unclear')
})

test("a Monitor's kind sticks; never back to shell", () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.started('S', start('b1', { monitor: true }), T0)
  assert.equal(shellOf(t, 'S', 'b1').category, 'monitor')
  t.shells.started('S', start('b1', { monitor: false }), T0)
  assert.equal(shellOf(t, 'S', 'b1').category, 'monitor')
})

test('an earlier at moves startedAt; a later one does not', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0 + 1000)
  t.shells.started('S', start('b1'), T0 + 5000)
  assert.equal(shellOf(t, 'S', 'b1').launchTime, T0 + 1000)
  t.shells.started('S', start('b1'), T0 + 10)
  assert.equal(shellOf(t, 'S', 'b1').launchTime, T0 + 10)
})

test('a rejected id is ignored', () => {
  const t = makeHost()
  for (const id of ['', 'a'.repeat(65), 'b 1', 'b/1', '../x', 'bé', 'b.1', 42 as unknown as string]) {
    t.shells.started('S', start(id), T0)
  }
  assert.deepEqual(t.shells.list('S'), [])
  assert.equal(t.sent.length, 0)
  t.shells.started('S', start('a'.repeat(64)), T0)
  t.shells.started('S', start('A_z-9'), T0)
  assert.equal(t.shells.list('S').length, 2)
})

test('an unseen session has no commands', () => {
  const t = makeHost()
  assert.deepEqual(t.shells.list('nobody'), [])
  assert.equal(t.shells.running('nobody'), 0)
})

test('a later start fills the output path and own end time it lacked', () => {
  const t = makeHost()
  t.shells.listed('S', [{ id: 'bmon', type: 'shell', status: 'running', command: 'tail -f x', description: 'Watch' }], T0)
  t.shells.started('S', start('bmon', { monitor: true, until: T0 + 1000 }), T0)
  t.clock.now = T0 + 7000
  t.shells.settle('S', true)
  const s = shellOf(t, 'S', 'bmon')
  assert.equal(s.progress, 'halted')
  assert.equal(s.closeTime, T0 + 1000)
})
