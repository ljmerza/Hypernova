// One named test (or more) for each rule in "Security rules", over real loopback HTTP.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, describe, test } from 'node:test'
import { err, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

describe('rule 1: an approval is answered only by a valid decision', () => {
  test('rule 1: a verdict outside grant/refuse/remember/chat answers nothing', async () => {
    for (const verdict of [undefined, 'yes', 'GRANT', 1, null, ['grant'], 'allow', 'deny', 'always', 'session']) {
      const res = await r.ask('POST', '/api/permits/a1', { body: { verdict }, as: 'phone1' })
      assert.deepEqual(err(res), { status: 400, code: 'verdict_wrong', message: 'Answer with grant, refuse, remember or chat.' })
    }
    // the old key isn't read
    assert.equal(err(await r.ask('POST', '/api/permits/a1', { body: { decision: 'grant' }, as: 'phone1' })).code, 'verdict_wrong')
    assert.equal(r.fake.of('answerApproval').length, 0)
    assert.equal(r.fake.of('noteDecision').length, 0)
  })

  test('rule 1: a malformed Always choice (bad_scope, bad_rule) answers nothing', async () => {
    for (const [code, cause] of [['bad_scope', 'bad_scope'], ['bad_rule', 'rule_unreadable'], ['rule_unreadable', 'rule_unreadable']]) {
      r.fake.set('readAlwaysChoice', () => { throw Object.assign(new Error(`words for ${code}`), { code }) })
      const res = await r.ask('POST', '/api/permits/a1', { body: { verdict: 'remember', reach: 'x' }, as: 'phone1' })
      assert.deepEqual(err(res), { status: 400, code: cause, message: `words for ${code}` })
    }
    assert.equal(r.fake.of('answerApproval').length, 0)
    assert.equal(r.fake.of('noteDecision').length, 0)
  })

  test('rule 1: a well-formed Always is answered with its choice read first', async () => {
    r.fake.set('readAlwaysChoice', () => ({ rule: 'Bash(ls:*)' }))
    const res = await r.ask('POST', '/api/permits/a1', { body: { verdict: 'remember', sentence: 'm', responses: { q: 1 } }, as: 'phone1' })
    assert.equal(res.status, 200)
    assert.deepEqual(res.body, { success: true })
    assert.deepEqual(r.fake.of('answerApproval'), [['a1', { verdict: 'remember', sentence: 'm', responses: { q: 1 }, always: { rule: 'Bash(ls:*)' } }, 'phone']])
    const order = r.fake.calls.map(c => c.name).filter(n => n === 'readAlwaysChoice' || n === 'answerApproval')
    assert.deepEqual(order, ['readAlwaysChoice', 'answerApproval'])
  })

  test('rule 1: by is mac only for the admin token', async () => {
    await r.ask('POST', '/api/permits/a1', { body: { verdict: 'grant' }, as: 'admin' })
    await r.ask('POST', '/api/permits/a2', { body: { verdict: 'refuse' }, as: 'phone1' })
    await r.ask('POST', '/api/permits/a3', { body: { verdict: 'chat' } })
    assert.deepEqual(r.fake.of('answerApproval').map(a => [a[0], a[2]]), [['a1', 'mac'], ['a2', 'phone'], ['a3', 'phone']])
    const plain = r.fake.of('answerApproval')[1]![1] as Record<string, unknown>
    assert.equal('always' in plain, false)
  })

  test('rule 1: a second answer is 409 settled_already and is not counted', async () => {
    let answered = false
    r.fake.set('answerApproval', () => { if (answered) return false; answered = true; return true })
    const first = await r.ask('POST', '/api/permits/a1', { body: { verdict: 'grant' }, as: 'phone1' })
    assert.equal(first.status, 200)
    const second = await r.ask('POST', '/api/permits/a1', { body: { verdict: 'grant' }, as: 'phone1' })
    assert.deepEqual(second.body, { refusal: { cause: 'settled_already', sentence: 'This was already answered.' } })
    assert.deepEqual(err(second), { status: 409, code: 'settled_already', message: 'This was already answered.' })
    assert.equal(r.fake.of('noteDecision').length, 1)
    assert.deepEqual(r.fake.of('noteDecision')[0]![0] && { deviceId: (r.fake.of('noteDecision')[0]![0] as any).deviceId, admin: (r.fake.of('noteDecision')[0]![0] as any).admin }, { deviceId: 'phone1', admin: false })
  })
})

describe('rule 2: allow several only within one session', () => {
  const bad = 'Name the asks to allow.'
  test('rule 2: the shape checks refuse 0, 51, a non-string and a bad id, counting nothing', async () => {
    r.fake.addSession({ ref: 's1' })
    const shapes: unknown[] = [
      undefined, 'a', [], Array.from({ length: 51 }, (_, i) => `a${i}`), ['ok', 3], ['ok', ''], ['a/b'], ['a b'], ['x'.repeat(65)], ['..'],
    ]
    for (const ids of shapes) {
      const res = await r.ask('POST', '/api/chats/s1/grant-all', { body: { refs: ids }, as: 'phone1' })
      assert.deepEqual(err(res), { status: 400, code: 'ref_list_wrong', message: bad }, JSON.stringify(ids))
    }
    assert.equal(r.fake.of('allowSeveral').length, 0)
    assert.equal(r.fake.of('noteDecision').length, 0)
  })

  test('rule 2: another session’s ask (allowSeveral null) is refused with nothing counted', async () => {
    r.fake.addSession({ ref: 's1' })
    r.fake.set('allowSeveral', () => null)
    const res = await r.ask('POST', '/api/chats/s1/grant-all', { body: { refs: ['a1', 'other'] }, as: 'phone1' })
    assert.deepEqual(err(res), { status: 400, code: 'ref_list_wrong', message: 'Only this session’s commands can be allowed together.' })
    assert.equal(r.fake.of('noteDecision').length, 0)
  })

  test('rule 2: 1 and 50 asks pass, each allowed one counted once', async () => {
    r.fake.addSession({ ref: 's1' })
    r.fake.set('allowSeveral', (_id, ids) => ({ granted: ids.slice(0, 2), vanished: ids.slice(2) }))
    const fifty = Array.from({ length: 50 }, (_, i) => `a_${i}-x`)
    const res = await r.ask('POST', '/api/chats/s1/grant-all', { body: { refs: fifty }, as: 'admin' })
    assert.equal(res.status, 200)
    assert.deepEqual(res.body, { granted: fifty.slice(0, 2), vanished: fifty.slice(2) })
    assert.deepEqual(r.fake.of('allowSeveral'), [['s1', fifty, 'mac']])
    assert.equal(r.fake.of('noteDecision').length, 2)
    const one = await r.ask('POST', '/api/chats/s1/grant-all', { body: { refs: ['x'.repeat(64)] }, as: 'phone1' })
    assert.equal(one.status, 200)
    assert.equal(r.fake.of('allowSeveral')[1]![2], 'phone')
  })
})

describe('rule 3: rules leave masked', () => {
  test('rule 3: every list of every source goes through maskRule; no secret leaves', async () => {
    r.fake.addSession({ ref: 's1' })
    const secret = 'Bash(curl -H token=SECRET123 x)'
    r.fake.set('sessionRules', () => [secret, 'Read', secret])
    r.fake.set('rulesInEffect', (_cwd, session) => ({
      settingFiles: [
        { layer: 'session', allow: session.allow, ask: [secret], deny: [] },
        { layer: 'project', allow: ['Edit'], ask: [], deny: [secret, 'WebFetch(token=ABC)'] },
      ],
      note: 'x',
    }))
    const res = await r.ask('GET', '/api/chats/s1/rules-in-force', { as: 'phone1' })
    assert.equal(res.status, 200)
    assert.equal(JSON.stringify(res.body).includes('SECRET123'), false)
    assert.equal(JSON.stringify(res.body).includes('ABC'), false)
    assert.deepEqual(res.body, {
      rulesInForce: {
        note: 'x',
        settingFiles: [
          { layer: 'session', allow: ['Bash(curl -H token=••• x)', 'Read'], ask: ['Bash(curl -H token=••• x)'], deny: [] },
          { layer: 'project', allow: ['Edit'], ask: [], deny: ['Bash(curl -H token=••• x)', 'WebFetch(token=•••)'] },
        ],
      },
    })
    // the session's own rules go in without repeats, in first-seen order
    assert.deepEqual(r.fake.of('rulesInEffect')[0]![1], { allow: [secret, 'Read'] })
    assert.equal(r.fake.of('maskRule').length, 6)
  })
})

describe('rule 4: a sub-agent’s id is checked before it’s used', () => {
  test('rule 4: .., an encoded /, and what validAgentId refuses never reach agentEvents', async () => {
    r.fake.addSession({ ref: 's1' })
    for (const raw of ['..%2F..%2Fetc', 'a%2Fb', '..%2F', 'a..b', 'ZZZ', '%2E%2E%2Fx', 'abc%5Cdef', '%E0%A4%A', 'ab%00']) {
      const res = await r.ask('GET', `/api/chats/s1/workers/${raw}/posts`, { as: 'phone1' })
      assert.deepEqual(err(res), { status: 400, code: 'unknown_engine', message: 'That isn’t an agent of this session.' }, raw)
    }
    // a bare ".." segment is folded away by URL parsing: the path is then another route's, never this one
    for (const raw of ['..', '%2e%2e']) {
      await r.ask('GET', `/api/chats/s1/workers/${raw}/posts`, { as: 'phone1' })
    }
    assert.equal(r.fake.of('agentEvents').length, 0)
  })

  test('rule 4: a refused id is refused even when validAgentId would take anything', async () => {
    r.fake.addSession({ ref: 's1' })
    r.fake.set('validAgentId', () => true)
    for (const raw of ['..%2Fx', 'a%2Fb', 'a%5Cb']) {
      const res = await r.ask('GET', `/api/chats/s1/workers/${raw}/posts`)
      assert.equal(err(res).code, 'unknown_engine', raw)
    }
    assert.equal(r.fake.of('agentEvents').length, 0)
  })

  test('rule 4: a good id reaches agentEvents decoded', async () => {
    r.fake.addSession({ ref: 's1' })
    const res = await r.ask('GET', '/api/chats/s1/workers/abc123/posts?fromMark=e9&most=5')
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('agentEvents'), [['s1', 'abc123', 5, 'e9']])
  })
})

