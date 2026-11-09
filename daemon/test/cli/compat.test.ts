import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { cmdSetup, cmdUninstall, commandFileText, serviceUnitText } from '../../src/cli/core/index.ts'
import { writeFile } from './helpers.ts'
import { kit } from './setup-kit.ts'

const TOKEN = 'tok-test-not-real-0001'
const BASHRC = '# my bashrc\nexport EDITOR=vim\nalias ll="ls -l"\n'
const CLAUDE_SETTINGS = '{\n  "theme": "dark",\n  "hooks": {}\n}\n'

/** The files an install from the program this replaces leaves behind. */
function oldInstall(k: Awaited<ReturnType<typeof kit>>): Record<string, string> {
  const m = k.m
  const nodeBin = path.join(m.nodesDir, 'v24.22.1', 'bin', 'node')
  const files: Record<string, string> = {
    [nodeBin]: '#!/bin/sh\n',
    [m.nodeRecord]: nodeBin + '\n',
    [path.join(m.daemonDir, 'install.json')]: '{"source":"package","version":"0.27.0","at":1}\n',
    [path.join(m.daemonDir, 'package.json')]: JSON.stringify({ name: 'hypernova-daemon', version: '0.27.0' }),
    [path.join(m.daemonDir, 'src', 'main.ts')]: '// old daemon\n',
    [m.serviceFile]: '[Unit]\nDescription=old unit\n',
    [m.commandFile]: "#!/bin/sh\n# Hypernova's command (written by `hypernova setup`; old wording)\nexec old\n",
    [path.join(m.stateDir, 'admin-token')]: TOKEN + '\n',
    [path.join(m.stateDir, 'settings.json')]: '{"lanAccess":true,"autoUpdate":false}',
    [path.join(m.stateDir, 'devices.json')]: '[{"id":"d1","name":"Pixel"}]',
    [path.join(m.stateDir, 'client-logs', 'd1', 'a.log')]: 'client\n',
    [path.join(m.stateDir, 'bin', 'hn')]: '#!/bin/sh\n',
    [path.join(k.home, '.bashrc')]: BASHRC,
    [path.join(k.home, '.claude', 'settings.json')]: CLAUDE_SETTINGS,
  }
  for (const [p, text] of Object.entries(files)) writeFile(p, text)
  fs.chmodSync(nodeBin, 0o755)
  return files
}

test('an existing install survives setup, then uninstall removes it', async (t) => {
  const k = await kit(t, { extra: (c) => (c.args[0] === '--version' && c.base === 'node' && c.program !== process.execPath ? { stdout: 'v24.22.1\n' } : undefined) })
  const { m } = k
  const files = oldInstall(k)
  const nodeBin = files[m.nodeRecord].trim()

  // setup over it
  assert.equal(await cmdSetup(m, k.host, { from: k.repo }, []), 0, k.text())
  assert.equal(fs.readFileSync(m.commandFile, 'utf8'), commandFileText(m, nodeBin), 'the recorded node is reused')
  assert.equal(fs.readFileSync(m.serviceFile, 'utf8'), serviceUnitText(m, nodeBin))
  assert.equal(fs.readFileSync(m.nodeRecord, 'utf8'), nodeBin + '\n')
  assert.ok(k.text().includes(`  ✓ Node.js v24.22.1 · ~/${path.relative(k.home, nodeBin)}`))
  for (const name of ['admin-token', 'devices.json', 'client-logs/d1/a.log', 'bin/hn']) {
    assert.equal(fs.readFileSync(path.join(m.stateDir, name), 'utf8'), files[path.join(m.stateDir, name)], name)
  }
  assert.deepEqual(JSON.parse(fs.readFileSync(path.join(m.stateDir, 'settings.json'), 'utf8')), { lanAccess: true, autoUpdate: false, claudeAgents: true })
  assert.equal(fs.readFileSync(path.join(m.daemonDir, 'src', 'main.ts'), 'utf8'), '// the daemon\n')
  assert.equal(JSON.parse(fs.readFileSync(path.join(m.daemonDir, 'install.json'), 'utf8')).version, '0.28.99')
  // The admin token went to the daemon and nowhere else.
  assert.ok(k.d!.requests.every((r) => r.headers.authorization === `Bearer ${TOKEN}` || r.url === '/v1/health'))
  assert.equal(fs.readFileSync(path.join(k.home, '.bashrc'), 'utf8'), BASHRC)
  assert.equal(fs.readFileSync(path.join(k.home, '.claude', 'settings.json'), 'utf8'), CLAUDE_SETTINGS)

  // uninstall --purge
  assert.equal(await cmdUninstall(m, k.host, { yes: true, purge: true }, []), 0)
  for (const gone of [m.commandFile, m.serviceFile, m.programDir, m.nodesDir, m.stateDir, m.logDir]) assert.ok(!fs.existsSync(gone), gone)
  assert.ok(k.text().includes('  ✓ The command, the daemon and its Node.js removed'))
  assert.equal(fs.readFileSync(path.join(k.home, '.bashrc'), 'utf8'), BASHRC)
  assert.equal(fs.readFileSync(path.join(k.home, '.claude', 'settings.json'), 'utf8'), CLAUDE_SETTINGS)

  // Nothing secret was ever printed.
  assert.ok(!k.text().includes(TOKEN))
  assert.ok(!k.text().includes('example.invalid'))
})

test('uninstall without --purge over an old install keeps the state', async (t) => {
  const k = await kit(t)
  oldInstall(k)
  assert.equal(await cmdUninstall(k.m, k.host, { yes: true }, []), 0)
  for (const gone of [k.m.commandFile, k.m.serviceFile, k.m.programDir, k.m.nodesDir, k.m.nodeRecord, path.join(k.m.stateDir, 'bin')]) assert.ok(!fs.existsSync(gone), gone)
  for (const kept of ['admin-token', 'devices.json', 'settings.json', 'client-logs/d1/a.log']) assert.ok(fs.existsSync(path.join(k.m.stateDir, kept)), kept)
  assert.equal(fs.readFileSync(path.join(k.home, '.bashrc'), 'utf8'), BASHRC)
  assert.ok(!k.text().includes(TOKEN))
})
