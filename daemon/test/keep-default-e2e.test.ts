// A model switch from the phone keeps the default model (docs/DECISIONS.md, "A switch from Hypernova keeps the default
// model"), with the real Claude Code in a throwaway home against the fake provider: a shared terminal and a `claude
// agents` job. Claude Code's `/model` saves the pick as the user settings' `model`; the daemon puts the owner's back, the
// session stays on its pick, a new session starts on the owner's, and a change made in Settings in between is his.
// Nothing reaches a model or the owner's own Claude Code. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-kd-')))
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

/** The model of each main-loop request (the one with tools), by the marker in its last user message. */
const asked: { model: string; text: string }[] = []
const userText = (body: any): string => {
  const msgs = Array.isArray(body.messages) ? body.messages : []
  const m = msgs.findLast((x: any) => x.role === 'user')
  if (!m) return ''
  return typeof m.content === 'string' ? m.content : (m.content ?? []).filter((x: any) => x.type === 'text').map((x: any) => x.text).join(' ')
}
const { startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  onMessages: (_sid: string, body: any) => {
    if (body.tools?.length && typeof body.model === 'string') asked.push({ model: body.model, text: userText(body) })
  },
})
const env = { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))
const SETTINGS = join(claudeDir, 'settings.json')
/** The owner's default, as he'd have it: `sonnet`. */
writeFileSync(SETTINGS, JSON.stringify({ env, model: 'sonnet' }, null, 2) + '\n')
const saved = (): unknown => JSON.parse(readFileSync(SETTINGS, 'utf8')).model
const hashNow = () => createHash('sha256').update(readFileSync(SETTINGS)).digest('hex')

