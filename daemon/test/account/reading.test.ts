import './sandbox.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  answerBelowPrompt, betterAddress, findSignInPage, pageAddress, pageState, parseStatusOutput,
} from '../../src/account/signin-reading.ts'

const A = 'https://claude.ai/oauth/authorize?code=true&client_id=x&state=abcdef123456'
const A2 = 'https://claude.ai/oauth/authorize?code=true&client_id=x&state=zzz999'

test('parseStatusOutput reads only the four fields, any exit code', () => {
  const out = JSON.stringify({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: 'max', email: 'a@b.c', orgName: 'Org' })
  const r = parseStatusOutput(out + '\n')
  assert.deepEqual(r, { loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: 'max' })
  assert.deepEqual(Object.keys(r!).sort(), ['apiProvider', 'authMethod', 'loggedIn', 'subscriptionType'])
  assert.deepEqual(parseStatusOutput('{"loggedIn":false,"authMethod":"none"}'), { loggedIn: false, authMethod: 'none', apiProvider: null, subscriptionType: null })
  assert.deepEqual(parseStatusOutput('{"loggedIn":true,"authMethod":"","apiProvider":3,"subscriptionType":null}'), { loggedIn: true, authMethod: null, apiProvider: null, subscriptionType: null })
  assert.equal(parseStatusOutput('not json'), null)
  assert.equal(parseStatusOutput(''), null)
  assert.equal(parseStatusOutput('[]'), null)
  assert.equal(parseStatusOutput('null'), null)
  assert.equal(parseStatusOutput('"x"'), null)
  assert.equal(parseStatusOutput('{"loggedIn":"true"}'), null)
  assert.equal(parseStatusOutput('{}'), null)
})

test('findSignInPage: first link on Anthropic domains, with whether it ends the line', () => {
  assert.deepEqual(findSignInPage(`Opening…\nIf the browser didn't open, visit: ${A}\nPaste code here if prompted > `, 500), { url: A, atLineEnd: true })
  // text after it on the line
  assert.deepEqual(findSignInPage(`visit: ${A} (opens in your browser)\n`, 500), { url: A, atLineEnd: false })
  // another domain ignored, a later line used
  assert.deepEqual(findSignInPage(`see https://example.com/terms first\nvisit: ${A}\n`, 500), { url: A, atLineEnd: true })
  assert.equal(findSignInPage('see https://example.com/x only\n', 500), null)
  assert.equal(findSignInPage('https://claude.ai.evil.com/x\n', 500), null)
  assert.equal(findSignInPage('https://evilclaude.ai/x\n', 500), null)
  assert.equal(findSignInPage('http://claude.ai/x\n', 500), null)
  assert.equal(findSignInPage('nothing here', 500), null)
  for (const ok of ['https://claude.ai', 'https://Claude.AI/x', 'https://platform.claude.com/oauth?x=1', 'https://a.b-c.anthropic.com#f', 'https://claude.com?q']) {
    assert.equal(pageAddress(ok + '\n', 500), ok, ok)
  }
})

test('findSignInPage joins an address wrapped at the terminal width', () => {
  const line = `visit: ${A}`
  const cols = 30
  const wrapped: string[] = []
  for (let i = 0; i < line.length; i += cols) wrapped.push(line.slice(i, i + cols))
  const screen = ['Opening', ...wrapped, 'Paste code here if prompted > '].join('\n')
  assert.deepEqual(findSignInPage(screen, cols), { url: A, atLineEnd: true })
  // narrower lines aren't wrapped: the next line isn't joined
  assert.equal(pageAddress(`visit: ${A}\nmore`, 500), A)
  // a next line with spaces stops the join
  const w2 = [wrapped[0], wrapped[1], 'Paste code here if prompted > '].join('\n')
  assert.equal(pageAddress(w2, cols), (wrapped[0] + wrapped[1]).slice('visit: '.length))
  // trailing padding on a full-width line still counts as at the end
  assert.deepEqual(findSignInPage(`https://claude.ai/abc   \ndef\n`, 18), { url: 'https://claude.ai/abcdef', atLineEnd: true })
})

test('pageState', () => {
  assert.equal(pageState(A), 'abcdef123456')
  assert.equal(pageState('https://claude.ai/x?state=a%2Fb&y=1'), 'a/b')
  assert.equal(pageState('https://claude.ai/x?y=1&state=a%E0%A4%A#frag'), 'a%E0%A4%A')
  assert.equal(pageState('https://claude.ai/x?y=1&state=q#frag'), 'q')
  assert.equal(pageState('https://claude.ai/x?y=1&xstate=q'), null)
  assert.equal(pageState('https://claude.ai/x'), null)
  assert.equal(pageState(null), null)
})

