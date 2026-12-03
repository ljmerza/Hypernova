// Files already on the server, sent from the phone as `@"<path>"` mentions, typed
// into a shared terminal running the real Claude Code, in a throwaway home against the fake provider and with no hooks
// (`disableAllHooks`): nothing reaches a model, the owner's own Claude Code or his daemon. Each prompt goes as the phone
// sends it, through the prompt route, into a session of its own. It's sent when Claude Code asks the provider with the last
// mentioned file's words in the conversation. A path with a space in it is quoted, and a prompt of only mentions ends in
// one, which opens Claude Code's file suggestions unless a space follows. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, phoneCalls, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-mention-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })
const { api: API } = await usePorts()

// The files, each with words of its own that show when Claude Code has read it into the conversation.
const files: Record<string, string> = { 'a b.txt': 'WORDS-OF-A-B', 'a.txt': 'WORDS-OF-A', 'b c.txt': 'WORDS-OF-B-C', 'c.txt': 'WORDS-OF-C' }
for (const [name, words] of Object.entries(files)) writeFileSync(join(proj, name), `${words}\n`)
const at = (name: string) => `@"${join(proj, name)}"`

const T = '[Hypernova test]'
const asked: string[] = []
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    asked.push(JSON.stringify(body.messages ?? []))
    return { blocks: [{ text: 'All done.' }], outputTokens: 5 }
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { createSharedChat: createSharedSession, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { boxLines } = await import('../src/term-link.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-mention-space-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })
// No hooks: nothing reaches the owner's own daemon or phone.
const QUIET = ['--settings', '{"disableAllHooks":true}']

const until = waiter({ ms: 60_000, every: 200 })
const call = phoneCalls(API, TOKEN)

let closeServers: (() => Promise<void>) | null = null
const timers: NodeJS.Timeout[] = []
const skip = realClaude ? false : CLAUDE_MISSING
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))
})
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

// As the phone's ServerFiles.forSend makes them: the mentions, then a blank line and the words; with no words, the
// mentions and a space. The last file named is the one whose words must reach the provider.
const cases: [string, string, string][] = [
  ['only a quoted mention with a space in its path', `${at('a b.txt')} `, 'a b.txt'],
  ['only a quoted mention', `${at('a.txt')} `, 'a.txt'],
  ['two mentions, the last with a space', `${at('a.txt')} ${at('b c.txt')} `, 'b c.txt'],
  ['mentions followed by words', `${at('a b.txt')} ${at('c.txt')}\n\n${T} what do these say`, 'c.txt'],
]

test('real Claude Code: files sent as mentions, with or without words, go to Claude in a shared terminal', { skip, timeout: 400_000 }, async () => {
  const seen: string[] = []
  for (const [name, text, last] of cases) {
    const id = createSharedSession({ cwd: proj, prompt: `${T} start`, permissionMode: 'default', extraArgs: QUIET })
    await until(`${name}: its terminal at rest`, () => {
      scanTerms()
      return termOf(id) != null && view(id)?.condition === 'resting'
    })
    const tid = termOf(id)!
    await until(`${name}: its box`, async () => boxLines((await screenOf(tid)).split('\n')) != null, 30_000)
    await sleep(800)
    const before = asked.length
    const r = await call('POST', `/api/chats/${id}/say`, { content: text })
    let reached = true
    try {
      await until(`${name}: the provider asked with ${last}'s words`, () => asked.slice(before).some((m) => m.includes(files[last]!)), 20_000)
    } catch {
      reached = false
    }
    const line = `${name}: route ${r.status} ${r.json?.refusal?.cause ?? ''} ${r.json?.refusal?.obstacle ?? ''} | reached Claude: ${reached}`.replace(/\s+\|/, ' |')
    console.log(line)
    if (!reached) console.log(`${name}: the screen\n${await screenOf(tid)}`)
    seen.push(line)
  }
  assert.deepEqual(seen.map((l) => l.endsWith('reached Claude: true')), cases.map(() => true), seen.join('\n'))
})
