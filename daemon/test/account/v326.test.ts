// Change 4: the sign-in program's prompt from version 2.1.326 (it echoes; new sentences; `Signing in…`;
// `Couldn't log in`).
import './sandbox.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { openAccount } from '../../src/account/core.ts'
import { answerBelowPrompt, countNotAccepted, isRefusedAnswer, pageAddress } from '../../src/account/signin-reading.ts'
import { makeHost, waitFor } from './host.ts'
import { FAST, H, MSG1, MSG2, ON_HOLD, assertNoSecrets, signedOut, waitForCode } from './signin-helpers.ts'

const P = 'Paste code here if prompted > '
const STATE = 'U3RhdGVPZk91ck93bk1ha2luZ19fYWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXowMTIzNDU2Nzg5'
const URL326 = 'https://claude.com/cai/oauth/authorize?code=true&client_id=11111111-2222-4333-8444-555555555555' +
  '&response_type=code&redirect_uri=https%3A%2F%2Fplatform.claude.com%2Foauth%2Fcode%2Fcallback' +
  '&scope=org%3Acreate_api_key+user%3Aprofile+user%3Ainference+user%3Asessions%3Aclaude_code+user%3Amcp_servers' +
  '&code_challenge=Zz9yY8xX7wW6vV5uU4tT3sS2rR1qQ0pP9oO8nN7mM6l&code_challenge_method=S256' +
  `&state=${STATE}`
const START = ['Opening browser to sign in…', `If the browser didn't open, visit: ${URL326}`].join('\n')
const screen = (...lines: string[]) => [START, ...lines].join('\n')

const FULL = "That doesn't look like the full code. Copy all of it, including the # in the middle."
const WEB = "That's a web address, not the code. If it's a sign-in link, open it in your browser. If the last page shows a code, paste it here."
const LOCAL = 'That address only works in a browser on this machine. Open the sign-in address shown above instead, and paste the code its last page shows.'
const VERIFY = 'That looks like a verification code. Enter it in your browser, on the page that asks for it. If a page then shows a longer code, paste it here.'
const COULDNT = "Couldn't log in: That code wasn't accepted. It may be incomplete, expired, already used, or from an earlier sign-in attempt. Sign in again to get a new code."
const CODE = `MadeUpCode0123#${STATE}`

test('2.1.326 screens: answerBelowPrompt, live and not', () => {
  assert.ok(URL326.length >= 450, 'an address as long as a real one')
  assert.equal(pageAddress(screen(P), 500), URL326)
  for (const live of [false, true]) {
    // after starting
    assert.equal(answerBelowPrompt(screen(P), live), null)
    // turned away: the last prompt is the new, empty one
    assert.equal(answerBelowPrompt(screen(`${P}NoHashHereSoNotACode`, FULL, P), live), null)
    for (const why of [FULL, WEB, LOCAL, VERIFY]) {
      assert.equal(answerBelowPrompt(screen(`${P}xx`, why, P), live), null, why)
      // even if the new prompt has not shown yet
      assert.equal(answerBelowPrompt(screen(`${P}xx`, why), live), null, why)
    }
    // the typed code and `Signing in…`, nothing more: no answer yet, never the code
    assert.equal(answerBelowPrompt(screen(`${P}${CODE}`, 'Signing in…'), live), null)
    assert.equal(answerBelowPrompt(screen(`${P}${CODE}`, 'Signing in…', ''), live), null)
    assert.equal(answerBelowPrompt(screen(`${P}${CODE}`, '  Signing in...  ', ''), live), null)
    // refused
    assert.equal(answerBelowPrompt(screen(`${P}${CODE}`, 'Signing in…', COULDNT), live), COULDNT)
    assert.equal(answerBelowPrompt(screen(`${P}${CODE}`, 'Signing in…', COULDNT, ''), live), COULDNT)
    // the right code
    assert.equal(answerBelowPrompt(screen(`${P}${CODE}`, 'Signing in…', 'Login successful.', ''), live), 'Login successful.')
    // turned away, then a right code
    assert.equal(answerBelowPrompt(screen(`${P}x`, FULL, `${P}${CODE}`, 'Signing in…', 'Login successful.'), live), 'Login successful.')
    // the code is never the answer
    for (const s of [screen(`${P}${CODE}`), screen(`${P}${CODE}`, 'Signing in…', COULDNT)]) {
      assert.ok(!(answerBelowPrompt(s, live) ?? '').includes('MadeUpCode'))
    }
  }
  // `Signing in…` only exactly: other text with those words stays
  assert.equal(answerBelowPrompt(`${P}c#d\nSigning in… done\n`), 'Signing in… done')
  // the older screens (CHANGE-2) as before
  assert.equal(answerBelowPrompt(`${P}Login successful.`), 'Login successful.')
  assert.equal(answerBelowPrompt(`${P}Invalid code. Please make sure the full code was copied.`), null)
  assert.equal(answerBelowPrompt(`${P}Login failed: x y`), 'Login failed: x y')
  assert.equal(answerBelowPrompt(`${P}abc#def\nLogin successful.\n`), 'Login successful.')
})

