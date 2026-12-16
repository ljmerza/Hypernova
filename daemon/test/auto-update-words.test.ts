// `hypernova auto-update` against what the server really answers (updateWire): the command's own tests (cli/commands.test.ts)
// give it an answer they make up, so a field named differently on the two sides passed there and printed "undefined".
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { throwaway } from './helpers/kit.ts'
import { kit } from './cli/setup-kit.ts'
import { cmdAutoUpdate } from '../src/cli/core/index.ts'

await throwaway('hn-auto-update-words-', { clean: true, quiet: true })
const { updateWire } = await import('../src/server-update.ts')

test('auto-update: the last update the server installed, from its own answer', async (t) => {
  const at = Date.UTC(2026, 11, 15, 12, 0)
  const update = updateWire({ auto: true, available: true, reason: null, state: 'idle', target: null, last: { from: '1.3.0', to: '1.4.0', at }, failure: null })
  const k = await kit(t, { status: { update } })
  assert.equal(await cmdAutoUpdate(k.m, k.host, {}, []), 0)
  assert.equal(k.tools.lines.at(-1), `  · Last updated itself from 1.3.0 to 1.4.0, ${new Date(at).toLocaleString()}.`)
})
