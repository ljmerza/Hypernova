// The session pop-up's Clear (docs/PROTOCOL.md, "After /clear"; docs/DECISIONS.md, "Rewind and Clear in
// the session pop-up"): a client sends `/clear` as the prompt route's own command, and the card follows the
// session the terminal goes on in, empty, while the old conversation goes to History. The real Claude Code
// in a throwaway home against the fake provider, in a shared terminal and as a `claude agents` job, with no
// hooks (`disableAllHooks`): nothing reaches a model, the owner's own Claude Code or his daemon. Skipped
// where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-clear-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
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

const T = '[Hypernova test]'
const { startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // Each reply names the message it answers, so a chat shows whose conversation it is.
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    const last = users[users.length - 1]
    const text = typeof last?.content === 'string' ? last.content : (last?.content ?? []).map((b: any) => b.text ?? '').join('\n')
    const asked = text.lastIndexOf(T)
    return { blocks: [{ text: `Answer to: ${asked >= 0 ? text.slice(asked).trim() : 'something else'}` }], outputTokens: 30 }
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { addDevice, settings } = await import('../src/store.ts')
const { createAgentsSession, createSharedSession, scanTerms, termOf, watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-clear-e2e-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)
// No hooks: nothing reaches the owner's own daemon or phone.
const QUIET = ['--settings', '{"disableAllHooks":true}']

const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
async function until(what: string, check: () => boolean | Promise<boolean>, ms = 60_000): Promise<void> {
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
const claude = (...args: string[]) => new Promise<string>((ok, no) => execFile(realClaude!, args, { cwd: proj, timeout: 30_000 }, (e, out, err) => (e ? no(new Error(`claude ${args.join(' ')}: ${err || e.message}`)) : ok(out))))

let closeServers: (() => Promise<void>) | null = null
const timers: NodeJS.Timeout[] = []
const skip = realClaude ? false : 'Claude Code isn’t installed here'
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.pollRegistry, 400), setInterval(hub.pollTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800), setInterval(pollClaudeAgents, 1000))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  // Only what this test started: Claude Code's background daemon of this throwaway home, then the holders and
  // their claudes, by the pids their own files name.
  if (realClaude) await claude('daemon', 'stop', '--any').catch(() => {})
  for (const dir of [join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  fake.server.closeAllConnections?.()
  await fake.close()
  // The transcripts go with the throwaway home.
  rmSync(scratch, { recursive: true, force: true })
})

const view = (id: string) => hub.listSessions().find((s: any) => s.id === id) as any
const events = async (id: string) => ((await call('GET', `/v1/sessions/${id}/events`)).json?.events ?? []) as any[]
const said = async (id: string) => (await events(id)).filter((e) => e.kind === 'user' || e.kind === 'assistant').map((e) => `${e.kind}: ${e.text}`)
const fileOf = (id: string) => hub.transcriptPathFor(hub.getSession(id)!.cwd, id)
const replied = (id: string, words: string) => existsSync(fileOf(id)) && readFileSync(fileOf(id), 'utf8').includes(`Answer to: ${T} ${words}`)
const atRest = (id: string) => view(id)?.state === 'idle'

/** Clear as the pop-up sends it: the prompt route, held if it must be, as the app's every send. */
async function clear(id: string): Promise<{ status: number; json: any }> {
  return call('POST', `/v1/sessions/${id}/prompt`, { text: '/clear', hold: true, clientId: 'clear-from-the-pop-up' })
}

