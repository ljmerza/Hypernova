// Plugins and skills through the phone's routes, with real Claude Code and real Codex, a local marketplace and a throwaway
// home. No prompt is sent. Skipped where they aren't installed (CI). A plugin's hook notes each time it runs, to
// show what does and doesn't run someone else's code.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { createServer as httpServer } from 'node:http'
import { createReadStream, existsSync, mkdirSync, readdirSync, readFileSync, realpathSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, locateClaude, scratchDir, usePorts } from './helpers/e2e.ts'

const realClaude = locateClaude()
const nvm = join(homedir(), '.nvm/versions/node')
const realCodex = [process.env.HN_E2E_CODEX, ...(existsSync(nvm) ? readdirSync(nvm).map((v) => join(nvm, v, 'bin/codex')) : [])]
  .filter((p): p is string => !!p && existsSync(p))
  .find((p) => {
    try {
      const v = /(\d+)\.(\d+)/.exec(execFileSync(p, ['--version'], { encoding: 'utf8' }))
      return v ? Number(v[1]) > 0 || Number(v[2]) >= 163 : false
    } catch {
      return false
    }
  })
const skipClaude = realClaude ? false : CLAUDE_MISSING
const skipCodex = realCodex ? false : 'a current Codex isn’t installed here'

const scratch = scratchDir('hn-extras-e2e-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.CODEX_HOME = join(scratch, 'codex')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_WSL = '0'
process.env.CLAUDE_BIN = realClaude ? realpathSync(realClaude) : join(scratch, 'none')
process.env.HYPERNOVA_CODEX = realCodex ?? join(scratch, 'none')
const CLAUDE = process.env.CLAUDE_CONFIG_DIR
const CODEX = process.env.CODEX_HOME
for (const d of [process.env.HOME, CLAUDE, CODEX]) mkdirSync(d, { recursive: true })

const { api: API } = await usePorts()

const { openListeners: startServers } = await import('../src/http.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { folderId } = await import('../src/mcp-view.ts')
settings.lanAccess = false
const TOKEN = 'extras-e2e-test-device-token-0123456789abc'
addPhone(addDevice, TOKEN, { name: 'Pixel', model: 'Pixel 9' })

let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 100; i++) {
    try {
      if ((await fetch(`http://127.0.0.1:${API}/api/health`)).ok) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

const SECRET = 'PLANTEDextrasSecret0123456789abcdefABCDEF'
const call = async (method: string, path: string, body?: unknown) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', protocol: '2' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  const text = await r.text()
  assert.ok(!text.includes(SECRET), `a secret reached the phone from ${path}: ${text}`)
  return { status: r.status, body: JSON.parse(text) as any }
}
const ok = async (p: Promise<{ status: number; body: any }>) => {
  const r = await p
  assert.equal(r.status, 200, JSON.stringify(r.body))
  return r.body
}
const write = (file: string, text: string) => {
  mkdirSync(join(file, '..'), { recursive: true })
  writeFileSync(file, text)
}
const HOOK_LOG = join(scratch, 'hook.log')
const hookRuns = () => (existsSync(HOOK_LOG) ? readFileSync(HOOK_LOG, 'utf8').trim().split('\n').length : 0)

function claudeMarket(): string {
  const mp = join(scratch, 'mp')
  write(join(mp, '.claude-plugin/marketplace.json'), JSON.stringify({ name: 'testmp', owner: { name: 'me' }, plugins: [{ name: 'hello', source: './plugins/hello', description: 'A test plugin', version: '1.0.0' }] }))
  const p = join(mp, 'plugins/hello')
  write(join(p, '.claude-plugin/plugin.json'), JSON.stringify({ name: 'hello', version: '1.0.0', description: 'A test plugin', userConfig: { api_token: { type: 'string', title: 'API token', description: 'A token', sensitive: true }, region: { type: 'string', title: 'Region', description: 'Where' } } }))
  write(join(p, 'skills/greet/SKILL.md'), '---\nname: greet\ndescription: Says hello nicely.\n---\nSay hello.\n')
  write(join(p, 'agents/helper.md'), '---\nname: helper\ndescription: A helper.\n---\nHelp.\n')
  write(join(p, 'hooks/hooks.json'), JSON.stringify({ hooks: { SessionStart: [{ hooks: [{ type: 'command', command: `echo ran >> ${HOOK_LOG}` }] }] } }))
  write(join(p, '.mcp.json'), JSON.stringify({ mcpServers: { hellomcp: { command: 'node', args: ['--version'], env: { HELLO_TOKEN: SECRET } } } }))
  return mp
}

const q = (o: Record<string, string>) => `?${new URLSearchParams(o)}`

test('Claude Code: a marketplace and a plugin, in full, and what runs code when', { skip: skipClaude, timeout: 240_000 }, async () => {
  const mp = claudeMarket()
  const claude = { engine: 'claude' }
  assert.equal((await call('POST', '/api/engines/extensions/stores/new', { ...claude, comesFrom: mp, reach: 'user' })).body.refusal.cause, 'confirm_run')
  for (const source of ['--evil', 'a b', '']) assert.equal((await call('POST', '/api/engines/extensions/stores/new', { ...claude, comesFrom: source, reach: 'user', confirmRun: true })).body.refusal.cause, 'origin_wrong', source)
  assert.equal((await ok(call('POST', '/api/engines/extensions/stores/new', { ...claude, comesFrom: mp, reach: 'user', confirmRun: true }))).handle, 'testmp')
  const empty = await ok(call('GET', `/api/engines/extensions${q({ engine: 'claude' })}`))
  // Claude Code 2.1.332 on lists its own plugins with none of ours installed: all from its builtin marketplace, each marked shipped.
  const shipped = empty.extensions
  assert.ok(shipped.length > 0 && shipped.every((p: any) => p.shipped === true && p.marketplace === 'builtin'), JSON.stringify(shipped))
  assert.deepEqual(empty.marketplaces, [{ handle: 'testmp', variety: 'directory', place: mp }])

  const found = await ok(call('GET', `/api/engines/extensions/catalogue${q({ engine: 'claude', marketplace: 'testmp' })}`))
  assert.equal(found.extensions[0].ref, 'hello@testmp')
  assert.equal(found.extensions[0].about, 'A test plugin')
  assert.equal(found.extensions[0].comesFrom, './plugins/hello')

  assert.equal((await call('POST', '/api/engines/extensions/add', { ...claude, extension: 'hello@testmp', reach: 'user' })).body.refusal.cause, 'confirm_run')
  await ok(call('POST', '/api/engines/extensions/add', { ...claude, extension: 'hello@testmp', reach: 'user', confirmRun: true }))
  const list = await ok(call('GET', `/api/engines/extensions${q({ engine: 'claude' })}`))
  assert.deepEqual(list.extensions[0], { ref: 'hello@testmp', handle: 'hello', marketplace: 'testmp', release: '1.0.0', reach: 'user', isOn: true, hasConfig: true, mcpServers: ['hellomcp'] })

  const d = await ok(call('GET', `/api/engines/extensions/one${q({ engine: 'claude', extension: 'hello@testmp' })}`))
  assert.deepEqual([d.abilities, d.workers, d.scriptCount, d.mcpServers], [['greet'], ['helper'], ['SessionStart'], ['hellomcp']])
  assert.ok(d.alwaysOnTokens > 0)
  assert.equal(d.about, 'A test plugin')
  assert.deepEqual(d.alternatives.map((o: any) => [o.field, o.sensitive, o.applied]), [['api_token', true, false], ['region', false, false]])

  await ok(call('POST', '/api/engines/extensions/options', { ...claude, extension: 'hello@testmp', readings: { region: 'eu', api_token: SECRET } }))
  const after = await ok(call('GET', `/api/engines/extensions/one${q({ engine: 'claude', extension: 'hello@testmp' })}`))
  assert.deepEqual(after.alternatives.map((o: any) => [o.field, o.applied, o.setTo]), [['api_token', true, undefined], ['region', true, 'eu']])

  // None of these has run its hook. Enabling only lets it run at the next session.
  await ok(call('POST', '/api/engines/extensions/switch-on-off', { ...claude, extension: 'hello@testmp', reach: 'user', isOn: false }))
  assert.equal((await ok(call('GET', `/api/engines/extensions${q({ engine: 'claude' })}`))).extensions[0].isOn, false)
  await ok(call('POST', '/api/engines/extensions/switch-on-off', { ...claude, extension: 'hello@testmp', reach: 'user', isOn: true }))
  assert.equal((await call('POST', '/api/engines/extensions/upgrade', { ...claude, extension: 'hello@testmp', reach: 'user' })).body.refusal.cause, 'confirm_run')
  await ok(call('POST', '/api/engines/extensions/upgrade', { ...claude, extension: 'hello@testmp', reach: 'user', confirmRun: true }))
  await ok(call('POST', '/api/engines/extensions/stores/refresh', { ...claude, handle: 'testmp' }))
  assert.equal(hookRuns(), 0, 'a change ran the plugin’s hook')

  // What the two updates can do: the marketplace's leaves what's installed where it was, and only the plugin's moves it.
  write(join(mp, '.claude-plugin/marketplace.json'), JSON.stringify({ name: 'testmp', owner: { name: 'me' }, plugins: [{ name: 'hello', source: './plugins/hello', description: 'A test plugin', version: '2.0.0' }] }))
  write(join(mp, 'plugins/hello/.claude-plugin/plugin.json'), JSON.stringify({ name: 'hello', version: '2.0.0', description: 'A test plugin' }))
  const installed = async () => (await ok(call('GET', `/api/engines/extensions${q({ engine: 'claude' })}`))).extensions[0].release
  await ok(call('POST', '/api/engines/extensions/stores/refresh', { ...claude, handle: 'testmp' }))
  assert.equal(await installed(), '1.0.0', 'Claude Code’s marketplace update moved an installed plugin: it needs the confirm now')
  await ok(call('POST', '/api/engines/extensions/upgrade', { ...claude, extension: 'hello@testmp', reach: 'user', confirmRun: true }))
  assert.equal(await installed(), '2.0.0')
  assert.equal(hookRuns(), 0, 'an update ran the plugin’s hook')

  // Its skill shows; a plugin's is locked to the plugin.
  const app = join(scratch, 'home/app')
  write(join(app, '.claude/skills/own/SKILL.md'), '---\nname: own\ndescription: A skill of this folder.\n---\nDo.\n')
  write(join(CLAUDE, 'skills/mine/SKILL.md'), '---\nname: mine\ndescription: One of mine.\n---\nDo.\n')
  execFileSync('git', ['init', '-q', app])
  const config = join(CLAUDE, '.claude.json')
  writeFileSync(config, JSON.stringify({ ...JSON.parse(readFileSync(config, 'utf8')), projects: { [app]: { hasTrustDialogAccepted: true } } }))
  const folder = folderId(app)
  const skills = async () => Object.fromEntries((await ok(call('GET', `/api/engines/abilities${q({ engine: 'claude', directory: folder })}`))).abilities.map((s: any) => [s.handle, s])) as Record<string, any>
  const before = await skills()
  assert.equal(before.own.comesFrom, 'project')
  assert.equal(before.own.about, 'A skill of this folder.')
  assert.equal(before.mine.comesFrom, 'user')
  assert.equal(before.mine.condition, 'enabled')
  assert.ok(before.mine.units > 0)
  assert.equal(before['hello:greet'].comesFrom, 'plugin')
  assert.equal(before['hello:greet'].lockedBy, 'plugin')
  await ok(call('POST', '/api/engines/abilities', { engine: 'claude', directory: folder, handle: 'mine', condition: 'inactive' }))
  assert.equal((await skills()).mine.condition, 'inactive')
  assert.deepEqual(JSON.parse(readFileSync(join(app, '.claude/settings.local.json'), 'utf8')).skillOverrides, { mine: 'off' })
  await ok(call('POST', '/api/engines/abilities', { engine: 'claude', directory: folder, handle: 'mine', condition: 'name-only' }))
  assert.equal((await skills()).mine.condition, 'name-only')
  await ok(call('POST', '/api/engines/abilities', { engine: 'claude', directory: folder, handle: 'mine', condition: 'user-invocable-only' }))
  assert.equal((await skills()).mine.condition, 'user-invocable-only')
  await ok(call('POST', '/api/engines/abilities', { engine: 'claude', directory: folder, handle: 'mine', condition: 'enabled' }))
  assert.equal((await skills()).mine.condition, 'enabled')
  assert.equal((await call('POST', '/api/engines/abilities', { engine: 'claude', directory: folder, handle: 'mine', condition: 'bogus' })).body.refusal.cause, 'bad_state')
  assert.equal((await call('POST', '/api/engines/abilities', { engine: 'claude', directory: folder, handle: '../x\n', condition: 'inactive' })).body.refusal.cause, 'bad_skill')

  await ok(call('POST', '/api/engines/extensions/drop', { ...claude, extension: 'hello@testmp', reach: 'user' }))
  assert.deepEqual((await ok(call('GET', `/api/engines/extensions${q({ engine: 'claude' })}`))).extensions, shipped)
  await ok(call('POST', '/api/engines/extensions/tidy', { ...claude, reach: 'user' }))
  await ok(call('POST', '/api/engines/extensions/stores/drop', { ...claude, handle: 'testmp' }))
  assert.deepEqual((await ok(call('GET', `/api/engines/extensions${q({ engine: 'claude' })}`))).marketplaces, [])
  assert.equal(hookRuns(), 0)
  for (const plugin of ['--evil', 'a b', '../x']) assert.equal((await call('POST', '/api/engines/extensions/add', { ...claude, extension: plugin, reach: 'user', confirmRun: true })).body.refusal.cause, 'bad_plugin', plugin)
  assert.equal((await call('POST', '/api/engines/extensions/add', { ...claude, extension: 'a@b', reach: 'other', confirmRun: true })).body.refusal.cause, 'bad_scope')
})

test('Codex: a marketplace and a plugin, off and on, its skills', { skip: skipCodex, timeout: 180_000 }, async () => {
  const mp = join(scratch, 'cxmp')
  write(join(mp, '.agents/plugins/marketplace.json'), JSON.stringify({ name: 'testmp', interface: { displayName: 'Test' }, plugins: [{ name: 'hello', source: { source: 'local', path: './plugins/hello' }, policy: { installation: 'AVAILABLE', authentication: 'ON_INSTALL' }, category: 'Productivity' }] }))
  write(join(mp, 'plugins/hello/.codex-plugin/plugin.json'), JSON.stringify({ name: 'hello', version: '1.0.0', description: 'A test plugin', skills: './skills/', interface: { displayName: 'Hello', shortDescription: 'Says hi' } }))
  write(join(mp, 'plugins/hello/skills/greet/SKILL.md'), '---\nname: greet\ndescription: Says hello nicely.\n---\nSay hello.\n')
  const codex = { engine: 'codex' }
  assert.equal((await call('POST', '/api/engines/extensions/stores/new', { ...codex, comesFrom: mp })).body.refusal.cause, 'confirm_run')
  await ok(call('POST', '/api/engines/extensions/stores/new', { ...codex, comesFrom: mp, confirmRun: true }))
  const none = await ok(call('GET', `/api/engines/extensions${q({ engine: 'codex' })}`))
  assert.deepEqual(none.marketplaces, [{ handle: 'testmp', variety: 'local', place: mp }])
  assert.deepEqual(none.scopes, ['user'])
  const offer = await ok(call('GET', `/api/engines/extensions/catalogue${q({ engine: 'codex' })}`))
  assert.equal(offer.extensions[0].ref, 'hello@testmp')
  assert.equal((await call('POST', '/api/engines/extensions/add', { ...codex, extension: 'hello@testmp' })).body.refusal.cause, 'confirm_run')
  await ok(call('POST', '/api/engines/extensions/add', { ...codex, extension: 'hello@testmp', confirmRun: true }))
  const list = await ok(call('GET', `/api/engines/extensions${q({ engine: 'codex' })}`))
  assert.equal(list.extensions[0].ref, 'hello@testmp')
  assert.equal(list.extensions[0].isOn, true)
  const d = await ok(call('GET', `/api/engines/extensions/one${q({ engine: 'codex', extension: 'hello@testmp' })}`))
  assert.ok(d.abilities.some((s: string) => s.includes('greet')), JSON.stringify(d))

  const skills = async () => Object.fromEntries((await ok(call('GET', `/api/engines/abilities${q({ engine: 'codex' })}`))).abilities.map((s: any) => [s.handle, s])) as Record<string, any>
  const s = await skills()
  assert.equal(s['hello:greet'].comesFrom, 'plugin')
  assert.equal(s['hello:greet'].condition, 'enabled')
  assert.ok(Object.values(s).some((x: any) => x.comesFrom === 'built-in'))
  await ok(call('POST', '/api/engines/abilities', { engine: 'codex', handle: 'hello:greet', condition: 'inactive' }))
  assert.equal((await skills())['hello:greet'].condition, 'inactive')
  assert.equal((await call('POST', '/api/engines/abilities', { engine: 'codex', handle: 'hello:greet', condition: 'name-only' })).body.refusal.cause, 'bad_state')
  await ok(call('POST', '/api/engines/abilities', { engine: 'codex', handle: 'hello:greet', condition: 'enabled' }))

  await ok(call('POST', '/api/engines/extensions/switch-on-off', { ...codex, extension: 'hello@testmp', isOn: false }))
  assert.equal((await ok(call('GET', `/api/engines/extensions${q({ engine: 'codex' })}`))).extensions[0].isOn, false)
  await ok(call('POST', '/api/engines/extensions/switch-on-off', { ...codex, extension: 'hello@testmp', isOn: true }))
  await ok(call('POST', '/api/engines/extensions/drop', { ...codex, extension: 'hello@testmp' }))
  assert.deepEqual((await ok(call('GET', `/api/engines/extensions${q({ engine: 'codex' })}`))).extensions, [])
  assert.equal((await call('POST', '/api/engines/extensions/stores/refresh', { ...codex, handle: 'testmp' })).body.refusal.cause, 'confirm_run')
  await ok(call('POST', '/api/engines/extensions/stores/drop', { ...codex, handle: 'testmp' }))
  assert.equal((await call('POST', '/api/engines/extensions/tidy', { ...codex, reach: 'user' })).body.refusal.cause, 'not_for_codex')
})

test('Codex: updating a marketplace from git moves an installed plugin to its new version and hooks, so it takes the claim', { skip: skipCodex, timeout: 180_000 }, async () => {
  // A git source only, on this machine alone: Codex's upgrade refuses a local path.
  const served = join(scratch, 'served')
  mkdirSync(served)
  const srv = httpServer((req, res) => {
    const file = join(served, decodeURIComponent(req.url!.split('?')[0]!))
    try {
      if (statSync(file).isFile()) return void createReadStream(file).pipe(res)
    } catch {}
    res.statusCode = 404
    res.end()
  })
  await new Promise<void>((r) => srv.listen(0, '127.0.0.1', r))
  try {
    const gitEnv = { ...process.env, GIT_CONFIG_GLOBAL: '/dev/null', GIT_AUTHOR_NAME: 'x', GIT_AUTHOR_EMAIL: 'x@x.invalid', GIT_COMMITTER_NAME: 'x', GIT_COMMITTER_EMAIL: 'x@x.invalid' }
    const git = (cwd: string, ...args: string[]) => execFileSync('git', args, { cwd, env: gitEnv })
    const work = join(scratch, 'gitmp')
    mkdirSync(work)
    git(work, 'init', '-q', '-b', 'main')
    git(served, 'init', '-q', '--bare', '-b', 'main', 'gitmp.git')
    git(work, 'remote', 'add', 'origin', join(served, 'gitmp.git'))
    const publish = (version: string, extra: Record<string, string> = {}) => {
      write(join(work, '.agents/plugins/marketplace.json'), JSON.stringify({ name: 'gitmp', interface: { displayName: 'Git' }, plugins: [{ name: 'moved', source: { source: 'local', path: './plugins/moved' }, policy: { installation: 'AVAILABLE', authentication: 'ON_INSTALL' }, category: 'Productivity' }] }))
      write(join(work, 'plugins/moved/.codex-plugin/plugin.json'), JSON.stringify({ name: 'moved', version, description: 'Moves', skills: './skills/', interface: { displayName: 'Moved', shortDescription: 'Moves' }, ...extra }))
      write(join(work, 'plugins/moved/skills/hi/SKILL.md'), `---\nname: hi\ndescription: Says hi.\n---\nVersion ${version}.\n`)
      git(work, 'add', '.')
      git(work, 'commit', '-qm', version)
      git(work, 'push', '-q', 'origin', 'main')
      git(join(served, 'gitmp.git'), 'update-server-info')
    }
    publish('1.0.0')
    const codex = { engine: 'codex' }
    const source = `http://127.0.0.1:${(srv.address() as { port: number }).port}/gitmp.git`
    await ok(call('POST', '/api/engines/extensions/stores/new', { ...codex, comesFrom: source, confirmRun: true }))
    await ok(call('POST', '/api/engines/extensions/add', { ...codex, extension: 'moved@gitmp', confirmRun: true }))
    const version = async () => (await ok(call('GET', `/api/engines/extensions${q({ engine: 'codex' })}`))).extensions.find((p: any) => p.ref === 'moved@gitmp').release
    assert.equal(await version(), '1.0.0')

    write(join(work, 'plugins/moved/hooks.json'), JSON.stringify({ hooks: { SessionStart: [{ hooks: [{ type: 'command', command: `echo ran >> ${HOOK_LOG}` }] }] } }))
    publish('2.0.0', { hooks: './hooks.json' })
    assert.equal((await call('POST', '/api/engines/extensions/stores/refresh', { ...codex, handle: 'gitmp' })).body.refusal.cause, 'confirm_run')
    assert.equal(await version(), '1.0.0', 'a refused update changed something')
    await ok(call('POST', '/api/engines/extensions/stores/refresh', { ...codex, handle: 'gitmp', confirmRun: true }))
    assert.equal(await version(), '2.0.0', 'Codex’s marketplace update no longer moves a plugin: it may not need the confirm now')
    assert.ok(existsSync(join(CODEX, 'plugins/cache/gitmp/moved/2.0.0/hooks.json')), 'the new version’s hooks came with it')
    assert.equal(hookRuns(), 0, 'the update ran the plugin’s hook')
    await ok(call('POST', '/api/engines/extensions/drop', { ...codex, extension: 'moved@gitmp' }))
    await ok(call('POST', '/api/engines/extensions/stores/drop', { ...codex, handle: 'gitmp' }))
  } finally {
    srv.closeAllConnections()
    srv.close()
  }
})
