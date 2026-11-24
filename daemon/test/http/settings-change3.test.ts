// Change 3: the settings form's query is `engine` (`agent` before), and the host's route functions get only
// the new `/api/…` paths.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'

const D = DEVICE('d1')

test('change 3: the form’s GET reads engine', async () => {
  const r = await rig()
  try {
    for (const engine of ['claude', 'codex']) {
      const reply = await r.ask('GET', `/api/engines/preferences/all-fields?engine=${engine}`, { token: D })
      assert.equal(reply.status, 200)
      assert.deepEqual(reply.body, { form: engine })
    }
    assert.deepEqual(r.of('settingsForm').map((a) => a[0]), ['claude', 'codex'])
    r.calls.length = 0
    // The old name alone is no longer read.
    const old = await r.ask('GET', '/api/engines/preferences/all-fields?agent=claude', { token: D })
    assert.equal(old.status, 400)
    assert.deepEqual(old.body, { refusal: { cause: 'unknown_engine', sentence: 'That isn’t an agent with settings here.' } })
    assert.equal(r.called('settingsForm'), false)
    // `engine` wins when both are sent.
    const both = await r.ask('GET', '/api/engines/preferences/all-fields?agent=gemini&engine=codex', { token: D })
    assert.deepEqual(both.body, { form: 'codex' })
  } finally {
    await r.close()
  }
})

test('change 3: the host’s route functions get only /api/… paths, the status route included', async () => {
  const given: string[] = []
  const take = async (path: string) => {
    given.push(path)
    return false
  }
  const r = await rig({ versionRoute: take, mcpRoute: take, extrasRoute: take })
  try {
    const fresh = [
      '/api/engines/release', '/api/engines/release/look', '/api/engines/tool-servers', '/api/engines/tool-servers/health',
      '/api/engines/extensions/stores/new', '/api/engines/abilities', '/api/engines/env-vars/drop', '/api/engines/settings-file',
      '/api/engines/settings-file/revert', '/api/engines/rule-lists',
    ]
    const old = [
      '/v1/agents/version', '/v1/agents/version/check', '/v1/agents/mcp', '/v1/agents/mcp/status', '/v1/agents/status',
      '/v1/agents/plugins/marketplaces/add', '/v1/agents/skills', '/v1/agents/env/remove', '/v1/agents/raw', '/v1/agents/raw/undo', '/v1/agents/rules',
    ]
    for (const path of [...fresh, ...old]) await r.ask('GET', path, { token: D })
    assert.ok(given.length > 0)
    for (const p of given) assert.ok(p.startsWith('/api/engines/'), `${p} went to a route function`)
    for (const p of fresh) assert.ok(given.includes(p), `${p} never reached a route function`)
  } finally {
    await r.close()
  }
})
