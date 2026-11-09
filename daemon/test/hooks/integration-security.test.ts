// Security rules 3 and 8, on the integration's side.
import '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openIntegration } from '../../src/hooks/integration.ts'
import { fakeIntegration } from '../hooks-support/integration-host.ts'

test('rule 3: install writes only hooks and statusLine; every other key, with a permissions.defaultMode planted, comes back unchanged', () => {
  const f = fakeIntegration()
  const before = {
    permissions: { defaultMode: 'default', allow: ['Read'], deny: ['Bash(rm:*)'], ask: [], additionalDirectories: ['/w'] },
    env: { DISABLE_TELEMETRY: '1' },
    model: 'sonnet',
    enableAllProjectMcpServers: false,
    skipDangerousModePermissionPrompt: false,
    includeCoAuthoredBy: true,
    nested: { deep: { list: [1, { a: null }] } },
  }
  f.writeSettings(before)
  const i = openIntegration(f.host)
  i.install()
  const after = f.readSettings()
  for (const key of Object.keys(before)) assert.deepEqual(after[key], before[key as keyof typeof before], key)
  assert.deepEqual(Object.keys(after).sort(), [...Object.keys(before), 'hooks', 'statusLine'].sort())
  assert.equal(JSON.stringify(after).includes('bypassPermissions'), false)
  assert.equal(JSON.stringify(after).includes('danger-full-access'), false)
  i.atStart()
  i.addMissingHooks()
  i.healStaleSecret()
  const later = f.readSettings()
  for (const key of Object.keys(before)) assert.deepEqual(later[key], before[key as keyof typeof before], key)
  i.uninstall()
  assert.deepEqual(f.readSettings(), before)
})

test('rule 3: a settings file without permissions gets none, and no defaultMode anywhere', () => {
  const f = fakeIntegration()
  openIntegration(f.host).install()
  const s = f.readSettings()
  assert.deepEqual(Object.keys(s).sort(), ['hooks', 'statusLine'])
  assert.equal(JSON.stringify(s).includes('defaultMode'), false)
  assert.equal(JSON.stringify(s).includes('permissions'), false)
})

test('rule 8: the hook secret, settings content and a status line command never reach a log line or an error message', () => {
  const SECRET = 'sk-live-PLANTED-SECRET-42'
  const f = fakeIntegration({ hookSecret: SECRET })
  f.writeSettings({ env: { TOKEN: SECRET }, statusLine: { type: 'command', command: `echo ${SECRET}` }, hooks: { Stop: [{ hooks: [{ type: 'http', url: 'http://127.0.0.1:47322/hooks/old', timeout: 10 }] }] } })
  fs.writeFileSync(f.rcPath, `export TOKEN=${SECRET}\n`)
  const i = openIntegration(f.host)
  const errors: string[] = []
  const attempt = (fn: () => unknown) => {
    try { fn() } catch (e) { errors.push(String((e as Error).message)) }
  }
  attempt(() => i.atStart())
  attempt(() => i.install())
  attempt(() => i.addMissingHooks())
  attempt(() => i.healStaleSecret())
  attempt(() => i.refreshShellBlock())
  attempt(() => i.status())
  attempt(() => i.uninstall())
  // a broken settings file with the secret in it
  fs.writeFileSync(f.settingsFile, `{ "env": { "TOKEN": "${SECRET}" `)
  attempt(() => i.install())
  attempt(() => i.atStart())
  // an edited block with the secret in the rc file
  fs.writeFileSync(f.settingsFile, '{}')
  fs.writeFileSync(f.rcPath, `# >>> hypernova shared terminals\n${SECRET}\n`)
  attempt(() => i.install())
  attempt(() => i.uninstall())
  attempt(() => i.refreshShellBlock())
  assert.ok(f.logs.length >= 5)
  assert.ok(errors.length >= 2)
  assert.equal(JSON.stringify(f.logs).includes(SECRET), false)
  assert.equal(JSON.stringify(f.logs).includes('PLANTED'), false)
  for (const m of errors) assert.equal(m.includes(SECRET), false)
})

test('rule 8: a file error is logged by its code, never its message (which quotes the path)', () => {
  const SECRET = 'path-secret-XYZ'
  const g = fakeIntegration()
  const dirAsFile = path.join(g.dir, SECRET, 'settings.json')
  fs.mkdirSync(dirAsFile, { recursive: true }) // a folder where the file should be: EISDIR
  const f = fakeIntegration({ settingsFile: dirAsFile })
  openIntegration(f.host).atStart()
  assert.deepEqual(f.logs, [['left the hooks alone:', 'EISDIR']])
  const r = fakeIntegration({ rcPath: dirAsFile })
  openIntegration(r.host).refreshShellBlock()
  assert.deepEqual(r.logs, [['left the rc file alone:', 'EISDIR']])
})
