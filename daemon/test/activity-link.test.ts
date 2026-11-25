// The dictation mark a client puts on a prompt or a new session (`inputMethod: "dictation"`, the wire mapping's
// batch wire-last rows) reaches the Activity ledger as dictated; the original's word `voice` no longer does.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir } from './helpers/e2e.ts'

const scratch = scratchDir('hn-activity-link-', false)
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
for (const d of [process.env.HYPERNOVA_SUPPORT, process.env.HOME, process.env.CLAUDE_CONFIG_DIR]) mkdirSync(d, { recursive: true })

const { noteInbound, ledger } = await import('../src/activity-link.ts')

after(() => {
  ledger().stop()
  rmSync(scratch, { recursive: true, force: true })
})

test('a prompt marked dictation counts as dictated; the old word voice and no mark do not', async () => {
  const phone = { deviceId: 'phone-1', local: false }
  noteInbound(phone, 'dictation')
  noteInbound(phone, 'dictation')
  noteInbound(phone, 'voice')
  noteInbound(phone, undefined)
  const r = await ledger().report('today', { fresh: true })
  assert.equal(r.prompted.viaApp, 4)
  assert.equal(r.prompted.spoken, 2)
})
