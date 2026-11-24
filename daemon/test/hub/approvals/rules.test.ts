// The rules that are the point of it, each proven by a test named for it.

import { describe, it, beforeEach, afterEach, mock } from 'node:test'
import assert from 'node:assert/strict'
import { openApprovals, AWAY_MS, HANDED_BACK, type Answer, type Approvals } from '../../../src/hub/approvals/approvals.ts'
import { standIn, toolAsk, questionAsk, planAsk, flush, track, S1, S2, CODEX, type StandIn } from './host.ts'

let h: StandIn
let ap: Approvals
beforeEach(() => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 1_700_000_000_000 })
  h = standIn()
  ap = openApprovals(h)
})
afterEach(() => { mock.timers.reset() })

const ALLOWS = new Set(['allow', 'remember', 'session'])

describe('an allow comes only from the person', () => {
  it('no way of settling without the person ever allows: settled elsewhere, hang-up, timeouts of every rule, tool ran, dialog closed', async () => {
    const results: Answer[] = []
    const keep = (p: Promise<Answer>): void => { p.then(a => results.push(a)) }

    // timeouts: terminal, deny, and a Codex default
    keep(ap.requestApproval(toolAsk(), 'tu-1'))
    keep(ap.requestApproval(toolAsk({ function: 'Read', toolArgs: { file_path: '/x' } }), null, undefined, 'deny'))
    keep(ap.requestApproval(toolAsk({ chatRef: CODEX }), null))
    mock.timers.tick(AWAY_MS)
    // hang-up before and after opening
    const pre = new AbortController(); pre.abort()
    keep(ap.requestApproval(toolAsk(), null, pre.signal))
    const post = new AbortController()
    keep(ap.requestApproval(toolAsk(), null, post.signal))
    post.abort()
    // tool ran
    keep(ap.requestApproval(toolAsk(), 'tu-ran'))
    ap.resolveByToolUse('tu-ran')
    // session moved on
    keep(ap.requestApproval(toolAsk({ chatRef: S2 }), null))
    keep(ap.requestApproval(questionAsk({ chatRef: S2 }), null))
    ap.resolveSession(S2, false, 'turn_moved_on')
    // dialog closed in the terminal
    keep(ap.requestApproval(toolAsk({ toolArgs: { command: 'make all' } }), null))
    ap.noteDialogOnScreen(S1, { command: 'make all' })
    ap.noteDialogOnScreen(S1, null)
    ap.noteDialogOnScreen(S1, null)
    await flush()

    assert.equal(results.length, 9)
    for (const r of results) assert.ok(!ALLOWS.has(r.verdict), `resolved ${r.verdict}`)
    for (const b of h.broadcasts('permit.settled')) assert.notEqual(b.verdict, 'grant')
    for (const [, evs] of h.events) for (const [, ev] of evs) assert.notEqual(ev.settledAs, 'grant')
    assert.equal(ap.pendingApprovals().length, 0)
  })

  it('the only not-asked allows are a tool allowed for the session by the person and an Allow & retry grant', async () => {
    // Without either, a tool ask opens and waits.
    const waiting = track(ap.requestApproval(toolAsk(), null))
    await flush()
    assert.equal(waiting.done, false)
    assert.equal(ap.pendingApprovals().length, 1)
    // A grant is used up once.
    h.grants.push({ sessionId: S1, tool: 'Bash', input: { command: 'npm test' } })
    assert.deepEqual(await ap.requestApproval(toolAsk(), null), { verdict: 'allow' })
    const again = track(ap.requestApproval(toolAsk(), null))
    await flush()
    assert.equal(again.done, false)
    // A question or plan is never not-asked, even with a grant or a session allow.
    h.grants.push({ sessionId: S1, tool: 'AskUserQuestion', input: {} })
    const q = track(ap.requestApproval(questionAsk(), null))
    await flush()
    assert.equal(q.done, false)
  })

  it('"session" on an ask that offers no "all this session" allows that one call only and remembers nothing', async () => {
    const p = ap.requestApproval(toolAsk(), null)
    const id = ap.pendingIdsOf(S1)[0]!
    assert.equal(ap.answerApproval(id, { verdict: 'session', sentence: 'm' }, 'phone'), true)
    assert.deepEqual(await p, { verdict: 'allow', sentence: 'm' })
    assert.equal(ap.allowedForSession(S1, 'Bash'), false)
  })
})

