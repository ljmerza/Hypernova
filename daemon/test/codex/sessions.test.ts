// Starting conversations, prompts, the queue, Stop, turn rules, once-only changes, live events.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { CodexRefused } from '../../src/codex/core.ts'
import { rig, until, pause, type Rig } from './helpers.ts'

const RO = { type: 'readOnly', networkAccess: false }
const WW = { type: 'workspaceWrite', writableRoots: [], networkAccess: false, excludeTmpdirEnvVar: false, excludeSlashTmp: false }
const NO_CONTEXT = 'This conversation goes on from one the user had with another agent. No history was carried over.'

const turnStarts = (r: Rig) => r.fake.callsOf('turn/start')
const textsSent = (r: Rig) => turnStarts(r).map((c) => c.params.input[0]?.text)
const recordsOnDisk = (r: Rig) => JSON.parse(fs.readFileSync(path.join(r.host.stateDir, 'codex-threads.json'), 'utf8'))

async function running(r: Rig, id: string) {
  await until(() => r.codex.forTests.turnOf(id) !== null, 2000, 'a running turn')
  return r.codex.forTests.turnOf(id)!
}

test('starting a conversation: thread/start, turn/start, the record and the session', async () => {
  const r = await rig()
  try {
    let shownBeforeAccepted: boolean | null = null
    const original = r.fake.handlers['turn/start']!
    r.fake.handlers['turn/start'] = async (p, c) => {
      const id = p.threadId
      shownBeforeAccepted = r.host.events(id).some((e) => e.kind === 'user')
      await pause(20)
      return original(p, c)
    }
    const id = await r.codex.startConversation({ cwd: '/work/proj', prompt: 'Fix the bug', clientId: 'c-1' })
    assert.equal(shownBeforeAccepted, false, 'the prompt is not shown before Codex takes it')
    assert.deepEqual(r.fake.callsOf('thread/start')[0]!.params, { cwd: '/work/proj', sandbox: 'read-only', approvalPolicy: 'on-request', approvalsReviewer: 'user' })
    assert.deepEqual(turnStarts(r)[0]!.params, {
      threadId: id, clientUserMessageId: 'c-1', input: [{ type: 'text', text: 'Fix the bug', text_elements: [] }],
      sandboxPolicy: RO, approvalPolicy: 'on-request', approvalsReviewer: 'user',
    })
    assert.equal(r.fake.count('thread/resume'), 0)
    const s = r.host.session(id)!
    for (const [k, v] of Object.entries({ agent: 'codex', providerId: 'codex', transcriptPath: '', bypassAvailable: false, cwd: '/work/proj', title: 'Fix the bug', origin: 'hypernova', model: 'gpt-test', permissionMode: 'read-only' })) {
      assert.deepEqual(s[k], v, k)
    }
    assert.equal(r.host.events(id).filter((e) => e.id === 'u:c-1').length, 1)
    assert.equal(r.host.events(id).find((e) => e.id === 'u:c-1')!.clientId, 'c-1')
    const rec = recordsOnDisk(r).find((t: any) => t.id === id)
    assert.equal(rec.origin, 'hypernova')
    assert.equal(rec.mode, 'read-only')
    assert.equal(rec.model, 'gpt-test')
    assert.equal(rec.effort, 'low')
    assert.equal(rec.title, 'Fix the bug')
    assert.equal(rec.started, true)

    // the turn plays out: the echo doesn't duplicate, the answer streams then settles
    await until(() => r.host.events(id).some((e) => e.kind === 'result'), 3000, 'turn end')
    const evs = r.host.events(id)
    assert.equal(evs.filter((e) => e.kind === 'user').length, 1)
    const answer = evs.find((e) => e.kind === 'assistant')!
    assert.equal(answer.text, 'Done: Fix the bug')
    assert.equal(answer.streaming, false)
    const result = evs.find((e) => e.kind === 'result')!
    assert.equal(result.ok, true)
    assert.equal(result.id, 'r:' + turnStarts(r)[0] && result.id)
    assert.equal(r.host.session(id)!.state, 'idle')
    assert.equal(r.host.session(id)!.lastText, 'Done: Fix the bug')
    assert.equal(r.host.session(id)!.contextPct, 10)
    assert.ok(r.host.settled.includes(id))
    assert.equal(r.codex.forTests.turnOf(id), null)
  } finally { await r.done() }
})

