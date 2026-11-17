/** Change 2: every way a session comes back names its mode. */
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openSending, type Sending } from '../../src/http/send.ts'
import { makeStand, type Stand } from './send-host.ts'
import { openDoor, type Door } from './send-http.ts'

let st: Stand
let sx: Sending
let door: Door
beforeEach(async () => {
  st = makeStand()
  sx = openSending(st.host, { sleep: async () => {} })
  door = await openDoor(sx.routes)
})
afterEach(async () => { await door.close(); st.cleanup() })

const GIVEN_BACK = ['default', 'manual', 'acceptEdits', 'auto', 'plan', 'dontAsk']
/** [name, the session's mode, the mode it comes back in] */
const CASES: [string, string | null | undefined, string][] = [
  ...GIVEN_BACK.map((m): [string, string, string] => [m, m, m]),
  ['bypassPermissions', 'bypassPermissions', 'default'],
  ['no mode', undefined, 'default'],
  ['null', null, 'default'],
  ['empty', '', 'default'],
  ['an unknown word', 'yolo', 'default'],
]
const opts = (name: string, i = 0) => st.called(name)[i]![0] as Record<string, unknown>
const record = (id: string, extra: Record<string, unknown> = {}) =>
  st.managed.set(id, { id, cwd: '/', providerId: 'anthropic', model: null, permissionMode: 'bypassPermissions', createdAt: 1, ...extra })