describe("Claude Code's ask is never denied by the server", () => {
  it('after 10 minutes it is handed back: no deny anywhere, no block, no pause, the hook gets "timed_out"', async () => {
    const p = track(ap.requestApproval(toolAsk(), 'tu-1'))
    const a = ap.pendingApprovals()[0]!
    assert.equal(a.autoDeny, false)
    assert.equal(a.lapseTime, a.madeTime + AWAY_MS)
    mock.timers.tick(AWAY_MS - 1)
    await flush()
    assert.equal(p.done, false)
    mock.timers.tick(1)
    await flush()
    assert.deepEqual(p.value, { verdict: 'timed_out' })
    assert.deepEqual(h.broadcasts('permit.settled'), [{ topic: 'permit.settled', ref: a.ref, chatRef: S1, verdict: 'unknown', actor: 'timeout' }])
    assert.equal(h.eventOf(S1, `a:${a.ref}`)!.settledAs, 'terminal')
    assert.equal(h.callsOf('noteBlocked').length, 0)
    assert.equal(h.callsOf('notice').length, 0)
    assert.ok(!h.callsOf('upsertSession').some(([, patch]) => 'pausedAway' in (patch as object)))
  })

  it('no settling path of a Claude Code session resolves the hook with deny', async () => {
    const results: Answer[] = []
    const keep = (p: Promise<Answer>): void => { p.then(a => results.push(a)) }
    keep(ap.requestApproval(toolAsk(), 'tu-1'))
    keep(ap.requestApproval(questionAsk(), null))
    keep(ap.requestApproval(planAsk({ workerRef: 'ag' }), null))
    mock.timers.tick(AWAY_MS)
    const c = new AbortController()
    keep(ap.requestApproval(toolAsk(), 'tu-2', c.signal))
    c.abort()
    keep(ap.requestApproval(toolAsk(), 'tu-3'))
    ap.resolveByToolUse('tu-3')
    keep(ap.requestApproval(toolAsk(), null))
    ap.resolveSession(S1)
    await flush()
    assert.equal(results.length, 6)
    for (const r of results) assert.ok(r.verdict === 'timed_out' || r.verdict === 'terminal', r.verdict)
    for (const b of h.broadcasts('permit.settled')) assert.equal(b.verdict, 'unknown')
  })
})