describe('rule 5: a terminal ticket is the asking device’s', () => {
  test('rule 5: terminalTicket gets call.deviceId', async () => {
    r.fake.addSession({ ref: 's1' })
    r.fake.set('termOf', () => 't1')
    const res = await r.ask('POST', '/api/chats/s1/tty', { as: 'phoneA' })
    assert.deepEqual(res.body, { ttyRef: 't1', link: '/api/ttys/t1/live?pass=tk-t1-phoneA' })
    await r.ask('POST', '/api/chats/s1/tty', { as: 'admin' })
    assert.deepEqual(r.fake.of('terminalTicket'), [['t1', 'phoneA'], ['t1', null]])
  })
})

describe('rule 6: never pressed into a terminal that shows another session', () => {
  test('rule 6: a drifted terminal refuses a mode change without switchTermMode', async () => {
    r.fake.addSession({ ref: 'session-long-id' })
    r.fake.set('termOf', () => 't1')
    r.fake.set('attachDrifted', () => true)
    const res = await r.ask('POST', '/api/chats/session-long-id/ask-mode', { body: { askMode: 'plan' } })
    assert.deepEqual(err(res), { status: 409, code: 'tty_occupied', message: 'The terminal shows another session. Try again in a moment.' })
    assert.equal(r.fake.of('switchTermMode').length, 0)
    assert.equal(r.fake.of('pressKeys').length, 0)
    assert.deepEqual(r.fake.of('log'), [['mode change refused', 'session-', 'plan', 'tty_occupied']])
  })

  test('rule 6: a job whose terminal didn’t open refuses without switchTermMode', async () => {
    r.fake.addSession({ ref: 's1' })
    r.fake.set('claudeAgentsOn', () => true)
    r.fake.set('agentJobOf', () => 'job1')
    r.fake.set('attachAgentsTerm', async () => null)
    const res = await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'acceptEdits' } })
    assert.deepEqual(err(res), { status: 409, code: 'tty_occupied', message: 'The background session didn’t open. Try again in a moment.' })
    assert.deepEqual(r.fake.of('attachAgentsTerm'), [['s1', r.fake.dir, 'job1']])
    assert.equal(r.fake.of('switchTermMode').length, 0)
  })

  test('rule 6: Bypass is refused without pressing when the session can’t have it', async () => {
    r.fake.addSession({ ref: 's1', canSkipAsking: false })
    r.fake.set('termOf', () => 't1')
    const res = await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'bypassPermissions' } })
    assert.deepEqual(err(res), { status: 409, code: 'ask_mode_not_offered', message: 'This session wasn’t started with “bypass permissions”, so it can’t switch to it.' })
    assert.equal(r.fake.of('switchTermMode').length, 0)
    // canSkipAsking missing is not "exactly false": the terminal is asked
    r.fake.sessions.get('s1')!.canSkipAsking = undefined
    const ok = await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'bypassPermissions' } })
    assert.equal(ok.status, 200)
    assert.deepEqual(r.fake.of('switchTermMode'), [['t1', 'bypassPermissions']])
  })
})

