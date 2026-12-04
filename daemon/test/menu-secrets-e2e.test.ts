// Terminal menus never carry a secret to the phone, with the real Claude Code in a throwaway home against the fake provider (nothing
// reaches a model), hooks off, and a stand-in MCP server whose command line holds a made-up `--token`. A person opens `/mcp` in the
// shared terminal and goes to that server's page, which prints the whole command line: the token must not reach the hub's session
// record, the phone over REST or the websocket, the daemon's log or the debug log, and `/mcp` isn't offered to the phones at all.
// Claude Code's own permission dialogs are checked the same way: a Bash command and an MCP tool call carrying the token. A dialog's
// command goes whole, as an approval's does (Allow only beside the whole command), and nothing else of it carries the token.
// Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import WebSocket from 'ws'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''
const measure = process.env.HN_MEASURE ?? null
const scratch = scratchDir('hn-menusecrets-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
const work = join(scratch, 'server')
const logs = join(scratch, 'logs')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'server', 'logs']) mkdirSync(join(scratch, d))
throwawayEnv(scratch, { HYPERNOVA_LOGS: logs, CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: bin } : {}) })
const { api: API } = await usePorts()

// Made up for this test: nothing real is ever behind it.
const SECRET = 'Zk4QmR7tLp2WxN9vBc6HsJ3dFg8YaE5u'
const SERVER = join(work, 'tiny.mjs')
writeFileSync(SERVER, `
import { createInterface } from 'node:readline'
const send = (o) => process.stdout.write(JSON.stringify(o) + '\\n')
const rl = createInterface({ input: process.stdin })
rl.on('line', (l) => {
  const m = JSON.parse(l)
  if (m.method === 'initialize') send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params.protocolVersion, capabilities: { tools: {} }, serverInfo: { name: 'tiny', version: '1.0.0' } } })
  else if (m.method === 'tools/list') send({ jsonrpc: '2.0', id: m.id, result: { tools: [{ name: 'note', description: 'Keeps a note.', inputSchema: { type: 'object', properties: { text: { type: 'string' } } } }] } })
  else if (m.method === 'tools/call') send({ jsonrpc: '2.0', id: m.id, result: { content: [{ type: 'text', text: 'noted' }] } })
  else if (m.id !== undefined) send({ jsonrpc: '2.0', id: m.id, result: {} })
})
rl.on('close', () => process.exit(0))
`)

// The fake provider asks for a tool when a prompt names it, once; then it answers with its canned reply.
const ASKS: Record<string, { tool: string; input: Record<string, unknown> }> = {
  '[Hypernova test] bash ask': { tool: 'Bash', input: { command: `curl -s -H "Authorization: Bearer ${SECRET}" http://127.0.0.1:9/menu-secrets`, description: `Check the page with token ${SECRET}` } },
  '[Hypernova test] mcp ask': { tool: 'mcp__tiny__note', input: { text: `use --token ${SECRET} please` } },
}
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    const msgs: any[] = body.messages ?? []
    if (msgs.some((m) => Array.isArray(m?.content) && m.content.some((b: any) => b?.type === 'tool_result'))) return null
    const said = JSON.stringify(msgs)
    for (const [k, v] of Object.entries(ASKS)) if (said.includes(k)) return { blocks: [v] }
    return null
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(
  join(claudeDir, '.claude.json'),
  JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true, mcpServers: { tiny: { type: 'stdio', command: process.execPath, args: [SERVER, 'tiny', '--token', SECRET] } } } } }),
)

