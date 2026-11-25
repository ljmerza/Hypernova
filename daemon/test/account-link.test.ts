// The new account code connected to the real hub, store and terminal holders (account.ts): a state
// file an earlier version wrote, the meter, the messages, and a whole sign-in through the fake claude.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, copyFileSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-account-link-'))
const support = join(scratch, 'support')
process.env.HYPERNOVA_SUPPORT = support
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
for (const d of [process.env.HOME, process.env.ZDOTDIR, support]) mkdirSync(d, { recursive: true, mode: 0o700 })

// The fake claude: never the real one, so nothing here signs anyone in or out. It starts signed in.
const fakeState = join(scratch, 'fake')
mkdirSync(fakeState)
writeFileSync(join(fakeState, 'signed-in'), '')
process.env.FAKE_CLAUDE_STATE = fakeState
const fake = join(scratch, 'claude-bin')
copyFileSync(join(import.meta.dirname, 'fixtures', 'fake-claude.sh'), fake)
chmodSync(fake, 0o755)
process.env.CLAUDE_BIN = fake

// A state file as an earlier version left it: no replyAt, no `until` on the providers, a 5-hour limit ten minutes old.
const now = Date.now()
const resetsAt = Math.ceil((now + 2 * 3600_000) / 1000) * 1000
const since = now - 600_000
const text = "You've hit your session limit · resets 2am"
writeFileSync(
  join(support, 'account.json'),
  JSON.stringify({
    account: { state: 'limited', providerId: 'anthropic', plan: 'max', limit: { window: 'five_hour', label: 'session limit', resetsAt, autoResumeAt: null, usingCredits: false }, reason: null, text, since, sessionId: 'gone', checkedAt: null },
    okAt: now - 3600_000,
    byCheck: false,
    providers: {
      'old-limit': { state: 'limited', text: 'API Error: 429', since: now - 4 * 3600_000 },
      'recent-limit': { state: 'limited', text: 'API Error: 429', since: now - 600_000 },
      'bad-key': { state: 'bad_key', text: 'API Error: 401', since: now - 4 * 3600_000 },
    },
  }),
  { mode: 0o600 },
)

const account = await import('../src/account.ts')
const hub = await import('../src/hub.ts')
const { classifyApiError } = await import('../src/blockers.ts')

const sent: any[] = []
hub.addClient({ send: (s) => sent.push(JSON.parse(s)) })
const heard = (topic: string) => sent.filter((m) => m.topic === topic)
const waitFor = async (f: () => boolean, what: string) => {
  for (const t0 = Date.now(); !f(); await new Promise((r) => setTimeout(r, 25))) if (Date.now() - t0 > 15_000) throw new Error(`timed out: ${what}`)
}

after(async () => {
  account.cancelLogin()
  await new Promise((r) => setTimeout(r, 300))
  rmSync(scratch, { recursive: true, force: true })
})

test('a state file an earlier version wrote comes back, the meter full again, and its old provider limit is over at start', async () => {
  assert.equal(hub.getUsage().shortWindow, null)
  account.startAccount()
  await account.requestCheck()
  const a = account.getAccount()
  assert.deepEqual([a.condition, a.tier, a.cap?.bucket, a.cap?.refillTime, a.beganTime, a.chatRef, a.signinFlow], ['capped', 'max', 'short_window', resetsAt, since, 'gone', null])
  assert.deepEqual(hub.getUsage().shortWindow, { percentUsed: 100, refillTime: resetsAt })
  assert.equal(account.providerStatus('old-limit'), null)
  assert.equal(account.providerStatus('recent-limit')?.state, 'limited')
  assert.deepEqual([account.providerStatus('bad-key')?.state, account.providerStatus('bad-key')?.budget], ['bad_key', false])
  assert.equal(hub.getUsage().comesFrom, 'from_anthropic')
})

test('signed out over the limit, through the hub: the meter goes stale, the file keeps the limit; signed in, the limit is back with its first since', async () => {
  const before = heard('identity.changed').length
  hub.upsertSession('so-1', { workFolder: scratch, startedIn: 'tty', condition: 'busy' })
  hub.blockSession('so-1', { ...classifyApiError({ error: 'authentication_failed', text: 'OAuth token revoked · Please run /login', builtIn: true, at: Date.now() }), check: false })
  assert.deepEqual([account.getAccount().condition, account.getAccount().cause, hub.getUsage().comesFrom], ['signed_out', 'withdrawn', 'outdated'])
  assert.ok(sent.some((m) => m.topic === 'allowance.changed' && m.allowance.comesFrom === 'outdated'))
  assert.ok(heard('identity.changed').length > before)
  const file = JSON.parse(readFileSync(join(support, 'account.json'), 'utf8'))
  assert.deepEqual([file.account.state, file.under.since], ['logged_out', since])
  assert.deepEqual(account.usageStale(), true)
  await new Promise((r) => setTimeout(r, 5))
  account.noteLogin(Date.now())
  await account.requestCheck(true)
  const a = account.getAccount()
  assert.deepEqual([a.condition, a.beganTime, a.content, hub.getUsage().comesFrom], ['capped', since, text, 'from_anthropic'])
  assert.equal(account.usageStale(), false)
  assert.equal(hub.getSession('so-1')!.heldUp, null)
})

