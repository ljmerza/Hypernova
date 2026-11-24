// Change 2: a log line for each step of a sign-in, exactly these words, and still nothing secret in the log.
import './sandbox.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { openAccount } from '../../src/account/core.ts'
import { makeHost, waitFor, type TestHost } from './host.ts'
import { FAST, MSG2, assertNoSecrets, rejects, signedOut, waitForCode } from './signin-helpers.ts'

function signInLines(t: TestHost): string[] {
  return t.logText().split('\n').filter((l) => l.startsWith('sign-in'))
}

const ended = (id: string, exit: string, answer: string, typed: string, timedOut: string) =>
  `sign-in ended: ${id} exit ${exit}, answer ${answer}, code typed ${typed}, timed out ${timedOut}`

for (const echo of [false, true]) {
  test(`one whole sign-in logs each step in order (echo ${echo ? 'on' : 'off'})`, async () => {
    const { t, a } = signedOut({ echo })
    a.beginSignIn('handset')
    const l = await waitForCode(a, t, 1)
    await a.enterCode(`goodcode#${l.state}`)
    await waitFor(() => a.view().signinFlow === null, 5000, 'done')
    assert.equal(a.view().condition, 'fine')
    assert.deepEqual(signInLines(t), [
      'sign-in started: term-1 phone subscription',
      'sign-in address shown: term-1',
      'sign-in code typed: term-1',
      ended('term-1', '0', 'signed in', 'yes', 'no'),
      'sign-in check after it: account ok none',
      'sign-in finished: term-1',
    ])
    assertNoSecrets(t, ['goodcode'])
  })
}

test('a refused code: answer login failed, no check, started again; four times, then failed (refused again)', async () => {
  const { t, a } = signedOut({ echo: false })
  a.beginSignIn('computer', { method: 'console' })
  for (let n = 1; n <= 4; n++) {
    const l = await waitForCode(a, t, n)
    await a.enterCode(`Wrong${n}#${l.state}`)
    if (n < 4) await waitFor(() => t.fake.logins() === n + 1, 5000, 'restart')
  }
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  const lines = signInLines(t)
  assert.deepEqual(lines.slice(0, 5), [
    'sign-in started: term-1 mac console',
    'sign-in address shown: term-1',
    'sign-in code typed: term-1',
    ended('term-1', '1', 'login failed', 'yes', 'no'),
    'sign-in started again after a refused code: term-2 mac console',
  ])
  assert.equal(lines.at(-2), ended('term-4', '1', 'login failed', 'yes', 'no'))
  assert.equal(lines.at(-1), 'sign-in failed: term-4 exit 1 (refused again)')
  assert.ok(!lines.some((x) => x.startsWith('sign-in check after it')), 'a refused code: no check')
  assertNoSecrets(t, ['Wrong1', 'Wrong2', 'Wrong3', 'Wrong4'])
})

test('an on-hold answer: answer other words, check after it, failed (turned away)', async () => {
  const { t, a } = signedOut({ echo: false })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Held#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.deepEqual(signInLines(t).slice(-3), [
    ended('term-1', '1', 'other words', 'yes', 'no'),
    'sign-in check after it: account logged_out not_logged_in',
    'sign-in failed: term-1 exit 1 (turned away)',
  ])
  assertNoSecrets(t, ['Held#'])
})