describe('change 2: each start names the mode it comes back in', () => {
  for (const [name, mode, want] of CASES) {
    test(`change 2: ${name} → ${want}: a message resuming an ended session as a job`, async () => {
      st.flags.agentsOn = true
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode }); st.transcript('s1')
      await sx.promptSession('s1', 'hi')
      assert.equal(st.called('createSharedTerminal').length, 0)
      assert.equal(opts('createAgentsJob').permissionMode, want)
      assert.equal(opts('createAgentsJob').resume, 's1')
    })
    test(`change 2: ${name} → ${want}: a message resuming in place`, async () => {
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode })
      await sx.promptSession('s1', 'hi')
      assert.deepEqual(st.called('createSharedTerminal'), [[{ cwd: st.sessions.get('s1')!.cwd, prompt: 'hi', resume: 's1', permissionMode: want }]])
    })
    test(`change 2: ${name} → ${want}: a message forking a session open elsewhere, shared terminal and SDK`, async () => {
      st.addSession({ id: 's1', permissionMode: mode }); st.live.add('s1')
      await sx.promptSession('s1', 'hi')
      assert.deepEqual(st.called('createSharedTerminal'), [[{ cwd: st.sessions.get('s1')!.cwd, prompt: 'hi', forkFrom: 's1', permissionMode: want }]])
      st.flags.shared = false
      await sx.promptSession('s1', 'again')
      assert.deepEqual(st.called('createRun'), [[{ cwd: st.sessions.get('s1')!.cwd, prompt: 'again', forkFrom: 's1', permissionMode: want }]])
    })
    test(`change 2: ${name} → ${want}: restartShared`, async () => {
      st.addSession({ id: 's1', permissionMode: mode }); st.terms.set('s1', 't1')
      await sx.restartShared('s1')
      assert.equal(opts('createSharedTerminal').permissionMode, want)
      assert.equal(opts('createSharedTerminal').resume, 's1')
    })
    test(`change 2: ${name} → ${want}: moveSession restarting its own terminal`, async () => {
      st.addSession({ id: 's1', permissionMode: mode, origin: 'hypernova', pid: 7 }); st.terms.set('s1', 't1')
      record('s1', { engine: 'term' })
      await sx.moveSession('s1', 'or')
      assert.deepEqual(st.called('createSharedTerminal'), [[{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', providerId: 'or', permissionMode: want }]])
    })
    test(`change 2: ${name} → ${want}: moveSession starting an ended one again`, async () => {
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode })
      await sx.moveSession('s1', 'or')
      assert.deepEqual(st.called('createSharedTerminal'), [[{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', providerId: 'or', permissionMode: want }]])
    })
    test(`change 2: ${name} → ${want}: moveSession forking`, async () => {
      st.addSession({ id: 's1', permissionMode: mode }); st.live.add('s1')
      await sx.moveSession('s1', 'or')
      assert.deepEqual(st.called('createSharedTerminal'), [[{ cwd: st.sessions.get('s1')!.cwd, forkFrom: 's1', providerId: 'or', permissionMode: want }]])
    })
  }
})

describe('change 2: taking over an ended terminal session', () => {
  for (const [name, mode, want] of CASES) {
    test(`change 2: ${name} → ${want}: the saved record of a taken-over session`, async () => {
      st.flags.shared = false
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode })
      await sx.promptSession('s1', 'hi')
      assert.equal(st.called('saveManaged').length, 1)
      assert.equal(st.managed.get('s1')!.permissionMode, want)
      assert.deepEqual(st.called('runPrompt'), [['s1', 'hi', undefined]])
    })
  }
})

describe('change 2: the server’s own session, ended, coming back', () => {
  for (const [name, mode, want] of CASES) {
    test(`change 2: ${name} → ${want}: a message to the server’s own ended session`, async () => {
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode }); st.sdk.add('s1'); record('s1')
      await sx.promptSession('s1', 'hi', { clientId: 'c' })
      assert.equal(st.managed.get('s1')!.permissionMode, want)
      assert.equal(st.sessions.get('s1')!.permissionMode, want)
      assert.deepEqual(st.called('runPrompt'), [['s1', 'hi', 'c']])
      // Before anything else is done for it.
      const names = st.calls.map(c => c.name)
      assert.ok(names.indexOf('saveManaged') < names.indexOf('needSdk'), 'saved before needSdk')
      assert.ok(names.indexOf('saveManaged') < names.indexOf('runPrompt'), 'saved before the message runs')
      const upserted = st.called('upsertSession').filter(([, p]) => 'permissionMode' in (p as object))
      // The session is told only when it doesn't already say that mode.
      assert.deepEqual(upserted, mode === want ? [] : [['s1', { permissionMode: want }]])
    })
    test(`change 2: ${name} → ${want}: the resume route for the server’s own ended session`, async () => {
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode }); st.sdk.add('s1'); record('s1')
      const r = await door.send('POST', '/v1/sessions/s1/resume', {})
      assert.equal(r.status, 200)
      assert.equal(st.managed.get('s1')!.permissionMode, want)
      assert.equal(st.sessions.get('s1')!.permissionMode, want)
      assert.equal(st.sessions.get('s1')!.state, 'idle')
      assert.equal(st.called('runPrompt').length, 0)
      const names = st.calls.map(c => c.name)
      assert.ok(names.indexOf('saveManaged') < names.indexOf('undelete'), 'saved before anything else')
    })
  }
  test('change 2: when the record and the session already say the mode, nothing is saved', async () => {
    st.addSession({ id: 's1', state: 'ended', permissionMode: 'plan' }); st.sdk.add('s1'); record('s1', { permissionMode: 'plan' })
    await sx.promptSession('s1', 'hi')
    assert.equal(st.called('saveManaged').length, 0)
    assert.equal(st.called('upsertSession').some(([, p]) => 'permissionMode' in (p as object)), false)
    assert.equal(st.called('runPrompt').length, 1)
  })
  test('change 2: with no saved record, only the session takes the mode', async () => {
    st.addSession({ id: 's1', state: 'ended', permissionMode: 'bypassPermissions' }); st.sdk.add('s1')
    await sx.promptSession('s1', 'hi')
    assert.equal(st.called('saveManaged').length, 0)
    assert.equal(st.sessions.get('s1')!.permissionMode, 'default')
  })
})

describe('change 2: the server’s own session not ended', () => {
  test('change 2: a message to it in bypassPermissions leaves it in bypassPermissions', async () => {
    st.addSession({ id: 's1', state: 'idle', permissionMode: 'bypassPermissions' }); st.sdk.add('s1'); record('s1')
    await sx.promptSession('s1', 'hi')
    assert.equal(st.managed.get('s1')!.permissionMode, 'bypassPermissions')
    assert.equal(st.sessions.get('s1')!.permissionMode, 'bypassPermissions')
    assert.equal(st.called('saveManaged').length, 0)
    assert.deepEqual(st.called('runPrompt'), [['s1', 'hi', undefined]])
  })
})
