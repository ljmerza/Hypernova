// Change 5: a model's own limit reaches clients as `llm_capped`, and the refusals that said `not_available`
// say `cannot_carry_on`. Inside the server (blocks, records, the switch's results, logs) the words stay.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Stoppage, SessionFacts } from '../../../src/resume/contract.ts'
import { addSession, block, entry, fakeTty, HOUR, makeHost, MIN, open, rec, rejects, SUB, T0 } from './helpers.ts'

function one(t: Parameters<typeof makeHost>[0], e: Stoppage | null, s: Partial<SessionFacts> = {}) {
  const h = makeHost(t, { stored: e ? [e] : [] })
  const session = addSession(h, { id: 's1', ...s })
  const tr = open(h)
  return { h, tr, session }
}

test('change 5: a model’s limit reaches clients as llm_capped', (t) => {
  // no record: the host's block as it is
  {
    const b = block('model', { resetsAt: T0 + HOUR })
    const { tr, session } = one(t, null, { blocked: b })
    assert.deepEqual(tr.blockForClients(session), { cause: 'llm_capped', content: b.text, refillTime: T0 + HOUR, wakeTime: null, pickUp: null })
  }
  // a record made from a model block (subscription, SDK): the record keeps the server's own word
  {
    const h = makeHost(t, {})
    const b = block('model', { resetsAt: T0 + HOUR })
    const session = addSession(h, { id: 's1', providerId: SUB, blocked: b })
    h.sdk.add('s1')
    const tr = open(h)
    tr.onBlockChange('s1', b, T0)
    const r = rec(h, 's1')!
    assert.equal(r.kind, 'model')
    assert.equal(r.state, 'off')
    assert.equal(r.why, 'no_reset')
    const out = tr.blockForClients(session)!
    assert.equal(out.cause, 'llm_capped')
    assert.equal(out.pickUp!.because, 'no_refill')
    assert.ok(!JSON.stringify(h.saves).includes('llm_capped'))
  }
  // a model record and no block any more
  {
    const e = entry({ sid: 's1', state: 'armed', at: T0 + MIN, resetsAt: T0, kind: 'model' })
    const { tr, session } = one(t, e, { blocked: null })
    assert.equal(tr.blockForClients(session)!.cause, 'llm_capped')
  }
})

test('change 5: the refusals that said not_available say cannot_carry_on (statuses and words unchanged)', async (t) => {
  // on, and it can't arm
  {
    const { tr } = one(t, entry({ sid: 's1', state: 'off', resetsAt: null }))
    await rejects(tr.setAutoContinue('s1', true), 409, 'cannot_carry_on', 'This session can’t carry on by itself from here.')
  }
  // off, and it can't cancel
  {
    const { h, tr } = one(t, entry({ sid: 's1', state: 'armed', by: 'claude', noticed: true, at: T0 + HOUR }), { term: null })
    h.terminalFor.set('s1', 'tty9')
    await rejects(tr.setAutoContinue('s1', false), 409, 'cannot_carry_on', 'This can only be stopped in the terminal on the Mac mini.')
  }
  // Claude Code's switch doesn't offer it: the switch's own word stays in the log
  {
    const { h, tr } = one(t, entry({ sid: 's1', by: 'claude', noticed: true, state: 'off', resetsAt: T0 + HOUR, at: T0 + HOUR }))
    const ft = fakeTty()
    ft.offerArm = false
    ft.offerCancel = false
    await rejects(tr.setAutoContinue('s1', true, ft), 409, 'cannot_carry_on', 'Claude Code doesn’t offer that for this limit.')
    assert.ok(h.logs.some((l) => l.includes('switch') && l.includes('not_available')))
  }
})
