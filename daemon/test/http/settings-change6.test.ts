// Change 6: the browsing refusal's sentence names the body's key, `openBeyondWorkspaces`.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'

test('change 6: the browsing refusal says "Say openBeyondWorkspaces: true or false."', async () => {
  const r = await rig()
  try {
    for (const body of [{}, { openBeyondWorkspaces: 'true' }, { openBeyondWorkspaces: null }, { browseOutsideProjects: true }]) {
      const reply = await r.ask('POST', '/api/computer/browsing', { token: DEVICE('d1'), body })
      assert.equal(reply.status, 400)
      assert.deepEqual(reply.body, { refusal: { cause: 'setting_wrong', sentence: 'Say openBeyondWorkspaces: true or false.' } })
    }
    assert.equal(r.called('setBrowseOutside'), false)
  } finally {
    await r.close()
  }
})
