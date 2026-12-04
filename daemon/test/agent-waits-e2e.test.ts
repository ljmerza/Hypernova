// A background agent that ends its turn while its own background command runs, with the real Claude Code in a
// throwaway home against the fake provider. Claude Code counts that agent as alive: it tells the main agent the
// agent "is waiting on its own background work" and wakes the agent when the command ends. The daemon has to
// count it as running all that while (busyWorkerCount, the agent in_flight), its command under shells, and
// end it only when Claude Code says it's done. Nothing reaches a model or the owner's own Claude Code. Skipped
// where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { locateClaude, sleep } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const place = await throwaway('hn-waits-', { clean: true, quiet: true, ports: true, make: ['proj', 'seen'], env: realClaude ? { CLAUDE_BIN: realClaude } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const proj = place.at('proj')
const seen = place.at('seen')

const SHELL_SECONDS = 50
const T = '[Hypernova test] an agent waits on its own shell'
type CannedTurn = { blocks: Array<{ text: string } | { tool: string; input: Record<string, unknown> }>; outputTokens?: number }
const text = (m: any): string => (typeof m?.content === 'string' ? m.content : (m?.content ?? []).map((b: any) => (b.type === 'text' ? b.text : '')).join('\n'))
const results = (users: any[]) => users.flatMap((m: any) => (Array.isArray(m.content) ? m.content : [])).filter((b: any) => b.type === 'tool_result').length
/** The agent's turns: start a background command, end the turn, then finish once the command's news wakes it. */
const agentReply = (users: any[]): CannedTurn => {
  if (users.some((m) => text(m).includes('<task-notification>'))) return { blocks: [{ text: 'My shell finished.' }], outputTokens: 5 }
  if (results(users) === 0) return { blocks: [{ tool: 'Bash', input: { command: `sleep ${SHELL_SECONDS}`, description: 'Long sleep', run_in_background: true } }], outputTokens: 5 }
  return { blocks: [{ text: 'Waiting for my shell.' }], outputTokens: 5 }
}
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // The main loop's requests come with tools; a title's or a suggestion's don't.
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    if (text(users[0]).includes('AGENT-WAITS')) return agentReply(users)
    if (results(users) === 0) {
      return { blocks: [{ tool: 'Agent', input: { description: 'Shell waiter', prompt: 'AGENT-WAITS: start a shell and wait for it', subagent_type: 'general-purpose', run_in_background: true } }], outputTokens: 5 }
    }
    return { blocks: [{ text: 'Noted.' }], outputTokens: 5 }
  },
})
// Beside the daemon's own hooks, two that keep what Claude Code sends at a turn's end, to check what it says.
const keep = (name: string) => [{ hooks: [{ type: 'command', command: `cat >> ${join(seen, name)}; echo >> ${join(seen, name)}` }] }]
useProvider(claudeDir, fake.url, {
  permissions: { allow: ['Bash(sleep:*)', 'Agent'] },
  hooks: { SubagentStop: keep('subagent-stop.jsonl'), Stop: keep('stop.jsonl') },
})
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const hooks = await import('../src/hooks.ts')
const agents = await import('../src/agents.ts')
const TOKEN = 'test-device-token-agent-waits-e2e-0123456'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })

const call = daemon.call
let sid = ''
const viewOf = (id: string) => JSON.parse(JSON.stringify(hub.view(hub.getChat(id)!)))
const lines = (name: string): any[] => {
  const p = join(seen, name)
  if (!existsSync(p)) return []
  return readFileSync(p, 'utf8').split('\n').filter((l) => l.trim()).flatMap((l) => {
    try {
      return [JSON.parse(l)]
    } catch {
      return []
    }
  })
}
const state = () => {
  if (!sid) return 'no session yet'
  const v = viewOf(sid)
  const w = agents.listWorkers(sid)
  return JSON.stringify({ condition: v.condition, busyWorkerCount: v.busyWorkerCount, shellsRunning: v.shellsRunning, workers: w.workers.map((a) => [a.progress, a.busyWith]), processes: w.processes.map((p) => p.progress) })
}
const until = (what: string, check: () => unknown, ms = 60_000) => waitFor(what, check, { ms, every: 100, detail: state })

