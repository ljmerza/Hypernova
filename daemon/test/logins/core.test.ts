// Saved sign-ins (docs/PROTOCOL.md, "Saved accounts"): save, switch, identity, remove, rename and main, over fake credential files in a
// throwaway home. Nothing here reads or writes a real ~/.claude, ~/.claude.json or ~/.codex, and every token is a made-up word.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, mkdirSync, readFileSync, rmSync, statSync, utimesSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import {
  claudeConfigNow, claudeCredsNow, codexAuth, codexAuthNow, claudeCreds, filesUnder, modeOfFile, renewClaude, signInClaude, signInCodex, world,
} from './fakes.ts'

const refusedWith = async (p: Promise<unknown>, status: number, code: string): Promise<any> => {
  try {
    await p
  } catch (e: any) {
    assert.equal(e.status, status, `${e.code}: ${e.message}`)
    assert.equal(e.code, code, e.message)
    return e
  }
  assert.fail(`expected a refusal ${status} ${code}`)
}
const claudeOf = (v: any) => v.engines.find((e: any) => e.engine === 'claude')
const codexOf = (v: any) => v.engines.find((e: any) => e.engine === 'codex')

// ─── 1, 3. What's saved, and which is live ──────────────────────────────────────────────────────────────────────

test('a sign-in nothing has saved shows as not saved yet, with its email, and no token anywhere in the view', async () => {
  const w = world()
  signInClaude(w, 'one')
  const v = await w.logins.view()
  const c = claudeOf(v)
  assert.deepEqual({ available: c.available, why: c.why, accounts: c.accounts, live: c.live }, {
    available: true, why: null, accounts: [], live: { state: 'unsaved', id: null, email: 'one@example.invalid' },
  })
  assert.ok(!JSON.stringify(v).includes('FAKE'), 'a token never reaches a view')
})

test('no sign-in at all: the live part says none', async () => {
  const w = world()
  assert.deepEqual(claudeOf(await w.logins.view()).live, { state: 'none', id: null, email: null })
  assert.deepEqual(codexOf(await w.logins.view()).live, { state: 'none', id: null, email: null })
})

test('save keeps the live sign-in under the name given: the first becomes main, and the files are the owner’s alone', async () => {
  const w = world()
  signInClaude(w, 'one')
  const v = await w.logins.save('claude', '  Home  ')
  const c = claudeOf(v.engines ? v : await w.logins.view())
  assert.equal(v.did, 'saved')
  assert.deepEqual(c.accounts.map((a: any) => ({ name: a.name, email: a.email, main: a.main, live: a.live })), [{ name: 'Home', email: 'one@example.invalid', main: true, live: true }])
  assert.equal(c.live.state, 'saved')
  assert.equal(c.live.id, c.accounts[0].id)
  assert.ok(!JSON.stringify(v).includes('FAKE'))
  assert.equal(modeOfFile(w.saved), 0o700)
  assert.equal(modeOfFile(join(w.saved, 'claude')), 0o700)
  const files = filesUnder(w.saved)
  assert.ok(files.length >= 1)
  for (const f of files) assert.equal(modeOfFile(join(w.saved, f)), 0o600, f)
  assert.equal(files.filter((f) => f.startsWith('claude/')).length >= 1, true)
  // The live files weren't touched.
  assert.equal(claudeCredsNow(w), claudeCreds('one'))
})

