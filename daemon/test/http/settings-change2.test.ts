// Change 2: the browsing setting's GET answer is keyed `browsing`, as its POST answer is.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'

test('change 2: the GET and POST answers of /api/computer/browsing have the same key', async () => {
  const r = await rig()
  try {
    const got = await r.ask('GET', '/api/computer/browsing', { token: DEVICE('d1') })
    const set = await r.ask('POST', '/api/computer/browsing', { token: DEVICE('d1'), body: { openBeyondWorkspaces: true } })
    assert.equal(got.status, 200)
    assert.equal(set.status, 200)
    assert.deepEqual(Object.keys(got.body), ['browsing'])
    assert.deepEqual(Object.keys(set.body), Object.keys(got.body))
    assert.deepEqual(got.body.browsing, set.body.browsing)
  } finally {
    await r.close()
  }
})
