import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as os from 'node:os'
import * as path from 'node:path'
import { REAL, standInTools, testMachine, underTemp } from './helpers.ts'

test('a test machine’s HOME is a throwaway folder under the system temp folder', (t) => {
  const { m, home } = testMachine(t)
  assert.ok(underTemp(home))
  assert.ok(underTemp(m.home))
  assert.equal(m.env.HOME, home)
  assert.notEqual(m.home, os.homedir())
  assert.ok(m.env.PATH!.startsWith(path.join(home, 'fakebin') + ':'))
  assert.ok(m.stateDir.startsWith(home + path.sep))
  assert.ok(m.serviceFile.startsWith(home + path.sep))
  assert.ok(m.commandFile.startsWith(home + path.sep))
})

test('the stand-in tools refuse systemctl, loginctl, sudo and launchctl without a stand-in answer', async () => {
  const tools = standInTools()
  for (const p of ['systemctl', '/usr/bin/systemctl', 'loginctl', 'sudo', 'launchctl', '/bin/launchctl']) {
    await assert.rejects(tools.exec(p, ['--version']), /guard/)
  }
})

test('the stand-in tools refuse claude without a stand-in answer, and /opt/claude always', async () => {
  const tools = standInTools({ answer: (c) => (c.program === '/opt/claude' ? { code: 0 } : undefined) })
  await assert.rejects(tools.exec('claude', ['--version']), /guard/)
  await assert.rejects(tools.exec('/somewhere/claude', []), /guard/)
  await assert.rejects(tools.exec('/opt/claude', ['--version']), /guard/)
})

test('the stand-in tools never really run a guarded program, even when asked to', async () => {
  const tools = standInTools({ answer: () => REAL })
  for (const p of ['systemctl', 'loginctl', 'sudo', 'launchctl', 'claude']) {
    await assert.rejects(tools.exec(p, ['--version']), /guard/)
  }
  await assert.rejects(tools.exec('curl', ['--version']), /guard/)
})

test('stand-in answers default to exit 0 with empty output, and calls are recorded', async () => {
  const tools = standInTools({ answer: (c) => (c.base === 'systemctl' ? { code: 3, stdout: 'inactive' } : undefined) })
  assert.deepEqual(await tools.exec('true-ish', []), { code: 0, stdout: '', stderr: '', notFound: false })
  assert.deepEqual(await tools.exec('systemctl', ['--user', 'is-active']), { code: 3, stdout: 'inactive', stderr: '', notFound: false })
  assert.equal(tools.calls.length, 2)
  assert.deepEqual(tools.calls[1].args, ['--user', 'is-active'])
})
