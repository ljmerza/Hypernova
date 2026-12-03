// A model change on a shared terminal while Claude Code asks "Switch model?" first (docs/PROTOCOL.md, "A session's
// model"; the owner, 2026-11-09: "selected a different model and the app and it got stuck with the terminal asking are
// you sure"). A real holder runs a stand-in that draws the dialog as Claude Code 2.1.321 does
// (fixtures/fake-claude-model.mjs); the dialog's words are read off the real one's screen (fixtures/model-screens).
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { join } from 'node:path'
import { scratchDir, usePorts, waiter } from './helpers/e2e.ts'

const scratch = scratchDir('hypernova-model-confirm-', false)
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
const FAKE = join(scratch, 'fake')
process.env.FAKE_MODEL_DIR = FAKE
for (const d of [process.env.HOME, FAKE, join(scratch, 'proj'), join(scratch, 'claude', 'sessions')]) mkdirSync(d, { recursive: true })
const fakeClaude = join(scratch, 'claude-bin')
writeFileSync(fakeClaude, `#!/bin/sh\ncase "$1" in --version) echo "9.9.9 (Claude Code)" ;; *) exec "${process.execPath}" "${join(import.meta.dirname, 'fixtures', 'fake-claude-model.mjs')}" ;; esac\n`)
chmodSync(fakeClaude, 0o755)
process.env.CLAUDE_BIN = fakeClaude

const { api: API } = await usePorts()

const { openListeners: startServers } = await import('../src/http.ts')
const store = await import('../src/store.ts')
const hub = await import('../src/hub.ts')
const terms = await import('../src/terms.ts')
const { switchDialogOf } = await import('../src/model-confirm.ts')
const { swapClaudeProbe: useClaudeProbe, noteClaudeLlms: noteClaudeModels } = await import('../src/models.ts')
const TOKEN = 'test-device-token-model-confirm-0123456789'
store.storePhone({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)
useClaudeProbe(async () =>
  noteClaudeModels([
    { value: 'default', displayName: 'Default (recommended)', resolvedModel: 'claude-sonnet-5-5' },
    { value: 'opus', displayName: 'Opus', resolvedModel: 'claude-opus-5-5' },
    { value: 'haiku', displayName: 'Haiku', resolvedModel: 'claude-haiku-5-5' },
  ]),
)

let close: () => Promise<void>
let scan: NodeJS.Timeout
before(async () => {
  close = startServers()
  scan = setInterval(terms.scanTtys, 200)
  await new Promise((r) => setTimeout(r, 200))
})
after(async () => {
  clearInterval(scan)
  // The holders this test started, and only those, end before their folder goes.
  for (const r of hub.listChats()) if (r.tty) await terms.endTtyAndWait(r.tty.ref)
  await close?.()
  await new Promise((r) => setTimeout(r, 300))
  rmSync(scratch, { recursive: true, force: true })
})

function post(path: string, body: object): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port: API, method: 'POST', path, headers: { host: `127.0.0.1:${API}`, authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', protocol: '2' } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, json: data ? JSON.parse(data) : null }))
    })
    req.on('error', reject)
    req.end(JSON.stringify(body))
  })
}
const until = waiter({ ms: 8000, every: 50 })
const answers = () => (existsSync(join(FAKE, 'answers')) ? readFileSync(join(FAKE, 'answers'), 'utf8').trim().split('\n') : [])
const screenLines = (name: string) => readFileSync(join(import.meta.dirname, 'fixtures', 'model-screens', `${name}.txt`), 'utf8').replace(/\n$/, '').split('\n')

