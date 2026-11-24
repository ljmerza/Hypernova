// blockers.ts gives the reading in blockers/ the names the daemon has always used. This checks that
// connection on real data: the owner's own 5-hour limit lines, and Claude Code's transcript entries
// recorded against the fake provider (test/fixtures/provider-errors). The reading itself is tested
// in test/blockers/.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

process.env.TZ = 'Europe/Moscow'
const blockers = await import('../src/blockers.ts')

// [when it happened, the reset rate_limit_info gave (s), the line], as his transcripts have them.
const OWNER: Array<[string, number, string]> = [
  ['2026-10-13T21:44:52.946Z', 1791932400, "You've hit your session limit · resets 2am (Europe/Moscow)"],
  ['2026-10-14T12:32:16.758Z', 1791987600, "You've hit your session limit · resets 5:20pm (Europe/Moscow)"],
  ['2026-10-13T10:56:50.701Z', 1791896400, "You've hit your session limit · resets 4pm (Europe/Moscow)"],
]

test('the owner’s limit lines read the same with rate_limit_info and with the text alone, as a StopFailure hook has it', () => {
  for (const [when, resets, text] of OWNER) {
    const at = Date.parse(when)
    const full = blockers.classifyApiError({ error: 'rate_limit', apiError: 'usage_limit_reached', status: 429, text, rateLimitInfo: { status: 'rejected', resetsAt: resets, rateLimitType: 'five_hour' }, builtIn: true, at })
    const bare = blockers.classifyApiError({ error: 'rate_limit', text, builtIn: true, at })
    for (const b of [full, bare]) {
      assert.equal(b.kind, 'cap_hit', text)
      assert.equal(b.resetsAt, resets * 1000, text)
      assert.equal(b.account?.limit?.bucket, 'short_window')
      assert.equal(b.account?.limit?.caption, 'session limit')
    }
  }
})

test('Claude Code’s recorded entries for another provider read as the faults they were', () => {
  const dir = join(dirname(fileURLToPath(import.meta.url)), 'fixtures', 'provider-errors')
  const at = Date.parse('2026-10-16T09:00:00Z')
  const entry = (name: string) => {
    const o = JSON.parse(readFileSync(join(dir, `${name}.jsonl`), 'utf8'))
    const text = o.message.content.map((c: { text: string }) => c.text).join('\n')
    return blockers.classifyApiError({ error: o.error, apiError: o.apiError, status: o.apiErrorStatus, transient: o.apiErrorIsTransient, text, builtIn: false, at })
  }
  assert.deepEqual([entry('credits').provider, entry('credits').budget], ['credit_out', undefined])
  // Claude Code calls a key's cap "authentication_failed"; it's still a cap, not a bad key.
  assert.deepEqual([entry('budget').provider, entry('budget').budget], ['credit_out', true])
  assert.deepEqual([entry('in_flight').provider, entry('in_flight').resetsAt], ['limited', at + 60_000])
  assert.deepEqual([entry('rate').provider, entry('rate').resetsAt], ['limited', at + 60_000])
})

test('the old names: the continue prompts under their old keys, and each read back as what it is', () => {
  const t = blockers.CONTINUE_TEXT
  assert.deepEqual(Object.keys(t), ['claude', 'provider', 'manual', 'login', 'loginManual'])
  assert.match(t.claude, /^Your claude\.ai usage limit has reset\./)
  assert.match(t.provider, /^The rate limit has passed\./)
  assert.deepEqual([t.claude, t.provider, t.manual, t.login, t.loginManual].map(blockers.autoContinueOf), ['limit', 'limit', 'manual', 'login', 'login_manual'])
  assert.equal(blockers.cleanText('Overloaded · request_id: req_011CVabcdefghij'), 'Overloaded')
  assert.equal(blockers.trialEnded('Your Claude Code trial has ended.'), true)
  assert.equal(blockers.limitNoticeText('Usage limit has reset · press enter to continue'), 'Usage limit has reset')
  assert.equal(blockers.classifyNotice('Automatic continue cancelled · /rate-limit-options to re-arm', 0)?.kind, 'cancelled')
  assert.equal(typeof blockers.parseWhen('2am', 0), 'number')
  assert.equal(blockers.providerReset('retry-after: 90', null, 1000), 91_000)
})
