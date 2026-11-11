// "Says waiting for me but I don't see anything" (owner, 2026-11-11): what the real Claude Code does
// around an approval in auto mode, and what the daemon makes of it, in a throwaway home against the
// fake provider. The fake plays the API's own safety check for auto mode (`safeguard_results`), so the
// classifier allowing a call is the real binary's path. Beside the daemon's own hooks, a command hook
// writes every hook Claude Code fires to a file, so each case says which hooks came. Skipped where
// Claude Code isn't installed (CI). docs/PROTOCOL.md, "Approvals", "Settled elsewhere".
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-stale-ask-')))
// A test run from inside a session has that session's own in its environment, its job's folder above all.
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
  CODEX_HOME: join(scratch, 'codex'),
  HOME: join(scratch, 'home'),
  ZDOTDIR: join(scratch, 'zdot'),
  TMPDIR: join(scratch, 'tmp'),
  DISABLE_AUTOUPDATER: '1',
  CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
  ...(realClaude ? { CLAUDE_BIN: realClaude } : {}),
})
const freePort = () =>
  new Promise<number>((resolve) => {
    const s = createServer()
    s.listen(0, '127.0.0.1', () => {
      const port = (s.address() as { port: number }).port
      s.close(() => resolve(port))
    })
  })
const API = await freePort()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(await freePort())
process.env.HYPERNOVA_LAN_PORT = '0'

