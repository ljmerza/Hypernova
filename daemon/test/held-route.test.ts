// Fork: held prompts through the prompt route (http.ts, held.ts) with `claude agents` jobs and a
// stand-in claude (see claude-agents.test.ts). `hold: true` while an approval is open, or while the
// terminal shows a dialog instead of the input box: 200 with `held` and the session's `held`; an
// app that doesn't ask keeps the 409. Answering the approval sends it, through `claude attach`.
// PUT and DELETE /v1/sessions/{id}/held/{heldId} edit it and take it back.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { spawn, type ChildProcess } from 'node:child_process'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { endRecorded, pairedDaemon, standInClaude, throwaway } from './helpers/kit.ts'

const place = await throwaway('hn-held-route-', { real: false, ports: true, made: ['home', 'zdot', 'fake', 'claude/sessions'] })
const scratch = place.dir
process.env.FAKE_AGENTS_DIR = place.at('fake')
const registry = place.at('claude', 'sessions')
standInClaude(place, {
  name: 'fake-claude',
  script: `#!/bin/sh
case "$1" in
  --version) echo "9.9.9 (Claude Code)" ;;
  attach)
    if [ "$2" = "ask00000" ]; then printf '\\n Do you want to proceed?\\n ❯ 1. Yes\\n   2. No\\n'; exec sleep 30; fi
    printf '\\n────────────────────\\n❯ \\n────────────────────\\n'
    exec sleep 30
    ;;
  *) exec sleep 30 ;;
esac
`,
})

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { promptOrHold, heldReady } = await import('../src/http.ts')
const { heldOf } = await import('../src/held.ts')
const TOKEN = 'held-test-device-token-0123456789ab'
const { call } = await pairedDaemon({ token: TOKEN, phone: { name: 'Phone', model: 'Pixel' } })

const procs: ChildProcess[] = []
after(() => {
  for (const p of procs) p.kill('SIGKILL')
  endRecorded([join(process.env.HYPERNOVA_SUPPORT!, 'terms'), registry])
})

/** A `claude agents` job for session [id], registered as Claude Code registers a background one. */
const listed: { id: string; sessionId: string; cwd: string; state: string }[] = []
function job(id: string, jobId: string, status = 'idle'): void {
  const p = spawn('sleep', ['30'], { stdio: 'ignore' })
  procs.push(p)
  writeFileSync(join(registry, `${p.pid}.json`), JSON.stringify({ pid: p.pid, sessionId: id, cwd: scratch, kind: 'bg', jobId, status, updatedAt: Date.now() }))
  // A job `claude agents` lists (only those count, not its pre-started spares).
  if (!listed.some((j) => j.sessionId === id)) listed.push({ id: jobId, sessionId: id, cwd: scratch, state: 'working' })
  hub.applyAgentList([...listed])
  hub.scanRegistry()
}

const ask = (sessionId: string) =>
  hub.requestPermit({ chatRef: sessionId, category: 'call', function: 'Bash', gist: 'Bash: ls', toolArgs: { command: 'ls' }, cause: null, canRemember: false, inquiries: null, proposal: null }, null)

async function until(f: () => boolean, ms = 20_000): Promise<boolean> {
  const t0 = Date.now()
  while (!f()) {
    if (Date.now() - t0 > ms) return false
    await new Promise((r) => setTimeout(r, 100))
  }
  return true
}

test('an approval open: hold: true is held (200, held, heldId, queued); without it, 409 needs_answer as before', async () => {
  settings.claudeAgents = true
  job('held-ask-1', 'hhhh0001')
  void ask('held-ask-1')
  assert.equal(heldReady('held-ask-1'), 'wait')
  const old = await call('POST', '/api/chats/held-ask-1/say', { content: 'and then?' })
  assert.equal(old.status, 409)
  assert.equal(old.json?.refusal?.cause, 'permit_open')
  const r = await call('POST', '/api/chats/held-ask-1/say', { content: 'and then?', sendRef: 'phone-send-1', park: true })
  assert.equal(r.status, 200)
  assert.equal(r.json.wasParked, true)
  assert.equal(r.json.addedToUpcoming, true, 'an app that only reads queued shows it waiting')
  assert.ok(r.json.parkedRef)
  assert.deepEqual(r.json.chat.parked.map((h: any) => [h.ref, h.content, h.sendRef]), [[r.json.parkedRef, 'and then?', 'phone-send-1']])
  // The same send again (the phone never saw the answer): the same answer, held once.
  const again = await call('POST', '/api/chats/held-ask-1/say', { content: 'and then?', sendRef: 'phone-send-1', park: true })
  assert.equal(again.json.parkedRef, r.json.parkedRef)
  assert.equal(heldOf('held-ask-1').length, 1)
})

