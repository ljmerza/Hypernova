/** Security rules 1–11 of the specification, each proven by name. */
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openSending, DEDUP_WINDOW_MS, type Sending } from '../../src/http/send.ts'
import { makeStand, refused, noSleep, type Stand } from './send-host.ts'
import { join } from 'node:path'
import { writeFileSync, mkdirSync, symlinkSync } from 'node:fs'

let st: Stand
let sx: Sending
beforeEach(() => { st = makeStand(); sx = openSending(st.host, noSleep) })
afterEach(() => st.cleanup())

const typedNothing = () => {
  assert.equal(st.called('typeInto').length, 0, 'nothing typed')
  assert.equal(st.called('typeAsking').length, 0, 'nothing typed')
  assert.equal(st.called('typeContinue').length, 0, 'nothing typed')
}
const recordedNothing = (id: string) => {
  assert.equal(st.called('saveManaged').length, 0, 'no saved record')
  assert.equal(st.called('upsertSession').filter(a => a[0] === id && ('llm' in (a[1] as object) || 'depth' in (a[1] as object))).length, 0, 'session unchanged')
  assert.equal(st.called('noteEffortSet').length, 0)
}

describe('rule 1: never typed into a terminal that shows another session', () => {
  test('a model change with a drifted terminal is refused, nothing typed or recorded', async () => {
    st.addSession({ ref: 's1', llm: 'old' })
    st.managed.set('s1', { id: 's1', cwd: '/x', providerId: 'anthropic', model: 'old', permissionMode: 'default', createdAt: 1 })
    st.terms.set('s1', 't1'); st.drifted.add('t1')
    await refused(() => sx.setSessionModel('s1', { llm: 'opus' }), 409, 'occupied', 'The terminal shows another session. Try again in a moment.', { reason: 'terminal_busy' })
    typedNothing(); recordedNothing('s1')
    assert.equal(st.sessions.get('s1')!.llm, 'old')
  })
  test('an effort change with a drifted terminal over HTTP is refused, nothing typed', async () => {
    const { openDoor } = await import('./send-http.ts')
    const door = await openDoor(sx.routes)
    try {
      st.addSession({ ref: 's1' })
      st.terms.set('s1', 't1'); st.drifted.add('t1')
      const r = await door.send('POST', '/api/chats/s1/depth', { depth: 'high' })
      assert.equal(r.status, 409)
      assert.deepEqual(r.body, { refusal: { cause: 'occupied', sentence: 'The terminal shows another session. Try again in a moment.', reason: 'terminal_busy' } })
      typedNothing(); recordedNothing('s1')
    } finally { await door.close() }
  })
  test('a job whose terminal did not open: model and effort refused, nothing typed', async () => {
    st.addSession({ ref: 's1' })
    await refused(() => sx.setSessionModel('s1', { llm: 'opus' }, null, true), 409, 'occupied', 'The background session didn’t open. Try again in a moment.', { reason: 'terminal_busy' })
    const { openDoor } = await import('./send-http.ts')
    const door = await openDoor(sx.routes)
    try {
      st.flags.agentsOn = true; st.jobs.set('s1', 'j1')
      st.host.attachAgentsTerm = async () => null
      const r = await door.send('POST', '/api/chats/s1/depth', { depth: 'high' })
      assert.equal(r.status, 409)
      assert.equal(r.body.refusal.cause, 'occupied'); assert.equal(r.body.refusal.reason, 'terminal_busy')
      assert.equal(r.body.refusal.sentence, 'The background session didn’t open. Try again in a moment.')
    } finally { await door.close() }
    typedNothing(); recordedNothing('s1')
  })
  test('a message to a session whose terminal drifted (no job) is not typed', async () => {
    st.addSession({ ref: 's1' })
    st.terms.set('s1', 't1'); st.drifted.add('t1')
    await refused(() => sx.promptSession('s1', 'hi'), 409, 'tty_occupied')
    typedNothing()
  })
})

