// Which new session ids an isolated session's hook socket takes (docs/SECURITY-MODEL.md, "Isolated sessions", "The hook
// channel"): only one its own Claude Code moved to, by /clear or as a branch of an admitted one; a hook alone never.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { admits, noteEvent, type AdmitState } from '../../src/iso/admit.ts'

const OWN = '0f1e2d3c-4b5a-4968-8778-695a4b3c2d1e'
const NEW = '0f1e2d3c-4b5a-4968-8778-000000000001'
const OTHER = '0f1e2d3c-4b5a-4968-8778-000000000002'
const fresh = (): AdmitState => ({ clearedFrom: null })
const none = () => null

test('a bare hook for a new id is never taken, whatever it says', () => {
  const st = fresh()
  for (const ev of [{ hook_event_name: 'SessionStart', source: 'startup' }, { hook_event_name: 'SessionStart', source: 'clear' }, { hook_event_name: 'Stop' },
    { hook_event_name: 'UserPromptSubmit', parent_session_id: OWN }]) {
    assert.equal(admits(st, NEW, ev, { ids: new Set([OWN]), readChild: none, now: 1000 }), false, JSON.stringify(ev))
  }
})

test('/clear: an admitted id’s SessionEnd with reason clear lets the next SessionStart from clear in, once', () => {
  const st = fresh()
  const ids = new Set([OWN])
  noteEvent(st, OWN, { hook_event_name: 'SessionEnd', reason: 'clear' }, ids, 1000)
  assert.equal(admits(st, NEW, { hook_event_name: 'Stop' }, { ids, readChild: none, now: 1500 }), false, 'only its SessionStart')
  assert.equal(admits(st, NEW, { hook_event_name: 'SessionStart', source: 'startup' }, { ids, readChild: none, now: 1500 }), false, 'only from clear')
  assert.equal(admits(st, NEW, { hook_event_name: 'SessionStart', source: 'clear' }, { ids, readChild: none, now: 1500 }), true)
  assert.equal(admits(st, OTHER, { hook_event_name: 'SessionStart', source: 'clear' }, { ids, readChild: none, now: 1600 }), false, 'one successor per /clear')
})

test('/clear: too late, or said for an id that isn’t admitted, lets nothing in', () => {
  const st = fresh()
  const ids = new Set([OWN])
  noteEvent(st, OTHER, { hook_event_name: 'SessionEnd', reason: 'clear' }, ids, 1000)
  assert.equal(admits(st, NEW, { hook_event_name: 'SessionStart', source: 'clear' }, { ids, readChild: none, now: 1100 }), false)
  noteEvent(st, OWN, { hook_event_name: 'SessionEnd', reason: 'clear' }, ids, 1000)
  assert.equal(admits(st, NEW, { hook_event_name: 'SessionStart', source: 'clear' }, { ids, readChild: none, now: 1000 + 61_000 }), false)
  noteEvent(st, OWN, { hook_event_name: 'SessionEnd', reason: 'other' }, ids, 2000)
  assert.equal(st.clearedFrom, null)
})

test('a branch: Claude Code wrote the new id’s transcript in the run’s records, forked from an admitted id', () => {
  const st = fresh()
  const ids = new Set([OWN])
  const line = (o: object) => Buffer.from(`${JSON.stringify(o)}\n`)
  const forked = (from: string) => () => Buffer.concat([line({ type: 'user', sessionId: NEW, forkedFrom: { sessionId: from, messageUuid: 'u1' } }), line({ type: 'assistant', sessionId: NEW })])
  assert.equal(admits(st, NEW, { hook_event_name: 'SessionStart', source: 'resume' }, { ids, readChild: forked(OWN), now: 1 }), true)
  assert.equal(admits(st, NEW, { hook_event_name: 'SessionStart' }, { ids, readChild: forked(OTHER), now: 1 }), false, 'forked from one it doesn’t have')
  const wrongId = () => line({ type: 'user', sessionId: OTHER, forkedFrom: { sessionId: OWN } })
  assert.equal(admits(st, NEW, { hook_event_name: 'SessionStart' }, { ids, readChild: wrongId, now: 1 }), false, 'a line of another session')
  assert.equal(admits(st, NEW, { hook_event_name: 'SessionStart' }, { ids, readChild: () => Buffer.from('not json\n'), now: 1 }), false)
})