const timers: NodeJS.Timeout[] = []
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  if (realClaude) await stopAgentDaemon(realClaude, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})

test('real Claude Code: an agent that ends its turn while its own background command runs counts as running until it finishes', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 280_000 }, async () => {
  hooks.setupIntegration()
  settings.claudeAgents = false
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800), setInterval(agents.pollWorkers, 1000))

  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: T, askMode: 'default' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  sid = r.json.chat.ref as string
  await until('its terminal', () => termOf(sid) != null)
  const started = Date.now()

  // Its turn is over: SubagentStop came for it, and its command still runs.
  await until('the agent’s SubagentStop', () => lines('subagent-stop.jsonl').length > 0)
  const shell = () => agents.listWorkers(sid).processes[0]
  await until('its command listed', () => shell() !== undefined)
  const agentId = agents.listWorkers(sid).workers[0]!.ref
  // What the board goes by: the hook's list names its command as running (and the agent itself, as it does at its real end too).
  const first = lines('subagent-stop.jsonl')[0]
  assert.equal(first.agent_id, agentId)
  assert.deepEqual(first.background_tasks.map((t: any) => [t.id, t.type, t.status]).sort(), [[agentId, 'subagent', 'running'], [shell()!.ref, 'shell', 'running']].sort())

  // The main agent hears that it waits, takes a turn, and that turn's Stop lists its command but no longer the agent.
  const transcript = () => readFileSync(hub.getChat(sid)!.transcriptPath, 'utf8')
  await until('the main agent told it waits', () => transcript().includes('is waiting on its own background work'))
  await until('the main agent’s Stop after that', () => lines('stop.jsonl').some((s) => s.background_tasks?.some((t: any) => t.id === shell()!.ref)))
  const later = lines('stop.jsonl').find((s) => s.background_tasks?.some((t: any) => t.id === shell()!.ref))
  assert.deepEqual(later.background_tasks.map((t: any) => t.id), [shell()!.ref], 'the waiting agent isn’t in the main Stop’s list')
  await sleep(3_000)
  assert.ok(Date.now() - started < SHELL_SECONDS * 1000 - 5_000, 'the checks below ran while its command still ran')

  const waiting = agents.listWorkers(sid).workers
  assert.equal(waiting.length, 1, state())
  assert.equal(waiting[0]!.progress, 'in_flight', state())
  assert.equal(waiting[0]!.busyWith, 'Waiting for its background command', state())
  assert.equal(viewOf(sid).busyWorkerCount, 1, state())
  assert.equal(viewOf(sid).shellsRunning, 1, 'its command counts once, under shells')
  assert.equal(shell()!.progress, 'in_flight')

  // A look three hours on (the daemon's clock alone moves; Claude Code still has it waiting): before 2026-12-02 the
  // board's cap ended it here while Claude Code still showed it at work.
  const realNow = Date.now
  Date.now = () => realNow() + 3 * 60 * 60 * 1000
  try {
    agents.pollWorkers()
  } finally {
    Date.now = realNow
  }
  assert.equal(agents.listWorkers(sid).workers[0]!.progress, 'in_flight', state())
  assert.equal(viewOf(sid).busyWorkerCount, 1, state())

  // The command ends, Claude Code wakes the agent, and it finishes: done, and nothing counted any more.
  await until('the agent finished', () => agents.listWorkers(sid).workers[0]?.progress === 'finished', (SHELL_SECONDS + 60) * 1000)
  await until('nothing running', () => !viewOf(sid).busyWorkerCount && !('shellsRunning' in viewOf(sid)), 30_000)
  assert.equal(shell()!.progress, 'finished')
  assert.equal(agents.listWorkers(sid).workers[0]!.finalWords, 'My shell finished.')
})
