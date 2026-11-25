// A tool call's progress as the chat reads it (posts.ts; the wire rename, batch T2, 2026-11-25): running, done and
// failed each in the word the app compares (in_flight, finished, broke), and back again for a notice made in them.
import { test } from 'node:test'
import assert from 'node:assert/strict'

const { postIn, postOut } = await import('../src/posts.ts')

const call = (status: string) => ({ id: 'c1', kind: 'tool', ts: 1, name: 'Bash', input: { command: 'false' }, status })

test('a call that failed reads broke, as the app draws a failed call; running and done as before', () => {
  assert.equal((postOut(call('error')) as Record<string, unknown>).progress, 'broke')
  assert.equal((postOut(call('running')) as Record<string, unknown>).progress, 'in_flight')
  assert.equal((postOut(call('done')) as Record<string, unknown>).progress, 'finished')
  assert.equal((postOut(call('error')) as Record<string, unknown>).category, 'call')
})

test('a failed call in the wire’s words comes back in the reader’s', () => {
  assert.equal((postIn(postOut(call('error'))) as Record<string, unknown>).status, 'error')
})

// Batch wire-last: an ask answered in the terminal, an error notice and a notice's block in the wire's words.
const ask = (resolution: string) => ({ id: 'a:1', kind: 'approval', ts: 1, approvalId: '1', summary: 'Bash: ls', resolution })
const notice = (tone: string, blocker?: string) => ({ id: 'n1', kind: 'notice', ts: 1, text: 'stopped', tone, ...(blocker ? { blocker } : {}) })

test('an ask answered in the terminal is settledAs tty', () => {
  assert.equal((postOut(ask('terminal')) as Record<string, unknown>).settledAs, 'tty')
  assert.equal((postIn(postOut(ask('terminal'))) as Record<string, unknown>).resolution, 'terminal')
})

test('an error notice’s mood is broke, and comes back as error', () => {
  assert.equal((postOut(notice('error')) as Record<string, unknown>).mood, 'broke')
  assert.equal((postIn(postOut(notice('error'))) as Record<string, unknown>).tone, 'error')
})

test('a notice’s holdup is in the Session.blocked words', () => {
  const words: Record<string, string> = {
    limit: 'cap_hit', model: 'llm_capped', no_credit: 'credit_out', logged_out: 'signed_out',
    no_subscription: 'plan_absent', on_hold: 'paused_now', provider: 'backend', signed_in: 'signed_in',
  }
  for (const [reader, wire] of Object.entries(words)) {
    assert.equal((postOut(notice('alert', reader)) as Record<string, unknown>).holdup, wire, reader)
  }
})
