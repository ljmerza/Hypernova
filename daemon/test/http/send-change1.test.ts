/** Change 1: running again with no message (POST /v1/sessions/<id>/resume). */
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { rmSync, mkdirSync } from 'node:fs'
import { openSending, type Sending } from '../../src/http/send.ts'
import { makeStand, type Stand } from './send-host.ts'
import { openDoor, type Door } from './send-http.ts'
import type { Call } from '../../src/http/kit.ts'

let st: Stand
let sx: Sending
let door: Door
/** Resume requests that have reached the routes (counted just before the route runs, which calls resume at once). */
let arrived = 0
beforeEach(async () => {
  st = makeStand()
  sx = openSending(st.host, { sleep: async () => {} })
  arrived = 0
  door = await openDoor(async (call: Call) => {
    if (call.path.endsWith('/resume')) arrived++
    return sx.routes(call)
  })
})
afterEach(async () => { await door.close(); st.cleanup() })

const GIVEN_BACK = ['default', 'manual', 'acceptEdits', 'auto', 'plan', 'dontAsk']
const TO_DEFAULT: [string, unknown][] = [['bypassPermissions', 'bypassPermissions'], ['no mode', undefined], ['null', null], ['empty', ''], ['an unknown word', 'yolo']]
const SENDING = ['typeInto', 'pressKeys', 'typeContinue', 'typeAsking', 'runPrompt', 'promptCodex']

function gate() {
  let open!: () => void
  const p = new Promise<void>(r => { open = r })
  return { p, open }
}
async function until(cond: () => boolean, what: string) {
  for (let i = 0; i < 1000; i++) {
    if (cond()) return
    await new Promise(r => setTimeout(r, 2))
  }
  throw new Error('timed out waiting for ' + what)
}
const opts = (name: string, i = 0) => st.called(name)[i]![0] as Record<string, unknown>
const resume = (id: string) => door.send('POST', `/v1/sessions/${id}/resume`, {})
const sentNothing = () => {
  for (const n of SENDING) assert.equal(st.called(n).length, 0, n + ' not called')
  for (const n of ['createSharedTerminal', 'createAgentsJob', 'createRun']) {
    for (const [o] of st.called(n)) assert.equal('prompt' in (o as object), false, n + ' got no prompt')
  }
}

