import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { makeHost, start, end, T0, shellOf } from './host.ts'

type Hook = { hook_event_name: string; background_tasks: unknown[] }
const stopLists = JSON.parse(readFileSync(new URL('../../fixtures/background-shells/stop-lists.json', import.meta.url), 'utf8')) as Hook[]

test('data/stop-lists.json played in order, commands started first', () => {
  const t = makeHost()
  const first = stopLists[0]!.background_tasks as { id: string; command: string; description: string }[]
  for (const e of first) {
    t.shells.started('S', start(e.id, { command: e.command, description: e.description, toolUseId: `toolu_${e.id}` }), T0)
  }
  t.shells.listed('S', stopLists[0]!.background_tasks, T0 + 3000)
  assert.ok(t.shells.list('S').every(s => s.status === 'running'))
  assert.deepEqual(t.counts.at(-1), { sessionId: 'S', counts: { shellsRunning: 4, monitorsRunning: undefined } })

  t.shells.listed('S', stopLists[1]!.background_tasks, T0 + 9000)
  const short = shellOf(t, 'S', 'biezsguvg')
  assert.equal(short.status, 'done', 'the second list ends the one it drops')
  assert.equal(short.endedAt, T0 + 9000)
  assert.equal(short.exitCode, null)
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 3, monitorsRunning: undefined })

  // Its notification may still say otherwise.
  t.shells.notified('S', end('byukdsy29', 'failed', 'Background command "Failing job" failed with exit code 3'), T0 + 9500)
  t.shells.listed('S', stopLists[2]!.background_tasks, T0 + 10_000)
  const failing = shellOf(t, 'S', 'byukdsy29')
  assert.equal(failing.status, 'error')
  assert.equal(failing.exitCode, 3)
  assert.equal(shellOf(t, 'S', 'bztk0kz3p').command, 'API_TOKEN=••• sleep 900; echo long done')
  assert.equal(t.shells.running('S'), 2)
  assert.ok(!JSON.stringify(t.sent).includes('sk-ant'))
})

test('a masked secret in a command coming from a list only', () => {
  const t = makeHost()
  t.shells.listed('S', stopLists[0]!.background_tasks, T0)
  const s = shellOf(t, 'S', 'bztk0kz3p')
  assert.equal(s.command, 'API_TOKEN=••• sleep 900; echo long done')
  assert.equal(s.description, 'Long sleeper')
  assert.equal(s.toolUseId, null)
  assert.equal(s.kind, 'shell')
  assert.equal(s.startedAt, T0)
  assert.ok(!JSON.stringify(t.sent).includes('sk-ant'))
  assert.ok(!JSON.stringify(t.shells.list('S')).includes('FAKE'))
})

test('a command named but never started is added, its command\'s first line', () => {
  const t = makeHost()
  t.shells.listed('S', [{ id: 'bnew1', type: 'shell', status: 'pending', command: 'npm run dev\n  && echo sk-ant-hidden', description: 'Dev' }], T0 + 50)
  const s = shellOf(t, 'S', 'bnew1')
  assert.equal(s.command, 'npm run dev')
  assert.equal(s.status, 'running')
  assert.equal(s.startedAt, T0 + 50)
  assert.equal(t.sent.length, 1, 'sent at once')
})

test('entries not named: wrong type, bad id, ended or not understood status, not an object', () => {
  const t = makeHost()
  t.shells.listed('S', [
    null, 3, 'bstr', [],
    { id: 'bagent', type: 'agent', status: 'running' },
    { id: 'bad id', type: 'shell', status: 'running' },
    { id: 'bdone', type: 'shell', status: 'completed' },
    { id: 'bweird', type: 'shell', status: 'weird' },
    { id: 'bnostat', type: 'shell' },
  ], T0)
  assert.deepEqual(t.shells.list('S'), [])
})

test('an ended entry is not named: a running command it names is ended by it as not named', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.listed('S', [{ id: 'b1', type: 'shell', status: 'completed' }], T0 + 3000)
  assert.equal(shellOf(t, 'S', 'b1').status, 'done')
})

