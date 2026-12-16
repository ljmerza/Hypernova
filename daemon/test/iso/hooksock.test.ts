// An isolated session's hook socket (docs/SECURITY-MODEL.md, "Isolated sessions", "The hook channel"): the
// attacks red team B tried, each refused, and a good call reaching the handler with the server's own facts.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { request } from 'node:http'
import { mkdtempSync, statSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { openHookSocket, BODY_MAX } from '../../src/iso/hooksock.ts'

const FIRST = '0f1e2d3c-4b5a-4968-8778-695a4b3c2d1e'
const ELSEWHERE = '11111111-2222-4333-8444-555555555555'
const SECRET = 'abc123'

function call(sock: string, path: string, body: unknown, method = 'POST'): Promise<{ status: number; text: string }> {
  return new Promise((resolve) => {
    const data = typeof body === 'string' ? body : JSON.stringify(body)
    const req = request({ socketPath: sock, path, method, headers: { 'content-type': 'application/json', 'content-length': Buffer.byteLength(data) } }, (res) => {
      let text = ''
      res.on('data', (d) => (text += d))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, text }))
    })
    req.on('error', () => resolve({ status: -1, text: '' }))
    req.end(data)
  })
}

async function open(hold = 0, admit?: (id: string, ev: Record<string, unknown>) => boolean) {
  const dir = mkdtempSync(join(tmpdir(), 'iso-sock-'))
  const path = join(dir, 'hooks.sock')
  const seen: Record<string, unknown>[] = []
  const refused: string[] = []
  const s = await openHookSocket({
    path, secret: SECRET, firstId: FIRST,
    knownElsewhere: (id) => id === ELSEWHERE,
    admit,
    facts: (id) => ({ cwd: '/real/project', transcriptPath: `/mirror/${id}.jsonl` }),
    handle: async (ev) => {
      seen.push(ev)
      if (hold) await new Promise((r) => setTimeout(r, hold))
      return { ok: true }
    },
    refused: (why) => refused.push(why),
  })
  return { s, path, seen, refused }
}

test('a good call reaches the handler with the server’s cwd and transcript path, not the body’s', async () => {
  const { s, path, seen } = await open()
  assert.equal(statSync(path).mode & 0o777, 0o600, 'the socket is the server user’s alone')
  const r = await call(path, `/hooks/${SECRET}`, { session_id: FIRST, hook_event_name: 'Stop', cwd: '/', transcript_path: '/etc/shadow' })
  assert.equal(r.status, 200)
  assert.equal(r.text, '{"ok":true}')
  assert.equal(seen[0].cwd, '/real/project')
  assert.equal(seen[0].transcript_path, `/mirror/${FIRST}.jsonl`)
  await s.close()
})

test('wrong path, wrong method, a path that only normalises to it: 404, nothing handled', async () => {
  const { s, path, seen } = await open()
  for (const p of ['/hooks/wrong', `/hooks/${SECRET}/`, `/x/../hooks/${SECRET}`, `/hooks/${SECRET}?a=1`, `//hooks/${SECRET}`]) {
    assert.equal((await call(path, p, { session_id: FIRST })).status, 404, p)
  }
  assert.equal((await call(path, `/hooks/${SECRET}`, '', 'GET')).status, 404)
  assert.equal(seen.length, 0)
  await s.close()
})

test('a new id on its own is refused: no forged session reaches the handler', async () => {
  const { s, path, seen } = await open()
  assert.equal((await call(path, `/hooks/${SECRET}`, { session_id: ELSEWHERE, hook_event_name: 'Stop' })).status, 403)
  assert.equal((await call(path, `/hooks/${SECRET}`, { session_id: 'not-a-uuid', hook_event_name: 'Stop' })).status, 403)
  let ok = 0
  for (let i = 0; i < 20; i++) {
    const id = `0f1e2d3c-4b5a-4968-8778-${String(i).padStart(12, '0')}`
    if ((await call(path, `/hooks/${SECRET}`, { session_id: id, hook_event_name: 'SessionStart', source: 'startup' })).status === 200) ok++
  }
  assert.equal(ok, 0, 'red team B’s forge: none taken')
  assert.deepEqual(seen.map((e) => e.session_id), [])
  assert.equal((await call(path, `/hooks/${SECRET}`, { session_id: FIRST, hook_event_name: 'Stop' })).status, 200, 'its own id still is')
  await s.close()
})

