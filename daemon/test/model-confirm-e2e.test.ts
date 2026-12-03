// Changing a session's model or effort while Claude Code asks "Switch model?" or "Change effort level?" first, with the
// real Claude Code in a throwaway home against the fake provider: a shared terminal and a `claude agents` job. Nothing
// reaches a model or the owner's own Claude Code. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, clearAgentEnv, locateClaude, phoneCalls, scratchDir, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-mc-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, CODEX_HOME: join(scratch, 'codex'), ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })
const { api: API } = await usePorts()

const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake') })
const env = { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env }))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const terms = await import('../src/terms.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { switchDialogOf } = await import('../src/model-confirm.ts')
const { swapClaudeProbe: useClaudeProbe, noteClaudeLlms: noteClaudeModels } = await import('../src/models.ts')
// The route's list, as Claude Code's initialize gives it (no probe of its own here).
useClaudeProbe(async () =>
  noteClaudeModels([
    { value: 'default', displayName: 'Default (recommended)', resolvedModel: 'claude-sonnet-4-5' },
    { value: 'opus', displayName: 'Opus', resolvedModel: 'claude-opus-5-5' },
    { value: 'sonnet', displayName: 'Sonnet', resolvedModel: 'claude-sonnet-4-5' },
  ]),
)
const TOKEN = 'test-device-token-model-confirm-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })
// No hooks reach the owner's Claude Code or this daemon: the registry and the screen say the rest.
const QUIET = ['--settings', '{"disableAllHooks":true}']

const until = waiter({ ms: 45_000, every: 100, detail: () => JSON.stringify(hub.listChats().map((s) => [s.condition, s.llm])) })
const call = phoneCalls(API, TOKEN)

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

const screen = async (tid: string) => (await terms.ttyScreen(tid))?.text ?? ''

/**
 * The owner's case on session [id], once it has had a reply: a pick Claude Code asks about is refused with its words and
 * the terminal isn't left waiting; Switch answers Yes and only then is the model shown; a second pick right after, with
 * nothing said since, isn't asked about (Claude Code remembers the yes until there's output again).
 */
async function goThrough(id: string, label: string): Promise<void> {
  const before = hub.getChat(id)!.llm
  const t0 = Date.now()
  const asked = await call('POST', `/api/chats/${id}/llm`, { llm: 'opus' })
  console.log(`${label}: /model opus: ${asked.status} ${asked.json?.refusal?.cause ?? ''} in ${Date.now() - t0} ms`)
  assert.equal(asked.status, 409, `${label}: ${JSON.stringify(asked.json)}`)
  assert.equal(asked.json.refusal.cause, 'confirm_switch')
  assert.equal(asked.json.refusal.heading, 'Switch model?')
  assert.deepEqual(asked.json.refusal.caution, ['Your next response will be slower and use more tokens', 'This conversation is cached for the current model. Switching to Opus 5.5 means the full history gets re-read.'])
  const tid = terms.ttyOf(id)!
  const after = await screen(tid)
  assert.equal(switchDialogOf(after.split('\n')), null, `${label}: the dialog closed`)
  assert.match(after, /Kept model as/, `${label}: Claude Code kept its model`)
  assert.equal(hub.getChat(id)!.llm, before, `${label}: nothing recorded`)

  const t1 = Date.now()
  const yes = await call('POST', `/api/chats/${id}/llm`, { llm: 'opus', okToSwitch: true })
  console.log(`${label}: /model opus, confirmed: ${yes.status} in ${Date.now() - t1} ms`)
  assert.equal(yes.status, 200, `${label}: ${JSON.stringify(yes.json)}`)
  assert.equal(yes.json.chat.llm, 'claude-opus-5-5')
  assert.equal(switchDialogOf((await screen(terms.ttyOf(id)!)).split('\n')), null)
  // Through `claude attach` its line can come a frame after the dialog has gone (seen once on a job, 2.1.322).
  await until(`${label}: Claude Code to say it switched`, async () => /Set model to Opus 5\.5/.test(await screen(terms.ttyOf(id)!)), 5000)

  const t2 = Date.now()
  const again = await call('POST', `/api/chats/${id}/llm`, { llm: 'sonnet' })
  console.log(`${label}: /model sonnet, nothing said since: ${again.status} in ${Date.now() - t2} ms`)
  assert.equal(again.status, 200, `${label}: ${JSON.stringify(again.json)}`)
  assert.equal(again.json.chat.llm, 'claude-sonnet-4-5')
}

test('real Claude Code asks "Switch model?" after a reply: refused with its words, then switched once confirmed, on a shared terminal and on a job', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 300_000 }, async () => {
  closeServers ??= startServers()
  if (!timers.length) timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(terms.scanTtys, 500), setInterval(terms.watchDialogs, 500), setInterval(pollClaudeAgents, 1000))

  settings.claudeAgents = false
  const term = terms.createSharedChat({ cwd: proj, model: 'sonnet', prompt: '[Hypernova test] a terminal', extraArgs: QUIET })
  await until('its terminal', () => terms.ttyOf(term) != null)
  await until('the reply', () => hub.view(hub.getChat(term)!).condition === 'resting' && !!hub.view(hub.getChat(term)!).latestWords, 60_000)
  await until('its box', async () => (await screen(terms.ttyOf(term)!)).split('\n').some((l) => l.trim() === '❯'), 30_000)
  await goThrough(term, 'terminal')

  settings.claudeAgents = true
  const job = await terms.createAgentsSession({ cwd: proj, model: 'sonnet', prompt: '[Hypernova test] a job', extraArgs: QUIET })
  await until('the daemon to read the list', () => hub.agentJobOf(job) != null, 60_000)
  await until('the job’s reply', () => hub.view(hub.getChat(job)!).condition === 'resting' && !!hub.view(hub.getChat(job)!).latestWords, 60_000)
  await goThrough(job, 'job')
})

