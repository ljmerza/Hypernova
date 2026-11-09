import { homeIsThrowaway, tempHome } from '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { homedir, tmpdir } from 'node:os'
import { realpathSync } from 'node:fs'

test('guard: HOME is a throwaway folder under the temp folder', () => {
  assert.ok(homeIsThrowaway(), `HOME is ${process.env.HOME}`)
  assert.equal(homedir(), tempHome)
  const tmp = realpathSync(tmpdir())
  assert.ok(realpathSync(homedir()).startsWith(tmp + '/'))
  assert.notEqual(realpathSync(homedir()), tmp)
})