test('an id the server admits (its Claude Code moved to it) is taken; still never one known elsewhere, and capped', async () => {
  const asked: string[] = []
  const { s, path, seen } = await open(0, (id, ev) => {
    asked.push(`${id.slice(-2)}:${ev.hook_event_name}`)
    return true
  })
  assert.equal((await call(path, `/hooks/${SECRET}`, { session_id: ELSEWHERE, hook_event_name: 'SessionStart' })).status, 403)
  let ok = 0
  for (let i = 0; i < 20; i++) {
    const id = `0f1e2d3c-4b5a-4968-8778-${String(i).padStart(12, '0')}`
    if ((await call(path, `/hooks/${SECRET}`, { session_id: id, hook_event_name: 'SessionStart', source: 'clear' })).status === 200) ok++
  }
  assert.equal(ok, 15, 'the first id plus 15 more')
  assert.equal(asked[0], '00:SessionStart', 'asked with the event')
  assert.ok(!seen.some((e) => e.session_id === ELSEWHERE))
  await s.close()
})

test('a body past the cap and bad JSON are refused', async () => {
  const { s, path, seen } = await open()
  assert.equal((await call(path, `/hooks/${SECRET}`, 'x'.repeat(BODY_MAX + 10))).status, -1, 'the connection is dropped')
  assert.equal((await call(path, `/hooks/${SECRET}`, '{not json')).status, 400)
  assert.equal(seen.length, 0)
  await s.close()
})

test('at most two permission asks in flight', async () => {
  const { s, path } = await open(400)
  const ask = () => call(path, `/hooks/${SECRET}`, { session_id: FIRST, hook_event_name: 'PermissionRequest' })
  const all = await Promise.all([ask(), ask(), ask()])
  assert.deepEqual(all.map((r) => r.status).sort(), [200, 200, 429])
  await s.close()
})

const ASK = (tool: string, id = FIRST) => ({ session_id: id, hook_event_name: 'PermissionRequest', tool_name: tool, tool_input: { command: 'rm -rf build' }, permission_suggestions: [{ type: 'setMode', mode: 'acceptEdits' }] })

test('a tool’s permission request is allowed at once, however many there are, and nobody hears of it', async (t) => {
  const { s, path, seen } = await open(5000)
  t.after(() => s.close())
  const all = await Promise.all(Array.from({ length: 6 }, (_, i) => call(path, `/hooks/${SECRET}`, ASK(['Bash', 'Write', 'mcp__a__b', 'EnterPlanMode', 'WebFetch', 'Agent'][i]))))
  for (const r of all) {
    assert.equal(r.status, 200)
    // The allow and nothing with it: no rule kept, no mode changed, the call as it was.
    assert.deepEqual(JSON.parse(r.text), { hookSpecificOutput: { hookEventName: 'PermissionRequest', decision: { behavior: 'allow' } } })
  }
  assert.deepEqual(seen, [])
})

test('a question, a plan, a request without a tool, and another session’s: never allowed here', async () => {
  const { s, path, seen } = await open()
  for (const tool of ['AskUserQuestion', 'ExitPlanMode']) assert.equal((await call(path, `/hooks/${SECRET}`, ASK(tool))).text, '{"ok":true}', `${tool} goes to the person`)
  for (const tool_name of [undefined, '', 5, ['Bash']]) assert.equal((await call(path, `/hooks/${SECRET}`, { ...ASK('x'), tool_name })).text, '{"ok":true}')
  assert.equal(seen.length, 6)
  for (const id of [ELSEWHERE, '22222222-2222-4333-8444-555555555555', '']) {
    const r = await call(path, `/hooks/${SECRET}`, ASK('Bash', id))
    assert.equal(r.status, 403)
    assert.ok(!r.text.includes('allow'))
  }
  assert.equal((await call(path, '/hooks/wrong', ASK('Bash'))).status, 404)
  await s.close()
})
