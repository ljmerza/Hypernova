// The rules that were learned on real sessions, and that a record's private parts never reach a phone.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, parseOf, SESSION_KEYS } from './host.ts'
import type { Menu } from '../../../src/hub/records/records.ts'

const dialog: Menu = { ref: 'm1', permission: { function: 'Bash', invocation: 'rm -rf build', inquiry: 'Allow?', because: null } }

test('private parts never reach a phone: no transcript path, parse, pid or private turn state in any view or message', (t) => {
  const clock = fakeClock(t)
  const { recs, sent } = setup()
  recs.noteToolStart('s1', 'tu-secret', clock.now)
  recs.upsertSession('s1', {
    workFolder: '/work/app',
    transcriptPath: '/secret/path/s1.jsonl',
    pid: 424242,
    parse: parseOf({
      events: [{ ref: 'tu-secret', category: 'call', stamp: clock.now, handle: 'Bash', progress: 'in_flight', toolArgs: { command: 'make' } }],
      turnAt: clock.now, secretField: 'PRIVATE-PARSE-MARKER',
    }),
  })
  recs.setState('s1', 'busy')
  clock.now += 1000
  recs.setState('s1', 'your_turn')
  recs.noteScreenTokens('s1', 77)
  recs.noteEffortSet('s1')
  recs.noteStatusModel('s1', 'opus-x', clock.now)
  recs.setBlocked('s1', { cause: 'cap_hit', content: 'Limit', refillTime: null, wakeTime: null })
  recs.resend('s1')
  const r = recs.getSession('s1')!
  ;(r as any).myOwnScratch = 'PIECE-KEPT-MARKER'
  recs.upsertSession('s1', { heading: 'renamed' })

  const views = [recs.view(r), ...recs.listSessions(), ...sent.filter((m) => m.topic === 'chat.changed').map((m) => m.chat)]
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
  recs.setState('s1', 'busy', 'Running tests')
  clock.now += 1000
  recs.upsertSession('s1', { condition: 'your_turn', dialog, busyWith: 'Waiting for you' })
  const before = JSON.stringify(recs.getSession('s1'))
  const n = sent.length
  clock.now += 1000
  recs.setState('s1', 'busy', 'Another agent runs a tool')
  assert.equal(recs.getSession('s1')!.condition, 'your_turn')
  assert.equal(JSON.stringify(recs.getSession('s1')), before, 'nothing changed')
  assert.equal(sent.length, n, 'nothing sent')
  // Without the dialog, working is allowed again.
  recs.upsertSession('s1', { dialog: null })
  recs.setState('s1', 'busy')
  assert.equal(recs.getSession('s1')!.condition, 'busy')
  // A menu without a permission doesn't hold it either.
  recs.upsertSession('s1', { condition: 'your_turn', dialog: { ref: 'm2', permission: null } })
  recs.setState('s1', 'busy')
  assert.equal(recs.getSession('s1')!.condition, 'busy')
})

test('rule 1: a permission dialog does not stop other moves out of needs_you (idle, ended)', () => {
  const { recs } = setup()
  recs.upsertSession('s1', { condition: 'your_turn', dialog })
  recs.setState('s1', 'resting')
  assert.equal(recs.getSession('s1')!.condition, 'resting')
})

test('rule 2: a job waiting for a reply in words gets questionText from Claude\'s last words', () => {
  const { s, recs } = setup()
  s.jobs.set('j1', 'job-7')
  recs.upsertSession('j1', {
    condition: 'your_turn',
    inquiry: 'Which db?',
    latestWords: 'Something else entirely?',
    parse: parseOf({
      events: [
        { ref: 'e1', category: 'assistant', stamp: 1, content: 'Old words. Old question?' },
        { ref: 'e2', category: 'user', stamp: 2, content: 'go on' },
        { ref: 'e3', category: 'assistant', stamp: 3, content: 'I set it up.\n\nShould I use **Postgres** or SQLite? Tell me.' },
        { ref: 'e4', category: 'assistant', stamp: 4, content: '   ' },
        { ref: 'e5', category: 'assistant', stamp: 5, content: 'half a reply', stillComing: true },
      ],
    }),
  })
  assert.equal(recs.view(recs.getSession('j1')!).inquiryWords, 'Should I use Postgres or SQLite?')
})

