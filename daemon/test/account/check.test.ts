import './sandbox.ts'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { openAccount } from '../../src/account/core.ts'
import { makeHost, waitFor } from './host.ts'

test('the status command: run through the host, parsed, email and organization never kept', async () => {
  const t = makeHost()
  t.fake.signIn()
  const now = Date.now()
  const a = openAccount(t.host, { checkGapMs: 0 })
  const v = await a.check()
  assert.equal(v.condition, 'fine')
  assert.equal(v.tier, 'max')
  assert.ok(v.verifiedTime! >= now)
  assert.deepEqual(t.callsOf('traceProcess'), [[t.fake.path, ['auth', 'status', '--json']]])
  assert.deepEqual(t.callsOf('traceDone'), [[null]])
  const everything = JSON.stringify([t.broadcasts, t.logs, t.writes, a.view(), readFileSync(t.stateFile, 'utf8')])
  for (const secret of ['secret.person@example.com', 'Secret Org Name', 'org-0000-secret', 'email', 'orgName']) {
    assert.ok(!everything.includes(secret), secret)
  }
  // signed out: exit 1 still parsed
  const t2 = makeHost()
  const b = openAccount(t2.host)
  const v2 = await b.check()
  assert.equal(v2.condition, 'signed_out')
  assert.equal(v2.cause, 'signed_out')
  assert.deepEqual(t2.callsOf('traceDone'), [['error']])
})

test('no claude installed: the result is null; an unreadable result logs only that it failed', async () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const v = await a.check()
  assert.equal(v.condition, 'fine')
  assert.ok(v.verifiedTime != null)
  assert.equal(t.count('traceProcess'), 0)

  const t2 = makeHost({ fakeEnv: { FAKE_CLAUDE_STATE: '/nonexistent-state-folder' } })
  const b = openAccount(t2.host)
  const v2 = await b.check()
  assert.equal(v2.condition, 'fine')
  assert.ok(v2.verifiedTime != null)
  const failed = t2.logs.filter((l) => String(l[0]).includes('status check failed'))
  assert.equal(failed.length, 1)
  assert.deepEqual(failed[0].slice(1), ['2'], 'only the exit code')
  assert.ok(!t2.logText().includes('fake claude'), 'its output is never logged')
})

test('check: one at a time, at most once in checkGapMs, coalescing, after-sign-in overtaking', async () => {
  const t = makeHost({ fakeEnv: { FAKE_CLAUDE_STATUS_DELAY_MS: '150' } })
  const a = openAccount(t.host, { checkGapMs: 10000 })
  const p1 = a.check()
  const p2 = a.check()
  const p3 = a.check()
  const [v1, v2, v3] = await Promise.all([p1, p2, p3])
  assert.equal(t.fake.statusCalls(), 1, 'coalesced into one run')
  assert.equal(v1.condition, 'signed_out')
  assert.deepEqual(v1, v2)
  assert.deepEqual(v2, v3)

  // within the gap: at once, with the current view, no run
  const v4 = await a.check()
  assert.equal(t.fake.statusCalls(), 1)
  assert.equal(v4.condition, 'signed_out')

  // an after-sign-in check overtakes the gap
  t.fake.signIn()
  const v5 = await a.check(true)
  assert.equal(t.fake.statusCalls(), 2)
  assert.equal(v5.condition, 'fine')
  assert.equal(v5.tier, 'max')
})

test('a sign-in finishing while a check runs gets a further run of its own', async () => {
  const t = makeHost({ fakeEnv: { FAKE_CLAUDE_STATUS_DELAY_MS: '200' } })
  const a = openAccount(t.host, { checkGapMs: 10000 })
  const first = a.check()
  await new Promise((r) => setTimeout(r, 60))
  // the first run has already read "signed out"; now the token appears
  t.fake.signIn()
  const plain = a.check()
  const after = a.check(true)
  const order: string[] = []
  first.then(() => order.push('first'))
  after.then(() => order.push('after'))
  const vAfter = await after
  const vFirst = await first
  const vPlain = await plain
  assert.equal(t.fake.statusCalls(), 2)
  assert.equal(vAfter.condition, 'fine', 'the further run saw the sign-in')
  assert.equal(vFirst.condition, 'fine', 'waiters resolve when the whole run finishes')
  assert.equal(vPlain.condition, 'fine')
  assert.deepEqual(order, ['first', 'after'])
})

test('requests from the account: a blocker that asks, a login seen in a terminal', async () => {
  const t = makeHost()
  const a = openAccount(t.host, { checkGapMs: 0 })
  const now = Date.now()
  a.sawBlocker({ kind: null, text: 'x', account: null, provider: 'down', resetsAt: null, check: true }, { at: now, sessionId: null, providerId: 'other' })
  await new Promise((r) => setTimeout(r, 200))
  assert.equal(t.fake.statusCalls(), 0, "never on another provider's path")
  a.sawLoginSuccess(now - 11 * 60000)
  await new Promise((r) => setTimeout(r, 200))
  assert.equal(t.fake.statusCalls(), 0, 'a login seen too long ago asks nothing')
  t.fake.signIn()
  a.sawLoginSuccess(now)
  await waitFor(() => t.fake.statusCalls() === 1)
  await waitFor(() => a.view().tier === 'max')
})
