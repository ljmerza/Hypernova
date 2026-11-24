// CHANGE-1: from Claude Code 2.1.329 a running Monitor is listed as `type: "monitor"`.

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, start, T0, shellOf, tempDir, writeOutput } from './host.ts'

const MON = 'bmon7q2xk'
const SH = 'bsh4r8vzt'

function monitorStart() {
  return start(MON, {
    monitor: true, until: Infinity, toolUseId: 'toolu_mon1',
    command: 'tail -f /var/log/app.log | grep --line-buffered ERROR', description: 'Watch the app log for errors',
  })
}

function entry(id: string, type: unknown, status = 'running', more: Record<string, unknown> = {}): Record<string, unknown> {
  const e: Record<string, unknown> = { id, status, description: `Task ${id}`, command: `run ${id}`, ...more }
  if (type !== undefined) e.type = type
  return e
}

test('CHANGE-1: a Monitor listed as "monitor" more than 2 s later stays running, a monitor, counted', () => {
  const t = makeHost()
  t.shells.started('S', monitorStart(), T0)
  t.take()
  t.shells.listed('S', [entry(MON, 'monitor')], T0 + 2500)
  const s = shellOf(t, 'S', MON)
  assert.equal(s.progress, 'in_flight')
  assert.equal(s.category, 'monitor')
  assert.equal(s.closeTime, null)
  assert.equal(s.callRef, 'toolu_mon1')
  assert.equal(s.invocation, 'tail -f /var/log/app.log | grep --line-buffered ERROR', 'its own command kept')
  assert.deepEqual(t.counts.at(-1), { sessionId: 'S', counts: { shellsRunning: 1, monitorsRunning: 1 } })
  assert.equal(t.shells.running('S'), 1)
  assert.equal(t.sent.length, 0, 'nothing changed, nothing sent')
  // Every following turn too.
  t.shells.listed('S', [entry(MON, 'monitor')], T0 + 60_000)
  assert.equal(shellOf(t, 'S', MON).progress, 'in_flight')
  assert.equal(t.counts.length, 1, 'counts unchanged, published once')
})

test('CHANGE-1: the same listed as "shell" (older Claude Code): unchanged, running, a monitor', () => {
  const t = makeHost()
  t.shells.started('S', monitorStart(), T0)
  t.shells.listed('S', [entry(MON, 'shell')], T0 + 2500)
  const s = shellOf(t, 'S', MON)
  assert.equal(s.progress, 'in_flight')
  assert.equal(s.category, 'monitor', 'a "shell" entry never turns a monitor back')
  assert.deepEqual(t.counts.at(-1), { sessionId: 'S', counts: { shellsRunning: 1, monitorsRunning: 1 } })
})

test('CHANGE-1: an unknown id listed as "monitor" starts now as a running monitor, monitor count +1', () => {
  const t = makeHost()
  t.shells.started('S', monitorStart(), T0)
  t.shells.listed('S', [entry(MON, 'monitor')], T0 + 3000)
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 1, monitorsRunning: 1 })
  t.take()
  t.shells.listed('S', [
    entry(MON, 'monitor'),
    entry('bnewmon1', 'monitor', 'pending', { command: 'gh run watch 42\nsecond line', description: 'Watch CI' }),
  ], T0 + 4000)
  const s = shellOf(t, 'S', 'bnewmon1')
  assert.equal(s.progress, 'in_flight')
  assert.equal(s.category, 'monitor')
  assert.equal(s.launchTime, T0 + 4000)
  assert.equal(s.invocation, 'gh run watch 42')
  assert.equal(s.about, 'Watch CI')
  assert.equal(s.callRef, null)
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 2, monitorsRunning: 2 })
  assert.deepEqual(t.take().map(x => [x.ref, x.category, x.progress]), [['bnewmon1', 'monitor', 'in_flight']], 'sent at once')
})

test('CHANGE-1: a masked secret in a command from a "monitor" entry', () => {
  const t = makeHost()
  t.shells.listed('S', [entry('bsecmon', 'monitor', 'running', { command: 'curl -H "x-api-key: sk-ant-FAKE123" https://x/stream' })], T0)
  assert.equal(shellOf(t, 'S', 'bsecmon').invocation, 'curl -H "x-api-key: ••• https://x/stream')
  assert.ok(!JSON.stringify(t.sent).includes('sk-ant'))
})

test('CHANGE-1: a command known as a shell, then listed as "monitor": becomes a monitor, sent once', () => {
  const t = makeHost()
  t.shells.started('S', start(SH, { command: 'npm run dev', description: 'Dev server' }), T0)
  t.shells.listed('S', [entry(SH, 'shell')], T0 + 3000)
  assert.equal(shellOf(t, 'S', SH).category, 'process')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 1, monitorsRunning: undefined })
  t.take()
  t.shells.listed('S', [entry(SH, 'monitor')], T0 + 5000)
  const sent = t.take()
  assert.equal(sent.length, 1, 'sent once')
  assert.equal(sent[0]!.category, 'monitor')
  assert.equal(sent[0]!.progress, 'in_flight')
  assert.equal(t.timers.length, 0, 'at once, not batched')
  assert.equal(shellOf(t, 'S', SH).category, 'monitor')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 1, monitorsRunning: 1 })
  // A later "shell" entry never turns it back.
  t.shells.listed('S', [entry(SH, 'shell')], T0 + 7000)
  assert.equal(shellOf(t, 'S', SH).category, 'monitor')
  assert.equal(t.take().length, 0)
})