/** What a cleared card must show, and where the old conversation is. */
async function followed(old: string, to: string, oldWords: string[], oldTitle: string): Promise<void> {
  assert.notEqual(to, old, 'the answer names the session it goes on in, so the app goes there')
  await until('the new card', () => view(to) != null)
  // Claude Code logs the /clear as the new session's first line: wait for it, so the title below has seen it.
  await until('the /clear in the new session', async () => (await events(to)).some((e) => e.kind === 'user' && e.text === '/clear'), 20_000)
  await sleep(1500)
  // The empty conversation: nothing of the old one; the /clear itself is its one line.
  const now = await said(to)
  console.log('after Clear, the card', JSON.stringify({ title: view(to).title, state: view(to).state, events: (await events(to)).map((e) => [e.kind, e.text ?? e.command?.name ?? '']) }))
  assert.deepEqual(now, ['user: /clear'], 'none of the old messages')
  // The card keeps the session's name until its first message names it: not "/clear", nor Claude Code's own
  // name for a session nothing has been said in.
  assert.equal(view(to).title, oldTitle)
  // The old one is in History, its conversation whole.
  await until('the old one in History', () => view(old)?.state === 'ended', 20_000)
  assert.deepEqual((await said(old)).filter((s) => s.startsWith('user:')), oldWords.map((w) => `user: ${T} ${w}`))
  console.log('the old card', JSON.stringify({ title: view(old).title, state: view(old).state }))
}

test('Clear in a shared terminal: the card goes on empty in the same terminal, and the old conversation is in History', { skip, timeout: 240_000 }, async () => {
  const id = createSharedSession({ cwd: proj, prompt: `${T} first words`, permissionMode: 'default', extraArgs: QUIET })
  await until('its first reply', () => replied(id, 'first words'))
  await until('its terminal', () => {
    scanTerms()
    return termOf(id) != null && atRest(id)
  })
  const term = termOf(id)!
  const oldTitle = view(id).title
  await sleep(600)

  const r = await clear(id)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const to = r.json.session.id as string
  assert.equal(termOf(to), term, 'the same terminal runs the cleared session')
  await followed(id, to, ['first words'], oldTitle)
  assert.equal(view(id).title, oldTitle, 'the old one keeps its title in History')
  assert.equal(view(id).term, null, 'and has no terminal now')
  const emptyTitle = view(to).title

  // It carries on here: a message goes into the cleared session, which takes its title from it.
  await until('the cleared session at rest', () => atRest(to))
  const next = await call('POST', `/v1/sessions/${id}/prompt`, { text: `${T} after the clear`, hold: true })
  assert.equal(next.status, 200, JSON.stringify(next.json))
  assert.equal(next.json.session.id, to, 'a send to the old id within the window goes on in the cleared one')
  await until('its reply', () => replied(to, 'after the clear'))
  await until('the reply on the card', async () => (await said(to)).includes(`assistant: Answer to: ${T} after the clear`), 15_000)
  assert.deepEqual((await said(to)).filter((s) => s.includes(T)), [`user: ${T} after the clear`, `assistant: Answer to: ${T} after the clear`])
  console.log('titles', JSON.stringify({ old: oldTitle, empty: emptyTitle, afterAMessage: view(to).title }))
  assert.equal(view(to).title, `${T} after the clear`, 'named by its first message, as any session')
})

test('Clear in a claude agents job: the card goes on empty in the same job, and the old conversation is in History', { skip, timeout: 240_000 }, async () => {
  settings.claudeAgents = true
  const id = await createAgentsSession({ cwd: proj, prompt: `${T} job words`, permissionMode: 'default', extraArgs: QUIET })
  await until('its first reply', () => replied(id, 'job words'))
  await until('the daemon to know the job', () => hub.agentJobOf(id) != null && atRest(id))
  const job = hub.agentJobOf(id)
  const oldTitle = view(id).title
  await sleep(800)

  const r = await clear(id)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  let to = r.json.session.id as string
  // A job is typed into through `claude attach`; its list names the session it runs next.
  if (to === id) await until('the job to run the cleared session', () => hub.listSessions().some((s: any) => s.id !== id && hub.agentJobOf(s.id) === job && (to = s.id)))
  assert.equal(hub.agentJobOf(to), job, 'the same job runs the cleared session')
  await followed(id, to, ['job words'], oldTitle)
  assert.equal(view(id).title, oldTitle, 'the old one keeps its title in History')
})