test('Claude Code’s "Switch model?" read off its real screen: its own words, its two answers', () => {
  const d = switchDialogOf(screenLines('switch-model'))
  assert.deepEqual(d, {
    title: 'Switch model?',
    warning: ['Your next response will be slower and use more tokens', 'This conversation is cached for the current model. Switching to Opus 5.5 means the full history gets re-read.'],
    options: ['Yes, switch to Opus 5.5', 'No, go back'],
    cursor: 0,
  })
  // Not the dialog: the box after it, a permission dialog, nothing.
  assert.equal(switchDialogOf(screenLines('switch-model').slice(0, -10)), null)
  assert.equal(switchDialogOf(readFileSync(join(import.meta.dirname, 'fixtures', 'limit-screens', 'menu-arm.txt'), 'utf8').split('\n')), null)
  assert.equal(switchDialogOf([]), null)
})

test('POST …/model on a shared terminal where Claude Code asks: answered "No, go back" at once, nothing recorded, 409 confirm_switch with its words; confirmed, answered Yes and only then recorded', { timeout: 60_000 }, async () => {
  const id = 'aaaaaaaa-0000-4000-8000-00000000c0f1'
  store.storeManaged({ id, cwd: join(scratch, 'proj'), providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'term' })
  hub.upsertChat(id, { workFolder: join(scratch, 'proj'), startedIn: 'this_app', condition: 'resting', llm: 'claude-sonnet-5-5' })
  terms.startTtyChat({ sessionId: id, cwd: join(scratch, 'proj'), args: [], env: {}, origin: 'hypernova' })
  await until('its terminal', () => terms.ttyOf(id) != null)
  const tid = terms.ttyOf(id)!
  await until('its box', async () => /❯ $/m.test((await terms.ttyScreen(tid))?.text ?? ''))

  // Claude Code asks.
  writeFileSync(join(FAKE, 'ask'), '')
  const asked = await post(`/api/chats/${id}/llm`, { llm: 'opus' })
  assert.equal(asked.status, 409, JSON.stringify(asked.json))
  assert.equal(asked.json.refusal.cause, 'confirm_switch')
  assert.equal(asked.json.refusal.heading, 'Switch model?')
  assert.deepEqual(asked.json.refusal.caution, ['Your next response will be slower and use more tokens', 'This conversation is cached for the current model. Switching to Opus 5.5 means the full history gets re-read.'])
  // An older client shows the message alone: Claude Code's words are in it.
  assert.match(asked.json.refusal.sentence, /Switching to Opus 5\.5 means the full history gets re-read\./)
  assert.deepEqual(answers(), ['no opus'], 'answered "No, go back"')
  // The terminal isn't left waiting, and the model shown is the one it runs.
  assert.match((await terms.ttyScreen(tid))?.text ?? '', /❯ $/m)
  assert.equal(switchDialogOf(((await terms.ttyScreen(tid))?.text ?? '').split('\n')), null)
  assert.equal(hub.getChat(id)!.llm, 'claude-sonnet-5-5')
  assert.equal(store.managedFor(id)?.model, null)

  // The owner says Switch: the same request, confirmed.
  const yes = await post(`/api/chats/${id}/llm`, { llm: 'opus', okToSwitch: true })
  assert.equal(yes.status, 200, JSON.stringify(yes.json))
  assert.deepEqual(answers(), ['no opus', 'yes opus'])
  assert.deepEqual([yes.json.llm, yes.json.chat.llm, store.managedFor(id)?.model], ['claude-opus-5-5', 'claude-opus-5-5', 'opus'])
  assert.equal(switchDialogOf(((await terms.ttyScreen(tid))?.text ?? '').split('\n')), null)

  // Claude Code doesn't ask: as before, and the flag changes nothing.
  rmSync(join(FAKE, 'ask'))
  const t0 = Date.now()
  const plain = await post(`/api/chats/${id}/llm`, { llm: 'haiku' })
  assert.equal(plain.status, 200, JSON.stringify(plain.json))
  assert.ok(Date.now() - t0 < 3000, `took ${Date.now() - t0} ms`)
  assert.deepEqual(answers(), ['no opus', 'yes opus', 'set haiku'])
  assert.equal(hub.getChat(id)!.llm, 'claude-haiku-5-5')
})