describe('change 1: a mode is always given', () => {
  for (const mode of GIVEN_BACK) {
    test(`change 1: a resumed shared terminal gets ${mode}`, async () => {
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode })
      assert.equal((await resume('s1')).status, 200)
      assert.equal(opts('createSharedTerminal').permissionMode, mode)
    })
    test(`change 1: a resumed job gets ${mode}`, async () => {
      st.flags.agentsOn = true
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode }); st.transcript('s1')
      assert.equal((await resume('s1')).status, 200)
      assert.equal(st.called('createSharedTerminal').length, 0)
      assert.equal(opts('createAgentsJob').permissionMode, mode)
    })
  }
  for (const [name, mode] of TO_DEFAULT) {
    test(`change 1: a resumed shared terminal gets default for ${name}`, async () => {
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode as string | null | undefined })
      assert.equal((await resume('s1')).status, 200)
      assert.deepEqual(st.called('createSharedTerminal'), [[{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', permissionMode: 'default' }]])
    })
    test(`change 1: a resumed job gets default for ${name}`, async () => {
      st.flags.agentsOn = true
      st.addSession({ id: 's1', state: 'ended', permissionMode: mode as string | null | undefined }); st.transcript('s1')
      assert.equal((await resume('s1')).status, 200)
      assert.deepEqual(st.called('createAgentsJob'), [[{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', permissionMode: 'default' }]])
    })
  }
  test('change 1: restartShared and a message resuming an ended session pass default for Bypass and no mode (superseded by change 2)', async () => {
    st.addSession({ id: 'r', permissionMode: 'bypassPermissions' }); st.terms.set('r', 't-r')
    await sx.restartShared('r')
    assert.equal(opts('createSharedTerminal', 0).permissionMode, 'default', 'restartShared')
    st.addSession({ id: 'm', state: 'ended', permissionMode: 'bypassPermissions' })
    await sx.promptSession('m', 'hi')
    assert.equal(opts('createSharedTerminal', 1).permissionMode, 'default', 'message, resumed in place')
    st.flags.agentsOn = true
    st.addSession({ id: 'j', state: 'ended', permissionMode: 'bypassPermissions' }); st.transcript('j')
    await sx.promptSession('j', 'hi')
    assert.equal(opts('createAgentsJob', 0).permissionMode, 'default', 'message, resumed as a job')
    st.addSession({ id: 'n', state: 'ended' })
    await sx.promptSession('n', 'hi')
    assert.equal(opts('createSharedTerminal', 2).permissionMode, 'default', 'message, no mode at all')
  })
})

describe('change 1: a job only if it ran as one', () => {
  test('change 1: ranAsJob false → a shared terminal, no job', async () => {
    st.flags.agentsOn = true; st.flags.ranAsJob = false
    st.addSession({ id: 's1', state: 'ended', permissionMode: 'plan' }); st.transcript('s1')
    const r = await resume('s1')
    assert.deepEqual(r, { status: 200, body: { session: st.host.sessionView('s1'), forked: false } })
    assert.equal(st.called('createAgentsJob').length, 0)
    assert.deepEqual(st.called('createSharedTerminal'), [[{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', permissionMode: 'plan' }]])
  })
  test('change 1: ranAsJob true → a job, no terminal', async () => {
    st.flags.agentsOn = true; st.flags.ranAsJob = true
    st.addSession({ id: 's1', state: 'ended' }); st.transcript('s1')
    const r = await resume('s1')
    assert.deepEqual(r, { status: 200, body: { session: st.host.sessionView('s1'), forked: false } })
    assert.equal(st.called('createSharedTerminal').length, 0)
    assert.equal(st.called('createAgentsJob').length, 1)
  })
  test('change 1: ranAsJob is asked with the transcript path', async () => {
    st.flags.agentsOn = true
    const seen: string[] = []
    st.host.ranAsJob = async (p) => { seen.push(p); return false }
    const s = st.addSession({ id: 's1', state: 'ended' }); st.transcript('s1')
    await resume('s1')
    assert.deepEqual(seen, [s.transcriptPath])
  })
})

describe('change 1: one resume at a time for a session', () => {
  /** Makes `sharedTerminalsAvailable` wait on a gate; counts how many times it was asked. */
  function slowShared() {
    const g = gate()
    let asked = 0
    st.host.sharedTerminalsAvailable = async () => { asked++; await g.p; return st.flags.shared }
    return { open: g.open, asked: () => asked }
  }

  test('change 1: two at once for the same ended session start one shared terminal, same answer', async () => {
    st.addSession({ id: 's1', state: 'ended', permissionMode: 'auto' })
    const slow = slowShared()
    const a = resume('s1'), b = resume('s1')
    await until(() => arrived === 2, 'both calls')
    assert.equal(slow.asked(), 1, 'the second waits for the first, asking nothing')
    slow.open()
    const [ra, rb] = await Promise.all([a, b])
    assert.equal(ra.status, 200)
    assert.deepEqual(ra, rb)
    assert.equal(st.called('createSharedTerminal').length, 1)
    assert.equal(st.called('undelete').length, 1)
    // Afterwards, the session now running answers as "Not ended".
    st.sessions.get('s1')!.state = 'idle'
    assert.equal((await resume('s1')).status, 200)
    assert.equal(st.called('createSharedTerminal').length, 1)
  })

  test('change 1: two at once for the same ended session start one job, same answer', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 's1', state: 'ended' }); st.transcript('s1')
    const g = gate()
    let asked = 0
    st.host.ranAsJob = async () => { asked++; await new Promise(r => setTimeout(r, 5)); return true }
    const realJob = st.host.createAgentsJob
    st.host.createAgentsJob = async (o) => { await g.p; return realJob(o) }
    const a = resume('s1'), b = resume('s1')
    await until(() => arrived === 2 && asked === 1, 'both calls')
    await new Promise(r => setTimeout(r, 20))
    g.open()
    const [ra, rb] = await Promise.all([a, b])
    assert.equal(ra.status, 200)
    assert.deepEqual(ra, rb)
    assert.equal(asked, 1)
    assert.equal(st.called('createAgentsJob').length, 1)
    assert.equal(st.called('createSharedTerminal').length, 0)
  })

  test('change 1: two at once refused folder_gone both get it; a third goes through the table again', async () => {
    const s = st.addSession({ id: 's1', state: 'ended' })
    rmSync(s.cwd, { recursive: true })
    const [ra, rb] = await Promise.all([resume('s1'), resume('s1')])
    const want = { status: 409, body: { error: { code: 'folder_gone', message: `The folder it ran in is gone from the Mac: ${s.cwd}` } } }
    assert.deepEqual(ra, want)
    assert.deepEqual(rb, want)
    assert.equal(st.called('createSharedTerminal').length, 0)
    mkdirSync(s.cwd, { recursive: true })
    assert.equal((await resume('s1')).status, 200)
    assert.equal(st.called('createSharedTerminal').length, 1)
  })

  test('change 1: two at once refused by needSdk both get it; a third goes through the table again', async () => {
    st.flags.shared = false; st.flags.sdkMissing = true
    st.addSession({ id: 's1', state: 'ended' })
    const g = gate()
    const realNeed = st.host.needSdk
    st.host.needSdk = async () => { await g.p; return realNeed() }
    const a = resume('s1'), b = resume('s1')
    await until(() => arrived === 2, 'both calls')
    await new Promise(r => setTimeout(r, 20))
    g.open()
    const [ra, rb] = await Promise.all([a, b])
    assert.deepEqual(ra, { status: 409, body: { error: { code: 'sdk_missing', message: 'The SDK isn’t installed.' } } })
    assert.deepEqual(rb, ra)
    assert.equal(st.called('needSdk').length, 1, 'one needSdk for both')
    assert.equal(st.called('saveManaged').length, 0)
    st.flags.sdkMissing = false
    assert.deepEqual(await resume('s1'), { status: 200, body: { session: st.host.sessionView('s1'), forked: false } })
    assert.equal(st.called('needSdk').length, 2)
    assert.equal(st.called('saveManaged').length, 1)
  })

  test('change 1: two at once for two different sessions each start their own', async () => {
    st.addSession({ id: 'a', state: 'ended' })
    st.addSession({ id: 'b', state: 'ended' })
    const slow = slowShared()
    const pa = resume('a'), pb = resume('b')
    await until(() => slow.asked() === 2, 'both sessions asking at once')
    slow.open()
    const [ra, rb] = await Promise.all([pa, pb])
    assert.equal(ra.status, 200); assert.equal(rb.status, 200)
    assert.deepEqual(st.called('createSharedTerminal').map(([o]) => (o as any).resume).sort(), ['a', 'b'])
  })
})

describe('change 1: nothing is sent', () => {
  test('change 1: a shared terminal resume over HTTP sends nothing', async () => {
    st.addSession({ id: 's1', state: 'ended', permissionMode: 'plan' })
    assert.deepEqual(await resume('s1'), { status: 200, body: { session: st.host.sessionView('s1'), forked: false } })
    assert.equal(st.called('createSharedTerminal').length, 1)
    sentNothing()
  })
  test('change 1: a job resume over HTTP sends nothing', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 's1', state: 'ended' }); st.transcript('s1')
    assert.deepEqual(await resume('s1'), { status: 200, body: { session: st.host.sessionView('s1'), forked: false } })
    assert.equal(st.called('createAgentsJob').length, 1)
    sentNothing()
  })
  test('change 1: the SDK rows over HTTP send nothing', async () => {
    st.flags.shared = false
    st.addSession({ id: 's1', state: 'ended' })
    assert.deepEqual(await resume('s1'), { status: 200, body: { session: st.host.sessionView('s1'), forked: false } })
    assert.equal(st.called('needSdk').length, 1)
    st.addSession({ id: 's2', state: 'ended' }); st.sdk.add('s2')
    assert.deepEqual(await resume('s2'), { status: 200, body: { session: st.host.sessionView('s2'), forked: false } })
    sentNothing()
  })
  test('change 1: the Codex row over HTTP sends nothing', async () => {
    st.addSession({ id: 'c1', state: 'ended' }); st.codex.add('c1')
    assert.deepEqual(await resume('c1'), { status: 200, body: { session: st.host.sessionView('c1'), forked: false } })
    assert.deepEqual(st.called('resumeCodex'), [['c1']])
    sentNothing()
  })
})