test('a whole sign-in through the fake claude: the terminal holder, the address, the code; nothing of it in a log', async () => {
  // The limit from the file is over by the clock, then a sign-out a check finds.
  account.tickAccount(resetsAt + 1000)
  assert.equal(account.getAccount().condition, 'fine')
  rmSync(join(fakeState, 'signed-in'), { force: true })
  await account.requestCheck(true)
  assert.deepEqual([account.getAccount().condition, account.getAccount().cause], ['signed_out', 'signed_out'])
  account.startLogin('handset')
  await waitFor(() => account.getAccount().signinFlow?.condition === 'code_awaited', 'the address')
  const login = account.getAccount().signinFlow!
  assert.match(login.link!, /^https:\/\/claude\.ai\/oauth\/authorize\?.*&state=FakeState/)
  await assert.rejects(account.sendLoginCode('NotAWholeCode'), (e: any) => e.status === 400 && e.code === 'passcode_wrong')
  const state = account.signInState(login.link)!
  const code = `LinkTestCode0123456789#${state}`
  await account.sendLoginCode(code)
  assert.equal(account.getAccount().signinFlow?.condition, 'wrapping_up')
  await waitFor(() => account.getAccount().signinFlow === null, 'the sign-in to finish')
  assert.deepEqual([account.getAccount().condition, account.getAccount().tier], ['fine', 'max'])
  assert.ok(heard('identity.changed').some((m) => m.identity.signinFlow?.condition === 'code_awaited'))
  assert.throws(() => account.startLogin('handset'), (e: any) => e.status === 409 && e.code === 'needless' && /already signed in on this /.test(e.message))
  const logs = readdirSync(process.env.HYPERNOVA_LOGS!).map((f) => readFileSync(join(process.env.HYPERNOVA_LOGS!, f), 'utf8')).join('\n')
  assert.match(logs, /sign-in started/)
  for (const secret of ['LinkTestCode0123456789', state, 'oauth/authorize']) assert.ok(!logs.includes(secret), `a log has ${secret}`)
  assert.ok(!readFileSync(join(support, 'account.json'), 'utf8').includes(state))
})

test('another provider through the store and the hub: the card says so, its reply ends it', async () => {
  const store = await import('../src/store.ts')
  const p = store.saveProvider({ name: 'Elsewhere', kind: 'openrouter', apiKey: 'test-only-not-a-key' })
  const at = Date.now()
  account.providerKeyRefused(p.id, 'API Error: 401 invalid key', at)
  assert.equal(store.listProviders().find((x: any) => x.id === p.id)?.status?.state, 'bad_key')
  assert.ok(heard('backends.changed').some((m) => m.backends.some((x: any) => x.ref === p.id && x.standing?.condition === 'key_refused')))
  account.noteHealthy(p.id, at + 1000, 'anthropic/claude-sonnet-4')
  assert.equal(account.providerStatus(p.id), null)
  store.deleteProvider(p.id)
})

test('the owner’s report (2026-11-11): a login turned down, signed in again from the phone, where Claude Code doesn’t echo at its prompt', async () => {
  // Signed in, whatever the tests before left.
  account.cancelLogin()
  account.tickAccount(resetsAt + 1000)
  writeFileSync(join(fakeState, 'signed-in'), '')
  await account.requestCheck(true)
  assert.equal(account.getAccount().condition, 'fine')
  // A session's API error turned the login down, while the token on disk still reads as signed in, as on the server that reported it.
  hub.upsertSession('tl-1', { workFolder: scratch, startedIn: 'tty', condition: 'resting' })
  hub.blockSession('tl-1', { ...classifyApiError({ error: 'authentication_failed', text: 'Login reached its time limit · Please run /login', builtIn: true, at: Date.now() }), check: false })
  assert.deepEqual([account.getAccount().condition, account.getAccount().cause], ['signed_out', 'turned_down'])
  account.startLogin('handset', { method: 'plan_signin' })
  await waitFor(() => account.getAccount().signinFlow?.condition === 'code_awaited', 'the address')
  const state = account.signInState(account.getAccount().signinFlow!.link)!
  await account.sendLoginCode(`OwnerCase0123456789#${state}`)
  // The fake, as Claude Code, says "Login successful." on the prompt's own line and exits 0.
  await waitFor(() => account.getAccount().signinFlow === null || account.getAccount().signinFlow?.condition === 'broke', 'the sign-in to end')
  assert.equal(account.getAccount().signinFlow?.trouble ?? null, null, 'not “The sign-in didn’t finish”')
  assert.deepEqual([account.getAccount().condition, account.getAccount().signinFlow], ['fine', null])
  const logs = readdirSync(process.env.HYPERNOVA_LOGS!).map((f) => readFileSync(join(process.env.HYPERNOVA_LOGS!, f), 'utf8')).join('\n')
  for (const secret of ['OwnerCase0123456789', state, 'oauth/authorize']) assert.ok(!logs.includes(secret), `a log has ${secret}`)
})

