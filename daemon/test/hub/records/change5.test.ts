// Change 5: a block's cause in the wire's words, every kind (logged_out → signed_out, model → llm_capped).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock } from './host.ts'

test('change 5: a block of each reader\'s kind sets heldUp.cause to the table\'s word, logged_out and model included', (t) => {
  fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', {})
  const words: Array<[string, string]> = [
    ['logged_out', 'signed_out'], ['model', 'llm_capped'],
    ['limit', 'cap_hit'], ['provider', 'backend'], ['no_credit', 'credit_out'], ['no_subscription', 'plan_absent'],
    ['on_hold', 'paused_now'], ['something_new', 'something_new'],
  ]
  for (const [kind, cause] of words) {
    recs.blockSession('s1', { kind, text: `blocked: ${kind}`, resetsAt: 7 })
    assert.deepEqual(r.heldUp, { cause, content: `blocked: ${kind}`, refillTime: 7, wakeTime: null }, `${kind} → ${cause}`)
    const sent = sessionMsgs().at(-1) as any
    assert.equal(sent.chat.heldUp.cause, cause, `the phone is sent ${cause} for ${kind}`)
    assert.equal(recs.view(r).heldUp!.cause, cause)
  }
})
