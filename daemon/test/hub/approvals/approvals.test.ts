// The contract: opening, answering, closing, the close table, state, log lines, session allows.

import { describe, it, beforeEach, afterEach, mock } from 'node:test'
import assert from 'node:assert/strict'
import {
  openApprovals, AWAY_MS, AWAY_MESSAGE, SESSION_TOOLS, HANDED_BACK, type Approvals,
} from '../../../src/hub/approvals/approvals.ts'
import { standIn, toolAsk, questionAsk, planAsk, flush, track, S1, S2, CODEX, type StandIn } from './host.ts'

const T0 = 1_700_000_000_000
let h: StandIn
let ap: Approvals
beforeEach(() => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: T0 })
  h = standIn()
  ap = openApprovals(h)
})
afterEach(() => { mock.timers.reset() })

const s8 = (s: string): string => s.slice(0, 8)
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

describe('constants', () => {
  it('have the exact values', () => {
    assert.equal(AWAY_MS, 600_000)
    assert.equal(AWAY_MESSAGE, "The user didn't respond within 10 minutes and is probably away from their phone. Don't retry or work around this. Stop here and wait until they come back.")
    assert.deepEqual([...SESSION_TOOLS], ['WebFetch', 'WebSearch', 'Read', 'Glob', 'Grep', 'LS'])
    assert.deepEqual({ ...HANDED_BACK }, {
      terminal: 'Still waiting for your answer: the question is now in the session’s terminal. Open the terminal to answer it.',
      card: 'Still waiting for your answer below.',
    })
  })
})

