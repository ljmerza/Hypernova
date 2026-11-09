import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup } from './setup.ts'
import { block, FakeTerminal, MENU_OFFER_ARM, SCREEN_REARMED, SCREEN_ARMED, SCREEN_CANCELLED, T0, SEC, HOUR, OTHER } from './fakes.ts'

const SECRET = 'SECRET-WORDS'

test('nothing logged contains a session’s words', async () => {
  const x = setup()
  x.host.words = {
    afterSubscription: SECRET + ' sub', afterProvider: SECRET + ' prov', afterLogin: SECRET + ' login',
    manual: SECRET + ' manual', manualAfterLogin: SECRET + ' manual login',
  }
  const raw = block('limit', { resetsAt: T0 + HOUR, text: SECRET + ' block' })
  // a daemon-carried session, through to fired
  x.addSession('sdk-session-1', { blocked: raw })
  x.w.sdk.add('sdk-session-1')
  x.t.onBlockChange('sdk-session-1', raw, T0)
  // a provider session
  x.addSession('prov-session-1', { providerId: OTHER, term: { id: 'tp' }, blocked: block('provider', { text: SECRET }) })
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + HOUR })
  x.t.onBlockChange('prov-session-1', block('provider', { text: SECRET, resetsAt: T0 + HOUR }), T0)
  // a Claude Code session switched on and off in its terminal
  x.addSession('term-session-1', { term: { id: 't1' }, blocked: raw })
  x.t.onBlockChange('term-session-1', raw, T0)
  x.t.onNotice('term-session-1', { kind: 'cancelled', text: SECRET }, T0 + SEC)
  await x.t.setAutoContinue('term-session-1', true, new FakeTerminal([MENU_OFFER_ARM, SCREEN_REARMED]))
  await x.t.setAutoContinue('term-session-1', false, new FakeTerminal([SCREEN_ARMED, SCREEN_CANCELLED]))
  // a login session
  x.w.account = { state: 'logged_out', since: T0, limit: null }
  x.addSession('login-session-1')
  x.t.onBlockChange('login-session-1', block('logged_out', { text: SECRET }), T0)
  x.w.account = { state: 'ok', since: T0, limit: null }
  x.t.setLoginContinue(false)
  x.t.setLoginContinue(true)
  x.w.trouble.set(OTHER, null)
  x.w.now = T0 + HOUR + 2 * 60 * SEC
  await x.t.check()
  x.w.now += 10 * SEC
  await x.t.check()
  x.t.onNotice('nothing-1', { kind: 'ready', why: 'slept', text: SECRET }, x.w.now)
  x.t.onBlockChange('sdk-session-1', null, T0)

  assert.ok(x.w.delivered.length >= 3, 'the flow carried on')
  assert.ok(x.w.logs.length > 5)
  for (const parts of x.w.logs) {
    const line = parts.join(' ')
    assert.ok(!line.includes(SECRET), line)
    assert.ok(!line.includes('sdk-session-1'), 'only the first 8 characters of a session id: ' + line)
  }
})
