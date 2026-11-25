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
