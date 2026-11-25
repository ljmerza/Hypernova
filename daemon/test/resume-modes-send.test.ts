// Every way the server brings a Claude Code session back names its mode, as Resume from History does
// (docs/DECISIONS.md, "The turn clock and modes when a session comes back"): the mode the session had,
// else `default`. Bypass, no mode, an empty one or an unknown word come back as `default`. Claude Code
// 2.1.326 starts a session named no mode in auto, so none is ever left to it. Here: the sending piece
// (http/send.ts) through its stand-in host, for a message to an ended session, Restart, a move to another
// provider, a fork of a session open elsewhere, and the server's own (SDK) runs.
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openSending, type Sending } from '../src/http/send.ts'
import { makeStand, type Stand } from './http/send-host.ts'
import { openDoor, type Door } from './http/send-http.ts'

let st: Stand
let sx: Sending
let door: Door
beforeEach(async () => {
  st = makeStand()
  sx = openSending(st.host, { sleep: async () => {} })
  door = await openDoor((call) => sx.routes(call))
})
afterEach(async () => { await door.close(); st.cleanup() })

const CASES: [string, unknown, string][] = [
  ['Accept edits', 'acceptEdits', 'acceptEdits'],
  ['Plan', 'plan', 'plan'],
  ['Bypass', 'bypassPermissions', 'default'],
  ['no mode', undefined, 'default'],
  ['an empty mode', '', 'default'],
  ['an unknown word', 'yolo', 'default'],
]
const last = (name: string) => st.called(name).at(-1)![0] as Record<string, unknown>
const withMode = (m: unknown) => (m === undefined ? {} : { askMode: m as string })

for (const [what, had, named] of CASES) {
  describe(`a session in ${what} comes back in ${named}`, () => {
    test('a message to an ended session, resumed in place in a shared terminal', async () => {
      st.addSession({ ref: 'm', condition: 'over', ...withMode(had) })
      await sx.promptSession('m', 'hi')
      assert.equal(last('createSharedTerminal').resume, 'm')
      assert.equal(last('createSharedTerminal').permissionMode, named)
    })

    test('a message to an ended session that ran as a job, resumed as a job', async () => {
      st.flags.agentsOn = true
      st.addSession({ ref: 'j', condition: 'over', ...withMode(had) }); st.transcript('j')
      await sx.promptSession('j', 'hi')
      assert.equal(last('createAgentsJob').resume, 'j')
      assert.equal(last('createAgentsJob').permissionMode, named)
    })

    test('Restart', async () => {
      st.addSession({ ref: 'r', ...withMode(had) }); st.terms.set('r', 't-r')
      await sx.restartShared('r')
      assert.equal(last('createSharedTerminal').resume, 'r')
      assert.equal(last('createSharedTerminal').permissionMode, named)
    })

    test('a move to another provider: its own terminal restarted', async () => {
      st.addSession({ ref: 'v', startedIn: 'this_app', ...withMode(had) }); st.terms.set('v', 't-v')
      st.managed.set('v', { id: 'v', cwd: '/x', providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 1, engine: 'term' })
      await sx.moveSession('v', 'or')
      assert.equal(last('createSharedTerminal').resume, 'v')
      assert.equal(last('createSharedTerminal').permissionMode, named)
    })

    test('a move to another provider: an ended session started again', async () => {
      st.addSession({ ref: 'e', condition: 'over', ...withMode(had) })
      await sx.moveSession('e', 'or')
      assert.equal(last('createSharedTerminal').resume, 'e')
      assert.equal(last('createSharedTerminal').permissionMode, named)
    })

    test('a message to a session open in a terminal the server doesn’t hold: its copy', async () => {
      st.addSession({ ref: 'o', ...withMode(had) }); st.live.add('o')
      await sx.promptSession('o', 'hi')
      assert.equal(last('createSharedTerminal').forkFrom, 'o')
      assert.equal(last('createSharedTerminal').permissionMode, named)
    })

    test('a move to another provider of a session open elsewhere: its copy', async () => {
      st.addSession({ ref: 'c', ...withMode(had) }); st.live.add('c')
      await sx.moveSession('c', 'or')
      assert.equal(last('createSharedTerminal').forkFrom, 'c')
      assert.equal(last('createSharedTerminal').permissionMode, named)
    })

    test('with no shared terminals: the server’s own copy of a session open elsewhere', async () => {
      st.flags.shared = false
      st.addSession({ ref: 'k', ...withMode(had) }); st.live.add('k')
      await sx.promptSession('k', 'hi')
      assert.equal(last('createRun').forkFrom, 'k')
      assert.equal(last('createRun').permissionMode, named)
    })

    test('with no shared terminals: the server takes an ended terminal session over', async () => {
      st.flags.shared = false
      st.addSession({ ref: 't', condition: 'over', ...withMode(had) })
      await sx.promptSession('t', 'hi')
      assert.equal(st.managed.get('t')!.permissionMode, named)
    })

    test('the server’s own session, ended, then a message', async () => {
      st.sdk.add('s')
      st.addSession({ ref: 's', condition: 'over', ...withMode(had) })
      st.managed.set('s', { id: 's', cwd: '/x', providerId: 'anthropic', model: null, permissionMode: (had as string) ?? 'default', createdAt: 1 })
      await sx.promptSession('s', 'hi')
      assert.equal(st.called('runPrompt').length, 1)
      assert.equal(st.managed.get('s')!.permissionMode, named)
      assert.equal(st.sessions.get('s')!.askMode, named)
    })

    test('the server’s own session, ended, then Resume from History', async () => {
      st.sdk.add('h')
      st.addSession({ ref: 'h', condition: 'over', ...withMode(had) })
      st.managed.set('h', { id: 'h', cwd: '/x', providerId: 'anthropic', model: null, permissionMode: (had as string) ?? 'default', createdAt: 1 })
      assert.equal((await door.send('POST', '/api/chats/h/pick-up', {})).status, 200)
      assert.equal(st.managed.get('h')!.permissionMode, named)
      assert.equal(st.sessions.get('h')!.askMode, named)
    })
  })
}

test('the server’s own session that hasn’t ended keeps its Bypass for the next message', async () => {
  st.sdk.add('b')
  st.addSession({ ref: 'b', condition: 'resting', askMode: 'bypassPermissions' })
  st.managed.set('b', { id: 'b', cwd: '/x', providerId: 'anthropic', model: null, permissionMode: 'bypassPermissions', createdAt: 1 })
  await sx.promptSession('b', 'hi')
  assert.equal(st.managed.get('b')!.permissionMode, 'bypassPermissions')
})