test('a list naming an ended command whose end was a guess: it runs again', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.listed('S', [], T0 + 3000)
  assert.equal(shellOf(t, 'S', 'b1').status, 'done')
  t.take()
  t.shells.listed('S', [{ id: 'b1', type: 'shell', status: 'running' }], T0 + 4000)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.status, 'running')
  assert.equal(s.endedAt, null)
  assert.equal(s.exitCode, null)
  assert.equal(t.sent.length, 1, 'sent at once')
  assert.equal(t.sent[0]!.status, 'running')
  // An unknown one too.
  t.shells.gone('S')
  assert.equal(shellOf(t, 'S', 'b1').status, 'unknown')
  t.shells.listed('S', [{ id: 'b1', type: 'shell', status: 'running' }], T0 + 5000)
  assert.equal(shellOf(t, 'S', 'b1').status, 'running')
})

test("a list naming an ended command whose end was Claude Code's word: it stays", () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.notified('S', end('b1', 'killed', null), T0 + 100)
  t.take()
  t.shells.listed('S', [{ id: 'b1', type: 'shell', status: 'running' }], T0 + 4000)
  const s = shellOf(t, 'S', 'b1')
  assert.equal(s.status, 'stopped')
  assert.equal(s.endedAt, T0 + 100)
  assert.equal(t.sent.length, 0)
})

test('the 2-second grace: a command started less than 2 s before the list stays', () => {
  const t = makeHost()
  t.shells.started('S', start('bold'), T0)
  t.shells.started('S', start('bnew'), T0 + 1001)
  t.shells.listed('S', [], T0 + 3000)
  assert.equal(shellOf(t, 'S', 'bold').status, 'done', 'started exactly 2 s before: ended')
  assert.equal(shellOf(t, 'S', 'bnew').status, 'running')
})

test('not an array: nothing at all, no counts published', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.take()
  for (const v of [undefined, null, {}, 'x', 3, { length: 0 }]) t.shells.listed('S', v, T0 + 10_000)
  assert.equal(shellOf(t, 'S', 'b1').status, 'running')
  assert.equal(t.counts.length, 0)
  assert.equal(t.sent.length, 0)
  assert.equal(t.timers.length, 0)
})

test('after /clear: another session\'s command of the same id carries over', () => {
  const t = makeHost({ OLD: 'working', NEW: 'working' })
  t.shells.started('OLD', start('bcarry', {
    toolUseId: 'toolu_c', monitor: true, until: Infinity, command: 'tail -f log', description: 'Watch',
    output: '/tmp/x/bcarry.output',
  }), T0 - 60_000)
  t.shells.listed('NEW', [{ id: 'bcarry', type: 'shell', status: 'running', command: 'tail -f log', description: 'Watch the log' }], T0)
  const s = shellOf(t, 'NEW', 'bcarry')
  assert.equal(s.sessionId, 'NEW')
  assert.equal(s.toolUseId, 'toolu_c')
  assert.equal(s.kind, 'monitor')
  assert.equal(s.startedAt, T0 - 60_000)
  assert.equal(s.description, 'Watch the log')
  assert.equal(s.status, 'running')
  // The old session's record is untouched.
  assert.equal(shellOf(t, 'OLD', 'bcarry').sessionId, 'OLD')
  // Its counts include the carried Monitor.
  assert.deepEqual(t.counts.at(-1), { sessionId: 'NEW', counts: { shellsRunning: 1, monitorsRunning: 1 } })
})

test('without another session, a new command from a list starts now', () => {
  const t = makeHost({ A: 'working', B: 'working' })
  t.shells.started('A', start('bother'), T0 - 5000)
  t.shells.listed('B', [{ id: 'bmine', type: 'shell', status: 'running' }], T0)
  assert.equal(shellOf(t, 'B', 'bmine').startedAt, T0)
  assert.equal(shellOf(t, 'B', 'bmine').toolUseId, null)
})
