// R3, R4: the LaunchAgent's property list.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as path from 'node:path'
import { CARRIED_VARS } from '../../src/cli/core/index.ts'
import { agentPath, plistText, stderrLog } from '../../src/cli/launchd.ts'
import { LAUNCH_LABEL } from '../../src/platform.ts'
import { disposeAfter, makeWorld, plistValue, xmlBalanced } from './world.ts'

function arrayStrings(text: string, key: string): string[] | null {
  const m = new RegExp(`<key>${key}</key>\\s*<array>([\\s\\S]*?)</array>`).exec(text)
  if (!m) return null
  return [...m[1].matchAll(/<string>([^<]*)<\/string>/g)].map((x) => x[1])
}

function envDict(text: string): string {
  const m = /<key>EnvironmentVariables<\/key>\s*<dict>([\s\S]*?)<\/dict>/.exec(text)
  assert.ok(m, 'an EnvironmentVariables dict')
  return m[1]
}

test('R3: the property list holds every part the LaunchAgent needs and is well formed', (t) => {
  const w = disposeAfter(t, makeWorld())
  const node = '/Users/odalys/.hn-node/v24.23.4/bin/node'
  const text = plistText(w.m, node)

  const lines = text.split('\n')
  assert.match(lines[0], /^<\?xml version="1\.0" encoding="UTF-8"\?>$/)
  const doctype = text.indexOf('<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN"')
  const plistOpen = text.indexOf('<plist version="1.0">')
  assert.ok(doctype > 0 && plistOpen > doctype, 'Apple’s document type, then the plist element')
  assert.match(text, /<plist version="1\.0">\s*(<!--[\s\S]*?-->\s*)*<dict>/)
  assert.match(text, /<\/dict>\s*<\/plist>\s*$/)
  assert.equal(text.match(/<plist[\s>]/g)?.length, 1)

  assert.equal(plistValue(text, 'Label'), LAUNCH_LABEL)
  const args = arrayStrings(text, 'ProgramArguments')
  assert.deepEqual(args, [node, '--disable-warning=ExperimentalWarning', path.join(w.m.daemonDir, 'src', 'main.ts')])
  assert.ok(args![2].endsWith(path.join('app', 'daemon', 'src', 'main.ts')))
  assert.equal(plistValue(text, 'WorkingDirectory'), w.m.daemonDir)
  for (const key of ['RunAtLoad', 'KeepAlive', 'AbandonProcessGroup']) {
    assert.match(text, new RegExp(`<key>${key}</key>\\s*<true/>`), key)
  }
  assert.match(text, /<key>ThrottleInterval<\/key>\s*<integer>10<\/integer>/)
  assert.equal(plistValue(text, 'ProcessType'), 'Interactive')
  assert.equal(plistValue(text, 'StandardOutPath'), '/dev/null')
  assert.equal(plistValue(text, 'StandardErrorPath'), stderrLog(w.m))
  assert.equal(stderrLog(w.m), path.join(w.m.logDir, 'daemon.stderr.log'))

  const env = envDict(text)
  assert.equal(plistValue(env, 'PATH'), agentPath(w.m, node))
  assert.equal(plistValue(env, 'HOME'), w.home)
  assert.equal(plistValue(env, 'LANG'), 'en_US.UTF-8')

  assert.deepEqual(xmlBalanced(text), { ok: true, why: '' })
})

test('R4: &, < and > are escaped in every value, and only carried variables that are set appear', (t) => {
  const appDir = '/Volumes/R&D <apps>/hypernova'
  const logs = '/Volumes/R&D <apps>/logs > here'
  const w = disposeAfter(t, makeWorld({ env: { HYPERNOVA_APP: appDir, HYPERNOVA_LOGS: logs } }))
  assert.ok(CARRIED_VARS.includes('HYPERNOVA_APP') && CARRIED_VARS.includes('HYPERNOVA_LOGS'))
  const node = '/opt/n&v <24>/bin/node'
  const m = { ...w.m, logDir: logs }
  const text = plistText(m, node)

  const esc = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  assert.equal(m.daemonDir, path.join(appDir, 'daemon'))
  for (const raw of [appDir, logs, node]) {
    assert.ok(!text.includes(raw), `the raw value ${raw} is not in the list`)
    assert.ok(text.includes(esc(raw)), `the escaped value of ${raw} is in the list`)
  }
  assert.equal(plistValue(text, 'WorkingDirectory'), esc(path.join(appDir, 'daemon')))
  assert.deepEqual(arrayStrings(text, 'ProgramArguments'), [esc(node), '--disable-warning=ExperimentalWarning', esc(path.join(appDir, 'daemon', 'src', 'main.ts'))])
  assert.equal(plistValue(text, 'StandardErrorPath'), esc(path.join(logs, 'daemon.stderr.log')))
  const env = envDict(text)
  assert.equal(plistValue(env, 'HYPERNOVA_APP'), esc(appDir))
  assert.equal(plistValue(env, 'HYPERNOVA_LOGS'), esc(logs))
  assert.equal(plistValue(env, 'PATH'), esc(agentPath(m, node)))
  assert.equal(env.match(/<key>HYPERNOVA_/g)?.length, 2)
  assert.deepEqual(xmlBalanced(text), { ok: true, why: '' })

  const plain = disposeAfter(t, makeWorld())
  for (const name of CARRIED_VARS) assert.equal(plain.m.env[name], undefined)
  const none = plistText(plain.m, '/usr/local/bin/node')
  assert.ok(!none.includes('<key>HYPERNOVA_'), 'no HYPERNOVA_ key when none is set')
})

test('R4: HYPERNOVA_API_PORT set in the machine’s env is carried into the list with its value', (t) => {
  const port = '47913'
  const w = disposeAfter(t, makeWorld({ env: { HYPERNOVA_API_PORT: port }, ports: { apiPort: Number(port), localPort: 1 } }))
  assert.ok(CARRIED_VARS.includes('HYPERNOVA_API_PORT'))
  assert.equal(w.m.env.HYPERNOVA_API_PORT, port)
  const text = plistText(w.m, '/opt/homebrew/bin/node')
  const env = envDict(text)
  assert.equal(plistValue(env, 'HYPERNOVA_API_PORT'), port)
  assert.equal(env.match(/<key>HYPERNOVA_/g)?.length, 1, 'only the one carried variable that is set')
  assert.equal(plistValue(env, 'HOME'), w.home)
  assert.deepEqual(xmlBalanced(text), { ok: true, why: '' })
})