test('CHANGE-1: a shell ended by a guess, then listed as "monitor": runs again as a monitor, sent once', () => {
  const t = makeHost()
  t.shells.started('S', start(SH), T0)
  t.shells.listed('S', [], T0 + 3000)
  assert.equal(shellOf(t, 'S', SH).progress, 'finished')
  t.take()
  t.shells.listed('S', [entry(SH, 'monitor')], T0 + 4000)
  const sent = t.take()
  assert.equal(sent.length, 1)
  assert.deepEqual([sent[0]!.progress, sent[0]!.category], ['in_flight', 'monitor'])
})

test("CHANGE-1: a \"monitor\" entry naming a command ended by Claude Code's word: it stays ended", () => {
  const t = makeHost()
  t.shells.started('S', monitorStart(), T0)
  t.shells.stopped('S', MON, T0 + 100)
  t.take()
  t.shells.listed('S', [entry(MON, 'monitor')], T0 + 4000)
  assert.equal(shellOf(t, 'S', MON).progress, 'halted')
  assert.equal(t.take().length, 0)
})

test('CHANGE-1: an entry of type "agent" or with no type is still passed over: the command ends done', () => {
  for (const type of ['agent', undefined, 'Monitor', 'monitors', 7]) {
    const t = makeHost()
    t.shells.started('S', monitorStart(), T0)
    t.shells.started('S', start(SH), T0)
    t.shells.listed('S', [entry(MON, type), entry(SH, type)], T0 + 3000)
    for (const id of [MON, SH]) {
      const s = shellOf(t, 'S', id)
      assert.equal(s.progress, 'finished', `type ${String(type)}: ${id}`)
      assert.equal(s.closeTime, T0 + 3000)
    }
    assert.equal(t.shells.running('S'), 0)
    assert.equal(t.counts.length, 0, 'never above 0, so never published')
    // And an unknown id under such an entry is not added.
    t.shells.listed('S', [entry('bfresh', type)], T0 + 4000)
    assert.equal(t.shells.list('S').some(x => x.ref === 'bfresh'), false)
  }
})

test('CHANGE-1: a "monitor" entry whose status ended or is not understood is not named', () => {
  const t = makeHost()
  t.shells.started('S', monitorStart(), T0)
  t.shells.listed('S', [entry(MON, 'monitor', 'completed'), entry('bx1', 'monitor', 'weird'), entry('bad id', 'monitor')], T0 + 3000)
  assert.equal(shellOf(t, 'S', MON).progress, 'finished')
  assert.deepEqual(t.shells.list('S').map(x => x.ref), [MON])
})

for (const type of ['monitor', 'shell']) {
  test(`CHANGE-1: a Monitor named as "${type}", then not named: ends as SPEC.md says`, () => {
    const t = makeHost()
    t.shells.started('S', monitorStart(), T0)
    t.shells.listed('S', [entry(MON, type)], T0 + 3000)
    assert.equal(shellOf(t, 'S', MON).progress, 'in_flight')
    t.shells.listed('S', [], T0 + 9000)
    const s = shellOf(t, 'S', MON)
    assert.equal(s.progress, 'finished')
    assert.equal(s.closeTime, T0 + 9000)
    assert.equal(s.category, 'monitor')
    assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: undefined, monitorsRunning: undefined })
  })

  test(`CHANGE-1: a Monitor named as "${type}", then not named: its output file's end wins`, () => {
    const { dir, cleanup } = tempDir()
    try {
      const t = makeHost()
      const output = writeOutput(dir, MON, 'ERROR one\n', T0)
      t.shells.started('S', { ...monitorStart(), output }, T0)
      t.shells.listed('S', [entry(MON, type)], T0 + 3000)
      writeOutput(dir, MON, 'ERROR one\n[killed]\n', T0 + 5000)
      t.shells.listed('S', [], T0 + 9000)
      const s = shellOf(t, 'S', MON)
      assert.equal(s.progress, 'halted')
      assert.equal(s.closeTime, T0 + 5000)
    } finally {
      cleanup()
    }
  })
}

test('CHANGE-1: a new command from a "monitor" entry: a carried kind from another session wins', () => {
  const t = makeHost({ OLD: 'working', NEW: 'working', OLD2: 'working', NEW2: 'working' })
  // Carried shell: the carried kind wins over the entry.
  t.shells.started('OLD', start('bcarry1'), T0 - 60_000)
  t.shells.listed('NEW', [entry('bcarry1', 'monitor')], T0)
  assert.equal(shellOf(t, 'NEW', 'bcarry1').category, 'process')
  assert.equal(shellOf(t, 'NEW', 'bcarry1').launchTime, T0 - 60_000)
  // Carried monitor, named as "shell" (older Claude Code): still a monitor.
  t.shells.started('OLD2', start('bcarry2', { monitor: true, until: Infinity }), T0 - 60_000)
  t.shells.listed('NEW2', [entry('bcarry2', 'shell')], T0)
  assert.equal(shellOf(t, 'NEW2', 'bcarry2').category, 'monitor')
  assert.deepEqual(t.counts.at(-1), { sessionId: 'NEW2', counts: { shellsRunning: 1, monitorsRunning: 1 } })
})

test('CHANGE-1: a later started() of a command first learned from a "monitor" entry keeps it a monitor', () => {
  const t = makeHost()
  t.shells.listed('S', [entry('blate', 'monitor')], T0)
  t.shells.started('S', start('blate', { monitor: false, until: 0 }), T0 - 1000)
  const s = shellOf(t, 'S', 'blate')
  assert.equal(s.category, 'monitor')
  assert.equal(s.launchTime, T0 - 1000)
})
