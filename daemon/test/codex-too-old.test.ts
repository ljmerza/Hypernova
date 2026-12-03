// A Codex older than Hypernova's floor, through the phone's routes: each says so, by name, and nothing but `--version` is run. Which
// install is picked when there are several. HN_E2E_OLD_CODEX runs the same against a real old Codex (0.39.0, by hand).
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, scratchDir, usePorts } from './helpers/e2e.ts'

const scratch = scratchDir('hn-codex-old-')
const HOME = join(scratch, 'home')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.CODEX_HOME = join(scratch, 'codex')
process.env.HOME = HOME
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_WSL = '0'
process.env.CLAUDE_BIN = join(scratch, 'none')
for (const d of [HOME, process.env.CLAUDE_CONFIG_DIR, process.env.CODEX_HOME]) mkdirSync(d, { recursive: true })

/** A stand-in for Codex at [path] that says [version] and notes anything else it's asked. */
const ASKED = join(scratch, 'asked.log')
function fake(path: string, version: string): string {
  mkdirSync(join(path, '..'), { recursive: true })
  writeFileSync(path, `#!/bin/sh\nif [ "$1" = "--version" ]; then echo "codex-cli ${version}"; exit 0; fi\necho "$*" >> "${ASKED}"\nexit 0\n`)
  chmodSync(path, 0o755)
  return path
}
const OLD = process.env.HN_E2E_OLD_CODEX ?? fake(join(scratch, 'old/codex'), '0.39.0')
process.env.HYPERNOVA_CODEX = OLD

const { api: API } = await usePorts()

const { openListeners: startServers } = await import('../src/http.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { CODEX_MIN, locateCodex: findCodex } = await import('../src/codex-link.ts')
const { codexExecutable: codexBinary } = await import('../src/codex-link.ts')
settings.lanAccess = false
const TOKEN = 'codex-too-old-test-device-token-0123456789'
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

const call = async (method: string, path: string, body?: unknown) => {
  const r = await fetch(`http://127.0.0.1:${API}${path}`, { method, headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', protocol: '2' }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) })
  return { status: r.status, body: (await r.json()) as any }
}

const codex = { engine: 'codex' }
const routes: [string, string, unknown?][] = [
  ['GET', '/api/engines/tool-servers?engine=codex'],
  ['GET', '/api/engines/tool-servers/health?engine=codex'],
  ['GET', '/api/engines/tool-servers/one?engine=codex&handle=tiny'],
  ['GET', '/api/engines/tool-servers/tool-list?engine=codex&handle=tiny'],
  ['POST', '/api/engines/tool-servers', { ...codex, reach: 'user', handle: 'tiny', connectVia: 'stdio', launcher: 'node', arguments: [], variables: [], confirmRun: true }],
  ['PUT', '/api/engines/tool-servers', { ...codex, reach: 'user', handle: 'tiny', connectVia: 'stdio', launcher: 'node', arguments: [], variables: [], confirmRun: true, expected: 'x' }],
  ['POST', '/api/engines/tool-servers/drop', { ...codex, handle: 'tiny', expected: 'x' }],
  ['POST', '/api/engines/tool-servers/switch-on-off', { ...codex, handle: 'tiny', isOn: false }],
  ['POST', '/api/engines/tool-servers/relink', { ...codex, handle: 'tiny' }],
  ['POST', '/api/engines/tool-servers/signin', { ...codex, handle: 'tiny' }],
  ['POST', '/api/engines/tool-servers/signout', { ...codex, handle: 'tiny' }],
  ['GET', '/api/engines/extensions?engine=codex'],
  ['GET', '/api/engines/extensions/catalogue?engine=codex'],
  ['GET', '/api/engines/extensions/one?engine=codex&extension=hello@testmp'],
  ['POST', '/api/engines/extensions/add', { ...codex, extension: 'hello@testmp', confirmRun: true }],
  ['POST', '/api/engines/extensions/drop', { ...codex, extension: 'hello@testmp' }],
  ['POST', '/api/engines/extensions/switch-on-off', { ...codex, extension: 'hello@testmp', isOn: false }],
  ['POST', '/api/engines/extensions/stores/new', { ...codex, comesFrom: 'acme/plugins', confirmRun: true }],
  ['POST', '/api/engines/extensions/stores/drop', { ...codex, handle: 'testmp' }],
  ['POST', '/api/engines/extensions/stores/refresh', { ...codex, handle: 'testmp', confirmRun: true }],
  ['GET', '/api/engines/env-vars?engine=codex'],
  ['POST', '/api/engines/env-vars', { ...codex, handle: 'MY_VAR', setTo: 'x', expected: null }],
  ['POST', '/api/engines/env-vars/drop', { ...codex, handle: 'MY_VAR', expected: null }],
  ['GET', '/api/engines/abilities?engine=codex'],
  ['POST', '/api/engines/abilities', { ...codex, handle: 'greet', condition: 'off' }],
]

test('every route that runs Codex refuses an old one by name, with the version and the floor, and runs nothing of it', async () => {
  const { version } = codexBinary()
  assert.ok(version, 'the old Codex says its version')
  for (const [method, path, body] of routes) {
    const r = await call(method, path, body)
    const where = `${method} ${path}: ${JSON.stringify(r.body)}`
    assert.equal(r.status, 409, where)
    assert.equal(r.body.refusal.cause, 'codex_outdated', where)
    assert.equal(r.body.refusal.foundRelease, version, where)
    assert.equal(r.body.refusal.leastRelease, CODEX_MIN, where)
    assert.ok(r.body.refusal.sentence.includes(version) && r.body.refusal.sentence.includes(CODEX_MIN), where)
  }
  assert.equal(existsSync(ASKED) ? readFileSync(ASKED, 'utf8') : '', '', 'an old Codex was asked for more than its version')
})

test('Claude Code’s routes don’t care how old Codex is', async () => {
  const r = await call('GET', '/api/engines/tool-servers?engine=claude')
  assert.equal(r.status, 200, JSON.stringify(r.body))
})

test('a Codex that won’t say its version is refused too', async () => {
  const silent = join(scratch, 'silent/codex')
  mkdirSync(join(silent, '..'), { recursive: true })
  writeFileSync(silent, '#!/bin/sh\nexit 1\n')
  chmodSync(silent, 0o755)
  process.env.HYPERNOVA_CODEX = silent
  const r = await call('GET', '/api/engines/tool-servers?engine=codex')
  process.env.HYPERNOVA_CODEX = OLD
  assert.equal(r.status, 409)
  assert.equal(r.body.refusal.cause, 'codex_outdated')
  assert.equal(r.body.refusal.foundRelease, null)
})

test('two installs under nvm: the newer Codex, even on the older Node', () => {
  const older = fake(join(HOME, '.nvm/versions/node/v24.0.0/bin/codex'), '0.39.0')
  const newer = fake(join(HOME, '.nvm/versions/node/v20.0.0/bin/codex'), '99.0.0')
  const was = process.env.HYPERNOVA_CODEX
  delete process.env.HYPERNOVA_CODEX
  try {
    assert.equal(findCodex(), newer)
    assert.notEqual(findCodex(), older)
    assert.equal(codexBinary().version, '99.0.0')
    assert.equal(codexBinary().ok, true)
  } finally {
    process.env.HYPERNOVA_CODEX = was
  }
  // A named one is used as it is, old or not.
  process.env.HYPERNOVA_CODEX = older
  assert.equal(findCodex(), older)
  process.env.HYPERNOVA_CODEX = was
})