describe('opening', () => {
  it('builds the approval from the ask with what this module adds', () => {
    ap.requestApproval(toolAsk({
      canAlways: true, alwaysRules: ['Bash(npm test *)'], alwaysScope: 'project',
      why: { kind: 'k', text: 't', source: 's' }, agentId: 'ag', agentLabel: 'Explore', reason: 'r',
    }), 'tu-1')
    const a = ap.pendingApprovals()[0]!
    assert.match(a.id, UUID)
    assert.deepEqual(a, {
      id: a.id, sessionId: S1, createdAt: T0, expiresAt: T0 + AWAY_MS, autoDeny: false,
      kind: 'tool', toolName: 'Bash', summary: 'Run npm test', input: { command: 'npm test' }, reason: 'r',
      canAlways: true, alwaysRules: ['Bash(npm test *)'], alwaysScope: 'project',
      why: { kind: 'k', text: 't', source: 's' }, canSession: false, questions: null, plan: null,
      agentId: 'ag', agentLabel: 'Explore',
    })
  })

  it('defaults: agent null, alwaysRules/alwaysScope only with canAlways, why only for a tool ask', () => {
    ap.requestApproval(toolAsk({ canAlways: false, alwaysRules: ['X'], alwaysScope: 'session' }), null)
    ap.requestApproval(toolAsk({ canAlways: true }), null)
    ap.requestApproval(questionAsk({ why: { kind: 'k', text: 't', source: 's' } }), null)
    ap.requestApproval(planAsk({ why: { kind: 'k', text: 't', source: 's' } }), null)
    const [a, b, q, p] = ap.pendingApprovals()
    assert.deepEqual([a!.alwaysRules, a!.alwaysScope, a!.agentId, a!.agentLabel, a!.why], [[], null, null, null, null])
    assert.deepEqual([b!.alwaysRules, b!.alwaysScope], [[], null])
    assert.equal(q!.why, null)
    assert.equal(p!.why, null)
    assert.notEqual(a!.id, b!.id)
  })

  it('the default away rule: deny for Codex, terminal otherwise (also for a session not held)', () => {
    ap.requestApproval(toolAsk({ sessionId: CODEX }), null)
    ap.requestApproval(toolAsk(), null)
    ap.requestApproval(toolAsk({ sessionId: 'ffffffff-0000-4000-8000-000000000000' }), null)
    assert.deepEqual(ap.pendingApprovals().map(a => a.autoDeny), [true, false, false])
  })

  it('in order: log, event, state (the session already lists it), broadcast', () => {
    let listed: string[] = []
    h.onSetState = (s) => { listed = ap.pendingIdsOf(s) }
    ap.requestApproval(toolAsk(), 'tu-1')
    const a = ap.pendingApprovals()[0]!
    assert.deepEqual(h.calls.map(c => c.fn), ['takeRetryGrant', 'log', 'putEvent', 'setState', 'broadcast'])
    assert.deepEqual(listed, [a.id])
    assert.deepEqual(h.callsOf('putEvent')[0], [S1, { id: `a:${a.id}`, kind: 'approval', ts: T0, approvalId: a.id, summary: 'Run npm test', resolution: null }])
    assert.deepEqual(h.callsOf('setState')[0], [S1, 'needs_you', 'Run npm test'])
    assert.deepEqual(h.callsOf('broadcast')[0], [{ t: 'approval', approval: a }])
  })

  it('opening calls nothing on the host', () => {
    h.clear()
    openApprovals(h)
    assert.equal(h.calls.length, 0)
  })

  it('a hang-up before opening closes it at once as hung_up, after the broadcast', async () => {
    const c = new AbortController(); c.abort()
    const p = ap.requestApproval(toolAsk(), null, c.signal)
    assert.deepEqual(await p, { decision: 'terminal' })
    const fns = h.calls.map(c => c.fn)
    assert.ok(fns.indexOf('broadcast') < fns.lastIndexOf('log'))
    assert.match(h.logs.at(-1)!, /: hung_up, unknown, after 0s$/)
    assert.equal(ap.hasPending(S1), false)
  })

  it('a hang-up after opening closes it as hung_up', async () => {
    const c = new AbortController()
    const p = ap.requestApproval(toolAsk(), null, c.signal)
    mock.timers.tick(4_600)
    c.abort()
    assert.deepEqual(await p, { decision: 'terminal' })
    assert.match(h.logs.at(-1)!, /: hung_up, unknown, after 5s$/)
  })

  it('a hang-up after it was answered does nothing', async () => {
    const c = new AbortController()
    const p = ap.requestApproval(toolAsk(), null, c.signal)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'deny' }, 'phone')
    const n = h.calls.length
    c.abort()
    assert.deepEqual(await p, { decision: 'deny' })
    assert.equal(h.calls.length, n)
  })

  it('the timer is cleared when it closes', () => {
    ap.requestApproval(toolAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    const n = h.calls.length
    mock.timers.tick(AWAY_MS * 2)
    assert.equal(h.calls.length, n)
  })
})