describe('rule 1: answered in the terminal’s own dialog closes the approval', () => {
  it('an approval answered in the terminal closes: seen, then two looks without it, closes dialog_closed by terminal, unknown', async () => {
    const p = track(ap.requestApproval(toolAsk({ toolArgs: { command: 'npm   run\n build' } }), 'tu-1'))
    const id = ap.pendingIdsOf(S1)[0]!
    ap.noteDialogOnScreen(S1, { command: 'npm run build' })
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), true, 'one look without it does not close')
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), false)
    await flush()
    assert.deepEqual(p.value, { verdict: 'terminal' })
    assert.deepEqual(h.broadcasts('permit.settled'), [{ topic: 'permit.settled', ref: id, chatRef: S1, verdict: 'unknown', actor: 'terminal' }])
    assert.match(h.logs.at(-1)!, /: dialog_closed, unknown, after 0s$/)
  })

  it('one look without it, then the dialog back, resets the count', () => {
    ap.requestApproval(toolAsk(), null)
    ap.noteDialogOnScreen(S1, { command: 'npm test' })
    ap.noteDialogOnScreen(S1, null)
    ap.noteDialogOnScreen(S1, { command: 'npm test' })
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), true)
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), false)
  })

  it('a dialog never seen does not close it', () => {
    ap.requestApproval(toolAsk(), null)
    for (let i = 0; i < 10; i++) ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), true)
  })

  it('a dialog for another command does not count as its', () => {
    ap.requestApproval(toolAsk(), null)
    for (let i = 0; i < 5; i++) ap.noteDialogOnScreen(S1, { command: 'rm -rf build' })
    assert.equal(ap.hasPending(S1), true)
    ap.noteDialogOnScreen(S1, { command: null })
    ap.noteDialogOnScreen(S1, { command: null })
    assert.equal(ap.hasPending(S1), true)
  })

  it('a dialog for another command, after its own, counts as a look without it', () => {
    const a = track(ap.requestApproval(toolAsk({ toolArgs: { command: 'npm test' } }), null))
    ap.requestApproval(toolAsk({ toolArgs: { command: 'npm run lint' } }), null)
    ap.noteDialogOnScreen(S1, { command: 'npm test' })
    ap.noteDialogOnScreen(S1, { command: 'npm run lint' })
    ap.noteDialogOnScreen(S1, { command: 'npm run lint' })
    assert.equal(ap.pendingApprovals().length, 1)
    assert.equal(ap.pendingApprovals()[0]!.toolArgs.command, 'npm run lint')
    void a
  })

  it('a long command cut with … on screen still matches', () => {
    const long = 'python3 scripts/migrate.py --database production --dry-run --verbose'
    ap.requestApproval(toolAsk({ toolArgs: { command: long } }), null)
    ap.noteDialogOnScreen(S1, { command: 'python3 scripts/migrate.py --data…' })
    ap.noteDialogOnScreen(S1, null)
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), false)
  })

  it('a cut shorter than 20 characters does not match', () => {
    ap.requestApproval(toolAsk({ toolArgs: { command: 'python3 scripts/migrate.py' } }), null)
    ap.noteDialogOnScreen(S1, { command: 'python3 scr…' })
    ap.noteDialogOnScreen(S1, null)
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), true)
  })

  it('an approval with no command matches only a dialog with none', () => {
    ap.requestApproval(toolAsk({ function: 'Edit', toolArgs: { file_path: '/a' } }), null)
    ap.noteDialogOnScreen(S1, { command: 'npm test' })
    ap.noteDialogOnScreen(S1, null)
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), true)
    ap.noteDialogOnScreen(S1, { command: null })
    ap.noteDialogOnScreen(S1, null)
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.hasPending(S1), false)
  })

  it('questions and plans are never closed by the dialog', () => {
    ap.requestApproval(questionAsk(), null)
    ap.requestApproval(planAsk(), null)
    ap.noteDialogOnScreen(S1, { command: null })
    ap.noteDialogOnScreen(S1, null)
    ap.noteDialogOnScreen(S1, null)
    assert.equal(ap.pendingApprovals().length, 2)
  })

  it('another session’s dialog does not touch it', () => {
    ap.requestApproval(toolAsk(), null)
    ap.noteDialogOnScreen(S1, { command: 'npm test' })
    ap.noteDialogOnScreen(S2, null)
    ap.noteDialogOnScreen(S2, null)
    assert.equal(ap.hasPending(S1), true)
  })
})

