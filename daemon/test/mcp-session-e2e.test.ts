// One session's MCP servers, through the phone's routes, with the real Claude Code in a throwaway home against the fake provider and a tiny real
// server that notes each start: a shared terminal, a `claude agents` job and an SDK session, at rest and in a turn. What's measured here is whether
// an action reached that session's own process, not what it answered. Nothing reaches a model. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''
const scratch = scratchDir('hn-mcps-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
const work = join(scratch, 'server')
const logs = join(scratch, 'logs')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'server', 'logs']) mkdirSync(join(scratch, d))
throwawayEnv(scratch, { HYPERNOVA_LOGS: logs, CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: bin } : {}) })
const { api: API } = await usePorts()

const SECRET = 'PLANTEDsessionMcpSecret0123456789abcdefABCDEF'
const MARKS = join(work, 'marks.log')
const SERVER = join(work, 'tiny.mjs')
writeFileSync(SERVER, `
import { appendFileSync, existsSync } from 'node:fs'
import { createInterface } from 'node:readline'
const label = process.argv[2]
const mark = (w) => appendFileSync(${JSON.stringify(MARKS)}, JSON.stringify({ label, pid: process.pid, ppid: process.ppid, w }) + '\\n')
if (existsSync(${JSON.stringify(work)} + '/fail-' + label)) { mark('refused'); process.exit(3) }
mark('start')
const send = (o) => process.stdout.write(JSON.stringify(o) + '\\n')
const rl = createInterface({ input: process.stdin })
rl.on('line', (l) => {
  const m = JSON.parse(l)
  if (m.method === 'initialize') send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params.protocolVersion, capabilities: { tools: {} }, serverInfo: { name: label, version: '1.2.3' } } })
  else if (m.method === 'tools/list') send({ jsonrpc: '2.0', id: m.id, result: { tools: [{ name: 'echo', description: 'Says back.', annotations: { readOnlyHint: true }, inputSchema: { type: 'object', properties: {} } }, { name: 'wipe', annotations: { destructiveHint: true }, inputSchema: { type: 'object', properties: {} } }] } })
  else if (m.id !== undefined) send({ jsonrpc: '2.0', id: m.id, result: {} })
})
rl.on('close', () => process.exit(0))
`)
const srv = (label: string) => ({ type: 'stdio', command: process.execPath, args: [SERVER, label, '--token', SECRET], env: { API_TOKEN: SECRET } })
const marks = (): { label: string; pid: number; ppid: number; w: string }[] => (existsSync(MARKS) ? readFileSync(MARKS, 'utf8').trim().split('\n').filter(Boolean).map((l) => JSON.parse(l)) : [])
const alive = (pid: number) => {
  try {
    process.kill(pid, 0)
    return true
  } catch {
    return false
  }
}
/** The live copies of server [label] under process [parent]. */
const under = (label: string, parent: number) => marks().filter((m) => m.label === label && m.w === 'start' && m.ppid === parent && alive(m.pid)).map((m) => m.pid)

const { CANNED, launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake') })
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
const configFile = join(claudeDir, '.claude.json')
writeFileSync(configFile, JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true, mcpServers: { tiny: srv('tiny'), broken: srv('broken') } } } }))
writeFileSync(join(work, 'fail-broken'), '')
const offList = (): string[] => JSON.parse(readFileSync(configFile, 'utf8')).projects[proj].disabledMcpServers ?? []

