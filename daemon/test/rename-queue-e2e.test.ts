// A rename asked for while Claude Code shows an approval or a question (owner, 2026-12-08: "instead of blocking
// this, just queue it up so that once I answer the question or whatever then it renames the session"), with the
// real Claude Code in a throwaway home against the fake provider and the daemon's own hooks. The rename is taken
// at once and waits (`pending`, the session's `pendingHeading`); nothing is typed into the dialog; once the ask is
// answered, Claude Code's `/rename` lands, once, with the newest name. docs/PROTOCOL.md, "Session menu". Skipped
// where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { locateClaude, sleep } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor } from './helpers/kit.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : 'Claude Code isn’t installed here'
const place = await throwaway('hn-rename-queue-', { clean: true, quiet: true, ports: true, made: ['home', 'zdot', 'tmp', 'claude', 'proj'], env: realClaude ? { CLAUDE_BIN: realClaude } : {} })
const claudeDir = place.claude!
const proj = place.at('proj')

const textOf = (c: unknown): string => (typeof c === 'string' ? c : Array.isArray(c) ? c.map((b: { text?: string }) => b?.text ?? '').join(' ') : '')
type Turn = { blocks: Array<{ text: string } | { tool: string; input: Record<string, unknown> }>; outputTokens?: number }
/** Each case's first reply, by the words of its prompt. */
const plan = new Map<string, Turn>()
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: place.at('fake'),
  script: (_sid, body) => {
    if (!body.tools?.length || body.stream !== true) return null
    const msgs: { role: string; content: unknown }[] = body.messages ?? []
    if (msgs.some((m) => m.role === 'assistant')) return { blocks: [{ text: 'All done.' }], outputTokens: 10 }
    const first = msgs.map((m) => textOf(m.content)).join(' ')
    for (const [words, reply] of plan) {
      if (first.includes(`[Hypernova test] ${words}`)) {
        plan.delete(words)
        return reply
      }
    }
    return { blocks: [{ text: 'All done.' }], outputTokens: 10 }
  },
})
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { createAgentsSession, createSharedChat, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const hooks = await import('../src/hooks.ts')
const TOKEN = 'test-device-token-rename-queue-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })
const until = (what: string, check: () => unknown, ms = 45_000) => waitFor(what, check, { ms, every: 200 })
const waitingIn = (id: string) => hub.pendingPermits().filter((a) => a.chatRef === id)
const card = async (id: string) => ((await daemon.call('GET', '/api/overview')).json?.chats ?? []).find((c: { ref: string }) => c.ref === id)
const rename = (id: string, handle: string) => daemon.call('POST', `/api/chats/${id}/retitle`, { handle })
/** The transcript's lines of [id], parsed. */
function lines(id: string): any[] {
  const f = hub.transcriptFile(proj, id)
  if (!existsSync(f)) return []
  return readFileSync(f, 'utf8').split('\n').filter(Boolean).flatMap((l) => {
    try {
      return [JSON.parse(l)]
    } catch {
      return []
    }
  })
}
/** Every title Claude Code's /rename (or --name) wrote for [id], in order. */
const titles = (id: string): string[] => lines(id).filter((o) => o.type === 'custom-title').map((o) => o.customTitle)
const bash = (command: string): Turn => ({ blocks: [{ tool: 'Bash', input: { command, description: 'Make a marker' } }], outputTokens: 20 })

const timers: NodeJS.Timeout[] = []
before(async () => {
  if (skip) return
  hooks.setupIntegration()
  const s = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8').trim() || '{}')
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...s, env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
  settings.claudeAgents = true
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800), setInterval(pollClaudeAgents, 1000))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  // Nothing waits on an answer any more: an ask's hook would hold the server open for its 10 minutes.
  for (const a of hub.pendingPermits()) hub.settleChatPermits(a.chatRef)
  await daemon.close()
  if (realClaude) await stopAgentDaemon(realClaude, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  fake.server.closeAllConnections()
  await fake.close()
  // A Claude Code on its way out writes its .claude.json once more: a moment for that before the folder goes at exit.
  await sleep(3000)
})

