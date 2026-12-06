// A terminal's menu answered from the phone, end to end in process (the wire rename, batch T2, 2026-11-25): a shared
// terminal whose stand-in program draws the menu, the menu watch, the phone's overview and its dialog route. The
// bodies are word for word what the app's HubCalls.kt sends (answerMenu, answerMenuFrom), and the dialog is read
// with the names the app's WireRecords.kt reads, the footer's second way to pick (`alternate`) included. Before this,
// every tap was refused as moved: the routes handed the terminals piece a pick in names it no longer read.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { endRecorded, pairedDaemon, standInClaude, throwaway, until as waitFor } from './helpers/kit.ts'

const place = await throwaway('hn-menuanswer-', { clean: true, quiet: true, ports: true, make: ['proj', 'logs', 'bin/scn', 'bin/rec'] })
const bin = place.at('bin')
const proj = place.at('proj')
// The stand-in for Claude Code draws whatever its scenario file says, and records the keys and picks it gets.
const agent = join(bin, 'fake-agent.mjs')
writeFileSync(agent, `#!${process.execPath}\n` + readFileSync(join(import.meta.dirname, 'terms', 'sessions', 'fixtures', 'fake-agent.mjs'), 'utf8'))
chmodSync(agent, 0o755)
standInClaude(place, { name: 'bin/claude-stand-in.sh', script: `#!/bin/sh\ncase "$1" in --session-id|--resume) exec ${JSON.stringify(agent)} "$@" ;; esac\necho "2.1.332 (Claude Code)"\n` })

const hub = await import('../src/hub.ts')
const { createSharedChat: createSharedSession, scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const PHONE = 'test-device-token-menu-answer-in-process-0123456'
const daemon = await pairedDaemon({ start: 'later', token: PHONE, phone: { model: 'P' } })

const until = (what: string, check: () => unknown, ms = 60_000) => waitFor(what, check, { ms, every: 100 })
const call = daemon.call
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
let id = ''
before(async () => {
  await daemon.open()
  timers.push(setInterval(scanTerms, 300), setInterval(watchMenus, 200))
  scenario({ screen: 'box' })
  id = createSharedSession({ cwd: proj, permissionMode: 'default' })
  await until('its terminal on the session', () => !!hub.getChat(id)?.tty && !!termOf(id))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  // Only the holders this test started, by their own pids.
  endRecorded([join(process.env.HYPERNOVA_SUPPORT!, 'terms')])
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
