// A block in the server's words becomes a session's heldUp in the wire's (own-names.ts, the Session.blocked.kind rows):
// every kind, a model's own limit (llm_capped, batch wire-last) included, and back again.
import { test } from 'node:test'
import assert from 'node:assert/strict'

const { heldUpOf, blockOf, nameKeptIn } = await import('../src/own-names.ts')

const WORDS: Record<string, string> = {
  limit: 'cap_hit', model: 'llm_capped', logged_out: 'signed_out', provider: 'backend', no_credit: 'credit_out',
  no_subscription: 'plan_absent', on_hold: 'paused_now', signed_in: 'signed_in',
}

test('each kind of block is its heldUp cause, and comes back as the same kind', () => {
  for (const [kind, cause] of Object.entries(WORDS)) {
    const h = heldUpOf({ kind, text: 'stopped', resetsAt: null, autoResumeAt: null })
    assert.equal(h?.cause, cause, kind)
    assert.equal(blockOf(h)?.kind, kind, cause)
  }
})

test('a Codex rename says where its name is kept: codex stays, hypernova is this_app (batch wire-last)', () => {
  assert.equal(nameKeptIn('codex'), 'codex')
  assert.equal(nameKeptIn('hypernova'), 'this_app')
})
