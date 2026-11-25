// Terminal menus never carry a secret to the phone (docs/DECISIONS.md, "Terminal menus never carry a secret to the phone"), through the
// whole daemon in process: a shared terminal whose stand-in program draws a screen, the menu watch, the hub, the phone's REST and
// websocket, the daemon's log and the debug log. No Claude Code: the screens are 2.1.327's own recordings (fixtures/mcp-screens) and
// a permission dialog drawn as Claude Code draws one, so this runs on CI too. menu-secrets-e2e.test.ts does the same with the real one.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import WebSocket from 'ws'
import { addPhone, clearAgentEnv, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'
import { screenFile } from './played-mcp-term.ts'

const scratch = scratchDir('hn-menusecrets-')
clearAgentEnv()
const logs = join(scratch, 'logs')
const bin = join(scratch, 'bin')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'logs', 'bin', 'bin/scn', 'bin/rec']) mkdirSync(join(scratch, d), { recursive: true })
// The stand-in for Claude Code draws whatever its scenario file says (test/terms/sessions/fixtures/fake-agent.mjs).
const agent = join(bin, 'fake-agent.mjs')
writeFileSync(agent, `#!${process.execPath}\n` + readFileSync(join(import.meta.dirname, 'terms', 'sessions', 'fixtures', 'fake-agent.mjs'), 'utf8'))
chmodSync(agent, 0o755)
// Claude Code's own subcommands the server runs on the side (its version, for the snapshot) answer at once; a session is the stand-in.
const claude = join(bin, 'claude-stand-in.sh')
writeFileSync(claude, `#!/bin/sh\ncase "$1" in --session-id|--resume) exec ${JSON.stringify(agent)} "$@" ;; esac\necho "2.1.327 (Claude Code)"\n`)
chmodSync(claude, 0o755)
throwawayEnv(scratch, { HYPERNOVA_LOGS: logs, CLAUDE_CONFIG_DIR: join(scratch, 'claude'), CLAUDE_BIN: claude })
const { api: API } = await usePorts()

// The token the 2.1.327 fixtures hold (made up when they were recorded), and another made up for the dialog.
const PAGE_TOKEN = 'Xq7RmZp2LwT9cVb4NkHs8DjF1gYa6oUe3iEt5Qn0rWx'
const TOKEN = 'Wv3Nq8ZxL5tRk2HmP9cYb6FjD4sGa7Ue'
const SECRETS = [PAGE_TOKEN, TOKEN]

const hub = await import('../src/hub.ts')
const { addDevice } = await import('../src/store.ts')
const { setDebug, flushDebug, debugFile } = await import('../src/debug-log.ts')
const { createSharedSession, scanTerms, termOf, termScreen, watchMenus } = await import('../src/terms.ts')
const { startServers } = await import('../src/http.ts')
const PHONE = 'test-device-token-menu-secrets-in-process-0123'
addPhone(addDevice, PHONE, { name: 'Phone', model: 'P' })

// Generous: the menu watch and the holders are slow on a loaded machine.
const until = waiter({ ms: 60_000, every: 100 })
const scenario = (scn: Record<string, unknown>) => {
  const p = join(bin, 'scn', 'default.json')
  writeFileSync(p + '.tmp', JSON.stringify({ ...scn, n: Math.random() }))
  renameSync(p + '.tmp', p)
}
/** Every place in [v] whose string holds a secret, as a path. */
const pathsTo = (v: unknown, at = '$'): string[] => {
  if (typeof v === 'string') return SECRETS.some((s) => v.includes(s)) ? [at] : []
  if (Array.isArray(v)) return v.flatMap((x, i) => pathsTo(x, `${at}[${i}]`))
  if (v && typeof v === 'object') return Object.entries(v).flatMap(([k, x]) => pathsTo(x, `${at}.${k}`))
  return []
}

let frames: string[] = []
let ws: WebSocket | null = null
const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
let id = ''
before(async () => {
  setDebug(true, 1, 'test')
  closeServers = startServers()
  timers.push(setInterval(scanTerms, 300), setInterval(watchMenus, 200))
  ws = new WebSocket(`ws://127.0.0.1:${API}/api/live`, { headers: { authorization: `Bearer ${PHONE}`, protocol: '2' } })
  ws.on('message', (d) => frames.push(String(d)))
  await new Promise((ok, fail) => {
    ws!.once('open', ok)
    ws!.once('error', fail)
  })
  scenario({ screen: 'box' })
  id = createSharedSession({ cwd: proj, permissionMode: 'default' })
  await until('its terminal on the session', () => !!hub.getSession(id)?.tty && !!termOf(id))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  ws?.close()
  await closeServers?.()
  // Only the holders this test started, by their own pids.
  const terms = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  for (const f of existsSync(terms) ? readdirSync(terms) : []) {
    if (!f.endsWith('.json')) continue
    try {
      process.kill(JSON.parse(readFileSync(join(terms, f), 'utf8')).pid, 'SIGKILL')
    } catch {}
  }
  rmSync(scratch, { recursive: true, force: true })
})

