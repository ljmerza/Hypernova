import { test } from 'node:test'
import assert from 'node:assert/strict'
import { realpathSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { sep } from 'node:path'
import { makeHost } from './support.ts'

test('the stand-in program path is made up, under the temp folder, never /opt/claude', (t) => {
  const host = makeHost()
  t.after(() => host.cleanup())
  const p = host.findClaude()
  assert.ok(p)
  assert.notEqual(p, '/opt/claude')
  assert.ok(!p.startsWith('/opt/'))
  assert.ok(!/(^|\/)claude$/.test(p))
  const tmp = tmpdir()
  assert.ok(p.startsWith(tmp + sep) || p.startsWith(realpathSync(tmp) + sep), p)
  assert.ok(p.startsWith(host.dir + sep))
})

test('the stand-in environment is built by the test, not process.env', (t) => {
  const host = makeHost()
  t.after(() => host.cleanup())
  assert.notEqual(host.baseEnv(), process.env)
  assert.ok(host.baseEnv().HOME?.startsWith(host.dir))
})