describe('rule 2: never typed while Claude waits on the person', () => {
  test('sending to a terminal is refused with needs_answer and nothing typed', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    await refused(() => sx.promptSession('s1', 'hi'), 409, 'permit_open', 'Claude is waiting for your answer above. Answer it first.')
    typedNothing()
  })
  test('sending to a job is refused before its terminal is even opened', async () => {
    st.flags.agentsOn = true
    st.addSession({ ref: 's1' }); st.jobs.set('s1', 'j1'); st.pending.add('s1')
    await refused(() => sx.promptSession('s1', 'hi'), 409, 'permit_open')
    assert.equal(st.called('attachAgentsTerm').length, 0)
    typedNothing()
  })
  test('the model and the effort are refused and nothing typed or recorded', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    st.managed.set('s1', { id: 's1', cwd: '/x', providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 1 })
    await refused(() => sx.setSessionModel('s1', { llm: 'opus' }), 409, 'occupied', 'Claude is waiting for your answer. Answer it first, then change the model.', { reason: 'needs_answer' })
    const { openDoor } = await import('./send-http.ts')
    const door = await openDoor(sx.routes)
    try {
      const r = await door.send('POST', '/api/chats/s1/depth', { depth: 'low' })
      assert.equal(r.status, 409)
      assert.deepEqual(r.body.refusal, { cause: 'occupied', sentence: 'Claude is waiting for your answer. Answer it first, then change the effort.', reason: 'needs_answer' })
    } finally { await door.close() }
    typedNothing(); recordedNothing('s1')
  })
  test('with hold the message is held instead of typed', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    const r = await sx.promptOrHold('s1', 'hi', 'c1')
    assert.equal(r.queued, true)
    assert.ok(r.heldId)
    assert.deepEqual(st.called('hold'), [['s1', 'hi', 'c1']])
    typedNothing()
  })
})

describe('rule 3: no fork when told not to', () => {
  test('noFork on a session open elsewhere creates nothing', async () => {
    st.addSession({ ref: 's1' }); st.live.add('s1')
    await refused(() => sx.promptSession('s1', 'hi', { noFork: true }), 409, 'tty_missing', 'This session runs in a terminal Hypernova doesn’t hold.')
    for (const n of ['createSharedTerminal', 'createRun', 'createAgentsJob', 'prepareFork', 'runPrompt']) assert.equal(st.called(n).length, 0, n)
  })
  test('a held prompt (typeOnly) never forks, resumes or starts anything', async () => {
    st.flags.agentsOn = true
    st.addSession({ ref: 's1', condition: 'over' }); st.transcript('s1')
    await refused(() => sx.heldOps.send('s1', 'hi', 'c1'), 409, 'tty_missing', 'This session isn’t running in a shared terminal.')
    st.addSession({ ref: 's2' }); st.live.add('s2')
    await refused(() => sx.heldOps.send('s2', 'hi', null), 409, 'tty_missing')
    for (const n of ['createSharedTerminal', 'createRun', 'createAgentsJob', 'prepareFork', 'runPrompt', 'saveManaged']) assert.equal(st.called(n).length, 0, n)
  })
  test('a scheduled message (deferredOps.send) never forks a session open elsewhere', async () => {
    st.addSession({ ref: 's1' }); st.live.add('s1')
    await refused(() => sx.deferredOps.send('s1', 'later'), 409, 'tty_missing')
    for (const n of ['createSharedTerminal', 'createRun', 'prepareFork']) assert.equal(st.called(n).length, 0, n)
  })
})

