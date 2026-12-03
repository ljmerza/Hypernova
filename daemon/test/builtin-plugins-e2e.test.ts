// Claude Code's own plugins through the real HTTP side, with the real Claude Code in a throwaway home: listed and marked
// shipped beside one of ours, every change to one refused before Claude Code is asked, its details readable, and its
// on/off left as it was. No prompt is sent. Skipped where Claude Code isn't installed (CI), and where it lists no
// built-in plugins (before 2.1.332).
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { mkdirSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, phoneCalls, scratchDir, throwawayEnv, usePorts } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-builtin-plugins-e2e-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
for (const d of ['home', 'zdot', 'tmp', 'claude']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, CLAUDE_BIN: realClaude ? realpathSync(realClaude) : join(scratch, 'none') })
process.env.HYPERNOVA_WSL = '0'

/** What this Claude Code lists of its own, straight from it, before the daemon starts. */
const builtIns: string[] = (() => {
  if (!realClaude) return []
  try {
    const out = execFileSync(realpathSync(realClaude), ['plugin', 'list', '--json'], { cwd: process.env.HOME, encoding: 'utf8', timeout: 60_000 })
    return (JSON.parse(out) as any[]).map((p) => p.id).filter((id) => typeof id === 'string' && id.endsWith('@builtin'))
  } catch {
    return []
  }
})()
const skip = !realClaude ? CLAUDE_MISSING : builtIns.length === 0 ? 'this Claude Code lists no built-in plugins' : false

const { api: API } = await usePorts()
const { openListeners: startServers } = await import('../src/http.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
settings.lanAccess = false
const TOKEN = 'builtin-plugins-e2e-device-token-0123456789'
addPhone(addDevice, TOKEN, { name: 'Pixel', model: 'Pixel 9' })
const call = phoneCalls(API, TOKEN)

let close: (() => Promise<void>) | null = null
before(async () => {
  close = startServers()
  for (let i = 0; i < 100; i++) {
    if ((await call('GET', '/api/health').catch(() => null))?.status === 200) return
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

const ok = async (p: Promise<{ status: number; json: any; text: string }>) => {
  const r = await p
  assert.equal(r.status, 200, r.text)
  return r.json
}
const write = (file: string, text: string) => {
  mkdirSync(join(file, '..'), { recursive: true })
  writeFileSync(file, text)
}
const list = async () => (await ok(call('GET', '/api/engines/extensions?engine=claude'))).extensions as any[]

test('Claude Code’s own plugins: listed after ours and marked, never changed, details readable', { skip, timeout: 240_000 }, async () => {
  const before = await list()
  assert.deepEqual(before.map((p) => p.ref), builtIns)
  for (const p of before) {
    assert.equal(p.shipped, true, p.ref)
    assert.equal(p.marketplace, 'builtin', p.ref)
    assert.equal(typeof p.isOn, 'boolean', p.ref)
  }

  // One of ours beside them: listed first, with no mark.
  const mp = join(scratch, 'mp')
  write(join(mp, '.claude-plugin/marketplace.json'), JSON.stringify({ name: 'testmp', owner: { name: 'me' }, plugins: [{ name: 'hello', source: './plugins/hello', description: 'A test plugin', version: '1.0.0' }] }))
  write(join(mp, 'plugins/hello/.claude-plugin/plugin.json'), JSON.stringify({ name: 'hello', version: '1.0.0', description: 'A test plugin' }))
  await ok(call('POST', '/api/engines/extensions/stores/new', { engine: 'claude', comesFrom: mp, reach: 'user', confirmRun: true }))
  await ok(call('POST', '/api/engines/extensions/add', { engine: 'claude', extension: 'hello@testmp', reach: 'user', confirmRun: true }))
  const mixed = await list()
  assert.deepEqual(mixed.map((p) => [p.ref, p.shipped === true]), [['hello@testmp', false], ...builtIns.map((id) => [id, true])])
  assert.equal('shipped' in mixed[0], false)

  // Every change to a built-in one is refused with a sentence, and its on/off stays as it was.
  const one = builtIns[0]!
  const settingsFile = join(claudeDir, 'settings.json')
  const settingsBefore = readFileSync(settingsFile, 'utf8')
  for (const [path, more] of [
    ['/api/engines/extensions/switch-on-off', { reach: 'user', isOn: false }],
    ['/api/engines/extensions/drop', { reach: 'user' }],
    ['/api/engines/extensions/upgrade', { reach: 'user', confirmRun: true }],
    ['/api/engines/extensions/options', { readings: { anything: 'x' } }],
    ['/api/engines/extensions/add', { reach: 'user', confirmRun: true }],
  ] as const) {
    const r = await call('POST', path, { engine: 'claude', extension: one, ...more })
    assert.equal(r.status, 400, `${path}: ${r.text}`)
    assert.equal(r.json.refusal.cause, 'built_in_stays', path)
    assert.equal(r.json.refusal.sentence, 'That plugin comes with Claude Code, so it can’t be changed here.', path)
  }
  assert.equal(readFileSync(settingsFile, 'utf8'), settingsBefore, 'a refused change reached Claude Code’s settings')
  assert.deepEqual((await list()).filter((p) => p.shipped).map((p) => [p.ref, p.isOn]), before.map((p) => [p.ref, p.isOn]))

  // Its details still read, as the app's details page shows them.
  const d = await ok(call('GET', `/api/engines/extensions/one?engine=claude&extension=${encodeURIComponent(one)}`))
  assert.equal(d.ref, one)

  await ok(call('POST', '/api/engines/extensions/drop', { engine: 'claude', extension: 'hello@testmp', reach: 'user' }))
  assert.deepEqual(await list(), before)
})
