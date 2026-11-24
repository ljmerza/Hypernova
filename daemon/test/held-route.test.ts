// Fork: held prompts through the prompt route (http.ts, held.ts) with `claude agents` jobs and a
// stand-in claude (see claude-agents.test.ts). `hold: true` while an approval is open, or while the
// terminal shows a dialog instead of the input box: 200 with `held` and the session's `held`; an
// app that doesn't ask keeps the 409. Answering the approval sends it, through `claude attach`.
// PUT and DELETE /v1/sessions/{id}/held/{heldId} edit it and take it back.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { spawn, type ChildProcess } from 'node:child_process'
import { chmodSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { join } from 'node:path'
import { addPhone, scratchDir, usePorts } from './helpers/e2e.ts'

const scratch = scratchDir('hn-held-route-', false)
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.FAKE_AGENTS_DIR = join(scratch, 'fake')
for (const d of [process.env.HOME, process.env.ZDOTDIR, process.env.FAKE_AGENTS_DIR]) mkdirSync(d, { recursive: true })
const registry = join(process.env.CLAUDE_CONFIG_DIR, 'sessions')
mkdirSync(registry, { recursive: true })
const fake = join(scratch, 'fake-claude')
writeFileSync(
  fake,
  `#!/bin/sh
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
)
chmodSync(fake, 0o755)
process.env.CLAUDE_BIN = fake

const { api: API } = await usePorts()

const hub = await import('../src/hub.ts')
const { settings, addDevice } = await import('../src/store.ts')
const { startServers, promptOrHold, heldReady } = await import('../src/http.ts')
const { heldOf } = await import('../src/held.ts')
const TOKEN = 'held-test-device-token-0123456789ab'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'Pixel' })

const procs: ChildProcess[] = []
let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 50; i++) {
    try {
      if ((await call('GET', '/v1/health')).status === 200) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await close?.()
  for (const p of procs) p.kill('SIGKILL')
  const terms = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  for (const dir of [terms, registry]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  rmSync(scratch, { recursive: true, force: true })
})

function call(method: string, path: string, body?: object): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const data = body ? JSON.stringify(body) : undefined
    const req = request({ host: '127.0.0.1', port: API, method, path, headers: { host: `127.0.0.1:${API}`, protocol: '2', authorization: `Bearer ${TOKEN}`, ...(data ? { 'content-type': 'application/json' } : {}) } }, (res) => {
      let s = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (s += c))
      res.on('end', () => {
        let json: any = null
        try {
          json = JSON.parse(s)
        } catch {}
        resolve({ status: res.statusCode ?? 0, json })
      })
    })
    req.on('error', reject)
    req.end(data)
  })
}

/** A `claude agents` job for session [id], registered as Claude Code registers a background one. */
const listed: { id: string; sessionId: string; cwd: string; state: string }[] = []
function job(id: string, jobId: string, status = 'idle'): void {
  const p = spawn('sleep', ['30'], { stdio: 'ignore' })
  procs.push(p)
  writeFileSync(join(registry, `${p.pid}.json`), JSON.stringify({ pid: p.pid, sessionId: id, cwd: scratch, kind: 'bg', jobId, status, updatedAt: Date.now() }))
  // A job `claude agents` lists (only those count, not its pre-started spares).
  if (!listed.some((j) => j.sessionId === id)) listed.push({ id: jobId, sessionId: id, cwd: scratch, state: 'working' })
  hub.applyAgentList([...listed])
  hub.pollRegistry()
}

const ask = (sessionId: string) =>
  hub.requestApproval({ chatRef: sessionId, category: 'call', function: 'Bash', gist: 'Bash: ls', toolArgs: { command: 'ls' }, cause: null, canRemember: false, inquiries: null, proposal: null }, null)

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
  const old = await call('POST', '/api/chats/held-ask-1/say', { text: 'and then?' })
  assert.equal(old.status, 409)
  assert.equal(old.json?.refusal?.cause, 'permit_open')
  const r = await call('POST', '/api/chats/held-ask-1/say', { text: 'and then?', clientId: 'phone-send-1', park: true })
  assert.equal(r.status, 200)
  assert.equal(r.json.wasParked, true)
  assert.equal(r.json.addedToUpcoming, true, 'an app that only reads queued shows it waiting')
  assert.ok(r.json.parkedRef)
  assert.deepEqual(r.json.chat.parked.map((h: any) => [h.ref, h.content, h.sendRef]), [[r.json.parkedRef, 'and then?', 'phone-send-1']])
  // The same send again (the phone never saw the answer): the same answer, held once.
  const again = await call('POST', '/api/chats/held-ask-1/say', { text: 'and then?', clientId: 'phone-send-1', park: true })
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
  const [a] = hub.pendingApprovals().filter((x) => x.chatRef === 'held-ask-1')
  assert.ok(a)
  hub.answerApproval(a.ref, { verdict: 'refuse' }, 'phone')
  // The stand-in's box never empties on Enter, so the send ends "returned": in the terminal's box,
  // named in a notice for the phone to take back. What counts is that it went, unasked.
  assert.ok(await until(() => heldOf('held-ask-1').length === 0), 'left the line')
  const n = hub.eventsFor('held-ask-1').find((e: any) => e.category === 'heads_up' && e.notDelivered)
  assert.equal((n as any)?.notDelivered?.cause, 'handed_back')
  assert.deepEqual((n as any)?.notDelivered?.drafts, [{ content: 'and then?', sendRef: 'phone-send-1' }])
  assert.equal(hub.listSessions().find((s) => s.ref === 'held-ask-1')?.parked, undefined)
})

test('a dialog in the terminal instead of the input box (no_input → waiting) is held too', async () => {
  settings.claudeAgents = true
  job('held-dialog-1', 'ask00000', 'idle')
  const r = await promptOrHold('held-dialog-1', 'when you can', 'phone-send-3')
  assert.ok(r.heldId, 'held, not 409 waiting')
  assert.equal(r.queued, true)
  assert.equal(heldOf('held-dialog-1').length, 1)
})
