// Change 2: the real sign-in program turns its terminal's echo off at its prompt, so nothing typed shows,
// no line break follows, and its answer lands on the prompt's own line, right after `> `.
import './sandbox.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { openAccount } from '../../src/account/core.ts'
import { makeHost, waitFor } from './host.ts'
import { FAST, H, MSG1, MSG2, ON_HOLD, assertNoSecrets, signedOut, waitForCode } from './signin-helpers.ts'

const PROMPT_LINE = 'Paste code here if prompted > '

test('echo off: a right code from a sign-out an API error reported, the token still reading as signed in', async () => {
  const t = makeHost({ echo: false, file: { account: { state: 'logged_out', reason: 'rejected', since: Date.now() - H } } })
  t.fake.signIn() // the token on disk still reads as signed in
  const a = openAccount(t.host, FAST)
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`rightcode#${l.state}`)
  await waitFor(() => t.term(1).closed, 5000, 'the program ends')
  // what the screen really looks like: the answer on the prompt's own line, and no code anywhere
  assert.ok(t.term(1).screen.includes(`${PROMPT_LINE}Login successful.`))
  assert.ok(!t.term(1).screen.includes('rightcode'))
  await waitFor(() => a.view().signinFlow === null || a.view().signinFlow!.condition === 'broke', 5000, 'the end of the sign-in')
  const v = a.view()
  assert.equal(v.signinFlow, null, `the sign-in finished (login: ${JSON.stringify(v.signinFlow)})`)
  assert.equal(v.condition, 'fine')
  assert.equal(v.cause, null)
  assert.equal(v.tier, 'max')
  assertNoSecrets(t, ['rightcode'])
})

test('echo off: a right code from a sign-out a check found, within 10 seconds of that check', async () => {
  const t = makeHost({ echo: false })
  const a = openAccount(t.host, FAST)
  await a.check()
  assert.equal(a.view().condition, 'signed_out')
  assert.equal(a.view().cause, 'signed_out')
  const checkedAt = Date.now()
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`rightcode#${l.state}`)
  await waitFor(() => a.view().signinFlow === null || a.view().signinFlow!.condition === 'broke', 5000, 'the end of the sign-in')
  assert.ok(Date.now() - checkedAt < 10000, 'still within 10 s of the first check')
  const v = a.view()
  assert.equal(v.signinFlow, null, `the sign-in finished (login: ${JSON.stringify(v.signinFlow)})`)
  assert.equal(v.condition, 'fine')
  assert.equal(v.tier, 'max')
  assert.equal(t.fake.statusCalls(), 2, 'the sign-in got a check of its own')
})

test('echo off: a refused code starts over at a new address with the second message', async () => {
  const { t, a } = signedOut({ echo: false })
  a.beginSignIn('handset')
  const l1 = await waitForCode(a, t, 1)
  await a.enterCode(`Wrong#${l1.state}`)
  const l2 = await waitForCode(a, t, 2)
  assert.notEqual(l2.url, l1.url)
  assert.ok(t.term(1).screen.includes(`${PROMPT_LINE}Login failed:`))
  assert.equal(a.view().signinFlow!.trouble, MSG2)
  assert.equal(t.fake.statusCalls(), 0, 'a refused code: no check')
  assert.match(t.logText(), /sign-in ended: term-1 exit 1, answer login failed, code typed yes, timed out no/)
  a.cancelSignIn()
  assertNoSecrets(t, ['Wrong#'])
})

test('echo off: an on-hold answer fails with its words, no restart', async () => {
  const { t, a } = signedOut({ echo: false })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Held#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.ok(t.term(1).screen.includes(`${PROMPT_LINE}Your account is on hold`))
  assert.deepEqual(a.view().signinFlow, { condition: 'broke', link: null, place: 'handset', signinWay: 'plan_signin', trouble: ON_HOLD })
  assert.equal(t.count('startSignInTerminal'), 1)
  assert.equal(a.view().condition, 'signed_out')
  assertNoSecrets(t, ['Held#'])
})

test('echo off: a line not accepted (no new prompt shown), then a right code', async () => {
  const { t, a } = signedOut({ echo: false, fakeEnv: { FAKE_CLAUDE_NO_REPROMPT: '1' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`Bad#${l.state}`)
  await waitFor(() => a.view().signinFlow?.condition === 'code_awaited', 5000, 'waiting again')
  assert.ok(t.term(1).screen.includes(`${PROMPT_LINE}Invalid code.`))
  assert.equal(a.view().signinFlow!.trouble, MSG1)
  await a.enterCode(`good#${l.state}`)
  await waitFor(() => a.view().signinFlow === null || a.view().signinFlow!.condition === 'broke', 5000, 'the end of the sign-in')
  assert.equal(a.view().signinFlow, null)
  assert.equal(a.view().condition, 'fine')
  assertNoSecrets(t, ['Bad#', 'good#'])
})
