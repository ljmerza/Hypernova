// One named test (or more) for each rule in "Security rules", over real loopback HTTP.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, describe, test } from 'node:test'
import { err, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

describe('rule 1: an approval is answered only by a valid decision', () => {
  test('rule 1: a decision outside allow/deny/always/session answers nothing', async () => {
    for (const decision of [undefined, 'yes', 'ALLOW', 1, null, ['allow']]) {
      const res = await r.ask('POST', '/v1/approvals/a1', { body: { decision }, as: 'phone1' })
      assert.deepEqual(err(res), { status: 400, code: 'bad_decision', message: 'Answer with allow, deny, always or session.' })
    }
    assert.equal(r.fake.of('answerApproval').length, 0)
    assert.equal(r.fake.of('noteDecision').length, 0)
  })

  test('rule 1: a malformed Always choice (bad_scope, bad_rule) answers nothing', async () => {
    for (const code of ['bad_scope', 'bad_rule']) {
      r.fake.set('readAlwaysChoice', () => { throw Object.assign(new Error(`words for ${code}`), { code }) })
      const res = await r.ask('POST', '/v1/approvals/a1', { body: { decision: 'always', scope: 'x' }, as: 'phone1' })
      assert.deepEqual(err(res), { status: 400, code, message: `words for ${code}` })
    }
    assert.equal(r.fake.of('answerApproval').length, 0)
    assert.equal(r.fake.of('noteDecision').length, 0)
  })

  test('rule 1: a well-formed Always is answered with its choice read first', async () => {
    r.fake.set('readAlwaysChoice', () => ({ rule: 'Bash(ls:*)' }))
    const res = await r.ask('POST', '/v1/approvals/a1', { body: { decision: 'always', message: 'm', answers: { q: 1 } }, as: 'phone1' })
    assert.equal(res.status, 200)
    assert.deepEqual(res.body, { ok: true })
    assert.deepEqual(r.fake.of('answerApproval'), [['a1', { decision: 'always', message: 'm', answers: { q: 1 }, always: { rule: 'Bash(ls:*)' } }, 'phone']])
    const order = r.fake.calls.map(c => c.name).filter(n => n === 'readAlwaysChoice' || n === 'answerApproval')
    assert.deepEqual(order, ['readAlwaysChoice', 'answerApproval'])
  })

  test('rule 1: by is mac only for the admin token', async () => {
    await r.ask('POST', '/v1/approvals/a1', { body: { decision: 'allow' }, as: 'admin' })
    await r.ask('POST', '/v1/approvals/a2', { body: { decision: 'deny' }, as: 'phone1' })
    await r.ask('POST', '/v1/approvals/a3', { body: { decision: 'session' } })
    assert.deepEqual(r.fake.of('answerApproval').map(a => [a[0], a[2]]), [['a1', 'mac'], ['a2', 'phone'], ['a3', 'phone']])
    const plain = r.fake.of('answerApproval')[1]![1] as Record<string, unknown>
    assert.equal('always' in plain, false)
  })

  test('rule 1: a second answer is 409 resolved and is not counted', async () => {
    let answered = false
    r.fake.set('answerApproval', () => { if (answered) return false; answered = true; return true })
    const first = await r.ask('POST', '/v1/approvals/a1', { body: { decision: 'allow' }, as: 'phone1' })
    assert.equal(first.status, 200)
    const second = await r.ask('POST', '/v1/approvals/a1', { body: { decision: 'allow' }, as: 'phone1' })
    assert.deepEqual(err(second), { status: 409, code: 'resolved', message: 'This was already answered.' })
    assert.equal(r.fake.of('noteDecision').length, 1)
    assert.deepEqual(r.fake.of('noteDecision')[0]![0] && { deviceId: (r.fake.of('noteDecision')[0]![0] as any).deviceId, admin: (r.fake.of('noteDecision')[0]![0] as any).admin }, { deviceId: 'phone1', admin: false })
  })
})

describe('rule 2: allow several only within one session', () => {
  const bad = 'Name the asks to allow.'
  test('rule 2: the shape checks refuse 0, 51, a non-string and a bad id, counting nothing', async () => {
    r.fake.addSession({ id: 's1' })
    const shapes: unknown[] = [
      undefined, 'a', [], Array.from({ length: 51 }, (_, i) => `a${i}`), ['ok', 3], ['ok', ''], ['a/b'], ['a b'], ['x'.repeat(65)], ['..'],
    ]
    for (const ids of shapes) {
      const res = await r.ask('POST', '/v1/sessions/s1/allow', { body: { ids }, as: 'phone1' })
      assert.deepEqual(err(res), { status: 400, code: 'bad_ids', message: bad }, JSON.stringify(ids))
    }
    assert.equal(r.fake.of('allowSeveral').length, 0)
    assert.equal(r.fake.of('noteDecision').length, 0)
  })

  test('rule 2: another session’s ask (allowSeveral null) is refused with nothing counted', async () => {
    r.fake.addSession({ id: 's1' })
    r.fake.set('allowSeveral', () => null)
    const res = await r.ask('POST', '/v1/sessions/s1/allow', { body: { ids: ['a1', 'other'] }, as: 'phone1' })
    assert.deepEqual(err(res), { status: 400, code: 'bad_ids', message: 'Only this session’s commands can be allowed together.' })
    assert.equal(r.fake.of('noteDecision').length, 0)
  })

  test('rule 2: 1 and 50 asks pass, each allowed one counted once', async () => {
    r.fake.addSession({ id: 's1' })
    r.fake.set('allowSeveral', (_id, ids) => ({ allowed: ids.slice(0, 2), gone: ids.slice(2) }))
    const fifty = Array.from({ length: 50 }, (_, i) => `a_${i}-x`)
    const res = await r.ask('POST', '/v1/sessions/s1/allow', { body: { ids: fifty }, as: 'admin' })
    assert.equal(res.status, 200)
    assert.deepEqual(res.body, { allowed: fifty.slice(0, 2), gone: fifty.slice(2) })
    assert.deepEqual(r.fake.of('allowSeveral'), [['s1', fifty, 'mac']])
    assert.equal(r.fake.of('noteDecision').length, 2)
    const one = await r.ask('POST', '/v1/sessions/s1/allow', { body: { ids: ['x'.repeat(64)] }, as: 'phone1' })
    assert.equal(one.status, 200)
    assert.equal(r.fake.of('allowSeveral')[1]![2], 'phone')
  })
})

describe('rule 3: rules leave masked', () => {
  test('rule 3: every list of every source goes through maskRule; no secret leaves', async () => {
    r.fake.addSession({ id: 's1' })
    const secret = 'Bash(curl -H token=SECRET123 x)'
    r.fake.set('sessionRules', () => [secret, 'Read', secret])
    r.fake.set('rulesInEffect', (_cwd, session) => ({
      sources: [
        { name: 'session', allow: session.allow, ask: [secret], deny: [] },
        { name: 'project', allow: ['Edit'], ask: [], deny: [secret, 'WebFetch(token=ABC)'] },
      ],
      note: 'x',
    }))
    const res = await r.ask('GET', '/v1/sessions/s1/permissions', { as: 'phone1' })
    assert.equal(res.status, 200)
    assert.equal(JSON.stringify(res.body).includes('SECRET123'), false)
    assert.equal(JSON.stringify(res.body).includes('ABC'), false)
    assert.deepEqual(res.body, {
      permissions: {
        note: 'x',
        sources: [
          { name: 'session', allow: ['Bash(curl -H token=••• x)', 'Read'], ask: ['Bash(curl -H token=••• x)'], deny: [] },
          { name: 'project', allow: ['Edit'], ask: [], deny: ['Bash(curl -H token=••• x)', 'WebFetch(token=•••)'] },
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
    r.fake.addSession({ id: 's1' })
    for (const raw of ['..%2F..%2Fetc', 'a%2Fb', '..%2F', 'a..b', 'ZZZ', '%2E%2E%2Fx', 'abc%5Cdef', '%E0%A4%A', 'ab%00']) {
      const res = await r.ask('GET', `/v1/sessions/s1/agents/${raw}/events`, { as: 'phone1' })
      assert.deepEqual(err(res), { status: 400, code: 'bad_agent', message: 'That isn’t an agent of this session.' }, raw)
    }
    // a bare ".." segment is folded away by URL parsing: the path is then another route's, never this one
    for (const raw of ['..', '%2e%2e']) {
      await r.ask('GET', `/v1/sessions/s1/agents/${raw}/events`, { as: 'phone1' })
    }
    assert.equal(r.fake.of('agentEvents').length, 0)
  })

  test('rule 4: a refused id is refused even when validAgentId would take anything', async () => {
    r.fake.addSession({ id: 's1' })
    r.fake.set('validAgentId', () => true)
    for (const raw of ['..%2Fx', 'a%2Fb', 'a%5Cb']) {
      const res = await r.ask('GET', `/v1/sessions/s1/agents/${raw}/events`)
      assert.equal(err(res).code, 'bad_agent', raw)
    }
    assert.equal(r.fake.of('agentEvents').length, 0)
  })

  test('rule 4: a good id reaches agentEvents decoded', async () => {
    r.fake.addSession({ id: 's1' })
    const res = await r.ask('GET', '/v1/sessions/s1/agents/abc123/events?after=e9&limit=5')
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('agentEvents'), [['s1', 'abc123', 5, 'e9']])
  })
})

describe('rule 5: a terminal ticket is the asking device’s', () => {
  test('rule 5: terminalTicket gets call.deviceId', async () => {
    r.fake.addSession({ id: 's1' })
    r.fake.set('termOf', () => 't1')
    const res = await r.ask('POST', '/v1/sessions/s1/terminal', { as: 'phoneA' })
    assert.deepEqual(res.body, { termId: 't1', url: '/v1/terms/t1/ws?ticket=tk-t1-phoneA' })
    await r.ask('POST', '/v1/sessions/s1/terminal', { as: 'admin' })
    assert.deepEqual(r.fake.of('terminalTicket'), [['t1', 'phoneA'], ['t1', null]])
  })
})

describe('rule 6: never pressed into a terminal that shows another session', () => {
  test('rule 6: a drifted terminal refuses a mode change without switchTermMode', async () => {
    r.fake.addSession({ id: 'session-long-id' })
    r.fake.set('termOf', () => 't1')
    r.fake.set('attachDrifted', () => true)
    const res = await r.ask('POST', '/v1/sessions/session-long-id/mode', { body: { permissionMode: 'plan' } })
    assert.deepEqual(err(res), { status: 409, code: 'terminal_busy', message: 'The terminal shows another session. Try again in a moment.' })
    assert.equal(r.fake.of('switchTermMode').length, 0)
    assert.equal(r.fake.of('pressKeys').length, 0)
    assert.deepEqual(r.fake.of('log'), [['mode change refused', 'session-', 'plan', 'terminal_busy']])
  })

  test('rule 6: a job whose terminal didn’t open refuses without switchTermMode', async () => {
    r.fake.addSession({ id: 's1' })
    r.fake.set('claudeAgentsOn', () => true)
    r.fake.set('agentJobOf', () => 'job1')
    r.fake.set('attachAgentsTerm', async () => null)
    const res = await r.ask('POST', '/v1/sessions/s1/mode', { body: { permissionMode: 'acceptEdits' } })
    assert.deepEqual(err(res), { status: 409, code: 'terminal_busy', message: 'The background session didn’t open. Try again in a moment.' })
    assert.deepEqual(r.fake.of('attachAgentsTerm'), [['s1', r.fake.dir, 'job1']])
    assert.equal(r.fake.of('switchTermMode').length, 0)
  })

  test('rule 6: Bypass is refused without pressing when the session can’t have it', async () => {
    r.fake.addSession({ id: 's1', bypassAvailable: false })
    r.fake.set('termOf', () => 't1')
    const res = await r.ask('POST', '/v1/sessions/s1/mode', { body: { permissionMode: 'bypassPermissions' } })
    assert.deepEqual(err(res), { status: 409, code: 'mode_unavailable', message: 'This session wasn’t started with “bypass permissions”, so it can’t switch to it.' })
    assert.equal(r.fake.of('switchTermMode').length, 0)
    // bypassAvailable missing is not "exactly false": the terminal is asked
    r.fake.sessions.get('s1')!.bypassAvailable = undefined
    const ok = await r.ask('POST', '/v1/sessions/s1/mode', { body: { permissionMode: 'bypassPermissions' } })
    assert.equal(ok.status, 200)
    assert.deepEqual(r.fake.of('switchTermMode'), [['t1', 'bypassPermissions']])
  })
})

describe('rule 7: a stale menu answer is refused', () => {
  test('rule 7: another showing of the same menu, or none, is refused and answerMenu isn’t called', async () => {
    const rec = r.fake.addSession({ id: 's1', menu: { id: 'm1', shownAt: 100 } })
    r.fake.set('termOf', () => 't1')
    const gone = { status: 409, code: 'menu_gone', message: 'That menu isn’t in the terminal any more.' }
    assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/menu', { body: { menuId: 'm1', shownAt: 99, choice: 1 } })), gone)
    assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/menu', { body: { menuId: 'm2', shownAt: 100, choice: 1 } })), gone)
    rec.menu = null
    assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/menu', { body: { menuId: 'm1', shownAt: 100, choice: 1 } })), gone)
    assert.equal(r.fake.of('answerMenu').length, 0)
    rec.menu = { id: 'm1', shownAt: 100 }
    const ok = await r.ask('POST', '/v1/sessions/s1/menu', { body: { menuId: 'm1', shownAt: 100, choice: 1 } })
    assert.equal(ok.status, 200)
    assert.deepEqual(r.fake.of('answerMenu'), [['t1', 'm1', { choice: 1, alt: false, cancel: false }]])
  })
})

describe('rule 8: no fork from these routes', () => {
  test('rule 8: rename sends with noFork', async () => {
    r.fake.addSession({ id: 's1' })
    r.fake.set('termOf', () => 't1')
    const res = await r.ask('POST', '/v1/sessions/s1/rename', { body: { name: 'New  name' } })
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('promptSession'), [['s1', '/rename New name', { noFork: true }]])
  })

  test('rule 8: Allow & retry sends with noFork', async () => {
    r.fake.addSession({ id: 's1' })
    r.fake.set('retryBlocked', async (_id, _bid, send) => send('s2', 'run it again'))
    const res = await r.ask('POST', '/v1/sessions/s1/blocked/b1/retry')
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('promptSession'), [['s2', 'run it again', { noFork: true }]])
    assert.deepEqual(res.body, { session: { view: 's2', title: null, permissionMode: null }, queued: false, blocked: [] })
  })
})

describe('rule 9: removing from the home list', () => {
  test('rule 9: a terminal the server doesn’t hold is left open (leaveOpen true)', async () => {
    r.fake.addSession({ id: 's1', pid: 4242 })
    r.fake.set('isLiveTerminal', () => true)
    const res = await r.ask('DELETE', '/v1/sessions/s1')
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 4242, true]])
    assert.equal(r.fake.of('endTermAndWait').length, 0)
  })

  test('rule 9: the server’s own terminal is closed first, leaveOpen false', async () => {
    r.fake.addSession({ id: 's1', pid: 7 })
    r.fake.set('termOf', () => 't1')
    r.fake.set('isLiveTerminal', () => true)
    r.fake.set('endTermAndWait', async () => { r.fake.sessions.get('s1')!.pid = null; return true })
    const res = await r.ask('DELETE', '/v1/sessions/s1')
    assert.equal(res.status, 200)
    assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 7, false]])
  })

  test('rule 9: a session at work is refused and nothing is touched', async () => {
    const atWork = { status: 409, code: 'at_work', message: 'It’s still at work. Remove it once it has finished.' }
    r.fake.addSession({ id: 'busy', state: 'running' })
    assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/busy')), atWork)
    r.fake.addSession({ id: 'mon', state: 'idle', monitorsRunning: 1 })
    assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/mon')), atWork)
    r.fake.addSession({ id: 'bg', state: 'ended' })
    r.fake.set('backgroundRunning', id => id === 'bg')
    assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/bg')), atWork)
    assert.equal(r.fake.of('removeFromHome').length, 0)
    assert.equal(r.fake.of('endTermAndWait').length, 0)
  })
})

