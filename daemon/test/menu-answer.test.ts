// A terminal's menu answered from the phone, end to end in process (the wire rename, batch T2, 2026-11-25): a shared
// terminal whose stand-in program draws the menu, the menu watch, the phone's overview and its dialog route. The
// bodies are word for word what the app's HubCalls.kt sends (answerMenu, answerMenuFrom), and the dialog is read
// with the names the app's Protocol.kt reads, the footer's second way to pick (`alternate`) included. Before this,
// every tap was refused as moved: the routes handed the terminals piece a pick in names it no longer read.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, callDaemon, clearAgentEnv, scratchDir, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const scratch = scratchDir('hn-menuanswer-')
clearAgentEnv()
const bin = join(scratch, 'bin')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'logs', 'bin', 'bin/scn', 'bin/rec']) mkdirSync(join(scratch, d), { recursive: true })
// The stand-in for Claude Code draws whatever its scenario file says, and records the keys and picks it gets.
const agent = join(bin, 'fake-agent.mjs')
writeFileSync(agent, `#!${process.execPath}\n` + readFileSync(join(import.meta.dirname, 'terms', 'sessions', 'fixtures', 'fake-agent.mjs'), 'utf8'))
chmodSync(agent, 0o755)
const claude = join(bin, 'claude-stand-in.sh')
writeFileSync(claude, `#!/bin/sh\ncase "$1" in --session-id|--resume) exec ${JSON.stringify(agent)} "$@" ;; esac\necho "2.1.332 (Claude Code)"\n`)
chmodSync(claude, 0o755)
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: join(scratch, 'claude'), CLAUDE_BIN: claude })
const { api: API } = await usePorts()

const hub = await import('../src/hub.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { createSharedChat: createSharedSession, scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const PHONE = 'test-device-token-menu-answer-in-process-0123456'
addPhone(addDevice, PHONE, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 60_000, every: 100 })
const call = (method: string, path: string, body?: unknown) => callDaemon(API, PHONE, method, path, body)
let n = 0
const scenario = (scn: Record<string, unknown>) => {
  const p = join(bin, 'scn', 'default.json')
  writeFileSync(p + '.tmp', JSON.stringify({ ...scn, n: ++n }))
  renameSync(p + '.tmp', p)
}
/** The picks the stand-in recorded, in order. */
const picks = (): string[] => {
  const f = join(bin, 'rec', `${termOf(id)}.json`)
  return existsSync(f) ? (JSON.parse(readFileSync(f, 'utf8')).picks as string[]) : []
}
/** The session's dialog as the phone's overview has it. */
const dialogOnPhone = async (): Promise<any> => ((await call('GET', '/api/overview')).json?.chats ?? []).find((c: { ref: string }) => c.ref === id)?.dialog ?? null

const MENU = {
  title: 'Save this answer?',
  body: [],
  options: [{ label: 'Yes' }, { label: 'No' }],
  footer: 'Enter to select · s to save for this session · Esc to cancel',
}

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
let id = ''
before(async () => {
  closeServers = startServers()
  timers.push(setInterval(scanTerms, 300), setInterval(watchMenus, 200))
  scenario({ screen: 'box' })
  id = createSharedSession({ cwd: proj, permissionMode: 'default' })
  await until('its terminal on the session', () => !!hub.getChat(id)?.tty && !!termOf(id))
})
after(async () => {
  for (const t of timers) clearInterval(t)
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

/** The menu drawn, and on the phone; its dialog as the phone reads it. */
async function shown(): Promise<any> {
  scenario({ screen: 'menu', menu: MENU })
  await until('the menu on the phone', async () => (await dialogOnPhone())?.heading === MENU.title)
  return dialogOnPhone()
}

test('the dialog reaches the phone in the names the app reads, its second way to pick included', async () => {
  const d = await shown()
  assert.deepEqual(d.alternatives.map((o: { caption: string }) => o.caption), ['Yes', 'No'])
  assert.equal(d.caret, 0)
  assert.equal(d.backOut, true)
  assert.deepEqual(d.alternate, { submitKey: 'select', field: 's', caption: 'save for this session' })
  assert.equal(typeof d.ref, 'string')
})

test('a tap as the app sends it (dialogRef, selection, alternate false) picks that option', async () => {
  const d = await shown()
  const before = picks().length
  const r = await call('POST', `/api/chats/${id}/dialog`, { dialogRef: d.ref, selection: 1, alternate: false })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the pick in the terminal', () => picks().length > before)
  assert.equal(picks().at(-1), 'pick 1')
})

test('the second way, as the app sends it (alternate true), presses the footer’s key', async () => {
  const d = await shown()
  const before = picks().length
  const r = await call('POST', `/api/chats/${id}/dialog`, { dialogRef: d.ref, selection: 0, alternate: true })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the key in the terminal', () => picks().length > before)
  assert.equal(picks().at(-1), 'key s')
})

test('backing out, as the app sends it (dialogRef, backOut), presses Esc', async () => {
  const d = await shown()
  const before = picks().length
  const r = await call('POST', `/api/chats/${id}/dialog`, { dialogRef: d.ref, backOut: true })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('Esc in the terminal', () => picks().length > before)
  assert.equal(picks().at(-1), 'esc')
})

test('a notification’s answer, as the app sends it (with the showing’s appearTime), picks that option', async () => {
  const d = await shown()
  assert.equal(typeof d.appearTime, 'number')
  const before = picks().length
  const r = await call('POST', `/api/chats/${id}/dialog`, { dialogRef: d.ref, selection: 0, alternate: false, appearTime: d.appearTime })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the pick in the terminal', () => picks().length > before)
  assert.equal(picks().at(-1), 'pick 0')
  // An older showing of the same words is refused: the menu was answered from a stale notification.
  const again = await shown()
  const stale = await call('POST', `/api/chats/${id}/dialog`, { dialogRef: again.ref, selection: 0, alternate: false, appearTime: again.appearTime - 60_000 })
  assert.equal(stale.status, 409, JSON.stringify(stale.json))
  assert.equal(stale.json.refusal.cause, 'dialog_closed')
})
