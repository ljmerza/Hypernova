import './sandbox.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import type { Timing } from '../../src/account/contract.ts'
import { openAccount } from '../../src/account/core.ts'
import { makeHost, waitFor, type HostOptions, type TestHost } from './host.ts'

const H = 3600000
const FAST: Partial<Timing> = { lookMs: 15, codeWaitMs: 2000, codeRetryMs: 15, keyGapMs: 10, checkGapMs: 10000, lateOpenMs: 100 }

const MSG1 = 'That code didn’t work. Copy it again from the sign-in page.'
const MSG2 = 'That code didn’t work, so the sign-in started over. Open the sign-in page again and copy the new code.'

function signedOut(o: HostOptions = {}, timing: Partial<Timing> = {}) {
  const t = makeHost({ file: { account: { state: 'logged_out', reason: 'not_logged_in', since: Date.now() - H } }, ...o })
  const a = openAccount(t.host, { ...FAST, ...timing })
  return { t, a }
}

type A = ReturnType<typeof openAccount>

async function waitForCode(a: A, t: TestHost, n: number) {
  await waitFor(() => t.fake.logins() >= n, 5000, `sign-in ${n}`)
  const want = t.fake.login(n)
  await waitFor(() => a.view().login?.url === want.url && a.view().login?.state === 'waiting_code', 5000, `address ${n}`)
  return want
}

async function rejects(p: Promise<unknown> | (() => unknown), status: number, code: string, message: string) {
  await assert.rejects(async () => (typeof p === 'function' ? p() : p), (e: any) => {
    assert.equal(e.message, message)
    assert.equal(e.status, status)
    assert.equal(e.code, code)
    return true
  })
}

