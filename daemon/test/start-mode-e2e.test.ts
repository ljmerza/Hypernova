// What the sheet opening on Ask is worth, with the real Claude Code in a throwaway home against the fake provider: a
// settings.json holding Bypass must not reach a session started from a client on Ask, and a project's own settings must
// not change the mode a client names (start-modes.ts). Nothing
// reaches a model or the owner's own Claude Code. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, clearAgentEnv, locateClaude, phoneCalls, scratchDir, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-sm-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
const marked = join(scratch, 'proj', 'ran-without-asking')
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
const touch = { tool: 'Bash', input: { command: `touch ${marked}` } }

test('real Claude Code: Bypass in settings.json, the form on Ask, and the session asks', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 180_000 }, async () => {
  hooks.setupIntegration()
  settings.claudeAgents = false
  // installIntegration added its hooks to this file: the mode goes in beside them.
  const withHooks = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8').trim() || '{}')
  const mode = (m: string) => writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...withHooks, env, skipDangerousModePermissionPrompt: true, permissions: { ...withHooks.permissions, defaultMode: m } }))
  mode('bypassPermissions')
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))

  // What a form opens on, as it hears it, and sent as a form sends it.
  const opensOn = (await call('GET', '/api/overview')).json.claude.startMode
  assert.equal(opensOn, 'default')
  plan.push({ blocks: [touch], outputTokens: 20 })
  const asks = await start(proj, '[Hypernova test] the form on Ask', opensOn)
  await until('it stopping to ask', () => viewOf(asks).condition === 'your_turn', 60_000)
  assert.equal(existsSync(marked), false, 'it asked before running anything')
  assert.equal(viewOf(asks).askMode, 'default')
  // A real ask, on its way to a phone, for that command. Denied: it never runs.
  const ask = (await call('GET', '/api/overview')).json.permits.find((a: { chatRef: string }) => a.chatRef === asks)
  assert.ok(ask, 'an approval waits')
  assert.equal((await call('POST', `/api/permits/${ask.ref}`, { verdict: 'refuse' })).status, 200)
  await until('its turn over', () => viewOf(asks).condition === 'resting', 60_000).catch(async (e) => {
    const snap = (await call('GET', '/api/overview')).json
    const left = snap.permits.filter((a: { chatRef: string }) => a.chatRef === asks).map((a: { function?: string; ref: string; category?: string }) => [a.category, a.function, a.ref === ask.ref ? 'the one denied' : 'another'])
    throw new Error(`${(e as Error).message}; approvals left: ${JSON.stringify(left)}; plan left: ${plan.length}`)
  })
  assert.equal(existsSync(marked), false, 'denied, it never ran')

  // The control: no mode named, as a plain terminal starts, and this same file does run it. So the test above can fail.
  plan.length = 0
  plan.push({ blocks: [touch], outputTokens: 20 })
  const bypasses = await start(proj, '[Hypernova test] no mode named')
  await until('the command run with nothing asked', () => existsSync(marked), 60_000)
  assert.notEqual(viewOf(bypasses).condition, 'your_turn')
})

test('real Claude Code: a project\'s own defaultMode doesn\'t change the mode a form names, and does a terminal\'s', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 180_000 }, async () => {
  const withHooks = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8'))
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...withHooks, permissions: { ...withHooks.permissions, defaultMode: 'acceptEdits' } }))
  assert.equal((await call('GET', '/api/overview')).json.claude.startMode, 'acceptEdits')
  plan.length = 0
  const named = await start(other, '[Hypernova test] the form names its mode', 'acceptEdits')
  await until('its mode', () => viewOf(named).askMode != null && viewOf(named).condition === 'resting', 60_000)
  assert.equal(viewOf(named).askMode, 'acceptEdits')
  const plain = await start(other, '[Hypernova test] no mode named, as a terminal')
  await until('its mode', () => viewOf(plain).askMode === 'plan', 60_000)
})