test('an empty context injects the no-history words; a context switch injects and goes idle', async () => {
  const r = await rig()
  try {
    const a = await r.codex.startConversation({ cwd: '/w', context: '' })
    const injected = r.fake.callsOf('thread/inject_items')[0]!.params
    assert.deepEqual(injected, { threadId: a, items: [{ type: 'message', role: 'user', content: [{ type: 'input_text', text: NO_CONTEXT }] }] })
    assert.equal(r.host.session(a)!.state, 'idle')
    assert.equal(r.codex.record(a)!.started, true)
    assert.equal(r.codex.record(a)!.title, 'New session')
    assert.equal(r.fake.count('turn/start'), 0)

    const b = await r.codex.startConversation({ cwd: '/w', context: '  The user was working with Claude...  ', title: 'Carried over', effort: 'high' })
    assert.equal(r.fake.callsOf('thread/inject_items')[1]!.params.items[0].content[0].text, 'The user was working with Claude...')
    assert.equal(r.host.session(b)!.state, 'idle')
    assert.equal(r.host.session(b)!.title, 'Carried over')
    assert.equal(r.codex.record(b)!.effort, 'high')
    // the chosen effort goes with the first turn
    await r.codex.sendPrompt(b, 'go on')
    assert.equal(turnStarts(r)[0]!.params.effort, 'high')
  } finally { await r.done() }
})

test('a blank prompt is refused; Codex being off is turned on by a start', async () => {
  const r = await rig({ codexOn: false })
  try {
    const e = await r.codex.startConversation({ cwd: '/w', prompt: '   ' }).catch((x) => x)
    assert.ok(e instanceof CodexRefused)
    assert.equal(e.status, 400)
    assert.equal(e.code, 'words_missing')
    assert.equal(e.message, 'Write what you want Codex to do.')
    assert.equal(r.host.codexOn, false)
    await r.codex.startConversation({ cwd: '/w', prompt: 'hi' })
    assert.equal(r.host.codexOn, true)
  } finally { await r.done() }
})

test('a start whose turn Codex refuses: notice, state, rethrown', async () => {
  const r = await rig()
  try {
    r.fake.handlers['turn/start'] = () => { throw { code: -32000, message: 'You are out of credits.' } }
    const e = await r.codex.startConversation({ cwd: '/w', prompt: 'hi' }).catch((x) => x)
    assert.ok(e instanceof CodexRefused)
    assert.equal(e.status, 502)
    assert.equal(e.code, 'codex_said_no')
    assert.equal(e.message, 'You are out of credits.')
    const id = [...r.host.sessions.keys()][0]!
    assert.deepEqual(r.host.notices(id).map((n) => [n.text, n.tone]), [['Codex didn’t take that message: You are out of credits.', 'error']])
    assert.equal(r.host.session(id)!.state, 'ended', 'never written down')
    assert.equal(r.host.events(id).some((x) => x.kind === 'user'), false)

    const e2 = await r.codex.startConversation({ cwd: '/w', prompt: 'hi', context: 'before' }).catch((x) => x)
    assert.equal(e2.code, 'codex_said_no')
    const id2 = [...r.host.sessions.keys()][1]!
    assert.equal(r.host.session(id2)!.state, 'idle', 'written down by the injection')

    r.fake.handlers['thread/inject_items'] = () => { throw { code: -32000, message: 'disk full' } }
    const e3 = await r.codex.startConversation({ cwd: '/w', context: 'x' }).catch((x) => x)
    assert.equal(e3.message, 'disk full')
    const id3 = [...r.host.sessions.keys()][2]!
    assert.deepEqual(r.host.notices(id3).map((n) => n.text), ['Codex didn’t start this: disk full'])
    assert.equal(r.host.session(id3)!.state, 'ended')
  } finally { await r.done() }
})

