// What the real Claude Code does with the default model the settings route writes (docs/DECISIONS.md, "A default model for
// each agent"): `claude -p` in a throwaway home, against a scripted API, with no account and no model. Each value the built-in
// list offers goes in through the real writer, and the model of the request that reaches the API is read back. Skipped where
// Claude Code isn't installed (CI).
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, clearAgentEnv, findClaude, scratchDir } from './helpers/e2e.ts'

const realClaude = findClaude()
const skip = realClaude ? false : CLAUDE_MISSING
clearAgentEnv()

const scratch = scratchDir('hn-default-model-e2e-')
const HOME = join(scratch, 'home')
const CWD = join(HOME, 'proj')
const CLAUDE = join(scratch, 'claude')
process.env.HOME = HOME
process.env.CLAUDE_CONFIG_DIR = CLAUDE
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
mkdirSync(CWD, { recursive: true })
mkdirSync(CLAUDE, { recursive: true })
const SETTINGS = join(CLAUDE, 'settings.json')

const { startFake } = await import('./fake-provider/server.ts')
const { changeSetting, sha256 } = await import('../src/agent-settings-edit.ts')
const { CLAUDE_BUILTIN } = await import('../src/models.ts')

/** The model of each main-loop request (the one with tools), in order. */
let asked: string[] = []
const fake = await startFake({
  dir: join(scratch, 'fake'),
  onMessages: (_s: string, body: any) => {
    if (body.tools?.length && typeof body.model === 'string') asked.push(body.model)
  },
  script: () => ({ blocks: [{ text: 'done' }] }),
})
writeFileSync(join(CLAUDE, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [CWD]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))
const env = { PATH: process.env.PATH!, HOME, CLAUDE_CONFIG_DIR: CLAUDE, TERM: 'xterm-256color', ANTHROPIC_AUTH_TOKEN: 'sk-fake', ANTHROPIC_BASE_URL: fake.url, DISABLE_AUTOUPDATER: '1', CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1' }

after(async () => {
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

/** One `claude -p` with no `--model`: the model its first main-loop request named. */
function oneCall(): Promise<string | undefined> {
  asked = []
  return new Promise((resolve) => {
    const c = spawn(realClaude!, ['-p', '[Hypernova test] default model', '--output-format', 'json', '--settings', '{"disableAllHooks":true}'], { env, cwd: CWD, stdio: ['ignore', 'ignore', 'ignore'] })
    c.on('close', () => resolve(asked[0]))
  })
}

const hashNow = () => (existsSync(SETTINGS) ? sha256(readFileSync(SETTINGS)) : null)
const builtIn = CLAUDE_BUILTIN.filter((o) => o.setTo !== null).map((o) => ({ value: o.setTo!, name: o.handle }))

test('each value the built-in list offers, written by the settings route, is the model Claude Code asks for; taken out, its own default', { skip, timeout: 240_000 }, async (t) => {
  const seen = new Map<string, string | undefined>()
  for (const { value } of builtIn) {
    await changeSetting({ engine: 'claude', field: 'model', setTo: value, expected: hashNow() }, async () => builtIn, { claude: CLAUDE })
    assert.equal(JSON.parse(readFileSync(SETTINGS, 'utf8')).model, value)
    seen.set(value, await oneCall())
  }
  for (const [value, model] of seen) {
    // An alias reaches the API as the id it stands for: the setting was read and taken, not passed on as it was.
    assert.ok(model && /^claude-/.test(model), `${value}: asked for ${model}`)
    const family = value.replace(/\[.*$/, '')
    assert.ok(model!.includes(family), `${value}: asked for ${model}`)
  }
  // Each its own model, so no value fell back to the default unseen.
  assert.equal(new Set(seen.values()).size, seen.size, JSON.stringify([...seen]))
  await changeSetting({ engine: 'claude', field: 'model', setTo: null, expected: hashNow() }, async () => builtIn, { claude: CLAUDE })
  assert.equal(Object.hasOwn(JSON.parse(readFileSync(SETTINGS, 'utf8')), 'model'), false)
  const plain = await oneCall()
  assert.ok(plain && /^claude-/.test(plain), `with no model set, asked for ${plain}`)
  t.diagnostic(`asked for: ${JSON.stringify([...seen, ['(not set)', plain]])}`)
})
