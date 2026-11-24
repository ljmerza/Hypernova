// Shared by the sign-in tests: shortened timing, a signed-out start, waiting for an address, and the secrets check.
import assert from 'node:assert/strict'
import type { Timing } from '../../src/account/contract.ts'
import { openAccount } from '../../src/account/core.ts'
import { makeHost, waitFor, type HostOptions, type TestHost } from './host.ts'

export const H = 3600000
export const FAST: Partial<Timing> = { lookMs: 15, codeWaitMs: 2000, codeRetryMs: 15, keyGapMs: 10, checkGapMs: 10000, lateOpenMs: 100 }

export const MSG1 = 'That code didn’t work. Copy it again from the sign-in page.'
export const MSG2 = 'That code didn’t work, so the sign-in started over. Open the sign-in page again and copy the new code.'
export const ON_HOLD = "Your account is on hold and can't sign in to Claude Code. View details or appeal: https://claude.ai/settings/account"

export type A = ReturnType<typeof openAccount>

export function signedOut(o: HostOptions = {}, timing: Partial<Timing> = {}) {
  const t = makeHost({ file: { account: { state: 'logged_out', reason: 'not_logged_in', since: Date.now() - H } }, ...o })
  const a = openAccount(t.host, { ...FAST, ...timing })
  return { t, a }
}

export async function waitForCode(a: A, t: TestHost, n: number) {
  await waitFor(() => t.fake.logins() >= n, 5000, `sign-in ${n}`)
  const want = t.fake.login(n)
  await waitFor(() => a.view().signinFlow?.link === want.url && a.view().signinFlow?.condition === 'code_awaited', 5000, `address ${n}`)
  return want
}

export async function rejects(p: Promise<unknown> | (() => unknown), status: number, code: string, message: string) {
  await assert.rejects(async () => (typeof p === 'function' ? p() : p), (e: any) => {
    assert.equal(e.message, message)
    assert.equal(e.status, status)
    assert.equal(e.code, code)
    return true
  })
}

/** No code, address, state or word of the program's reached the log. */
export function assertNoSecrets(t: TestHost, codes: string[] = []) {
  const log = t.logText()
  for (let n = 1; n <= t.fake.logins(); n++) {
    const l = t.fake.login(n)
    assert.ok(!log.includes(l.state), 'state in log')
    assert.ok(!log.includes(l.state.slice(0, 12)), 'part of a state in log')
    assert.ok(!log.includes(l.url.slice(0, 30)), 'address in log')
  }
  for (const c of codes) assert.ok(!log.includes(c), 'code in log')
  assert.ok(!/https?:\/\//.test(log), 'no address of any kind in log')
  // The program's own words, as it prints them. (The log's own `answer login failed` is lowercase.)
  assert.ok(!/Login successful|Login failed|Couldn['’]t log in|Signing in…|Paste code|Invalid code|Authentication failed/.test(log), 'no screen line in log')
  assert.ok(!/full code|web address|verification code|wasn't accepted/i.test(log), 'no 2.1.326 sentence in log')
  assert.ok(!/on hold|appeal|settings\/account/i.test(log), 'no on-hold words in log')
}