const hub = await import('../src/hub.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { createAgentsSession, createSharedChat: createSharedSession, menusQuiet, pushKeys: pressKeys, scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const { createChat: createSession, deliverPrompt: sendPrompt } = await import('../src/runner.ts')
const TOKEN = 'test-device-token-session-mcp-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 45_000, every: 150 })
const call = async (method: string, path: string, body?: unknown) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', protocol: '2' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  const text = await r.text()
  assert.ok(!text.includes(SECRET), `a secret reached the phone from ${path}`)
  assert.ok(!text.includes(SERVER), `a server's command reached the phone from ${path}`)
  return { status: r.status, json: JSON.parse(text) as any }
}
const live = async (id: string, query = '') => {
  const r = await call('GET', `/api/chats/${id}/tool-servers/connected${query}`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  return r.json
}
const row = (reply: any, name: string) => reply.connections.find((s: any) => s.handle === name)
const act = async (id: string, action: string, name: string) => {
  const r = await call('POST', `/api/chats/${id}/tool-servers/connected`, { intent: action, handle: name })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  return r.json
}
const slow = (ms: number) => fetch(`${fake.url}/_fake/faults`, { method: 'POST', headers: { 'x-fake-token': fake.token, 'content-type': 'application/json' }, body: JSON.stringify({ kind: 'slow', times: 1, ms }) })
const transcript = (id: string) => {
  const p = hub.transcriptFile(hub.getChat(id)!.workFolder, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}
const replied = (id: string, n = 1) => (transcript(id).match(new RegExp(CANNED, 'g')) ?? []).length >= n
const claudePid = (id: string) => hub.getChat(id)?.pid ?? 0

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(pollClaudeAgents, 1000), setInterval(scanTerms, 500), setInterval(watchMenus, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  if (realClaude) await new Promise((ok) => execFile(bin, ['daemon', 'stop', '--any'], { cwd: proj, timeout: 20_000 }, () => ok(null)))
  const terms = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  for (const dir of [terms, join(claudeDir, 'sessions')]) {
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

const clean = () => {
  // Between tests: nothing off in the folder.
  const c = JSON.parse(readFileSync(configFile, 'utf8'))
  c.projects[proj].disabledMcpServers = []
  writeFileSync(configFile, JSON.stringify(c))
}

test('a shared terminal: each action reaches its own process, Settings’ doesn’t, and a turn carries on', { skip, timeout: 240_000 }, async () => {
  clean()
  const id = createSharedSession({ cwd: proj, prompt: '[Hypernova test] a terminal' })
  await until('its first reply', () => replied(id))
  await until('its holder', () => !!termOf(id))
  await until('its process', () => claudePid(id) > 0)
  const pid = claudePid(id)
  await until('its server', () => under('tiny', pid).length === 1)
  const first = under('tiny', pid)[0]!

  // What the tab reads comes from this session, and goes to no phone as a menu.
  let reply: any
  const reading = live(id)
  let sawMenu = false
  const watch = setInterval(() => {
    if (hub.getChat(id)?.dialog) sawMenu = true
  }, 50)
  reply = await reading
  clearInterval(watch)
  assert.equal(sawMenu, false, 'the daemon’s own look at /mcp was offered to the phones as a question')
  assert.equal(menusQuiet.size, 0)
  assert.equal(reply.category, 'tty')
  assert.equal(reply.fromRunning, true)
  assert.equal(row(reply, 'tiny').standing, 'linked')
  assert.equal(row(reply, 'tiny').toolCount, 2)
  assert.equal(row(reply, 'tiny').connectVia, 'stdio')
  assert.deepEqual(row(reply, 'tiny').actions, ['reconnect', 'switch_off'])
  assert.equal(row(reply, 'broken').standing, 'broke')
  const { showsMcpDialog } = await import('../src/mcp-screen.ts')
  await until('the box', async () => !showsMcpDialog((await (await import('../src/terms.ts')).ttyScreen(termOf(id)!))?.text ?? ''))

  // Its tools, read off its own screen.
  const tools = (await call('GET', `/api/chats/${id}/tool-servers/connected/tool-list?handle=tiny`)).json
  assert.deepEqual(tools.functions.map((t: any) => t.handle), ['echo', 'wipe'])
  assert.equal(tools.functions[0].sideEffectFree, true)
  assert.equal(tools.functions[1].destructive, true)

  // Settings' reconnect runs a process of its own: this session's connection is the same one after it.
  const settingsReconnect = await call('POST', '/api/engines/tool-servers/relink', { engine: 'claude', handle: 'tiny', directory: reply.directory })
  assert.equal(settingsReconnect.status, 200, JSON.stringify(settingsReconnect.json))
  assert.deepEqual(under('tiny', pid), [first], 'Settings’ reconnect touched the session')

  // The tab's reaches it.
  const again = await act(id, 'reconnect', 'tiny')
  assert.equal(again.ending, 'finished', JSON.stringify(again))
  // 2.1.326 and older: "Successfully reconnected to tiny"; 2.1.327: "Reconnected to tiny".
  assert.match(again.spokenText, /^(?:Successfully reconnected|Reconnected) to tiny$/)
  await until('a new process', () => under('tiny', pid).length === 1 && under('tiny', pid)[0] !== first)
  assert.equal(again.connector.standing, 'linked')

  // Off: its process ends, the folder's list has it, and the state read back says so.
  const off = await act(id, 'switch_off', 'tiny')
  assert.equal(off.ending, 'finished', JSON.stringify(off))
  assert.equal(off.connector.standing, 'disabled')
  assert.deepEqual(off.connector.actions, ['switch_on'])
  await until('its process to end', () => under('tiny', pid).length === 0)
  assert.ok(offList().includes('tiny'))
  const on = await act(id, 'switch_on', 'tiny')
  assert.equal(on.ending, 'finished', JSON.stringify(on))
  await until('it to run again', () => under('tiny', pid).length === 1)
  assert.ok(!offList().includes('tiny'))

  // A failure says so: nothing to read as success.
  const failed = await act(id, 'reconnect', 'broken')
  assert.equal(failed.ending, 'broke', JSON.stringify(failed))
  assert.equal(failed.connector.standing, 'broke')

  // Turned off from elsewhere (as Settings' toggle does): this session keeps it, says so, and only the list changes back.
  const settingsToggle = await call('POST', '/api/engines/tool-servers/switch-on-off', { engine: 'claude', handle: 'tiny', directory: reply.directory, isOn: false })
  assert.equal(settingsToggle.status, 200, JSON.stringify(settingsToggle.json))
  assert.equal(under('tiny', pid).length, 1, 'Settings’ toggle touched the session')
  const offElsewhere = await live(id)
  assert.equal(row(offElsewhere, 'tiny').standing, 'linked')
  assert.equal(row(offElsewhere, 'tiny').offForNew, true)
  const tiny = under('tiny', pid)[0]
  const fixed = await act(id, 'switch_on', 'tiny')
  assert.equal(fixed.ending, 'new_chats', JSON.stringify(fixed))
  assert.ok(!offList().includes('tiny'))
  assert.deepEqual(under('tiny', pid), [tiny], 'only the list changed')

  // While Claude works: at once, beside the turn, which still finishes.
  const had = (transcript(id).match(new RegExp(CANNED, 'g')) ?? []).length
  await slow(20_000)
  const sent = await call('POST', `/api/chats/${id}/say`, { content: '[Hypernova test] a slow one' })
  assert.equal(sent.status, 200, JSON.stringify(sent.json))
  await until('the turn', () => transcript(id).includes('a slow one'))
  const inTurn = await live(id)
  assert.equal(row(inTurn, 'tiny').standing, 'linked')
  const before = under('tiny', pid)[0]
  const busy = await act(id, 'reconnect', 'tiny')
  assert.equal(busy.ending, 'finished', JSON.stringify(busy))
  await until('a new process', () => under('tiny', pid).length === 1 && under('tiny', pid)[0] !== before)
  await until('the turn’s reply', () => replied(id, had + 1), 60_000)
  assert.ok(!transcript(id).includes('Request interrupted'), 'closing the dialog stopped the turn')

  // Words in the box: nothing's typed over them.
  pressKeys(termOf(id)!, 'half a thought')
  await sleep(800)
  const typing = await live(id)
  assert.equal(typing.missedNote?.cause, 'unsent_text')
  assert.deepEqual(typing.connections, [])
  const refused = await call('POST', `/api/chats/${id}/tool-servers/connected`, { intent: 'reconnect', handle: 'tiny' })
  assert.equal(refused.status, 409)
  assert.equal(refused.json.refusal.cause, 'unsent_text')
  pressKeys(termOf(id)!, '\x03')
  await sleep(800)

  // Nothing secret in what the daemon wrote down either.
  for (const f of readdirSync(logs)) assert.ok(!readFileSync(join(logs, f), 'utf8').includes(SECRET), `a secret in ${f}`)
})

test('a `claude agents` job: through `claude attach`, on the job’s own process', { skip, timeout: 240_000 }, async () => {
  clean()
  settings.claudeAgents = true
  const id = await createAgentsSession({ cwd: proj, prompt: '[Hypernova test] a job' })
  await until('its first reply', () => replied(id))
  await until('the daemon to know the job', () => hub.agentJobOf(id) != null)
  await until('its process', () => claudePid(id) > 0)
  const pid = claudePid(id)
  await until('its server', () => under('tiny', pid).length === 1)
  const first = under('tiny', pid)[0]!
  const reply = await live(id)
  assert.equal(reply.category, 'backgrounded')
  assert.equal(reply.fromRunning, true)
  assert.equal(row(reply, 'tiny').standing, 'linked')
  const again = await act(id, 'reconnect', 'tiny')
  assert.equal(again.ending, 'finished', JSON.stringify(again))
  await until('a new process under the job', () => under('tiny', pid).length === 1 && under('tiny', pid)[0] !== first)
  const off = await act(id, 'switch_off', 'tiny')
  assert.equal(off.ending, 'finished', JSON.stringify(off))
  await until('it to end', () => under('tiny', pid).length === 0)
  const on = await act(id, 'switch_on', 'tiny')
  assert.equal(on.ending, 'finished', JSON.stringify(on))
  settings.claudeAgents = false
})

test('an SDK session: at rest it says so; in a turn each action reaches that turn’s process', { skip, timeout: 240_000 }, async () => {
  clean()
  const id = createSession({ cwd: proj, title: '[Hypernova test] sdk' } as never)
  const idOf = typeof id === 'string' ? id : (id as { id: string }).id
  sendPrompt(idOf, '[Hypernova test] a turn')
  await until('its reply', () => replied(idOf), 60_000)
  await until('the turn to end', async () => (await live(idOf)).category === 'remainder')

  const rest = await live(idOf)
  assert.equal(rest.fromRunning, false)
  assert.deepEqual(row(rest, 'tiny').actions, ['switch_off'])
  const refused = await call('POST', `/api/chats/${idOf}/tool-servers/connected`, { intent: 'reconnect', handle: 'tiny' })
  assert.equal(refused.status, 409)
  assert.equal(refused.json.refusal.cause, 'not_here')
  const off = await act(idOf, 'switch_off', 'tiny')
  assert.equal(off.ending, 'following_round', JSON.stringify(off))
  assert.ok(offList().includes('tiny'))
  const on = await act(idOf, 'switch_on', 'tiny')
  assert.equal(on.ending, 'following_round')

  await slow(25_000)
  const had = (transcript(idOf).match(new RegExp(CANNED, 'g')) ?? []).length
  sendPrompt(idOf, '[Hypernova test] a slow turn')
  await until('the turn’s process', async () => (await live(idOf)).category === 'round', 20_000)
  await until('its server', () => marks().filter((m) => m.label === 'tiny' && m.w === 'start' && alive(m.pid)).length >= 1)
  const inTurn = await live(idOf)
  assert.equal(inTurn.fromRunning, true)
  assert.equal(row(inTurn, 'tiny').standing, 'linked')
  const pids = marks().filter((m) => m.label === 'tiny' && m.w === 'start' && alive(m.pid)).map((m) => m.pid)
  const again = await act(idOf, 'reconnect', 'tiny')
  assert.equal(again.ending, 'finished', JSON.stringify(again))
  const bad = await act(idOf, 'reconnect', 'broken')
  assert.equal(bad.ending, 'broke', JSON.stringify(bad))
  assert.ok(marks().some((m) => m.label === 'tiny' && m.w === 'start' && !pids.includes(m.pid)), 'a new process for it')
  const turnedOff = await act(idOf, 'switch_off', 'tiny')
  assert.equal(turnedOff.ending, 'finished', JSON.stringify(turnedOff))
  assert.equal(turnedOff.connector.standing, 'disabled')
  await act(idOf, 'switch_on', 'tiny')
  await until('its reply', () => replied(idOf, had + 1), 60_000)
})

test('what nothing here reaches: a session gone, an unknown one', { skip, timeout: 60_000 }, async () => {
  assert.equal((await call('GET', '/api/chats/no-such-session/tool-servers/connected')).status, 404)
  assert.equal((await call('POST', '/api/chats/no-such-session/tool-servers/connected', { intent: 'reconnect', handle: 'tiny' })).status, 404)
  const noAuth = await fetch(`http://127.0.0.1:${API}/api/chats/x/tool-servers/connected`, { headers: { protocol: '2' } })
  assert.equal(noAuth.status, 401)
})
