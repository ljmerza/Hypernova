// The session menu (rename, stop, respawn, restart, remove) and POST /v1/jobs/respawn, end to end.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const NO_SESSION = { status: 404, code: 'no_session', message: 'That session no longer exists.' }
const UNKNOWN = { status: 404, code: 'not_found', message: 'Unknown endpoint.' }
const NOT_AGENTS = { status: 409, code: 'not_agents', message: 'Only a session in claude agents can be stopped or restarted here.' }
const view = (id: string, title: unknown = null) => ({ view: id, title, permissionMode: null })

test('menu paths: no_session, and other methods aren’t this route’s', async () => {
  for (const v of ['rename', 'stop', 'respawn', 'restart']) {
    assert.deepEqual(err(await r.ask('POST', `/v1/sessions/none/${v}`)), NO_SESSION)
    assert.deepEqual(err(await r.ask('GET', `/v1/sessions/none/${v}`)), UNKNOWN)
  }
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/none')), NO_SESSION)
  assert.deepEqual(err(await r.ask('PUT', '/v1/sessions/none')), UNKNOWN)
})

test('rename: the name cleaned and cut; bad_name; Codex keeps; the server’s run; not_open', async () => {
  r.fake.addSession({ id: 's1' })
  const badName = { status: 400, code: 'bad_name', message: 'Give it a name.' }
  for (const body of [{}, { name: '   \n\t ' }, { name: { a: 1 } }]) {
    assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/rename', { body })), badName)
  }
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/rename', { body: { name: 'x' } })), { status: 409, code: 'not_open', message: 'Only an open session can be renamed.' })
  r.fake.set('isSdk', () => true)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/rename', { body: { name: 'x' } })), { status: 409, code: 'no_terminal', message: 'Only a session in a terminal can be renamed.' })
  r.fake.set('isSdk', () => false)
  r.fake.set('isLiveTerminal', () => true)
  const long = '  a\n\nb ' + 'c'.repeat(100)
  const ok = await r.ask('POST', '/v1/sessions/s1/rename', { body: { name: long } })
  const want = ('a b ' + 'c'.repeat(100)).slice(0, 80)
  assert.equal(want.length, 80)
  assert.deepEqual(ok.body, { session: view('s1', want) })
  assert.deepEqual(r.fake.of('promptSession'), [['s1', `/rename ${want}`, { noFork: true }]])
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  r.fake.set('renameCodex', async () => 'kept-it')
  assert.deepEqual((await r.ask('POST', '/v1/sessions/cx/rename', { body: { name: 'Codex one' } })).body, { session: view('cx'), kept: 'kept-it' })
  assert.deepEqual(r.fake.of('renameCodex'), [['cx', 'Codex one']])
})

test('rename: a job without a terminal is renamed; the sending piece’s 409 passes through and nothing is titled', async () => {
  r.fake.addSession({ id: 's1' })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  assert.equal((await r.ask('POST', '/v1/sessions/s1/rename', { body: { name: 'n' } })).status, 200)
  r.fake.sessions.get('s1')!['title'] = 'old'
  r.fake.set('promptSession', async () => { throw new HostRefusal(409, 'held_elsewhere', 'Open in a terminal the server doesn’t hold.') })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/rename', { body: { name: 'new' } })), { status: 409, code: 'held_elsewhere', message: 'Open in a terminal the server doesn’t hold.' })
  assert.equal(r.fake.sessions.get('s1')!['title'], 'old')
})

test('Codex stop interrupts; Codex DELETE closes its terminal then removes it', async () => {
  r.fake.addSession({ id: 'cx', providerId: 'codex', state: 'running' })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/cx/stop')).body, { session: view('cx') })
  assert.deepEqual(r.fake.of('interruptCodex'), [['cx']])
  r.fake.set('termOf', () => 'ct')
  r.fake.set('endTermAndWait', async () => false)
  assert.deepEqual((await r.ask('DELETE', '/v1/sessions/cx')).body, { ok: true, session: view('cx') })
  const names = r.fake.calls.map(c => c.name)
  assert.ok(names.indexOf('endTermAndWait') < names.indexOf('removeCodex'))
  assert.deepEqual(r.fake.of('removeCodex'), [['cx']])
  // respawn on Codex is not a job's
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/cx/respawn')), NOT_AGENTS)
})

test('DELETE not a job: at rest, terminal closes first; terminal_open when it doesn’t', async () => {
  r.fake.addSession({ id: 's1', state: 'error', pid: 9 })
  r.fake.set('termOf', () => 't1')
  r.fake.set('endTermAndWait', async () => false)
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1')), { status: 409, code: 'terminal_open', message: 'Its terminal didn’t close. Try again, or close it on the server.' })
  assert.equal(r.fake.of('removeFromHome').length, 0)
  r.fake.set('termOf', () => null)
  const ok = await r.ask('DELETE', '/v1/sessions/s1')
  assert.deepEqual(ok.body, { ok: true, session: view('s1') })
  assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 9, false]])
})