test('save refuses what can’t be kept safely: nothing signed in, one saved already, a name taken, a bad name, no way to tell who', async () => {
  const w = world()
  await refusedWith(w.logins.save('claude', 'Home'), 409, 'no_live')
  signInClaude(w, 'one')
  await refusedWith(w.logins.save('claude', ''), 400, 'name_wrong')
  await refusedWith(w.logins.save('claude', 'a'.repeat(41)), 400, 'name_wrong')
  await refusedWith(w.logins.save('claude', 'bad\nname'), 400, 'name_wrong')
  await w.logins.save('claude', 'Home')
  const again = await refusedWith(w.logins.save('claude', 'Other'), 409, 'already_saved')
  assert.match(again.message, /“Home”/)
  signInClaude(w, 'two')
  await refusedWith(w.logins.save('claude', 'home'), 409, 'name_taken')
  // A sign-in whose config says no account: the credentials alone don't tell whose they are.
  writeFileSync(w.claudeConfig, JSON.stringify({ numStartups: 1 }))
  await refusedWith(w.logins.save('claude', 'Work'), 409, 'no_identity')
  assert.equal(claudeOf(await w.logins.view()).live.state, 'unknown')
})

test('which account is live is told from the sign-in’s own account, not from what was last switched to', async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  let c = claudeOf(await w.logins.view())
  assert.deepEqual(c.accounts.map((a: any) => [a.name, a.live, a.main]), [['Home', false, true], ['Work', true, false]])
  // A sign-in done by hand, outside Hypernova: back to the first account, then to one never saved.
  signInClaude(w, 'one', 'one-again')
  c = claudeOf(await w.logins.view())
  assert.deepEqual(c.accounts.map((a: any) => [a.name, a.live]), [['Home', true], ['Work', false]])
  signInClaude(w, 'three')
  c = claudeOf(await w.logins.view())
  assert.deepEqual(c.accounts.map((a: any) => a.live), [false, false])
  assert.deepEqual(c.live, { state: 'unsaved', id: null, email: 'three@example.invalid' })
})

// ─── 2. Switch ───────────────────────────────────────────────────────────────────────────────────────────────

test('switching saves the live sign-in back first (it may have been renewed), then swaps in the other; a renewal in between is kept', async () => {
  const w = world()
  signInClaude(w, 'one', 'one-v1')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two', 'two-v1')
  await w.logins.save('claude', 'Work')
  // Work is live, and Claude Code renews it.
  renewClaude(w, 'two-v2')
  const done = await w.logins.switchTo('claude', { account: 'Home' }, true)
  assert.equal(done.did, 'switched')
  assert.equal(claudeCredsNow(w), claudeCreds('one-v1'), 'Home’s saved sign-in is live now, as it was saved')
  assert.equal(claudeConfigNow(w).oauthAccount.emailAddress, 'one@example.invalid')
  assert.equal(claudeConfigNow(w).oauthAccount.accountUuid, '11111111-1111-4111-8111-111111111111')
  assert.deepEqual(claudeConfigNow(w).mcpServers, { notes: { command: 'notes-server' } }, 'the rest of Claude Code’s config stays')
  assert.equal(claudeConfigNow(w).numStartups, 3)
  assert.deepEqual(claudeOf(done).accounts.map((a: any) => [a.name, a.live]), [['Home', true], ['Work', false]])
  // Home is renewed while live, then back to Work: Work comes back as it was renewed, and Home's renewal is kept too.
  renewClaude(w, 'one-v2')
  await w.logins.switchTo('claude', { account: 'Work' }, true)
  assert.equal(claudeCredsNow(w), claudeCreds('two-v2'), 'the renewal made before the first switch was kept')
  await w.logins.switchTo('claude', { account: 'Home' }, true)
  assert.equal(claudeCredsNow(w), claudeCreds('one-v2'), 'and the renewal of the other one')
})

test('switch to main, by the word instead of a name; switching to the one that is live changes nothing but keeps its renewal', async () => {
  const w = world()
  signInClaude(w, 'one', 'one-v1')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two', 'two-v1')
  await w.logins.save('claude', 'Work')
  await w.logins.switchTo('claude', { main: true }, true)
  assert.equal(claudeCredsNow(w), claudeCreds('one-v1'))
  renewClaude(w, 'one-v2')
  const same = await w.logins.switchTo('claude', { account: 'Home' }, true)
  assert.equal(same.did, 'already')
  assert.equal(claudeCredsNow(w), claudeCreds('one-v2'))
  // Its saved copy took the renewal: switching away and back brings it.
  await w.logins.switchTo('claude', { account: 'Work' }, true)
  await w.logins.switchTo('claude', { main: true }, true)
  assert.equal(claudeCredsNow(w), claudeCreds('one-v2'))
})