describe('rule 2: Claude Code’s ask is handed back after 10 minutes, one notice per session', () => {
  it('handed back: event settledAs terminal, broadcast actor timeout verdict unknown, hook resolves timed_out, notice made', async () => {
    const p = ap.requestApproval(toolAsk(), 'tu-1')
    const id = ap.pendingIdsOf(S1)[0]!
    mock.timers.tick(AWAY_MS)
    assert.deepEqual(await p, { verdict: 'timed_out' })
    assert.equal(h.eventOf(S1, `a:${id}`)!.settledAs, 'terminal')
    assert.deepEqual(h.broadcasts('permit.settled')[0], { topic: 'permit.settled', ref: id, chatRef: S1, verdict: 'unknown', actor: 'timeout' })
    const notices = h.callsOf('putEvent').map(a => a[1] as any).filter(e => e.category === 'heads_up')
    assert.equal(notices.length, 1)
    assert.match(notices[0].ref, /^n:[0-9a-f-]{36}$/)
    assert.deepEqual(notices[0], { ref: notices[0].ref, category: 'heads_up', stamp: Date.now(), content: HANDED_BACK.terminal, mood: 'plain' })
  })

  it('one notice per session however many asks went back, updated in place with the same ref and stamp', () => {
    ap.requestApproval(toolAsk(), 'tu-1')
    mock.timers.tick(1000)
    ap.requestApproval(toolAsk({ workerRef: 'agent-1' }), 'tu-2')
    ap.requestApproval(questionAsk({ workerRef: 'agent-2' }), null)
    mock.timers.tick(AWAY_MS)
    const notices = h.callsOf('putEvent').map(a => a[1] as any).filter(e => e.category === 'heads_up')
    assert.equal(notices.length, 3)
    assert.equal(new Set(notices.map(n => n.ref)).size, 1)
    assert.equal(new Set(notices.map(n => n.stamp)).size, 1)
    assert.equal(h.events.get(S1)!.size, 4) // three approval events, one notice
  })

  it('names the card once one shows, and only once', () => {
    ap.requestApproval(toolAsk(), null)
    mock.timers.tick(AWAY_MS)
    const nid = [...h.events.get(S1)!.keys()].find(k => k.startsWith('n:'))!
    ap.noteTermDialog(S1, true, false)
    assert.equal((h.eventOf(S1, nid) as any).content, HANDED_BACK.terminal)
    ap.noteTermDialog(S1, true, true)
    assert.equal((h.eventOf(S1, nid) as any).content, HANDED_BACK.card)
    const puts = h.callsOf('putEvent').filter(a => (a[1] as any).ref === nid).length
    ap.noteTermDialog(S1, true, true)
    assert.equal(h.callsOf('putEvent').filter(a => (a[1] as any).ref === nid).length, puts)
  })

  it('goes once they are answered (settleHandBack), and the next ask makes a new one', () => {
    ap.requestApproval(toolAsk(), 'tu-1')
    ap.requestApproval(toolAsk({ workerRef: 'ag' }), 'tu-2')
    mock.timers.tick(AWAY_MS)
    const nid = [...h.events.get(S1)!.keys()].find(k => k.startsWith('n:'))!
    ap.settleHandBack(S1, a => a.toolUseId === 'tu-1')
    assert.equal(h.callsOf('dropEvent').length, 0)
    ap.settleHandBack(S1, a => a.agentId === 'ag' && a.toolUseId === 'tu-2')
    assert.deepEqual(h.callsOf('dropEvent'), [[S1, nid]])
    ap.requestApproval(toolAsk(), 'tu-3')
    mock.timers.tick(AWAY_MS)
    const nid2 = [...h.events.get(S1)!.keys()].find(k => k.startsWith('n:'))!
    assert.notEqual(nid2, nid)
  })

  it('goes after the terminal dialog was seen and then missing for two looks in a row', () => {
    ap.requestApproval(toolAsk(), null)
    mock.timers.tick(AWAY_MS)
    ap.noteTermDialog(S1, false, false)
    ap.noteTermDialog(S1, false, false)
    assert.equal(h.callsOf('dropEvent').length, 0, 'never seen: stays')
    ap.noteTermDialog(S1, true, false)
    ap.noteTermDialog(S1, false, false)
    ap.noteTermDialog(S1, true, false)
    ap.noteTermDialog(S1, false, false)
    assert.equal(h.callsOf('dropEvent').length, 0, 'not two in a row')
    ap.noteTermDialog(S1, false, false)
    assert.equal(h.callsOf('dropEvent').length, 1)
  })

  it('goes when the call ran, when the session moved on, and when the session ended', () => {
    ap.requestApproval(toolAsk(), 'tu-1')
    mock.timers.tick(AWAY_MS)
    ap.resolveByToolUse('tu-1')
    assert.equal(h.callsOf('dropEvent').length, 1)

    ap.requestApproval(toolAsk({ workerRef: 'ag' }), null)
    ap.requestApproval(toolAsk(), null)
    mock.timers.tick(AWAY_MS)
    ap.resolveSession(S1, true)
    assert.equal(h.callsOf('dropEvent').length, 1, "the agent's ask is still handed back")
    ap.resolveSession(S1)
    assert.equal(h.callsOf('dropEvent').length, 2)

    ap.requestApproval(toolAsk(), null)
    mock.timers.tick(AWAY_MS)
    ap.sessionEnded(S1)
    assert.equal(h.callsOf('dropEvent').length, 3)
    ap.sessionEnded(S1)
    assert.equal(h.callsOf('dropEvent').length, 3)
  })

  it('a session’s notice is its own', () => {
    ap.requestApproval(toolAsk(), null)
    ap.requestApproval(toolAsk({ chatRef: S2 }), null)
    mock.timers.tick(AWAY_MS)
    const n1 = [...h.events.get(S1)!.keys()].find(k => k.startsWith('n:'))
    const n2 = [...h.events.get(S2)!.keys()].find(k => k.startsWith('n:'))
    assert.ok(n1 && n2 && n1 !== n2)
    ap.sessionEnded(S2)
    assert.deepEqual(h.callsOf('dropEvent'), [[S2, n2]])
  })
})