describe('rule 4: Bypass is never given by this piece', () => {
  test('a terminal resumed by the resume route for a Bypass session gets default, never Bypass (change 1)', async () => {
    st.addSession({ ref: 's1', condition: 'over', askMode: 'bypassPermissions' })
    await sx.routes  // the resume route goes through the same code; call it directly below
    const { openDoor } = await import('./send-http.ts')
    const door = await openDoor(sx.routes)
    try {
      const r = await door.send('POST', '/api/chats/s1/pick-up', {})
      assert.equal(r.status, 200)
    } finally { await door.close() }
    const o = st.called('createSharedTerminal')[0]![0] as Record<string, unknown>
    assert.equal(o.permissionMode, 'default')
  })
  test('a resumed terminal keeps an allowed mode', async () => {
    for (const mode of ['default', 'manual', 'acceptEdits', 'auto', 'plan', 'dontAsk']) {
      const id = 'm-' + mode
      st.addSession({ ref: id, condition: 'over', askMode: mode })
      const { openDoor } = await import('./send-http.ts')
      const door = await openDoor(sx.routes)
      try { await door.send('POST', `/api/chats/${id}/pick-up`, {}) } finally { await door.close() }
      const last = st.called('createSharedTerminal').at(-1)![0] as Record<string, unknown>
      assert.equal(last.permissionMode, mode)
    }
  })
  test('a restarted terminal and a job resumed for a Bypass session get default, never Bypass (change 2)', async () => {
    st.addSession({ ref: 's1', askMode: 'bypassPermissions' }); st.terms.set('s1', 't1')
    await sx.restartShared('s1')
    assert.equal((st.called('createSharedTerminal')[0]![0] as Record<string, unknown>).permissionMode, 'default')
    st.flags.agentsOn = true
    st.addSession({ ref: 's2', condition: 'over', askMode: 'bypassPermissions' }); st.transcript('s2')
    await sx.promptSession('s2', 'hi')
    const job = st.called('createAgentsJob')[0]![0] as Record<string, unknown>
    assert.equal(job.resume, 's2')
    assert.equal(job.permissionMode, 'default')
  })
  test('a new Claude Code session in Bypass as root is refused', async () => {
    st.flags.root = true
    await refused(() => sx.deferredOps.start({ agent: 'claude', folder: st.projects, permissionMode: 'bypassPermissions', prompt: 'x', title: null }), 409, 'skip_asking_as_root',
      'Claude Code won’t skip permissions as root. Run Hypernova as a normal user (see docs/LINUX.md), or pick another mode.')
    assert.equal(st.called('createSharedTerminal').length + st.called('createAgentsJob').length + st.called('createRun').length, 0)
  })
  test('a scheduled start in Bypass needs confirmation and is not allowed as root', () => {
    const ns = { engine: 'claude', directory: st.projects, askMode: 'bypassPermissions' }
    assert.throws(() => sx.checkScheduledStart(ns, false), (e: any) => e.status === 403 && e.code === 'confirm_run'
      && e.message === 'Starting this on its own in Bypass, with nobody watching, needs your confirmation. Confirm it first.')
    assert.equal(sx.checkScheduledStart(ns, true).directory, st.projects)
    st.flags.root = true
    assert.throws(() => sx.checkScheduledStart(ns, true), (e: any) => e.status === 409 && e.code === 'skip_asking_as_root')
  })
})

describe('rule 5: a claude agents job only on the subscription', () => {
  test('a new session on another provider never becomes a job', async () => {
    st.flags.agentsOn = true
    const { openDoor } = await import('./send-http.ts')
    const door = await openDoor(sx.routes)
    try {
      const r = await door.send('POST', '/api/chats', { prompt: 'go', workspacePath: st.projects, backendRef: 'or' })
      assert.equal(r.status, 200)
      const r2 = await door.send('POST', '/api/chats', { prompt: 'go', workspacePath: st.projects, backendRef: 'anthropic' })
      assert.equal(r2.status, 200)
    } finally { await door.close() }
    assert.equal(st.called('createAgentsJob').length, 1)
    assert.equal((st.called('createAgentsJob')[0]![0] as any).providerId, 'anthropic')
    assert.equal((st.called('createSharedTerminal')[0]![0] as any).providerId, 'or')
  })
  for (const [name, setup] of [
    ['on another provider', (s: Stand) => { s.addSession({ ref: 's1', condition: 'over', backendRef: 'or' }); s.transcript('s1') }],
    ['on another provider by its saved record', (s: Stand) => { s.addSession({ ref: 's1', condition: 'over' }); s.transcript('s1'); s.managed.set('s1', { id: 's1', cwd: '/', providerId: 'or', model: null, permissionMode: 'default', createdAt: 1 }) }],
    ['carrying a switch context', (s: Stand) => { s.addSession({ ref: 's1', condition: 'over' }); s.transcript('s1'); s.managed.set('s1', { id: 's1', cwd: '/', providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 1, context: 'from codex' }) }],
    ['without its transcript', (s: Stand) => { s.addSession({ ref: 's1', condition: 'over' }) }],
  ] as const) {
    test(`an ended session ${name} is never resumed as a job (prompt and resume)`, async () => {
      st.flags.agentsOn = true
      setup(st)
      const r = await sx.promptSession('s1', 'hi')
      assert.equal(r.forked, false)
      const { openDoor } = await import('./send-http.ts')
      const door = await openDoor(sx.routes)
      try { assert.equal((await door.send('POST', '/api/chats/s1/pick-up', {})).status, 200) } finally { await door.close() }
      assert.equal(st.called('createAgentsJob').length, 0)
      assert.equal(st.called('createSharedTerminal').length, 2)
    })
  }
  test('an ended subscription session with its transcript is resumed as a job', async () => {
    st.flags.agentsOn = true
    st.addSession({ ref: 's1', condition: 'over' }); st.transcript('s1')
    await sx.promptSession('s1', 'hi')
    assert.equal(st.called('createAgentsJob').length, 1)
    assert.deepEqual(st.called('typeInto')[0], ['jt-job-s1', 'hi', false, undefined])
  })
})