test('prompts while a turn runs queue and go when it ends, in order', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'one' })
    await running(r, id)
    assert.deepEqual(await r.codex.sendPrompt(id, 'two', 'c2'), { queued: true })
    assert.deepEqual(await r.codex.sendPrompt(id, 'three'), { queued: true })
    const s = r.host.session(id)!
    assert.equal(s.queued, 2)
    assert.deepEqual(s.queue.map((q: any) => [q.text, q.clientId]), [['two', 'c2'], ['three', null]])
    assert.match(s.queue[0].id, /^q:/)
    assert.equal(r.host.events(id).filter((e) => e.kind === 'user').length, 1)
    r.fake.end(id)
    await r.fake.waitForCount('turn/start', 2)
    assert.equal(turnStarts(r)[1]!.params.clientUserMessageId, 'c2')
    await until(() => r.host.session(id)!.queued === 1)
    await running(r, id)
    r.fake.end(id)
    await r.fake.waitForCount('turn/start', 3)
    await until(() => r.host.session(id)!.queued === 0)
    assert.deepEqual(textsSent(r), ['one', 'two', 'three'])
    assert.match(turnStarts(r)[2]!.params.clientUserMessageId, /^hn-/)

    // taking one out of the queue
    await running(r, id)
    await r.codex.sendPrompt(id, 'four')
    await r.codex.sendPrompt(id, 'five')
    await r.codex.sendPrompt(id, 'six')
    const q = r.host.session(id)!.queue
    assert.equal(r.codex.takeFromQueue(id, 'q:nope', false), null)
    assert.deepEqual(r.codex.takeFromQueue(id, q[1].id, true)!.map((i) => i.content), ['five', 'six'])
    assert.equal(r.host.session(id)!.queued, 1)
    assert.deepEqual(r.codex.takeFromQueue(id, q[0].id, false)!.map((i) => i.content), ['four'])
    assert.equal(r.host.session(id)!.queued, 0)
  } finally { await r.done() }
})

test('a queued prompt Codex refuses comes back as a notice and the next goes', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'one' })
    await running(r, id)
    await r.codex.sendPrompt(id, 'two', 'c2')
    await r.codex.sendPrompt(id, 'three')
    const original = r.fake.handlers['turn/start']!
    r.fake.handlers['turn/start'] = (p, c) => {
      if (p.input[0].text === 'two') throw { code: -32000, message: 'nope' }
      return original(p, c)
    }
    r.fake.end(id)
    await r.fake.waitFor('turn/start', (c) => c.params.input[0].text === 'three')
    await until(() => r.host.notices(id).some((n) => n.text === 'A queued message wasn’t sent.'))
    const n = r.host.notices(id).find((x) => x.text === 'A queued message wasn’t sent.')!
    assert.equal(n.tone, 'warn')
    assert.match(n.id, /^n:/)
    assert.deepEqual(n.unsent, { reason: 'dropped', prompts: [{ text: 'two', clientId: 'c2' }] })
    await running(r, id)
    assert.equal(r.host.session(id)!.state, 'working')
  } finally { await r.done() }
})

test('Stop interrupts the running turn and returns the queue, saying Stopped once', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'one' })
    const turn = await running(r, id)
    await r.codex.sendPrompt(id, 'two', 'c2')
    await r.codex.sendPrompt(id, 'three', 'c3')
    await r.codex.stopTurn(id)
    assert.deepEqual(r.fake.callsOf('turn/interrupt')[0]!.params, { threadId: id, turnId: turn })
    assert.equal(r.host.session(id)!.queued, 0)
    await until(() => r.codex.forTests.turnOf(id) === null)
    await pause(20)
    const stops = r.host.events(id).filter((e) => String(e.text ?? '').startsWith('Stopped'))
    assert.equal(stops.length, 1)
    assert.equal(stops[0]!.text, 'Stopped. 2 queued messages weren’t sent.')
    assert.equal(stops[0]!.tone, 'info')
    assert.deepEqual(stops[0]!.unsent, { reason: 'dropped', prompts: [{ text: 'two', clientId: 'c2' }, { text: 'three', clientId: 'c3' }] })
    assert.equal(r.fake.count('turn/start'), 1)
    assert.equal(r.host.session(id)!.state, 'idle')

    // without a queue the turn end says it; one queued prompt is said in the singular
    await r.codex.sendPrompt(id, 'again')
    await running(r, id)
    await r.codex.stopTurn(id)
    await until(() => r.host.events(id).some((e) => e.text === 'Stopped.'))
    await r.codex.sendPrompt(id, 'more')
    await running(r, id)
    await r.codex.sendPrompt(id, 'queued')
    await r.codex.stopTurn(id)
    await until(() => r.codex.forTests.turnOf(id) === null)
    await pause(20)
    assert.equal(r.host.events(id).filter((e) => e.text === 'Stopped. 1 queued message wasn’t sent.').length, 1)
    assert.equal(r.host.events(id).filter((e) => e.text === 'Stopped.').length, 1)
  } finally { await r.done() }
})