describe('the close table', () => {
  const cases: [string, () => void, string, string, string][] = [
    ['allow', () => ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone'), 'allow', 'allow', 'phone'],
    ['always', () => ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'always', always: { scope: 'project', rules: null } }, 'mac'), 'allow', 'allow', 'mac'],
    ['session', () => ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'session' }, 'phone'), 'allow', 'allow', 'phone'],
    ['deny', () => ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'deny' }, 'phone'), 'deny', 'deny', 'phone'],
    ['settled elsewhere', () => ap.resolveSession(S1), 'unknown', 'terminal', 'terminal'],
  ]
  for (const [name, act, decision, resolution, by] of cases) {
    it(`${name}: broadcast ${decision} by ${by}, event ${resolution}`, () => {
      ap.requestApproval(toolAsk({ toolName: 'Read', input: { file_path: '/a' } }), null)
      const id = ap.pendingIdsOf(S1)[0]!
      h.clear()
      act()
      assert.deepEqual(h.broadcasts(), [{ t: 'approval.resolved', id, sessionId: S1, decision, by }])
      assert.equal(h.eventOf(S1, `a:${id}`)!.resolution, resolution)
      assert.deepEqual(h.callsOf('emitEvent').map(a => [a[0], a[1], (a[2] as any).resolution]), [[S1, `a:${id}`, resolution]])
    })
  }
  it('timed out, rule terminal: broadcast unknown by timeout, event terminal', () => {
    ap.requestApproval(toolAsk(), null, undefined, 'terminal')
    const id = ap.pendingIdsOf(S1)[0]!
    mock.timers.tick(AWAY_MS)
    assert.deepEqual(h.broadcasts('approval.resolved'), [{ t: 'approval.resolved', id, sessionId: S1, decision: 'unknown', by: 'timeout' }])
    assert.equal(h.eventOf(S1, `a:${id}`)!.resolution, 'terminal')
  })
  it('timed out, rule deny: broadcast deny by timeout, event timeout', () => {
    ap.requestApproval(toolAsk(), null, undefined, 'deny')
    const id = ap.pendingIdsOf(S1)[0]!
    mock.timers.tick(AWAY_MS)
    assert.deepEqual(h.broadcasts('approval.resolved'), [{ t: 'approval.resolved', id, sessionId: S1, decision: 'deny', by: 'timeout' }])
    assert.equal(h.eventOf(S1, `a:${id}`)!.resolution, 'timeout')
  })
  it('an event the session no longer holds is not emitted, the broadcast still goes', () => {
    ap.requestApproval(toolAsk(), null)
    const id = ap.pendingIdsOf(S1)[0]!
    h.events.get(S1)!.delete(`a:${id}`)
    ap.answerApproval(id, { decision: 'allow' }, 'phone')
    assert.equal(h.callsOf('emitEvent').length, 0)
    assert.equal(h.broadcasts('approval.resolved').length, 1)
  })
})

describe('each how in the closed log line', () => {
  const line = (how: string, decision: string, n = 0): RegExp => new RegExp(`^approval closed [0-9a-f]{8} in ${s8(S1)}: ${how}, ${decision}, after ${n}s$`)
  it('phone and mac', () => {
    ap.requestApproval(toolAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    assert.match(h.logs.at(-1)!, line('phone', 'allow'))
    ap.requestApproval(toolAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'deny' }, 'mac')
    assert.match(h.logs.at(-1)!, line('mac', 'deny'))
    ap.requestApproval(toolAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'always', always: { scope: 'everywhere', rules: null } }, 'mac')
    assert.match(h.logs.at(-1)!, line('mac', 'always'))
    ap.requestApproval(toolAsk({ toolName: 'Grep', input: {} }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'session' }, 'phone')
    assert.match(h.logs.at(-1)!, line('phone', 'session'))
  })
  it('timeout_handed_back and timeout_denied, after 600s', () => {
    ap.requestApproval(toolAsk(), null)
    mock.timers.tick(AWAY_MS)
    assert.match(h.logs.at(-1)!, line('timeout_handed_back', 'timeout', 600))
    ap.requestApproval(toolAsk(), null, undefined, 'deny')
    mock.timers.tick(AWAY_MS)
    assert.match(h.logs.at(-1)!, line('timeout_denied', 'timeout', 600))
  })
  it('dialog_closed, tool_ran, hung_up, and what resolveSession was given', () => {
    ap.requestApproval(toolAsk(), 'tu-1')
    mock.timers.tick(2_500)
    ap.resolveByToolUse('tu-1')
    assert.match(h.logs.at(-1)!, line('tool_ran', 'unknown', 3))
    for (const why of ['turn_moved_on', 'session_ended', 'removed', 'moved_on', 'rewound']) {
      ap.requestApproval(toolAsk(), null)
      ap.resolveSession(S1, false, why)
      assert.match(h.logs.at(-1)!, line(why, 'unknown'))
    }
    ap.requestApproval(toolAsk(), null)
    ap.resolveSession(S1)
    assert.match(h.logs.at(-1)!, line('moved_on', 'unknown'))
  })
  it('the opened and not-asked lines', async () => {
    ap.requestApproval(toolAsk(), 'tu-1')
    ap.requestApproval(toolAsk({ agentId: 'ag' }), null)
    ap.requestApproval(questionAsk(), null)
    ap.requestApproval(planAsk({ agentId: 'ag' }), 'tu-2')
    const ids = ap.pendingIdsOf(S1).map(s8)
    assert.deepEqual(h.logs, [
      `approval opened ${ids[0]} in ${s8(S1)}: tool Bash, main agent, call paired`,
      `approval opened ${ids[1]} in ${s8(S1)}: tool Bash, an agent, call not paired`,
      `approval opened ${ids[2]} in ${s8(S1)}: question, main agent, call not paired`,
      `approval opened ${ids[3]} in ${s8(S1)}: plan, an agent, call paired`,
    ])
    h.clear()
    h.grants.push({ sessionId: S1, tool: 'Bash', input: { command: 'npm test' } })
    assert.deepEqual(await ap.requestApproval(toolAsk(), null), { decision: 'allow' })
    assert.deepEqual(h.logs, [`approval not asked in ${s8(S1)}: Bash allowed by Allow & retry`])
    assert.deepEqual(h.calls.map(c => c.fn), ['takeRetryGrant', 'log'])
  })
})

