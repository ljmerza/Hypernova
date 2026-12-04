// The plugin pages' answers in the wire's names (agent-extras.ts), with Claude Code's own CLI stood in for: a plugin
// row's trouble is `issue` and an option's text is `about`, the words the app reads (AgentExtras.kt).
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { callDaemon } from './helpers/e2e.ts'
import { pairedDaemon, standInClaude, throwaway } from './helpers/kit.ts'

const place = await throwaway('hn-extras-names-', { real: false, ports: true, made: ['home'] })
standInClaude(place)
const API = place.api!
const { settings } = await import('../src/store.ts')
const { useExtrasCli } = await import('../src/agent-extras.ts')
settings.lanAccess = false
const TOKEN = 'extras-names-test-device-token-0123456789'
const daemon = await pairedDaemon({ token: TOKEN, phone: { name: 'Pixel', model: 'Pixel 9' }, start: 'later' })

/** What Claude Code's `plugin` commands print, as JSON. */
const printed: Record<string, unknown> = {
  'plugin list --json': [{ id: 'broken@testmp', version: '1.0.0', scope: 'user', enabled: true, errors: [{ message: 'Its manifest could not be read.' }] }],
  'plugin marketplace list --json': [],
  'plugin details hello@testmp': 'hello\n',
  'plugin configure hello@testmp --json': { schema: { apiBase: { title: 'API base', description: 'Where it sends its requests.' } }, configured: [], inputs: {} },
}

before(async () => {
  useExtrasCli(async (_agent, args) => {
    const out = printed[args.join(' ')]
    return out === undefined ? { code: 1, stdout: '', stderr: 'unknown' } : { code: 0, stdout: typeof out === 'string' ? out : JSON.stringify(out), stderr: '' }
  })
  await daemon.open()
})
after(async () => {
  useExtrasCli(null)
  await daemon.close()
})

test('a plugin row says what went wrong with it as issue', async () => {
  const r = await callDaemon(API, TOKEN, 'GET', '/api/engines/extensions?engine=claude')
  assert.equal(r.status, 200, r.text)
  const row = r.json.extensions.find((p: any) => p.ref === 'broken@testmp')
  assert.equal(row.issue, 'Its manifest could not be read.')
  assert.equal('problem' in row, false)
})

test('a plugin option says what it is as about', async () => {
  const r = await callDaemon(API, TOKEN, 'GET', '/api/engines/extensions/one?engine=claude&extension=hello@testmp')
  assert.equal(r.status, 200, r.text)
  const option = r.json.alternatives.find((o: any) => o.field === 'apiBase')
  assert.equal(option.heading, 'API base')
  assert.equal(option.about, 'Where it sends its requests.')
  assert.equal('description' in option, false)
})
