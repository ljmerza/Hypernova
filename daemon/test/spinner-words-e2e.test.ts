// Claude Code's own working words, end to end (docs/PROTOCOL.md, "Working words"): the real Claude Code in a
// throwaway home against the fake provider, in a shared terminal of a throwaway daemon. A project whose fixture
// settings file holds `spinnerVerbs` (replace): the phone's snapshot carries the owner's word while Claude works,
// exactly as the terminal draws it, nothing is learned from it, and the word goes when the turn ends. A project
// with none: the phone gets Claude Code's own word of the turn, and it's learned into the server's small file.
// Nothing reaches a model or the owner's own Claude Code. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, clearAgentEnv, locateClaude, phoneCalls, scratchDir, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-words-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const own = join(scratch, 'own')
const plain = join(scratch, 'plain')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'own/.claude', 'plain']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })
const { api: API } = await usePorts()

const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // The main loop's requests come with tools: a slow reply, so the spinner stands for a while.
  script: (_sid, body) => (body.tools?.length && body.stream === true ? { blocks: [{ text: 'Done.' }], outputTokens: 900, waitMs: 8000 } : null),
})
const WORD = 'Hypernova-testing the words'
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
// The fixture settings file: the project's own words only.
writeFileSync(join(own, '.claude', 'settings.json'), JSON.stringify({ spinnerVerbs: { mode: 'replace', verbs: [WORD] } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({
  hasCompletedOnboarding: true,
  projects: Object.fromEntries([own, plain].map((p) => [p, { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true }])),
}))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const hooks = await import('../src/hooks.ts')
const link = await import('../src/spinner-link.ts')
const learnedFile = join(process.env.HYPERNOVA_SUPPORT!, 'spinner-words.json')
const TOKEN = 'test-device-token-spinner-words-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 45_000, every: 100 })
const call = phoneCalls(API, TOKEN)
const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  if (realClaude) await new Promise<void>((ok) => execFile(realClaude, ['daemon', 'stop', '--any'], { cwd: plain, timeout: 30_000 }, () => ok()))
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

/** The session as the phone's snapshot has it. */
async function phoneSees(id: string): Promise<any> {
  const r = await call('GET', '/api/overview')
  assert.equal(r.status, 200)
  return (r.json.chats as any[]).find((s) => s.ref === id)
}
/** The spinner line its terminal draws now, if any. */
async function spinnerLine(id: string): Promise<string | null> {
  const t = termOf(id)
  const scr = t ? await termScreen(t) : null
  return scr?.text.split('\n').find((l) => /^\s*[·✢*✶✻✽] .+…/.test(l)) ?? null
}
async function start(cwd: string, prompt: string): Promise<string> {
  const r = await call('POST', '/api/chats', { workspacePath: cwd, prompt, askMode: 'default' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  await until('its terminal', () => termOf(id) != null)
  return id
}

test('real Claude Code: the phone gets the word its spinner shows, the owner’s own from spinnerVerbs too', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 180_000 }, async () => {
  hooks.setupIntegration()
  settings.claudeAgents = false
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))

  // ── The project's spinnerVerbs ──
  const mine = await start(own, '[Hypernova test] the owner’s word')
  let s: any = null
  await until('the owner’s word on the phone', async () => (s = await phoneSees(mine))?.verb === WORD, 30_000)
  assert.ok(s.condition === 'launching' || s.condition === 'busy', s.condition)
  const line = await spinnerLine(mine)
  assert.ok(line?.includes(`${WORD}…`), `the terminal draws it: ${line}`)
  await until('the turn’s end', async () => (await phoneSees(mine))?.condition === 'resting', 60_000)
  assert.equal('verb' in (await phoneSees(mine)), false, 'gone with the turn')
  assert.deepEqual(link.learnedWords(), [], 'the owner’s word isn’t learned')

  // ── No spinnerVerbs: Claude Code's own word, learned ──
  const plainId = await start(plain, '[Hypernova test] Claude Code’s word')
  let drawn: string | null = null
  await until('a spinner on its screen', async () => (drawn = await spinnerLine(plainId)) != null, 30_000)
  const word = /^\s*\S (.+?)…/.exec(drawn!)![1]!
  await until('its word on the phone', async () => (s = await phoneSees(plainId))?.verb === word, 15_000)
  assert.ok(link.learnedWords().includes(word), `learned: ${word}`)
  assert.deepEqual(JSON.parse(readFileSync(learnedFile, 'utf8')), { words: [word] }, 'kept in the server’s file, the word alone')
  await until('the turn’s end', async () => (await phoneSees(plainId))?.condition === 'resting', 60_000)
})
