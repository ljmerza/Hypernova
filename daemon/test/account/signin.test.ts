import './sandbox.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { openAccount } from '../../src/account/core.ts'
import { makeHost, waitFor } from './host.ts'
import { FAST, MSG1, MSG2, assertNoSecrets, rejects, signedOut, waitForCode } from './signin-helpers.ts'

/** The screen with the sign-in address taken out wherever it appears: its random state and code_challenge
 *  can hold any short word by chance. (In the tests that use this the address is never wrapped: the fake
 *  wraps only with FAKE_CLAUDE_WRAP, and the stand-in host doesn't wrap at its 500 columns.) */
function withoutAddress(screen: string, url: string) {
  assert.ok(screen.includes(url), 'the address is on the screen whole')
  return screen.split(url).join('')
}

test('a successful sign-in from the phone: address, code, check, ok with the plan', async () => {
  const { t, a } = signedOut()
  const v = a.beginSignIn('handset')
  assert.deepEqual(v.signinFlow, { condition: 'launching', link: null, place: 'handset', signinWay: 'plan_signin', trouble: null })
  assert.equal(t.accountBroadcasts().at(-1).identity.signinFlow.condition, 'launching')
  assert.equal(t.writes.length, 0, 'sign-in progress never persists')
  const l = await waitForCode(a, t, 1)
  assert.ok(l.url.startsWith('https://claude.ai/'))
  assert.equal(a.view().signinFlow!.trouble, null)
  const code = `authcode-${Date.now()}#${l.state}`
  await a.enterCode(` ${code} `)
  assert.equal(a.view().signinFlow!.condition, 'wrapping_up')
  await waitFor(() => a.view().signinFlow === null, 5000, 'done')
  const after = a.view()
  assert.equal(after.condition, 'fine')
  assert.equal(after.tier, 'max')
  assert.equal(t.fake.statusCalls(), 1)
  assert.deepEqual(t.fake.flags(), ['--claudeai'])
  assert.equal(t.count('startSignInTerminal'), 1)
  // never in the file
  const file = JSON.stringify(t.writes)
  assert.ok(!file.includes(l.state) && !file.includes('"login"'), 'no login field (loginExpiresAt is a field of its own)')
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
    a.beginSignIn('handset')
    const l = await waitForCode(a, t, 1)
    assert.equal(a.view().signinFlow!.link, l.url, JSON.stringify(env))
    await a.enterCode(`c0de#${l.state}`)
    await waitFor(() => a.view().signinFlow === null, 5000)
    assert.equal(a.view().condition, 'fine')
    assertNoSecrets(t, ['c0de'])
  }
})

test('console sign-in: the method goes to the program', async () => {
  const { t, a } = signedOut()
  const v = a.beginSignIn('handset', { method: 'console' })
  assert.equal(v.signinFlow!.signinWay, 'console')
  const l = await waitForCode(a, t, 1)
  assert.ok(l.url.startsWith('https://platform.claude.com/'))
  assert.deepEqual(t.fake.flags(), ['--console'])
  assert.deepEqual(t.callsOf('startSignInTerminal'), [['console']])
  a.cancelSignIn()
})

test('starting one while one runs returns the same; not needed while ok', async () => {
  const { t, a } = signedOut()
  const v1 = a.beginSignIn('handset')
  const v2 = a.beginSignIn('computer', { method: 'console', again: true })
  assert.deepEqual(v2, v1)
  assert.equal(t.count('startSignInTerminal'), 1)
  await waitForCode(a, t, 1)
  assert.equal(a.beginSignIn('computer').signinFlow!.place, 'handset')
  a.cancelSignIn()

  const t2 = makeHost()
  const b = openAccount(t2.host, FAST)
  await rejects(() => b.beginSignIn('handset'), 409, 'needless', 'Claude Code is already signed in on this server.')
  assert.equal(t2.count('startSignInTerminal'), 0)
})

