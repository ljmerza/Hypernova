// Sessions on Default restarted on what Default is now, with the real Claude Code in a throwaway home against the fake
// provider: a shared terminal and a `claude agents` job. One Claude Code is enough: sessions start on its own
// default, then the owner saves another as theirs, so Default is a new model as after an update. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { join } from 'node:path'
import { existsSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { locateClaude } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const claude = locateClaude()
const place = await throwaway('hn-fde-', { clean: true, quiet: true, ports: true, codex: 'codex', made: ['home', 'zdot', 'tmp', 'claude', 'proj'], env: claude ? { CLAUDE_BIN: claude } : {} })
const claudeDir = place.claude!, proj = place.at('proj')
const { launchStub } = await import('./fake-provider/server.ts')
const fake = await launchStub({ dir: join(place.dir, 'fake') })
trustFolders(claudeDir, [proj])
useProvider(claudeDir, fake.url)
const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const terms = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const daemon = await pairedDaemon({ start: 'later', token: 'test-device-token-follow-default-0123456789', phone: { model: 'P' } })
const QUIET = ['--settings', '{"disableAllHooks":true}']
const timers: NodeJS.Timeout[] = []
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  if (claude) await stopAgentDaemon(claude, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})
const until = (what: string, check: () => unknown, ms = 60_000) => waitFor(what, check, { ms, every: 100, detail: () => JSON.stringify(hub.listChats().map((s) => [s.condition, s.llm])) })
const settle = () => new Promise((done) => setTimeout(done, 1000))
const files = (d: string): string[] => (existsSync(d) ? readdirSync(d) : []).flatMap((f) => { const p = join(d, f); return statSync(p).isDirectory() ? files(p) : [p] })
/** The model of each reply in session [id]'s transcript. */
const replies = (id: string): string[] => files(join(claudeDir, 'projects')).filter((p) => p.endsWith(`${id}.jsonl`))
  .flatMap((p) => readFileSync(p, 'utf8').split('\n')).filter(Boolean).map((l) => JSON.parse(l)).filter((o) => o.type === 'assistant').map((o) => o.message.model)
/** The owner's own default in Claude Code's settings; null: none. */
function saveDefault(model: string | null): void {
  const f = join(claudeDir, 'settings.json')
  const o = JSON.parse(readFileSync(f, 'utf8'))
  if (model) o.model = model
  else delete o.model
  writeFileSync(f, JSON.stringify(o))
}
async function start(job: boolean, model?: string): Promise<string> {
  settings.claudeAgents = job
  const o = { cwd: proj, prompt: '[Hypernova test] a start', extraArgs: QUIET, ...(model ? { model } : {}) }
  const id = job ? await terms.createAgentsSession(o) : terms.createSharedChat(o)
  if (job) await until('the list to have it', () => hub.agentJobOf(id) != null)
  await until('its reply', () => hub.view(hub.getChat(id)!).condition === 'resting' && replies(id).length > 0)
  return id
}
async function restart(id: string): Promise<void> {
  const r = await daemon.call('POST', `/api/chats/${id}/reboot`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
}
async function say(id: string): Promise<string> {
  const n = replies(id).length
  const r = await daemon.call('POST', `/api/chats/${id}/say`, { content: 'again' })
  assert.ok(r.status < 300, JSON.stringify(r.json))
  await until('a reply', () => replies(id).length > n)
  return replies(id).at(-1)!
}

test('real Claude Code: a restarted session on Default moves to what Default is now, a terminal and a job; one with a model stays, and all stay with the setting off', { skip: claude ? false : 'Claude Code isn’t installed here', timeout: 300_000 }, async () => {
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(terms.scanTtys, 500), setInterval(terms.watchDialogs, 500), setInterval(pollClaudeAgents, 1000))
  const off = await start(false), term = await start(false), picked = await start(false, 'haiku'), job = await start(true), pickedJob = await start(true, 'haiku')
  for (const id of [off, term, job]) assert.doesNotMatch(replies(id)[0]!, /sonnet/)
  saveDefault('sonnet')

  await restart(off)
  await settle()
  assert.doesNotMatch(await say(off), /sonnet/, 'off: as Claude Code resumes it')

  assert.equal((await daemon.call('PUT', '/api/engines/claude/follow-default', { isOn: true })).status, 200)
  for (const id of [term, picked, job, pickedJob]) await restart(id)
  await until('the job’s switch', () => /sonnet/i.test(hub.getChat(job)!.llm ?? ''))
  await settle()
  assert.match(await say(term), /sonnet/, 'the terminal moved')
  assert.match(await say(job), /sonnet/, 'the job moved')
  assert.match(await say(picked), /haiku/)
  assert.match(await say(pickedJob), /haiku/)
  assert.equal(JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8')).model, 'sonnet', 'the owner’s default is as they left it')
})