describe('rule 7: a stale menu answer is refused', () => {
  test('rule 7: another showing of the same menu, or none, is refused and answerMenu isn’t called', async () => {
    const rec = r.fake.addSession({ ref: 's1', dialog: { ref: 'm1', appearTime: 100 } })
    r.fake.set('termOf', () => 't1')
    const gone = { status: 409, code: 'dialog_closed', message: 'That menu isn’t in the terminal any more.' }
    assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 'm1', appearTime: 99, selection: 1 } })), gone)
    assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 'm2', appearTime: 100, selection: 1 } })), gone)
    rec.dialog = null
    assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 'm1', appearTime: 100, selection: 1 } })), gone)
    assert.equal(r.fake.of('answerMenu').length, 0)
    rec.dialog = { ref: 'm1', appearTime: 100 }
    const ok = await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 'm1', appearTime: 100, selection: 1 } })
    assert.equal(ok.status, 200)
    assert.deepEqual(r.fake.of('answerMenu'), [['t1', 'm1', { choice: 1, alt: false, cancel: false }]])
  })
})

describe('rule 8: no fork from these routes', () => {
  test('rule 8: retitle sends with noFork', async () => {
    r.fake.addSession({ ref: 's1' })
    r.fake.set('termOf', () => 't1')
    const res = await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'New  name' } })
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('promptSession'), [['s1', '/rename New name', { noFork: true }]])
  })

  test('rule 8: Allow & retry sends with noFork', async () => {
    r.fake.addSession({ ref: 's1' })
    r.fake.set('retryBlocked', async (_id, _bid, send) => send('s2', 'run it again'))
    const res = await r.ask('POST', '/api/chats/s1/stopped-calls/b1/again')
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('promptSession'), [['s2', 'run it again', { noFork: true }]])
    assert.deepEqual(res.body, { chat: { view: 's2', heading: null, askMode: null }, addedToUpcoming: false, stoppedCalls: [] })
  })
})

