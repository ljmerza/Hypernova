// Change 4: who settled an ask, and a verdict that is neither yes nor no, in the wire's words
// ({t:"approval.resolved"}.decision unknown -> unclear; .by mac -> computer, terminal -> tty, timeout -> timed_out).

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

describe('change 4: the settled message’s actor and unclear verdict', () => {
  it('change 4: the computer, the terminal and each kind of timeout settle with the new actor and verdict words; the event’s resolution is still allow, terminal, timeout and terminal', async () => {
    // an answer given at the computer
    const atComputer = ap.requestApproval(toolAsk(), null)
    const c = ap.pendingIdsOf(S1)[0]!
    h.clear()
    assert.equal(ap.answerApproval(c, { verdict: 'allow' }, 'mac'), true)
    assert.deepEqual(await atComputer, { verdict: 'allow' })
    assert.deepEqual(h.broadcasts('permit.settled'), [{ topic: 'permit.settled', ref: c, chatRef: S1, verdict: 'grant', actor: 'computer' }])
    assert.equal(h.eventOf(S1, `a:${c}`)!.resolution, 'allow')

    // an ask settled in the terminal
    const inTerminal = ap.requestApproval(toolAsk(), 'tu-1')
    const t = ap.pendingIdsOf(S1)[0]!
    h.clear()
    ap.resolveByToolUse('tu-1')
    assert.deepEqual(await inTerminal, { verdict: 'terminal' })
    assert.deepEqual(h.broadcasts('permit.settled'), [{ topic: 'permit.settled', ref: t, chatRef: S1, verdict: 'unclear', actor: 'tty' }])
    assert.equal(h.eventOf(S1, `a:${t}`)!.resolution, 'terminal')

    // a timeout that says no (Codex)
    const refused = ap.requestApproval(toolAsk({ chatRef: CODEX, function: 'shell', toolArgs: { command: 'ls' } }), null)
    const d = ap.pendingIdsOf(CODEX)[0]!
    h.clear()
    mock.timers.tick(ABSENT_MS)
    assert.deepEqual(await refused, { verdict: 'timed_out' })
    assert.deepEqual(h.broadcasts('permit.settled'), [{ topic: 'permit.settled', ref: d, chatRef: CODEX, verdict: 'refuse', actor: 'timed_out' }])
    assert.equal(h.eventOf(CODEX, `a:${d}`)!.resolution, 'timeout')

    // a timeout that hands the ask back (Claude Code)
    const handed = ap.requestApproval(toolAsk(), null)
    const b = ap.pendingIdsOf(S1)[0]!
    h.clear()
    mock.timers.tick(ABSENT_MS)
    assert.deepEqual(await handed, { verdict: 'timed_out' })
    assert.deepEqual(h.broadcasts('permit.settled'), [{ topic: 'permit.settled', ref: b, chatRef: S1, verdict: 'unclear', actor: 'timed_out' }])
    assert.equal(h.eventOf(S1, `a:${b}`)!.resolution, 'terminal')
  })

  it('change 4: a person’s answer that is neither yes nor no settles unclear; the old words are gone from the settled message', () => {
    ap.requestApproval(toolAsk(), null)
    const n = ap.pendingIdsOf(S1)[0]!
    ap.answerApproval(n, { verdict: 'terminal' }, 'mac')
    const last = h.broadcasts('permit.settled').at(-1)!
    assert.deepEqual(last, { topic: 'permit.settled', ref: n, chatRef: S1, verdict: 'unclear', actor: 'computer' })
    assert.equal(h.eventOf(S1, `a:${n}`)!.resolution, 'terminal')

    ap.requestApproval(toolAsk(), 'tu-2')
    ap.noteDialogOnScreen(S1, null)
    ap.resolveSession(S1)
    ap.requestApproval(toolAsk(), null)
    mock.timers.tick(ABSENT_MS)
    for (const m of h.broadcasts('permit.settled')) {
      assert.ok(!['unknown'].includes(m.verdict as string), String(m.verdict))
      assert.ok(!['mac', 'terminal', 'timeout'].includes(m.actor as string), String(m.actor))
    }
  })
})