describe('rule 10: scheduled messages', () => {
  test('rule 10: a new session goes through checkScheduledStart; confirmRun only when exactly true', async () => {
    for (const confirmRun of [true, 'true', 1, undefined]) {
      const res = await r.ask('POST', '/v2/deferred', { body: { newSession: { cwd: '/x', mode: 'bypassPermissions' }, confirmRun, text: 'hi', when: 'idle' } })
      assert.equal(res.status, 200)
    }
    assert.deepEqual(r.fake.of('checkScheduledStart').map(a => a[1]), [true, false, false, false])
    assert.deepEqual(r.fake.of('checkScheduledStart')[0]![0], { cwd: '/x', mode: 'bypassPermissions' })
  })

  test('rule 10: a refusal from checkScheduledStart adds nothing', async () => {
    r.fake.set('checkScheduledStart', () => { throw Object.assign(new Error('Confirm the run first.'), { status: 409, code: 'confirm_run' }) })
    const res = await r.ask('POST', '/v2/deferred', { body: { newSession: { mode: 'bypassPermissions' }, text: 'hi', when: 'idle' } })
    assert.deepEqual(err(res), { status: 409, code: 'confirm_run', message: 'Confirm the run first.' })
    assert.equal(r.fake.host.deferred().list().length, 0)
  })

  test('rule 10: an edit with a new session goes through checkScheduledStart too', async () => {
    const add = await r.ask('POST', '/v2/deferred', { body: { sessionId: 's1', text: 'hi', when: 'idle' } })
    const id = add.body.item.id
    await r.ask('PUT', `/v2/deferred/${id}`, { body: { newSession: { cwd: '/y' }, confirmRun: true } })
    await r.ask('PUT', `/v2/deferred/${id}`, { body: { newSession: { cwd: '/y' }, confirmRun: 'yes' } })
    assert.deepEqual(r.fake.of('checkScheduledStart'), [[{ cwd: '/y' }, true], [{ cwd: '/y' }, false]])
  })

  test('rule 10: files are only through attachedFiles', async () => {
    r.fake.set('attachedFiles', (body: any) => (Array.isArray(body.attachments) ? ['/safe/a.png'] : []))
    const res = await r.ask('POST', '/v2/deferred', { body: { sessionId: 's1', text: '  look  ', when: 'idle', attachments: ['/etc/passwd'], files: ['/etc/shadow'] } })
    assert.equal(res.status, 200)
    assert.equal(res.body.item.text, 'look\n[/safe/a.png]')
    assert.equal(JSON.stringify(res.body).includes('/etc/'), false)
    assert.deepEqual(r.fake.of('withAttachments'), [['look', ['/safe/a.png']]])
  })
})