describe('rule 9: removing from the home list', () => {
  test('rule 9: a terminal the server doesn’t hold is left open (leaveOpen true)', async () => {
    r.fake.addSession({ ref: 's1', pid: 4242 })
    r.fake.set('isLiveTerminal', () => true)
    const res = await r.ask('DELETE', '/api/chats/s1')
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 4242, true]])
    assert.equal(r.fake.of('endTermAndWait').length, 0)
  })

  test('rule 9: the server’s own terminal is closed first, leaveOpen false', async () => {
    r.fake.addSession({ ref: 's1', pid: 7 })
    r.fake.set('termOf', () => 't1')
    r.fake.set('isLiveTerminal', () => true)
    r.fake.set('endTermAndWait', async () => { r.fake.sessions.get('s1')!.pid = null; return true })
    const res = await r.ask('DELETE', '/api/chats/s1')
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 7, false]])
  })

  test('rule 9: a session at work is refused and nothing is touched', async () => {
    const atWork = { status: 409, code: 'mid_round', message: 'It’s still at work. Remove it once it has finished.' }
    r.fake.addSession({ ref: 'busy', condition: 'busy' })
    assert.deepEqual(err(await r.ask('DELETE', '/api/chats/busy')), atWork)
    r.fake.addSession({ ref: 'mon', condition: 'resting', monitorsRunning: 1 })
    assert.deepEqual(err(await r.ask('DELETE', '/api/chats/mon')), atWork)
    r.fake.addSession({ ref: 'bg', condition: 'over' })
    r.fake.set('backgroundRunning', id => id === 'bg')
    assert.deepEqual(err(await r.ask('DELETE', '/api/chats/bg')), atWork)
    assert.equal(r.fake.of('removeFromHome').length, 0)
    assert.equal(r.fake.of('endTermAndWait').length, 0)
  })
})

