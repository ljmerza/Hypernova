// Claude Code's checklists answered through the phone's menu route, against the real Claude Code in a throwaway home with the fake
// provider (nothing reaches a model) and hooks off: "3 new MCP servers found in this project" for a folder whose .mcp.json names three
// stand-in servers (/bin/true, which does nothing), and AskUserQuestion's question with multiSelect. A tap on a row ticks or unticks
// it in the terminal and the session's menu shows the ticks read back off the screen; the submit item submits. What Claude Code then
// saved, or what the tool answered, is read back too. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync, realpathSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, locateClaude, waiter } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, throwaway, trustFolders, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''
const place = await throwaway('hn-checklist-', { clean: true, quiet: true, ports: true, make: ['logs', 'mcp', 'ask'], env: realClaude ? { CLAUDE_BIN: bin } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const API = place.api!

// The folder with three project servers nobody approved yet; another with none, for the question.
const mcpDir = join(scratch, 'mcp')
const askDir = join(scratch, 'ask')
writeFileSync(join(mcpDir, '.mcp.json'), JSON.stringify({ mcpServers: Object.fromEntries(['alpha', 'bravo', 'charlie'].map((n) => [n, { command: '/bin/true', args: [] }])) }))

// The fake provider asks one question with multiSelect, until it has the answer.
const QUESTION = { questions: [{ question: 'Which checks should run before release?', header: 'Checks', multiSelect: true, options: [{ label: 'Unit tests', description: 'The fast ones' }, { label: 'Screenshots', description: 'Compare every picture' }, { label: 'Lint', description: 'Style only' }] }] }
const answers: string[] = []
const answered = (body: Record<string, any>): string | null => {
  const last = body.messages?.[body.messages.length - 1]
  const result = Array.isArray(last?.content) ? last.content.find((b: any) => b?.type === 'tool_result') : null
  if (!result) return null
  return typeof result.content === 'string' ? result.content : JSON.stringify(result.content)
}
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    const said = answered(body)
    if (said !== null) {
      answers.push(said)
      return null
    }
    return JSON.stringify(body.messages ?? []).includes('[Hypernova test] ask') ? { blocks: [{ tool: 'AskUserQuestion', input: QUESTION }] } : null
  },
})
useProvider(claudeDir, fake.url)
trustFolders(claudeDir, [mcpDir, askDir])