/**
 * The same for the effort, on session [id] running at high once it has had a reply: Claude Code's "Change effort
 * level?" is answered "No, go back" and refused with its words, the effort shown stays; Switch answers Yes and only
 * then is it recorded; another right after, with nothing said since, isn't asked about.
 */
async function goThroughEffort(id: string, label: string): Promise<void> {
  const before = hub.getChat(id)!.depth
  const t0 = Date.now()
  const asked = await call('POST', `/api/chats/${id}/depth`, { depth: 'low' })
  console.log(`${label}: /effort low: ${asked.status} ${asked.json?.refusal?.cause ?? ''} in ${Date.now() - t0} ms`)
  const tid = terms.ttyOf(id)!
  const after = await screen(tid)
  assert.equal(asked.status, 409, `${label}: ${JSON.stringify(asked.json)}\n${after}`)
  assert.equal(asked.json.refusal.cause, 'confirm_switch')
  assert.equal(asked.json.refusal.heading, 'Change effort level?')
  assert.deepEqual(asked.json.refusal.caution, ['Your next response will be slower and use more tokens', 'This conversation is cached for the current effort level. Switching to low means the full history gets re-read.'])
  assert.equal(switchDialogOf(after.split('\n'), 'effort'), null, `${label}: the dialog closed`)
  assert.match(after, /Kept effort level as high/, `${label}: Claude Code kept its effort`)
  assert.equal(hub.getChat(id)!.depth, before, `${label}: nothing recorded`)

  const t1 = Date.now()
  const yes = await call('POST', `/api/chats/${id}/depth`, { depth: 'low', okToSwitch: true })
  console.log(`${label}: /effort low, confirmed: ${yes.status} in ${Date.now() - t1} ms`)
  assert.equal(yes.status, 200, `${label}: ${JSON.stringify(yes.json)}`)
  assert.equal(yes.json.depth, 'low')
  assert.equal(hub.getChat(id)!.depth, 'low')
  assert.equal(switchDialogOf((await screen(terms.ttyOf(id)!)).split('\n'), 'effort'), null)
  // Through `claude attach` its line can come a frame after the dialog has gone.
  await until(`${label}: Claude Code to say it changed it`, async () => /Set effort level to low/.test(await screen(terms.ttyOf(id)!)), 5000)

  const t2 = Date.now()
  const again = await call('POST', `/api/chats/${id}/depth`, { depth: 'medium' })
  console.log(`${label}: /effort medium, nothing said since: ${again.status} in ${Date.now() - t2} ms`)
  assert.equal(again.status, 200, `${label}: ${JSON.stringify(again.json)}`)
  assert.equal(again.json.depth, 'medium')
}

test('real Claude Code asks "Change effort level?" after a reply: refused with its words, then changed once confirmed, on a shared terminal and on a job', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 300_000 }, async () => {
  closeServers ??= startServers()
  if (!timers.length) timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(terms.scanTtys, 500), setInterval(terms.watchDialogs, 500), setInterval(pollClaudeAgents, 1000))

  // Opus 4.6: Claude Code asks only where the effort isn't per turn. Opus, Sonnet and Haiku 5.5 changed at once, unasked;
  // Opus 4.6 and Sonnet 4.6 asked (measured here, 2.1.321).
  settings.claudeAgents = false
  const term = terms.createSharedChat({ cwd: proj, model: 'claude-opus-4-6', effort: 'high', prompt: '[Hypernova test] an effort in a terminal', extraArgs: QUIET })
  await until('its terminal', () => terms.ttyOf(term) != null)
  await until('the reply', () => hub.view(hub.getChat(term)!).condition === 'resting' && !!hub.view(hub.getChat(term)!).latestWords, 60_000)
  await until('its box', async () => (await screen(terms.ttyOf(term)!)).split('\n').some((l) => l.trim() === '❯'), 30_000)
  await goThroughEffort(term, 'terminal')

  settings.claudeAgents = true
  const job = await terms.createAgentsSession({ cwd: proj, model: 'claude-opus-4-6', effort: 'high', prompt: '[Hypernova test] an effort in a job', extraArgs: QUIET })
  await until('the daemon to read the list', () => hub.agentJobOf(job) != null, 60_000)
  await until('the job’s reply', () => hub.view(hub.getChat(job)!).condition === 'resting' && !!hub.view(hub.getChat(job)!).latestWords, 60_000)
  await goThroughEffort(job, 'job')
})
