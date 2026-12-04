// The dictation mark a client puts on a prompt or a new session (`inputMethod: "dictation"`, the wire mapping's
// batch wire-last rows) reaches the Activity ledger as dictated; the original's word `voice` no longer does.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { throwaway } from './helpers/kit.ts'

await throwaway('hn-activity-link-', { real: false, zdot: false, made: ['support', 'home', 'claude'] })

const { noteInbound, ledger } = await import('../src/activity-link.ts')

after(() => {
  ledger().stop()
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
