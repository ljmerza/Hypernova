// Change 3: the wire's new names. What phones receive matches wire/after (copied in here, so the suite stands alone).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, parseOf, SESSION_KEYS, OLD_SESSION_KEYS } from './host.ts'
import type { Ev, Managed, SessionState } from '../../../src/hub/records/records.ts'

const AT = 1_800_000_000_000

/** The fields every fixture session shares: a plain terminal session made at AT. */
const plain = (over: Record<string, unknown>) => ({
  heading: 'New session', startedIn: 'tty', condition: 'resting', backendRef: 'anthropic', llm: null, depth: null,
  askMode: 'default', canSkipAsking: false, madeTime: AT, recentTime: AT, latestWords: null, busyWith: null,
  openPermitRefs: [], pausedAway: false, contextUsedPercent: null, dollars: null, upcoming: [], waitingCount: 0,
  tty: null, dialog: null, busyWorkerCount: 0, heldUp: null, roundLaunchTime: null, closedBy: null,
  canOpenFolder: true, beyondWorkspaces: false, blockedCalls: 0, todo: null, ...over,
})

const call = (ref: string, command: string): Ev =>
  ({ ref, category: 'call', stamp: AT, handle: 'Bash', progress: 'in_flight', toolArgs: { command } })

test('change 3: a session\'s view has exactly the new keys of Session, and no old one', (t) => {
  fakeClock(t, AT)
  const { s, recs } = setup()
  // Every optional field present at once.
  s.jobs.set('s1', 'job-1')
  s.died.set('s1', { reason: 'exit 1' })
  s.links.set('s1', { from: 'a', to: 'b' })
  s.held.set('s1', [{ id: 'h1', prompt: 'later', at: 1, clientId: null }])
  const r = recs.upsertSession('s1', {
    condition: 'busy', inquiry: 'Which one?', loginScreen: false, shellsRunning: 1, monitorsRunning: 1, engine: 'codex',
    engineOutdated: { tally: '1.0', present: '1.1' }, verb: 'Pondering',
  })
  // removeLeavesOpen needs a foreign terminal: a second record shows it.
  const f = recs.upsertSession('f1', { pid: 9 })
  const v = recs.view(r)
  const keys = new Set([...Object.keys(v), ...Object.keys(recs.view(f))])
  assert.deepEqual([...keys].sort(), [...SESSION_KEYS].sort())
  for (const k of OLD_SESSION_KEYS) assert.ok(!(k in v), `old key ${k} is in a view`)
  // The shapes inside take their names too.
  assert.deepEqual(Object.keys(v.round!).sort(), ['currentTool', 'units', 'waitedMs', 'waitingSince'])
  assert.deepEqual(v.died, { cause: 'exit 1' })
  assert.equal(v.movedFrom, 'a')
  assert.equal(v.movedTo, 'b')
  assert.equal(v.runsAsJob, 'job-1')
  assert.equal(v.engineBusy, false)
  assert.deepEqual(v.parked, [{ id: 'h1', prompt: 'later', at: 1, clientId: null }], 'held prompts as the host gives them')
})

test('change 3: the enum words of a working, waiting, idle and ended session are the new ones', (t) => {
  fakeClock(t, AT)
  const { s, recs, sessionMsgs } = setup()
  const words: Array<[SessionState, string]> = [['busy', 'busy'], ['your_turn', 'your_turn'], ['resting', 'resting'], ['over', 'over']]
  recs.upsertSession('s1', {})
  for (const [state, word] of words) {
    recs.setState('s1', state)
    assert.equal(sessionMsgs().at(-1).chat.condition, word)
  }
  recs.setState('s1', 'launching')
  assert.equal(recs.view(recs.getSession('s1')!).condition, 'launching')
  // The old words are gone from every message sent.
  const wire = JSON.stringify(sessionMsgs())
  for (const old of ['"working"', '"needs_you"', '"idle"', '"ended"', '"starting"', '"terminal"', '"hypernova"', '"mac_restart"']) {
    assert.ok(!wire.includes(old), `${old} was sent`)
  }
  // Where it started, and what closed it.
  assert.equal(recs.view(recs.getSession('s1')!).startedIn, 'tty')
  s.managed.set('m1', { id: 'm1', cwd: '/w', providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 1 })
  assert.equal(recs.view(recs.upsertSession('m1', {})).startedIn, 'this_app')
  s.cutByRestart.add('s1')
  recs.setState('s1', 'over')
  assert.equal(recs.view(recs.getSession('s1')!).closedBy, 'computer_restart')
})

test('change 3: the messages a patch and a removal send have the new shapes (topic, the new tags, chat, ref)', (t) => {
  fakeClock(t, AT)
  const { recs, sent } = setup()
  recs.upsertSession('sess-gone', { heading: 'Going' })
  recs.upsertSession('sess-gone', { heading: 'Gone soon' })
  recs.resend('sess-gone')
  assert.equal(sent.length, 3)
  for (const m of sent) {
    assert.deepEqual(Object.keys(m).sort(), ['chat', 'topic'])
    assert.equal(m.topic, 'chat.changed')
    assert.equal(m.chat.ref, 'sess-gone')
  }
  recs.removeRecord('sess-gone')
  assert.deepEqual(sent.at(-1), { topic: 'chat.gone', ref: 'sess-gone' })          // wire/after/ws-session-removed.json
  const old = '00000000-0000-4000-8000-000000000001'
  recs.upsertSession(old, {})
  recs.removeRecord(old, '00000000-0000-4000-8000-000000000002')
  assert.deepEqual(sent.at(-1), {                                                    // wire/after/ws-session-replaced.json
    topic: 'chat.gone', ref: old, replacedBy: '00000000-0000-4000-8000-000000000002',
  })
  assert.ok(!JSON.stringify(sent).includes('"t":'), 'no message is keyed t')
})

