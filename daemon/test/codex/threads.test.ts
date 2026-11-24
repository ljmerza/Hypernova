// Following threads: restarts, joining, terminal threads, history, the session menu, deletion.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { rig, until, pause } from './helpers.ts'
import { tempDir } from './host-stub.ts'
import type { ThreadRecord } from '../../src/codex/contract.ts'

const HOUR = 3_600_000

function record(id: string, over: Partial<ThreadRecord> = {}): ThreadRecord {
  const now = Date.now()
  return { id, cwd: '/w', title: 'T ' + id, model: 'gpt-test', effort: null, mode: 'read-only', createdAt: now - HOUR, lastActivityAt: now - 60_000, origin: 'hypernova', started: true, ...over }
}

function writeRecords(dir: string, recs: ThreadRecord[]) {
  fs.writeFileSync(path.join(dir, 'codex-threads.json'), JSON.stringify(recs))
}

test('restore on boot: sessions from records, ended, keeping their last activity', async () => {
  const dir = tempDir()
  const old = Date.now() - 10 * HOUR
  writeRecords(dir, [record('aaaaaaaa-1', { lastActivityAt: old, origin: 'terminal', mode: 'danger-full-access', extra: 'kept' })])
  const r = await rig({ stateDir: dir, codexOn: false })
  try {
    r.codex.restoreOnBoot()
    const s = r.host.session('aaaaaaaa-1')!
    assert.equal(s.state, 'ended')
    assert.equal(s.lastActivityAt, old)
    assert.equal(s.agent, 'codex')
    assert.equal(s.permissionMode, 'danger-full-access')
    assert.equal(s.origin, 'terminal')
    assert.equal(s.transcriptPath, '')
    assert.equal(s.bypassAvailable, false)
    assert.equal(r.codex.records().length, 1)
    assert.equal(r.codex.isOfferedMode('danger-full-access'), false)
    assert.deepEqual([...r.codex.offeredModes], ['read-only', 'workspace-write'])
  } finally { await r.done(); fs.rmSync(dir, { recursive: true, force: true }) }
})

test('a new connection joins Home threads shown in a terminal or active in the last 6 hours', async () => {
  const dir = tempDir()
  const now = Date.now()
  writeRecords(dir, [
    record('recent-1', { lastActivityAt: now - HOUR }),
    record('stale-1', { lastActivityAt: now - 7 * HOUR }),
    record('offhome-1', { lastActivityAt: now - HOUR }),
    record('unstarted-1', { lastActivityAt: now - HOUR, started: false }),
    record('shown-1', { lastActivityAt: now - 30 * HOUR }),
  ])
  const r = await rig({ stateDir: dir, codexOn: false })
  try {
    for (const id of ['recent-1', 'stale-1', 'offhome-1', 'unstarted-1', 'shown-1']) r.fake.addThread(id)
    r.codex.restoreOnBoot()
    r.host.offHome.add('offhome-1')
    r.host.session('shown-1')!.term = { id: 'term-1' }
    r.codex.setEnabled(true)
    await until(() => r.fake.count('thread/resume') === 2)
    await pause(50)
    assert.deepEqual(r.fake.callsOf('thread/resume').map((c) => c.params).sort((a, b) => a.threadId.localeCompare(b.threadId)), [
      { threadId: 'recent-1', excludeTurns: true }, { threadId: 'shown-1', excludeTurns: true },
    ])
    await until(() => r.host.session('recent-1')!.state === 'idle')
    assert.equal(r.host.session('recent-1')!.lastActivityAt, now - HOUR, 'joining is not activity')
    assert.equal(r.host.session('stale-1')!.state, 'ended')
    // history read once per run
    await until(() => r.fake.count('thread/read') === 2)
    await r.codex.loadHistory('recent-1')
    assert.equal(r.fake.count('thread/read'), 2)

    // a second connection re-joins them
    r.codex.forTests.dropLink()
    await r.codex.needLink()
    await until(() => r.fake.count('thread/resume') === 4)
    assert.equal(r.fake.count('thread/read'), 2, 'history is not read again')
  } finally { await r.done(); fs.rmSync(dir, { recursive: true, force: true }) }
})

