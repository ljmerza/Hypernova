import { CONFIG_DIR, HOME, SANDBOX, TMP_ROOT } from './sandbox.ts'
import assert from 'node:assert/strict'
import { realpathSync } from 'node:fs'
import { resolve } from 'node:path'
import { test } from 'node:test'
import { openAccount } from '../../src/account/core.ts'
import { assertFakePath, makeHost } from './host.ts'

test('safety: the host gives only the fake, and HOME is a throwaway under the temp folder', async () => {
  assert.ok(SANDBOX.startsWith(TMP_ROOT + '/'), 'sandbox is under the temp folder')
  assert.equal(process.env.HOME, HOME)
  assert.equal(process.env.CLAUDE_CONFIG_DIR, CONFIG_DIR)
  assert.ok(realpathSync(process.env.HOME!).startsWith(TMP_ROOT + '/'), 'HOME is under the temp folder')
  assert.ok(process.env.HOME!.startsWith(SANDBOX + '/'))
  assert.ok(!process.env.HOME!.includes('/home/sealed'))

  const t = makeHost()
  const p = t.host.claudePath()
  assert.ok(p)
  assert.notEqual(resolve(p), '/opt/claude')
  assert.notEqual(realpathSync(p), '/opt/claude')
  assert.ok(realpathSync(p).startsWith(SANDBOX + '/'), 'the claude path is the fake inside the sandbox')
  const env = t.host.claudeEnv()
  assert.ok(env.HOME!.startsWith(SANDBOX + '/'))
  assert.ok(env.CLAUDE_CONFIG_DIR!.startsWith(SANDBOX + '/'))
  assert.throws(() => assertFakePath('/opt/claude'))
  assert.throws(() => assertFakePath('/usr/local/bin/claude'))

  // The status command really runs the fake, with the throwaway home.
  const a = openAccount(t.host)
  await a.check()
  const calls = t.fake.calls()
  assert.equal(calls.length, 1)
  assert.deepEqual(calls[0].args, ['auth', 'status', '--json'])
  assert.ok(calls[0].home.startsWith(SANDBOX + '/'))
  assert.ok(calls[0].config!.startsWith(SANDBOX + '/'))
})