test('a rename while Claude Code asks to run a command (a shared terminal): taken and pending, nothing typed into the dialog, and after Allow /rename lands', { skip, timeout: 180_000 }, async () => {
  plan.set('allow then rename', bash('touch allowed-marker'))
  const id = createSharedChat({ cwd: proj, prompt: '[Hypernova test] allow then rename', permissionMode: 'default' })
  await until('the approval', () => waitingIn(id).length === 1)
  await until('its terminal', () => {
    scanTerms()
    return termOf(id) != null
  })
  const tid = termOf(id)!
  const screen = async () => (await termScreen(tid))?.text ?? ''
  // While the daemon's hook holds the ask, Claude Code draws its tool call waiting on it, not its own dialog.
  await until('the call drawn in the terminal', async () => (await screen()).includes('touch allowed-marker'), 20_000).catch(async (e) => {
    throw new Error(`${(e as Error).message}; the screen:\n${await screen()}`)
  })

  const r = await rename(id, 'Renamed after allow')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.pending, true)
  assert.equal(r.json.chat.pendingHeading, 'Renamed after allow')
  assert.equal((await card(id))?.pendingHeading, 'Renamed after allow', 'every client sees the name waiting')
  // A moment for anything that would type: the screen is as it was, nothing typed, and nothing was renamed.
  await sleep(2500)
  assert.ok((await screen()).includes('touch allowed-marker'), `the call still waits:\n${await screen()}`)
  assert.doesNotMatch(await screen(), /\/rename|Renamed after allow/, 'nothing typed into the terminal')
  assert.equal(waitingIn(id).length, 1, 'the approval still waits')
  assert.deepEqual(titles(id), [])
  assert.equal(existsSync(join(proj, 'allowed-marker')), false)

  assert.equal((await daemon.call('POST', `/api/permits/${waitingIn(id)[0]!.ref}`, { verdict: 'grant' })).status, 200)
  await until('the command run', () => existsSync(join(proj, 'allowed-marker')))
  await until('Claude Code’s /rename', () => titles(id).includes('Renamed after allow'), 60_000).catch(async (e) => {
    throw new Error(`${(e as Error).message}; titles ${JSON.stringify(titles(id))}; the screen:\n${await screen()}`)
  })
  assert.deepEqual(titles(id), ['Renamed after allow'], 'typed once')
  await until('the session’s title', () => hub.getChat(id)?.heading === 'Renamed after allow')
  await until('no longer pending', async () => (await card(id))?.pendingHeading === undefined)
})

test('two renames while a `claude agents` job asks a question: the newest name only, once, after the answer', { skip, timeout: 180_000 }, async () => {
  plan.set('ask then rename', { blocks: [{ tool: 'AskUserQuestion', input: { questions: [{ question: 'Which one goes first?', header: 'Pick', multiSelect: false, options: [{ label: 'Alpha', description: 'The first' }, { label: 'Bravo', description: 'The second' }] }] } }], outputTokens: 20 })
  const id = await createAgentsSession({ cwd: proj, prompt: '[Hypernova test] ask then rename', extraArgs: ['--name', 'Hypernova test ask'] })
  await until('the daemon to know the job', () => hub.agentJobOf(id) != null)
  await until('the question', () => waitingIn(id).length === 1)
  assert.equal(waitingIn(id)[0]!.category, 'inquiry')
  // Claude Code writes the --name title again now and then by itself: only the other titles count.
  const renamedTo = () => titles(id).filter((t) => t !== 'Hypernova test ask')

  const a = await rename(id, 'First try')
  assert.equal(a.status, 200, JSON.stringify(a.json))
  assert.equal(a.json.pending, true)
  const b = await rename(id, 'Second thoughts')
  assert.equal(b.status, 200, JSON.stringify(b.json))
  assert.equal(b.json.pending, true)
  assert.equal(b.json.chat.pendingHeading, 'Second thoughts', 'the newest name replaces the one before')
  await sleep(2500)
  assert.deepEqual(renamedTo(), [], 'nothing renamed while the question waits')
  assert.equal(waitingIn(id).length, 1, 'the question still waits')

  const r = await daemon.call('POST', `/api/permits/${waitingIn(id)[0]!.ref}`, { verdict: 'grant', responses: { 'Which one goes first?': 'Bravo' } })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('Claude Code’s /rename', () => titles(id).includes('Second thoughts'), 60_000)
  await sleep(2000)
  assert.deepEqual(renamedTo(), ['Second thoughts'], 'the newest name, once, and never the one it replaced')
  await until('no longer pending', async () => (await card(id))?.pendingHeading === undefined)
})