const { CANNED, startFake } = await import('./fake-provider/server.ts')
type Reply = { blocks: Array<{ text: string } | { tool: string; input: Record<string, unknown> }>; outputTokens?: number; verdict?: 'not_flagged' | 'flagged'; verdictWaitMs?: number }
/** Each case's first reply, by the words of its prompt: a session's later requests (a slow one's, under load) never take another's. */
const plan = new Map<string, Reply>()
const textOf = (c: unknown): string => (typeof c === 'string' ? c : Array.isArray(c) ? c.map((b: { text?: string }) => b?.text ?? '').join(' ') : '')
// Every reply carries the safety check's verdict, as the API does in auto mode: one without counts against auto mode.
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    if (!body.tools?.length || body.stream !== true) return null
    const msgs: { role: string; content: unknown }[] = body.messages ?? []
    // The turn's first request: nothing of Claude's in it yet.
    const first = msgs.every((m) => m.role !== 'assistant') ? msgs.map((m) => textOf(m.content)).join(' ') : ''
    for (const [words, reply] of plan) {
      if (first.includes(`[Hypernova test] ${words}`)) {
        plan.delete(words)
        return reply
      }
    }
    return { blocks: [{ text: 'All done.' }], outputTokens: 10, verdict: 'not_flagged' }
  },
})
const fakeReply = (text: string) => fetch(`${fake.url}/_fake/reply`, { method: 'POST', headers: { 'x-fake-token': fake.token, 'content-type': 'application/json' }, body: JSON.stringify({ text }) })
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { addDevice, settings } = await import('../src/store.ts')
const { attachAgentsTerm, attachDrifted, createAgentsSession, createSharedSession, pressKeys, scanTerms, termOf, termScreen, watchMenus } = await import('../src/terms.ts')
const { menuOf } = await import('../src/term-link.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { startServers } = await import('../src/http.ts')
const hooks = await import('../src/hooks.ts')
const TOKEN = 'test-device-token-stale-ask-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
async function until(what: string, check: () => boolean | Promise<boolean>, ms = 45_000): Promise<void> {
  const t0 = Date.now()
  while (!(await check())) {
    if (Date.now() - t0 > ms) throw new Error(`waited ${ms} ms for ${what}`)
    await sleep(200)
  }
}
function call(method: string, path: string, body?: object): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port: API, method, path, headers: { host: `127.0.0.1:${API}`, authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, json: data ? JSON.parse(data) : null }))
    })
    req.on('error', reject)
    req.end(body ? JSON.stringify(body) : undefined)
  })
}

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
after(async () => {
  for (const t of timers) clearInterval(t)
  // Nothing waits on an answer any more: an ask's hook would hold the server open for its 10 minutes.
  for (const a of hub.pendingApprovals()) hub.resolveSession(a.sessionId)
  // A Bash row left running (a case that failed mid-command) is watched for its output for half an hour.
  for (const s of hub.listSessions()) for (const e of hub.getSession(s.id)?.parse?.byId.values() ?? []) if (e.kind === 'tool' && e.status === 'running') e.status = 'error'
  await closeServers?.()
  if (realClaude) await new Promise<void>((ok) => execFile(realClaude, ['daemon', 'stop', '--any'], { cwd: proj, timeout: 30_000 }, () => ok()))
  for (const dir of [join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  fake.server.closeAllConnections()
  await fake.close()
  // The transcripts go with the throwaway home; a Claude Code on its way out writes its .claude.json once
  // more, so a second sweep a moment later.
  rmSync(scratch, { recursive: true, force: true, maxRetries: 5, retryDelay: 300 })
  await sleep(3000)
  rmSync(scratch, { recursive: true, force: true, maxRetries: 5, retryDelay: 300 })
})

const hookFile = join(scratch, 'hooks.jsonl')
/** The hooks Claude Code fired for session [id], in order, as their event names. */
const firedFor = (id: string): string[] =>
  (existsSync(hookFile) ? readFileSync(hookFile, 'utf8').split('\n') : []).flatMap((l) => {
    try {
      const o = JSON.parse(l)
      return o.session_id === id ? [o.hook_event_name as string] : []
    } catch {
      return []
    }
  })
const logOf = (id: string) => readFileSync(join(process.env.HYPERNOVA_LOGS!, 'daemon.log'), 'utf8').split('\n').filter((l) => /approval (opened|closed)/.test(l) && l.includes(` in ${id.slice(0, 8)}`))
const waitingIn = (id: string) => hub.pendingApprovals().filter((a) => a.sessionId === id)
const stateOf = (id: string) => hub.getSession(id)?.state

/**
 * Claude Code's own permission dialog on the terminal [tid] shows; the keys answer it, as a person at
 * the terminal would: after a moment, so the daemon has had its looks at the screen (every 800 ms).
 */
async function answerInTerminal(tid: string, keys: string[]): Promise<void> {
  await until('Claude Code’s dialog on the terminal', async () => {
    const s = await termScreen(tid)
    return !!s && !!menuOf(s.text.split('\n'))?.permission
  })
  await sleep(2500)
  for (const k of keys) {
    pressKeys(tid, k)
    await sleep(250)
  }
}
const YES = ['\r']
const NO = ['\x1b[B', '\x1b[B', '\r']

test('real Claude Code in auto mode: an approval settled anywhere else leaves at once (a long command allowed in the terminal too), one that waits still shows, and a question in words needs you with none', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 400_000 }, async () => {
  hooks.installIntegration()
  // The daemon's hooks, a recorder beside them for every event, and an ask rule over auto mode, as the owner has.
  const s = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8').trim() || '{}')
  for (const e of ['PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'PermissionRequest', 'PermissionDenied', 'Stop', 'UserPromptSubmit', 'SessionStart', 'SessionEnd']) {
    s.hooks[e] ??= []
    s.hooks[e].push({ matcher: '*', hooks: [{ type: 'command', command: `cat >> ${hookFile}; echo >> ${hookFile}` }] })
  }
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...s, env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }, permissions: { ...s.permissions, ask: ['Bash(curl:*)'] } }))
  settings.claudeAgents = true
  closeServers = startServers()
  timers.push(setInterval(hub.pollRegistry, 500), setInterval(hub.pollTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800), setInterval(pollClaudeAgents, 1000))
  const bash = (command: string): Reply => ({ blocks: [{ tool: 'Bash', input: { command, description: 'Make a marker' } }], outputTokens: 20, verdict: 'not_flagged' })
  // Named, as the owner's job is: an unnamed job's `claude attach` titled itself "Claude Code" here, not the
  // job's name (its first prompt), so the daemon took it for a holder that drifted and read no dialog off it.
  const job = async (words: string) => {
    const id = await createAgentsSession({ cwd: proj, prompt: `[Hypernova test] ${words}`, permissionMode: 'auto', extraArgs: ['--name', `Hypernova test ${words}`] })
    await until('the daemon to know the job', () => hub.agentJobOf(id) != null)
    return id
  }
  const jobTerm = async (id: string) => (await attachAgentsTerm(id, proj, hub.agentJobOf(id)!))!

  // ── 1. The ask rule asks; Yes in Claude Code's own dialog (the job's `claude attach`) ──
  plan.set('yes in the terminal', bash('curl -s -m 1 http://127.0.0.1:9/ ; touch yes-marker'))
  const yes = await job('yes in the terminal')
  await until('the approval', () => waitingIn(yes).length === 1)
  assert.equal(stateOf(yes), 'needs_you')
  assert.equal(waitingIn(yes)[0]!.why?.kind, 'ask_rule')
  await answerInTerminal(await jobTerm(yes), YES)
  await until('the command run', () => existsSync(join(proj, 'yes-marker')))
  await until('the approval gone', () => waitingIn(yes).length === 0, 10_000)
  await until('the session past needs you', () => stateOf(yes) !== 'needs_you', 20_000)
  await until('its PostToolUse', () => firedFor(yes).includes('PostToolUse'))
  assert.deepEqual(firedFor(yes).filter((e) => /Tool|Permission/.test(e)), ['PreToolUse', 'PermissionRequest', 'PostToolUse'])
  // A quick command's PostToolUse usually comes first; the dialog's going, two looks on, may.
  assert.match(logOf(yes).at(-1)!, /: (tool_ran|dialog_closed), unknown/)

  // ── 1b. Yes on a long command: the ask is over when the dialog is, not when the command ends ──
  plan.set('a long command', bash('curl -s -m 1 http://127.0.0.1:9/ ; sleep 15 ; touch slow-marker'))
  const slow = await job('a long command')
  await until('the approval', () => waitingIn(slow).length === 1)
  const slowTerm = await jobTerm(slow)
  await answerInTerminal(slowTerm, YES)
  const said = async () => {
    const lines = existsSync(hub.transcriptPathFor(proj, slow)) ? readFileSync(hub.transcriptPathFor(proj, slow), 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)) : []
    const kinds = lines.map((o) => [o.type, o.subtype, o.data?.type, o.attachment?.type, o.toolUseID ?? o.parentToolUseID, Array.isArray(o.message?.content) ? o.message.content.map((b: { type: string }) => b.type).join('+') : null].filter(Boolean).join(':'))
    return `term ${termOf(slow)}, attached ${slowTerm}, drifted ${attachDrifted(slowTerm, slow)}; fired ${JSON.stringify(firedFor(slow))}; transcript ${JSON.stringify(kinds)}; screen ${JSON.stringify((await termScreen(slowTerm))?.text.split('\n').filter((l) => l.trim()).slice(-8))}`
  }
  await until('the approval gone while the command still runs', () => waitingIn(slow).length === 0 && stateOf(slow) !== 'needs_you', 6000).catch(async (e) => {
    throw new Error(`${(e as Error).message}: ${await said()}`)
  })
  assert.equal(existsSync(join(proj, 'slow-marker')), false, 'the command still runs')
  assert.equal(firedFor(slow).includes('PostToolUse'), false, 'Claude Code hasn’t said the tool ended')
  assert.match(logOf(slow).at(-1)!, /: dialog_closed, unknown/)
  await until('the command done', () => existsSync(join(proj, 'slow-marker')), 30_000)
  await until('its PostToolUse', () => firedFor(slow).includes('PostToolUse'))
  assert.deepEqual(waitingIn(slow), [], 'nothing came back')

  // ── 2. No in the dialog: the tool never runs and no PostToolUse comes; Claude Code closes the hook ──
  plan.set('no in the terminal', bash('curl -s -m 1 http://127.0.0.1:9/ ; touch no-marker'))
  const no = await job('no in the terminal')
  await until('the approval', () => waitingIn(no).length === 1)
  await answerInTerminal(await jobTerm(no), NO)
  await until('the approval gone', () => waitingIn(no).length === 0, 10_000)
  await until('the session past needs you', () => stateOf(no) !== 'needs_you', 20_000)
  assert.equal(existsSync(join(proj, 'no-marker')), false)
  assert.deepEqual(firedFor(no).filter((e) => /Tool|Permission/.test(e)), ['PreToolUse', 'PermissionRequest'])
  // Claude Code closing the hook comes at once; the dialog's going, two looks on, can't come first.
  assert.match(logOf(no).at(-1)!, /: hung_up, unknown/)

  // ── 3. Auto mode's check allows a call, three seconds on: Claude Code asks no one, so nothing opens ──
  plan.set('the check allows it', { ...bash('wget -q -T 1 http://127.0.0.1:9/ ; touch classifier-marker'), verdictWaitMs: 3000 })
  const allowed = await job('the check allows it')
  await until('the command run', () => existsSync(join(proj, 'classifier-marker')))
  await until('its turn over', () => firedFor(allowed).includes('Stop'))
  assert.deepEqual(firedFor(allowed).filter((e) => /Tool|Permission/.test(e)), ['PreToolUse', 'PostToolUse'])
  assert.deepEqual(logOf(allowed), [])
  assert.notEqual(stateOf(allowed), 'needs_you')

  // ── 4. A real ask (a shared terminal, nobody at it) still shows and waits for the phone ──
  plan.set('the phone answers', bash('curl -s -m 1 http://127.0.0.1:9/ ; touch phone-marker'))
  const waits = createSharedSession({ cwd: proj, prompt: '[Hypernova test] the phone answers', permissionMode: 'auto' })
  await until('the approval', () => waitingIn(waits).length === 1)
  await sleep(4000)
  assert.equal(waitingIn(waits).length, 1, 'still waiting, nothing settled it')
  assert.equal(stateOf(waits), 'needs_you')
  assert.equal(existsSync(join(proj, 'phone-marker')), false)
  const snap = (await call('GET', '/v1/snapshot')).json
  assert.deepEqual(snap.sessions.find((x: { id: string }) => x.id === waits).pendingApprovalIds, [waitingIn(waits)[0]!.id])
  assert.equal((await call('POST', `/v1/approvals/${waitingIn(waits)[0]!.id}`, { decision: 'allow' })).status, 200)
  await until('the command run', () => existsSync(join(proj, 'phone-marker')))
  assert.match(logOf(waits).at(-1)!, /: phone, allow/)
  await until('its turn over', () => stateOf(waits) === 'idle')

  // ── 5. The owner's 2026-11-11 screen: a job ends its turn with a question in words. `claude agents`
  //       marks it blocked (its own reading, played here by the fake), so it needs you, with no approval ──
  await fakeReply(JSON.stringify({ state: 'blocked', detail: 'asked whether to install', tempo: 'blocked', needs: 'install it now or hold it for later?', output: {} }))
  plan.set('a question in words', { blocks: [{ text: 'The change is ready. Do you want it installed now, or held for later?' }], outputTokens: 20, verdict: 'not_flagged' })
  const asks = await job('a question in words')
  await until('it to need you', () => stateOf(asks) === 'needs_you')
  assert.deepEqual(waitingIn(asks), [])
  assert.deepEqual(logOf(asks), [])
  assert.equal(firedFor(asks).includes('PermissionRequest'), false)
  await until('its question', () => !!hub.view(hub.getSession(asks)!).question)
  // What the panel and the Home card say under "Waiting for your reply" (owner, 2026-11-11: option 1).
  await until('Claude’s own question', () => hub.view(hub.getSession(asks)!).questionText === 'Do you want it installed now, or held for later?')
  await fakeReply(CANNED)
})