describe('rule 6: money', () => {
  test('a paid model on another provider is refused without confirmPaid or paid', async () => {
    st.addSession({ ref: 's1', condition: 'over', backendRef: 'or' })
    await refused(() => sx.setSessionModel('s1', { llm: 'paid-one' }), 409, 'paid_needs_ok', 'This session runs on OpenRouter, which costs money. Confirm to switch its model.')
    await refused(() => sx.setSessionModel('s1', { llm: null }), 409, 'paid_needs_ok')
    assert.equal(st.called('upsertSession').length, 0)
    assert.equal((await sx.setSessionModel('s1', { llm: 'paid-one', okToPay: true })).model, 'paid/one')
    assert.equal((await sx.setSessionModel('s1', { llm: 'paid-one', paid: true })).model, 'paid/one')
  })
  test('a free model needs no confirmation', async () => {
    st.addSession({ ref: 's1', condition: 'over', backendRef: 'or' })
    const r = await sx.setSessionModel('s1', { llm: 'free-one' })
    assert.equal(r.model, 'free/one')
  })
  test('on anthropic no confirmation is asked', async () => {
    st.addSession({ ref: 's1', condition: 'over' })
    assert.equal((await sx.setSessionModel('s1', { llm: 'opus' })).model, 'claude-opus')
    st.addSession({ ref: 's2', condition: 'over', backendRef: 'anthropic' })
    assert.equal((await sx.setSessionModel('s2', { llm: 'sonnet' })).model, 'sonnet')
  })
})

