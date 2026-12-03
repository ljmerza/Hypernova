// Change 4: the contract types the account as it now comes. Behaviour is exactly as after Change 3.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { AccountFacts, Stoppage, ResumeHost, SessionFacts } from '../../../src/resume/contract.ts'
import { addSession, block, makeHost, MIN, open, rec, SEC, T0 } from './helpers.ts'

function one(t: Parameters<typeof makeHost>[0], e: Stoppage | null, s: Partial<SessionFacts> = {}) {
  const h = makeHost(t, { stored: e ? [e] : [] })
  const session = addSession(h, { id: 's1', ...s })
  const tr = open(h)
  return { h, tr, session }
}

test('change 4: AccountFacts is the new shape and the host hands it over without a cast', (t) => {
  const facts: AccountFacts = { condition: 'fine', beganTime: null, cap: { refillTime: null, onCredits: false } }
  const h = makeHost(t, {})
  h.acct = facts
  const host: ResumeHost = h
  assert.equal(host.account(), facts)
})

test('change 4: extra fields on the account are ignored', async (t) => {
  const { h, tr } = one(t, null)
  h.acct = { condition: 'signed_out', beganTime: T0 + MIN, cap: null }
  tr.onBlockChange('s1', block('logged_out'), T0)
  assert.equal(rec(h, 's1')!.login, true)
  h.acct = { condition: 'fine', beganTime: null, cap: null, plan: 'max', extra: { x: 1 } } as AccountFacts
  h.time = T0 + SEC
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'armed')
})

test('change 4: an account that throws or is not an object reads as unclear', async (t) => {
  const odd: Array<() => unknown> = [
    () => {
      throw new Error('account went away')
    },
    () => null,
    () => undefined,
    () => 'fine',
    () => 42,
  ]
  for (const give of odd) {
    const { h, tr } = one(t, null)
    h.acct = { condition: 'signed_out', beganTime: null, cap: null }
    tr.onBlockChange('s1', block('logged_out'), T0)
    assert.equal(rec(h, 's1')!.login, true)
    h.account = give as () => AccountFacts
    const saves = h.saves.length
    h.time = T0 + SEC
    await tr.check()
    assert.equal(h.saves.length, saves, String(give))
    assert.equal(rec(h, 's1')!.state, 'hidden', String(give))
  }
})