/** No code, address or state reached the log. */
function assertNoSecrets(t: TestHost, codes: string[] = []) {
  const log = t.logText()
  for (let n = 1; n <= t.fake.logins(); n++) {
    const l = t.fake.login(n)
    assert.ok(!log.includes(l.state), 'state in log')
    assert.ok(!log.includes(l.state.slice(0, 12)), 'part of a state in log')
    assert.ok(!log.includes(l.url.slice(0, 30)), 'address in log')
  }
  for (const c of codes) assert.ok(!log.includes(c), 'code in log')
  assert.ok(!/https?:\/\//.test(log), 'no address of any kind in log')
  assert.ok(!/Login (successful|failed)|on hold|Paste code/i.test(log), 'no screen line in log')
}

test('a successful sign-in from the phone: address, code, check, ok with the plan', async () => {
  const { t, a } = signedOut()
  const v = a.beginSignIn('phone')
  assert.deepEqual(v.login, { state: 'starting', url: null, where: 'phone', method: 'subscription', error: null })
  assert.equal(t.accountBroadcasts().at(-1).account.login.state, 'starting')
  assert.equal(t.writes.length, 0, 'sign-in progress never persists')
  const l = await waitForCode(a, t, 1)
  assert.ok(l.url.startsWith('https://claude.ai/'))
  assert.equal(a.view().login!.error, null)
  const code = `authcode-${Date.now()}#${l.state}`
  await a.enterCode(` ${code} `)
  assert.equal(a.view().login!.state, 'finishing')
  await waitFor(() => a.view().login === null, 5000, 'done')
  const after = a.view()
  assert.equal(after.state, 'ok')
  assert.equal(after.plan, 'max')
  assert.equal(t.fake.statusCalls(), 1)
  assert.deepEqual(t.fake.flags(), ['--claudeai'])
  assert.equal(t.count('startSignInTerminal'), 1)
  // never in the file
  const file = JSON.stringify(t.writes)
  assert.ok(!file.includes(l.state) && !file.includes('login'))
  assert.ok(!JSON.stringify(t.writes).includes('authcode'))
  assert.equal(t.count('openWindow'), 0, 'a phone sign-in opens no window')
  assert.ok(t.count('ensureTerminal') > 0)
  assertNoSecrets(t, [code, 'authcode'])
})

test('the address read through the fake: wrapped, another domain before it, text after it', async () => {
  for (const [env, cols] of [
    [{ FAKE_CLAUDE_WRAP: '60' }, 60],
    [{ FAKE_CLAUDE_DECOY: '1' }, 500],
    [{ FAKE_CLAUDE_TRAILING: '1' }, 500],
    [{ FAKE_CLAUDE_WRAP: '60', FAKE_CLAUDE_DECOY: '1' }, 60],
  ] as const) {
    const { t, a } = signedOut({ fakeEnv: env, cols })
    a.beginSignIn('phone')
    const l = await waitForCode(a, t, 1)
    assert.equal(a.view().login!.url, l.url, JSON.stringify(env))
    await a.enterCode(`c0de#${l.state}`)
    await waitFor(() => a.view().login === null, 5000)
    assert.equal(a.view().state, 'ok')
    assertNoSecrets(t, ['c0de'])
  }
})

test('console sign-in: the method goes to the program', async () => {
  const { t, a } = signedOut()
  const v = a.beginSignIn('phone', { method: 'console' })
  assert.equal(v.login!.method, 'console')
  const l = await waitForCode(a, t, 1)
  assert.ok(l.url.startsWith('https://platform.claude.com/'))
  assert.deepEqual(t.fake.flags(), ['--console'])
  assert.deepEqual(t.callsOf('startSignInTerminal'), [['console']])
  a.cancelSignIn()
})

test('starting one while one runs returns the same; not needed while ok', async () => {
  const { t, a } = signedOut()
  const v1 = a.beginSignIn('phone')
  const v2 = a.beginSignIn('mac', { method: 'console', again: true })
  assert.deepEqual(v2, v1)
  assert.equal(t.count('startSignInTerminal'), 1)
  await waitForCode(a, t, 1)
  assert.equal(a.beginSignIn('mac').login!.where, 'phone')
  a.cancelSignIn()

  const t2 = makeHost()
  const b = openAccount(t2.host, FAST)
  await rejects(() => b.beginSignIn('phone'), 409, 'not_needed', 'Claude Code is already signed in on this server.')
  assert.equal(t2.count('startSignInTerminal'), 0)
})

test('a terminal that cannot start: the error passes through', async () => {
  const { t, a } = signedOut({ failStart: () => true })
  await rejects(() => a.beginSignIn('phone'), 409, 'no_claude', 'Claude Code is not installed.')
  assert.equal(a.view().login, null)
  assert.equal(t.broadcasts.length, 0)
})

test('codes that are refused before typing', async () => {
  const { t, a } = signedOut()
  await rejects(a.enterCode('abc#def'), 409, 'no_login', 'No sign-in is running. Start it again.')
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  const bad = 'That doesn’t look like a sign-in code. Copy it again.'
  for (const c of ['', '   ', null, undefined, 'ab c#def', 'abc#d\tef', 'abc\u0007#def', `${'x'.repeat(2048)}#${l.state}`]) {
    await rejects(a.enterCode(c), 400, 'bad_code', bad)
  }
  const notWhole = 'That isn’t the whole code. Copy it again from the sign-in page.'
  for (const c of ['abcdef', '#' + l.state, 'abc#', 12345]) await rejects(a.enterCode(c), 400, 'bad_code', notWhole)
  const other = 'That code is from another sign-in. Open the sign-in page again and copy the code it shows now.'
  await rejects(a.enterCode('abc#someotherstate'), 400, 'bad_code', other)
  await rejects(a.enterCode(`abc#${l.state.slice(0, -2)}`), 400, 'bad_code', other)
  assert.equal(a.view().login!.state, 'waiting_code')
  assert.equal(t.fake.statusCalls(), 0)
  // nothing was typed
  assert.ok(!t.term(1).screen.includes('abc'))
  a.cancelSignIn()
  assertNoSecrets(t, ['someotherstate'])
})

test('one code at a time: not_ready while one is being answered', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_DELAY_MS: '400' } })
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  const p1 = a.enterCode(`one#${l.state}`)
  const p2 = a.enterCode(`two#${l.state}`)
  await rejects(p2, 409, 'not_ready', 'A code is already on its way. Wait a moment.')
  await p1
  await rejects(a.enterCode(`three#${l.state}`), 409, 'not_ready', 'A code is already on its way. Wait a moment.')
  await waitFor(() => a.view().login === null, 5000)
  assert.equal(a.view().state, 'ok')
  assert.ok(!t.term(1).screen.includes('two') && !t.term(1).screen.includes('three'))
})

test('one code at a time even after a progress line below the prompt', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_DELAY_MS: '400', FAKE_CLAUDE_PROGRESS: '1' } })
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`one#${l.state}`)
  await waitFor(() => t.term(1).screen.includes('please wait'), 5000, 'progress line')
  await new Promise((r) => setTimeout(r, 60)) // several looks read the progress line as an answer
  assert.equal(a.view().login!.state, 'finishing')
  await rejects(a.enterCode(`two#${l.state}`), 409, 'not_ready', 'A code is already on its way. Wait a moment.')
  await waitFor(() => a.view().login === null, 5000)
  assert.equal(a.view().state, 'ok')
  assert.ok(!t.term(1).screen.includes('two#'))
  assertNoSecrets(t, ['one#', 'two#'])
})

