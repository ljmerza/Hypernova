// Auto mode's page without its safety check ("Auto mode can't check actions in this session", 2.1.346), with the real
// Claude Code in a throwaway home against the fake provider, whose replies carry no verdict: a phone is shown the page,
// keeps auto mode or stops the turn from there, and gets the approval that follows, which no hook announces. Nothing
// reaches a model or the owner's own Claude Code. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { locateClaude } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor } from './helpers/kit.ts'

const realClaude = locateClaude()
const place = await throwaway('hn-auto-check-', { clean: true, quiet: true, ports: true, codex: 'codex', made: ['home', 'zdot', 'tmp', 'claude', 'proj'], env: realClaude ? { CLAUDE_BIN: realClaude } : {} })
const claudeDir = place.claude!
const proj = place.at('proj')

const { launchStub: startFake } = await import('./fake-provider/server.ts')
const helperAsked: string[] = []
const helper = { blocks: [{ tool: 'Agent', input: { description: 'Count the trees', prompt: 'HELPER-PROMPT count them', subagent_type: 'general-purpose' } }], outputTokens: 20 }
const fake = await startFake({
  dir: join(place.dir, 'fake'),
  script: (_sid, body) => {
    if (!body.tools?.length || body.stream !== true) return null
    // The helper's own requests start with its prompt; the session's only carry it later, in its call.
    if (JSON.stringify(body.messages?.[0] ?? '').includes('HELPER-PROMPT')) {
      helperAsked.push('ran')
      // Its report goes back by a call; without it Claude Code asks it again and again.
      if (body.tools.some((t: { name: string }) => t.name === 'SubagentHandback') && body.messages.length <= 2) return { blocks: [{ tool: 'SubagentHandback', input: { message: 'Three trees.' } }], outputTokens: 5 }
      return { blocks: [{ text: 'Three trees.' }], outputTokens: 5 }
    }
    // Each session's own first reply starts a helper. By its own words, never the next in a queue: a session asks again by
    // itself when its helper is done.
    const first = !body.messages.some((m: { role: string }) => m.role === 'assistant')
    return first ? helper : { blocks: [{ text: 'All done.' }], outputTokens: 10 }
  },
})
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus, ttyScreen: termScreen } = await import('../src/terms.ts')
const hooks = await import('../src/hooks.ts')
const daemon = await pairedDaemon({ start: 'later', token: 'test-device-token-auto-check-0123456789', phone: { model: 'P' } })
const call = daemon.call
let shown = ''
const until = (what: string, check: () => unknown, ms = 60_000) => waitFor(what, check, { ms, every: 100, detail: () => JSON.stringify(hub.listChats().map((s) => [s.condition, s.askMode, s.dialog?.heading])) + '\n' + shown })

const timers: NodeJS.Timeout[] = []
after(async () => {
  for (const t of timers) clearInterval(t)
  for (const s of hub.listChats()) hub.settleChatPermits(s.ref)
  await daemon.close()
  if (realClaude) await stopAgentDaemon(realClaude, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})

const viewOf = (id: string) => hub.view(hub.getChat(id)!)

/** A session in auto mode behind the provider, about to start a helper. */
async function started(words: string): Promise<string> {
  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: `[Hypernova test] ${words}`, askMode: 'auto' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  await until('its terminal', () => termOf(id) != null)
  timers.push(setInterval(() => void Promise.resolve(termScreen(termOf(id) ?? '')).then((s: any) => (shown = typeof s === 'string' ? s : JSON.stringify(s ?? '').slice(0, 3000))).catch(() => {}), 1000))
  return id
}
/** The same, stopped on the page, as a phone sees it. */
async function onThePage(words: string): Promise<string> {
  const id = await started(words)
  await until('the page on the phone', () => viewOf(id).dialog?.heading === "Auto mode can't check actions in this session")
  return id
}
const pick = (id: string, selection: number) => call('POST', `/api/chats/${id}/dialog`, { dialogRef: viewOf(id).dialog!.ref, selection, appearTime: viewOf(id).dialog!.appearTime })

test('real Claude Code: the turn is stopped from the phone, and nothing ran', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 240_000 }, async () => {
  hooks.setupIntegration()
  settings.claudeAgents = false
  const withHooks = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8').trim() || '{}')
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...withHooks, env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))

  const id = await onThePage('stop the turn')
  assert.equal((await pick(id, 1)).status, 200)
  await until('its turn over', () => viewOf(id).condition === 'resting' && viewOf(id).dialog == null)
  assert.equal(helperAsked.length, 0)
  assert.equal(viewOf(id).askMode, 'auto', 'never left for accept edits')
})

test('real Claude Code: auto mode without its check asks on the phone, and goes on from there', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 240_000 }, async () => {
  const id = await onThePage('stay in auto mode')
  assert.deepEqual(viewOf(id).dialog!.alternatives.map((o: { caption: string }) => o.caption), ['Stay, ask me each time', 'Stop this turn'])
  assert.equal(helperAsked.length, 0)
  assert.equal((await pick(id, 0)).status, 200)

  // Claude Code's own approval, "No" first, with no hook: an approval on the phone, not a plain menu.
  await until('the approval after it', () => viewOf(id).dialog?.permission != null)
  const ask = viewOf(id).dialog!
  assert.deepEqual(ask.alternatives.map((o: { caption: string }) => o.caption), ['No', 'Yes'])
  assert.equal(ask.permission!.invocation, 'Agent(Count the trees)')
  assert.equal(viewOf(id).condition, 'your_turn')
  assert.equal(helperAsked.length, 0, 'nothing ran before the answer')
  assert.equal((await pick(id, 1)).status, 200)
  await until('the helper running', () => helperAsked.length > 0)
  await until('its turn over', () => viewOf(id).condition === 'resting' && viewOf(id).dialog == null)
  assert.equal(viewOf(id).askMode, 'auto', 'still in auto mode')

  // Staying is for that session alone: the next one shows its own page. Its approval refused, nothing runs.
  helperAsked.length = 0
  const next = await onThePage('the next session')
  assert.equal((await pick(next, 0)).status, 200)
  await until('its approval', () => viewOf(next).dialog?.permission != null)
  assert.equal((await pick(next, 0)).status, 200)
  await until('its turn over', () => viewOf(next).condition === 'resting' && viewOf(next).dialog == null)
  assert.equal(helperAsked.length, 0, 'refused, it never ran')
})
