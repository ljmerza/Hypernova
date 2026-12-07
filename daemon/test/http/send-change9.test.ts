/** Change 9: a new session in a folder Claude Code hasn't trusted (`trustWorkspace` and `confirmRun` on `POST /api/chats`). */
import { test, describe, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { openSending, type Sending } from '../../src/http/send.ts'
import { Refusal } from '../../src/http/kit.ts'
import { makeStand, noSleep, type Stand } from './send-host.ts'
import { openDoor, type Door } from './send-http.ts'

let st: Stand
let sx: Sending
let door: Door
let app: string
beforeEach(async () => {
  st = makeStand(); sx = openSending(st.host, noSleep); door = await openDoor(sx.routes)
  app = join(st.projects, 'app')
  mkdirSync(app)
})
afterEach(async () => { await door.close(); st.cleanup() })

const STARTS = ['createAgentsJob', 'createSharedTerminal', 'createRun', 'createCodexSession'] as const
const started = () => st.calls.filter((c) => (STARTS as readonly string[]).includes(c.name))
const index = (name: string) => st.calls.findIndex((c) => c.name === name)

const CODEX_WORDS = 'Only Claude Code asks whether to trust a folder.'
const CONFIRM_WORDS = 'Trusting a folder lets its own settings, hooks and MCP servers run under your Claude Code. Confirm it first.'
const ELSEWHERE_WORDS = 'Only the session’s own folder can be trusted when it starts.'

/** Sends the same new session without and then with the keys; returns the start call's options each time. */
async function both(name: string, extra: Record<string, unknown>, base: Record<string, unknown> = {}) {
  const body = { prompt: 'build it', workspacePath: app, askMode: 'plan', llm: 'opus', depth: 'high', ...base }
  const plain = await door.send('POST', '/api/chats', body)
  assert.equal(plain.status, 200)
  const before = st.called(name)
  assert.equal(before.length, 1)
  assert.equal(st.called('trustWorkspace').length, 0)
  st.calls.length = 0
  const r = await door.send('POST', '/api/chats', { ...body, ...extra })
  assert.equal(r.status, 200, JSON.stringify(r.body))
  const after = st.called(name)
  assert.equal(after.length, 1)
  return { plain: before[0]![0], trusted: after[0]![0] }
}

describe('change 9: trusting the folder with a confirm', () => {
  test('change 9: with trustWorkspace and confirmRun: true, trustWorkspace is called once with the full path before createAgentsJob (setting on), with the same options', async () => {
    st.flags.agentsOn = true
    const { plain, trusted } = await both('createAgentsJob', { trustWorkspace: app, confirmRun: true })
    assert.deepEqual(st.called('trustWorkspace'), [[app]])
    assert.ok(index('trustWorkspace') < index('createAgentsJob'))
    assert.deepEqual(trusted, plain)
    assert.equal(st.called('createSharedTerminal').length, 0)
  })

  test('change 9: with trustWorkspace and confirmRun: true, trustWorkspace is called once with the full path before createSharedTerminal (setting off), with the same options', async () => {
    st.flags.agentsOn = false
    const { plain, trusted } = await both('createSharedTerminal', { trustWorkspace: app, confirmRun: true })
    assert.deepEqual(st.called('trustWorkspace'), [[app]])
    assert.ok(index('trustWorkspace') < index('createSharedTerminal'))
    assert.deepEqual(trusted, plain)
    assert.equal(st.called('createAgentsJob').length, 0)
  })

  test('change 9: without shared terminals, trustWorkspace is called before createRun, with the same options', async () => {
    st.flags.shared = false
    const { plain, trusted } = await both('createRun', { trustWorkspace: app, confirmRun: true })
    assert.deepEqual(st.called('trustWorkspace'), [[app]])
    assert.ok(index('trustWorkspace') < index('createRun'))
    assert.deepEqual(trusted, plain)
  })

  test('change 9: a spelling the folder check resolves to the same full path is the same folder; the host gets the full path', async () => {
    st.flags.agentsOn = true
    for (const spelling of ['app', 'app/', join(st.projects, 'app', '..', 'app'), app + '/']) {
      st.calls.length = 0
      const r = await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: 'app', trustWorkspace: spelling, confirmRun: true })
      assert.equal(r.status, 200, spelling + ' ' + JSON.stringify(r.body))
      assert.deepEqual(st.called('trustWorkspace'), [[app]], spelling)
      assert.equal(started().length, 1)
    }
  })

  test('change 9: the folder guard (folderOpens) still refuses first; nothing is trusted', async () => {
    const guarded = join(st.projects, 'guarded')
    mkdirSync(guarded)
    const r = await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: guarded, trustWorkspace: guarded, confirmRun: true })
    assert.equal(r.status, 409)
    assert.equal(r.body.refusal.cause, 'folder_guarded')
    assert.equal(st.called('trustWorkspace').length, 0)
    assert.equal(started().length, 0)
  })
})