describe('rule 11: only a paired device reads or acts on MCP servers', () => {
  test('rule 11: the admin token alone, or no token, is 401 on every MCP path and method', async () => {
    r.fake.addSession({ id: 's1' })
    const no = { status: 401, code: 'unauthorized', message: 'Only a paired phone can read these.' }
    for (const as of ['admin', undefined]) {
      assert.deepEqual(err(await r.ask('GET', '/v1/sessions/s1/mcp', { as })), no)
      for (const method of ['GET', 'POST', 'PUT', 'DELETE']) {
        assert.deepEqual(err(await r.ask(method, '/v1/sessions/s1/mcp/live', { as, body: { action: 'enable', name: 'x' } })), no)
        assert.deepEqual(err(await r.ask(method, '/v1/sessions/s1/mcp/live/tools', { as })), no)
      }
    }
    for (const name of ['sessionMcp', 'sessionMcpLive', 'sessionMcpTools', 'sessionMcpAct', 'broadcast']) {
      assert.equal(r.fake.of(name).length, 0, name)
    }
  })

  test('rule 11: a paired device reads and acts', async () => {
    r.fake.addSession({ id: 's1' })
    assert.equal((await r.ask('GET', '/v1/sessions/s1/mcp', { as: 'phone1' })).status, 200)
    assert.equal((await r.ask('POST', '/v1/sessions/s1/mcp/live', { as: 'phone1', body: { action: 'enable', name: 'x' } })).status, 200)
    assert.deepEqual(r.fake.of('sessionMcpAct'), [['s1', 'enable', 'x']])
  })
})