test('restart not a job: restartShared, its refusals its own', async () => {
  r.fake.addSession({ id: 's1' })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/restart')).body, { session: view('s1') })
  r.fake.set('restartShared', async () => { throw new HostRefusal(409, 'not_shared', 'Not in a shared terminal.') })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/restart')), { status: 409, code: 'not_shared', message: 'Not in a shared terminal.' })
})

test('no job: stop and respawn are not_agents (the setting off hides any job)', async () => {
  r.fake.addSession({ id: 's1' })
  r.fake.set('agentJobOf', () => 'job1')
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/stop')), NOT_AGENTS)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/respawn')), NOT_AGENTS)
  assert.equal(r.fake.of('agentJobCommand').length, 0)
})

test('a job: its watcher closes first, then the job command; refusals; agentOutdated cleared', async () => {
  r.fake.addSession({ id: 's1', agentOutdated: true, pid: 55, state: 'running' })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  r.fake.set('termOf', () => 'w1')
  r.fake.set('endTermAndWait', async () => false)
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/stop')).body, { session: view('s1') })
  assert.equal(r.fake.sessions.get('s1')!.agentOutdated, true)
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/restart')).body, { session: view('s1') })
  assert.equal(r.fake.sessions.get('s1')!.agentOutdated, undefined)
  await r.ask('POST', '/v1/sessions/s1/respawn')
  // DELETE of a job doesn't ask whether it's at rest
  assert.deepEqual((await r.ask('DELETE', '/v1/sessions/s1')).body, { ok: true, session: view('s1') })
  assert.deepEqual(r.fake.of('agentJobCommand'), [['stop', 'job1'], ['respawn', 'job1'], ['respawn', 'job1'], ['rm', 'job1']])
  assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 55]])
  const names = r.fake.calls.map(c => c.name).filter(n => n === 'endTermAndWait' || n === 'agentJobCommand')
  assert.deepEqual(names, ['endTermAndWait', 'agentJobCommand', 'endTermAndWait', 'agentJobCommand', 'endTermAndWait', 'agentJobCommand', 'endTermAndWait', 'agentJobCommand'])
  r.fake.set('agentJobCommand', async () => ({ ok: false, said: 'job is gone' }))
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/stop')), { status: 409, code: 'agents_refused', message: 'job is gone' })
  r.fake.set('agentJobCommand', async () => ({ ok: false, said: '' }))
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1')), { status: 409, code: 'agents_refused', message: 'claude agents didn’t do it.' })
  assert.equal(r.fake.of('removeFromHome').length, 1)
})

test('POST /v1/jobs/respawn: setting off; every outdated job in order, limited by ids', async () => {
  assert.deepEqual(err(await r.ask('POST', '/v1/jobs/respawn')), { status: 409, code: 'not_agents', message: 'Sessions don’t run in claude agents on this computer.' })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.addSession({ id: 'a', agentOutdated: true })
  r.fake.addSession({ id: 'b', agentOutdated: false })
  r.fake.addSession({ id: 'c', agentOutdated: true })
  r.fake.addSession({ id: 'd', agentOutdated: true })
  r.fake.set('agentJobOf', id => (id === 'd' ? null : `job-${id}`))
  r.fake.set('termOf', id => (id === 'c' ? 'tc' : null))
  r.fake.set('agentJobCommand', async (_v, job) => (job === 'job-c' ? { ok: false, said: 'no' } : { ok: true, said: 'done' }))
  const res = await r.ask('POST', '/v1/jobs/respawn')
  assert.deepEqual(res.body, { results: [{ id: 'a', job: 'job-a', ok: true, said: 'done' }, { id: 'c', job: 'job-c', ok: false, said: 'no' }] })
  assert.deepEqual(r.fake.of('endTermAndWait'), [['tc']])
  assert.equal(r.fake.sessions.get('a')!.agentOutdated, undefined)
  assert.equal(r.fake.sessions.get('c')!.agentOutdated, true)
  const limited = await r.ask('POST', '/v1/jobs/respawn', { body: { ids: ['c', 7, 'b'] } })
  assert.deepEqual(limited.body.results.map((x: any) => x.id), ['c'])
  const notArray = await r.ask('POST', '/v1/jobs/respawn', { body: { ids: 'c' } })
  assert.deepEqual(notArray.body.results.map((x: any) => x.id), ['c'])
})
