// Who stopped a turn, with the real Claude Code 2.1.335 or newer in a throwaway home against the fake provider
// (docs/PROTOCOL.md, "Stopped turns"): installing names the Interrupt hook; the app's Stop presses Esc in the
// session's terminal and the chat's line says a person stopped it; claude -p told over stream-json that another
// session stopped it says so. Nothing reaches a model or the owner's own Claude Code. Skipped where Claude Code
// isn't installed (CI) or is older than 2.1.335.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile, execFileSync, spawn } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { basename, join } from 'node:path'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, phoneCalls, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
/** The real Claude Code's version: its file's name, as its installer names it, else what --version says. */
function semverOf(bin: string): string | null {
  const name = basename(realpathSync(bin))
  if (/^\d+\.\d+\.\d+$/.test(name)) return name
  try {
    return /\d+\.\d+\.\d+/.exec(execFileSync(bin, ['--version'], { encoding: 'utf8', timeout: 15_000 }))?.[0] ?? null
  } catch {
    return null
  }
}
const version = realClaude ? semverOf(realClaude) : null
const scratch = scratchDir('hn-stopby-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })
const { api: API } = await usePorts()

let slowMs = 0
let slowAsked = 0
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    const waitMs = slowMs
    if (waitMs) slowAsked++
    slowMs = 0
    return { blocks: [{ text: 'All done.' }], outputTokens: 30, waitMs }
  },
})
const settingsFile = join(claudeDir, 'settings.json')
writeFileSync(settingsFile, JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const hooks = await import('../src/hooks.ts')
const { notOlderThan: atLeast } = await import('../src/claude-status/view.ts')
const TOKEN = 'test-device-token-stopby-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 60_000, every: 150 })
const call = phoneCalls(API, TOKEN)
const children: Array<ReturnType<typeof spawn>> = []

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
const skip = !realClaude ? CLAUDE_MISSING : !atLeast(version, hooks.INTERRUPT_SINCE) ? `Claude Code ${version ?? '(unknown)'} has no Interrupt hook` : false
before(() => {
  if (skip) return
  hooks.setupIntegration()
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  for (const c of children) if (c.exitCode === null && c.signalCode === null) c.kill('SIGKILL')
  await closeServers?.()
  if (realClaude && !skip) await new Promise<void>((ok) => execFile(realClaude, ['daemon', 'stop', '--any'], { cwd: proj, timeout: 30_000 }, () => ok()))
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
  rmSync(scratch, { recursive: true, force: true })
})

const view = (id: string) => hub.listChats().find((s: any) => s.ref === id) as any
const posts = async (id: string) => ((await call('GET', `/api/chats/${id}/posts`)).json?.posts ?? []) as any[]
const stopLines = async (id: string) => (await posts(id)).filter((p) => p.category === 'heads_up' && p.haltedBy !== undefined)

test('installing on this Claude Code names the Interrupt hook, as ours', { skip }, () => {
  const groups = JSON.parse(readFileSync(settingsFile, 'utf8')).hooks?.Interrupt
  assert.equal(groups?.length, 1)
  assert.equal(groups[0].hooks[0].type, 'http')
  assert.ok(String(groups[0].hooks[0].url).startsWith(`http://127.0.0.1:${process.env.HYPERNOVA_LOCAL_PORT}/hooks/`))
})

test('the app\'s Stop (Esc in the session\'s terminal): one line, the turn\'s last, stopped by a person', { skip, timeout: 150_000 }, async () => {
  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: '[Hypernova test] stop me', askMode: 'default' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  await until('its first reply', () => {
    const f = hub.transcriptFile(hub.getChat(id)!.workFolder, id)
    return existsSync(f) && readFileSync(f, 'utf8').includes('All done.')
  })
  await until('its terminal, at rest', () => {
    scanTerms()
    return termOf(id) != null && view(id)?.condition === 'resting'
  })
  await sleep(800)
  slowMs = 40_000
  const asked = slowAsked
  assert.equal((await call('POST', `/api/chats/${id}/say`, { content: '[Hypernova test] a slow one', sendRef: 'slow-1' })).status, 200)
  await until('the slow turn under way', () => slowAsked > asked && view(id)?.condition === 'busy')
  await sleep(1500)
  assert.equal((await call('POST', `/api/chats/${id}/halt`)).status, 200)
  await until('the stopped turn\'s line', async () => (await stopLines(id)).length > 0, 30_000)
  await sleep(1500)
  const lines = await stopLines(id)
  assert.equal(lines.length, 1, JSON.stringify(lines))
  assert.deepEqual([lines[0].content, lines[0].mood, lines[0].haltedBy], ['Stopped.', 'plain', 'person'])
  const all = await posts(id)
  assert.equal(all.at(-1).ref, lines[0].ref, 'last in the chat: ' + JSON.stringify(all.slice(-3)))
})

test('claude -p told over stream-json that another session stopped it: the line says another session', { skip, timeout: 120_000 }, async () => {
  slowMs = 40_000
  const asked = slowAsked
  const child = spawn(realClaude!, ['-p', '--input-format', 'stream-json', '--output-format', 'stream-json', '--verbose'], { cwd: proj, env: process.env, stdio: ['pipe', 'pipe', 'ignore'] })
  children.push(child)
  let sid: string | null = null
  let rest = ''
  child.stdout!.on('data', (d: Buffer) => {
    rest += d.toString('utf8')
    const lines = rest.split('\n')
    rest = lines.pop() ?? ''
    for (const l of lines) {
      try {
        const m = JSON.parse(l)
        if (!sid && typeof m.session_id === 'string') sid = m.session_id
      } catch {}
    }
  })
  child.stdin!.write(JSON.stringify({ type: 'user', message: { role: 'user', content: '[Hypernova test] stopped from elsewhere' } }) + '\n')
  await until('the turn under way', () => sid !== null && slowAsked > asked)
  await sleep(1500)
  child.stdin!.write(JSON.stringify({ type: 'control_request', request_id: 'stop-1', request: { subtype: 'interrupt' }, interrupted_by: 'session' }) + '\n')
  await until('the stopped turn\'s line', async () => !!hub.getChat(sid!) && (await stopLines(sid!)).length > 0, 30_000)
  const lines = await stopLines(sid!)
  assert.equal(lines.length, 1, JSON.stringify(lines))
  assert.equal(lines[0].haltedBy, 'other_chat')
  child.stdin!.end()
})
