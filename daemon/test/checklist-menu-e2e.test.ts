// Claude Code's checklists answered through the phone's menu route, against the real Claude Code in a throwaway home with the fake
// provider (nothing reaches a model) and hooks off: "3 new MCP servers found in this project" for a folder whose .mcp.json names three
// stand-in servers (/bin/true, which does nothing), and AskUserQuestion's question with multiSelect. A tap on a row ticks or unticks
// it in the terminal and the session's menu shows the ticks read back off the screen; the submit item submits. What Claude Code then
// saved, or what the tool answered, is read back too. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const skip = realClaude ? false : 'Claude Code isn’t installed here'
const bin = realClaude ? realpathSync(realClaude) : ''
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-checklist-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
const claudeDir = join(scratch, 'claude')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'logs', 'mcp', 'ask']) mkdirSync(join(scratch, d))
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
  HOME: join(scratch, 'home'),
  ZDOTDIR: join(scratch, 'zdot'),
  TMPDIR: join(scratch, 'tmp'),
  DISABLE_AUTOUPDATER: '1',
  CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
  ...(realClaude ? { CLAUDE_BIN: bin } : {}),
})
const freePort = () =>
  new Promise<number>((resolve) => {
    const s = createServer()
    s.listen(0, '127.0.0.1', () => {
      const port = (s.address() as { port: number }).port
      s.close(() => resolve(port))
    })
  })
const API = await freePort()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(await freePort())
process.env.HYPERNOVA_LAN_PORT = '0'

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
const { startFake } = await import('./fake-provider/server.ts')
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
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
const trusted = { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true }
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [mcpDir]: trusted, [askDir]: trusted } }))

const hub = await import('../src/hub.ts')
const { addDevice } = await import('../src/store.ts')
const { createSharedSession, scanTerms, termOf, termScreen, watchMenus } = await import('../src/terms.ts')
const { startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-checklist-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
async function until(what: string, check: () => boolean | Promise<boolean>, ms = 45_000): Promise<void> {
  const t0 = Date.now()
  while (!(await check())) {
    if (Date.now() - t0 > ms) throw new Error(`waited ${ms} ms for ${what}`)
    await sleep(150)
  }
}
const pick = async (id: string, body: Record<string, unknown>) => {
  const r = await fetch(`http://127.0.0.1:${API}/v1/sessions/${id}/menu`, { method: 'POST', headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }, body: JSON.stringify(body) })
  return { status: r.status, json: (await r.json()) as any }
}
const menu = (id: string) => hub.getSession(id)?.menu ?? null
const ticks = (id: string) => menu(id)?.options.map((o: { label: string; checked?: boolean }) => [o.label, o.checked ?? null])
const screen = async (id: string) => (await termScreen(termOf(id)!))?.text ?? ''
// No hooks of the owner's: nothing reaches the owner's own daemon or phone.
const SETTINGS = ['--settings', '{"disableAllHooks":true}']

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(hub.pollRegistry, 500), setInterval(hub.pollTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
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

test('the MCP servers checklist: a tap ticks or unticks a row, read back off the screen, and Enable selected saves them', { skip, timeout: 180_000 }, async () => {
  const id = createSharedSession({ cwd: mcpDir, title: '[Hypernova test] checklist', extraArgs: SETTINGS })
  await until('the checklist on the session', () => menu(id)?.submit != null)
  const first = menu(id)!
  assert.equal(first.title, '3 new MCP servers found in this project')
  assert.deepEqual(ticks(id), [['alpha', true], ['bravo', true], ['charlie', true], ['Enable selected', null]])
  assert.equal(first.submit, 3)

  // Untick bravo: the session's menu says so as soon as the answer comes, the same menu.
  let r = await pick(id, { menuId: first.id, choice: 1 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual(ticks(id), [['alpha', true], ['bravo', false], ['charlie', true], ['Enable selected', null]])
  assert.equal(menu(id)!.id, first.id)
  assert.match(await screen(id), /\[ \] bravo/)
  // Tick it again and untick it again: each tap is one change, from wherever the cursor was left.
  r = await pick(id, { menuId: first.id, choice: 1 })
  assert.equal(r.status, 200)
  assert.equal(menu(id)!.options[1]!.checked, true)
  r = await pick(id, { menuId: first.id, choice: 1 })
  assert.equal(r.status, 200)
  assert.equal(menu(id)!.options[1]!.checked, false)
  // Untick alpha, the cursor moving back up, then tick it again.
  r = await pick(id, { menuId: first.id, choice: 0 })
  assert.equal(menu(id)!.options[0]!.checked, false)
  r = await pick(id, { menuId: first.id, choice: 0 })
  assert.equal(menu(id)!.options[0]!.checked, true)

  // Enable selected: the dialog goes, and Claude Code saved alpha and charlie on, bravo off.
  r = await pick(id, { menuId: first.id, choice: 3 })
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
  assert.equal(form.title, 'Which checks should run before release?')
  assert.deepEqual(ticks(id), [['Unit tests', false], ['Screenshots', false], ['Lint', false], ['Type something', false], ['Submit', null], ['Chat about this', null]])
  assert.equal(form.submit, 4)

  let r = await pick(id, { menuId: form.id, choice: 1 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(menu(id)!.options[1]!.checked, true)
  r = await pick(id, { menuId: form.id, choice: 2 })
  assert.equal(menu(id)!.options[2]!.checked, true)
  r = await pick(id, { menuId: form.id, choice: 2 })
  assert.equal(menu(id)!.options[2]!.checked, false)
  assert.deepEqual(ticks(id)!.slice(0, 4), [['Unit tests', false], ['Screenshots', true], ['Lint', false], ['Type something', false]])

  // Submit: Claude Code's review, a single pick with no ticks, then its own Submit answers.
  r = await pick(id, { menuId: form.id, choice: 4 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the review', () => menu(id)?.options[0]?.label === 'Submit answers')
  const review = menu(id)!
  assert.equal(review.submit, null)
  assert.ok(review.options.every((o: { checked?: boolean }) => o.checked === undefined))
  r = await pick(id, { menuId: review.id, choice: 0 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the answer to reach the model', () => answers.length > 0)
  assert.match(answers[0]!, /Screenshots/)
  assert.doesNotMatch(answers[0]!, /Unit tests|Lint/)
})
