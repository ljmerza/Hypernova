// Change 2: events keep the transcript reader's names inside the server; the verdict `session` is `chat`.

import { describe, it, beforeEach, afterEach, mock } from 'node:test'
import assert from 'node:assert/strict'
import { openApprovals, type Approvals, type Answer } from '../../../src/hub/approvals/approvals.ts'
import { standIn, toolAsk, S1, S2, track, flush, type StandIn } from './host.ts'

const T0 = 1_800_000_000_000
let h: StandIn
let ap: Approvals
beforeEach(() => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: T0 })
  h = standIn()
  ap = openApprovals(h)
})
afterEach(() => { mock.timers.reset() })

describe('change 2: the reader’s event names and the chat verdict', () => {
  it('change 2: an approval’s card event is made in the reader’s names and gets resolution "allow" when allowed', () => {
    h.events.set(S1, new Map([['tu-1', { id: 'tu-1', kind: 'tool', ts: T0 - 9, name: 'Bash', status: 'running' }]]))
    ap.requestApproval(toolAsk(), 'tu-1')
    const id = ap.pendingIdsOf(S1)[0]!
    const card = { id: `a:${id}`, kind: 'approval', ts: T0, approvalId: id, summary: 'Run npm test', resolution: null }
    assert.deepEqual(h.callsOf('putEvent'), [[S1, card]])
    for (const k of ['ref', 'category', 'stamp', 'permitRef', 'gist', 'settledAs']) assert.ok(!(k in h.eventOf(S1, `a:${id}`)!), `wire key ${k}`)

    mock.timers.tick(5_000)
    h.clear()
    assert.equal(ap.answerApproval(id, { verdict: 'allow' }, 'phone'), true)
    assert.deepEqual(h.eventOf(S1, `a:${id}`), { ...card, resolution: 'allow' })
    assert.deepEqual(h.callsOf('emitEvent'), [[S1, `a:${id}`, { ...card, resolution: 'allow' }]])
    // the tool call is found by the reader's kind and its ts moves
    assert.equal(h.eventOf(S1, 'tu-1')!.ts, T0 + 5_000)
  })

  it('change 2: the verdict chat allows the tool for the rest of the session', async () => {
    const first = ap.requestApproval(toolAsk({ function: 'WebSearch', toolArgs: { query: 'a' } }), null)
    const second = ap.requestApproval(toolAsk({ function: 'WebSearch', toolArgs: { query: 'b' }, workerRef: 'ag' }), null)
    const other = track(ap.requestApproval(toolAsk({ chatRef: S2, function: 'WebSearch', toolArgs: { query: 'c' } }), null))
    const ans: Answer = { verdict: 'chat' }
    assert.equal(ap.answerApproval(ap.pendingIdsOf(S1)[0]!, ans, 'phone'), true)
    assert.deepEqual(await first, ans)
    assert.deepEqual(await second, ans)
    assert.equal(ap.allowedForSession(S1, 'WebSearch'), true)
    assert.deepEqual(ap.sessionAllowedTools(S1), ['WebSearch'])
    assert.deepEqual(h.broadcasts('permit.settled').map(b => b.verdict), ['grant', 'grant'])

    h.clear()
    assert.deepEqual(await ap.requestApproval(toolAsk({ function: 'WebSearch', toolArgs: { query: 'd' } }), null), { verdict: 'chat' })
    assert.deepEqual(h.logs, [`approval not asked in ${S1.slice(0, 8)}: WebSearch allowed for the session`])
    assert.equal(h.callsOf('putEvent').length, 0)
    await flush()
    assert.equal(other.done, false, 'no other session')
  })
})
