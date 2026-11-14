// Model and effort from the transcript, the status line and a phone.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, parseOf } from './host.ts'

test('sameModel: both non-empty, equal ignoring case and a trailing [1m]', () => {
  const { recs } = setup()
  assert.equal(recs.sameModel('claude-opus-4', 'Claude-Opus-4'), true)
  assert.equal(recs.sameModel('claude-opus-4[1m]', 'claude-opus-4'), true)
  assert.equal(recs.sameModel('claude-opus-4', 'CLAUDE-OPUS-4[1M]'), true)
  assert.equal(recs.sameModel('a', 'b'), false)
  assert.equal(recs.sameModel('', ''), false)
  assert.equal(recs.sameModel(null, null), false)
  assert.equal(recs.sameModel(undefined, 'x'), false)
  assert.equal(recs.sameModel('x[1m]x', 'xx'), false, 'only a trailing one')
})

test('modelFromTranscript: only news changes the model', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  assert.equal(recs.modelFromTranscript(r, null), null)
  assert.equal(recs.modelFromTranscript(r, 'opus'), 'opus', 'news, and the record has none')
  assert.equal(recs.modelFromTranscript(r, 'opus'), 'opus', 'same as last but the record has no model: still returned')
  recs.upsertSession('s1', { model: 'opus' })
  assert.equal(recs.modelFromTranscript(r, 'opus'), null, 'not news')
  // The phone switched the model; the transcript still says opus: no change back.
  recs.upsertSession('s1', { model: 'sonnet' })
  assert.equal(recs.modelFromTranscript(r, 'opus'), null)
  // The transcript says something new.
  assert.equal(recs.modelFromTranscript(r, 'haiku'), 'haiku')
  recs.upsertSession('s1', { model: 'Haiku[1m]' })
  assert.equal(recs.modelFromTranscript(r, 'sonnet'), 'sonnet')
  assert.equal(recs.modelFromTranscript(r, 'HAIKU'), null, 'news, but the same model as the record\'s')
})

test('noteStatusModel: sets a different model; ignores blanks, non-strings, unknown ids and repeats', () => {
  const { recs } = setup()
  recs.noteStatusModel('nope', 'opus', 1)
  assert.equal(recs.getSession('nope'), undefined)
  const r = recs.upsertSession('s1', { model: 'sonnet' })
  recs.noteStatusModel('s1', '  ', 1)
  recs.noteStatusModel('s1', 42, 1)
  assert.equal(r.model, 'sonnet')
  recs.noteStatusModel('s1', 'opus', 1)
  assert.equal(r.model, 'opus')
  recs.upsertSession('s1', { model: 'sonnet' })
  recs.noteStatusModel('s1', 'opus', 2)
  assert.equal(r.model, 'sonnet', 'the same as the status line said before: nothing more')
  recs.noteStatusModel('s1', 'SONNET', 3)
  assert.equal(r.model, 'sonnet', 'sameModel and no [1m]: no change')
})

test('noteStatusModel: a [1m] status line sets the 1M window replies never carry', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { model: 'claude-opus-4' })
  recs.noteStatusModel('s1', 'claude-opus-4[1M]', 1)
  assert.equal(r.model, 'claude-opus-4[1M]')
  recs.noteStatusModel('s1', 'claude-opus-4[1M]', 2)
  assert.equal(r.model, 'claude-opus-4[1M]')
})

test('noteStatusModel: a status line older than the transcript\'s model is ignored', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { model: 'sonnet', parse: parseOf({ modelAt: 1000 }) })
  recs.noteStatusModel('s1', 'opus', 999)
  assert.equal(r.model, 'sonnet')
  recs.noteStatusModel('s1', 'haiku', 1000)
  assert.equal(r.model, 'haiku')
})

test('noteStatusEffort: sets a valid level; a phone\'s newer setting wins over an older status line', () => {
  const { recs } = setup()
  recs.noteStatusEffort('nope', 'high', 1)
  const r = recs.upsertSession('s1', {})
  for (const bad of ['H', 'x', 'High', 'a'.repeat(17), 'hi gh', 3, null]) recs.noteStatusEffort('s1', bad, 1)
  assert.equal(r.effort, null)
  recs.noteStatusEffort('s1', 'high', 1)
  assert.equal(r.effort, 'high')
  recs.noteStatusEffort('s1', 'a'.repeat(16), 1)
  assert.equal(r.effort, 'a'.repeat(16))
  recs.upsertSession('s1', { effort: 'low' })   // the phone set it
  recs.noteEffortSet('s1', 5000)
  recs.noteStatusEffort('s1', 'max', 4999)
  assert.equal(r.effort, 'low', 'a status line from before the phone\'s setting')
  recs.noteStatusEffort('s1', 'max', 5000)
  assert.equal(r.effort, 'max')
})

test('noteEffortSet defaults to now', (t) => {
  t.mock.method(Date, 'now', () => 7000)
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  recs.noteEffortSet('s1')
  recs.noteStatusEffort('s1', 'high', 6999)
  assert.equal(r.effort, null)
  recs.noteStatusEffort('s1', 'high', 7000)
  assert.equal(r.effort, 'high')
})

test('noteStatusEffort: never for Codex, and nothing when it already says so', () => {
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('c', { agent: 'codex' })
  recs.noteStatusEffort('c', 'high', 1)
  assert.equal(r.effort, null)
  recs.upsertSession('s1', { effort: 'high' })
  const n = sessionMsgs().length
  recs.noteStatusEffort('s1', 'high', 1)
  assert.equal(sessionMsgs().length, n)
})
