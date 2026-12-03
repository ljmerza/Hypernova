// The session pop-up's Clear (docs/PROTOCOL.md, "After /clear"): a client sends `/clear` as the prompt
// route's own command, and the card follows the
// session the terminal goes on in, empty, while the old conversation goes to History. The real Claude Code
// in a throwaway home against the fake provider, in a shared terminal and as a `claude agents` job, with no
// hooks (`disableAllHooks`): nothing reaches a model, the owner's own Claude Code or his daemon. Skipped
// where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, phoneCalls, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-clear-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })
const { api: API } = await usePorts()

const T = '[Hypernova test]'
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // Each reply names the message it answers, so a chat shows whose conversation it is.
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    const last = users[users.length - 1]
    const text = typeof last?.content === 'string' ? last.content : (last?.content ?? []).map((b: any) => b.text ?? '').join('\n')
    const asked = text.lastIndexOf(T)
    return { blocks: [{ text: `Answer to: ${asked >= 0 ? text.slice(asked).trim() : 'something else'}` }], outputTokens: 30 }
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { createAgentsSession, createSharedChat: createSharedSession, scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-clear-e2e-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })
// No hooks: nothing reaches the owner's own daemon or phone.
const QUIET = ['--settings', '{"disableAllHooks":true}']

const until = waiter({ ms: 60_000, every: 200 })
const call = phoneCalls(API, TOKEN)
const claude = (...args: string[]) => new Promise<string>((ok, no) => execFile(realClaude!, args, { cwd: proj, timeout: 30_000 }, (e, out, err) => (e ? no(new Error(`claude ${args.join(' ')}: ${err || e.message}`)) : ok(out))))

let closeServers: (() => Promise<void>) | null = null
const timers: NodeJS.Timeout[] = []
const skip = realClaude ? false : CLAUDE_MISSING
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800), setInterval(pollClaudeAgents, 1000))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  // Only what this test started: Claude Code's background daemon of this throwaway home, then the holders and
  // their claudes, by the pids their own files name.
  if (realClaude) await claude('daemon', 'stop', '--any').catch(() => {})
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
const events = async (id: string) => ((await call('GET', `/api/chats/${id}/posts`)).json?.posts ?? []) as any[]
const said = async (id: string) => (await events(id)).filter((e) => e.category === 'user' || e.category === 'assistant').map((e) => `${e.category}: ${e.content}`)
const fileOf = (id: string) => hub.transcriptFile(hub.getChat(id)!.workFolder, id)
const replied = (id: string, words: string) => existsSync(fileOf(id)) && readFileSync(fileOf(id), 'utf8').includes(`Answer to: ${T} ${words}`)
const atRest = (id: string) => view(id)?.condition === 'resting'

/** Clear as the pop-up sends it: the prompt route, held if it must be, as the app's every send. */
async function clear(id: string): Promise<{ status: number; json: any }> {
  return call('POST', `/api/chats/${id}/say`, { content: '/clear', park: true, sendRef: 'clear-from-the-pop-up' })
}

/** What a cleared card must show, and where the old conversation is. */
async function followed(old: string, to: string, oldWords: string[], oldTitle: string): Promise<void> {
  assert.notEqual(to, old, 'the answer names the session it goes on in, so the app goes there')
  await until('the new card', () => view(to) != null)
  // Claude Code logs the /clear as the new session's first line: wait for it, so the title below has seen it.
  await until('the /clear in the new session', async () => (await events(to)).some((e) => e.category === 'user' && e.content === '/clear'), 20_000)
  await sleep(1500)
  // The empty conversation: nothing of the old one; the /clear itself is its one line.
  const now = await said(to)
  console.log('after Clear, the card', JSON.stringify({ title: view(to).heading, state: view(to).condition, events: (await events(to)).map((e) => [e.category, e.content ?? e.slashCall?.handle ?? '']) }))
  assert.deepEqual(now, ['user: /clear'], 'none of the old messages')
  // The card keeps the session's name until its first message names it: not "/clear", nor Claude Code's own
  // name for a session nothing has been said in.
  assert.equal(view(to).heading, oldTitle)
  // The old one is in History, its conversation whole.
  await until('the old one in History', () => view(old)?.condition === 'over', 20_000)
  assert.deepEqual((await said(old)).filter((s) => s.startsWith('user:')), oldWords.map((w) => `user: ${T} ${w}`))
  console.log('the old card', JSON.stringify({ title: view(old).heading, state: view(old).condition }))
}

test('Clear in a shared terminal: the card goes on empty in the same terminal, and the old conversation is in History', { skip, timeout: 240_000 }, async () => {
  const id = createSharedSession({ cwd: proj, prompt: `${T} first words`, permissionMode: 'default', extraArgs: QUIET })
  await until('its first reply', () => replied(id, 'first words'))
  await until('its terminal', () => {
    scanTerms()
    return termOf(id) != null && atRest(id)
  })
  const term = termOf(id)!
  const oldTitle = view(id).heading
  await sleep(600)

  const r = await clear(id)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const to = r.json.chat.ref as string
  assert.equal(termOf(to), term, 'the same terminal runs the cleared session')
  await followed(id, to, ['first words'], oldTitle)
  assert.equal(view(id).heading, oldTitle, 'the old one keeps its title in History')
  assert.equal(view(id).tty, null, 'and has no terminal now')
  const emptyTitle = view(to).heading

  // It carries on here: a message goes into the cleared session, which takes its title from it.
  await until('the cleared session at rest', () => atRest(to))
  const next = await call('POST', `/api/chats/${id}/say`, { content: `${T} after the clear`, park: true })
  assert.equal(next.status, 200, JSON.stringify(next.json))
  assert.equal(next.json.chat.ref, to, 'a send to the old id within the window goes on in the cleared one')
  await until('its reply', () => replied(to, 'after the clear'))
  await until('the reply on the card', async () => (await said(to)).includes(`assistant: Answer to: ${T} after the clear`), 15_000)
  assert.deepEqual((await said(to)).filter((s) => s.includes(T)), [`user: ${T} after the clear`, `assistant: Answer to: ${T} after the clear`])
  console.log('titles', JSON.stringify({ old: oldTitle, empty: emptyTitle, afterAMessage: view(to).heading }))
  assert.equal(view(to).heading, `${T} after the clear`, 'named by its first message, as any session')
})

test('Clear in a claude agents job: the card goes on empty in the same job, and the old conversation is in History', { skip, timeout: 240_000 }, async () => {
  settings.claudeAgents = true
  const id = await createAgentsSession({ cwd: proj, prompt: `${T} job words`, permissionMode: 'default', extraArgs: QUIET })
  await until('its first reply', () => replied(id, 'job words'))
  await until('the daemon to know the job', () => hub.agentJobOf(id) != null && atRest(id))
  const job = hub.agentJobOf(id)
  const oldTitle = view(id).heading
  await sleep(800)

  const r = await clear(id)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  let to = r.json.chat.ref as string
  // A job is typed into through `claude attach`; its list names the session it runs next.
  if (to === id) await until('the job to run the cleared session', () => hub.listChats().some((s: any) => s.ref !== id && hub.agentJobOf(s.ref) === job && (to = s.ref)))
  assert.equal(hub.agentJobOf(to), job, 'the same job runs the cleared session')
  await followed(id, to, ['job words'], oldTitle)
  assert.equal(view(id).heading, oldTitle, 'the old one keeps its title in History')
})