/** Where a secret is on the phone's side and in the logs: each place, with the paths in its JSON. */
const where = async (): Promise<Record<string, string[]>> => {
  await flushDebug()
  const snap = await fetch(`http://127.0.0.1:${API}/api/overview`, { headers: { authorization: `Bearer ${PHONE}`, protocol: '2' } })
  const out: Record<string, string[]> = {
    'hub session record': pathsTo(JSON.parse(JSON.stringify(hub.getSession(id) ?? null))),
    'REST /api/overview': pathsTo(await snap.json()),
    websocket: frames.flatMap((f, i) => pathsTo(JSON.parse(f), `frame${i}`)),
    'daemon.log': readFileSync(join(logs, 'daemon.log'), 'utf8').split('\n').filter((l) => SECRETS.some((s) => l.includes(s))),
    'debug.log': (existsSync(debugFile()) ? readFileSync(debugFile(), 'utf8') : '').split('\n').filter((l) => SECRETS.some((s) => l.includes(s))),
  }
  for (const k of Object.keys(out)) if (out[k]!.length === 0) delete out[k]
  return out
}
const shows = async (words: string) => until(`the screen to show ${words}`, async () => ((await termScreen(termOf(id)!))?.text ?? '').includes(words))

test('a person’s own /mcp: neither its list nor a server’s page (its command line and --token) is offered or reaches the phone or a log', async () => {
  for (const f of ['v327-list-one', 'v327-list', 'v327-page-connected', 'v327-page-failed', 'v327-tools']) {
    frames = []
    scenario({ screen: 'lines', lines: screenFile(f).split('\n') })
    await shows(f.startsWith('v327-list') ? 'MCP servers' : f === 'v327-tools' ? 'Tools for tiny' : 'Status:')
    // Several looks of the watch.
    await sleep(1200)
    assert.equal(hub.getSession(id)?.dialog ?? null, null, `${f}: /mcp isn’t offered to the phones`)
    assert.deepEqual(await where(), {}, `${f}: a secret reached the phone or a log`)
  }
  scenario({ screen: 'box' })
  await until('no menu', () => !hub.getSession(id)?.dialog)
})

test('Claude Code’s own permission dialog: its command whole, as an approval’s; its words and choices masked; no log', async () => {
  frames = []
  const command = `curl -s -H "Authorization: Bearer ${TOKEN}" http://127.0.0.1:9/x`
  scenario({
    screen: 'menu',
    menu: {
      title: 'Bash command',
      body: [`Check the page with token ${TOKEN}`],
      command,
      question: 'Do you want to proceed?',
      options: [{ label: 'Yes' }, { label: `Yes, and don’t ask again for: curl --token ${TOKEN} *` }, { label: 'No' }],
      footer: 'Esc to cancel · Tab to amend',
    },
  })
  await until('the dialog on the session', () => !!hub.getSession(id)?.dialog?.permission)
  await sleep(800)
  const menu = hub.getSession(id)!.dialog!
  assert.equal(menu.permission!.invocation, command, 'the command whole, exactly as it will run')
  assert.equal(menu.heading, 'Bash command')
  assert.deepEqual(menu.mainText, ['Check the page with token •••', 'Do you want to proceed?'])
  assert.deepEqual(menu.alternatives.map((o) => o.caption), ['Yes', 'Yes, and don’t ask again for: curl --token ••• *', 'No'])
  const found = await where()
  for (const [place, paths] of Object.entries(found)) {
    assert.ok(place !== 'daemon.log' && place !== 'debug.log', `a secret reached the ${place}: ${paths.join(' | ')}`)
    for (const p of paths) assert.match(p, /\.dialog\.permission\.invocation$/, `a secret reached ${place} at ${p}`)
  }
  assert.ok(found.websocket?.length, 'the dialog reached the phone')
})

test('a question’s choices: what looks secret is masked, the rest as Claude Code drew it', async () => {
  frames = []
  scenario({
    screen: 'menu',
    menu: {
      title: 'Which key should the deploy use?',
      body: [],
      options: [{ label: 'The staging key', detail: `api_key=${TOKEN}` }, { label: 'None' }],
      footer: 'Enter to select · Esc to cancel',
    },
  })
  await until('the menu on the session', () => hub.getSession(id)?.dialog?.heading === 'Which key should the deploy use?')
  await sleep(800)
  const menu = hub.getSession(id)!.dialog!
  assert.deepEqual(menu.alternatives.map((o) => [o.caption, o.subline]), [['The staging key', 'api_key=•••'], ['None', null]])
  assert.deepEqual(await where(), {})
})