test('the switch asks first in the server’s words: the accounts, how many sessions run, that none is stopped; and it changes nothing until yes', async () => {
  const w = world({ running: (e: string) => (e === 'claude' ? 2 : 0) })
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  const e = await refusedWith(w.logins.switchTo('claude', { account: 'Home' }, false), 403, 'confirm_needed')
  assert.match(e.message, /Claude Code/)
  assert.match(e.message, /“Work”/)
  assert.match(e.message, /“Home”/)
  assert.match(e.message, /2 Claude Code sessions are running/)
  assert.match(e.message, /next time they renew their sign-in or start again/)
  assert.match(e.message, /none is stopped or restarted/i)
  assert.equal(claudeCredsNow(w), claudeCreds('two'), 'nothing was swapped')
  w.reopen({ running: () => 1 })
  const one = await refusedWith(w.logins.switchTo('claude', { account: 'Home' }, false), 403, 'confirm_needed')
  assert.match(one.message, /1 Claude Code session is running/)
  w.reopen({ running: () => 0 })
  const none = await refusedWith(w.logins.switchTo('claude', { account: 'Home' }, false), 403, 'confirm_needed')
  assert.match(none.message, /No Claude Code session is running/)
})

test('a live sign-in that isn’t saved is never swapped away: it would be lost', async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  signInClaude(w, 'three', 'three')
  await refusedWith(w.logins.switchTo('claude', { account: 'Home' }, true), 409, 'live_unsaved')
  assert.equal(claudeCredsNow(w), claudeCreds('three'))
  assert.equal(claudeConfigNow(w).oauthAccount.emailAddress, 'three@example.invalid')
  // Not told who the live one is: refused too.
  writeFileSync(w.claudeConfig, JSON.stringify({ numStartups: 1 }))
  await refusedWith(w.logins.switchTo('claude', { account: 'Home' }, true), 409, 'live_unknown')
  assert.equal(claudeCredsNow(w), claudeCreds('three'))
})

test('signed out: a switch just signs the chosen one in', async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  rmSync(join(w.claudeDir, '.credentials.json'))
  const done = await w.logins.switchTo('claude', { account: 'Home' }, true)
  assert.equal(done.did, 'switched')
  assert.equal(claudeCredsNow(w), claudeCreds('one'))
  assert.equal(modeOfFile(join(w.claudeDir, '.credentials.json')), 0o600)
})

test('the files keep their own permissions across a switch, and no temporary file is left', async () => {
  const w = world()
  signInClaude(w, 'one', 'one', 0o640)
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two', 'two', 0o640)
  await w.logins.save('claude', 'Work')
  chmodSync(w.claudeConfig, 0o644)
  const before = filesUnder(w.home)
  await w.logins.switchTo('claude', { account: 'Home' }, true)
  assert.equal(modeOfFile(join(w.claudeDir, '.credentials.json')), 0o640)
  assert.equal(modeOfFile(w.claudeConfig), 0o644)
  assert.deepEqual(filesUnder(w.home), before)
})