describe('rule 10: scheduled messages', () => {
  test('rule 10: a new session goes through checkScheduledStart; confirmRun only when exactly true', async () => {
    for (const confirmRun of [true, 'true', 1, undefined]) {
      const res = await r.ask('POST', '/api/later', { body: { startChat: { directory: '/x', askMode: 'bypassPermissions' }, confirmRun, content: 'hi', schedule: 'idle' } })
      assert.equal(res.status, 200)
    }
    assert.deepEqual(r.fake.of('checkScheduledStart').map(a => a[1]), [true, false, false, false])
    assert.deepEqual(r.fake.of('checkScheduledStart')[0]![0], { folder: '/x', permissionMode: 'bypassPermissions' })
  })

  test('rule 10: a refusal from checkScheduledStart adds nothing', async () => {
    r.fake.set('checkScheduledStart', () => { throw Object.assign(new Error('Confirm the run first.'), { status: 409, code: 'confirm_run' }) })
    const res = await r.ask('POST', '/api/later', { body: { startChat: { askMode: 'bypassPermissions' }, content: 'hi', schedule: 'idle' } })
    assert.deepEqual(err(res), { status: 409, code: 'confirm_run', message: 'Confirm the run first.' })
    assert.equal(r.fake.host.deferred().list().length, 0)
  })

  test('rule 10: an edit with a new session goes through checkScheduledStart too', async () => {
    const add = await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: 'hi', schedule: 'idle' } })
    const id = add.body.planned.ref
    await r.ask('PUT', `/api/later/${id}`, { body: { startChat: { directory: '/y' }, confirmRun: true } })
    await r.ask('PUT', `/api/later/${id}`, { body: { startChat: { directory: '/y' }, confirmRun: 'yes' } })
    assert.deepEqual(r.fake.of('checkScheduledStart'), [[{ folder: '/y' }, true], [{ folder: '/y' }, false]])
  })

  test('rule 10: files are only through attachedFiles', async () => {
    r.fake.set('attachedFiles', (body: any) => (Array.isArray(body.uploads) ? ['/safe/a.png'] : []))
    const res = await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: '  look  ', schedule: 'idle', uploads: ['/etc/passwd'], documents: ['/etc/shadow'] } })
    assert.equal(res.status, 200)
    assert.equal(res.body.planned.content, 'look\n[/safe/a.png]')
    assert.equal(JSON.stringify(res.body).includes('/etc/'), false)
    assert.deepEqual(r.fake.of('withAttachments'), [['look', ['/safe/a.png']]])
  })
})

describe('rule 11: only a paired device reads or acts on MCP servers', () => {
  test('rule 11: the admin token alone, or no token, is 401 on every MCP path and method', async () => {
    r.fake.addSession({ ref: 's1' })
    const no = { status: 401, code: 'not_signed', message: 'Only a paired phone can read these.' }
    for (const as of ['admin', undefined]) {
      assert.deepEqual(err(await r.ask('GET', '/api/chats/s1/tool-servers', { as })), no)
      for (const method of ['GET', 'POST', 'PUT', 'DELETE']) {
        assert.deepEqual(err(await r.ask(method, '/api/chats/s1/tool-servers/connected', { as, body: { intent: 'enable', handle: 'x' } })), no)
        assert.deepEqual(err(await r.ask(method, '/api/chats/s1/tool-servers/connected/tool-list', { as })), no)
      }
    }
    for (const name of ['sessionMcp', 'sessionMcpLive', 'sessionMcpTools', 'sessionMcpAct', 'broadcast']) {
      assert.equal(r.fake.of(name).length, 0, name)
    }
  })

  test('rule 11: a paired device reads and acts', async () => {
    r.fake.addSession({ ref: 's1' })
    assert.equal((await r.ask('GET', '/api/chats/s1/tool-servers', { as: 'phone1' })).status, 200)
    assert.equal((await r.ask('POST', '/api/chats/s1/tool-servers/connected', { as: 'phone1', body: { intent: 'enable', handle: 'x' } })).status, 200)
    assert.deepEqual(r.fake.of('sessionMcpAct'), [['s1', 'enable', 'x']])
  })
})