test('the prompt never shows: not ready', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_NO_PROMPT: '1' } }, { codeWaitMs: 150 })
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  await rejects(a.enterCode(`c#${l.state}`), 409, 'not_ready', 'The sign-in isn’t ready for a code yet. Try again in a moment.')
  assert.equal(a.view().login!.state, 'waiting_code')
  // the busy mark is cleared
  await rejects(a.enterCode(`c#${l.state}`), 409, 'not_ready', 'The sign-in isn’t ready for a code yet. Try again in a moment.')
  a.cancelSignIn()
})

test('a line the program did not accept: back to waiting with the first message, then a good code', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Bad#${l.state}`)
  await waitFor(() => a.view().login?.state === 'waiting_code', 5000)
  assert.equal(a.view().login!.error, MSG1)
  assert.equal(a.view().login!.url, l.url)
  await a.enterCode(`good#${l.state}`)
  assert.equal(a.view().login!.error, null)
  await waitFor(() => a.view().login === null, 5000)
  assert.equal(a.view().state, 'ok')
  assert.equal(t.count('startSignInTerminal'), 1)
})

test('a refused code restarts at a new address, three times, then fails; the method is kept', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('mac', { method: 'console' })
  for (let n = 1; n <= 4; n++) {
    const l = await waitForCode(a, t, n)
    const v = a.view().login!
    assert.equal(v.method, 'console')
    assert.equal(v.where, 'mac')
    assert.equal(v.error, n === 1 ? null : MSG2)
    // a code from the sign-in before is from another sign-in
    if (n > 1) await rejects(a.enterCode(`Wrong#${t.fake.login(n - 1).state}`), 400, 'bad_code', 'That code is from another sign-in. Open the sign-in page again and copy the code it shows now.')
    await a.enterCode(`Wrong${n}#${l.state}`)
    if (n < 4) await waitFor(() => t.fake.logins() === n + 1, 5000, 'restart')
  }
  await waitFor(() => a.view().login?.state === 'failed', 5000, 'failed')
  assert.deepEqual(a.view().login, { state: 'failed', url: null, where: 'mac', method: 'console', error: 'That code didn’t work either. Start the sign-in again.' })
  assert.deepEqual(t.fake.flags(), ['--console', '--console', '--console', '--console'])
  assert.equal(t.fake.statusCalls(), 0, 'a refused code changed nothing on disk: no check')
  assert.equal(a.view().state, 'logged_out')
  assert.equal(t.count('openWindow'), 4, 'each mac sign-in opens its window once')
  // a failed sign-in: no code can go in; a new one may start
  await rejects(a.enterCode(`x#${t.fake.login(4).state}`), 409, 'no_login', 'No sign-in is running. Start it again.')
  const v = a.beginSignIn('phone')
  assert.equal(v.login!.state, 'starting')
  assert.equal(v.login!.error, null)
  await waitForCode(a, t, 5)
  a.cancelSignIn()
  assertNoSecrets(t, ['Wrong1', 'Wrong2', 'Wrong3', 'Wrong4'])
})

test('a restart that cannot start: failed', async () => {
  const { t, a } = signedOut({ failStart: (n) => n === 2 })
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Wrong#${l.state}`)
  await waitFor(() => a.view().login?.state === 'failed', 5000)
  assert.deepEqual(a.view().login, { state: 'failed', url: null, where: 'phone', method: 'subscription', error: 'The sign-in didn’t finish. Try again.' })
})

test('an on-hold answer ends with its words and no restart', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Held#${l.state}`)
  await waitFor(() => a.view().login?.state === 'failed', 5000)
  assert.equal(a.view().login!.error, "Your account is on hold and can't sign in to Claude Code. View details or appeal: https://claude.ai/settings/account")
  assert.equal(a.view().login!.url, null)
  assert.equal(t.count('startSignInTerminal'), 1)
  assert.equal(a.view().state, 'logged_out')
  assertNoSecrets(t)
})