describe('rule 7: Claude Code’s own question', () => {
  const cases = [
    { name: 'stuck', at: { stuck: true, answered: null }, confirm: false, code: 'occupied', model: 'Claude Code’s question about switching models didn’t close. Answer it in the terminal.', effort: 'Claude Code’s question about changing the effort level didn’t close. Answer it in the terminal.', extra: { reason: 'waiting' } },
    { name: 'answered in the terminal first', at: { answered: null }, confirm: false, code: 'occupied', model: 'Claude Code’s question about switching models was answered in the terminal first. The model shows what it did in a moment.', effort: 'Claude Code’s question about changing the effort level was answered in the terminal first. The effort shows what it did in a moment.', extra: { reason: 'terminal_busy' } },
    { name: 'no although confirmed', at: { answered: 'no' }, confirm: true, code: 'occupied', model: 'Claude Code’s question about switching models didn’t take Yes, so the model stays as it was. Try again in a moment.', effort: 'Claude Code’s question about changing the effort level didn’t take Yes, so the effort stays as it was. Try again in a moment.', extra: { reason: 'terminal_busy' } },
    { name: 'no', at: { answered: 'no' }, confirm: false, code: 'confirm_switch', model: 'Claude Code asked before switching, and the model stays as it was: Switch model? This clears the cache. Costs go up! Really?', effort: 'Claude Code asked before changing the effort, and the effort stays as it was: Switch model? This clears the cache. Costs go up! Really?', extra: { heading: 'Switch model?', caution: ['This clears the cache', 'Costs go up!', 'Really?'] } },
  ] as const
  for (const c of cases) {
    for (const kind of ['model', 'effort'] as const) {
      test(`${kind}: ${c.name} is refused and nothing changes`, async () => {
        st.addSession({ ref: 's1', condition: 'resting', llm: 'before', depth: 'low' })
        st.managed.set('s1', { id: 's1', cwd: '/', providerId: 'anthropic', model: 'before', permissionMode: 'default', createdAt: 1, effort: 'low' })
        st.terms.set('s1', 't1')
        let confirmSeen: boolean | null = null
        st.host.typeAsking = async (_t, _k, _c, confirm) => { confirmSeen = confirm; return { typed: { ok: true }, asked: { title: 'Switch model?', warning: ['This clears the cache', 'Costs go up!', 'Really?'] }, ...c.at } }
        const { openDoor } = await import('./send-http.ts')
        const door = await openDoor(sx.routes)
        try {
          const body = kind === 'model' ? { llm: 'opus', confirmSwitch: c.confirm } : { depth: 'high', confirmSwitch: c.confirm }
          const r = await door.send('POST', `/api/chats/s1/${kind === 'model' ? 'llm' : 'depth'}`, body)
          assert.equal(r.status, 409)
          assert.deepEqual(r.body.refusal, { cause: c.code, sentence: c[kind], ...c.extra })
        } finally { await door.close() }
        assert.equal(confirmSeen, c.confirm)
        assert.equal(st.called('saveManaged').length, 0)
        assert.equal(st.managed.get('s1')!.model, 'before')
        assert.equal(st.managed.get('s1')!.effort, 'low')
        assert.equal(st.sessions.get('s1')!.llm, 'before')
        assert.equal(st.sessions.get('s1')!.depth, 'low')
        assert.equal(st.called('noteEffortSet').length, 0)
        // and no remembered model either: a later resume carries the saved one
        st.sessions.get('s1')!.condition = 'over'; st.terms.delete('s1')
        await sx.promptSession('s1', 'go')
        assert.equal('model' in (st.called('createSharedTerminal')[0]![0] as object), false)
      })
    }
  }
  test('confirmSwitch: true passes confirm to typeAsking, and yes goes on', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    st.host.typeAsking = async (term, kind, command, confirm) => { (st.calls).push({ name: 'typeAsking', args: [term, kind, command, confirm] }); return { typed: { ok: true }, asked: { title: 't', warning: [] }, answered: 'yes' } }
    await sx.setSessionModel('s1', { llm: 'opus', confirmSwitch: true })
    assert.deepEqual(st.called('typeAsking')[0], ['t1', 'model', '/model opus', true])
    await sx.setSessionModel('s1', { llm: null })
    assert.deepEqual(st.called('typeAsking')[1], ['t1', 'model', '/model default', false])
  })
})