test('the count of not-accepted sentences: all six, any case', () => {
  const six = ['Invalid code. Please make sure the full code was copied.', 'That code is not from this sign-in.', FULL, WEB, LOCAL, VERIFY]
  for (const s of six) {
    assert.equal(countNotAccepted(s), 1, s)
    assert.equal(countNotAccepted(s.toUpperCase()), 1, s)
    assert.equal(countNotAccepted(s.toLowerCase()), 1, s)
    assert.equal(answerBelowPrompt(`${P}x#y\n${s}\n`), null, s)
  }
  assert.equal(countNotAccepted(six.join('\n')), 6)
  // a typographic apostrophe too
  assert.equal(countNotAccepted('That doesn’t look like the full code.'), 1)
  assert.equal(countNotAccepted('That’s a web address, not the code.'), 1)
  // the 2.1.326 turned-away screen counts one
  assert.equal(countNotAccepted(screen(`${P}NoHashHereSoNotACode`, FULL, P)), 1)
  assert.equal(countNotAccepted(screen(P)), 0)
  assert.equal(countNotAccepted(screen(`${P}${CODE}`, 'Signing in…', COULDNT)), 0)
})

test('refused answers: Login failed or Couldn\'t log in', () => {
  assert.ok(isRefusedAnswer(COULDNT))
  assert.ok(isRefusedAnswer('Couldn’t log in: x'))
  assert.ok(isRefusedAnswer('Login failed: x'))
  assert.ok(!isRefusedAnswer('Login successful.'))
  assert.ok(!isRefusedAnswer(ON_HOLD))
})

const V326 = { FAKE_CLAUDE_V326: '1' }
const END = (a: ReturnType<typeof openAccount>) => () => a.view().signinFlow === null || a.view().signinFlow!.condition === 'broke'

test('2.1.326 through the fake: a refused code starts over three times, then fails', async () => {
  const { t, a } = signedOut({ fakeEnv: V326 })
  a.beginSignIn('handset')
  for (let n = 1; n <= 4; n++) {
    const l = await waitForCode(a, t, n)
    assert.equal(a.view().signinFlow!.trouble, n === 1 ? null : MSG2)
    await a.enterCode(`Wrong${n}#${l.state}`)
    if (n < 4) await waitFor(() => t.fake.logins() === n + 1, 5000, 'restart')
  }
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.ok(t.term(1).screen.includes(`${P}Wrong1#${t.fake.login(1).state}\nSigning in…\nCouldn't log in:`), 'the real screen')
  assert.deepEqual(a.view().signinFlow, { condition: 'broke', link: null, place: 'handset', signinWay: 'plan_signin', trouble: 'That code didn’t work either. Start the sign-in again.' })
  assert.equal(t.fake.statusCalls(), 0)
  assert.match(t.logText(), /sign-in ended: term-1 exit 1, answer login failed, code typed yes, timed out no/)
  assert.match(t.logText(), /sign-in failed: term-4 exit 1 \(refused again\)/)
  assertNoSecrets(t, ['Wrong1', 'Wrong2', 'Wrong3', 'Wrong4'])
})