test('a failure halfway leaves the live sign-in as it was: the account part can’t be written after the credentials were', { skip: process.getuid?.() === 0 && 'root writes anywhere' }, async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  renewClaude(w, 'two-v2')
  const credsBefore = claudeCredsNow(w)
  const configBefore = readFileSync(w.claudeConfig, 'utf8')
  // The home folder can't take a new file: the config file's replacement can't be made, after the credentials' was.
  chmodSync(w.home, 0o500)
  try {
    await assert.rejects(w.logins.switchTo('claude', { account: 'Home' }, true))
  } finally {
    chmodSync(w.home, 0o700)
  }
  assert.equal(claudeCredsNow(w), credsBefore)
  assert.equal(readFileSync(w.claudeConfig, 'utf8'), configBefore)
  assert.equal(modeOfFile(join(w.claudeDir, '.credentials.json')), 0o600)
  assert.deepEqual(filesUnder(w.claudeDir).filter((f) => f.includes('.tmp')), [])
  // The renewal was kept in Work's saved copy before anything was written (that part is a copy, not the live sign-in).
  await w.logins.switchTo('claude', { account: 'Home' }, true)
  await w.logins.switchTo('claude', { account: 'Work' }, true)
  assert.equal(claudeCredsNow(w), claudeCreds('two-v2'))
})

test('a config file that isn’t JSON is refused before anything is written', async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  writeFileSync(w.claudeConfig, '{ not json')
  await refusedWith(w.logins.switchTo('claude', { account: 'Home' }, true), 409, 'live_unknown')
  assert.equal(claudeCredsNow(w), claudeCreds('two'))
  assert.equal(readFileSync(w.claudeConfig, 'utf8'), '{ not json')
})

test('a renewal under way (Claude Code’s lock is fresh) holds a switch off; an old lock is ignored', async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  const lock = join(w.claudeDir, '.oauth_refresh.lock')
  mkdirSync(lock)
  const fresh = new Date(1_800_000_000_000 - 1000)
  utimesSync(lock, fresh, fresh)
  await refusedWith(w.logins.switchTo('claude', { account: 'Home' }, true), 409, 'renewing')
  assert.equal(claudeCredsNow(w), claudeCreds('two'))
  const old = new Date(1_800_000_000_000 - 10 * 60_000)
  utimesSync(lock, old, old)
  await w.logins.switchTo('claude', { account: 'Home' }, true)
  assert.equal(claudeCredsNow(w), claudeCreds('one'))
})

test('a refused switch of an account that isn’t there, or when none is main', async () => {
  const w = world()
  signInClaude(w, 'one')
  await refusedWith(w.logins.switchTo('claude', { account: 'Nobody' }, true), 404, 'no_account')
  await refusedWith(w.logins.switchTo('claude', { main: true }, true), 404, 'no_main')
})

// ─── Remove, rename, main ────────────────────────────────────────────────────────────────────────────────────

test('remove: not the live one, not the main one while others are saved; the saved files go', async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  await refusedWith(w.logins.remove('claude', 'Work'), 409, 'live_account')
  await refusedWith(w.logins.remove('claude', 'Home'), 409, 'main_account')
  const filesWith = filesUnder(w.saved).length
  await w.logins.makeMain('claude', 'Work')
  const done = await w.logins.remove('claude', 'Home')
  assert.equal(done.did, 'removed')
  assert.deepEqual(claudeOf(done).accounts.map((a: any) => [a.name, a.main, a.live]), [['Work', true, true]])
  assert.equal(filesUnder(w.saved).length, filesWith - 1)
  await refusedWith(w.logins.remove('claude', 'Home'), 404, 'no_account')
})

test('the only account saved can’t be removed while live, and once another sign-in is live it can, whatever its place', async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  await refusedWith(w.logins.remove('claude', 'Home'), 409, 'live_account')
  signInClaude(w, 'three')
  const done = await w.logins.remove('claude', 'Home')
  assert.deepEqual(claudeOf(done).accounts, [])
  // Save the live one: main again, as the first.
  const v = await w.logins.save('claude', 'Third')
  assert.deepEqual(claudeOf(v).accounts.map((a: any) => [a.name, a.main]), [['Third', true]])
})