test('a restart: a turn Codex no longer runs is abandoned and the queue goes; one running elsewhere is working', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'one' })
    await until(() => r.codex.forTests.turnOf(id) !== null)
    r.fake.notify('item/started', { threadId: id, turnId: 'turn-1', item: { id: 'c1', type: 'commandExecution', command: 'sleep 100', status: 'inProgress' } })
    await until(() => r.host.events(id).some((e) => e.id === 'c1'))
    const c1 = r.host.events(id).find((e) => e.id === 'c1')!
    await r.codex.sendPrompt(id, 'two')
    // the daemon loses its connection, and the turn ends while it's away
    r.codex.forTests.dropLink()
    r.fake.threads.get(id)!.turn = null
    await r.codex.needLink()
    await r.fake.waitForCount('turn/start', 2)
    assert.equal(r.fake.callsOf('turn/start')[1]!.params.input[0].text, 'two')
    assert.equal(c1.status, 'error', 'settled as stopped')
    assert.ok(r.host.resent.some((x) => x.evId === 'c1'))
    assert.equal(r.fake.count('thread/read'), 1, 'its history is read again')

    // another daemon (a restart) finds the thread running in a terminal
    const { openCodex } = await import('../../src/codex/core.ts')
    const { makeHost } = await import('./host-stub.ts')
    const host2 = makeHost({ stateDir: r.host.stateDir })
    const codex2 = openCodex(host2)
    try {
      r.fake.threads.get(id)!.history = [
        { id: 'turn-1', status: 'completed', startedAt: 1, completedAt: 2, items: [{ id: 'a1', type: 'agentMessage', text: 'Earlier answer' }] },
        { id: 'turn-2', status: 'inProgress', startedAt: Math.floor(Date.now() / 1000), items: [{ id: 'u2', type: 'userMessage', content: [{ type: 'text', text: 'two' }] }] },
      ]
      codex2.restoreOnBoot()
      assert.equal(host2.session(id)!.state, 'ended')
      codex2.startLink()
      await until(() => host2.session(id)!.state === 'working')
      assert.equal(host2.session(id)!.activity, 'Working')
      await until(() => codex2.forTests.turnOf(id) === 'turn-2')
      assert.equal(host2.session(id)!.lastText, 'Earlier answer')
      assert.deepEqual(host2.events(id).map((e) => e.id), ['t:a1', 'r:turn-1', 'u:u2'])
      r.fake.end(id)
      await until(() => host2.session(id)!.state === 'idle')
      assert.equal(codex2.forTests.turnOf(id), null)
    } finally { codex2.setEnabled(false); host2.cleanup() }
  } finally { await r.done() }
})

test('thread/status/changed joins a thread that became joinable', async () => {
  const r = await rig()
  try {
    await r.codex.needLink()
    r.codex.saveRecord(record('later-1', { lastActivityAt: Date.now() - 10 * HOUR, origin: 'terminal' }))
    r.codex.restoreOnBoot()
    r.fake.addThread('later-1', { empty: true })
    r.fake.notify('thread/status/changed', { threadId: 'later-1', status: { type: 'idle' } })
    await r.fake.waitFor('thread/resume')
    await pause(20)
    assert.equal(r.host.session('later-1')!.state, 'ended', 'not joinable yet')
    r.fake.threads.get('later-1')!.empty = false
    r.fake.threads.get('later-1')!.turn = 'turn-x'
    r.fake.notify('thread/status/changed', { threadId: 'later-1', status: { type: 'active' } })
    await until(() => r.host.session('later-1')!.state === 'working')
    assert.equal(r.fake.count('thread/resume'), 2)
    // notLoaded: no longer followed, and ended
    r.fake.notify('thread/status/changed', { threadId: 'later-1', status: { type: 'notLoaded' } })
    r.fake.notify('thread/status/changed', { threadId: 'later-1', status: { type: 'systemError' } })
    await until(() => r.host.session('later-1')!.state === 'error')
    r.fake.notify('thread/status/changed', { threadId: 'later-1', status: { type: 'notLoaded' } })
    await until(() => r.host.session('later-1')!.state === 'ended')
  } finally { await r.done() }
})

