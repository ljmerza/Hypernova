import { test } from 'node:test'
import assert from 'node:assert/strict'
import { withNewName } from '../src/old-name.ts'

test('the old word is read as the new one where the server wrote it, and nowhere else', () => {
  const kept = { threads: [{ origin: 'hypernova', cwd: '/srv/hypernova', title: 'hypernova', n: 1, none: null }, { origin: 'terminal' }], stops: { a: { by: 'hypernova', at: 5 }, b: { by: 'claude' } } }
  assert.deepEqual(withNewName(kept), { threads: [{ origin: 'nebrio', cwd: '/srv/hypernova', title: 'hypernova', n: 1, none: null }, { origin: 'terminal' }], stops: { a: { by: 'nebrio', at: 5 }, b: { by: 'claude' } } })
  assert.equal(kept.threads[0]!.origin, 'hypernova', 'what was read isn’t changed')
  for (const v of [null, 3, 'hypernova', []]) assert.deepEqual(withNewName(v), v)
})
