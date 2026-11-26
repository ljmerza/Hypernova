// Change 5: a provider check with no address is refused `endpoint_missing` (it was `missing_url`).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'

test('change 5: a provider check with no address is refused 400 endpoint_missing', async () => {
  const r = await rig()
  try {
    for (const body of [{ category: 'self_hosted' }, { category: 'self_hosted', endpoint: '   ' }, { category: 'self_hosted', endpoint: null }]) {
      const reply = await r.ask('POST', '/api/backends/try', { token: DEVICE('d1'), body })
      assert.equal(reply.status, 400)
      assert.deepEqual(reply.body, { refusal: { cause: 'endpoint_missing', sentence: 'A custom provider needs a base URL.' } })
    }
    assert.equal(r.called('cleanBaseUrl'), false)
    assert.equal(r.called('checkProvider'), false)
  } finally {
    await r.close()
  }
})
