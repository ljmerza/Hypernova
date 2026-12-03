// Change 4: events keep the transcript reader's own names inside the server; the session state `error` is `broke`.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, parseOf } from './host.ts'
import type { Post } from '../../../src/hub/records/records.ts'

test('change 4: a reader\'s-names assistant event gives the session Claude\'s last words (latestWords as carried, inquiryWords from the event)', (t) => {
  fakeClock(t)
  const { s, recs } = setup()
  s.jobs.set('s1', 'job-1')
  const words = 'I set it up.\n\nShould I use Postgres or SQLite?'
  const events: Post[] = [
    { id: 'u1', kind: 'user', ts: 1, text: 'set it up' },
    { id: 'a1', kind: 'assistant', ts: 2, text: words },
  ]
  const r = recs.upsertSession('s1', { latestWords: words, inquiry: 'Which database?', parse: parseOf({ events }) })
  const v = recs.view(r)
  assert.equal(v.latestWords, words)
  assert.equal(v.inquiryWords, 'Should I use Postgres or SQLite?')

  // Without latestWords, the event alone gives the words: the reader's names are what is read.
  recs.upsertSession('s1', { latestWords: null })
  assert.equal(recs.view(r).inquiryWords, 'Should I use Postgres or SQLite?')

  // The same event in the wire's Event names is not the reader's: it isn't read (the question itself is shown).
  r.parse = parseOf({ events: [{ ref: 'a1', category: 'assistant', stamp: 2, content: words } as unknown as Post] })
  assert.equal(recs.view(r).inquiryWords, 'Which database?')
})

test('change 4: a running tool event in the reader\'s names sets the turn\'s currentTool', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  const ev: Post = { id: 'tu1', kind: 'tool', ts: T, name: 'Bash', status: 'running', toolUseId: 'tu1', input: { command: 'npm test' } }
  const r = recs.upsertSession('s1', { condition: 'busy', parse: parseOf({ events: [ev] }) })
  recs.refreshTurn(r)
  assert.deepEqual(r.round?.currentTool, { function: 'Bash', invocation: 'npm test', launchTime: T, inFlight: 1 })
  assert.deepEqual(recs.view(r).round?.currentTool, { function: 'Bash', invocation: 'npm test', launchTime: T, inFlight: 1 })

  // Done (the reader's `done`), it is no longer the step.
  ev.status = 'done'
  recs.refreshTurn(r)
  assert.equal(r.round?.currentTool, null)

  // The wire's words (`call`, `in_flight`) are not the reader's: not a step.
  r.parse = parseOf({ events: [{ ref: 'tu2', category: 'call', stamp: T, handle: 'Bash', progress: 'in_flight', toolArgs: { command: 'ls' } } as unknown as Post] })
  recs.refreshTurn(r)
  assert.equal(r.round?.currentTool, null)
})

test('change 4: the state `error` is `broke` on the record, in the view and in the message', (t) => {
  fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', { condition: 'busy', verb: 'Pondering' })
  recs.setState('s1', 'broke', 'oops')
  assert.equal(r.condition, 'broke')
  assert.equal(recs.view(r).condition, 'broke')
  assert.equal(sessionMsgs().at(-1).chat.condition, 'broke')
  assert.equal(r.roundLaunchTime, null, 'out of a turn')
  assert.ok(!('verb' in r), 'the working word goes with the turn')
  assert.ok(!JSON.stringify(sessionMsgs()).includes('"error"'))
})