describe('rule 3: Codex’s ask after 10 minutes is a no with a pause', () => {
  it('autoDeny, pausedAway (stoppedForAway), a blocked call, the Codex notice', async () => {
    const p = ap.requestApproval(toolAsk({ chatRef: CODEX, function: 'shell', toolArgs: { command: 'ls' } }), 'tu-c')
    const a = ap.pendingApprovals()[0]!
    assert.equal(a.autoDeny, true)
    assert.equal(a.lapseTime, a.madeTime + AWAY_MS)
    mock.timers.tick(AWAY_MS)
    assert.deepEqual(await p, { verdict: 'timed_out' })
    assert.deepEqual(h.callsOf('noteBlocked'), [[CODEX, { tool: 'shell', input: { command: 'ls' }, reason: 'away', toolUseId: 'tu-c' }]])
    assert.ok(h.callsOf('upsertSession').some(([s, patch]) => s === CODEX && (patch as any).pausedAway === true))
    assert.deepEqual(h.callsOf('notice'), [[CODEX, 'Paused: nobody answered for 10 minutes, so Hypernova said no and stopped Codex until you’re back.', 'warn']])
    assert.deepEqual(h.broadcasts('permit.settled')[0], { topic: 'permit.settled', ref: a.ref, chatRef: CODEX, verdict: 'deny', actor: 'timeout' })
    assert.equal(h.eventOf(CODEX, `a:${a.ref}`)!.settledAs, 'timed_out')
    assert.equal(h.callsOf('dropEvent').length, 0)
    assert.ok(!h.callsOf('putEvent').some(a => (a[1] as any).category === 'heads_up'), 'not handed back')
  })

  it('a deny rule on a non-Codex session uses the Claude words; a question is not noted as blocked', async () => {
    const p = ap.requestApproval(questionAsk(), null, undefined, 'deny')
    mock.timers.tick(AWAY_MS)
    await p
    assert.equal(h.callsOf('noteBlocked').length, 0)
    assert.deepEqual(h.callsOf('notice'), [[S1, 'Paused: nobody answered for 10 minutes, so Hypernova said no and asked Claude to wait for you.', 'warn']])
  })
})

describe('rule 4: an SDK session’s ask waits forever', () => {
  it('rule "never": lapseTime null, autoDeny false, no timer', async () => {
    const p = track(ap.requestApproval(toolAsk(), null, undefined, 'never'))
    const a = ap.pendingApprovals()[0]!
    assert.equal(a.lapseTime, null)
    assert.equal(a.autoDeny, false)
    mock.timers.tick(AWAY_MS * 100)
    await flush()
    assert.equal(p.done, false)
    assert.equal(ap.hasPending(S1), true)
  })
})