const hub = await import('../src/hub.ts')
const { createSharedChat: createSharedSession, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const TOKEN = 'test-device-token-checklist-0123456789'
const daemon = await pairedDaemon({ token: TOKEN, phone: { name: 'Phone', model: 'P' }, start: 'later' })

const until = waiter({ ms: 45_000, every: 150 })
const pick = async (id: string, body: Record<string, unknown>) => {
  const r = await fetch(`http://127.0.0.1:${API}/api/chats/${id}/dialog`, { method: 'POST', headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', protocol: '2' }, body: JSON.stringify(body) })
  return { status: r.status, json: (await r.json()) as any }
}
const menu = (id: string) => hub.getChat(id)?.dialog ?? null
const ticks = (id: string) => menu(id)?.alternatives.map((o: { caption: string; ticked?: boolean }) => [o.caption, o.ticked ?? null])
const screen = async (id: string) => (await termScreen(termOf(id)!))?.text ?? ''
// No hooks of the owner's: nothing reaches the owner's own daemon or phone.
const SETTINGS = ['--settings', '{"disableAllHooks":true}']

const timers: NodeJS.Timeout[] = []
before(() => {
  if (skip) return
  void daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  // Only what this test started: the holders and the claude processes in its own folders.
  endRecorded([join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})

test('the MCP servers checklist: a tap ticks or unticks a row, read back off the screen, and Enable selected saves them', { skip, timeout: 180_000 }, async () => {
  const id = createSharedSession({ cwd: mcpDir, title: '[Hypernova test] checklist', extraArgs: SETTINGS })
  await until('the checklist on the session', () => menu(id)?.submit != null)
  const first = menu(id)!
  assert.equal(first.heading, '3 new MCP servers found in this project')
  assert.deepEqual(ticks(id), [['alpha', true], ['bravo', true], ['charlie', true], ['Enable selected', null]])
  assert.equal(first.submit, 3)

  // Untick bravo: the session's menu says so as soon as the answer comes, the same menu.
  let r = await pick(id, { dialogRef: first.ref, selection: 1 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual(ticks(id), [['alpha', true], ['bravo', false], ['charlie', true], ['Enable selected', null]])
  assert.equal(menu(id)!.ref, first.ref)
  assert.match(await screen(id), /\[ \] bravo/)
  // Tick it again and untick it again: each tap is one change, from wherever the cursor was left.
  r = await pick(id, { dialogRef: first.ref, selection: 1 })
  assert.equal(r.status, 200)
  assert.equal(menu(id)!.alternatives[1]!.ticked, true)
  r = await pick(id, { dialogRef: first.ref, selection: 1 })
  assert.equal(r.status, 200)
  assert.equal(menu(id)!.alternatives[1]!.ticked, false)
  // Untick alpha, the cursor moving back up, then tick it again.
  r = await pick(id, { dialogRef: first.ref, selection: 0 })
  assert.equal(menu(id)!.alternatives[0]!.ticked, false)
  r = await pick(id, { dialogRef: first.ref, selection: 0 })
  assert.equal(menu(id)!.alternatives[0]!.ticked, true)

  // Enable selected: the dialog goes, and Claude Code saved alpha and charlie on, bravo off.
  r = await pick(id, { dialogRef: first.ref, selection: 3 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const local = join(mcpDir, '.claude', 'settings.local.json')
  await until('Claude Code to save the choice', () => existsSync(local) && readFileSync(local, 'utf8').includes('disabledMcpjsonServers'))
  const saved = JSON.parse(readFileSync(local, 'utf8'))
  assert.deepEqual(saved.enabledMcpjsonServers, ['alpha', 'charlie'])
  assert.deepEqual(saved.disabledMcpjsonServers, ['bravo'])
  await until('the dialog gone', async () => !(await screen(id)).includes('new MCP servers') && menu(id) === null)
})

test('AskUserQuestion with multiSelect: rows tick, Submit goes on to the review, and the answer names what was ticked', { skip, timeout: 180_000 }, async () => {
  const id = createSharedSession({ cwd: askDir, prompt: '[Hypernova test] ask about checks', extraArgs: SETTINGS })
  await until('the checklist on the session', () => menu(id)?.submit != null)
  const form = menu(id)!
  assert.equal(form.heading, 'Which checks should run before release?')
  // Up to 2.1.337 a tab row and "Chat about this" under a rule; from 2.1.339 an "Ask · Checks" line, no tabs,
  // "Type something else", and Submit answers at once, with no review.
  const old = ticks(id)!.some(([caption]) => caption === 'Chat about this')
  if (old) assert.deepEqual(ticks(id), [['Unit tests', false], ['Screenshots', false], ['Lint', false], ['Type something', false], ['Submit', null], ['Chat about this', null]])
  else {
    assert.deepEqual(ticks(id), [['Unit tests', false], ['Screenshots', false], ['Lint', false], ['Type something else', false], ['Submit', null]])
    assert.equal(form.pages, null)
    assert.deepEqual(form.mainText, [])
  }
  assert.equal(form.submit, 4)

  let r = await pick(id, { dialogRef: form.ref, selection: 1 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(menu(id)!.alternatives[1]!.ticked, true)
  r = await pick(id, { dialogRef: form.ref, selection: 2 })
  assert.equal(menu(id)!.alternatives[2]!.ticked, true)
  r = await pick(id, { dialogRef: form.ref, selection: 2 })
  assert.equal(menu(id)!.alternatives[2]!.ticked, false)
  assert.deepEqual(ticks(id)!.slice(0, 4), [['Unit tests', false], ['Screenshots', true], ['Lint', false], [old ? 'Type something' : 'Type something else', false]])

  // Submit: up to 2.1.337 Claude Code's review, a single pick with no ticks, then its own Submit answers.
  r = await pick(id, { dialogRef: form.ref, selection: 4 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  if (old) {
    await until('the review', () => menu(id)?.alternatives[0]?.caption === 'Submit answers')
    const review = menu(id)!
    assert.equal(review.submit, null)
    assert.ok(review.alternatives.every((o: { ticked?: boolean }) => o.ticked === undefined))
    r = await pick(id, { dialogRef: review.ref, selection: 0 })
    assert.equal(r.status, 200, JSON.stringify(r.json))
  }
  await until('the answer to reach the model', () => answers.length > 0)
  assert.match(answers[0]!, /Screenshots/)
  assert.doesNotMatch(answers[0]!, /Unit tests|Lint/)
})