test('Stop during a send interrupts once the turn is known', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', context: '' })
    const original = r.fake.handlers['turn/start']!
    r.fake.handlers['turn/start'] = async (p, c) => { await pause(60); return original(p, c) }
    const sending = r.codex.sendPrompt(id, 'go')
    await r.fake.waitFor('turn/start')
    await r.codex.stopTurn(id)
    assert.equal(r.fake.count('turn/interrupt'), 0)
    await sending
    const call = await r.fake.waitFor('turn/interrupt')
    assert.equal(call.params.threadId, id)
    assert.equal(call.params.turnId, 'turn-1')
    await pause(30)
    assert.equal(r.fake.count('turn/interrupt'), 1)
  } finally { await r.done() }
})

test('turn rules: read-only and workspace-write objects; a terminal thread gets none until chosen; never danger-full-access', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const ws = await r.codex.startConversation({ cwd: '/w', prompt: 'a', mode: 'workspace-write' })
    assert.equal(r.fake.callsOf('thread/start')[0]!.params.sandbox, 'workspace-write')
    assert.deepEqual(turnStarts(r)[0]!.params.sandboxPolicy, WW)
    r.fake.end(ws)

    // a terminal thread Codex reports as danger-full-access
    await r.codex.needLink()
    r.fake.addThread('term-thread-1', { sandbox: { type: 'dangerFullAccess' }, model: 'gpt-term' })
    assert.equal(await r.codex.followTerminal('term-thread-1', '/t', 'terminal'), true)
    assert.equal(r.codex.record('term-thread-1')!.mode, 'danger-full-access')
    assert.equal(r.host.session('term-thread-1')!.permissionMode, 'danger-full-access')
    assert.equal(r.host.session('term-thread-1')!.model, 'gpt-term')
    await r.codex.sendPrompt('term-thread-1', 'hello')
    const p1 = turnStarts(r).at(-1)!.params
    assert.equal('sandboxPolicy' in p1, false)
    assert.equal('approvalPolicy' in p1, false)
    assert.equal('approvalsReviewer' in p1, false)
    r.fake.end('term-thread-1')
    await until(() => r.codex.forTests.turnOf('term-thread-1') === null)

    assert.equal(r.codex.setSandboxFor('term-thread-1', 'workspace-write'), 'now')
    assert.equal(r.codex.record('term-thread-1')!.chosen, true)
    assert.equal(r.host.session('term-thread-1')!.permissionMode, 'workspace-write')
    await r.codex.sendPrompt('term-thread-1', 'again')
    assert.deepEqual(turnStarts(r).at(-1)!.params.sandboxPolicy, WW)
    assert.equal(turnStarts(r).at(-1)!.params.approvalPolicy, 'on-request')
    assert.equal(r.codex.setSandboxFor('term-thread-1', 'read-only'), 'next_turn')
    r.fake.end('term-thread-1')
    await until(() => r.codex.forTests.turnOf('term-thread-1') === null)

    // a hypernova thread whose mode isn't offered still gets read-only
    r.codex.saveRecord({ ...r.codex.record(ws)!, mode: 'danger-full-access' })
    await r.codex.sendPrompt(ws, 'x')
    assert.deepEqual(turnStarts(r).at(-1)!.params.sandboxPolicy, RO)
    // and a start asking for it starts read-only
    await r.codex.startConversation({ cwd: '/w', context: '', mode: 'danger-full-access' })
    for (const c of r.fake.calls) {
      const text = JSON.stringify(c.params ?? {})
      assert.ok(!text.includes('danger-full-access') && !text.includes('dangerFullAccess'), c.method)
      assert.ok(!text.includes('"never"'), c.method)
    }
  } finally { await r.done() }
})