test('rename: another name that isn’t taken; makeMain moves the mark', async () => {
  const w = world()
  signInClaude(w, 'one')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  await refusedWith(w.logins.rename('claude', 'Work', 'HOME'), 409, 'name_taken')
  await refusedWith(w.logins.rename('claude', 'Work', ' '), 400, 'name_wrong')
  const done = await w.logins.rename('claude', 'Work', 'Office')
  assert.equal(done.did, 'renamed')
  assert.deepEqual(claudeOf(done).accounts.map((a: any) => a.name), ['Home', 'Office'])
  // The same name in other letters is its own.
  await w.logins.rename('claude', 'Office', 'OFFICE')
  const m = await w.logins.makeMain('claude', 'OFFICE')
  assert.equal(m.did, 'main')
  assert.deepEqual(claudeOf(m).accounts.map((a: any) => [a.name, a.main]), [['Home', false], ['OFFICE', true]])
  // The marks survive a restart.
  const again = claudeOf(await w.reopen().view())
  assert.deepEqual(again.accounts.map((a: any) => [a.name, a.main]), [['Home', false], ['OFFICE', true]])
})

test('an account is found by its id as well as its name', async () => {
  const w = world()
  signInClaude(w, 'one')
  const v = await w.logins.save('claude', 'Home')
  const id = claudeOf(v).accounts[0].id
  signInClaude(w, 'two')
  await w.logins.save('claude', 'Work')
  await w.logins.switchTo('claude', { account: id }, true)
  assert.equal(claudeCredsNow(w), claudeCreds('one'))
})

// ─── 5. Where it can't work ──────────────────────────────────────────────────────────────────────────────────

test('on a Mac Claude Code’s sign-in is in the keychain: refused, with the reason, for each way in; Codex still works', async () => {
  const w = world({ platform: 'darwin' })
  signInClaude(w, 'one')
  const c = claudeOf(await w.logins.view())
  assert.equal(c.available, false)
  assert.match(c.why, /keychain/)
  await refusedWith(w.logins.save('claude', 'Home'), 409, 'unavailable')
  await refusedWith(w.logins.switchTo('claude', { main: true }, true), 409, 'unavailable')
  signInCodex(w, 'one')
  assert.equal(codexOf(await w.logins.view()).available, true)
  await w.logins.save('codex', 'Home')
})

test('a sign-in kept in a form this doesn’t read is refused rather than guessed at', async () => {
  const w = world()
  signInClaude(w, 'one')
  writeFileSync(join(w.claudeDir, '.credentials.json.sealed'), 'x')
  const c = claudeOf(await w.logins.view())
  assert.equal(c.available, false)
  assert.match(c.why, /sealed|overflow/)
  await refusedWith(w.logins.save('claude', 'Home'), 409, 'unavailable')
  const t = world({ env: { CLAUDE_CODE_OAUTH_TOKEN: 'FAKE-token' } })
  signInClaude(t, 'one')
  assert.match(claudeOf(await t.logins.view()).why, /CLAUDE_CODE_OAUTH_TOKEN/)
})

test('an engine that isn’t installed isn’t listed', async () => {
  const w = world({ installed: (e: string) => e === 'claude' })
  assert.deepEqual((await w.logins.view()).engines.map((e: any) => e.engine), ['claude'])
  await refusedWith(w.logins.save('codex', 'Home'), 404, 'no_engine')
})

// ─── Codex ───────────────────────────────────────────────────────────────────────────────────────────────────