test('behind a held prompt, the next is held too, so they go in order', async () => {
  const r = await promptOrHold('held-ask-1', 'second', 'phone-send-2')
  assert.ok(r.heldId)
  assert.deepEqual(heldOf('held-ask-1').map((e) => e.prompt), ['and then?', 'second'])
})

test('a command Claude Code runs at once (/btw, /status) is never held: the route’s 409, nothing in line', async () => {
  for (const cmd of ['/btw is it slow?', '/status']) {
    await assert.rejects(promptOrHold('held-ask-1', cmd, `phone-${cmd.length}`), (e: any) => e.code === 'permit_open')
  }
  assert.deepEqual(heldOf('held-ask-1').map((e) => e.prompt), ['and then?', 'second'])
  // A regular command still waits its turn.
  const r = await promptOrHold('held-ask-1', '/compact', 'phone-send-c')
  assert.ok(r.heldId)
  assert.equal(heldOf('held-ask-1').length, 3)
  await call('DELETE', `/api/chats/held-ask-1/parked/${r.heldId}`)
})

test('PUT edits a held prompt, DELETE takes it back; one that left is 404 no_held', async () => {
  const second = heldOf('held-ask-1')[1]!
  const ed = await call('PUT', `/api/chats/held-ask-1/parked/${second.id}`, { content: 'second, edited' })
  assert.equal(ed.status, 200)
  assert.equal(ed.json.chat.parked[1].content, 'second, edited')
  assert.equal((await call('PUT', `/api/chats/held-ask-1/parked/${second.id}`, { content: ' ' })).status, 400)
  assert.equal((await call('DELETE', `/api/chats/held-ask-1/parked/${second.id}`)).status, 200)
  assert.equal(heldOf('held-ask-1').length, 1)
  const gone = await call('DELETE', `/api/chats/held-ask-1/parked/${second.id}`)
  assert.equal(gone.status, 404)
  assert.equal((await call('DELETE', `/api/chats/nope/parked/${second.id}`)).status, 404)
})

test('answered: the held prompt goes in through claude attach by itself', async () => {
  const [a] = hub.pendingPermits().filter((x) => x.chatRef === 'held-ask-1')
  assert.ok(a)
  hub.settlePermit(a.ref, { verdict: 'refuse' }, 'phone')
  // The stand-in's box never empties on Enter, so the send ends "returned": in the terminal's box,
  // named in a notice for the phone to take back. What counts is that it went, unasked.
  assert.ok(await until(() => heldOf('held-ask-1').length === 0), 'left the line')
  const n = hub.postsFor('held-ask-1').find((e: any) => e.kind === 'notice' && e.unsent)
  assert.equal((n as any)?.unsent?.reason, 'returned')
  assert.deepEqual((n as any)?.unsent?.prompts, [{ text: 'and then?', clientId: 'phone-send-1' }])
  assert.equal(hub.listChats().find((s) => s.ref === 'held-ask-1')?.parked, undefined)
})

test('a dialog in the terminal instead of the input box (no_input → waiting) is held too', async () => {
  settings.claudeAgents = true
  job('held-dialog-1', 'ask00000', 'idle')
  const r = await promptOrHold('held-dialog-1', 'when you can', 'phone-send-3')
  assert.ok(r.heldId, 'held, not 409 waiting')
  assert.equal(r.queued, true)
  assert.equal(heldOf('held-dialog-1').length, 1)
})