test('a terminal that cannot start: the error passes through', async () => {
  const { t, a } = signedOut({ failStart: () => true })
  await rejects(() => a.beginSignIn('handset'), 409, 'no_claude', 'Claude Code is not installed.')
  assert.equal(a.view().signinFlow, null)
  assert.equal(t.broadcasts.length, 0)
})

test('codes that are refused before typing', async () => {
  const { t, a } = signedOut()
  await rejects(a.enterCode('abc#def'), 409, 'signin_missing', 'No sign-in is running. Start it again.')
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  const bad = 'That doesn’t look like a sign-in code. Copy it again.'
  for (const c of ['', '   ', null, undefined, 'ab c#def', 'abc#d\tef', 'abc\u0007#def', `${'x'.repeat(2048)}#${l.state}`]) {
    await rejects(a.enterCode(c), 400, 'passcode_wrong', bad)
  }
  const notWhole = 'That isn’t the whole code. Copy it again from the sign-in page.'
  for (const c of ['abcdef', '#' + l.state, 'abc#', 12345]) await rejects(a.enterCode(c), 400, 'passcode_wrong', notWhole)
  const other = 'That code is from another sign-in. Open the sign-in page again and copy the code it shows now.'
  await rejects(a.enterCode('abc#someotherstate'), 400, 'passcode_wrong', other)
  await rejects(a.enterCode(`abc#${l.state.slice(0, -2)}`), 400, 'passcode_wrong', other)
  assert.equal(a.view().signinFlow!.condition, 'code_awaited')
  assert.equal(t.fake.statusCalls(), 0)
  // nothing was typed (the address, with its random state and code_challenge, is taken out first)
  assert.ok(!withoutAddress(t.term(1).screen, l.url).includes('abc'))
  a.cancelSignIn()
  assertNoSecrets(t, ['someotherstate'])
})

test('one code at a time: not_ready while one is being answered', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_DELAY_MS: '400' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  const p1 = a.enterCode(`one#${l.state}`)
  const p2 = a.enterCode(`two#${l.state}`)
  await rejects(p2, 409, 'unprepared', 'A code is already on its way. Wait a moment.')
  await p1
  await rejects(a.enterCode(`three#${l.state}`), 409, 'unprepared', 'A code is already on its way. Wait a moment.')
  await waitFor(() => a.view().signinFlow === null, 5000)
  assert.equal(a.view().condition, 'fine')
  const screen = withoutAddress(t.term(1).screen, l.url)
  assert.ok(!screen.includes('two') && !screen.includes('three'))
})

test('one code at a time even after a progress line below the prompt', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_DELAY_MS: '400', FAKE_CLAUDE_PROGRESS: '1' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`one#${l.state}`)
  await waitFor(() => t.term(1).screen.includes('please wait'), 5000, 'progress line')
  await new Promise((r) => setTimeout(r, 60)) // several looks read the progress line as an answer
  assert.equal(a.view().signinFlow!.condition, 'wrapping_up')
  await rejects(a.enterCode(`two#${l.state}`), 409, 'unprepared', 'A code is already on its way. Wait a moment.')
  await waitFor(() => a.view().signinFlow === null, 5000)
  assert.equal(a.view().condition, 'fine')
  assert.ok(!t.term(1).screen.includes('two#'))
  assertNoSecrets(t, ['one#', 'two#'])
})

test('the prompt never shows: not ready', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_NO_PROMPT: '1' } }, { codeWaitMs: 150 })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await rejects(a.enterCode(`c#${l.state}`), 409, 'unprepared', 'The sign-in isn’t ready for a code yet. Try again in a moment.')
  assert.equal(a.view().signinFlow!.condition, 'code_awaited')
  // the busy mark is cleared
  await rejects(a.enterCode(`c#${l.state}`), 409, 'unprepared', 'The sign-in isn’t ready for a code yet. Try again in a moment.')
  a.cancelSignIn()
})

