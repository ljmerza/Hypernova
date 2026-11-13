// New session in a folder whose .mcp.json names servers nobody approved yet: Claude Code draws "2 new MCP servers found in this
// project" before it takes the first prompt. The owner (2026-11-12): "when I start a new session if the terminal under the hood has a
// pop-up asking for enabling new mcps then it kind of gets stuck and I need to send a message in order to display the pop-up". With the
// real Claude Code in a throwaway home against the fake provider (nothing reaches a model), started as the phone starts one (POST
// /v1/sessions with a prompt), in a shared terminal and as a `claude agents` job: the dialog is on the session as a menu with no
// message sent, answering it through the menu route enables the servers, and the first prompt then reaches the model, once. Skipped
// where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const skip = realClaude ? false : 'Claude Code isn’t installed here'
const bin = realClaude ? realpathSync(realClaude) : ''
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-startdialog-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
const claudeDir = join(scratch, 'claude')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'logs', 'shared', 'job']) mkdirSync(join(scratch, d))
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
  HOME: join(scratch, 'home'),
  ZDOTDIR: join(scratch, 'zdot'),
  TMPDIR: join(scratch, 'tmp'),
  DISABLE_AUTOUPDATER: '1',
  CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
  ...(realClaude ? { CLAUDE_BIN: bin } : {}),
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

// Two folders, each with two stand-in servers that start and then sit there doing nothing.
const idle = { command: process.execPath, args: ['-e', 'setInterval(()=>{},1e9)'] }
const sharedDir = join(scratch, 'shared')
const jobDir = join(scratch, 'job')
for (const d of [sharedDir, jobDir]) writeFileSync(join(d, '.mcp.json'), JSON.stringify({ mcpServers: { alpha: idle, bravo: idle } }))

/** Every request's messages, as text, for counting what reached the model. */
const heard: string[] = []
const { startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake'), onMessages: (_sid, body) => heard.push(JSON.stringify(body.messages ?? [])) })
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
const trusted = { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true }
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [sharedDir]: trusted, [jobDir]: trusted } }))

const hub = await import('../src/hub.ts')
const hooks = await import('../src/hooks.ts')
const { addDevice, settings } = await import('../src/store.ts')
const { scanTerms, watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-start-dialog-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
async function until(what: string, check: () => boolean | Promise<boolean>, ms = 45_000): Promise<void> {
  const t0 = Date.now()
  while (!(await check())) {
    if (Date.now() - t0 > ms) throw new Error(`waited ${ms} ms for ${what}`)
    await sleep(150)
  }
}
const call = async (method: string, path: string, body?: object) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })
  return { status: r.status, json: (await r.json().catch(() => null)) as any }
}
/** The session as a phone has it: the snapshot's row. */
const onPhone = async (id: string) => ((await call('GET', '/v1/snapshot')).json?.sessions ?? []).find((s: { id: string }) => s.id === id) ?? null
const times = (words: string) => heard.filter((m) => m.includes(words)).length
const logText = () => readdirSync(join(scratch, 'logs')).map((f) => readFileSync(join(scratch, 'logs', f), 'utf8')).join('')

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
before(() => {
  if (skip) return
  // The hooks in this throwaway home only: they reach this test's daemon, never the owner's.
  hooks.installIntegration()
  closeServers = startServers()
  timers.push(setInterval(hub.pollRegistry, 500), setInterval(hub.pollTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 400), setInterval(pollClaudeAgents, 1000))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  // This home's background daemon, then only what this test started: its holders and claude processes.
  if (realClaude) await new Promise<void>((ok) => execFile(bin, ['daemon', 'stop', '--any'], { cwd: jobDir, timeout: 30_000 }, () => ok()))
  for (const dir of [join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

/** New session in [cwd] as the phone starts one; the dialog shows with no message sent; Enable selected; the first prompt goes. */
async function startsOnTheDialog(cwd: string, words: string): Promise<void> {
  const t0 = Date.now()
  const r = await call('POST', '/v1/sessions', { projectPath: cwd, prompt: words })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.ok(Date.now() - t0 < 12_000, `New session answered after ${Date.now() - t0} ms`)
  const id = r.json.session.id as string
  await until('the dialog on the session, with nothing sent', async () => (await onPhone(id))?.menu?.submit != null, 30_000)
  const menu = (await onPhone(id)).menu
  assert.equal(menu.title, '2 new MCP servers found in this project')
  assert.deepEqual(menu.options.map((o: { label: string }) => o.label), ['alpha', 'bravo', 'Enable selected'])
  assert.equal(times(words), 0, 'the first prompt waits behind the dialog')
  assert.match(logText(), /menu before the first prompt/)

  const a = await call('POST', `/v1/sessions/${id}/menu`, { menuId: menu.id, choice: menu.submit })
  assert.equal(a.status, 200, JSON.stringify(a.json))
  const local = join(cwd, '.claude', 'settings.local.json')
  await until('Claude Code to save the choice', () => existsSync(local) && readFileSync(local, 'utf8').includes('enabledMcpjsonServers'))
  assert.deepEqual(JSON.parse(readFileSync(local, 'utf8')).enabledMcpjsonServers, ['alpha', 'bravo'])
  await until('the first prompt to reach the model', () => times(words) > 0, 90_000)
  await until('the dialog off the session', async () => (await onPhone(id))?.menu == null)
  // Once, and as a prompt: never typed into the dialog, never lost.
  const transcript = hub.transcriptPathFor(hub.getSession(id)!.cwd, id)
  const prompts = () =>
    existsSync(transcript)
      ? readFileSync(transcript, 'utf8').split('\n').filter((l) => l.includes(words)).map((l) => JSON.parse(l)).filter((o) => o.type === 'user' && !o.isMeta).length
      : 0
  await until('the first prompt in the transcript', () => prompts() > 0)
  await sleep(2000)
  assert.equal(prompts(), 1, 'the first prompt, once')
  assert.equal(times(words) > 0, true)
}

test('a shared terminal: the MCP servers dialog shows before the first prompt, and the prompt goes once it is answered', { skip, timeout: 240_000 }, async () => {
  settings.claudeAgents = false
  await startsOnTheDialog(sharedDir, '[Hypernova test] shared first words')
})

test('a `claude agents` job: the MCP servers dialog shows before the first prompt, and the prompt goes once it is answered', { skip, timeout: 240_000 }, async () => {
  settings.claudeAgents = true
  try {
    await startsOnTheDialog(jobDir, '[Hypernova test] job first words')
  } finally {
    settings.claudeAgents = false
  }
})
