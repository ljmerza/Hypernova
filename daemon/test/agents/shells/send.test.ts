import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { makeHost, start, end, T0 } from './host.ts'
import type { Shells } from '../../../src/agents/shells/shells.ts'

const wsShell = JSON.parse(readFileSync(new URL('../../../../protocol/fixtures/ws-shell.json', import.meta.url), 'utf8'))
const rest = JSON.parse(readFileSync(new URL('../../../../protocol/fixtures/rest-agents-shells.json', import.meta.url), 'utf8'))

test('a list item has exactly the fields of data/ws-shell.json and of the REST list', () => {
  const t = makeHost()
  t.shells.started('sess-shells', start('bwatch004', { toolUseId: 'toolu_shell4', command: 'tail -f app.log', description: 'Watch the log' }), 1800000000000)
  const [s] = t.shells.list('sess-shells')
  assert.deepEqual(Object.keys(s!).sort(), Object.keys(wsShell.process).sort())
  assert.deepEqual(s, wsShell.process)
  assert.deepEqual(t.sent[0], wsShell.process)
  for (const r of rest.processes) assert.deepEqual(Object.keys(s!).sort(), Object.keys(r).sort())
})

test('reproduces data/rest-agents-shells.json', () => {
  const t = makeHost({ 'sess-shells': 'working' })
  const at = 1800000000000
  t.clock.now = at
  t.shells.started('sess-shells', start('bserver01', { toolUseId: 'toolu_shell1', command: 'API_TOKEN=sk-ant-xyz npm run dev', description: 'Dev server' }), at)
  t.shells.started('sess-shells', start('bbuild002', { toolUseId: 'toolu_shell2', command: './gradlew assembleDebug', description: 'Build the app' }), at)
  t.shells.started('sess-shells', start('bgone0003', { toolUseId: 'toolu_shell3', command: 'sleep 600', description: 'Sleep' }), at)
  t.shells.notified('sess-shells', end('bbuild002', 'failed', 'Background command "Build the app" failed with exit code 3'), at)
  t.shells.notified('sess-shells', end('bgone0003', 'stopped', "Background command \"Sleep\" didn't finish before the previous session ended"), at)
  assert.deepEqual(t.shells.list('sess-shells'), rest.processes)
})

test('list: newest first, the first 30, then any running or unknown', () => {
  const t = makeHost()
  for (let i = 0; i < 40; i++) t.shells.started('S', start(`b${i}`), T0 + i * 1000)
  // The oldest ten: b0..b9. End some of them, make one unknown.
  for (let i = 0; i < 10; i++) if (i !== 2 && i !== 5) t.shells.notified('S', end(`b${i}`, 'completed', null), T0 + 100_000)
  t.shells.notified('S', end('b5', 'stopped', 'didn’t finish before the previous session ended'), T0 + 100_000)
  const ids = t.shells.list('S').map(s => s.ref)
  const first = Array.from({ length: 30 }, (_, k) => `b${39 - k}`)
  assert.deepEqual(ids, [...first, 'b5', 'b2'])
  assert.equal(t.shells.list('S').find(s => s.ref === 'b5')!.progress, 'unclear')
})

test('sending: at once on a new command and on a status change', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  assert.equal(t.take().length, 1)
  t.shells.notified('S', end('b1', 'completed', 'exit code 0'), T0 + 10)
  const sent = t.take()
  assert.equal(sent.length, 1)
  assert.equal(sent[0]!.progress, 'finished')
  assert.equal(t.timers.length, 0)
})