test('change 3: whole messages match the fixtures in wire/after', (t) => {
  fakeClock(t, AT)
  const { s, recs, sent } = setup()
  // ws-session-elsewhere.json: open in a terminal of its own.
  recs.upsertSession('sess-elsewhere', { workFolder: '/home/me/Projects/app-parser-fix', pid: 4242, inquiry: null })
  assert.deepEqual(sent.at(-1), { topic: 'chat.changed', chat: plain({
    ref: 'sess-elsewhere', workFolder: '/home/me/Projects/app-parser-fix', workspaceName: 'app-parser-fix',
    inquiry: null, removeLeavesOpen: true,
  }) })
  // ws-session.json: a claude agents job Claude Code marked failed.
  s.jobs.set('sess-died', 'died0001')
  s.died.set('sess-died', { reason: 'exit 1 — Error: the API refused the request' })
  recs.upsertSession('sess-died', { workFolder: '/home/me/Projects/app-parser-fix', heading: 'Crashy', inquiry: null })
  assert.deepEqual(sent.at(-1), { topic: 'chat.changed', chat: plain({
    ref: 'sess-died', heading: 'Crashy', workFolder: '/home/me/Projects/app-parser-fix', workspaceName: 'app-parser-fix',
    inquiry: null, runsAsJob: 'died0001', engineBusy: false, died: { cause: 'exit 1 — Error: the API refused the request' },
    upcomingEdit: true,
  }) })
  // ws-session-turn.json: a turn on a tool call.
  const id = 'c0ffee00-0000-4000-8000-00000000f00d'
  recs.upsertSession(id, {
    workFolder: '/home/me/Projects/app', condition: 'busy', busyWith: 'Bash: gh run watch 123',
    parse: parseOf({ turnAt: AT, output: 2900, events: [call('c1', 'npm run build'), call('c2', 'npm test')] }),
  })
  assert.deepEqual(sent.at(-1), { topic: 'chat.changed', chat: plain({
    ref: id, workFolder: '/home/me/Projects/app', workspaceName: 'app', condition: 'busy', busyWith: 'Bash: gh run watch 123',
    roundLaunchTime: AT,
    round: { waitedMs: 0, waitingSince: null, units: 2900, currentTool: { function: 'Bash', invocation: 'npm test', launchTime: AT, inFlight: 2 } },
  }) })
  // ws-session-turn-waiting.json: the same turn, waiting on the person.
  recs.removeRecord(id)
  recs.upsertSession(id, {
    workFolder: '/home/me/Projects/app', condition: 'your_turn', busyWith: 'wants to run git push',
    parse: parseOf({ turnAt: AT, output: 2900 }),
  })
  assert.deepEqual(sent.at(-1), { topic: 'chat.changed', chat: plain({
    ref: id, workFolder: '/home/me/Projects/app', workspaceName: 'app', condition: 'your_turn', busyWith: 'wants to run git push',
    roundLaunchTime: AT, round: { waitedMs: 0, waitingSince: AT, units: 2900, currentTool: null },
  }) })
})

test('change 3: a record made from a saved Managed record (old names, as on disk) shows them under the new names', (t) => {
  fakeClock(t, AT)
  const { s, recs, sent } = setup()
  // As sessions.json holds it: the server's own names, unchanged by the rename.
  const onDisk = '{"id":"m1","cwd":"/home/me/Projects/app","providerId":"openrouter-1","model":"gpt-test","permissionMode":"acceptEdits","createdAt":1700000000000,"title":"Port the parser","engine":"sdk","effort":"high"}'
  const m = JSON.parse(onDisk) as Managed
  s.managed.set('m1', m)
  // The caller makes the record in the session's folder (a new record's folder comes from the patch, as before).
  const r = recs.upsertSession('m1', { workFolder: m.cwd })
  const v = sent.at(-1).chat
  assert.deepEqual(v, recs.view(r))
  assert.equal(v.ref, 'm1')
  assert.equal(v.workFolder, '/home/me/Projects/app')
  assert.equal(v.workspaceName, 'app')
  assert.equal(v.llm, 'gpt-test')
  assert.equal(v.backendRef, 'openrouter-1')
  assert.equal(v.askMode, 'acceptEdits')
  assert.equal(v.madeTime, 1700000000000)
  assert.equal(v.heading, 'Port the parser')
  assert.equal(v.depth, 'high')
  assert.equal(v.startedIn, 'this_app')
  assert.equal(v.canSkipAsking, true)
  for (const k of ['id', 'cwd', 'providerId', 'model', 'permissionMode', 'createdAt', 'title', 'effort', 'engine']) {
    assert.ok(!(k in v), `the disk name ${k} reached a phone`)
  }
  // The saved record itself is left as it was.
  assert.equal(JSON.stringify(m), onDisk)
})

test('change 3: a Blocker keeps its names, and as a session\'s heldUp takes the session\'s names and cause words', (t) => {
  fakeClock(t, AT)
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  const words: Array<[string, string]> = [
    ['limit', 'cap_hit'], ['provider', 'backend'], ['no_credit', 'credit_out'], ['no_subscription', 'plan_absent'],
    ['on_hold', 'paused_now'], ['signed_in', 'signed_in'], ['something_new', 'something_new'],
  ]
  for (const [kind, cause] of words) {
    const b = { kind, text: `blocked: ${kind}`, resetsAt: 5 }
    recs.blockSession('s1', b)
    assert.deepEqual(s.calls.filter((c) => c.fn === 'noteBlocker').at(-1)!.args[0], b, 'the host hears the Blocker as it is')
    assert.deepEqual(r.heldUp, { cause, content: `blocked: ${kind}`, refillTime: 5, wakeTime: null })
  }
})
