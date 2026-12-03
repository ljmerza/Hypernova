// What the status reading starts Claude Code with (owner, 2026-11-19): hooks off and nothing else on its command
// line, so no `apiKeyHelper` (Claude Code 2.1.329 reads even an empty one as a key helper and says Code Mode is off),
// and the probes' variables less DISABLE_TELEMETRY (else /status lists features the owner's sessions have as missing).
// The probes that open a project's folder keep their guard. Every folder is a scratch one; no program runs.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir } from '../helpers/e2e.ts'

const scratch = scratchDir('hn-status-flags-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
mkdirSync(process.env.HOME, { recursive: true })
mkdirSync(process.env.CLAUDE_CONFIG_DIR, { recursive: true })

const { STATUS_ENV, STATUS_FLAGS, statusHost } = await import('../../src/claude-status.ts')
const { PROBE_VARS: PROBE_ENV } = await import('../../src/usage/probe/probe.ts')
const { guardArgs } = await import('../../src/mcp-probe.ts')

after(() => rmSync(scratch, { recursive: true, force: true }))

test('the status reading names no apiKeyHelper: its command line is hooks off and nothing else', async () => {
  const flags = await statusHost.guardFlags(statusHost.folder)
  assert.deepEqual(flags, [...STATUS_FLAGS])
  assert.equal(flags.length, 2)
  assert.equal(flags[0], '--settings')
  assert.deepEqual(JSON.parse(flags[1]!), { disableAllHooks: true })
  assert.ok(!flags.join(' ').includes('apiKeyHelper'))
})

test('its variables are the probes’ less DISABLE_TELEMETRY; the updater and error reports stay off', () => {
  assert.equal(statusHost.env, STATUS_ENV)
  assert.equal('DISABLE_TELEMETRY' in STATUS_ENV, false)
  assert.equal(STATUS_ENV.DISABLE_AUTOUPDATER, '1')
  assert.equal(STATUS_ENV.DISABLE_ERROR_REPORTING, '1')
  for (const [name, value] of Object.entries(PROBE_ENV)) if (name !== 'DISABLE_TELEMETRY') assert.equal(STATUS_ENV[name], value, name)
  assert.equal(PROBE_ENV.DISABLE_TELEMETRY, '1', 'the usage probe keeps it')
})

test('a probe that opens a project’s folder still names a helper, so a folder’s own never runs', async () => {
  const project = join(scratch, 'project')
  mkdirSync(project, { recursive: true })
  const settings = JSON.parse((await guardArgs(project)).settings!)
  assert.equal(settings.disableAllHooks, true)
  assert.equal('apiKeyHelper' in settings, true)
})