test('rule 2: no questionText while an approval waits or a permission dialog is on screen', () => {
  const { s, recs } = setup()
  recs.upsertSession('j1', { inquiry: 'Which db?', latestWords: 'Which one?' })
  assert.equal(recs.view(recs.getSession('j1')!).inquiryWords, 'Which one?')
  s.approvals.set('j1', ['ap1'])
  assert.ok(!('inquiryWords' in recs.view(recs.getSession('j1')!)))
  s.approvals.delete('j1')
  recs.upsertSession('j1', { dialog })
  assert.ok(!('inquiryWords' in recs.view(recs.getSession('j1')!)))
})

test('rule 2: never for a sign-in: a question starting "login required" (any case, whole word)', () => {
  const { recs } = setup()
  recs.upsertSession('j1', { inquiry: 'Login Required: run /login', latestWords: 'Please sign in?' })
  assert.ok(!('inquiryWords' in recs.view(recs.getSession('j1')!)))
  recs.upsertSession('j1', { inquiry: 'LOGIN REQUIRED' })
  assert.ok(!('inquiryWords' in recs.view(recs.getSession('j1')!)))
  // Not a whole word: a question after all.
  recs.upsertSession('j1', { inquiry: 'login requiredness?', latestWords: null })
  assert.equal(recs.view(recs.getSession('j1')!).inquiryWords, 'login requiredness?')
})

test('rule 2: from question itself when no last words are known', () => {
  const { recs } = setup()
  recs.upsertSession('j1', { inquiry: 'Deploy now?' })
  assert.equal(recs.view(recs.getSession('j1')!).inquiryWords, 'Deploy now?')
  // A cut lastText isn't used either.
  recs.upsertSession('j1', { latestWords: 'Shall I go ahead with the long…' })
  assert.equal(recs.view(recs.getSession('j1')!).inquiryWords, 'Deploy now?')
  // No question, no questionText; empty question likewise.
  recs.upsertSession('j1', { inquiry: '' })
  assert.ok(!('inquiryWords' in recs.view(recs.getSession('j1')!)))
  recs.upsertSession('j1', { inquiry: null })
  assert.ok(!('inquiryWords' in recs.view(recs.getSession('j1')!)))
})

test('rule 2: last words stop at the newest user event; then lastText is used', () => {
  const { recs } = setup()
  recs.upsertSession('j1', {
    inquiry: 'short form',
    latestWords: 'All done. Want me to push it?',
    parse: parseOf({
      events: [
        { ref: 'e1', category: 'assistant', stamp: 1, content: 'Before the user. Old question?' },
        { ref: 'e2', category: 'user', stamp: 2, content: 'ok' },
      ],
    }),
  })
  assert.equal(recs.view(recs.getSession('j1')!).inquiryWords, 'Want me to push it?')
})

test('rule 3: the turn clock stands still while the person is asked, and counts again when the answer comes', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'busy')
  const started = recs.getSession('s1')!.roundLaunchTime
  assert.equal(started, clock.now)
  clock.now += 10_000
  recs.setState('s1', 'your_turn')
  const asked = clock.now
  let r = recs.getSession('s1')!
  assert.deepEqual(r.round, { waitedMs: 0, waitingSince: asked, units: null, currentTool: null })
  clock.now += 30_000
  recs.setState('s1', 'your_turn')            // still asked: the stop keeps its start
  assert.equal(r.round!.waitingSince, asked)
  clock.now += 15_000
  recs.setState('s1', 'busy')               // the answer came
  r = recs.getSession('s1')!
  assert.equal(r.roundLaunchTime, started)
  assert.deepEqual(r.round, { waitedMs: 45_000, waitingSince: null, units: null, currentTool: null })
  // A second stop adds to it.
  clock.now += 5_000
  recs.setState('s1', 'your_turn')
  clock.now += 2_000
  recs.setState('s1', 'busy')
  assert.equal(r.round!.waitedMs, 47_000)
  assert.equal(r.roundLaunchTime, started)
  assert.equal(recs.view(r).roundLaunchTime, started)
})

