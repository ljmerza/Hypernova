import '../hooks-support/home.ts'
process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readLimitLine, stripTerminalTail } from '../../src/blockers/limit-lines.ts'

const AT = Date.UTC(2026, 10, 9, 15, 0)

test('stripTerminalTail removes one trailing terminal piece of each kind, in order', () => {
  assert.equal(stripTerminalTail('  Limit · esc to cancel '), 'Limit')
  assert.equal(stripTerminalTail('Limit · /rate-limit-options to re-arm'), 'Limit')
  assert.equal(stripTerminalTail('Limit · /rate-limit-options to try again'), 'Limit')
  assert.equal(stripTerminalTail('Limit (/rate-limit-options to change this)'), 'Limit')
  assert.equal(stripTerminalTail('Stopped; /rate-limit-options can arm it again.'), 'Stopped')
  assert.equal(stripTerminalTail('Stopped /rate-limit-options can arm it again'), 'Stopped')
  assert.equal(stripTerminalTail('Ready · press enter to continue'), 'Ready')
  assert.equal(stripTerminalTail('Ready · send a prompt to continue'), 'Ready')
  assert.equal(stripTerminalTail('A · press enter to continue · esc to cancel'), 'A')
  assert.equal(stripTerminalTail('A · esc to cancel · esc to cancel'), 'A · esc to cancel')
  assert.equal(stripTerminalTail('Nothing to strip'), 'Nothing to strip')
})

test('readLimitLine: reset', () => {
  assert.deepEqual(readLimitLine('Usage limit reset · press enter to continue', AT), { kind: 'reset', text: 'Usage limit reset' })
  assert.deepEqual(readLimitLine('Usage limit available again', AT), { kind: 'reset', text: 'Usage limit available again' })
  assert.equal(readLimitLine('Usage limit resetting', AT), null)
})

test('readLimitLine: armed, "continuing automatically"', () => {
  assert.deepEqual(readLimitLine('Usage limit reached · continuing automatically at 5pm · esc to cancel', AT),
    { kind: 'armed', autoResumeAt: Date.UTC(2026, 10, 9, 17, 0), text: 'Usage limit reached · continuing automatically at 5pm' })
  assert.deepEqual(readLimitLine('Usage limit reached again · continuing automatically 4:30pm', AT),
    { kind: 'armed', autoResumeAt: Date.UTC(2026, 10, 9, 16, 30), text: 'Usage limit reached again · continuing automatically 4:30pm' })
  assert.deepEqual(readLimitLine('Continuing automatically at soon', AT), { kind: 'armed', autoResumeAt: null, text: 'Continuing automatically at soon' })
})

test('readLimitLine: armed, "Claude Code will continue automatically"', () => {
  assert.deepEqual(
    readLimitLine('Claude Code will continue automatically at 5pm. Keep this session open and your computer awake.', AT),
    { kind: 'armed', autoResumeAt: Date.UTC(2026, 10, 9, 17, 0), text: 'Claude Code will continue automatically at 5pm.' },
  )
  assert.deepEqual(readLimitLine('Claude Code will continue automatically 5 p.m. Other words', AT),
    { kind: 'armed', autoResumeAt: Date.UTC(2026, 10, 9, 17, 0), text: 'Claude Code will continue automatically 5 p.m. Other words' })
  assert.deepEqual(readLimitLine('Claude Code will continue automatically at Nov 10, 9am.', AT),
    { kind: 'armed', autoResumeAt: Date.UTC(2026, 10, 10, 9, 0), text: 'Claude Code will continue automatically at Nov 10, 9am.' })
})

test('readLimitLine: off, cancelled, ready', () => {
  assert.deepEqual(readLimitLine('Automatic continue cancelled · Claude Code exited', AT), { kind: 'off', why: 'exited', text: 'Automatic continue cancelled · Claude Code exited' })
  assert.deepEqual(readLimitLine('Automatic continue cancelled; /rate-limit-options can arm it again.', AT), { kind: 'cancelled', text: 'Automatic continue cancelled' })
  assert.deepEqual(readLimitLine('Automatic continue was turned off in settings', AT), { kind: 'off', why: 'setting', text: 'Automatic continue was turned off in settings' })
  assert.deepEqual(readLimitLine('Automatic continue stopped after repeated limits', AT), { kind: 'off', why: 'repeated', text: 'Automatic continue stopped after repeated limits' })
  assert.deepEqual(readLimitLine('Automatic continue stopped: the reset is too far away · /rate-limit-options to re-arm', AT),
    { kind: 'off', why: 'far', text: 'Automatic continue stopped: the reset is too far away' })
  assert.deepEqual(readLimitLine('Usage limit has reset · press enter to continue', AT), { kind: 'ready', why: 'slept', text: 'Usage limit has reset' })
  assert.deepEqual(readLimitLine('Automatic continue did not run · send a prompt to continue', AT), { kind: 'ready', why: 'dropped', text: 'Automatic continue did not run' })
  assert.equal(readLimitLine('Something else', AT), null)
  assert.equal(readLimitLine('usage limit reset', AT), null) // case-sensitive
})

test('limit lines: long adversarial input is fast', () => {
  const t0 = performance.now()
  for (const s of [
    'Claude Code will continue automatically at ' + 'x'.repeat(200_000),
    'Continuing automatically at ' + ' '.repeat(200_000) + 'x',
    'x' + ' (/rate-limit-options to '.repeat(10_000),
    'x' + '; /rate-limit-options can arm it again'.repeat(5_000),
  ]) {
    readLimitLine(s, AT)
    stripTerminalTail(s)
  }
  assert.ok(performance.now() - t0 < 1000)
})
