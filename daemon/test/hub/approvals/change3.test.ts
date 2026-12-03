// Change 3: the settled message's no is `refuse` ({t:"approval.resolved"}.decision deny -> refuse).

import { describe, it, beforeEach, afterEach, mock } from 'node:test'
import assert from 'node:assert/strict'
import { openApprovals, ABSENT_MS, type Approvals } from '../../../src/hub/approvals/approvals.ts'
import { standIn, toolAsk, S1, CODEX, type StandIn } from './host.ts'

const T0 = 1_800_000_000_000
let h: StandIn
let ap: Approvals
beforeEach(() => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: T0 })
  h = standIn()
  ap = openApprovals(h)
})
afterEach(() => { mock.timers.reset() })

describe('change 3: a settled ask’s no is refuse', () => {
  it('change 3: a refusal and a timeout that says no each settle with verdict "refuse"; the event’s resolution is still deny and timeout', async () => {
    // the person's no
    const refused = ap.requestApproval(toolAsk(), null)
    const r = ap.pendingIdsOf(S1)[0]!
    assert.equal(ap.answerApproval(r, { verdict: 'refuse' }, 'phone'), true)
    assert.deepEqual(await refused, { verdict: 'refuse' })
    assert.deepEqual(h.broadcasts('permit.settled'), [{ topic: 'permit.settled', ref: r, chatRef: S1, verdict: 'refuse', actor: 'handset' }])
    assert.equal(h.eventOf(S1, `a:${r}`)!.resolution, 'deny')

    // the timeout that says no (Codex's default rule)
    h.clear()
    const timed = ap.requestApproval(toolAsk({ chatRef: CODEX, function: 'shell', toolArgs: { command: 'ls' } }), null)
    const t = ap.pendingIdsOf(CODEX)[0]!
    mock.timers.tick(ABSENT_MS)
    assert.deepEqual(await timed, { verdict: 'timed_out' })
    assert.deepEqual(h.broadcasts('permit.settled'), [{ topic: 'permit.settled', ref: t, chatRef: CODEX, verdict: 'refuse', actor: 'timed_out' }])
    assert.equal(h.eventOf(CODEX, `a:${t}`)!.resolution, 'timeout')

    // the old word is gone from the settled message
    for (const b of h.broadcasts('permit.settled')) assert.notEqual(b.verdict, 'deny')
  })
})
