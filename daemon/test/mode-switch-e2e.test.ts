// Changing a session's permission mode, with the real Claude Code in a throwaway home against the fake provider: a shared
// terminal and a `claude agents` job. Nothing reaches a model or the owner's own Claude Code. Skipped where Claude Code isn't
// installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, clearAgentEnv, locateClaude, phoneCalls, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-sm-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'other/.claude']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, CODEX_HOME: join(scratch, 'codex'), ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })
const { api: API } = await usePorts()

const { launchStub: startFake } = await import('./fake-provider/server.ts')
type CannedTurn = { blocks: Array<{ text: string } | { tool: string; input: Record<string, unknown> }>; outputTokens?: number }
const plan: CannedTurn[] = []
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => (body.tools?.length && body.stream === true ? (plan.shift() ?? { blocks: [{ text: 'All done.' }], outputTokens: 10 }) : null),
})
const other = join(scratch, 'other')
const env = { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true }, [other]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))
writeFileSync(join(other, '.claude', 'settings.json'), JSON.stringify({ permissions: { defaultMode: 'plan' } }))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const hooks = await import('../src/hooks.ts')
const TOKEN = 'test-device-token-start-mode-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 45_000, every: 100, detail: () => JSON.stringify(hub.listChats().map((s) => [s.condition, s.askMode])) })
const call = phoneCalls(API, TOKEN)

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
after(async () => {
  for (const t of timers) clearInterval(t)
  // Nothing waits on an answer any more: the ask's hook would hold the server open for its 10 minutes.
  for (const s of hub.listChats()) hub.settleChatPermits(s.ref)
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
  rmSync(scratch, { recursive: true, force: true })
})

const viewOf = (id: string) => hub.view(hub.getChat(id)!)
async function start(cwd: string, prompt: string, permissionMode?: string): Promise<string> {
  const r = await call('POST', '/api/chats', { workspacePath: cwd, prompt, ...(permissionMode ? { askMode: permissionMode } : {}) })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  await until('its terminal', () => termOf(id) != null)
  return id
}


// Every change the sheet can ask for, on the two kinds of session a phone can be looking at. The owner, 2026-11-04: tapping any
// mode on a job did nothing and said nothing.
const { createAgentsSession } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')

async function goThrough(id: string, label: string): Promise<string[]> {
  const out: string[] = []
  // Until its box has drawn, it's refused as "showing something", and a client says so.
  await until('its box', async () => (await call('POST', `/api/chats/${id}/ask-mode`, { askMode: viewOf(id).askMode })).status === 200, 30_000)
  for (const to of ['plan', 'acceptEdits', 'default', 'plan', 'default', 'auto', 'default']) {
    const from = viewOf(id).askMode
    const t0 = Date.now()
    const r = await call('POST', `/api/chats/${id}/ask-mode`, { askMode: to })
    const said = `${label} ${from} -> ${to}: ${r.status} ${r.json?.refusal?.cause ?? r.json?.code ?? ''} in ${Date.now() - t0} ms, now ${viewOf(id).askMode}`
    console.log(said)
    out.push(said)
    await sleep(300)
  }
  return out
}

test('real Claude Code: every mode change on a shared terminal and on a job', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 300_000 }, async () => {
  hooks.setupIntegration()
  const withHooks = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8').trim() || '{}')
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...withHooks, env }))
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 500), setInterval(pollClaudeAgents, 1000))

  settings.claudeAgents = false
  const term = await start(proj, '[Hypernova test] a terminal')
  await until('the terminal at rest', () => viewOf(term).condition === 'resting', 60_000)
  const onTerm = await goThrough(term, 'terminal')

  settings.claudeAgents = true
  const job = await createAgentsSession({ cwd: proj, prompt: '[Hypernova test] a job' })
  await until('the daemon to read the list', () => hub.agentJobOf(job) != null, 60_000)
  await until('the job at rest', () => viewOf(job).condition === 'resting', 60_000)
  const onJob = await goThrough(job, 'job')

  for (const line of [...onTerm, ...onJob]) assert.match(line, /: 200 /, line)
})
