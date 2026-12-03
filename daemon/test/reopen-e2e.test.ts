// Resume with nothing sent: a session ended and taken to History comes
// back through `POST /v1/sessions/{id}/resume`, as the phone's History menu and an ended session's key call it, with the
// real Claude Code in a throwaway home against the fake provider. Hooks are installed for the test daemon (the route
// needs them to use shared terminals) and turned off in that home's settings, so nothing reaches the owner's own Claude
// Code, daemon or phone. What's proven: two calls at once start one terminal; it resumes the same conversation in the mode
// it had; it comes back idle on Home with its box ready; and no request to the provider follows. Skipped where Claude Code
// isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-reopen-')))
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
let messages = 0
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake'), onMessages: () => void messages++ })
const settingsFile = join(claudeDir, 'settings.json')
writeFileSync(settingsFile, JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { createSharedChat: createSharedSession, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { boxLines } = await import('../src/term-link.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const hooks = await import('../src/hooks.ts')
const TOKEN = 'test-device-token-reopen-e2e-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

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
    const req = request({ host: '127.0.0.1', port: API, method, path, headers: { host: `127.0.0.1:${API}`, authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', protocol: '2' } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, json: data ? JSON.parse(data) : null }))
    })
    req.on('error', reject)
    req.end(body ? JSON.stringify(body) : undefined)
  })
}
/** Every request the provider got (the control API's own aren't counted), as "METHOD path". */
async function providerLog(): Promise<string[]> {
  const r = await fetch(`${fake.url}/_fake/faults`, { headers: { 'x-fake-token': fake.token } })
  return ((await r.json()) as { log: { method: string; path: string }[] }).log.map((l) => `${l.method} ${l.path}`)
}
/** The transcript's user messages, as text. */
function userLines(path: string): string[] {
  if (!existsSync(path)) return []
  const out: string[] = []
  for (const line of readFileSync(path, 'utf8').split('\n')) {
    if (!line) continue
    const o = JSON.parse(line)
    if (o.type !== 'user' || o.isMeta) continue
    const c = o.message?.content
    out.push(typeof c === 'string' ? c : (Array.isArray(c) ? c : []).map((b: any) => b?.text ?? '').join(''))
  }
  return out
}
/** The holders of session [id] there are now, by their files' names. */
function holderFiles(id: string): string[] {
  const dir = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  return (existsSync(dir) ? readdirSync(dir) : []).filter((f) => {
    if (!f.endsWith('.json')) return false
    try {
      return JSON.parse(readFileSync(join(dir, f), 'utf8')).sessionId === id
    } catch {
      return false
    }
  })
}
/** What each holder of session [id] runs. */
function holderArgs(id: string): string[][] {
  const dir = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  const out: string[][] = []
  for (const f of existsSync(dir) ? readdirSync(dir) : []) {
    if (!f.endsWith('.json')) continue
    try {
      const meta = JSON.parse(readFileSync(join(dir, f), 'utf8'))
      if (meta.sessionId === id) out.push(meta.args)
    } catch {}
  }
  return out
}

let closeServers: (() => Promise<void>) | null = null
const timers: NodeJS.Timeout[] = []
const skip = realClaude ? false : 'Claude Code isn’t installed here'
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  // Only what this test started: the holders and their claudes, by the pids their own files name.
  if (realClaude) await new Promise<void>((ok) => execFile(realClaude, ['daemon', 'stop', '--any'], { cwd: proj, timeout: 30_000 }, () => ok()))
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

const view = (id: string) => hub.listChats().find((s: any) => s.ref === id) as any
const screenOf = async (tid: string) => (await termScreen(tid))?.text ?? ''

test('real Claude Code: Resume brings an ended session back idle in one shared terminal, in its mode, and nothing reaches the provider', { skip, timeout: 300_000 }, async () => {
  // The integration for the test daemon (the route uses shared terminals only with it), then hooks off in this home.
  hooks.setupIntegration()
  const withHooks = JSON.parse(readFileSync(settingsFile, 'utf8'))
  writeFileSync(settingsFile, JSON.stringify({ ...withHooks, disableAllHooks: true }))
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))

  // A session that ran once, in Accept edits, then was taken off Home: its terminal closes and it's in History.
  const id = createSharedSession({ cwd: proj, prompt: `${T} first words`, permissionMode: 'acceptEdits' })
  const file = () => hub.transcriptFile(proj, id)
  await until('its first reply, at rest', () => {
    scanTerms()
    return termOf(id) != null && view(id)?.condition === 'resting' && messages > 0
  })
  const removed = await call('DELETE', `/api/chats/${id}`)
  assert.equal(removed.status, 200, JSON.stringify(removed.json))
  await until('it to end, its terminal gone', () => {
    scanTerms()
    return view(id)?.condition === 'over' && termOf(id) == null && holderArgs(id).length === 0
  })
  const usersBefore = userLines(file())
  assert.deepEqual(usersBefore.filter((t) => t.startsWith(T)), [`${T} first words`])
  await sleep(1500)
  const logBefore = (await providerLog()).length
  const messagesBefore = messages

  // A double tap: two at once. Every holder that appears for it meanwhile is counted, even one that soon goes.
  const seen = new Set<string>()
  const watch = setInterval(() => holderFiles(id).forEach((f) => seen.add(f)), 50)
  timers.push(watch)
  const t0 = Date.now()
  const [a, b] = await Promise.all([call('POST', `/api/chats/${id}/pick-up`, {}), call('POST', `/api/chats/${id}/pick-up`, {})])
  console.log(`the route answered in ${Date.now() - t0} ms: ${a.json?.chat?.condition}, ${b.json?.chat?.condition}`)
  for (const r of [a, b]) {
    assert.equal(r.status, 200, JSON.stringify(r.json))
    assert.equal(r.json.chat.ref, id, 'the same session')
    assert.equal(r.json.branchedOff, false)
    assert.notEqual(r.json.chat.condition, 'over')
  }

  // Back on Home, idle, with its box ready, in one shared terminal resuming the same conversation in its mode.
  await until('it at rest in a terminal', () => {
    scanTerms()
    return termOf(id) != null && view(id)?.condition === 'resting'
  })
  const tid = termOf(id)!
  await until('its box', async () => boxLines((await screenOf(tid)).split('\n')) != null, 30_000)
  const held = holderArgs(id)
  assert.equal(held.length, 1, `one terminal, not two: ${JSON.stringify(held)}`)
  const args = held[0]!
  assert.deepEqual(args.slice(args.indexOf('--resume'), args.indexOf('--resume') + 2), ['--resume', id], JSON.stringify(args))
  assert.deepEqual(args.slice(args.indexOf('--permission-mode'), args.indexOf('--permission-mode') + 2), ['--permission-mode', 'acceptEdits'], JSON.stringify(args))
  assert.ok(!args.includes('--'), `no prompt: ${JSON.stringify(args)}`)
  assert.equal(view(id)?.askMode, 'acceptEdits')
  const removedFile = JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8'))
  assert.ok(!Object.hasOwn(removedFile, id), 'its line left the removed list: it is on Home again')

  // Nothing sent: give Claude Code time to do whatever it does at start, then look.
  await sleep(8000)
  clearInterval(watch)
  assert.equal(seen.size, 1, `one terminal was ever started for it: ${[...seen].join(', ')}`)
  const after = (await providerLog()).slice(logBefore)
  console.log(`requests to the provider after Resume: ${after.length ? after.join(', ') : 'none'}`)
  assert.equal(messages, messagesBefore, `no message reached the provider: ${after.join(', ')}`)
  assert.deepEqual(after.filter((l) => l.endsWith('/v1/messages')), [])
  assert.deepEqual(userLines(file()), usersBefore, 'nothing new in the conversation')
  assert.equal(view(id)?.condition, 'resting')
})