describe('rule 5: "all this session"', () => {
  it('answers the same tool’s other open asks of that session, and later asks without asking, subagents too', async () => {
    const first = ap.requestApproval(toolAsk({ function: 'WebFetch', toolArgs: { url: 'a' } }), null)
    const sub = ap.requestApproval(toolAsk({ function: 'WebFetch', toolArgs: { url: 'b' }, workerRef: 'ag' }), null)
    const otherTool = track(ap.requestApproval(toolAsk({ function: 'Read', toolArgs: { file_path: '/a' } }), null))
    const otherSession = track(ap.requestApproval(toolAsk({ chatRef: S2, function: 'WebFetch', toolArgs: { url: 'c' } }), null))
    const q = track(ap.requestApproval(questionAsk({ function: 'WebFetch' }), null))
    const id = ap.pendingIdsOf(S1)[0]!
    const ans: Answer = { verdict: 'session' }
    assert.equal(ap.answerApproval(id, ans, 'phone'), true)
    assert.deepEqual(await first, ans)
    assert.deepEqual(await sub, ans)
    await flush()
    assert.equal(otherTool.done, false)
    assert.equal(otherSession.done, false)
    assert.equal(q.done, false)
    assert.equal(ap.allowedForSession(S1, 'WebFetch'), true)
    assert.equal(ap.allowedForSession(S2, 'WebFetch'), false)
    assert.equal(ap.allowedForSession(S1, 'Read'), false)
    assert.deepEqual(ap.sessionAllowedTools(S1), ['WebFetch'])

    h.clear()
    assert.deepEqual(await ap.requestApproval(toolAsk({ function: 'WebFetch', toolArgs: { url: 'd' }, workerRef: 'ag2' }), null), { verdict: 'session' })
    assert.deepEqual(h.logs, [`approval not asked in ${S1.slice(0, 8)}: WebFetch allowed for the session`])
    assert.equal(h.callsOf('broadcast').length, 0)
    assert.equal(h.callsOf('putEvent').length, 0)
    const later2 = track(ap.requestApproval(toolAsk({ chatRef: S2, function: 'WebFetch', toolArgs: { url: 'e' } }), null))
    await flush()
    assert.equal(later2.done, false)
  })

  it('canForChat only for a call ask whose tool is in SESSION_TOOLS', () => {
    for (const t of ['WebFetch', 'WebSearch', 'Read', 'Glob', 'Grep', 'LS']) ap.requestApproval(toolAsk({ function: t }), null)
    ap.requestApproval(toolAsk({ function: 'Bash' }), null)
    ap.requestApproval(questionAsk({ function: 'Read' }), null)
    assert.deepEqual(ap.pendingApprovals().map(a => a.canForChat), [true, true, true, true, true, true, false, false])
  })
})

describe('rule 6: allow several never crosses sessions', () => {
  it('one id of another session refuses all, before any is answered', async () => {
    ap.requestApproval(toolAsk(), null)
    ap.requestApproval(toolAsk(), null)
    ap.requestApproval(toolAsk({ chatRef: S2 }), null)
    const [a, b] = ap.pendingIdsOf(S1)
    const [c] = ap.pendingIdsOf(S2)
    h.clear()
    assert.equal(ap.allowSeveral(S1, [a!, b!, c!], 'phone'), null)
    assert.equal(ap.pendingApprovals().length, 3)
    assert.equal(h.calls.length, 0)
  })

  it('one question (or plan) refuses all, before any is answered', () => {
    ap.requestApproval(toolAsk(), null)
    ap.requestApproval(questionAsk(), null)
    ap.requestApproval(planAsk(), null)
    const [a, q, p] = ap.pendingIdsOf(S1)
    assert.equal(ap.allowSeveral(S1, [a!, q!], 'phone'), null)
    assert.equal(ap.allowSeveral(S1, [a!, p!], 'mac'), null)
    assert.equal(ap.pendingApprovals().length, 3)
  })

  it('allows each distinct id once, in order, and lists those gone', async () => {
    const pa = ap.requestApproval(toolAsk(), null)
    const pb = ap.requestApproval(toolAsk({ workerRef: 'ag' }), null)
    const [a, b] = ap.pendingIdsOf(S1)
    assert.deepEqual(ap.allowSeveral(S1, [b!, a!, b!, 'nope'], 'phone'), { allowed: [b, a], gone: ['nope'] })
    assert.deepEqual(await pa, { verdict: 'allow' })
    assert.deepEqual(await pb, { verdict: 'allow' })
    assert.deepEqual(h.broadcasts('permit.settled').map(m => m.ref), [b, a])
    assert.deepEqual(ap.allowSeveral(S1, [a!], 'phone'), { allowed: [], gone: [a] })
  })
})