const hub = await import('../src/hub.ts')
const { addDevice, settings } = await import('../src/store.ts')
const terms = await import('../src/terms.ts')
const { startServers } = await import('../src/http.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { defaultKeeper } = await import('../src/keep-default.ts')
const { useClaudeProbe, noteClaudeModels } = await import('../src/models.ts')
useClaudeProbe(async () =>
  noteClaudeModels([
    { value: 'default', displayName: 'Default (recommended)', resolvedModel: 'claude-opus-5-5' },
    { value: 'opus', displayName: 'Opus', resolvedModel: 'claude-opus-5-5' },
    { value: 'sonnet', displayName: 'Sonnet', resolvedModel: 'claude-sonnet-5-5' },
    { value: 'haiku', displayName: 'Haiku', resolvedModel: 'claude-haiku-5-5' },
  ]),
)
const TOKEN = 'test-device-token-keep-default-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)
const QUIET = ['--settings', '{"disableAllHooks":true}']

const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
async function until(what: string, check: () => boolean | Promise<boolean>, ms = 45_000): Promise<void> {
  const t0 = Date.now()
  while (!(await check())) {
    if (Date.now() - t0 > ms) throw new Error(`waited ${ms} ms for ${what}; settings say ${String(saved())}`)
    await sleep(100)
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
  await fake.close()
  // The test sessions' transcripts go with the throwaway home.
  rmSync(scratch, { recursive: true, force: true })
})

const idle = (id: string) => hub.view(hub.getSession(id)!).state === 'idle' && !!hub.view(hub.getSession(id)!).lastText
/** The model the main request carrying [marker] named. */
async function modelOf(marker: string): Promise<string> {
  await until(`a request for ${marker}`, () => asked.some((a) => a.text.includes(marker)), 60_000)
  return asked.find((a) => a.text.includes(marker))!.model
}
async function say(id: string, marker: string): Promise<string> {
  const r = await call('POST', `/v1/sessions/${id}/prompt`, { text: `[Hypernova test] ${marker}` })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const model = await modelOf(marker)
  await until(`${marker}: idle`, () => idle(id), 60_000)
  return model
}
/** The phone's switch: Switch on Claude Code's question, if it asks. */
async function phoneSwitch(id: string, model: string): Promise<void> {
  let r = await call('POST', `/v1/sessions/${id}/model`, { model })
  if (r.status === 409 && r.json?.error?.code === 'confirm_switch') r = await call('POST', `/v1/sessions/${id}/model`, { model, confirmSwitch: true })
  assert.equal(r.status, 200, JSON.stringify(r.json))
}
const logText = () => {
  const f = join(process.env.HYPERNOVA_LOGS!, 'daemon.log')
  return existsSync(f) ? readFileSync(f, 'utf8') : ''
}

test('a phone switch leaves the default model where the owner set it: the session runs its pick, a new one the default, on a terminal and a job; a Settings change between is his', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 400_000 }, async () => {
  closeServers ??= startServers()
  timers.push(setInterval(hub.pollRegistry, 500), setInterval(hub.pollTranscripts, 300), setInterval(terms.scanTerms, 500), setInterval(terms.watchMenus, 500), setInterval(pollClaudeAgents, 1000))

  // A shared terminal, started with no model: on the owner's default.
  settings.claudeAgents = false
  const term = terms.createSharedSession({ cwd: proj, prompt: '[Hypernova test] kd-term-start', extraArgs: QUIET })
  await until('its terminal', () => terms.termOf(term) != null)
  assert.equal(await modelOf('kd-term-start'), 'claude-sonnet-5-5')
  await until('the reply', () => idle(term), 60_000)
  await until('its box', async () => ((await terms.termScreen(terms.termOf(term)!))?.text ?? '').split('\n').some((l) => l.trim() === '❯'), 30_000)

  await phoneSwitch(term, 'opus')
  await until('Claude Code to say it saved', async () => /Set model to Opus 5\.5 and saved as your default/.test((await terms.termScreen(terms.termOf(term)!))?.text ?? ''), 5000)
  await defaultKeeper.idle()
  assert.equal(saved(), 'sonnet', 'the default is the owner’s again')
  assert.deepEqual(JSON.parse(readFileSync(SETTINGS, 'utf8')).env, env, 'the rest of the file as it was')
  assert.match(logText(), /model default kept after switch/)

  // Settings changed in between, to the very model the switch picks: his change stands.
  defaultKeeper.testHooks.afterNote = async () => {
    const r = await call('PUT', '/v1/agents/settings', { agent: 'claude', key: 'model', value: 'haiku', expected: hashNow() })
    assert.equal(r.status, 200, JSON.stringify(r.json))
  }
  try {
    await phoneSwitch(term, 'haiku')
  } finally {
    delete defaultKeeper.testHooks.afterNote
  }
  await defaultKeeper.idle()
  assert.equal(saved(), 'haiku', 'the owner’s Settings change stands')
  assert.match(logText(), /model default left as changed/)
  // The owner puts his default back.
  const back = await call('PUT', '/v1/agents/settings', { agent: 'claude', key: 'model', value: 'sonnet', expected: hashNow() })
  assert.equal(back.status, 200, JSON.stringify(back.json))

  // The session stays on its pick, now and a while later.
  assert.equal(await say(term, 'kd-term-after'), 'claude-haiku-5-5')
  await sleep(5000)
  assert.equal(await say(term, 'kd-term-later'), 'claude-haiku-5-5')
  assert.equal(saved(), 'sonnet')

  // A new session starts on the default.
  const fresh = terms.createSharedSession({ cwd: proj, prompt: '[Hypernova test] kd-fresh-start', extraArgs: QUIET })
  await until('the new terminal', () => terms.termOf(fresh) != null)
  assert.equal(await modelOf('kd-fresh-start'), 'claude-sonnet-5-5')

  // A `claude agents` job, switched through `claude attach`.
  settings.claudeAgents = true
  const job = await terms.createAgentsSession({ cwd: proj, prompt: '[Hypernova test] kd-job-start', extraArgs: QUIET })
  await until('the daemon to read the list', () => hub.agentJobOf(job) != null, 60_000)
  assert.equal(await modelOf('kd-job-start'), 'claude-sonnet-5-5')
  await until('the job’s reply', () => idle(job), 60_000)
  await phoneSwitch(job, 'opus')
  await until('Claude Code to say it saved', async () => /Set model to Opus 5\.5 and saved as your default/.test((await terms.termScreen(terms.termOf(job)!))?.text ?? ''), 5000)
  await defaultKeeper.idle()
  assert.equal(saved(), 'sonnet', 'the default is the owner’s again after a job’s switch')
  assert.equal(await say(job, 'kd-job-after'), 'claude-opus-5-5')
  assert.equal(saved(), 'sonnet')
})