test('Ctrl-C at the prompt is not a sign-in', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('phone')
  await waitForCode(a, t, 1)
  t.term(1).child.kill('SIGINT') // the test's own child, standing in for a person's Ctrl-C
  await waitFor(() => a.view().login?.state === 'failed', 5000)
  assert.equal(a.view().login!.error, 'The sign-in didn’t finish. Try again.')
  assert.equal(a.view().state, 'logged_out')
  assert.equal(t.count('startSignInTerminal'), 1)
  assert.equal(t.fake.signedIn(), false)
})

test('timing out', async () => {
  const { t, a } = signedOut({}, { signInMs: 250 })
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  await waitFor(() => a.view().login?.state === 'failed', 5000)
  assert.deepEqual(a.view().login, { state: 'failed', url: null, where: 'phone', method: 'subscription', error: 'The sign-in timed out. Try again.' })
  assert.equal(t.count('stopTerminal'), 1)
  assert.equal(t.term(1).closed, true)
  await rejects(a.enterCode(`x#${l.state}`), 409, 'no_login', 'No sign-in is running. Start it again.')
})

test('cancelling', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  a.cancelSignIn()
  assert.equal(a.view().login, null)
  assert.equal(t.accountBroadcasts().at(-1).account.login, null)
  assert.deepEqual(t.callsOf('stopTerminal'), [['term-1', t.term(1).child.pid]])
  await waitFor(() => t.term(1).closed, 5000)
  await new Promise((r) => setTimeout(r, 50))
  assert.equal(a.view().login, null, 'its end changes nothing')
  assert.equal(t.fake.statusCalls(), 0)
  await rejects(a.enterCode(`x#${l.state}`), 409, 'no_login', 'No sign-in is running. Start it again.')
  a.cancelSignIn() // nothing
  assert.equal(t.count('stopTerminal'), 1)
})

test('cancelling while a code waits for the prompt', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_NO_PROMPT: '1' } })
  a.beginSignIn('phone')
  const l = await waitForCode(a, t, 1)
  const p = a.enterCode(`x#${l.state}`)
  await new Promise((r) => setTimeout(r, 50))
  a.cancelSignIn()
  await rejects(p, 409, 'no_login', 'No sign-in is running. Start it again.')
})

test('signing in again while ok: a refused code restarts, the account being ok does not end it', async () => {
  const t = makeHost()
  t.fake.signIn()
  const a = openAccount(t.host, FAST)
  await a.check()
  assert.equal(a.view().state, 'ok')
  const v = a.beginSignIn('phone', { again: true })
  assert.equal(v.login!.state, 'starting')
  const l1 = await waitForCode(a, t, 1)
  await a.enterCode(`Wrong#${l1.state}`)
  const l2 = await waitForCode(a, t, 2)
  assert.equal(a.view().login!.error, MSG2)
  await a.enterCode(`fine#${l2.state}`)
  await waitFor(() => a.view().login === null, 5000)
  assert.equal(a.view().state, 'ok')
  assert.equal(t.fake.statusCalls(), 2, 'the success got a check of its own')
})

test('signing in again while ok: an on-hold answer fails with its words', async () => {
  const t = makeHost({ fakeEnv: {} })
  const a = openAccount(t.host, FAST)
  const v = a.beginSignIn('phone', { again: true })
  assert.equal(v.login!.state, 'starting')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Held#${l.state}`)
  await waitFor(() => a.view().login?.state === 'failed', 5000)
  assert.ok(a.view().login!.error!.startsWith('Your account is on hold'))
})

test('a mac sign-in opens its window after the address, or late without one', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('mac')
  await waitForCode(a, t, 1)
  await waitFor(() => t.count('openWindow') === 1, 5000)
  await new Promise((r) => setTimeout(r, 60))
  assert.equal(t.count('openWindow'), 1)
  a.cancelSignIn()

  const s = signedOut({ fakeEnv: { FAKE_CLAUDE_URL_DELAY_MS: '600' } }, { lateOpenMs: 100 })
  s.a.beginSignIn('mac')
  await waitFor(() => s.t.count('openWindow') === 1, 5000)
  assert.equal(s.a.view().login!.url, null, 'opened before the address showed')
  await waitForCode(s.a, s.t, 1)
  assert.equal(s.t.count('openWindow'), 1)
  s.a.cancelSignIn()
})

test('a terminal found dead while watching ends the sign-in', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('phone')
  await waitForCode(a, t, 1)
  // the terminal holder loses it without telling: the exit listener is never called
  t.term(1).exitListeners.length = 0
  t.term(1).child.kill('SIGKILL')
  await waitFor(() => a.view().login?.state === 'failed', 5000)
  assert.equal(a.view().login!.error, 'The sign-in didn’t finish. Try again.')
})