test('a waiting terminal thread becomes a session only once joinable', async () => {
  const r = await rig()
  try {
    assert.equal(await r.codex.followTerminal('term-abc-1', '/t', 'terminal'), false, 'no connection')
    await r.codex.needLink()
    await until(() => r.fake.count('thread/resume') === 1)
    r.fake.addThread('term-abc-1', { empty: true, sandbox: { type: 'workspaceWrite' } })
    assert.equal(await r.codex.followTerminal('term-abc-1', '/t', 'terminal'), false)
    assert.equal(r.host.session('term-abc-1'), undefined)
    assert.equal(r.codex.knows('term-abc-1'), false)
    r.fake.threads.get('term-abc-1')!.empty = false
    r.fake.notify('thread/status/changed', { threadId: 'term-abc-1', status: { type: 'idle' } })
    await until(() => r.host.session('term-abc-1') !== undefined)
    await until(() => r.host.session('term-abc-1')!.state === 'idle')
    const rec = r.codex.record('term-abc-1')!
    assert.equal(rec.origin, 'terminal')
    assert.equal(rec.mode, 'workspace-write')
    assert.equal(rec.title, 'New session')
    assert.equal(rec.started, true)
    assert.equal(rec.model, null)
    assert.equal(r.host.session('term-abc-1')!.agent, 'codex')
    // known now: a later report just joins
    assert.equal(await r.codex.followTerminal('term-abc-1', '/t', 'terminal'), true)
    assert.equal(r.codex.records().filter((t) => t.id === 'term-abc-1').length, 1)
  } finally { await r.done() }
})

test('rename: in Codex, the method-missing fallback, a never-started thread, a refusal', async () => {
  const r = await rig()
  try {
    const id = await r.codex.startConversation({ cwd: '/w', context: '' })
    assert.equal(await r.codex.renameThread(id, 'Better name'), 'codex')
    assert.deepEqual(r.fake.callsOf('thread/name/set')[0]!.params, { threadId: id, name: 'Better name' })
    assert.equal(r.host.session(id)!.title, 'Better name')
    assert.equal(r.codex.record(id)!.title, 'Better name')
    await pause(20) // Codex's own thread/name/updated echo of it arrives
    assert.equal(r.host.session(id)!.title, 'Better name')

    delete r.fake.handlers['thread/name/set']
    assert.equal(await r.codex.renameThread(id, 'Older Codex'), 'hypernova')
    assert.equal(r.codex.record(id)!.title, 'Older Codex')
    r.fake.handlers['thread/name/set'] = () => { throw { code: -32600, message: 'unknown variant `thread/name/set`' } }
    assert.equal(await r.codex.renameThread(id, 'Variant'), 'hypernova')
    r.fake.handlers['thread/name/set'] = () => { throw { code: -32000, message: 'name too long' } }
    const e = await r.codex.renameThread(id, 'x'.repeat(10)).catch((x) => x)
    assert.equal(e.status, 502)
    assert.equal(e.code, 'codex_said_no')
    assert.equal(e.message, 'name too long')
    assert.equal(r.codex.record(id)!.title, 'Variant')

    r.fake.autoPlay = false
    const fresh = await r.codex.startConversation({ cwd: '/w', prompt: 'x' }).catch(() => null)
    assert.ok(fresh)
    const never = await r.codex.startConversation({ cwd: '/w', context: '' })
    r.codex.saveRecord({ ...r.codex.record(never)!, started: false })
    const before = r.fake.count('thread/name/set')
    assert.equal(await r.codex.renameThread(never, 'Local only'), 'hypernova')
    assert.equal(r.fake.count('thread/name/set'), before)
    assert.equal(r.host.session(never)!.title, 'Local only')
    await assert.rejects(r.codex.renameThread('nope', 'x'), { status: 404, code: 'chat_missing' })
  } finally { await r.done() }
})

test('thread/name/updated sets the title, trimmed and clipped', async () => {
  const r = await rig()
  try {
    const id = await r.codex.startConversation({ cwd: '/w', context: '' })
    r.fake.notify('thread/name/updated', { threadId: id, threadName: '   ' })
    r.fake.notify('thread/name/updated', { thread: { id }, threadName: '  ' + 'n'.repeat(100) + '  ' })
    await until(() => r.host.session(id)!.title.startsWith('nnn'))
    assert.equal(r.host.session(id)!.title, 'n'.repeat(79) + '…')
    assert.equal(r.codex.record(id)!.title, 'n'.repeat(79) + '…')
  } finally { await r.done() }
})

