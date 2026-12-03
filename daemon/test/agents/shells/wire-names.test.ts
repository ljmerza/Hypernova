// Change 2: the names clients see. Only the names and words of the output changed.

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { makeHost, start, end, T0, shellOf } from './host.ts'
import type { DetachedRun } from '../../../src/agents/shells/shells.ts'

const wsShell = JSON.parse(readFileSync(new URL('../../../../protocol/fixtures/ws-shell.json', import.meta.url), 'utf8'))
const rest = JSON.parse(readFileSync(new URL('../../../../protocol/fixtures/rest-agents-shells.json', import.meta.url), 'utf8'))

const KEYS = ['ref', 'chatRef', 'callRef', 'category', 'invocation', 'about', 'progress', 'launchTime', 'closeTime', 'exitStatus']
const OLD_KEYS = ['id', 'sessionId', 'toolUseId', 'kind', 'command', 'description', 'status', 'startedAt', 'endedAt', 'exitCode']

test('the fixtures have the expected keys, in order (guards the test data itself)', () => {
  assert.deepEqual(Object.keys(wsShell), ['topic', 'process'])
  assert.deepEqual(Object.keys(wsShell.process), KEYS)
  assert.ok(rest.processes.length > 0)
  for (const p of rest.processes) assert.deepEqual(Object.keys(p), KEYS)
})

test('a Shell has exactly the keys of the fixtures, in the same order, in list() and in a message', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.started('S', start('b2', { toolUseId: null, command: null, description: null, monitor: true }), T0 + 1)
  t.shells.listed('S', [{ id: 'b3', type: 'shell', status: 'running', command: 'x' }], T0 + 2)
  t.shells.notified('S', end('b1', 'failed', 'exit code 3'), T0 + 5)
  const shown: DetachedRun[] = [...t.shells.list('S'), ...t.sent]
  assert.ok(shown.length >= 6)
  for (const s of shown) {
    assert.deepEqual(Object.keys(s), Object.keys(wsShell.process))
    assert.deepEqual(Object.keys(s), Object.keys(rest.processes[0]))
    for (const old of OLD_KEYS) assert.ok(!Object.hasOwn(s, old), `no old key ${old}`)
  }
})

test('the message has exactly the keys topic and process, and reproduces data/ws-shell.json', () => {
  const t = makeHost({ 'sess-shells': 'working' })
  t.shells.started('sess-shells', start('bwatch004', { toolUseId: 'toolu_shell4', command: 'tail -f app.log', description: 'Watch the log' }), 1800000000000)
  assert.equal(t.messages.length, 1)
  const m = t.messages[0]!
  assert.deepEqual(Object.keys(m), ['topic', 'process'])
  assert.equal(m.topic, 'process.changed')
  assert.deepEqual(m, wsShell)
  assert.ok(!Object.hasOwn(m, 't') && !Object.hasOwn(m, 'shell'))
})

test('every message, whatever sent it (at once, a batch), has the new shape', () => {
  const t = makeHost()
  t.shells.started('S', start('b1', { description: null }), T0)
  t.shells.started('S', start('b1', { description: 'Later' }), T0)
  t.advance(1000)
  t.fire()
  t.shells.listed('S', [], T0 + 3000)
  t.shells.gone('S')
  assert.ok(t.messages.length >= 3)
  for (const m of t.messages) {
    assert.deepEqual(Object.keys(m), ['topic', 'process'])
    assert.equal(m.topic, 'process.changed')
  }
})

test('each status word appears as its new word', () => {
  const t = makeHost()
  for (const id of ['brun', 'bdone', 'berr', 'bstop', 'bunk']) t.shells.started('S', start(id), T0)
  t.shells.notified('S', end('bdone', 'completed', 'exit code 0'), T0 + 1)
  t.shells.notified('S', end('berr', 'failed', 'exit code 3'), T0 + 1)
  t.shells.stopped('S', 'bstop', T0 + 1)
  t.shells.notified('S', end('bunk', 'stopped', "didn't finish before the previous session ended"), T0 + 1)
  const expected: Record<string, string> = {
    brun: 'in_flight', bdone: 'finished', berr: 'broke', bstop: 'halted', bunk: 'unclear',
  }
  for (const [id, word] of Object.entries(expected)) {
    assert.equal(shellOf(t, 'S', id).progress, word, id)
    const last = t.sent.filter(s => s.ref === id).at(-1)!
    assert.equal(last.progress, word, `${id} as sent`)
  }
  const words = JSON.stringify([t.shells.list('S'), t.messages])
  for (const old of ['running', 'done', 'error', 'stopped', 'unknown']) assert.ok(!words.includes(`"${old}"`), old)
})

test('ended() still takes the old words and shows the new ones', () => {
  const t = makeHost()
  for (const id of ['b1', 'b2', 'b3']) t.shells.started('S', start(id), T0)
  t.shells.ended('S', 'b1', 'done', T0 + 1)
  t.shells.ended('S', 'b2', 'error', T0 + 1)
  t.shells.ended('S', 'b3', 'stopped', T0 + 1)
  assert.deepEqual(['b1', 'b2', 'b3'].map(id => shellOf(t, 'S', id).progress), ['finished', 'broke', 'halted'])
})

test('the kind word: shell appears as process, monitor stays monitor', () => {
  const t = makeHost()
  t.shells.started('S', start('bsh'), T0)
  t.shells.started('S', start('bmon', { monitor: true, until: Infinity }), T0)
  t.shells.listed('S', [{ id: 'blist', type: 'shell', status: 'running' }, { id: 'blmon', type: 'monitor', status: 'running' }], T0)
  assert.equal(shellOf(t, 'S', 'bsh').category, 'process')
  assert.equal(shellOf(t, 'S', 'bmon').category, 'monitor')
  assert.equal(shellOf(t, 'S', 'blist').category, 'process')
  assert.equal(shellOf(t, 'S', 'blmon').category, 'monitor')
  for (const s of t.sent) assert.ok(s.category === 'process' || s.category === 'monitor')
  assert.ok(!JSON.stringify(t.messages).includes('"shell"'))
})

test('inputs keep their old names: a list entry still says type "shell" and "running"', () => {
  const t = makeHost()
  t.shells.listed('S', [
    { id: 'bnew1', type: 'process', status: 'running' },
    { id: 'bnew2', type: 'shell', status: 'in_flight' },
    { ref: 'bnew3', type: 'shell', status: 'running' },
  ], T0)
  assert.deepEqual(t.shells.list('S'), [], 'new words in an input are not understood')
  t.shells.listed('S', [{ id: 'bnew4', type: 'shell', status: 'running', command: 'npm run dev', description: 'Dev' }], T0)
  const s = shellOf(t, 'S', 'bnew4')
  assert.equal(s.invocation, 'npm run dev')
  assert.equal(s.about, 'Dev')
  assert.equal(s.progress, 'in_flight')
})

test('the counts keep their names', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.started('S', start('bmon', { monitor: true, until: Infinity }), T0)
  t.shells.recount('S')
  assert.deepEqual(t.counts, [{ sessionId: 'S', counts: { shellsRunning: 2, monitorsRunning: 1 } }])
  assert.deepEqual(Object.keys(t.counts[0]!.counts), ['shellsRunning', 'monitorsRunning'])
})