test('a line the program did not accept: back to waiting with the first message, then a good code', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Bad#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'code_awaited', 5000)
  assert.equal(a.view().signinFlow!.trouble, MSG1)
  assert.equal(a.view().signinFlow!.link, l.url)
  await a.enterCode(`good#${l.state}`)
  assert.equal(a.view().signinFlow!.trouble, null)
  await waitFor(() => a.view().signinFlow === null, 5000)
  assert.equal(a.view().condition, 'fine')
  assert.equal(t.count('startSignInTerminal'), 1)
})

test('a refused code restarts at a new address, three times, then fails; the method is kept', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('computer', { method: 'console' })
  for (let n = 1; n <= 4; n++) {
    const l = await waitForCode(a, t, n)
    const v = a.view().signinFlow!
    assert.equal(v.signinWay, 'console')
    assert.equal(v.place, 'computer')
    assert.equal(v.trouble, n === 1 ? null : MSG2)
    // a code from the sign-in before is from another sign-in
    if (n > 1) await rejects(a.enterCode(`Wrong#${t.fake.login(n - 1).state}`), 400, 'passcode_wrong', 'That code is from another sign-in. Open the sign-in page again and copy the code it shows now.')
    await a.enterCode(`Wrong${n}#${l.state}`)
    if (n < 4) await waitFor(() => t.fake.logins() === n + 1, 5000, 'restart')
  }
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.deepEqual(a.view().signinFlow, { condition: 'broke', link: null, place: 'computer', signinWay: 'console', trouble: 'That code didn’t work either. Start the sign-in again.' })
  assert.deepEqual(t.fake.flags(), ['--console', '--console', '--console', '--console'])
  assert.equal(t.fake.statusCalls(), 0, 'a refused code changed nothing on disk: no check')
  assert.equal(a.view().condition, 'signed_out')
  assert.equal(t.count('openWindow'), 4, 'each mac sign-in opens its window once')
  // a failed sign-in: no code can go in; a new one may start
  await rejects(a.enterCode(`x#${t.fake.login(4).state}`), 409, 'signin_missing', 'No sign-in is running. Start it again.')
  const v = a.beginSignIn('handset')
  assert.equal(v.signinFlow!.condition, 'launching')
  assert.equal(v.signinFlow!.trouble, null)
  await waitForCode(a, t, 5)
  a.cancelSignIn()
  assertNoSecrets(t, ['Wrong1', 'Wrong2', 'Wrong3', 'Wrong4'])
})

test('a restart that cannot start: failed', async () => {
  const { t, a } = signedOut({ failStart: (n) => n === 2 })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Wrong#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000)
  assert.deepEqual(a.view().signinFlow, { condition: 'broke', link: null, place: 'handset', signinWay: 'plan_signin', trouble: 'The sign-in didn’t finish. Try again.' })
})

test('an on-hold answer ends with its words and no restart', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Held#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000)
  assert.equal(a.view().signinFlow!.trouble, "Your account is on hold and can't sign in to Claude Code. View details or appeal: https://claude.ai/settings/account")
  assert.equal(a.view().signinFlow!.link, null)
  assert.equal(t.count('startSignInTerminal'), 1)
  assert.equal(a.view().condition, 'signed_out')
  assertNoSecrets(t)
})

test('Ctrl-C at the prompt is not a sign-in', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('handset')
  await waitForCode(a, t, 1)
  t.term(1).child.kill('SIGINT') // the test's own child, standing in for a person's Ctrl-C
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000)
  assert.equal(a.view().signinFlow!.trouble, 'The sign-in didn’t finish. Try again.')
  assert.equal(a.view().condition, 'signed_out')
  assert.equal(t.count('startSignInTerminal'), 1)
  assert.equal(t.fake.signedIn(), false)
})