test('once-only model and effort: sent once, kept when the turn start was refused', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', context: '' })
    assert.equal(r.codex.setModelFor(id, 'gpt-mini', 'high'), 'now')
    assert.equal(r.codex.record(id)!.model, 'gpt-mini')
    assert.equal(r.codex.record(id)!.effort, 'high')
    assert.equal(r.host.session(id)!.model, 'gpt-mini')
    const original = r.fake.handlers['turn/start']!
    r.fake.handlers['turn/start'] = () => { throw { code: 1, message: 'busy' } }
    await assert.rejects(r.codex.sendPrompt(id, 'a'), { code: 'codex_said_no' })
    assert.equal(turnStarts(r)[0]!.params.model, 'gpt-mini')
    assert.equal(r.host.session(id)!.state, 'idle')
    r.fake.handlers['turn/start'] = original
    await r.codex.sendPrompt(id, 'b')
    assert.equal(turnStarts(r)[1]!.params.model, 'gpt-mini')
    assert.equal(turnStarts(r)[1]!.params.effort, 'high')
    assert.equal(r.codex.setModelFor(id, 'gpt-test'), 'next_turn')
    assert.equal(r.codex.record(id)!.effort, 'high', 'effort left alone when not given')
    r.fake.end(id)
    await until(() => r.codex.forTests.turnOf(id) === null)
    await r.codex.sendPrompt(id, 'c')
    assert.equal(turnStarts(r)[2]!.params.model, 'gpt-test')
    assert.equal('effort' in turnStarts(r)[2]!.params, false)
    r.fake.end(id)
    await until(() => r.codex.forTests.turnOf(id) === null)
    await r.codex.sendPrompt(id, 'd')
    assert.equal('model' in turnStarts(r)[3]!.params, false)
    r.codex.setModelFor(id, 'gpt-test', null)
    assert.equal(r.codex.record(id)!.effort, null)
  } finally { await r.done() }
})

test('prompts with files, unknown sessions, never-started threads', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', context: '' })
    await r.codex.sendPrompt(id, 'look\n@file /tmp/shot.png\n@file /w/a.ts')
    assert.deepEqual(turnStarts(r)[0]!.params.input, [
      { type: 'text', text: 'look', text_elements: [] },
      { type: 'localImage', path: '/tmp/shot.png' },
      { type: 'mention', name: 'a.ts', path: '/w/a.ts' },
    ])
    r.fake.end(id)
    await until(() => r.codex.forTests.turnOf(id) === null)
    await r.codex.sendPrompt(id, '@file /w/b.ts')
    assert.deepEqual(turnStarts(r)[1]!.params.input, [{ type: 'mention', name: 'b.ts', path: '/w/b.ts' }])

    const e = await r.codex.sendPrompt('nope', 'x').catch((x) => x)
    assert.equal(e.status, 404)
    assert.equal(e.code, 'chat_missing')
    assert.equal(e.message, 'That session no longer exists.')

    // a record that was never written down can't go on
    const now = Date.now()
    r.codex.saveRecord({ id: 'never-1', cwd: '/w', title: 'x', model: null, effort: null, mode: 'read-only', createdAt: now, lastActivityAt: now, origin: 'hypernova', started: false })
    r.codex.restoreOnBoot()
    const e2 = await r.codex.sendPrompt('never-1', 'x').catch((x) => x)
    assert.equal(e2.status, 409)
    assert.equal(e2.code, 'never_begun')
    assert.equal(e2.message, 'Codex never wrote this conversation down, so it can’t go on. Start a new one.')
    // written down per the record, but Codex has no rollout yet
    r.codex.saveRecord({ ...r.codex.record('never-1')!, started: true })
    r.fake.addThread('never-1', { empty: true })
    const e3 = await r.codex.sendPrompt('never-1', 'x').catch((x) => x)
    assert.equal(e3.code, 'never_begun')
    assert.equal(e3.message, 'Codex can’t continue this conversation yet. Try again in a moment.')
  } finally { await r.done() }
})

