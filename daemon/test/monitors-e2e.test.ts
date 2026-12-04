// A Monitor against a plain background shell, with the real Claude Code in a throwaway home against the
// fake provider: what the session says on the wire while its main agent rests, and that nothing is left
// holding it in Working when a Monitor runs out, its stream ends or its process dies (docs/PROTOCOL.md,
// "Background commands"). Nothing reaches a model or the owner's own Claude Code. Skipped where Claude
// Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { locateClaude, sleep } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const place = await throwaway('hn-mon-', { clean: true, quiet: true, ports: true, make: ['proj'], env: realClaude ? { CLAUDE_BIN: realClaude } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const proj = place.at('proj')

const { launchStub: startFake } = await import('./fake-provider/server.ts')
type CannedTurn = { blocks: Array<{ text: string } | { tool: string; input: Record<string, unknown> }>; outputTokens?: number; waitMs?: number }
// By session, told by its prompt: an event or a shell's end wakes a session while the next one starts, and takes no one else's reply.
const plans = new Map<string, CannedTurn[]>()
const replyFor = (body: object): CannedTurn => {
  const said = JSON.stringify((body as { messages?: unknown }).messages ?? '')
  for (const [prompt, replies] of plans) if (said.includes(prompt)) return replies.shift() ?? { blocks: [{ text: 'All done.' }], outputTokens: 30 }
  return { blocks: [{ text: 'All done.' }], outputTokens: 30 }
}
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // The main loop's requests come with tools; a title's or a suggestion's don't.
  script: (_sid, body) => (body.tools?.length && body.stream === true ? replyFor(body) : null),
})
useProvider(claudeDir, fake.url, { permissions: { allow: ['Bash(sleep:*)', 'Monitor'] } })
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const hooks = await import('../src/hooks.ts')
const agents = await import('../src/agents.ts')
const TOKEN = 'test-device-token-monitors-e2e-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })

const until = (what: string, check: () => unknown, ms = 45_000) => waitFor(what, check, { ms, every: 100 })
const call = daemon.call

const timers: NodeJS.Timeout[] = []
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  if (realClaude) await stopAgentDaemon(realClaude, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})

const viewOf = (id: string) => JSON.parse(JSON.stringify(hub.view(hub.getChat(id)!)))
async function start(prompt: string, blocks: CannedTurn['blocks']): Promise<string> {
  plans.set(prompt, [{ blocks, outputTokens: 40 }, { blocks: [{ text: 'Left it going.' }], outputTokens: 20 }])
  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt, askMode: 'default' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  await until('its terminal', () => termOf(id) != null)
  return id
}
const monitor = (description: string, command: string, more: object) => ({ tool: 'Monitor', input: { description, command, ...more } })
/** Its main agent has stopped and [ok] holds. */
const resting = (id: string, what: string, ok: (s: any) => boolean) => until(what, () => viewOf(id).condition === 'resting' && ok(viewOf(id)), 45_000)
const registryStatus = (id: string) => {
  const dir = join(claudeDir, 'sessions')
  for (const f of readdirSync(dir)) {
    try {
      const o = JSON.parse(readFileSync(join(dir, f), 'utf8'))
      if (o.sessionId === id) return { status: o.status as string, pid: o.pid as number }
    } catch {}
  }
  return null
}

test('real Claude Code: a Monitor against a plain shell', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 280_000 }, async () => {
  hooks.setupIntegration()
  settings.claudeAgents = false
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800), setInterval(agents.pollWorkers, 1000))

  // ── A plain shell: counted, and nothing holds the session ──
  const plain = await start('[Hypernova test] a plain shell', [{ tool: 'Bash', input: { command: 'sleep 90', description: 'Long sleep', run_in_background: true } }])
  await resting(plain, 'the shell at rest', (s) => s.shellsRunning === 1)
  assert.equal('monitorsRunning' in viewOf(plain), false)

  // ── A Monitor that runs out, its main agent at rest: told apart, and the registry isn't "busy" ──
  const timed = await start('[Hypernova test] a Monitor running out', [monitor('Watcher', 'sleep 90', { timeout_ms: 30_000, persistent: false })])
  await resting(timed, 'the Monitor at rest', (s) => s.monitorsRunning === 1)
  assert.equal(viewOf(timed).shellsRunning, 1)
  assert.equal(agents.listWorkers(timed).processes[0]!.category, 'monitor')
  // The daemon goes by this for "working": with a Monitor running it isn't, so the state stays idle. (From 2.1.329 the
  // registry says "shell" here, a moment after the turn's Stop, which can come first: so wait for it to leave "busy".)
  await until('the registry not busy', () => registryStatus(timed) !== null && registryStatus(timed)!.status !== 'busy', 10_000)
  assert.equal(viewOf(timed).condition, 'resting')
  await until('it runs out', () => !('monitorsRunning' in viewOf(timed)) && !('shellsRunning' in viewOf(timed)), 60_000)
  await until('its last turn', () => viewOf(timed).condition === 'resting', 30_000)

  // ── A Monitor whose stream ends ──
  const short = await start('[Hypernova test] a Monitor ending', [monitor('Short watcher', 'sleep 20; echo done', { timeout_ms: 60_000, persistent: false })])
  await resting(short, 'the Monitor at rest', (s) => s.monitorsRunning === 1)
  await until('its stream ends', () => !('monitorsRunning' in viewOf(short)), 60_000)
  assert.equal(agents.listWorkers(short).processes[0]!.progress, 'finished')

  // ── A persistent one: no time of its own, and it goes when its process dies, with no word ──
  const kept = await start('[Hypernova test] a persistent Monitor', [monitor('Kept watcher', 'sleep 90', { persistent: true })])
  await resting(kept, 'the Monitor at rest', (s) => s.monitorsRunning === 1)
  // Another turn ends well after it started: the Stop hook's list names it (as "monitor" from Claude Code 2.1.329, as
  // "shell" before), and it stays running and a Monitor (agents-shells CHANGE-1, 2026-11-19).
  await new Promise((r) => setTimeout(r, 3_000))
  // The second turn's request still holds the first prompt, so that prompt's used-up plan goes first.
  plans.delete('[Hypernova test] a persistent Monitor')
  plans.set('[Hypernova test] another turn', [{ blocks: [{ text: 'Second turn over.' }], outputTokens: 20 }])
  const sent = await call('POST', `/api/chats/${kept}/say`, { content: '[Hypernova test] another turn' })
  assert.equal(sent.status, 200, JSON.stringify(sent.json))
  // The stand-in provider has served the second turn's reply (its plan is used up), and the session is at rest again.
  await until('the second turn ends', () => plans.get('[Hypernova test] another turn')!.length === 0 && viewOf(kept).condition === 'resting', 45_000)
  await new Promise((r) => setTimeout(r, 3_000))
  assert.equal(viewOf(kept).monitorsRunning, 1, 'still one Monitor after the second turn')
  assert.equal(agents.listWorkers(kept).processes[0]!.progress, 'in_flight')
  assert.equal(agents.listWorkers(kept).processes[0]!.category, 'monitor')
  const proc = registryStatus(kept)!
  process.kill(proc.pid, 'SIGKILL')
  await until('its process gone', () => !('monitorsRunning' in viewOf(kept)) && !('shellsRunning' in viewOf(kept)), 30_000)
  assert.equal(agents.listWorkers(kept).processes[0]!.progress, 'unclear')
})