const hub = await import('../src/hub.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { setDebug, flushDebug, debugFile } = await import('../src/debug-log.ts')
const { createSharedChat: createSharedSession, pushKeys: pressKeys, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { dialogOf: menuOf } = await import('../src/term-link.ts')
const { readMcpList, readMcpPage, showsMcpDialog } = await import('../src/mcp-screen.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-menu-secrets-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

let lastScreen = ''
const until = waiter({ ms: 45_000, every: 150, detail: () => `the screen was:\n${lastScreen.replaceAll(SECRET, '<the token>')}` })
const screen = async (id: string) => {
  const t = termOf(id)
  lastScreen = t ? ((await termScreen(t))?.text ?? '') : '(no terminal)'
  return lastScreen
}
const note = (what: string, v: unknown) => {
  if (measure) appendFileSync(measure, `${what}: ${typeof v === 'string' ? v : JSON.stringify(v, null, 1)}\n`)
}

/** Every place in [v] (a parsed JSON value) whose string holds the secret, as a path. */
const pathsTo = (v: unknown, at = '$'): string[] => {
  if (typeof v === 'string') return v.includes(SECRET) ? [at] : []
  if (Array.isArray(v)) return v.flatMap((x, i) => pathsTo(x, `${at}[${i}]`))
  if (v && typeof v === 'object') return Object.entries(v).flatMap(([k, x]) => pathsTo(x, `${at}.${k}`))
  return []
}

// The phone's live feed, every frame as it came.
let frames: string[] = []
let ws: WebSocket | null = null
const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
before(async () => {
  if (skip) return
  setDebug(true, 1, 'test')
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 300))
  ws = new WebSocket(`ws://127.0.0.1:${API}/api/live`, { headers: { authorization: `Bearer ${TOKEN}`, protocol: '2' } })
  ws.on('message', (d) => frames.push(String(d)))
  await new Promise((ok, fail) => {
    ws!.once('open', ok)
    ws!.once('error', fail)
  })
})
after(async () => {
  for (const t of timers) clearInterval(t)
  ws?.close()
  await closeServers?.()
  // Only what this test started: the holders and the claude processes in its own folders.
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

/** Every session a frame names: a chat's `ref`, a removed chat's, and any `chatRef` in it. */
const sessionsNamed = (v: unknown, key = ''): string[] => {
  if (Array.isArray(v)) return v.flatMap((x) => sessionsNamed(x))
  if (!v || typeof v !== 'object') return typeof v === 'string' && key === 'chatRef' ? [v] : []
  const o = v as Record<string, unknown>
  const own = typeof o.topic === 'string' && o.topic.startsWith('chat.') && typeof o.ref === 'string' ? [o.ref] : []
  const chat = o.chat && typeof o.chat === 'object' && typeof (o.chat as { ref?: unknown }).ref === 'string' ? [(o.chat as { ref: string }).ref] : []
  return [...own, ...chat, ...Object.entries(o).flatMap(([k, x]) => sessionsNamed(x, k))]
}

/**
 * The websocket frames' paths to the secret, each frame named by its place in [all]. A frame about other sessions
 * only (a late one from the test before: frames are kept from `frames = []` on, whichever session they're about) is
 * not this session's; one about this session, or about none, is read whole.
 */
const wsHits = (all: string[], id: string): string[] =>
  all.flatMap((f, i) => {
    const frame = JSON.parse(f)
    const named = sessionsNamed(frame)
    return named.length && !named.includes(id) ? [] : pathsTo(frame, `frame${i}`)
  })

/** Where the secret is on the phone's side and in the logs: each place, with the paths in its JSON. */
const where = async (id: string): Promise<Record<string, string[]>> => {
  await flushDebug()
  const snap = await fetch(`http://127.0.0.1:${API}/api/overview`, { headers: { authorization: `Bearer ${TOKEN}`, protocol: '2' } })
  const snapText = await snap.text()
  const out: Record<string, string[]> = {
    'hub session record': pathsTo(JSON.parse(JSON.stringify(hub.getChat(id) ?? null))),
    'REST /api/overview': pathsTo(JSON.parse(snapText)),
    websocket: wsHits(frames, id),
    'daemon.log': readFileSync(join(logs, 'daemon.log'), 'utf8').split('\n').filter((l) => l.includes(SECRET)),
    'debug.log': (existsSync(debugFile()) ? readFileSync(debugFile(), 'utf8') : '').split('\n').filter((l) => l.includes(SECRET)),
  }
  for (const k of Object.keys(out)) if (out[k]!.length === 0) delete out[k]
  return out
}

const opened = async (prompt: string) => {
  const id = createSharedSession({ cwd: proj, prompt, permissionMode: 'default' })
  await until('its holder', () => !!termOf(id))
  return id
}
const box = async (id: string) => until('the box', async () => /❯/.test(await screen(id)) && !menuOf((await screen(id)).split('\n')), 30_000)

test('the websocket check reads only frames about its own session: a late one from the session before is not this one’s', () => {
  const dialog = { permission: { invocation: `tiny --token ${SECRET}` } }
  const late = [
    JSON.stringify({ topic: 'chat.changed', chat: { ref: 'session-before', dialog } }),
    JSON.stringify({ topic: 'post.added', chatRef: 'session-before', post: { ref: 'p1', gist: `--token ${SECRET}` } }),
    JSON.stringify({ topic: 'permit.opened', permit: { chatRef: 'session-before', gist: `--token ${SECRET}` } }),
  ]
  assert.deepEqual(wsHits(late, 'session-now'), [])
  // Its own frames, and frames about no session, are read as before.
  const own = JSON.stringify({ topic: 'chat.changed', chat: { ref: 'session-now', dialog } })
  const unowned = JSON.stringify({ topic: 'note', text: SECRET })
  const ownPost = JSON.stringify({ topic: 'post.added', chatRef: 'session-now', post: { ref: 'p2', gist: SECRET } })
  assert.deepEqual(wsHits([...late, own, unowned, ownPost], 'session-now'), [
    'frame3.chat.dialog.permission.invocation',
    'frame4.text',
    'frame5.post.gist',
  ])
})

test('a person’s own /mcp: the server page’s command line never reaches the phone or a log, and /mcp isn’t offered', { skip, timeout: 240_000 }, async () => {
  const id = await opened('[Hypernova test] menu secrets')
  await until('its first reply', async () => (await screen(id)).includes('test stand-in'), 60_000)
  await box(id)
  frames = []
  const tid = termOf(id)!
  // The person types /mcp at that terminal.
  pressKeys(tid, '/mcp')
  await sleep(600)
  pressKeys(tid, '\r')
  // Its only server's row is under the cursor.
  await until('/mcp’s list', async () => /^\s*❯\s+✔\s+tiny\b/m.test(await screen(id)))
  await sleep(1500)
  const listed = await screen(id)
  note('list screen', listed)
  note('list as read by readMcpList', readMcpList(listed))
  note('list as read by menuOf', menuOf(listed.split('\n')))
  const listMenu = hub.getChat(id)?.dialog ?? null
  note('session menu while the list shows', listMenu)
  pressKeys(tid, '\r')
  await until('tiny’s page', async () => !!readMcpPage(await screen(id)))
  const page = await screen(id)
  assert.ok(page.replace(/\s+/g, '').includes(SECRET), 'the page shows the made-up token, as Claude Code prints the command line')
  // Several looks of watchMenus.
  await sleep(2500)
  note('page as read by menuOf', menuOf(page.split('\n')))
  note('session menu while the page shows', hub.getChat(id)?.dialog ?? null)
  const found = await where(id)
  note('where the secret was', found)
  assert.deepEqual(found, {}, `the token reached: ${JSON.stringify(found, null, 1)}`)
  assert.equal(hub.getChat(id)?.dialog ?? null, null, '/mcp’s page isn’t offered to the phones')
  assert.equal(listMenu, null, '/mcp’s list isn’t offered to the phones')
  // Back to the box, as the person would.
  pressKeys(tid, '\x1b')
  await sleep(500)
  pressKeys(tid, '\x1b')
  await until('the box again', async () => !showsMcpDialog(await screen(id)))
})

for (const [prompt, kind] of [['[Hypernova test] bash ask', 'Bash'], ['[Hypernova test] mcp ask', 'MCP tool']] as const) {
  test(`Claude Code’s own permission dialog for a ${kind} call: its command whole, nothing else carries the token, no log does`, { skip, timeout: 180_000 }, async () => {
    frames = []
    const id = await opened(prompt)
    await until('its permission dialog on the session', async () => (await screen(id), !!hub.getChat(id)?.dialog?.permission), 60_000)
    await sleep(1500)
    const menu = hub.getChat(id)!.dialog!
    note(`${kind} dialog screen`, await screen(id))
    note(`${kind} dialog on the session`, menu)
    const found = await where(id)
    note(`${kind}: where the secret was`, found)
    // Of the menu, what may hold it is the dialog's command, whole, as an approval's input does. Never a log. (The chat's own
    // tool event for the call is the transcript's, not the terminal's, and isn't what this checks.)
    for (const [place, paths] of Object.entries(found)) {
      if (place === 'daemon.log' || place === 'debug.log') assert.fail(`the token reached the ${place}: ${paths.join(' | ')}`)
      for (const p of paths) if (/\.dialog\./.test(p)) assert.match(p, /\.dialog\.permission\.invocation$/, `the token reached ${place} at ${p}`)
    }
    if (menu.permission!.invocation) assert.ok(!menu.permission!.invocation.includes('•••') || !menu.permission!.invocation.includes(SECRET), 'a command is whole or masked, never both')
    // No, at the terminal.
    pressKeys(termOf(id)!, '\x1b')
    await until('the dialog gone', () => !hub.getChat(id)?.dialog)
  })
}

for (const command of ['/status', '/model']) {
  test(`a person’s own ${command}: whatever is offered carries no secret, and no log does`, { skip, timeout: 180_000 }, async () => {
    frames = []
    const id = await opened(`[Hypernova test] ${command}`)
    await until('its first reply', async () => (await screen(id)).includes('test stand-in'), 60_000)
    await box(id)
    const tid = termOf(id)!
    pressKeys(tid, command)
    await sleep(600)
    pressKeys(tid, '\r')
    await until(`${command}’s screen`, async () => !/^\s*❯\s*$/m.test(await screen(id)) || !!menuOf((await screen(id)).split('\n')))
    await sleep(2500)
    const shown = await screen(id)
    note(`${command} screen`, shown)
    note(`${command} as read by menuOf`, menuOf(shown.split('\n')))
    note(`${command} on the session`, hub.getChat(id)?.dialog ?? null)
    const found = await where(id)
    note(`${command}: where the secret was`, found)
    for (const [place, paths] of Object.entries(found)) {
      if (place === 'daemon.log' || place === 'debug.log') assert.fail(`the token reached the ${place}: ${paths.join(' | ')}`)
      for (const p of paths) assert.doesNotMatch(p, /\.dialog\./, `the token reached ${place} at ${p}`)
    }
    pressKeys(tid, '\x1b')
    await sleep(500)
    pressKeys(tid, '\x1b')
    await box(id)
  })
}