test('betterAddress', () => {
  const cut = A.slice(0, -4)
  assert.equal(betterAddress(A, null), A)
  assert.equal(betterAddress(A, A), A)
  assert.equal(betterAddress(null, A), A)
  assert.equal(betterAddress(null, null), null)
  assert.equal(betterAddress('https://claude.ai/x?y=1', 'https://claude.ai/other'), 'https://claude.ai/other') // cur without state
  assert.equal(betterAddress(cut, A), A) // a longer read carries it further
  assert.equal(betterAddress(A, cut), A) // a read cut short never replaces it
  assert.equal(betterAddress(A, A2), A2) // a new sign-in at the line end
  assert.equal(betterAddress(A, A2, false), A) // not at the line end: could be cut short
  assert.equal(betterAddress(A, A.replace('client_id=x', 'client_id=y')), A) // same state, not new
  assert.equal(betterAddress(A, 'https://claude.ai/x?state=abc'), A) // read state is the start of cur's
  assert.equal(betterAddress(A, 'https://claude.ai/x'), A) // read without state isn't new
})

test('answerBelowPrompt', () => {
  const p = 'Paste code here if prompted > '
  assert.equal(answerBelowPrompt('no prompt here\nLogin successful.'), null)
  assert.equal(answerBelowPrompt(`${p}`), null)
  assert.equal(answerBelowPrompt(`${p}abc#def\n`), null)
  assert.equal(answerBelowPrompt(`${p}abc#def\n\n  Login successful.  \n\n`), 'Login successful.')
  assert.equal(
    answerBelowPrompt(`${p}x\nInvalid code. Please make sure the full code was copied.\n${p}abc#def\nLogin failed: Authentication failed\nbye now\n`),
    'Login failed: Authentication failed\nbye now',
  )
  assert.equal(answerBelowPrompt(`${p}abc#def\nThat code is NOT FROM THIS SIGN-IN.\nINVALID CODE\nok then\n`), 'ok then')
  // live: lines without whitespace (a wrapped code) dropped
  assert.equal(answerBelowPrompt(`${p}abcdefgh\nijkl#mnop\nLogin successful.\n`, true), 'Login successful.')
  assert.equal(answerBelowPrompt(`${p}abcdefgh\nijkl#mnop\n`, true), null)
  assert.equal(answerBelowPrompt(`${p}abcdefgh\nijkl#mnop\n`, false), 'ijkl#mnop')
  // the last prompt counts
  assert.equal(answerBelowPrompt(`${p}a\nfirst answer here\n${p}b\n`), null)
})

// Change 2: the real program's screens, its terminal's echo off at the prompt (500 columns).
const REAL_URL = 'https://claude.com/cai/oauth/authorize?code=true&client_id=9d1c250a-e61b-44d9-88ed-5944d1962f5e' +
  '&response_type=code&redirect_uri=https%3A%2F%2Fplatform.claude.com%2Foauth%2Fcode%2Fcallback' +
  '&scope=org%3Acreate_api_key+user%3Aprofile+user%3Ainference+user%3Asessions%3Aclaude_code+user%3Amcp_servers' +
  '&code_challenge=Xq3vN8bJ2kLmP0rT5wYzA1cD4fG7hJ9kL2nQ5sV8xZ0&code_challenge_method=S256' +
  '&state=Rk9vYmFyQmF6UXV4X3N0YXRlX3ZhbHVlXzEyMzQ1Njc4OTBhYmNkZWZnaGlqa2xtbm9wcXJzdHV2d3h5ejAxMjM0NTY3ODk'

function realScreen(after: string): string {
  return ['Opening browser to sign in…', `If the browser didn't open, visit: ${REAL_URL}`, `Paste code here if prompted > ${after}`].join('\n')
}

