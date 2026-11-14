// The rules that were learned on real sessions, and that a record's private parts never reach a phone.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, parseOf, SESSION_KEYS } from './host.ts'
import type { Menu } from '../../../src/hub/records/records.ts'

const dialog: Menu = { id: 'm1', permission: { tool: 'Bash', command: 'rm -rf build', question: 'Allow?', why: null } }

test('private parts never reach a phone: no transcript path, parse, pid or private turn state in any view or message', (t) => {
  const clock = fakeClock(t)
  const { recs, sent } = setup()
  recs.noteToolStart('s1', 'tu-secret', clock.now)
  recs.upsertSession('s1', {
    cwd: '/work/app',
    transcriptPath: '/secret/path/s1.jsonl',
    pid: 424242,
    parse: parseOf({
      events: [{ id: 'tu-secret', kind: 'tool', ts: clock.now, name: 'Bash', status: 'running', input: { command: 'make' } }],
      turnAt: clock.now, secretField: 'PRIVATE-PARSE-MARKER',
    }),
  })
  recs.setState('s1', 'working')
  clock.now += 1000
  recs.setState('s1', 'needs_you')
  recs.noteScreenTokens('s1', 77)
  recs.noteEffortSet('s1')
  recs.noteStatusModel('s1', 'opus-x', clock.now)
  recs.setBlocked('s1', { kind: 'limit', text: 'Limit', resetsAt: null, autoResumeAt: null })
  recs.resend('s1')
  const r = recs.getSession('s1')!
  ;(r as any).myOwnScratch = 'PIECE-KEPT-MARKER'
  recs.upsertSession('s1', { title: 'renamed' })

  const views = [recs.view(r), ...recs.listSessions(), ...sent.filter((m) => m.t === 'session').map((m) => m.session)]
  assert.ok(views.length >= 4)
  for (const v of views) {
    for (const k of Object.keys(v)) assert.ok(SESSION_KEYS.has(k), `unexpected key ${k} reached a phone`)
    for (const k of ['transcriptPath', 'parse', 'pid', 'myOwnScratch']) assert.ok(!(k in v), k)
  }
  const wire = JSON.stringify(sent)
  for (const marker of ['/secret/path', '424242', 'PRIVATE-PARSE-MARKER', 'PIECE-KEPT-MARKER', 'tu-secret']) {
    assert.ok(!wire.includes(marker), `${marker} reached a phone`)
  }
  // The private parts are still on the record itself.
  assert.equal(r.transcriptPath, '/secret/path/s1.jsonl')
  assert.equal(r.pid, 424242)
})

test('rule 1: a permission dialog on screen keeps needs_you when asked to become working', (t) => {
  const clock = fakeClock(t)
  const { recs, sent } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'working', 'Running tests')
  clock.now += 1000
  recs.upsertSession('s1', { state: 'needs_you', menu: dialog, activity: 'Waiting for you' })
  const before = JSON.stringify(recs.getSession('s1'))
  const n = sent.length
  clock.now += 1000
  recs.setState('s1', 'working', 'Another agent runs a tool')
  assert.equal(recs.getSession('s1')!.state, 'needs_you')
  assert.equal(JSON.stringify(recs.getSession('s1')), before, 'nothing changed')
  assert.equal(sent.length, n, 'nothing sent')
  // Without the dialog, working is allowed again.
  recs.upsertSession('s1', { menu: null })
  recs.setState('s1', 'working')
  assert.equal(recs.getSession('s1')!.state, 'working')
  // A menu without a permission doesn't hold it either.
  recs.upsertSession('s1', { state: 'needs_you', menu: { id: 'm2', permission: null } })
  recs.setState('s1', 'working')
  assert.equal(recs.getSession('s1')!.state, 'working')
})

test('rule 1: a permission dialog does not stop other moves out of needs_you (idle, ended)', () => {
  const { recs } = setup()
  recs.upsertSession('s1', { state: 'needs_you', menu: dialog })
  recs.setState('s1', 'idle')
  assert.equal(recs.getSession('s1')!.state, 'idle')
})