test('small changes are batched, one batch a second, each command once with its latest view', () => {
  const t = makeHost()
  t.shells.started('S', start('b1', { toolUseId: null, command: null, description: null }), T0)
  t.shells.started('S', start('b2', { toolUseId: null, command: null, description: null }), T0)
  t.take()
  t.advance(100)
  // Small changes inside a second of the last send wait for the timer.
  t.shells.started('S', start('b1', { toolUseId: 'toolu_a', command: null, description: null }), T0)
  t.shells.started('S', start('b1', { toolUseId: null, command: 'npm test', description: null }), T0)
  t.shells.started('S', start('b2', { toolUseId: 'toolu_b', command: null, description: null }), T0)
  assert.equal(t.sent.length, 0)
  assert.equal(t.timers.length, 1, 'one timer for the batch')
  assert.equal(t.timers[0]!.ms, 900, 'a second after the previous send')
  t.advance(900)
  t.fire()
  const batch = t.take()
  assert.deepEqual(batch.map(s => s.ref).sort(), ['b1', 'b2'])
  const b1 = batch.find(s => s.ref === 'b1')!
  assert.equal(b1.callRef, 'toolu_a')
  assert.equal(b1.invocation, 'npm test')
  // Another small change right after: waits a full second.
  t.shells.started('S', start('b2', { toolUseId: null, command: 'x', description: null }), T0)
  assert.equal(t.sent.length, 0)
  assert.equal(t.timers[0]!.ms, 1000)
  t.advance(1000)
  t.fire()
  assert.equal(t.take().length, 1)
  // Long after the last batch: a small change goes at once.
  t.advance(5000)
  t.shells.started('S', start('b2', { toolUseId: null, command: null, description: 'D' }), T0)
  assert.equal(t.take().length, 1)
  assert.equal(t.timers.length, 0)
})

test('a status change sends what was waiting with it', () => {
  const t = makeHost()
  t.shells.started('S', start('b1', { description: null }), T0)
  t.shells.started('S', start('b2'), T0)
  t.take()
  t.shells.started('S', start('b1', { description: 'Late' }), T0)
  assert.equal(t.sent.length, 0)
  t.shells.notified('S', end('b2', 'killed', null), T0 + 5)
  const sent = t.take()
  assert.deepEqual(sent.map(s => s.ref).sort(), ['b1', 'b2'])
  t.fire()
  assert.equal(t.take().length, 0, 'nothing left for the timer')
})

test('an earlier at is a small change; an end time kept with a new exit code too', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.listed('S', [], T0 + 3000)
  t.take()
  t.shells.notified('S', end('b1', 'completed', 'exit code 0'), T0 + 3100)
  assert.equal(t.sent.length, 0, 'same status: batched')
  t.advance(2000)
  t.fire()
  const [s] = t.take()
  assert.equal(s!.exitStatus, 0)
  assert.equal(s!.closeTime, T0 + 3000)
})

test('nothing sent while quiet, and nothing later either', () => {
  const t = makeHost()
  t.setQuiet(true)
  t.shells.started('S', start('b1', { description: null }), T0)
  t.shells.started('S', start('b1', { description: 'Desc' }), T0)
  t.shells.notified('S', end('b1', 'completed', null), T0 + 1)
  t.shells.listed('S', [{ id: 'b2', type: 'shell', status: 'running' }], T0)
  t.shells.gone('S')
  t.fire()
  assert.equal(t.sent.length, 0)
  t.setQuiet(false)
  t.fire()
  t.advance(10_000)
  t.fire()
  t.shells.recount('S')
  assert.equal(t.sent.length, 0)
  // But the records are kept for a phone that asks.
  assert.equal(t.shells.list('S').length, 2)
})

test('a batch waiting when quiet starts is dropped', () => {
  const t = makeHost()
  t.shells.started('S', start('b1', { description: null }), T0)
  t.take()
  t.shells.started('S', start('b1', { description: 'Desc' }), T0)
  assert.equal(t.timers.length, 1)
  t.setQuiet(true)
  t.fire()
  t.setQuiet(false)
  t.advance(5000)
  t.shells.recount('S')
  t.fire()
  assert.equal(t.sent.length, 0)
})

test('every function works when taken off the object', () => {
  const t = makeHost()
  const { started, notified, stopped, ended, listed, settle, gone, noteProcess, recount, list, running }: Shells = t.shells
  started('S', start('b1'), T0)
  started('S', start('b2'), T0)
  started('S', start('b3'), T0)
  started('S', start('b4'), T0)
  notified('S', end('b1', 'completed', null), T0 + 1)
  stopped('S', 'b2', T0 + 2)
  ended('S', 'b3', 'error', T0 + 3)
  listed('S', [{ id: 'b4', type: 'shell', status: 'running' }, { id: 'b5', type: 'shell', status: 'running' }], T0 + 4)
  noteProcess('S', T0)
  settle('S', true)
  recount('S')
  assert.equal(running('S'), 2)
  gone('S')
  assert.equal(running('S'), 0)
  assert.deepEqual(list('S').map(s => s.progress).sort(), ['broke', 'finished', 'halted', 'unclear', 'unclear'])
})
