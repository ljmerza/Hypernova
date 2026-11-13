// A question Claude asks in a session the daemon runs through the Agent SDK, answered from the phone, with the real Claude Code in a
// throwaway home against the fake provider. Claude Code 2.1.321 and later check a host's answer to AskUserQuestion before taking it
// (a field it doesn't know, a shown field changed, or `afkTimeoutMs` set is refused), so this proves the phone's answer still reaches
// Claude as an answer and not a refusal (docs/DECISIONS.md, "Claude Code 2.1.323"). Nothing reaches a model. Skipped where Claude Code
// isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const skip = realClaude ? false : 'Claude Code isn’t installed here'
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-sdkq-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'logs']) mkdirSync(join(scratch, d), { recursive: true })
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
  HOME: join(scratch, 'home'),
  ZDOTDIR: join(scratch, 'zdot'),
  TMPDIR: join(scratch, 'tmp'),
  DISABLE_AUTOUPDATER: '1',
  CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
  ...(realClaude ? { CLAUDE_BIN: realpathSync(realClaude) } : {}),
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
const QUESTIONS = [
  { question: 'Which colour should the button be?', header: 'Colour', multiSelect: false, options: [{ label: 'Red', description: 'A red button' }, { label: 'Blue', description: 'A blue button' }] },
  { question: 'Which pages get it?', header: 'Pages', multiSelect: true, options: [{ label: 'Home', description: 'The home page' }, { label: 'Settings', description: 'The settings page' }] },
]
/** What Claude Code sent back for the question, as the next request carries it: its tool_result. */
const results: { content: string; isError: boolean }[] = []
const textOf = (c: unknown): string => (typeof c === 'string' ? c : Array.isArray(c) ? c.map((b: any) => b?.text ?? '').join('\n') : '')
const { CANNED, startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    // The last of the person's side (Claude Code may put a system message after it).
    const last = (body.messages ?? []).filter((m: any) => m.role === 'user').at(-1)
    const blocks = Array.isArray(last?.content) ? last.content : []
    const answer = blocks.find((b: any) => b?.type === 'tool_result')
    if (answer) {
      results.push({ content: textOf(answer.content), isError: answer.is_error === true })
      return { blocks: [{ text: `Noted. ${CANNED}` }], outputTokens: 10 }
    }
    if (textOf(last?.content).includes(`${T} ask me`)) {
      return { blocks: [{ tool: 'AskUserQuestion', input: { questions: QUESTIONS } }], outputTokens: 20 }
    }
    return null
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { addDevice } = await import('../src/store.ts')
const { startServers } = await import('../src/http.ts')
const { createSession, sendPrompt } = await import('../src/runner.ts')
const TOKEN = 'test-device-token-sdk-question-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
async function until(what: string, check: () => boolean, ms = 60_000): Promise<void> {
  const t0 = Date.now()
  while (!check()) {
    if (Date.now() - t0 > ms) throw new Error(`waited ${ms} ms for ${what}`)
    await sleep(150)
  }
}
const call = async (method: string, path: string, body?: unknown) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  const text = await r.text()
  return { status: r.status, json: text ? (JSON.parse(text) as any) : null }
}
const transcript = (id: string) => {
  const p = hub.transcriptPathFor(hub.getSession(id)!.cwd, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}

let closeServers: (() => Promise<void>) | null = null
const timers: NodeJS.Timeout[] = []
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.pollRegistry, 500), setInterval(hub.pollTranscripts, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  // Only what this test started: the claudes the SDK ran, by the pids their own session files name.
  const dir = join(claudeDir, 'sessions')
  for (const f of existsSync(dir) ? readdirSync(dir) : []) {
    if (!f.endsWith('.json')) continue
    try {
      process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
    } catch {}
  }
  fake.server.closeAllConnections?.()
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

test('an SDK session’s question, answered from the phone, reaches Claude as the answer', { skip, timeout: 180_000 }, async () => {
  const made = createSession({ cwd: proj, title: `${T} sdk question` } as never)
  const id = typeof made === 'string' ? made : (made as { id: string }).id
  sendPrompt(id, `${T} ask me`)
  await until('the question on the phone', () => hub.pendingApprovals().some((a: any) => a.sessionId === id && a.kind === 'question'))
  const ask = hub.pendingApprovals().find((a: any) => a.sessionId === id && a.kind === 'question') as any
  assert.deepEqual(ask.questions.map((q: any) => q.question), QUESTIONS.map((q) => q.question))

  // As the phone sends it: each answer by its question's words, a multiple choice joined with commas.
  const r = await call('POST', `/v1/approvals/${ask.id}`, { decision: 'allow', answers: { [QUESTIONS[0].question]: 'Blue', [QUESTIONS[1].question]: 'Home, Settings' } })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('Claude Code’s answer to the question', () => results.length > 0)
  const got = results[0]
  assert.equal(got.isError, false, `Claude Code refused the phone’s answer: ${got.content}`)
  assert.match(got.content, /Which colour should the button be\?"="Blue"/)
  assert.match(got.content, /Which pages get it\?"="Home, Settings"/)
  await until('the reply after it', () => transcript(id).includes(`Noted. ${CANNED}`))
})