test('rule 2: a job waiting for a reply in words gets questionText from Claude\'s last words', () => {
  const { s, recs } = setup()
  s.jobs.set('j1', 'job-7')
  recs.upsertSession('j1', {
    state: 'needs_you',
    question: 'Which db?',
    lastText: 'Something else entirely?',
    parse: parseOf({
      events: [
        { id: 'e1', kind: 'assistant', ts: 1, text: 'Old words. Old question?' },
        { id: 'e2', kind: 'user', ts: 2, text: 'go on' },
        { id: 'e3', kind: 'assistant', ts: 3, text: 'I set it up.\n\nShould I use **Postgres** or SQLite? Tell me.' },
        { id: 'e4', kind: 'assistant', ts: 4, text: '   ' },
        { id: 'e5', kind: 'assistant', ts: 5, text: 'half a reply', streaming: true },
      ],
    }),
  })
  assert.equal(recs.view(recs.getSession('j1')!).questionText, 'Should I use Postgres or SQLite?')
})

test('rule 2: no questionText while an approval waits or a permission dialog is on screen', () => {
  const { s, recs } = setup()
  recs.upsertSession('j1', { question: 'Which db?', lastText: 'Which one?' })
  assert.equal(recs.view(recs.getSession('j1')!).questionText, 'Which one?')
  s.approvals.set('j1', ['ap1'])
  assert.ok(!('questionText' in recs.view(recs.getSession('j1')!)))
  s.approvals.delete('j1')
  recs.upsertSession('j1', { menu: dialog })
  assert.ok(!('questionText' in recs.view(recs.getSession('j1')!)))
})

test('rule 2: never for a sign-in: a question starting "login required" (any case, whole word)', () => {
  const { recs } = setup()
  recs.upsertSession('j1', { question: 'Login Required: run /login', lastText: 'Please sign in?' })
  assert.ok(!('questionText' in recs.view(recs.getSession('j1')!)))
  recs.upsertSession('j1', { question: 'LOGIN REQUIRED' })
  assert.ok(!('questionText' in recs.view(recs.getSession('j1')!)))
  // Not a whole word: a question after all.
  recs.upsertSession('j1', { question: 'login requiredness?', lastText: null })
  assert.equal(recs.view(recs.getSession('j1')!).questionText, 'login requiredness?')
})

test('rule 2: from question itself when no last words are known', () => {
  const { recs } = setup()
  recs.upsertSession('j1', { question: 'Deploy now?' })
  assert.equal(recs.view(recs.getSession('j1')!).questionText, 'Deploy now?')
  // A cut lastText isn't used either.
  recs.upsertSession('j1', { lastText: 'Shall I go ahead with the long…' })
  assert.equal(recs.view(recs.getSession('j1')!).questionText, 'Deploy now?')
  // No question, no questionText; empty question likewise.
  recs.upsertSession('j1', { question: '' })
  assert.ok(!('questionText' in recs.view(recs.getSession('j1')!)))
  recs.upsertSession('j1', { question: null })
  assert.ok(!('questionText' in recs.view(recs.getSession('j1')!)))
})

test('rule 2: last words stop at the newest user event; then lastText is used', () => {
  const { recs } = setup()
  recs.upsertSession('j1', {
    question: 'short form',
    lastText: 'All done. Want me to push it?',
    parse: parseOf({
      events: [
        { id: 'e1', kind: 'assistant', ts: 1, text: 'Before the user. Old question?' },
        { id: 'e2', kind: 'user', ts: 2, text: 'ok' },
      ],
    }),
  })
  assert.equal(recs.view(recs.getSession('j1')!).questionText, 'Want me to push it?')
})

test('rule 3: the turn clock stands still while the person is asked, and counts again when the answer comes', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'working')
  const started = recs.getSession('s1')!.turnStartedAt
  assert.equal(started, clock.now)
  clock.now += 10_000
  recs.setState('s1', 'needs_you')
  const asked = clock.now
  let r = recs.getSession('s1')!
  assert.deepEqual(r.turn, { waitedMs: 0, waitingSince: asked, tokens: null, step: null })
  clock.now += 30_000
  recs.setState('s1', 'needs_you')            // still asked: the stop keeps its start
  assert.equal(r.turn!.waitingSince, asked)
  clock.now += 15_000
  recs.setState('s1', 'working')               // the answer came
  r = recs.getSession('s1')!
  assert.equal(r.turnStartedAt, started)
  assert.deepEqual(r.turn, { waitedMs: 45_000, waitingSince: null, tokens: null, step: null })
  // A second stop adds to it.
  clock.now += 5_000
  recs.setState('s1', 'needs_you')
  clock.now += 2_000
  recs.setState('s1', 'working')
  assert.equal(r.turn!.waitedMs, 47_000)
  assert.equal(r.turnStartedAt, started)
  assert.equal(recs.view(r).turnStartedAt, started)
})