test('answerBelowPrompt on the real program\'s screens (echo off: the answer on the prompt\'s own line)', () => {
  assert.ok(REAL_URL.length >= 450, 'an address as long as a real one')
  assert.equal(pageAddress(realScreen(''), 500), REAL_URL)
  for (const live of [false, true]) {
    // after starting
    assert.equal(answerBelowPrompt(realScreen(''), live), null)
    assert.equal(answerBelowPrompt(realScreen('') + '\n', live), null)
    // after a line with no `#`
    assert.equal(answerBelowPrompt(realScreen('Invalid code. Please make sure the full code was copied.'), live), null)
    assert.equal(answerBelowPrompt(realScreen('Invalid code. Please make sure the full code was copied.\n'), live), null)
    // after a refused code
    const failed = 'Login failed: That code wasn\'t accepted. It may be incomplete, expired, already used, or from an earlier sign-in attempt. Sign in again to get a new code.'
    assert.equal(answerBelowPrompt(realScreen(failed), live), failed)
    assert.equal(answerBelowPrompt(realScreen(failed + '\n'), live), failed)
    // after the right code
    assert.equal(answerBelowPrompt(realScreen('Login successful.'), live), 'Login successful.')
    assert.equal(answerBelowPrompt(realScreen('Login successful.\n'), live), 'Login successful.')
    // a line not accepted, then the answer to the next code on the line below it
    assert.equal(answerBelowPrompt(realScreen('Invalid code. Please make sure the full code was copied.\nLogin successful.\n'), live), 'Login successful.')
  }
  // the on-hold words, on the prompt's line
  assert.equal(answerBelowPrompt(realScreen("Your account is on hold and can't sign in to Claude Code.\n")), "Your account is on hold and can't sign in to Claude Code.")
  // a Console address wraps onto the next line at 500 columns; the answer is still read
  const consoleUrl = REAL_URL.replace('https://claude.com/cai/', 'https://platform.claude.com/')
  const visit = `If the browser didn't open, visit: ${consoleUrl}`
  assert.ok(visit.length > 500)
  const wrapped = ['Opening browser to sign in…', visit.slice(0, 500), visit.slice(500), 'Paste code here if prompted > Login successful.'].join('\n')
  assert.equal(pageAddress(wrapped, 500), consoleUrl)
  assert.equal(answerBelowPrompt(wrapped, true), 'Login successful.')
})

test('answerBelowPrompt: echoing terminal and the prompt line\'s edges', () => {
  const p = 'Paste code here if prompted > '
  const code = 'aBcD1234efGH#Rk9vYmFyQmF6UXV4X3N0YXRl'
  // an echoing terminal: the typed code on the prompt's line, the answer below: the answer, never the code
  for (const live of [false, true]) {
    assert.equal(answerBelowPrompt(`${p}${code}\nLogin successful.\n`, live), 'Login successful.')
    assert.equal(answerBelowPrompt(`${p}${code}\nLogin failed: Authentication failed: Invalid authorization code\n`, live), 'Login failed: Authentication failed: Invalid authorization code')
    // a typed code alone
    assert.equal(answerBelowPrompt(`${p}${code}`, live), null)
    assert.equal(answerBelowPrompt(`${p}${code}\n`, live), null)
    // nothing after `> ` and nothing below
    assert.equal(answerBelowPrompt(p, live), null)
    assert.equal(answerBelowPrompt(`${p}\n\n   \n`, live), null)
    // `Invalid code` on the prompt's line, any case
    assert.equal(answerBelowPrompt(`${p}INVALID CODE, try again`, live), null)
    assert.equal(answerBelowPrompt(`${p}That code is not from this sign-in.`, live), null)
  }
  // no `>` after the words on that line: the line gives nothing
  assert.equal(answerBelowPrompt('Paste code here if prompted Login successful.'), null)
  assert.equal(answerBelowPrompt('Paste code here if prompted\nLogin successful.'), 'Login successful.')
  // the first `>` after the words, not one before them
  assert.equal(answerBelowPrompt('a > b Paste code here if prompted > Login successful.'), 'Login successful.')
  // \r\n line ends
  assert.equal(answerBelowPrompt(`${p}Login successful.\r\n`), 'Login successful.')
  // the last prompt counts
  assert.equal(answerBelowPrompt(`${p}Login failed: first\n${p}Login successful.`), 'Login successful.')
  assert.equal(answerBelowPrompt(`${p}Login successful.\n${p}`), null)
  // a wrapped code, live: lines without whitespace dropped; not live, kept below the prompt
  assert.equal(answerBelowPrompt(`${p}aBcD1234efGH#Rk9v\nYmFyQmF6\n`, true), null)
  assert.equal(answerBelowPrompt(`${p}aBcD1234efGH#Rk9v\nYmFyQmF6\n`, false), 'YmFyQmF6')
})