test('timing out', async () => {
  const { t, a } = signedOut({}, { signInMs: 250 })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000)
  assert.deepEqual(a.view().signinFlow, { condition: 'broke', link: null, place: 'handset', signinWay: 'plan_signin', trouble: 'The sign-in timed out. Try again.' })
  assert.equal(t.count('stopTerminal'), 1)
  assert.equal(t.term(1).closed, true)
  await rejects(a.enterCode(`x#${l.state}`), 409, 'signin_missing', 'No sign-in is running. Start it again.')
})

test('cancelling', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  a.cancelSignIn()
  assert.equal(a.view().signinFlow, null)
  assert.equal(t.accountBroadcasts().at(-1).identity.signinFlow, null)
  assert.deepEqual(t.callsOf('stopTerminal'), [['term-1', t.term(1).child.pid]])
  await waitFor(() => t.term(1).closed, 5000)
  await new Promise((r) => setTimeout(r, 50))
  assert.equal(a.view().signinFlow, null, 'its end changes nothing')
  assert.equal(t.fake.statusCalls(), 0)
  await rejects(a.enterCode(`x#${l.state}`), 409, 'signin_missing', 'No sign-in is running. Start it again.')
  a.cancelSignIn() // nothing
  assert.equal(t.count('stopTerminal'), 1)
})

test('cancelling while a code waits for the prompt', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_NO_PROMPT: '1' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  const p = a.enterCode(`x#${l.state}`)
  await new Promise((r) => setTimeout(r, 50))
  a.cancelSignIn()
  await rejects(p, 409, 'signin_missing', 'No sign-in is running. Start it again.')
})

test('signing in again while ok: a refused code restarts, the account being ok does not end it', async () => {
  const t = makeHost()
  t.fake.signIn()
  const a = openAccount(t.host, FAST)
  await a.check()
  assert.equal(a.view().condition, 'fine')
  const v = a.beginSignIn('handset', { again: true })
  assert.equal(v.signinFlow!.condition, 'launching')
  const l1 = await waitForCode(a, t, 1)
  await a.enterCode(`Wrong#${l1.state}`)
  const l2 = await waitForCode(a, t, 2)
  assert.equal(a.view().signinFlow!.trouble, MSG2)
  await a.enterCode(`fine#${l2.state}`)
  await waitFor(() => a.view().signinFlow === null, 5000)
  assert.equal(a.view().condition, 'fine')
  assert.equal(t.fake.statusCalls(), 2, 'the success got a check of its own')
})

test('signing in again while ok: an on-hold answer fails with its words', async () => {
  const t = makeHost({ fakeEnv: {} })
  const a = openAccount(t.host, FAST)
  const v = a.beginSignIn('handset', { again: true })
  assert.equal(v.signinFlow!.condition, 'launching')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Held#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000)
  assert.ok(a.view().signinFlow!.trouble!.startsWith('Your account is on hold'))
})

test('a mac sign-in opens its window after the address, or late without one', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('computer')
  await waitForCode(a, t, 1)
  await waitFor(() => t.count('openWindow') === 1, 5000)
  await new Promise((r) => setTimeout(r, 60))
  assert.equal(t.count('openWindow'), 1)
  a.cancelSignIn()

  const s = signedOut({ fakeEnv: { FAKE_CLAUDE_URL_DELAY_MS: '600' } }, { lateOpenMs: 100 })
  s.a.beginSignIn('computer')
  await waitFor(() => s.t.count('openWindow') === 1, 5000)
  assert.equal(s.a.view().signinFlow!.link, null, 'opened before the address showed')
  await waitForCode(s.a, s.t, 1)
  assert.equal(s.t.count('openWindow'), 1)
  s.a.cancelSignIn()
})

test('a terminal found dead while watching ends the sign-in', async () => {
  const { t, a } = signedOut()
  a.beginSignIn('handset')
  await waitForCode(a, t, 1)
  // the terminal holder loses it without telling: the exit listener is never called
  t.term(1).exitListeners.length = 0
  t.term(1).child.kill('SIGKILL')
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000)
  assert.equal(a.view().signinFlow!.trouble, 'The sign-in didn’t finish. Try again.')
})