test('rule 4: a replaced session never comes back by a late message', () => {
  const { s, recs, sent } = setup()
  s.replaced.add('old')
  const r = recs.upsertSession('old', { state: 'working', lastText: 'late words' })
  assert.equal(r.lastText, 'late words', 'the caller gets the record with the patch applied')
  assert.equal(r.state, 'working')
  assert.equal(recs.getSession('old'), undefined)
  assert.equal(recs.listSessionRecs().length, 0)
  assert.equal(recs.listSessions().length, 0)
  assert.equal(sent.length, 0)
  assert.equal(s.dbg.length, 0)
  assert.deepEqual(s.calls.filter((c) => c.fn === 'runsAgain' || c.fn === 'sessionEnded'), [])
  // And again: still nothing held, nothing sent.
  recs.upsertSession('old', { title: 'again' })
  assert.equal(recs.getSession('old'), undefined)
  assert.equal(sent.length, 0)
})

test('rule 5: a session taken off Home stays ended whatever comes in late, until it is not deleted', () => {
  const { s, recs } = setup()
  recs.upsertSession('s1', { state: 'working', activity: 'Editing' })
  s.deleted.add('s1')
  recs.upsertSession('s1', { lastText: 'the stopped turn\'s last words' })
  let r = recs.getSession('s1')!
  assert.equal(r.state, 'ended')
  assert.equal(r.activity, null)
  assert.equal(r.lastText, 'the stopped turn\'s last words')
  recs.setState('s1', 'working', 'Thinking')
  assert.equal(r.state, 'ended')
  assert.equal(r.activity, null)
  recs.upsertSession('s1', { state: 'needs_you', activity: 'Waiting' })
  assert.equal(r.state, 'ended')
  assert.ok(s.calls.some((c) => c.fn === 'sessionEnded' && c.args[0] === 's1'))
  // A deleted session isn't shown as cut by a restart.
  s.cutByRestart.add('s1')
  assert.equal(recs.view(r).endedBy, null)
  // Back on Home: it may run again.
  s.deleted.delete('s1')
  recs.setState('s1', 'working')
  r = recs.getSession('s1')!
  assert.equal(r.state, 'working')
})

test('rule 6: a screen\'s token reading from before the turn changed is dropped', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'working')
  clock.now += 2_000                                   // the turn has run 2 s
  recs.noteScreenTokens('s1', 9000, 60)                // the spinner says 60 s: the last turn's
  assert.equal(recs.getSession('s1')!.turn!.tokens, null)
  recs.noteScreenTokens('s1', 120, 5)                  // 5 s ≤ 2 + 3: this turn's
  assert.equal(recs.getSession('s1')!.turn!.tokens, 120)
})

test('rule 6: screen readings are taken at most one per 5 seconds', (t) => {
  const clock = fakeClock(t)
  const { recs, sessionMsgs } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'working')
  recs.noteScreenTokens('s1', 100)
  const n = sessionMsgs().length
  for (let i = 1; i <= 6; i++) {                       // every 800 ms for 4.8 s
    clock.now += 800
    recs.noteScreenTokens('s1', 100 + i * 50)
  }
  assert.equal(recs.getSession('s1')!.turn!.tokens, 100)
  assert.equal(sessionMsgs().length, n)
  clock.now += 200                                     // 5 s after the last accepted one
  recs.noteScreenTokens('s1', 999)
  assert.equal(recs.getSession('s1')!.turn!.tokens, 999)
  assert.equal(sessionMsgs().length, n + 1)
})

test('rule 6: the turn\'s own seconds leave out the stops for the person', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'working')
  clock.now += 2_000
  recs.setState('s1', 'needs_you')
  clock.now += 100_000
  recs.setState('s1', 'working')
  clock.now += 1_000
  // The turn has run 3 s of its own; a spinner at 50 s is from before.
  recs.noteScreenTokens('s1', 500, 50)
  assert.equal(recs.getSession('s1')!.turn!.tokens, null)
  recs.noteScreenTokens('s1', 500, 6)
  assert.equal(recs.getSession('s1')!.turn!.tokens, 500)
})
