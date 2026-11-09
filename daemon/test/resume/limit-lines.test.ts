import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readLimitLines } from '../../src/resume/limit-lines.ts'
import { readers, SCREEN_ARMED, SCREEN_CANCELLED, SCREEN_REARMED, SCREEN_BUSY, SCREEN_SLEPT_PREFILL, RULE } from './fakes.ts'

const read = (lines: string[]) => readLimitLines(lines, readers)

test('each armed phrase arms, with its time', () => {
  const cases: [string, string | null][] = [
    ['  ⎿  continuing automatically at 2am (Europe/Moscow) · esc to cancel', '2am (Europe/Moscow)'],
    ['  ⎿  Usage limit reached · continuing automatically at 2am (Europe/Moscow) · esc to cancel', '2am (Europe/Moscow)'],
    ['● Usage limit reached again · continuing automatically at 3:30pm (UTC) · esc to cancel', '3:30pm (UTC)'],
    ['  ⎿  Claude Code will continue automatically at 2am (Europe/Moscow). Keep this session open; it may still pause.', '2am (Europe/Moscow)'],
    ['USAGE LIMIT REACHED · CONTINUING AUTOMATICALLY at 5am', '5am'],
    ['continuing automatically 2am.', '2am'],
    ['continuing automatically', null],
    ['Claude Code will continue automatically.', null],
  ]
  for (const [line, time] of cases) {
    assert.deepEqual(read([line]), { armed: true, time, count: 1 }, line)
  }
})

test('each ended phrase ends', () => {
  for (const p of [
    'Automatic continue cancelled · /rate-limit-options to re-arm',
    'Automatic continue was turned off',
    'Automatic continue stopped',
    'Automatic continue did not run',
    'Usage limit reset · continuing automatically',
    'Usage limit available again',
    'Usage limit has reset · press enter to continue',
  ]) {
    const r = read(['  ⎿  continuing automatically at 2am', '  ⎿  ' + p.toLowerCase()])
    assert.deepEqual(r, { armed: false, time: null, count: 1 }, p)
  }
})

test('phrases must end on a word boundary and start the line', () => {
  assert.deepEqual(read(['continuing automaticallyx at 2am']), { armed: false, time: null, count: 0 })
  assert.deepEqual(read(['I said continuing automatically at 2am']), { armed: false, time: null, count: 0 })
  assert.deepEqual(read(['continuing automatically at 2am', 'Usage limit resets soon']), { armed: true, time: '2am', count: 1 })
  assert.deepEqual(read(['continuing automatically at 2am', 'Automatic continue cancelledness']), { armed: true, time: '2am', count: 1 })
})

test('newest wins, and armed lines are counted', () => {
  assert.deepEqual(read(SCREEN_ARMED.split('\n')), { armed: true, time: '2am (Europe/Moscow)', count: 1 })
  assert.deepEqual(read(SCREEN_CANCELLED.split('\n')), { armed: false, time: null, count: 1 })
  assert.deepEqual(read(SCREEN_REARMED.split('\n')), { armed: true, time: '2am (Europe/Moscow)', count: 2 })
  assert.deepEqual(read(SCREEN_BUSY.split('\n')), { armed: false, time: null, count: 0 })
  assert.deepEqual(read(SCREEN_SLEPT_PREFILL.split('\n')), { armed: false, time: null, count: 1 })
})

test('only lines above the input box count when one is drawn', () => {
  const lines = ['hello', RULE, '❯ continuing automatically at 9am', RULE, 'continuing automatically at 9am']
  assert.deepEqual(read(lines), { armed: false, time: null, count: 0 })
})

test('with no box drawn every line counts', () => {
  const lines = ['hello', 'continuing automatically at 9am · esc', 'footer']
  assert.deepEqual(read(lines), { armed: true, time: '9am', count: 1 })
})
