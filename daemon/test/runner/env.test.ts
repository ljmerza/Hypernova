import { test } from 'node:test'
import assert from 'node:assert/strict'
import { SCRUBBED_ENV } from '../../src/runner/core.ts'
import { setup } from './support.ts'

const NAMES = [
  'CLAUDECODE', 'CLAUDE_CODE_CHILD_SESSION', 'CLAUDE_CODE_SESSION_ID', 'CLAUDE_CODE_MESSAGING_SOCKET',
  'CLAUDE_CODE_MESSAGING_TOKEN', 'CLAUDE_PID', 'CLAUDE_CODE_ENTRYPOINT', 'CLAUDE_CODE_SESSION_ATTENDED',
  'CLAUDE_EFFORT', 'CLAUDE_CODE_EXECPATH', 'ANTHROPIC_BASE_URL', 'ANTHROPIC_AUTH_TOKEN', 'ANTHROPIC_MODEL',
]

test('SCRUBBED_ENV is exactly the listed names', () => {
  assert.deepEqual([...SCRUBBED_ENV].sort(), [...NAMES].sort())
  assert.equal(SCRUBBED_ENV.length, NAMES.length)
})

test('childEnv scrubs, drops undefined, lets extra win, always sets HYPERNOVA_MANAGED', (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  const base: Record<string, string | undefined> = { PATH: '/bin', KEEP: 'yes', GONE: undefined, HYPERNOVA_MANAGED: '0', SHARED: 'base' }
  for (const n of NAMES) base[n] = 'parent'
  host.env = base
  const snapshot = { ...base }
  const childEnv = runner.childEnv
  const out = childEnv({ SHARED: 'extra', NEW: 'n', HYPERNOVA_MANAGED: 'x' })
  for (const n of NAMES) assert.ok(!(n in out), n)
  assert.ok(!('GONE' in out))
  assert.equal(out.PATH, '/bin')
  assert.equal(out.KEEP, 'yes')
  assert.equal(out.SHARED, 'extra')
  assert.equal(out.NEW, 'n')
  assert.equal(out.HYPERNOVA_MANAGED, '1')
  assert.deepEqual(base, snapshot)
  assert.notEqual(out, base)
})

test('childEnv: extra may set a scrubbed name (a provider base URL)', (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  host.env = { ANTHROPIC_BASE_URL: 'parent' }
  assert.deepEqual(runner.childEnv({ ANTHROPIC_BASE_URL: 'provider' }), { ANTHROPIC_BASE_URL: 'provider', HYPERNOVA_MANAGED: '1' })
})
