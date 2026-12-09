// The session menu (retitle, end, relaunch, reboot, remove) and POST /api/background-jobs/relaunch, end to end.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const NO_SESSION = { status: 404, code: 'chat_missing', message: 'That session no longer exists.' }
const UNKNOWN = { status: 404, code: 'nothing_there', message: 'Unknown endpoint.' }
const NOT_AGENTS = { status: 409, code: 'not_job_mode', message: 'Only a session in claude agents can be ended or restarted here.' }
const view = (id: string, heading: unknown = null) => ({ view: id, heading, askMode: null })

test('menu paths: chat_missing, and other methods aren’t this route’s', async () => {
  for (const v of ['retitle', 'end', 'relaunch', 'reboot']) {
    assert.deepEqual(err(await r.ask('POST', `/api/chats/none/${v}`)), NO_SESSION)
    assert.deepEqual(err(await r.ask('GET', `/api/chats/none/${v}`)), UNKNOWN)
  }
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/none')), NO_SESSION)
  assert.deepEqual(err(await r.ask('PUT', '/api/chats/none')), UNKNOWN)
})

test('retitle: the handle cleaned and cut; handle_wrong; Codex persisted; the server’s run; not_open', async () => {
  r.fake.addSession({ ref: 's1' })
  const badName = { status: 400, code: 'handle_wrong', message: 'Give it a name.' }
  for (const body of [{}, { handle: '   \n\t ' }, { handle: { a: 1 } }, { name: 'old key' }]) {
    assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/retitle', { body })), badName)
  }
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'x' } })), { status: 409, code: 'not_open', message: 'Only an open session can be renamed.' })
  r.fake.set('isSdk', () => true)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'x' } })), { status: 409, code: 'tty_missing', message: 'Only a session in a terminal can be renamed.' })
  r.fake.set('isSdk', () => false)
  r.fake.set('isLiveTerminal', () => true)
  const long = '  a\n\nb ' + 'c'.repeat(100)
  const ok = await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: long } })
  const want = ('a b ' + 'c'.repeat(100)).slice(0, 80)
  assert.equal(want.length, 80)
  assert.deepEqual(ok.body, { chat: view('s1', want) })
  // Change 8: the heading is the host's `renamed`, not an `upsertSession` of this piece's.
  assert.deepEqual(r.fake.of('renamed'), [['s1', want]])
  assert.deepEqual(r.fake.of('upsertSession'), [])
  assert.deepEqual(r.fake.of('promptSession'), [['s1', `/rename ${want}`, { noFork: true }]])
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  r.fake.set('renameCodex', async () => 'kept-it')
  assert.deepEqual((await r.ask('POST', '/api/chats/cx/retitle', { body: { handle: 'Codex one' } })).body, { chat: view('cx'), persisted: 'kept-it' })
  assert.deepEqual(r.fake.of('renameCodex'), [['cx', 'Codex one']])
})

test('retitle: a job without a terminal is renamed; the sending piece’s 409 passes through and nothing is titled', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  assert.equal((await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'n' } })).status, 200)
  r.fake.sessions.get('s1')!['heading'] = 'old'
  r.fake.set('promptSession', async () => { throw new HostRefusal(409, 'held_elsewhere', 'Open in a terminal the server doesn’t hold.') })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'new' } })), { status: 409, code: 'held_elsewhere', message: 'Open in a terminal the server doesn’t hold.' })
  assert.equal(r.fake.sessions.get('s1')!['heading'], 'old')
})

test('Codex end interrupts; Codex DELETE closes its terminal then removes it', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex', condition: 'busy' })
  assert.deepEqual((await r.ask('POST', '/api/chats/cx/end')).body, { chat: view('cx') })
  assert.deepEqual(r.fake.of('interruptCodex'), [['cx']])
  r.fake.set('termOf', () => 'ct')
  r.fake.set('endTermAndWait', async () => false)
  assert.deepEqual((await r.ask('DELETE', '/api/chats/cx')).body, { success: true, chat: view('cx') })
  const names = r.fake.calls.map(c => c.name)
  assert.ok(names.indexOf('endTermAndWait') < names.indexOf('removeCodex'))
  assert.deepEqual(r.fake.of('removeCodex'), [['cx']])
  // relaunch on Codex is not a job's
  assert.deepEqual(err(await r.ask('POST', '/api/chats/cx/relaunch')), NOT_AGENTS)
})