test('2.1.326 through the fake: a right code from a sign-out an API error reported', async () => {
  const t = makeHost({ fakeEnv: V326, file: { account: { state: 'logged_out', reason: 'rejected', since: Date.now() - H } } })
  t.fake.signIn() // the token on disk still reads as signed in
  const a = openAccount(t.host, FAST)
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`rightcode#${l.state}`)
  await waitFor(END(a), 5000, 'the end of the sign-in')
  assert.ok(t.term(1).screen.includes(`${P}rightcode#${l.state}\nSigning in…\nLogin successful.`), 'the real screen')
  const v = a.view()
  assert.equal(v.signinFlow, null, `the sign-in finished (login: ${JSON.stringify(v.signinFlow)})`)
  assert.equal(v.condition, 'fine')
  assert.equal(v.cause, null)
  assert.equal(v.tier, 'max')
  assert.match(t.logText(), /sign-in ended: term-1 exit 0, answer signed in, code typed yes, timed out no/)
  assertNoSecrets(t, ['rightcode'])
})

test('2.1.326 through the fake: a code turned away before it is tried, then a right code', async () => {
  // the sign-in's own time is long: going back to waiting must not wait for it
  const { t, a } = signedOut({ fakeEnv: V326 }, { signInMs: 60000 })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  const began = Date.now()
  await a.enterCode(`https://claude.ai/some/page#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'code_awaited', 3000, 'waiting again')
  assert.ok(Date.now() - began < 3000)
  assert.equal(a.view().signinFlow!.trouble, MSG1)
  assert.ok(t.term(1).screen.endsWith(`${WEB}\n${P}`), 'the real screen: the sentence and an empty prompt')
  assert.match(t.logText(), /sign-in code not accepted, the prompt waits for another: term-1/)
  await a.enterCode(`good#${l.state}`)
  await waitFor(END(a), 5000, 'the end of the sign-in')
  assert.equal(a.view().signinFlow, null)
  assert.equal(a.view().condition, 'fine')
  assert.equal(t.count('startSignInTerminal'), 1)
  assertNoSecrets(t, ['good#', 'some/page'])
})

test('2.1.326 through the fake: a line with no `#` typed at the terminal brings the waiting view back', async () => {
  const { t, a } = signedOut({ fakeEnv: V326 }, { signInMs: 60000 })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  // enterCode refuses a line with no `#` itself, so it reaches the program only typed at its terminal
  t.host.pressKeys('term-1', 'NoHashHereSoNotACode\r')
  await waitFor(() => t.term(1).screen.endsWith(`${FULL}\n${P}`), 3000, 'the sentence')
  assert.equal(countNotAccepted(t.term(1).screen), 1)
  assert.equal(a.view().signinFlow!.condition, 'code_awaited')
  await a.enterCode(`good#${l.state}`)
  await waitFor(END(a), 5000, 'the end of the sign-in')
  assert.equal(a.view().signinFlow, null)
  assert.equal(a.view().condition, 'fine')
})

test('2.1.326 through the fake: an on-hold answer fails with its words alone, no restart', async () => {
  const { t, a } = signedOut({ fakeEnv: V326 })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Held#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.ok(t.term(1).screen.includes('Signing in…\nYour account is on hold'))
  assert.deepEqual(a.view().signinFlow, { condition: 'broke', link: null, place: 'handset', signinWay: 'plan_signin', trouble: ON_HOLD })
  assert.equal(t.count('startSignInTerminal'), 1)
  assert.equal(a.view().condition, 'signed_out')
  assertNoSecrets(t, ['Held#'])
})

test('2.1.326 through the fake: while it tries a code, `Signing in…` is not its answer', async () => {
  const { t, a } = signedOut({ fakeEnv: { ...V326, FAKE_CLAUDE_DELAY_MS: '600' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`good#${l.state}`)
  await waitFor(() => t.term(1).screen.includes('Signing in…'), 3000, 'progress line')
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(a.view().signinFlow!.condition, 'wrapping_up')
  // still on its way
  await assert.rejects(a.enterCode(`other#${l.state}`), (e: any) => e.code === 'unprepared')
  await waitFor(END(a), 5000, 'the end of the sign-in')
  assert.equal(a.view().signinFlow, null)
  assert.equal(a.view().condition, 'fine')
  assertNoSecrets(t, ['good#', 'other#'])
})