test('rule 4: a replaced session never comes back by a late message', () => {
  const { s, recs, sent } = setup()
  s.replaced.add('old')
  const r = recs.upsertSession('old', { condition: 'busy', latestWords: 'late words' })
  assert.equal(r.latestWords, 'late words', 'the caller gets the record with the patch applied')
  assert.equal(r.condition, 'busy')
  assert.equal(recs.getSession('old'), undefined)
  assert.equal(recs.listSessionRecs().length, 0)
  assert.equal(recs.listSessions().length, 0)
  assert.equal(sent.length, 0)
  assert.equal(s.dbg.length, 0)
  assert.deepEqual(s.calls.filter((c) => c.fn === 'runsAgain' || c.fn === 'sessionEnded'), [])
  // And again: still nothing held, nothing sent.
  recs.upsertSession('old', { heading: 'again' })
  assert.equal(recs.getSession('old'), undefined)
  assert.equal(sent.length, 0)
})

test('rule 5: a session taken off Home stays ended whatever comes in late, until it is not deleted', () => {
  const { s, recs } = setup()
  recs.upsertSession('s1', { condition: 'busy', busyWith: 'Editing' })
  s.deleted.add('s1')
  recs.upsertSession('s1', { latestWords: 'the stopped turn\'s last words' })
  let r = recs.getSession('s1')!
  assert.equal(r.condition, 'over')
  assert.equal(r.busyWith, null)
  assert.equal(r.latestWords, 'the stopped turn\'s last words')
  recs.setState('s1', 'busy', 'Thinking')
  assert.equal(r.condition, 'over')
  assert.equal(r.busyWith, null)
  recs.upsertSession('s1', { condition: 'your_turn', busyWith: 'Waiting' })
  assert.equal(r.condition, 'over')
  assert.ok(s.calls.some((c) => c.fn === 'sessionEnded' && c.args[0] === 's1'))
  // A deleted session isn't shown as cut by a restart.
  s.cutByRestart.add('s1')
  assert.equal(recs.view(r).closedBy, null)
  // Back on Home: it may run again.
  s.deleted.delete('s1')
  recs.setState('s1', 'busy')
  r = recs.getSession('s1')!
  assert.equal(r.condition, 'busy')
})

test('rule 6: a screen\'s token reading from before the turn changed is dropped', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'busy')
  clock.now += 2_000                                   // the turn has run 2 s
  recs.noteScreenTokens('s1', 9000, 60)                // the spinner says 60 s: the last turn's
  assert.equal(recs.getSession('s1')!.round!.units, null)
  recs.noteScreenTokens('s1', 120, 5)                  // 5 s ≤ 2 + 3: this turn's
  assert.equal(recs.getSession('s1')!.round!.units, 120)
})

test('rule 6: screen readings are taken at most one per 5 seconds', (t) => {
  const clock = fakeClock(t)
  const { recs, sessionMsgs } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'busy')
  recs.noteScreenTokens('s1', 100)
  const n = sessionMsgs().length
  for (let i = 1; i <= 6; i++) {                       // every 800 ms for 4.8 s
    clock.now += 800
    recs.noteScreenTokens('s1', 100 + i * 50)
  }
  assert.equal(recs.getSession('s1')!.round!.units, 100)
  assert.equal(sessionMsgs().length, n)
  clock.now += 200                                     // 5 s after the last accepted one
  recs.noteScreenTokens('s1', 999)
  assert.equal(recs.getSession('s1')!.round!.units, 999)
  assert.equal(sessionMsgs().length, n + 1)
})

test('rule 6: the turn\'s own seconds leave out the stops for the person', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  recs.upsertSession('s1', {})
  recs.setState('s1', 'busy')
  clock.now += 2_000
  recs.setState('s1', 'your_turn')
  clock.now += 100_000
  recs.setState('s1', 'busy')
  clock.now += 1_000
  // The turn has run 3 s of its own; a spinner at 50 s is from before.
  recs.noteScreenTokens('s1', 500, 50)
  assert.equal(recs.getSession('s1')!.round!.units, null)
  recs.noteScreenTokens('s1', 500, 6)
  assert.equal(recs.getSession('s1')!.round!.units, 500)
})