describe('rule 7: an agent’s ask outlives the main agent’s turn', () => {
  it('resolveSession(s, true) closes the main agent’s only', async () => {
    const main = ap.requestApproval(toolAsk(), null)
    const agent = track(ap.requestApproval(toolAsk({ workerRef: 'ag', workerCaption: 'Explore' }), null))
    const other = track(ap.requestApproval(toolAsk({ chatRef: S2 }), null))
    ap.resolveSession(S1, true, 'turn_moved_on')
    assert.deepEqual(await main, { verdict: 'terminal' })
    await flush()
    assert.equal(agent.done, false)
    assert.equal(other.done, false)
    assert.equal(ap.pendingIdsOf(S1).length, 1)
    assert.equal(ap.pendingApprovals().find(a => a.chatRef === S1)!.workerRef, 'ag')
    assert.match(h.logs.find(l => l.startsWith('approval closed'))!, /: turn_moved_on, unknown, after 0s$/)
    ap.resolveSession(S1)
    await flush()
    assert.deepEqual(agent.value, { verdict: 'terminal' })
    assert.match(h.logs.filter(l => l.startsWith('approval closed')).at(-1)!, /: moved_on, unknown/)
  })
})

describe('rule 8: the log holds no command', () => {
  it('no log line holds any part of a secret-looking command, summary, reason, input or rule', async () => {
    const secret = 'sk-live-9f8e7d6c5b4a3210ZZ'
    const ask = toolAsk({
      gist: `curl -H "Authorization: Bearer ${secret}" https://api.example.com`,
      cause: `Uses token ${secret}`,
      toolArgs: { command: `curl -H "Authorization: Bearer ${secret}" https://api.example.com`, description: secret },
      canRemember: true,
      alwaysRules: [`Bash(curl -H ${secret} *)`],
      because: { category: 'rule', content: secret, policy: secret, comesFrom: 'project' },
    })
    h.grants.push({ sessionId: S1, tool: 'Bash', input: ask.toolArgs })
    await ap.requestApproval(ask, 'tu-1')                     // not asked: retry
    const c = new AbortController()
    ap.requestApproval(ask, 'tu-1', c.signal); c.abort()      // hang-up
    ap.requestApproval(ask, null); mock.timers.tick(AWAY_MS)  // handed back
    ap.requestApproval({ ...ask, chatRef: CODEX }, null); mock.timers.tick(AWAY_MS) // denied
    ap.requestApproval(ask, 'tu-2'); ap.resolveByToolUse('tu-2')
    ap.requestApproval(ask, null)
    ap.noteDialogOnScreen(S1, { command: ask.toolArgs.command as string }); ap.noteDialogOnScreen(S1, null); ap.noteDialogOnScreen(S1, null)
    ap.requestApproval(ask, null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'remember', sentence: secret, always: { scope: 'session', rules: [{ toolName: 'Bash', ruleContent: secret }] } }, 'phone')
    ap.requestApproval(ask, null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'refuse', sentence: secret }, 'mac')
    ap.requestApproval({ ...ask, function: 'Read' }, null)
    ap.answerApproval(ap.pendingIdsOf(S1)[0]!, { verdict: 'session' }, 'phone')
    await ap.requestApproval({ ...ask, function: 'Read' }, null)
    ap.requestApproval(ask, null); ap.resolveSession(S1, false, 'session_ended')

    assert.ok(h.logs.length >= 18)
    const fragments = [secret, 'sk-live', 'Bearer', 'curl', 'api.example', 'Authorization', 'Uses token']
    for (const line of h.logs) for (const f of fragments) assert.ok(!line.includes(f), `log line leaks "${f}": ${line}`)
    // and nothing beyond the line itself was given to the log
    for (const [, ...rest] of h.callsOf('log')) assert.equal(rest.length, 0)
    for (const line of h.logs) {
      assert.match(line, /^approval (opened [0-9a-f]{8} in [0-9a-f]{8}: |closed [0-9a-f]{8} in [0-9a-f]{8}: |not asked in [0-9a-f]{8}: )/)
    }
  })
})
