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

test('where a terminal echoes, the code on the prompt line is never an answer', () => {
  assert.equal(afterCode(`${PROMPT}Code0123456789#FAKE-STATE-abc\nLogin successful.\n`), 'Login successful.')
  assert.equal(afterCode(`${PROMPT}Code0123456789#FAKE-STATE-abc\n`), null)
  assert.equal(afterCode(`${PROMPT}Code0123456789#FAKE-STATE-abc\n`, true), null)
})
