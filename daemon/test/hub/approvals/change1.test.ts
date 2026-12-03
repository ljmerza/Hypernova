// Change 1: the wire's new names (wire/mapping.tsv). Shapes as in wire/after/ws-approval.json,
// ws-approval-resolved.json. (Events went back to the transcript reader's names in Change 2.)

import { describe, it, beforeEach, afterEach, mock } from 'node:test'
import assert from 'node:assert/strict'
import { openApprovals, ABSENT_MS, type Approvals } from '../../../src/hub/approvals/approvals.ts'
import { standIn, toolAsk, questionAsk, planAsk, S1, CODEX, type StandIn } from './host.ts'

const T0 = 1_800_000_000_000
let h: StandIn
let ap: Approvals
beforeEach(() => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: T0 })
  h = standIn()
  ap = openApprovals(h)
})
afterEach(() => { mock.timers.reset() })

// The keys of wire/after/ws-approval.json's permit, sorted.
const PERMIT_KEYS = [
  'alwaysRules', 'alwaysScope', 'autoDeny', 'because', 'canForChat', 'canRemember', 'category', 'cause', 'chatRef',
  'function', 'gist', 'inquiries', 'lapseTime', 'madeTime', 'proposal', 'ref', 'toolArgs', 'workerCaption', 'workerRef',
]
const OLD_KEYS = [
  'id', 'sessionId', 'createdAt', 'expiresAt', 'kind', 'toolName', 'summary', 'input', 'reason', 'canAlways', 'why',
  'canSession', 'questions', 'plan', 'agentId', 'agentLabel',
]