describe('closing', () => {
  it('the tool event’s ts moves to the close', () => {
    h.events.set(S1, new Map([['tu-1', { id: 'tu-1', kind: 'tool', ts: T0 - 5 }], ['tu-x', { id: 'tu-x', kind: 'text', ts: T0 - 5 }]]))
    ap.requestApproval(toolAsk(), 'tu-1')
    ap.requestApproval(toolAsk(), 'tu-x')
    mock.timers.tick(42_000)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    assert.equal(h.eventOf(S1, 'tu-1')!.ts, T0 + 42_000)
    assert.equal(h.eventOf(S1, 'tu-x')!.ts, T0 - 5, 'only a tool event')
  })

  it('after the last closes: working, with its current activity', () => {
    ap.requestApproval(toolAsk(), null)
    h.clear()
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    assert.deepEqual(h.callsOf('setState'), [[S1, 'working', 'Run npm test']])
    assert.equal(h.callsOf('upsertSession').length, 0)
  })

  it('after the last closes: idle when the main agent is idle and agents run in the background', () => {
    h.idle.add(S1); h.background.add(S1)
    ap.requestApproval(toolAsk({ agentId: 'ag' }), null)
    h.clear()
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'deny' }, 'phone')
    assert.deepEqual(h.callsOf('setState'), [[S1, 'idle', 'Run npm test']])
  })

  it('main idle alone, or background alone, is working', () => {
    h.idle.add(S1)
    ap.requestApproval(toolAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    h.idle.clear(); h.background.add(S1)
    ap.requestApproval(toolAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    assert.deepEqual(h.callsOf('setState').filter(a => a[1] !== 'needs_you').map(a => a[1]), ['working', 'working'])
  })

  it('others still open: upsertSession(s, {}), no state change', () => {
    ap.requestApproval(toolAsk(), null)
    ap.requestApproval(toolAsk(), null)
    h.clear()
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    assert.deepEqual(h.callsOf('upsertSession'), [[S1, {}]])
    assert.equal(h.callsOf('setState').length, 0)
  })

  it('the last closes but the session is no longer needs_you: upsertSession(s, {})', () => {
    ap.requestApproval(toolAsk(), null)
    h.sessions.get(S1)!.state = 'working'
    h.clear()
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    assert.deepEqual(h.callsOf('upsertSession'), [[S1, {}]])
    assert.equal(h.callsOf('setState').length, 0)
  })

  it('a session not held: no state, no upsert', () => {
    const gone = 'ffffffff-0000-4000-8000-000000000000'
    ap.requestApproval(toolAsk({ sessionId: gone }), null)
    h.clear()
    ap.resolveSession(gone, false, 'removed')
    assert.equal(h.callsOf('setState').length + h.callsOf('upsertSession').length, 0)
  })

  it('the steps run in order: log, event, broadcast, state, then the promise', async () => {
    const order: string[] = []
    const p = ap.requestApproval(toolAsk(), null)
    p.then(() => order.push('resolved'))
    h.clear()
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow' }, 'phone')
    order.push(...h.calls.map(c => c.fn))
    await flush()
    assert.deepEqual(order, ['log', 'emitEvent', 'broadcast', 'setState', 'resolved'])
  })

  it('answering twice: the second is false and does nothing', async () => {
    const p = ap.requestApproval(toolAsk(), null)
    const id = ap.pendingIdsOf(S1)[0]!
    assert.equal(ap.answerApproval(id, { decision: 'deny', message: 'no' }, 'phone'), true)
    const n = h.calls.length
    assert.equal(ap.answerApproval(id, { decision: 'allow' }, 'mac'), false)
    assert.equal(ap.answerApproval(id, { decision: 'session' }, 'mac'), false)
    assert.equal(h.calls.length, n)
    assert.deepEqual(await p, { decision: 'deny', message: 'no' })
    assert.equal(ap.answerApproval('nope', { decision: 'allow' }, 'phone'), false)
  })

  it('a question’s answers go to the hook as given', async () => {
    const p = ap.requestApproval(questionAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'allow', answers: { 'a or b': 'a' } }, 'phone')
    assert.deepEqual(await p, { decision: 'allow', answers: { 'a or b': 'a' } })
  })

  it('resolveByToolUse closes every open approval with that call, in every session', async () => {
    ap.requestApproval(toolAsk(), 'tu-1')
    ap.requestApproval(toolAsk({ sessionId: S2 }), 'tu-1')
    ap.requestApproval(toolAsk(), 'tu-2')
    ap.resolveByToolUse('tu-1')
    assert.equal(ap.pendingApprovals().length, 1)
    ap.resolveByToolUse('tu-nothing')
    assert.equal(ap.pendingApprovals().length, 1)
  })
})