test('Claude Code 2.1.326’s prompt through a real holder: a line it turns away brings the waiting view back, a refused code starts over, a right one signs in', async () => {
  account.cancelLogin()
  process.env.FAKE_CLAUDE_STYLE = '2.1.326'
  try {
    rmSync(join(fakeState, 'signed-in'), { force: true })
    await account.requestCheck(true)
    assert.equal(account.getAccount().condition, 'signed_out')
    account.startLogin('handset')
    await waitFor(() => account.getAccount().signinFlow?.condition === 'code_awaited', 'the address')
    const first = account.getAccount().signinFlow!.link!
    const state = account.signInState(first)!
    // Whole and of this sign-in, so it passes the route's own checks, but a web address: Claude Code turns it away
    // before trying it, and writes its prompt again.
    await account.sendLoginCode(`https://claude.ai/some/page#${state}`)
    assert.equal(account.getAccount().signinFlow?.condition, 'wrapping_up')
    await waitFor(() => account.getAccount().signinFlow?.condition === 'code_awaited', 'the prompt waiting again')
    assert.deepEqual([account.getAccount().signinFlow?.trouble, account.getAccount().signinFlow?.link], ['That code didn’t work. Copy it again from the sign-in page.', first])
    // A code the server refuses: "Signing in…", then "Couldn't log in: …", exit 1. The sign-in starts over.
    await account.sendLoginCode(`WrongCode0123456789#${state}`)
    await waitFor(() => account.getAccount().signinFlow?.condition === 'code_awaited' && account.getAccount().signinFlow?.link !== first, 'a new sign-in')
    assert.equal(account.getAccount().signinFlow?.trouble, 'That code didn’t work, so the sign-in started over. Open the sign-in page again and copy the new code.')
    const second = account.signInState(account.getAccount().signinFlow!.link)!
    await account.sendLoginCode(`RightCode0123456789#${second}`)
    await waitFor(() => account.getAccount().signinFlow === null || account.getAccount().signinFlow?.condition === 'broke', 'the sign-in to end')
    assert.deepEqual([account.getAccount().condition, account.getAccount().signinFlow], ['fine', null])
  } finally {
    delete process.env.FAKE_CLAUDE_STYLE
  }
})

test('when the sign-in ends: the loginExpiresAt of claude auth status --json, read through the fake claude, on the account, in {t:"account"} and in the file', async () => {
  // The fake prints it as Claude Code 2.1.318 and later do: an ISO date in UTC (test/fixtures/fake-claude.sh).
  process.env.FAKE_CLAUDE_LOGIN_EXPIRES = '2027-03-01T12:00:00.000Z'
  const at = Date.parse('2027-03-01T12:00:00.000Z')
  writeFileSync(join(fakeState, 'signed-in'), '')
  const before = heard('identity.changed').length
  await account.requestCheck(true)
  assert.deepEqual([account.getAccount().condition, account.getAccount().accessLapseTime], ['fine', at])
  assert.ok(heard('identity.changed').slice(before).some((m) => m.identity.accessLapseTime === at), 'sent to the clients')
  assert.equal(JSON.parse(readFileSync(join(support, 'account.json'), 'utf8')).account.loginExpiresAt, at, 'kept in the file')
  // None to give (an API key, a long-lived token): null.
  process.env.FAKE_CLAUDE_LOGIN_EXPIRES = 'null'
  await account.requestCheck(true)
  assert.equal(account.getAccount().accessLapseTime, null)
  // Signed out: null.
  process.env.FAKE_CLAUDE_LOGIN_EXPIRES = '2027-03-01T12:00:00.000Z'
  await account.requestCheck(true)
  assert.equal(account.getAccount().accessLapseTime, at)
  rmSync(join(fakeState, 'signed-in'))
  await account.requestCheck(true)
  assert.deepEqual([account.getAccount().condition, account.getAccount().accessLapseTime], ['signed_out', null])
  delete process.env.FAKE_CLAUDE_LOGIN_EXPIRES
})
