import '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { CONTINUE_PROMPTS, continuationKind, planEndedTitle, tidyLine } from '../../src/blockers/words.ts'

test('tidyLine: not a string is "", whitespace runs become one space, trimmed', () => {
  assert.equal(tidyLine(undefined), '')
  assert.equal(tidyLine(5), '')
  assert.equal(tidyLine('  a \n\t b  '), 'a b')
})

test('tidyLine: a JSON request_id fragment comes out, with its comma', () => {
  assert.equal(
    tidyLine('API Error: 500 {"type":"error","error":{"type":"api_error","message":"Internal"},"request_id":"req_011CXyZ987abc"}'),
    'API Error: 500 {"type":"error","error":{"type":"api_error","message":"Internal"}}',
  )
  assert.equal(tidyLine('{"a":1 , "request_id" : "req_abcdefgh"}'), '{"a":1}')
})

test('tidyLine: a "request id" phrase comes out with its separator and closing bracket', () => {
  assert.equal(tidyLine('Overloaded (request id: req_abc123)'), 'Overloaded')
  assert.equal(tidyLine('Overloaded [Request-ID: req_abc123] retrying'), 'Overloaded retrying')
  assert.equal(tidyLine('Overloaded · request_id=req_abc123 · try later'), 'Overloaded · try later')
  assert.equal(tidyLine('Overloaded · RequestId req_abc123'), 'Overloaded')
  assert.equal(tidyLine('Failed request id req_1'), 'Failed')
  assert.equal(tidyLine('Failed (see request id: req_abc123)'), 'Failed (see)') // the ")" closes "(see", not ours
})

test('tidyLine: a bare id word with 6 or more characters comes out; shorter stays', () => {
  assert.equal(tidyLine('failed req_0123456789 now'), 'failed now')
  assert.equal(tidyLine('failed req_abc now'), 'failed req_abc now')
  assert.equal(tidyLine('failed xreq_0123456789 now'), 'failed xreq_0123456789 now')
})

test('tidyLine: trailing "·" are removed', () => {
  assert.equal(tidyLine('x · y ·'), 'x · y')
  assert.equal(tidyLine('x · y · request id: req_abcdefg ·'), 'x · y')
  assert.equal(tidyLine('· ·'), '')
})

test('tidyLine: at most max characters, a longer text ends with …', () => {
  assert.equal(tidyLine('a'.repeat(200)), 'a'.repeat(200))
  assert.equal(tidyLine('a'.repeat(201)), 'a'.repeat(199) + '…')
  assert.equal(tidyLine('abcdef', 4), 'abc…')
})

test('CONTINUE_PROMPTS: the exact words', () => {
  assert.deepEqual(Object.keys(CONTINUE_PROMPTS), ['limitReset', 'rateLimitReset', 'byHand', 'afterLogin', 'afterLoginByHand'])
  assert.equal(CONTINUE_PROMPTS.limitReset, 'Your claude.ai usage limit has reset. Continue the task you were working on when the limit was reached; do not repeat work that is already complete.')
  assert.equal(CONTINUE_PROMPTS.afterLoginByHand, "You can carry on now: your Claude Code login is back. Continue the task you were working on when the login was lost. Any agents you started that failed because of it have stopped: continue them with SendMessage, or run them again if you can't; do not repeat work that is already complete.")
})

test('continuationKind compares the trimmed text whole', () => {
  assert.equal(continuationKind(CONTINUE_PROMPTS.afterLogin), 'login')
  assert.equal(continuationKind(`  ${CONTINUE_PROMPTS.afterLoginByHand}\n`), 'login_manual')
  assert.equal(continuationKind(CONTINUE_PROMPTS.limitReset), 'limit')
  assert.equal(continuationKind(CONTINUE_PROMPTS.rateLimitReset), 'limit')
  assert.equal(continuationKind(CONTINUE_PROMPTS.byHand), 'manual')
  assert.equal(continuationKind(CONTINUE_PROMPTS.byHand + ' more'), null)
  assert.equal(continuationKind('hello'), null)
})

test('planEndedTitle', () => {
  assert.equal(planEndedTitle('  Your Claude Code trial has ended'), true)
  assert.equal(planEndedTitle('your claude code TRIAL has ended. Upgrade'), true)
  assert.equal(planEndedTitle('Your Claude Code trial has endedx'), false)
  assert.equal(planEndedTitle('Your Claude Code trial ends soon'), false)
  assert.equal(planEndedTitle(''), false)
  assert.equal(planEndedTitle(null), false)
  assert.equal(planEndedTitle(undefined), false)
})
