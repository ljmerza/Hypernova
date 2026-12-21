// Saved accounts through the real routes (docs/PROTOCOL.md, "Saved accounts"): a paired device, and the admin token on the local port (as the
// `hypernova accounts` command uses it), list, save, switch with the server's ask first, rename, main and remove. The sign-in files are fakes in
// the test's own Claude Code folder; no real sign-in, no real folder, no network. Codex isn't installed here, so it isn't listed.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { callDaemon } from '../helpers/e2e.ts'
import { pairedDaemon, standInClaude, throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-logins-route-', { real: true, clean: true, quiet: true, ports: true, codex: 'codex' })
standInClaude(place)
const daemon = await pairedDaemon({ token: 'logins-device-token-0123456789' })
const call = daemon.call

const creds = join(place.claude!, '.credentials.json')
const config = join(place.claude!, '.claude.json')
const credsText = (tag: string) => JSON.stringify({ claudeAiOauth: { accessToken: `sk-ant-oat01-FAKE-${tag}-a`, refreshToken: `sk-ant-ort01-FAKE-${tag}-r`, expiresAt: 4102444800000, scopes: ['user:inference'], subscriptionType: 'pro' } })
const signIn = (who: string, tag: string) => {
  writeFileSync(creds, credsText(tag))
  chmodSync(creds, 0o600)
  writeFileSync(config, JSON.stringify({ mcpServers: { notes: { command: 'x' } }, oauthAccount: { accountUuid: `${who}-uuid`, emailAddress: `${who}@example.invalid` } }, null, 2) + '\n')
}
const claudeOf = (j: any) => j.engines.find((e: any) => e.engine === 'claude')

test('a stranger is refused, and a paired device sees the list with no token in it', async () => {
  assert.equal((await daemon.callAs(null, 'GET', '/api/accounts')).status, 401)
  signIn('one', 'one')
  const r = await call('GET', '/api/accounts')
  assert.equal(r.status, 200, r.text)
  assert.deepEqual(r.json.engines.map((e: any) => e.engine), ['claude'])
  assert.deepEqual(claudeOf(r.json).live, { state: 'unsaved', id: null, email: 'one@example.invalid' })
  assert.ok(!r.text.includes('FAKE'))
})

test('save, then a switch asks first in the server’s words and swaps only with sure; a refusal comes with its cause', async () => {
  const saved = await call('POST', '/api/accounts/claude/save', { name: 'Home' })
  assert.equal(saved.status, 200, saved.text)
  assert.equal(saved.json.did, 'saved')
  assert.equal(claudeOf(saved.json).accounts[0].main, true)
  signIn('two', 'two')
  assert.equal((await call('POST', '/api/accounts/claude/save', { name: 'Work' })).status, 200)
  assert.equal((await call('POST', '/api/accounts/claude/save', { name: 'Work2' })).json.refusal.cause, 'already_saved')

  const asked = await call('POST', '/api/accounts/claude/switch', { account: 'Home' })
  assert.equal(asked.status, 403, asked.text)
  assert.equal(asked.json.refusal.cause, 'confirm_needed')
  assert.match(asked.json.refusal.sentence, /from “Work” to “Home”/)
  assert.match(asked.json.refusal.sentence, /No Claude Code session is running now/)
  assert.equal(readFileSync(creds, 'utf8'), credsText('two'), 'nothing swapped before the yes')

  const done = await call('POST', '/api/accounts/claude/switch', { account: 'Home', sure: true })
  assert.equal(done.status, 200, done.text)
  assert.equal(done.json.did, 'switched')
  assert.equal(readFileSync(creds, 'utf8'), credsText('one'))
  assert.equal(JSON.parse(readFileSync(config, 'utf8')).oauthAccount.emailAddress, 'one@example.invalid')
  assert.deepEqual(claudeOf(done.json).accounts.map((a: any) => [a.name, a.live]), [['Home', true], ['Work', false]])

  assert.equal((await call('POST', '/api/accounts/claude/remove', { account: 'Home' })).json.refusal.cause, 'live_account')
  assert.equal((await call('POST', '/api/accounts/claude/switch', {})).json.refusal.cause, 'account_missing')
  assert.equal((await call('POST', '/api/accounts/claude/switch', { account: 'Nobody', sure: true })).status, 404)
  assert.equal((await call('POST', '/api/accounts/codex/save', { name: 'x' })).status, 404, 'an engine that isn’t here')
})

test('rename, main and remove; and the same routes answer the admin token on the local port, as the command asks', async () => {
  const renamed = await call('POST', '/api/accounts/claude/rename', { account: 'Work', name: 'Office' })
  assert.equal(renamed.json.did, 'renamed')
  assert.equal((await call('POST', '/api/accounts/claude/rename', { account: 'Office', name: 'home' })).json.refusal.cause, 'name_taken')
  const admin = readFileSync(join(place.support, 'admin-token'), 'utf8').trim()
  const viaCommand = await callDaemon(daemon.local, admin, 'POST', '/api/accounts/claude/main', { account: 'Office' })
  assert.equal(viaCommand.status, 200, viaCommand.text)
  assert.deepEqual(claudeOf(viaCommand.json).accounts.map((a: any) => [a.name, a.main]), [['Home', false], ['Office', true]])
  assert.equal((await callDaemon(daemon.local, admin, 'GET', '/api/accounts')).status, 200)
  assert.equal((await call('POST', '/api/accounts/claude/switch', { main: true, sure: true })).json.did, 'switched')
  const gone = await call('POST', '/api/accounts/claude/remove', { account: 'Home' })
  assert.equal(gone.json.did, 'removed', gone.text)
  assert.deepEqual(claudeOf(gone.json).accounts.map((a: any) => a.name), ['Office'])
})