// The same for the effort (the owner, 2026-11-09): Claude Code 2.1.321 asks "Change effort level?" after `/effort` on a
// model whose effort isn't per turn (Opus 4.6, Sonnet 4.6), while the prompt cache may be warm.
const EFFORT_WORDS = ['Your next response will be slower and use more tokens', 'This conversation is cached for the current effort level. Switching to low means the full history gets re-read.']

test('Claude Code’s "Change effort level?" read off its real screen, and told apart from "Switch model?"', () => {
  const d = switchDialogOf(screenLines('change-effort'), 'effort')
  assert.deepEqual(d, { title: 'Change effort level?', warning: EFFORT_WORDS, options: ['Yes, switch to low', 'No, go back'], cursor: 0 })
  // Each change answers only its own question.
  assert.equal(switchDialogOf(screenLines('change-effort')), null)
  assert.equal(switchDialogOf(screenLines('change-effort'), 'model'), null)
  assert.equal(switchDialogOf(screenLines('switch-model'), 'effort'), null)
  assert.equal(switchDialogOf(screenLines('change-effort').slice(0, -8), 'effort'), null)
})

test('POST …/effort on a shared terminal where Claude Code asks: answered "No, go back" at once, nothing recorded, 409 confirm_switch with its words; confirmed, answered Yes and only then recorded', { timeout: 60_000 }, async () => {
  const id = 'aaaaaaaa-0000-4000-8000-00000000e0f1'
  rmSync(join(FAKE, 'answers'), { force: true })
  store.storeManaged({ id, cwd: join(scratch, 'proj'), providerId: 'anthropic', model: null, effort: 'high', permissionMode: 'default', createdAt: Date.now(), engine: 'term' })
  hub.upsertChat(id, { workFolder: join(scratch, 'proj'), startedIn: 'this_app', condition: 'resting', llm: 'claude-opus-4-6', depth: 'high' })
  terms.startTtyChat({ sessionId: id, cwd: join(scratch, 'proj'), args: [], env: {}, origin: 'hypernova' })
  await until('its terminal', () => terms.ttyOf(id) != null)
  const tid = terms.ttyOf(id)!
  await until('its box', async () => /❯ $/m.test((await terms.ttyScreen(tid))?.text ?? ''))

  writeFileSync(join(FAKE, 'ask'), '')
  const asked = await post(`/api/chats/${id}/depth`, { depth: 'low' })
  assert.equal(asked.status, 409, JSON.stringify(asked.json))
  assert.equal(asked.json.refusal.cause, 'confirm_switch')
  assert.equal(asked.json.refusal.heading, 'Change effort level?')
  assert.deepEqual(asked.json.refusal.caution, EFFORT_WORDS)
  // An older client shows the message alone: Claude Code's words are in it.
  assert.match(asked.json.refusal.sentence, /Switching to low means the full history gets re-read\./)
  assert.deepEqual(answers(), ['no effort:low'], 'answered "No, go back"')
  const screen = (await terms.ttyScreen(tid))?.text ?? ''
  assert.match(screen, /❯ $/m, 'the terminal isn’t left waiting')
  assert.equal(switchDialogOf(screen.split('\n'), 'effort'), null)
  assert.equal(hub.getChat(id)!.depth, 'high')
  assert.equal(store.managedFor(id)?.effort, 'high')

  const yes = await post(`/api/chats/${id}/depth`, { depth: 'low', okToSwitch: true })
  assert.equal(yes.status, 200, JSON.stringify(yes.json))
  assert.deepEqual(answers(), ['no effort:low', 'yes effort:low'])
  assert.deepEqual([yes.json.depth, yes.json.chat.depth, store.managedFor(id)?.effort], ['low', 'low', 'low'])

  // Claude Code doesn't ask: as before.
  rmSync(join(FAKE, 'ask'))
  const plain = await post(`/api/chats/${id}/depth`, { depth: 'medium' })
  assert.equal(plain.status, 200, JSON.stringify(plain.json))
  assert.deepEqual(answers(), ['no effort:low', 'yes effort:low', 'set effort:medium'])
  assert.equal(hub.getChat(id)!.depth, 'medium')
})