describe('answering', () => {
  it('Always for the session with edited rules: written with ruleString', async () => {
    const p = ap.requestApproval(toolAsk({ canAlways: true, alwaysRules: ['Bash(npm test)'] }), null)
    const ans = { decision: 'always' as const, always: { scope: 'session' as const, rules: [{ toolName: 'Bash', ruleContent: 'npm *' }, { toolName: 'Read' }] } }
    assert.equal(ap.answerApproval(ap.pendingIdsOf(S1)[0]!, ans, 'phone'), true)
    assert.deepEqual(ap.sessionAlwaysRules(S1), ['Bash(npm *)', 'Read'])
    assert.deepEqual(await p, ans)
    assert.equal(ap.allowedForSession(S1, 'Bash'), false)
  })

  it('Always for the session without edited rules: the approval’s alwaysRules', () => {
    ap.requestApproval(toolAsk({ canAlways: true, alwaysRules: ['Bash(npm test)'] }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'always', always: { scope: 'session', rules: null } }, 'phone')
    ap.requestApproval(toolAsk({ canAlways: true, alwaysRules: ['Bash(ls)'] }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'always', always: { scope: 'session', rules: [] } }, 'phone')
    assert.deepEqual(ap.sessionAlwaysRules(S1), ['Bash(npm test)', 'Bash(ls)'])
    assert.deepEqual(ap.sessionAlwaysRules(S2), [])
  })

  it('Always for a project, or on an approval not open, remembers nothing for the session', () => {
    ap.requestApproval(toolAsk({ canAlways: true, alwaysRules: ['Bash(npm test)'] }), null)
    const id = ap.pendingIdsOf(S1)[0]!
    ap.answerApproval(id, { decision: 'always', always: { scope: 'project', rules: null } }, 'phone')
    assert.equal(ap.answerApproval(id, { decision: 'always', always: { scope: 'session', rules: null } }, 'phone'), false)
    assert.deepEqual(ap.sessionAlwaysRules(S1), [])
  })

  it('"session" without canSession is taken as allow', async () => {
    const p = ap.requestApproval(toolAsk({ toolName: 'Bash' }), null)
    const p2 = track(ap.requestApproval(toolAsk({ toolName: 'Bash' }), null))
    const id = ap.pendingIdsOf(S1)[0]!
    h.clear()
    assert.equal(ap.answerApproval(id, { decision: 'session' }, 'phone'), true)
    assert.deepEqual(await p, { decision: 'allow' })
    assert.match(h.logs[0]!, /: phone, allow, after 0s$/)
    await flush()
    assert.equal(p2.done, false)
    assert.deepEqual(ap.sessionAllowedTools(S1), [])
  })
})