test('Codex: save, identity from the sign-in’s own claims, switch with the renewal kept, the file’s permissions as they were', async () => {
  const w = world()
  signInCodex(w, 'one', 'one-v1', 0o600)
  await w.logins.save('codex', 'Home')
  signInCodex(w, 'two', 'two-v1', 0o600)
  const v = await w.logins.save('codex', 'Work')
  assert.deepEqual(codexOf(v).accounts.map((a: any) => [a.name, a.email, a.main, a.live]), [['Home', 'one@example.invalid', true, false], ['Work', 'two@example.invalid', false, true]])
  assert.ok(!JSON.stringify(v).includes('FAKE'))
  // Codex renews its tokens in the same file: the account stays, the tokens change.
  writeFileSync(join(w.codexHome, 'auth.json'), codexAuth('two-v2', { email: 'two@example.invalid', user: 'user-two', account: 'acct-two' }))
  chmodSync(join(w.codexHome, 'auth.json'), 0o600)
  const done = await w.logins.switchTo('codex', { account: 'Home' }, true)
  assert.equal(codexAuthNow(w), codexAuth('one-v1', { email: 'one@example.invalid', user: 'user-one', account: 'acct-one' }))
  assert.equal(modeOfFile(join(w.codexHome, 'auth.json')), 0o600)
  assert.deepEqual(codexOf(done).accounts.map((a: any) => a.live), [true, false])
  await w.logins.switchTo('codex', { account: 'Work' }, true)
  assert.equal(codexAuthNow(w), codexAuth('two-v2', { email: 'two@example.invalid', user: 'user-two', account: 'acct-two' }))
  // The files of the two engines are kept apart.
  assert.deepEqual(claudeOf(await w.logins.view()).accounts, [])
})

test('Codex: an API key is told apart by what it is, never shown; a file Codex wouldn’t use (the keyring) is refused', async () => {
  const w = world()
  writeFileSync(join(w.codexHome, 'auth.json'), JSON.stringify({ OPENAI_API_KEY: 'sk-FAKE-key-one', tokens: null }))
  const v = await w.logins.save('codex', 'Key one')
  assert.deepEqual(codexOf(v).accounts.map((a: any) => [a.name, a.email]), [['Key one', null]])
  assert.ok(!JSON.stringify(v).includes('sk-FAKE'))
  writeFileSync(join(w.codexHome, 'auth.json'), JSON.stringify({ OPENAI_API_KEY: 'sk-FAKE-key-two', tokens: null }))
  assert.equal(codexOf(await w.logins.view()).live.state, 'unsaved')
  writeFileSync(join(w.codexHome, 'config.toml'), 'model = "x"\ncli_auth_credentials_store = "keyring"\n')
  const k = codexOf(await w.logins.view())
  assert.equal(k.available, false)
  assert.match(k.why, /keyring/)
  await refusedWith(w.logins.save('codex', 'Key two'), 409, 'unavailable')
  // A setting that's only in a table further down isn't the top-level one.
  writeFileSync(join(w.codexHome, 'config.toml'), '[profiles.x]\ncli_auth_credentials_store = "keyring"\n')
  assert.equal(codexOf(await w.logins.view()).available, true)
  writeFileSync(join(w.codexHome, 'config.toml'), 'cli_auth_credentials_store = "file"\n')
  assert.equal(codexOf(await w.logins.view()).available, true)
})

test('Codex: an auth file that can’t be told apart (no account in its claims) can’t be saved', async () => {
  const w = world()
  writeFileSync(join(w.codexHome, 'auth.json'), JSON.stringify({ OPENAI_API_KEY: null, tokens: { id_token: 'not-a-token', access_token: 'FAKE-a', refresh_token: 'FAKE-r' } }))
  assert.equal(codexOf(await w.logins.view()).live.state, 'unknown')
  await refusedWith(w.logins.save('codex', 'Home'), 409, 'no_identity')
})

// ─── Hygiene ─────────────────────────────────────────────────────────────────────────────────────────────────

test('nothing of a sign-in, an email or a name reaches the log', async () => {
  const w = world()
  signInClaude(w, 'one', 'one-secret')
  await w.logins.save('claude', 'Home')
  signInClaude(w, 'two', 'two-secret')
  await w.logins.save('claude', 'Work')
  await w.logins.switchTo('claude', { account: 'Home' }, true)
  await w.logins.rename('claude', 'Home', 'Renamed')
  const said = w.lines.join('\n')
  assert.ok(w.lines.length > 0, 'it does say what it did')
  for (const word of ['secret', 'FAKE', 'example.invalid', 'Home', 'Work', 'Renamed']) assert.ok(!said.includes(word), `${word} in the log: ${said}`)
  assert.ok(statSync(w.saved).isDirectory())
})