test('DELETE not a job: at rest, terminal closes first; tty_showing when it doesn’t', async () => {
  r.fake.addSession({ ref: 's1', condition: 'broke', pid: 9 })
  r.fake.set('termOf', () => 't1')
  r.fake.set('endTermAndWait', async () => false)
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1')), { status: 409, code: 'tty_showing', message: 'Its terminal didn’t close. Try again, or close it on the server.' })
  assert.equal(r.fake.of('removeFromHome').length, 0)
  r.fake.set('termOf', () => null)
  const ok = await r.ask('DELETE', '/api/chats/s1')
  assert.deepEqual(ok.body, { success: true, chat: view('s1') })
  assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 9, false]])
})

test('reboot not a job: restartShared, its refusals its own', async () => {
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/reboot')).body, { chat: view('s1') })
  r.fake.set('restartShared', async () => { throw new HostRefusal(409, 'not_shared', 'Not in a shared terminal.') })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/reboot')), { status: 409, code: 'not_shared', message: 'Not in a shared terminal.' })
})

test('no job: end and relaunch are not_job_mode (the setting off hides any job)', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('agentJobOf', () => 'job1')
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/end')), NOT_AGENTS)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/relaunch')), NOT_AGENTS)
  assert.equal(r.fake.of('agentJobCommand').length, 0)
})

test('a job: its watcher closes first, then the job command; refusals; engineOutdated cleared', async () => {
  r.fake.addSession({ ref: 's1', engineOutdated: true, pid: 55, condition: 'busy' })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  r.fake.set('termOf', () => 'w1')
  r.fake.set('endTermAndWait', async () => false)
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/end')).body, { chat: view('s1') })
  assert.equal(r.fake.sessions.get('s1')!.engineOutdated, true)
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/reboot')).body, { chat: view('s1') })
  assert.equal(r.fake.sessions.get('s1')!.engineOutdated, undefined)
  await r.ask('POST', '/api/chats/s1/relaunch')
  // DELETE of a job doesn't ask whether it's at rest
  assert.deepEqual((await r.ask('DELETE', '/api/chats/s1')).body, { success: true, chat: view('s1') })
  assert.deepEqual(r.fake.of('agentJobCommand'), [['stop', 'job1'], ['respawn', 'job1'], ['respawn', 'job1'], ['rm', 'job1']])
  assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 55]])
  const names = r.fake.calls.map(c => c.name).filter(n => n === 'endTermAndWait' || n === 'agentJobCommand')
  assert.deepEqual(names, ['endTermAndWait', 'agentJobCommand', 'endTermAndWait', 'agentJobCommand', 'endTermAndWait', 'agentJobCommand', 'endTermAndWait', 'agentJobCommand'])
  r.fake.set('agentJobCommand', async () => ({ ok: false, said: 'job is gone' }))
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/end')), { status: 409, code: 'jobs_refused', message: 'job is gone' })
  r.fake.set('agentJobCommand', async () => ({ ok: false, said: '' }))
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1')), { status: 409, code: 'jobs_refused', message: 'claude agents didn’t do it.' })
  assert.equal(r.fake.of('removeFromHome').length, 1)
})

test('POST /api/background-jobs/relaunch: setting off; every outdated job in order, limited by refs', async () => {
  assert.deepEqual(err(await r.ask('POST', '/api/background-jobs/relaunch')), { status: 409, code: 'not_job_mode', message: 'Sessions don’t run in claude agents on this computer.' })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.addSession({ ref: 'a', engineOutdated: true })
  r.fake.addSession({ ref: 'b', engineOutdated: false })
  r.fake.addSession({ ref: 'c', engineOutdated: true })
  r.fake.addSession({ ref: 'd', engineOutdated: true })
  r.fake.set('agentJobOf', id => (id === 'd' ? null : `job-${id}`))
  r.fake.set('termOf', id => (id === 'c' ? 'tc' : null))
  r.fake.set('agentJobCommand', async (_v, job) => (job === 'job-c' ? { ok: false, said: 'no' } : { ok: true, said: 'done' }))
  const res = await r.ask('POST', '/api/background-jobs/relaunch')
  assert.deepEqual(res.body, { hits: [{ ref: 'a', chore: 'job-a', success: true, spokenText: 'done' }, { ref: 'c', chore: 'job-c', success: false, spokenText: 'no' }] })
  assert.deepEqual(r.fake.of('endTermAndWait'), [['tc']])
  assert.equal(r.fake.sessions.get('a')!.engineOutdated, undefined)
  assert.equal(r.fake.sessions.get('c')!.engineOutdated, true)
  const limited = await r.ask('POST', '/api/background-jobs/relaunch', { body: { refs: ['c', 7, 'b'] } })
  assert.deepEqual(limited.body.hits.map((x: any) => x.ref), ['c'])
  const notArray = await r.ask('POST', '/api/background-jobs/relaunch', { body: { refs: 'c' } })
  assert.deepEqual(notArray.body.hits.map((x: any) => x.ref), ['c'])
})