describe('rule 8: attachments are only the server’s own', () => {
  test('outside attachDir, .. escapes, a missing file, 11 files and a non-array are refused', () => {
    const good = st.attachment('a.txt')
    assert.deepEqual(sx.attachedFiles({ attachments: [good] }), [good])
    const outside = join(st.dir, 'outside.txt'); writeFileSync(outside, 'x')
    const gone = (p: unknown) => assert.throws(() => sx.attachedFiles({ attachments: [p] }), (e: any) => e.status === 410 && e.code === 'upload_missing' && e.message === 'An attached file is no longer on the Mac. Attach it again.')
    gone(outside)
    gone(st.host.attachDir + '/../outside.txt')
    gone(st.host.attachDir + '/nope.txt')
    gone(st.host.attachDir)
    gone(st.host.attachDir + '-evil/x')
    const bad = (b: unknown) => assert.throws(() => sx.attachedFiles(b), (e: any) => e.status === 400 && e.code === 'upload_list_wrong' && e.message === 'Attach up to 10 files.')
    bad({ attachments: Array.from({ length: 11 }, () => good) })
    bad({ attachments: good })
    bad({ attachments: { 0: good } })
    bad({ attachments: [42] })
    assert.deepEqual(sx.attachedFiles({ attachments: Array.from({ length: 10 }, () => good) }).length, 10)
    assert.deepEqual(sx.attachedFiles({}), [])
    assert.deepEqual(sx.attachedFiles({ attachments: null }), [])
  })
  test('a link inside attachDir is judged by its path as uploaded, not followed', () => {
    const outside = join(st.dir, 'secret'); writeFileSync(outside, 's')
    const link = join(st.host.attachDir, 'link'); symlinkSync(outside, link)
    assert.deepEqual(sx.attachedFiles({ attachments: [link] }), [link])
    const sub = join(st.host.attachDir, 'deep', 'er'); mkdirSync(sub, { recursive: true }); writeFileSync(join(sub, 'f'), 'x')
    assert.deepEqual(sx.attachedFiles({ attachments: [join(sub, 'f')] }), [join(sub, 'f')])
  })
  test('a known path that has gone is kept for an edit', () => {
    const p = join(st.host.attachDir, 'was-here.txt')
    assert.deepEqual(sx.attachedFiles({ attachments: [p] }, [p]), [p])
    assert.throws(() => sx.attachedFiles({ attachments: [p] }), (e: any) => e.code === 'upload_missing')
  })
})

describe('rule 9: folders must exist', () => {
  const start = (projectPath: unknown) => sx.deferredOps.start({ agent: 'claude', folder: projectPath as string, permissionMode: 'default', prompt: 'x', title: null })
  const nothingStarted = () => { for (const n of ['createSharedTerminal', 'createAgentsJob', 'createRun', 'createCodexSession']) assert.equal(st.called(n).length, 0, n) }
  test('no folder, a missing one, a file, and a guarded one are each refused before anything starts', async () => {
    await refused(() => start(''), 400, 'workspace_not_given', 'Pick a project for the session.')
    await refused(() => start(undefined), 400, 'workspace_not_given')
    await refused(() => start(join(st.projects, 'missing')), 400, 'workspace_missing', 'That project folder doesn’t exist.')
    const file = join(st.projects, 'afile'); writeFileSync(file, 'x')
    await refused(() => start(file), 400, 'workspace_missing')
    mkdirSync(join(st.projects, 'guarded'))
    await refused(() => start(join(st.projects, 'guarded')), 409, 'folder_guarded', 'The system guards that folder.')
    nothingStarted()
  })
  test('the same checks for scheduled starts', () => {
    assert.throws(() => sx.checkScheduledStart({ directory: '' }, false), (e: any) => e.code === 'workspace_not_given')
    assert.throws(() => sx.checkScheduledStart({ directory: '/definitely/not/here' }, false), (e: any) => e.code === 'workspace_missing')
    // allowedPath names it, but it isn't there
    assert.throws(() => sx.checkScheduledStart({ directory: 'sub', engine: 'claude' }, false), (e: any) => e.code === 'workspace_missing')
    mkdirSync(join(st.projects, 'sub'))
    const r = sx.checkScheduledStart({ directory: 'sub', engine: 'claude', x: 1 }, false)
    assert.deepEqual(r, { directory: join(st.projects, 'sub'), engine: 'claude', x: 1 })
  })
})

