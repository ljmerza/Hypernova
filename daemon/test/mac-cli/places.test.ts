// R1, R2, R5, R6: where things go on a Mac, the service's names and hints, and the PATH lines.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import { agentPath, restartHint, serviceName, startHint } from '../../src/cli/launchd.ts'
import { LAUNCH_LABEL, MAC_PATH_LINE, launchAgentsDir, places } from '../../src/platform.ts'
import { TARGET, UID, disposeAfter, makeWorld } from './world.ts'

test('R1: a Mac keeps its state, logs, agent, command and daemon in the Mac places under the home', (t) => {
  const w = disposeAfter(t, makeWorld())
  const { m, home } = w
  assert.equal(m.stateDir, path.join(home, 'Library', 'Application Support', 'Hypernova'))
  assert.equal(m.logDir, path.join(home, 'Library', 'Logs', 'Hypernova'))
  assert.equal(m.serviceDir, launchAgentsDir(home))
  assert.equal(m.serviceDir, path.join(home, 'Library', 'LaunchAgents'))
  assert.equal(m.serviceFile, path.join(launchAgentsDir(home), `${LAUNCH_LABEL}.plist`))
  assert.equal(m.commandFile, path.join(home, '.local', 'bin', 'hypernova'))
  assert.equal(m.daemonDir, path.join(m.stateDir, 'app', 'daemon'))
})

test('R1: HYPERNOVA_SUPPORT and HYPERNOVA_LOGS replace the Mac state and log folders exactly', () => {
  const home = '/Users/sample-person'
  const env = { HOME: home, HYPERNOVA_SUPPORT: '/Volumes/Spare/hn-state', HYPERNOVA_LOGS: '/Volumes/Spare/hn-logs' }
  assert.deepEqual(places('darwin', env, home), { support: '/Volumes/Spare/hn-state', logs: '/Volumes/Spare/hn-logs' })
})

test('R2: the service name and start/restart hints are launchd ones on a Mac and systemd ones on Linux', () => {
  const mac = { os: 'darwin' as const, uid: UID }
  const linux = { os: 'linux' as const, uid: UID }
  assert.equal(serviceName(mac), LAUNCH_LABEL)
  assert.equal(startHint(mac), `launchctl kickstart -k ${TARGET}`)
  assert.equal(restartHint(mac), `launchctl kickstart -k ${TARGET}`)
  assert.equal(TARGET, `gui/${UID}/${LAUNCH_LABEL}`)
  assert.equal(serviceName(linux), 'hypernova.service')
  assert.equal(startHint(linux), 'systemctl --user start hypernova')
  assert.equal(restartHint(linux), 'systemctl --user restart hypernova')
})

test('R5: a Node in a fixed folder appears once, at the front of the agent PATH', () => {
  const m = { home: '/Users/sample-person' }
  assert.equal(
    agentPath(m, '/usr/local/bin/node'),
    '/usr/local/bin:/Users/sample-person/.local/bin:/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin',
  )
  assert.equal(
    agentPath(m, '/opt/homebrew/bin/node'),
    '/opt/homebrew/bin:/Users/sample-person/.local/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin',
  )
})

test('R5: a Node in its own folder in the home leads the agent PATH, then ~/.local/bin, then Homebrew', () => {
  const m = { home: '/Users/sample-person' }
  const node = '/Users/sample-person/Library/Application Support/Hypernova/node/v24.23.4/bin/node'
  const parts = agentPath(m, node).split(':')
  assert.deepEqual(parts, [
    path.dirname(node), '/Users/sample-person/.local/bin', '/opt/homebrew/bin', '/usr/local/bin', '/usr/bin', '/bin', '/usr/sbin', '/sbin',
  ])
})

function pathAfterMacLine(home: string, givenPath: string): string {
  // The one real program these tests start: /bin/bash, with an environment built here.
  return execFileSync('/bin/bash', ['-c', `${MAC_PATH_LINE}\nprintf '%s' "$PATH"`], {
    env: { HOME: home, PATH: givenPath }, encoding: 'utf8', timeout: 10000,
  })
}

test('R6: the Mac shell line puts ~/.local/bin in front only when PATH lacks it', (t) => {
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'hn-mac-cli-path-'))
  t.after(() => fs.rmSync(scratch, { recursive: true, force: true }))
  const home = path.join(scratch, 'Users', 'sample-person')
  fs.mkdirSync(home, { recursive: true })
  const local = path.join(home, '.local', 'bin')

  assert.equal(pathAfterMacLine(home, '/usr/bin:/bin:/usr/sbin'), `${local}:/usr/bin:/bin:/usr/sbin`)
  const already = `/usr/bin:${local}:/bin`
  assert.equal(pathAfterMacLine(home, already), already)
})