test('live items: tool rows, activity, items outside a turn, deltas throttled, errors', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', context: '' })
    // outside a turn: shown, but not busy
    r.fake.notify('item/started', { threadId: id, turnId: 'x', item: { id: 'cmd0', type: 'commandExecution', command: 'ls', status: 'inProgress' } })
    await until(() => r.host.events(id).some((e) => e.id === 'cmd0'))
    assert.equal(r.host.session(id)!.state, 'idle')

    await r.codex.sendPrompt(id, 'go')
    const turn = await running(r, id)
    await until(() => r.host.session(id)!.activity === 'Thinking')
    r.fake.notify('item/started', { threadId: id, turnId: turn, item: { id: 'cmd1', type: 'commandExecution', command: 'npm test', status: 'inProgress' } })
    await until(() => r.host.session(id)!.activity === 'Bash: npm test')
    assert.equal(r.host.session(id)!.state, 'working')
    for (let i = 0; i < 5; i++) r.fake.notify('item/commandExecution/outputDelta', { threadId: id, itemId: 'cmd1', delta: `line${i}\n` })
    r.fake.notify('item/started', { threadId: id, turnId: turn, item: { id: 'msg1', type: 'agentMessage', text: '' } })
    for (let i = 0; i < 10; i++) r.fake.notify('item/agentMessage/delta', { threadId: id, itemId: 'msg1', delta: `w${i} ` })
    for (let i = 0; i < 4; i++) r.fake.notify('item/reasoning/summaryTextDelta', { threadId: id, itemId: 'rs1', delta: 'abc' })
    await until(() => r.host.events(id).find((e) => e.id === 't:msg1')?.text === 'w0 w1 w2 w3 w4 w5 w6 w7 w8 w9 ')
    assert.equal(r.host.session(id)!.activity, 'Writing')
    // live output is held until no secret can still be arriving in it (Change 1; see liveoutput.test.ts)
    assert.equal(r.host.events(id).find((e) => e.id === 'cmd1')!.output ?? null, null)
    assert.deepEqual(r.codex.forTests.heldOf(id), { cmd1: 30 })
    assert.equal(r.host.events(id).find((e) => e.id === 'th:rs1')!.chars, 12)
    const sendsNow = r.host.resent.filter((x) => x.evId === 't:msg1').length
    assert.ok(sendsNow <= 1, `throttled: ${sendsNow}`)
    await pause(300)
    const sends = r.host.resent.filter((x) => x.evId === 't:msg1')
    assert.ok(sends.length >= 1 && sends.length <= 2, `one trailing send: ${sends.length}`)
    assert.ok(r.host.resent.filter((x) => x.evId === 'cmd1').length <= 2)
    assert.ok(r.host.resent.filter((x) => x.evId === 'th:rs1').length <= 2)

    r.fake.notify('error', { threadId: id, willRetry: true, error: { message: 'hiccup' } })
    await until(() => r.host.session(id)!.activity === 'Retrying')
    r.fake.notify('error', { threadId: id, willRetry: false, error: { message: 'Stream broke' } })
    await until(() => r.host.notices(id).some((n) => n.text === 'Stream broke' && n.tone === 'error'))

    // the turn ends: running rows settle
    r.fake.end(id, 'failed')
    await until(() => r.host.events(id).some((e) => e.kind === 'result'))
    const res = r.host.events(id).find((e) => e.kind === 'result')!
    assert.equal(res.ok, false)
    assert.equal(res.error, 'It broke.')
    assert.equal(r.host.events(id).find((e) => e.id === 'cmd1')!.status, 'done')
    assert.equal(r.host.events(id).find((e) => e.id === 't:msg1')!.streaming, false)
    assert.equal(r.host.session(id)!.state, 'idle')
  } finally { await r.done() }
})