describe('rule 10: one send per clientId', () => {
  test('two at once send once; one after another within 10 minutes sends once', async () => {
    let n = 0
    let release!: () => void
    const gate = new Promise<void>(r => { release = r })
    const send = async () => { n++; await gate; return { id: 's1', queued: false } }
    const a = sx.dedupSend('s1', 'c1', send, () => 0)
    const b = sx.dedupSend('s1', 'c1', send, () => 1)
    release()
    assert.deepEqual(await a, await b)
    assert.equal(n, 1)
    await sx.dedupSend('s1', 'c1', send, () => DEDUP_WINDOW_MS - 1)
    assert.equal(n, 1)
  })
  test('after the window, or after a failure, it sends again', async () => {
    let n = 0
    const send = async () => { n++; return { id: 's1', queued: false } }
    await sx.dedupSend('s1', 'c1', send, () => 0)
    await sx.dedupSend('s1', 'c1', send, () => DEDUP_WINDOW_MS + 1)
    assert.equal(n, 2)
    let fails = 0
    const failing = async () => { fails++; throw new Error('nope') }
    await assert.rejects(sx.dedupSend('s2', 'c1', failing, () => 0))
    await assert.rejects(sx.dedupSend('s2', 'c1', failing, () => 0))
    assert.equal(fails, 2)
  })
  test('another session or clientId sends; no clientId always sends', async () => {
    let n = 0
    const send = async () => { n++; return { id: 's1', queued: false } }
    await sx.dedupSend('s1', 'c1', send, () => 0)
    await sx.dedupSend('s2', 'c1', send, () => 0)
    await sx.dedupSend('s1', 'c2', send, () => 0)
    await sx.dedupSend('s1', undefined, send, () => 0)
    await sx.dedupSend('s1', undefined, send, () => 0)
    assert.equal(n, 5)
  })
  test('over HTTP the same clientId twice types once', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const { openDoor } = await import('./send-http.ts')
    const door = await openDoor(sx.routes)
    try {
      const [a, b] = await Promise.all([
        door.send('POST', '/api/chats/s1/say', { text: 'hi', clientId: 'abc' }),
        door.send('POST', '/api/chats/s1/say', { text: 'hi', clientId: 'abc' }),
      ])
      assert.equal(a.status, 200); assert.equal(b.status, 200)
      await door.send('POST', '/api/chats/s1/say', { text: 'hi', clientId: 'abc' })
    } finally { await door.close() }
    assert.equal(st.called('typeInto').length, 1)
  })
})

describe('rule 11: a refused move or restart leaves the session as it was', () => {
  const setup = () => {
    st.addSession({ ref: 's1', startedIn: 'this_app', pid: 77 })
    st.managed.set('s1', { id: 's1', cwd: '/', providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 1, engine: 'term' })
    st.terms.set('s1', 't1')
  }
  test('a terminal that does not close clears the restarting mark (move and restart)', async () => {
    setup()
    st.host.endTermAndWait = async () => false
    await refused(() => sx.moveSession('s1', 'or'), 409, 'tty_occupied', 'The session’s terminal didn’t close. Try again in a moment.')
    assert.equal(st.restarting.has('s1'), false)
    assert.deepEqual(st.called('clearRestarting'), [['s1']])
    assert.equal(st.sessions.get('s1')!.pid, 77)
    await refused(() => sx.restartShared('s1'), 409, 'tty_occupied')
    assert.equal(st.restarting.has('s1'), false)
    assert.equal(st.called('createSharedTerminal').length, 0)
    assert.equal(st.called('endSessionAgents').length, 0)
  })
  test('a start that throws ends the session and clears the mark', async () => {
    setup()
    st.host.createSharedTerminal = () => { throw new Error('tmux died') }
    await assert.rejects(sx.moveSession('s1', 'or'), /tmux died/)
    assert.equal(st.restarting.has('s1'), false)
    assert.equal(st.sessions.get('s1')!.condition, 'over')
    assert.equal(st.sessions.get('s1')!.busyWith, null)
    st.sessions.get('s1')!.condition = 'resting'
    await assert.rejects(sx.restartShared('s1'), /tmux died/)
    assert.equal(st.restarting.has('s1'), false)
    assert.equal(st.sessions.get('s1')!.condition, 'over')
  })
  test('a restart that works marks it for a minute, then 15 s with the same pid', async () => {
    setup()
    const r = await sx.moveSession('s1', 'or')
    assert.deepEqual(r, { id: 's1', forked: false })
    assert.deepEqual(st.called('markRestarting'), [['s1', 77, 60000], ['s1', 77, 15000]])
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.workFolder, resume: 's1', providerId: 'or', permissionMode: 'default' }])
    assert.equal(st.sessions.get('s1')!.pid, null)
    assert.deepEqual(st.called('endSessionAgents'), [['s1']])
  })
})