describe('change 1: the wire’s new names', () => {
  it('change 1: an approval as pendingApprovals() gives it has exactly the new keys, and the new kind words', () => {
    ap.requestApproval(toolAsk({
      canRemember: true, alwaysRules: ['Bash(npm test *)'], alwaysScope: 'project',
      because: { category: 'safety', content: 'own checks', policy: 'Bash(npm test *)', comesFrom: 'this_app' },
    }), 'tu-1')
    ap.requestApproval(questionAsk(), null)
    ap.requestApproval(planAsk(), null)
    const all = ap.pendingApprovals()
    for (const a of all) {
      assert.deepEqual(Object.keys(a).sort(), PERMIT_KEYS)
      for (const k of OLD_KEYS) assert.ok(!(k in a), `old key ${k}`)
    }
    assert.deepEqual(all.map(a => a.category), ['call', 'inquiry', 'proposal'])
    assert.deepEqual(all[0]!.because, { category: 'safety', content: 'own checks', policy: 'Bash(npm test *)', comesFrom: 'this_app' })
    // a tool call's input is Claude Code's own: passed through with its own keys
    assert.deepEqual(all[0]!.toolArgs, { command: 'npm test' })
  })

  it('change 1: the two messages have the new shapes: topic, the new tags, keys and verdict words', () => {
    ap.requestApproval(toolAsk(), null)
    const a = ap.pendingApprovals()[0]!
    const opened = h.broadcasts()[0]!
    assert.deepEqual(Object.keys(opened).sort(), ['permit', 'topic'])
    assert.deepEqual(opened, { topic: 'permit.opened', permit: a })

    const settled = (act: () => void, ask = toolAsk()): Record<string, unknown> => {
      ap.requestApproval(ask, null)
      const id = ap.pendingIdsOf(ask.chatRef).at(-1)!
      h.clear()
      act()
      const msgs = h.broadcasts('permit.settled')
      assert.equal(msgs.length, 1)
      assert.deepEqual(Object.keys(msgs[0]!).sort(), ['actor', 'chatRef', 'ref', 'topic', 'verdict'])
      assert.equal(msgs[0]!.ref, id)
      assert.equal(msgs[0]!.chatRef, ask.chatRef)
      return { verdict: msgs[0]!.verdict, actor: msgs[0]!.actor }
    }
    const last = (): string => ap.pendingApprovals().at(-1)!.ref
    ap.answerApproval(a.ref, { verdict: 'allow' }, 'phone')
    assert.deepEqual(settled(() => ap.answerApproval(last(), { verdict: 'allow' }, 'phone')), { verdict: 'grant', actor: 'handset' })
    assert.deepEqual(settled(() => ap.answerApproval(last(), { verdict: 'refuse' }, 'mac')), { verdict: 'refuse', actor: 'computer' })
    assert.deepEqual(settled(() => ap.resolveSession(S1)), { verdict: 'unclear', actor: 'tty' })
    assert.deepEqual(settled(() => mock.timers.tick(ABSENT_MS)), { verdict: 'unclear', actor: 'timed_out' })
    assert.deepEqual(settled(() => mock.timers.tick(ABSENT_MS), toolAsk({ chatRef: CODEX })), { verdict: 'refuse', actor: 'timed_out' })
  })

  it('change 1 (moved by change 2): the events it makes keep the reader’s names: the approval card, its resolution words, the notice', () => {
    ap.requestApproval(toolAsk(), null)
    const id = ap.pendingIdsOf(S1)[0]!
    assert.deepEqual(h.callsOf('putEvent')[0], [S1, { id: `a:${id}`, kind: 'approval', ts: T0, approvalId: id, summary: 'Run npm test', resolution: null }])
    const words: string[] = []
    const settle = (act: () => void, ask = toolAsk()): void => {
      ap.requestApproval(ask, null)
      const i = ap.pendingIdsOf(ask.chatRef).at(-1)!
      act()
      words.push(h.eventOf(ask.chatRef, `a:${i}`)!.resolution as string)
    }
    ap.answerApproval(id, { verdict: 'remember', always: { scope: 'project', rules: null } }, 'phone')
    words.push(h.eventOf(S1, `a:${id}`)!.resolution as string)
    settle(() => ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'refuse' }, 'phone'))
    settle(() => mock.timers.tick(ABSENT_MS), toolAsk({ chatRef: CODEX }))
    settle(() => mock.timers.tick(ABSENT_MS))
    assert.deepEqual(words, ['allow', 'deny', 'timeout', 'terminal'])
    const notice = h.callsOf('putEvent').map(c => c[1] as Record<string, unknown>).find(e => e.kind === 'notice')!
    assert.deepEqual(Object.keys(notice).sort(), ['id', 'kind', 'text', 'tone', 'ts'])
    assert.equal(notice.tone, 'info')
  })

  it('change 1: the session record is read and written with the Session names', () => {
    h.sessions.get(S1)!.busyWith = 'Bash: npm test'
    ap.requestApproval(toolAsk(), null)
    assert.deepEqual(h.callsOf('setState').at(-1), [S1, 'your_turn', 'Run npm test'])
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'allow' }, 'phone')
    assert.deepEqual(h.callsOf('setState').at(-1), [S1, 'busy', 'Run npm test'])
    ap.requestApproval(toolAsk({ chatRef: CODEX }), null)
    assert.equal(ap.pendingApprovals()[0]!.autoDeny, true, 'engine "codex" is read')
    mock.timers.tick(ABSENT_MS)
    assert.ok(h.callsOf('upsertSession').some(([s, p]) => s === CODEX && (p as Record<string, unknown>).pausedAway === true))
  })

  it('change 1: an answer given with the new verdict words is taken as before (allow, refuse, remember, chat)', async () => {
    const pAllow = ap.requestApproval(toolAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'allow', responses: { q: 'a' } }, 'phone')
    assert.deepEqual(await pAllow, { verdict: 'allow', responses: { q: 'a' } })

    const pRefuse = ap.requestApproval(toolAsk(), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'refuse', sentence: 'not now' }, 'phone')
    assert.deepEqual(await pRefuse, { verdict: 'refuse', sentence: 'not now' })

    const pRemember = ap.requestApproval(toolAsk({ canRemember: true, alwaysRules: ['Bash(npm test)'] }), null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'remember', always: { scope: 'session', rules: null } }, 'phone')
    assert.deepEqual(await pRemember, { verdict: 'remember', always: { scope: 'session', rules: null } })
    assert.deepEqual(ap.sessionAlwaysRules(S1), ['Bash(npm test)'])

    const pSession = ap.requestApproval(toolAsk({ function: 'Grep', toolArgs: {} }), null)
    const pOther = ap.requestApproval(toolAsk({ function: 'Grep', toolArgs: { pattern: 'x' } }), null)
    assert.equal(ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'chat' }, 'phone'), true)
    assert.deepEqual(await pSession, { verdict: 'chat' })
    assert.deepEqual(await pOther, { verdict: 'chat' })
    assert.equal(ap.allowedForSession(S1, 'Grep'), true)
    assert.deepEqual(await ap.requestApproval(toolAsk({ function: 'Grep', toolArgs: {} }), null), { verdict: 'chat' })

    // the log keeps its old words (it is not the wire)
    const closed = h.logs.filter(l => l.startsWith('approval closed')).map(l => l.split(', ')[1])
    assert.deepEqual(closed, ['allow', 'deny', 'always', 'session', 'session'])
  })
})