describe('change 9: security rule 12, a folder is trusted only with a confirm, and only the session’s own', () => {
  async function refusedHttp(body: Record<string, unknown>, status: number, cause: string, sentence: string) {
    st.calls.length = 0
    const r = await door.send('POST', '/api/chats', body)
    assert.equal(r.status, status, JSON.stringify(body) + ' → ' + JSON.stringify(r.body))
    assert.deepEqual(r.body, { refusal: { cause, sentence } })
    assert.equal(st.called('trustWorkspace').length, 0, 'trustWorkspace was called')
    assert.deepEqual(started(), [], 'something was created')
  }

  test('change 9: rule 12: no confirmRun, confirmRun false or "true": 403 confirm_run, nothing trusted or created', async () => {
    for (const agentsOn of [true, false]) {
      st.flags.agentsOn = agentsOn
      const base = { prompt: 'x', workspacePath: app, trustWorkspace: app }
      await refusedHttp(base, 403, 'confirm_run', CONFIRM_WORDS)
      await refusedHttp({ ...base, confirmRun: false }, 403, 'confirm_run', CONFIRM_WORDS)
      await refusedHttp({ ...base, confirmRun: 'true' }, 403, 'confirm_run', CONFIRM_WORDS)
      await refusedHttp({ ...base, confirmRun: 1 }, 403, 'confirm_run', CONFIRM_WORDS)
      await refusedHttp({ ...base, confirmRun: null }, 403, 'confirm_run', CONFIRM_WORDS)
    }
  })

  test('change 9: rule 12: another folder than the session’s: 400 trust_elsewhere, nothing trusted or created', async () => {
    st.flags.agentsOn = true
    const sibling = join(st.projects, 'other'); mkdirSync(sibling)
    const inside = join(app, 'sub'); mkdirSync(inside)
    const file = join(st.projects, 'a-file'); writeFileSync(file, 'x')
    const base = { prompt: 'x', workspacePath: app, confirmRun: true }
    for (const t of [st.projects, sibling, inside, 'other', join(app, '..', 'other'), join(st.projects, 'missing'), file, '', 42, true, {}, [app]]) {
      await refusedHttp({ ...base, trustWorkspace: t }, 400, 'trust_elsewhere', ELSEWHERE_WORDS)
    }
  })

  test('change 9: rule 12: a Codex session: 409 engine_cannot, nothing trusted or created (even without a confirm)', async () => {
    const base = { prompt: 'x', workspacePath: app, trustWorkspace: app }
    await refusedHttp({ ...base, engine: 'codex', confirmRun: true }, 409, 'engine_cannot', CODEX_WORDS)
    await refusedHttp({ ...base, engine: 'codex' }, 409, 'engine_cannot', CODEX_WORDS)
    await refusedHttp({ ...base, engine: 'codex', confirmRun: true, trustWorkspace: st.projects }, 409, 'engine_cannot', CODEX_WORDS)
    // Codex because Claude Code isn't here (step 1's own decision).
    st.flags.claudeHere = false
    await refusedHttp({ ...base, confirmRun: true }, 409, 'engine_cannot', CODEX_WORDS)
  })

  test('change 9: rule 12: the confirm is checked before the folder', async () => {
    await refusedHttp({ prompt: 'x', workspacePath: app, trustWorkspace: st.projects }, 403, 'confirm_run', CONFIRM_WORDS)
  })

  test('change 9: rule 12: a refusal thrown by trustWorkspace (409 trust_refused) comes back as it was, nothing created', async () => {
    for (const agentsOn of [true, false]) {
      st.flags.agentsOn = agentsOn
      st.calls.length = 0
      st.trust.refusal = new Refusal(409, 'trust_refused', 'Claude Code wouldn’t trust that folder.')
      const r = await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: app, trustWorkspace: app, confirmRun: true })
      assert.equal(r.status, 409)
      assert.deepEqual(r.body, { refusal: { cause: 'trust_refused', sentence: 'Claude Code wouldn’t trust that folder.' } })
      assert.deepEqual(st.called('trustWorkspace'), [[app]])
      assert.deepEqual(started(), [])
      assert.equal(st.called('noteInbound').length, 0)
    }
  })

  test('change 9: rule 12: a plain error from trustWorkspace goes up too, nothing created', async () => {
    st.trust.refusal = new Error('boom') as unknown as Refusal
    const r = await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: app, trustWorkspace: app, confirmRun: true })
    assert.equal(r.status, 500)
    assert.deepEqual(started(), [])
  })

  test('change 9: rule 12: deferredOps.start never trusts a folder', async () => {
    await sx.deferredOps.start({ agent: 'claude', folder: app, permissionMode: 'default', prompt: 'x', title: null })
    assert.equal(st.called('trustWorkspace').length, 0)
    assert.equal(started().length, 1)
  })
})

describe('change 9: no trustWorkspace, nothing trusted', () => {
  for (const [label, extra] of [['absent', { confirmRun: true }], ['null', { trustWorkspace: null, confirmRun: true }], ['null without confirm', { trustWorkspace: null }]] as const) {
    test(`change 9: trustWorkspace ${label}: nothing is trusted, and the session starts as before`, async () => {
      for (const [agentsOn, name] of [[true, 'createAgentsJob'], [false, 'createSharedTerminal']] as const) {
        st.flags.agentsOn = agentsOn
        st.calls.length = 0
        const { plain, trusted } = await both(name, extra)
        assert.equal(st.called('trustWorkspace').length, 0)
        assert.deepEqual(trusted, plain)
      }
      // Codex too: no trustWorkspace, no engine_cannot.
      st.calls.length = 0
      const r = await door.send('POST', '/api/chats', { engine: 'codex', prompt: 'x', workspacePath: app, ...extra })
      assert.equal(r.status, 200)
      assert.equal(st.called('createCodexSession').length, 1)
      assert.equal(st.called('trustWorkspace').length, 0)
    })
  }
})
