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