test('Remove and bring back', async () => {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'go' })
    await until(() => r.codex.forTests.turnOf(id) !== null)
    await r.codex.removeFromList(id)
    assert.equal(r.fake.count('turn/interrupt'), 1)
    await r.fake.waitFor('thread/unsubscribe', (c) => c.params.threadId === id)
    assert.equal(r.host.isOffHome(id), true)
    assert.equal(r.codex.knows(id), true, 'nothing deleted')
    await until(() => r.host.session(id)!.state === 'idle')
    r.host.updateSession(id, { state: 'ended' })

    const before = Date.now()
    await r.codex.bringBack(id)
    assert.equal(r.host.isOffHome(id), false)
    assert.ok(r.fake.callsOf('thread/resume').some((c) => c.params.threadId === id))
    assert.equal(r.host.session(id)!.state, 'idle')
    assert.ok(r.host.session(id)!.lastActivityAt >= before)
    await assert.rejects(r.codex.removeFromList('nope'), { status: 404 })
    await assert.rejects(r.codex.bringBack('nope'), { status: 404 })
    // stopFollowing only unsubscribes a followed thread
    const n = r.fake.count('thread/unsubscribe')
    r.codex.stopFollowing(id)
    r.codex.stopFollowing(id)
    await r.fake.waitForCount('thread/unsubscribe', n + 1)
    await pause(20)
    assert.equal(r.fake.count('thread/unsubscribe'), n + 1)
  } finally { await r.done() }
})

test('thread/deleted forgets everything', async () => {
  const r = await rig()
  try {
    const id = await r.codex.startConversation({ cwd: '/w', context: '' })
    r.fake.notify('thread/deleted', { threadId: id })
    await until(() => r.host.forgotten.includes(id))
    assert.equal(r.codex.knows(id), false)
    assert.equal(r.host.session(id), undefined)
    const onDisk = JSON.parse(fs.readFileSync(path.join(r.host.stateDir, 'codex-threads.json'), 'utf8'))
    assert.equal(onDisk.some((t: any) => t.id === id), false)
    assert.equal(r.fake.calls.some((c) => /delete|archive/.test(c.method)), false)
    await assert.rejects(r.codex.sendPrompt(id, 'x'), { status: 404 })
  } finally { await r.done() }
})

test('history: read once, not before Codex wrote the thread, a failure left unread', async () => {
  const r = await rig()
  try {
    await r.codex.loadHistory('nope')
    r.codex.saveRecord(record('hist-1', { lastActivityAt: Date.now() - 10 * HOUR }))
    r.codex.saveRecord(record('hist-2', { lastActivityAt: Date.now() - 10 * HOUR, started: false }))
    r.codex.restoreOnBoot()
    await r.codex.loadHistory('hist-1')
    assert.equal(r.fake.count('thread/read'), 0, 'no connection: nothing, not marked')
    await r.codex.needLink()
    r.fake.addThread('hist-1', { history: [{ id: 't1', status: 'completed', startedAt: 10, completedAt: 11, items: [{ id: 'a', type: 'agentMessage', text: 'Hello there' }] }] })
    r.fake.handlers['thread/read'] = () => { throw { code: -1, message: 'disk on fire' } }
    await r.codex.loadHistory('hist-1')
    assert.ok(r.host.logs.some((l) => l === 'codex history read failed hist-1 disk on fire'))
    delete r.fake.handlers['thread/read']
    r.fake.handlers['thread/read'] = (p) => ({ thread: { id: p.threadId, turns: r.fake.threads.get(p.threadId)?.history ?? [] } })
    await r.codex.loadHistory('hist-1')
    await r.codex.loadHistory('hist-1')
    assert.deepEqual(r.fake.callsOf('thread/read').map((c) => c.params), [
      { threadId: 'hist-1', includeTurns: true }, { threadId: 'hist-1', includeTurns: true },
    ])
    assert.deepEqual(r.host.events('hist-1').map((e) => e.id), ['t:a', 'r:t1'])
    assert.equal(r.host.session('hist-1')!.lastText, 'Hello there')
    await r.codex.loadHistory('hist-2')
    assert.equal(r.fake.count('thread/read'), 2)
  } finally { await r.done() }
})