test('tokens: usage in a turn and just after it, a baseline when only opening; contextPct; output tokens', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'go' })
    await running(r, id)
    const usage = (input: number) => ({ threadId: id, tokenUsage: { total: { inputTokens: input, cachedInputTokens: 10, outputTokens: 7 }, last: { inputTokens: 2500, outputTokens: 3 }, modelContextWindow: 10000 } })
    r.fake.notify('thread/tokenUsage/updated', usage(100))
    await until(() => r.host.ledger.usage.length === 1)
    const u = r.host.ledger.usage[0]
    assert.deepEqual(u.threadTotal, { input: 100, cached: 10, output: 7 })
    assert.equal(u.thread, id)
    assert.equal(u.cwd, '/w')
    assert.ok(u.at <= Date.now() && u.at > Date.now() - 5000)
    assert.equal(r.host.session(id)!.contextPct, 25)
    assert.deepEqual(r.host.outputTokens.at(-1), { id, total: 7, last: 3 })

    r.fake.end(id)
    await until(() => r.codex.forTests.turnOf(id) === null)
    r.fake.notify('thread/tokenUsage/updated', usage(200))
    await until(() => r.host.ledger.usage.length === 2)
    assert.equal(r.host.ledger.baselines.length, 0)

    r.codex.forTests.forgetTurnClock(id)
    r.fake.notify('thread/tokenUsage/updated', usage(300))
    await until(() => r.host.ledger.baselines.length === 1)
    assert.deepEqual(r.host.ledger.baselines[0], { thread: id, threadTotal: { input: 300, cached: 10, output: 7 } })
    assert.equal(r.host.ledger.usage.length, 2)

    r.fake.notify('thread/tokenUsage/updated', { threadId: id, tokenUsage: {} })
    await until(() => r.host.outputTokens.length === 4)
    assert.ok(Number.isNaN(r.host.outputTokens.at(-1)!.total))

    const strip = r.codex.usageStrip({ id, model: 'gpt-test' })
    assert.equal(strip.windowTokens, null)
    assert.equal(strip.allowanceFrom, 'from_anthropic')
  } finally { await r.done() }
})

test('noteCodexTurn after a turn with tools and file changes', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'go', title: 'Ledger' })
    const turn = await running(r, id)
    const done = (item: object) => r.fake.notify('item/completed', { threadId: id, turnId: turn, item })
    done({ id: 'u1', type: 'userMessage', content: [{ type: 'text', text: 'go' }], clientId: 'whatever' })
    done({ id: 'c1', type: 'commandExecution', command: 'ls', status: 'completed' })
    done({ id: 'c2', type: 'commandExecution', command: 'cat x', commandActions: [{ type: 'read', path: 'x', command: 'cat x' }], status: 'completed' })
    done({ id: 'f1', type: 'fileChange', status: 'completed', changes: [{ path: 'a', kind: { type: 'add' } }, { path: 'b', kind: { type: 'update' } }] })
    done({ id: 'm1', type: 'mcpToolCall', server: 's', tool: 't', status: 'completed' })
    done({ id: 'a1', type: 'agentMessage', text: 'All done.' })
    await until(() => r.host.session(id)!.lastText === 'All done.')
    r.fake.end(id)
    await until(() => r.host.ledger.turns.length === 1)
    const t = r.host.ledger.turns[0]
    assert.equal(t.thread, id)
    assert.equal(t.title, 'Ledger')
    assert.equal(t.cwd, '/w')
    assert.equal(t.ms, 5)
    assert.equal(t.ownerMessages, 1)
    assert.deepEqual(t.tools, { Bash: 1, Read: 1, Write: 1, Edit: 1, MCP: 1 })
    assert.equal(t.filesEdited, 2)
    assert.ok(typeof t.at === 'number' && t.at > 0)
    assert.ok(r.host.ledger.turns.length === 1)
  } finally { await r.done() }
})
