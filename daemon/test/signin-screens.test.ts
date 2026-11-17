// The real `claude auth login` screens (Claude Code 2.1.322, in the daemon's 500-column holder; recorded by
// signin-e2e.test.ts with HN_SIGNIN_DUMP, each sign-in's state and challenge replaced by made-up characters
// of the same length), read as the account code reads them. Claude Code puts the terminal in raw mode at
// its prompt, so a code typed there never shows and its answer lands on the prompt's own line
// (docs/DECISIONS.md, "Signing in from the phone reads Claude Code's answer on its prompt line").
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { afterCode, readSignIn, signInState } from '../src/account.ts'
import { countNotAccepted, isRefusedAnswer } from '../src/account/signin-reading.ts'

const screen = (name: string) => readFileSync(join(import.meta.dirname, 'fixtures', 'login-screens', name), 'utf8')
const PROMPT = 'Paste code here if prompted > '
const refused = screen('auth-login-refused.txt')
// What a right code ends with. Not recorded (a real sign-in is never completed here): the refused screen
// with the line Claude Code 2.1.322 writes instead, `process.stdout.write("Login successful.\n")`, read
// from its binary, at the same place.
const success = refused.replace(/(?<=Paste code here if prompted > ).*/, 'Login successful.')

test('the sign-in page is read whole off both methods’ screens, the Console’s joined back across its wrap', () => {
  const sub = readSignIn(screen('auth-login-subscription.txt'), 500)
  assert.match(sub!.url, /^https:\/\/claude\.com\/cai\/oauth\/authorize\?code=true&.*&state=FAKE-STATE-[a-z0-9]+$/)
  assert.equal(sub!.atLineEnd, true)
  const con = readSignIn(screen('auth-login-console.txt'), 500)
  assert.match(con!.url, /^https:\/\/platform\.claude\.com\/oauth\/authorize\?code=true&.*&state=FAKE-STATE-[a-z0-9]+$/)
  assert.ok(con!.url.endsWith('12345'), 'the line after the full one is the address’s tail')
  assert.equal(signInState(con!.url), 'FAKE-STATE-abcdefghijklmnopqrstuvwxyz012345')
})

test('the prompt shows no code, and Claude Code’s answer is on the prompt’s own line', () => {
  for (const s of [screen('auth-login-invalid.txt'), refused]) {
    const line = s.split('\n').find((l) => l.includes(PROMPT))!
    assert.ok(line.startsWith(PROMPT) && line.length > PROMPT.length, line)
  }
})

test('"Login successful." on the prompt line is the answer: a sign-in', () => {
  assert.equal(afterCode(success), 'Login successful.')
  assert.equal(afterCode(success, true), 'Login successful.')
})

test('"Login failed: …" on the prompt line is the answer: a refused code', () => {
  assert.match(afterCode(refused) ?? '', /^Login failed: That code wasn't accepted\./)
  assert.match(afterCode(refused, true) ?? '', /^Login failed: /)
})

test('"Invalid code" on the prompt line is no answer: the prompt waits for another', () => {
  assert.equal(afterCode(screen('auth-login-invalid.txt')), null)
  assert.equal(afterCode(screen('auth-login-invalid.txt'), true), null)
  assert.equal(afterCode(screen('auth-login-subscription.txt')), null)
})

// Claude Code 2.1.326's screens (docs/DECISIONS.md, "Claude Code 2.1.326: sign-in's wrong code and the
// terminal's rewind"): its prompt echoes, a line it turns away gets a sentence and the prompt again, a code it
// takes gets "Signing in…", and a refused one "Couldn't log in: …" where 2.1.325 wrote "Login failed: …".
// auth-login-326-incomplete.txt was recorded by signin-e2e.test.ts (HN_SIGNIN_DUMP); auth-login-326-refused.txt
// through the phone's route with a made-up code, in a sandbox with no network where a local stand-in for the
// token server refused it. State and challenge made up, as above.
const incomplete326 = screen('auth-login-326-incomplete.txt')
const refused326 = screen('auth-login-326-refused.txt')
const REFUSED_326 = "Couldn't log in: That code wasn't accepted. It may be incomplete, expired, already used, or from an earlier sign-in attempt. Sign in again to get a new code."

test('2.1.326: a line turned away is no answer and counts as not accepted; the prompt is written again, empty', () => {
  const prompts = incomplete326.split('\n').filter((l) => l.startsWith(PROMPT))
  assert.deepEqual(prompts, [`${PROMPT}NoHashHereSoNotACode`, PROMPT])
  assert.equal(afterCode(incomplete326), null)
  assert.equal(afterCode(incomplete326, true), null)
  assert.equal(countNotAccepted(incomplete326), 1)
  assert.equal(countNotAccepted(screen('auth-login-invalid.txt')), 1, 'the older sentence still counts')
})

test('2.1.326: a refused code’s answer is the "Couldn\'t log in" line alone, never "Signing in…" or the code, and it is a refusal', () => {
  assert.ok(refused326.includes('Signing in…'))
  assert.equal(afterCode(refused326), REFUSED_326)
  assert.equal(afterCode(refused326, true), REFUSED_326)
  assert.ok(isRefusedAnswer(afterCode(refused326)!))
  assert.ok(isRefusedAnswer(afterCode(refused)!), 'the older "Login failed" still is')
  assert.equal(countNotAccepted(refused326), 0)
})

test('2.1.326: "Signing in…" alone is no answer yet; then "Login successful." is the answer', () => {
  // While it tries the code (the refused screen up to its progress line), and what a right code ends with: the
  // line Claude Code 2.1.326 writes, `process.stdout.write("Login successful.\n")`, read from its binary.
  const trying = refused326.replace(/^Couldn't log in: .*$/m, '')
  assert.equal(afterCode(trying, true), null)
  assert.equal(afterCode(trying), null)
  const success326 = refused326.replace(/^Couldn't log in: .*$/m, 'Login successful.')
  assert.equal(afterCode(success326), 'Login successful.')
  assert.equal(afterCode(success326, true), 'Login successful.')
})

test('where a terminal echoes, the code on the prompt line is never an answer', () => {
  assert.equal(afterCode(`${PROMPT}Code0123456789#FAKE-STATE-abc\nLogin successful.\n`), 'Login successful.')
  assert.equal(afterCode(`${PROMPT}Code0123456789#FAKE-STATE-abc\n`), null)
  assert.equal(afterCode(`${PROMPT}Code0123456789#FAKE-STATE-abc\n`, true), null)
})