describe('allowed for the session', () => {
  it('lists are copies', () => {
    ap.requestApproval(toolAsk({ toolName: 'Read', input: {} }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'session' }, 'phone')
    ap.sessionAllowedTools(S1).push('Bash')
    ap.sessionAlwaysRules(S1).push('Bash')
    assert.deepEqual(ap.sessionAllowedTools(S1), ['Read'])
    assert.deepEqual(ap.sessionAlwaysRules(S1), [])
  })

  it('forgetSessionAllowed forgets both', () => {
    ap.requestApproval(toolAsk({ toolName: 'Read', input: {} }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'session' }, 'phone')
    ap.requestApproval(toolAsk({ canAlways: true, alwaysRules: ['Bash(x)'] }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'always', always: { scope: 'session', rules: null } }, 'phone')
    ap.forgetSessionAllowed(S1)
    assert.deepEqual([ap.sessionAllowedTools(S1), ap.sessionAlwaysRules(S1), ap.allowedForSession(S1, 'Read')], [[], [], false])
  })

  it('carryAllowed: the copy takes over the tools and session rules, the original forgets them', async () => {
    ap.requestApproval(toolAsk({ toolName: 'Read', input: {} }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'session' }, 'phone')
    ap.requestApproval(toolAsk({ canAlways: true, alwaysRules: ['Bash(x)'] }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { decision: 'always', always: { scope: 'session', rules: null } }, 'phone')
    ap.carryAllowed(S1, S2)
    assert.deepEqual(ap.sessionAllowedTools(S2), ['Read'])
    assert.deepEqual(ap.sessionAlwaysRules(S2), ['Bash(x)'])
    assert.deepEqual(ap.sessionAllowedTools(S1), [])
    assert.deepEqual(ap.sessionAlwaysRules(S1), [])
    assert.deepEqual(await ap.requestApproval(toolAsk({ sessionId: S2, toolName: 'Read', input: {} }), null), { decision: 'session' })
    ap.carryAllowed(S1, S2) // nothing to carry: the copy keeps its own
    assert.deepEqual(ap.sessionAllowedTools(S2), ['Read'])
  })

  it('sessionRule’s shape', () => {
    assert.deepEqual(ap.sessionRule('WebFetch'), [{ type: 'addRules', rules: [{ toolName: 'WebFetch' }], behavior: 'allow', destination: 'session' }])
  })
})

describe('the lists', () => {
  it('pendingApprovals in open order, pendingIdsOf per session, hasPending, hasPairedDevice', () => {
    ap.requestApproval(toolAsk(), null)
    ap.requestApproval(toolAsk({ sessionId: S2 }), null)
    ap.requestApproval(questionAsk(), null)
    const all = ap.pendingApprovals()
    assert.deepEqual(all.map(a => a.sessionId), [S1, S2, S1])
    assert.deepEqual(ap.pendingIdsOf(S1), [all[0]!.id, all[2]!.id])
    assert.deepEqual(ap.pendingIdsOf(S2), [all[1]!.id])
    assert.equal(ap.hasPending(CODEX), false)
    assert.equal(ap.hasPairedDevice(), false)
    h.devices = 2
    assert.equal(ap.hasPairedDevice(), true)
  })

  it('each openApprovals is independent', () => {
    const other = openApprovals(h)
    ap.requestApproval(toolAsk(), null)
    assert.equal(other.hasPending(S1), false)
  })
})