test('signed in but no plan: failed (signed in but not usable)', async () => {
  const { t, a } = signedOut({ echo: false, fakeEnv: { FAKE_CLAUDE_NO_PLAN: '1' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`goodcode#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.equal(a.view().signinFlow!.trouble, 'Signed in, but Claude still can’t use this account.')
  assert.deepEqual(signInLines(t).slice(-3), [
    ended('term-1', '0', 'signed in', 'yes', 'no'),
    'sign-in check after it: account no_subscription ended',
    'sign-in failed: term-1 exit 0 (signed in but not usable)',
  ])
  assertNoSecrets(t, ['goodcode'])
})

test('timing out: failed (timed out)', async () => {
  const { t, a } = signedOut({ echo: false }, { signInMs: 250 })
  a.beginSignIn('handset')
  await waitForCode(a, t, 1)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.deepEqual(signInLines(t).slice(-4), [
    'sign-in timed out: term-1',
    ended('term-1', '0', 'none', 'no', 'yes'),
    'sign-in check after it: account logged_out not_logged_in',
    'sign-in failed: term-1 exit 0 (timed out)',
  ])
})

test('Ctrl-C, and a terminal found dead: failed (did not finish), the exit code unknown when it is', async () => {
  const { t, a } = signedOut({ echo: false })
  a.beginSignIn('handset')
  await waitForCode(a, t, 1)
  t.term(1).child.kill('SIGINT') // the test's own child
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.deepEqual(signInLines(t).slice(-3), [
    ended('term-1', '0', 'none', 'no', 'no'),
    'sign-in check after it: account logged_out not_logged_in',
    'sign-in failed: term-1 exit 0 (did not finish)',
  ])

  const s = signedOut({ echo: false })
  s.a.beginSignIn('handset')
  await waitForCode(s.a, s.t, 1)
  s.t.term(1).exitListeners.length = 0
  s.t.term(1).child.kill('SIGKILL') // the test's own child
  await waitFor(() => s.a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  const lines = signInLines(s.t)
  assert.equal(lines.find((x) => x.startsWith('sign-in ended')), ended('term-1', 'unknown', 'none', 'no', 'no'))
  assert.equal(lines.at(-1), 'sign-in failed: term-1 exit unknown (did not finish)')
})

test('a line not accepted: the prompt waits for another', async () => {
  const { t, a } = signedOut({ echo: false, fakeEnv: { FAKE_CLAUDE_NO_REPROMPT: '1' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Bad#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'code_awaited', 5000, 'waiting again')
  await a.enterCode(`goodcode#${l.state}`)
  await waitFor(() => a.view().signinFlow === null, 5000, 'done')
  assert.deepEqual(signInLines(t), [
    'sign-in started: term-1 phone subscription',
    'sign-in address shown: term-1',
    'sign-in code typed: term-1',
    'sign-in code not accepted, the prompt waits for another: term-1',
    'sign-in code typed: term-1',
    ended('term-1', '0', 'signed in', 'yes', 'no'),
    'sign-in check after it: account ok none',
    'sign-in finished: term-1',
  ])
  assertNoSecrets(t, ['Bad#', 'goodcode'])
})

test('a new sign-in address on the same terminal replaces the one shown', async () => {
  const { t, a } = signedOut({ echo: false, fakeEnv: { FAKE_CLAUDE_NEW_ADDRESS_MS: '300' } })
  a.beginSignIn('handset')
  await waitFor(() => a.view().signinFlow?.link != null, 5000, 'first address')
  const first = a.view().signinFlow!.link!
  await waitFor(() => a.view().signinFlow?.link !== first, 5000, 'second address')
  const l = t.fake.login(1)
  assert.equal(a.view().signinFlow!.link, l.url)
  assert.equal(a.view().signinFlow!.condition, 'code_awaited')
  assert.equal(a.view().signinFlow!.trouble, MSG2)
  await a.enterCode(`goodcode#${l.state}`)
  await waitFor(() => a.view().signinFlow === null, 5000, 'done')
  assert.equal(a.view().condition, 'fine')
  assert.deepEqual(signInLines(t).slice(0, 4), [
    'sign-in started: term-1 phone subscription',
    'sign-in address shown: term-1',
    'sign-in address shown for a new sign-in: term-1',
    'sign-in code typed: term-1',
  ])
  assert.ok(!t.logText().includes(first.slice(-20)))
  assertNoSecrets(t, ['goodcode'])
})

test('each reason enterCode turns a code away for, logged', async () => {
  const turned = (t: TestHost) => signInLines(t).filter((x) => x.startsWith('sign-in code turned away'))

  // no sign-in at all
  const t0 = makeHost()
  const a0 = openAccount(t0.host, FAST)
  await rejects(a0.enterCode('abc#def'), 409, 'signin_missing', 'No sign-in is running. Start it again.')
  assert.deepEqual(turned(t0), ['sign-in code turned away (not running): none'])

  // the checks before typing, and one already on its way
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_DELAY_MS: '400' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await rejects(a.enterCode('ab c#d'), 400, 'passcode_wrong', 'That doesn’t look like a sign-in code. Copy it again.')
  await rejects(a.enterCode('abcdef'), 400, 'passcode_wrong', 'That isn’t the whole code. Copy it again from the sign-in page.')
  await rejects(a.enterCode('abc#otherstate'), 400, 'passcode_wrong', 'That code is from another sign-in. Open the sign-in page again and copy the code it shows now.')
  const p1 = a.enterCode(`firstcode#${l.state}`)
  await rejects(a.enterCode(`secondcode#${l.state}`), 409, 'unprepared', 'A code is already on its way. Wait a moment.')
  await p1
  await waitFor(() => a.view().signinFlow === null, 5000, 'done')
  assert.deepEqual(turned(t), [
    'sign-in code turned away (not a code): term-1',
    'sign-in code turned away (not whole): term-1',
    'sign-in code turned away (another sign-in): term-1',
    'sign-in code turned away (already on its way): term-1',
  ])
  assertNoSecrets(t, ['firstcode', 'secondcode', 'otherstate', 'ab c'])

  // the prompt never shows, then the sign-in ends while a code waits for it, then a failed one
  const s = signedOut({ fakeEnv: { FAKE_CLAUDE_NO_PROMPT: '1' } }, { codeWaitMs: 150, signInMs: 2000 })
  s.a.beginSignIn('handset')
  const ls = await waitForCode(s.a, s.t, 1)
  await rejects(s.a.enterCode(`c#${ls.state}`), 409, 'unprepared', 'The sign-in isn’t ready for a code yet. Try again in a moment.')
  const waiting = s.a.enterCode(`c#${ls.state}`)
  await new Promise((r) => setTimeout(r, 40))
  s.t.term(1).child.kill('SIGINT') // the test's own child
  await rejects(waiting, 409, 'signin_missing', 'No sign-in is running. Start it again.')
  await waitFor(() => s.a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  await rejects(s.a.enterCode(`c#${ls.state}`), 409, 'signin_missing', 'No sign-in is running. Start it again.')
  assert.deepEqual(turned(s.t), [
    'sign-in code turned away (prompt not shown): term-1',
    'sign-in code turned away (not running): term-1',
    'sign-in code turned away (not running): term-1',
  ])

  // pressing the keys fails
  const k = signedOut({ pressFails: true })
  k.a.beginSignIn('handset')
  const lk = await waitForCode(k.a, k.t, 1)
  await rejects(k.a.enterCode(`c#${lk.state}`), 409, 'signin_missing', 'The sign-in isn’t answering. Start it again.')
  assert.deepEqual(turned(k.t), ['sign-in code turned away (not answering): term-1'])
  k.a.cancelSignIn()
  assertNoSecrets(k.t)
})
