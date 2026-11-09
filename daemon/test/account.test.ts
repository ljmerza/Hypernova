// Modified by Leonardo Merza, 2026. See NOTICE.
// What stops Claude from replying (docs/PROTOCOL.md, "Account"): Claude Code's API-error entries
// and limit notices (the owner's real lines from his transcripts, Claude Code 2.1.296 to 2.1.299)
// read from a transcript and through the hub. The classifier itself is tested in test/blockers/,
// the account they feed in test/account/ and account-link.test.ts.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

// The owner's lines name Moscow time ("resets 2am (Europe/Moscow)"); the notices use the Mac's own.
process.env.TZ = 'Europe/Moscow'
const scratch = mkdtempSync(join(tmpdir(), 'hn-acct-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
for (const d of [process.env.HOME, process.env.ZDOTDIR]) mkdirSync(d, { recursive: true })
// Claude Code here is a stand-in: it never signs anyone in or out. It starts signed in, on Max.
const fakeState = join(scratch, 'fake')
mkdirSync(fakeState)
writeFileSync(join(fakeState, 'signed-in'), '')
process.env.FAKE_CLAUDE_STATE = fakeState
const fake = join(scratch, 'claude-bin')
copyFileSync(join(dirname(fileURLToPath(import.meta.url)), 'fixtures', 'fake-claude.sh'), fake)
chmodSync(fake, 0o755)
process.env.CLAUDE_BIN = fake

const { classifyApiError } = await import('../src/blockers.ts')
const { parseTranscript } = await import('../src/normalize.ts')
const account = await import('../src/account.ts')
const hub = await import('../src/hub.ts')
const hubStore = await import('../src/store.ts')

after(async () => {
  account.cancelLogin()
  await new Promise((r) => setTimeout(r, 300))
  rmSync(scratch, { recursive: true, force: true })
})

const sent: any[] = []
hub.addClient({ send: (s) => sent.push(JSON.parse(s)) })
const until = async (f: () => boolean, ms = 15_000) => {
  const t0 = Date.now()
  while (!f()) {
    if (Date.now() - t0 > ms) throw new Error('timed out waiting')
    await new Promise((r) => setTimeout(r, 50))
  }
}

// ── The owner's lines ────────────────────────────────────────────────────
// Transcript entries as Claude Code wrote them on this Mac (only the error entries, quoted whole).
const info = (resetsAt: number) => ({ status: 'rejected', resetsAt, rateLimitType: 'five_hour', overageStatus: 'rejected', overageDisabledReason: 'org_level_disabled', isUsingOverage: false })
const limitEntry = (uuid: string, ts: string, resetsAt: number, text: string) => ({
  type: 'assistant', uuid, parentUuid: 'p', isSidechain: false, timestamp: ts, cwd: '/tmp/demo', sessionId: 'sess',
  error: 'rate_limit', apiError: 'usage_limit_reached', apiErrorStatus: 429, isApiErrorMessage: true,
  apiErrorParams: { rate_limit_info: info(resetsAt) },
  quotaLimits: { ...info(resetsAt), unifiedRateLimitFallbackAvailable: false, upgradePaths: ['upgrade_plan'], lowPriorityOffer: 'control', lowPriorityRetryAfterSeconds: 20, lowPriorityMaxWaitSeconds: 1200 },
  message: { id: `m-${uuid}`, model: '<synthetic>', role: 'assistant', type: 'message', stop_reason: 'stop_sequence', content: [{ type: 'text', text }] },
})
const REAL = [
  { at: '2026-10-13T21:44:52.946Z', resetsAt: 1791932400, text: "You've hit your session limit · resets 2am (Europe/Moscow)" },
  { at: '2026-10-14T12:32:16.758Z', resetsAt: 1791987600, text: "You've hit your session limit · resets 5:20pm (Europe/Moscow)" },
  { at: '2026-10-14T17:56:50.842Z', resetsAt: 1792005600, text: "You've hit your session limit · resets 10:20pm (Europe/Moscow)" },
  { at: '2026-10-14T22:17:56.540Z', resetsAt: 1792023600, text: "You've hit your session limit · resets 3:20am (Europe/Moscow)" },
  { at: '2026-10-13T10:56:50.701Z', resetsAt: 1791896400, text: "You've hit your session limit · resets 4pm (Europe/Moscow)" },
]
const AUTH_LINE = {
  type: 'assistant', uuid: 'auth-1', parentUuid: 'p', isSidechain: false, timestamp: '2026-10-13T08:45:03.682Z', cwd: '/tmp/demo', sessionId: 'sess',
  error: 'authentication_failed', apiErrorStatus: 403, isApiErrorMessage: true,
  message: { id: '639e6459-4f4c-49fe-ad72-5b0b9aaa59c1', model: '<synthetic>', role: 'assistant', stop_reason: 'stop_sequence', content: [{ type: 'text', text: 'Please run /login · API Error: 403 Request not allowed' }] },
}

// ── Reading a transcript ─────────────────────────────────────────────────
const reply = (uuid: string, ts: string, text: string) => ({ type: 'assistant', uuid, parentUuid: 'p', timestamp: ts, isSidechain: false, message: { id: `m-${uuid}`, model: 'claude-opus-4-8', role: 'assistant', content: [{ type: 'text', text }] } })
const prompt = (uuid: string, ts: string, text: string) => ({ type: 'user', uuid, parentUuid: null, timestamp: ts, isSidechain: false, message: { role: 'user', content: text } })
const notice = (uuid: string, ts: string, content: string) => ({ type: 'system', subtype: 'informational', level: 'notice', isMeta: false, uuid, timestamp: ts, content })
const read = (...lines: object[]) => parseTranscript(lines.map((l) => JSON.stringify(l)).join('\n'))

test("a limit in a transcript is a notice, never Claude's words, and its session's blocker until the reset", () => {
  const st = read(
    prompt('u1', '2026-10-14T12:30:00.000Z', 'carry on'),
    reply('r1', '2026-10-14T12:31:00.000Z', 'Done with the parser.'),
    prompt('u2', '2026-10-14T12:32:10.000Z', 'now the tests'),
    limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text),
    notice('n1', '2026-10-14T12:32:16.763Z', 'Usage limit reached · continuing automatically at 5:20pm · esc to cancel'),
  )
  assert.equal(st.lastText, 'Done with the parser.')
  assert.ok(!st.events.some((e) => e.kind === 'assistant' && e.text.includes('hit your')))
  const ev = st.events.find((e) => e.id === 'lim')
  assert.deepEqual(ev && { ...ev, ts: 0 }, { id: 'lim', kind: 'notice', ts: 0, text: REAL[1]!.text, tone: 'warn', blocker: 'limit' })
  const n = st.events.find((e) => e.id === 'n1')
  assert.deepEqual(n && { ...n, ts: 0 }, { id: 'n1', kind: 'notice', ts: 0, text: 'Usage limit reached · continuing automatically at 5:20pm', tone: 'info' })
  assert.deepEqual(st.blocker?.blocked, { kind: 'limit', text: REAL[1]!.text, resetsAt: 1791987600000, autoResumeAt: 1791987600000 })
  // The reply was to a request sent before the limit: the account hears it was fine then.
  assert.deepEqual(st.account.map((x) => [x.kind, x.at]), [['healthy', Date.parse('2026-10-14T12:30:00.000Z')], ['blocker', Date.parse(REAL[1]!.at)], ['notice', Date.parse('2026-10-14T12:32:16.763Z')]])
  // Cancelled, then the reset: the blocker goes.
  for (const l of [notice('n2', '2026-10-14T12:40:00.000Z', 'Automatic continue cancelled · /rate-limit-options to re-arm')]) {
    const st2 = read(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text), l)
    assert.equal(st2.blocker?.blocked.autoResumeAt, null)
  }
  const reset = read(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text), notice('n3', '2026-10-14T14:21:17.127Z', 'Usage limit reset · continuing automatically'))
  assert.equal(reset.blocker, null)
  // A real reply after it ends it too.
  const after = read(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text), prompt('u3', '2026-10-14T14:30:00.000Z', 'go'), reply('r2', '2026-10-14T14:30:10.000Z', 'Back at it.'))
  assert.equal(after.blocker, null)
  assert.equal(after.lastText, 'Back at it.')
})

test("the owner's sign-in error, then /login: blocked, then not", () => {
  const login = { type: 'system', subtype: 'local_command', level: 'info', isMeta: false, uuid: 'l1', parentUuid: 'c1', timestamp: '2026-10-13T08:45:59.489Z', content: '<local-command-stdout>Login successful</local-command-stdout>' }
  const st = read(AUTH_LINE)
  assert.deepEqual(st.blocker?.blocked, { kind: 'logged_out', text: 'Please run /login · API Error: 403 Request not allowed', resetsAt: null, autoResumeAt: null })
  assert.equal(st.events[0]?.kind, 'notice')
  const st2 = read(AUTH_LINE, login)
  assert.equal(st2.blocker, null)
  assert.deepEqual(st2.account.map((x) => x.kind), ['blocker', 'login'])
})

test("a subagent's limit left in the main transcript only tells the account", () => {
  const st = read({ ...limitEntry('sub', REAL[4]!.at, REAL[4]!.resetsAt, REAL[4]!.text), isSidechain: true })
  assert.deepEqual(st.events, [])
  assert.equal(st.blocker, null)
  assert.deepEqual(st.account.map((x) => x.kind), ['blocker'])
})

// ── Through the hub ──────────────────────────────────────────────────────
test("another provider's trouble is its own: its card says so until it replies", () => {
  const { saveProvider, listProviders } = hubStore
  const p = saveProvider({ name: 'OpenRouter', kind: 'openrouter', apiKey: 'test-only-not-a-key' })
  const now = Date.now()
  hub.upsertSession('or-1', { cwd: scratch, origin: 'hypernova', providerId: p.id, state: 'working' })
  hub.blockSession('or-1', classifyApiError({ error: 'unknown', status: 402, text: 'API Error: 402 Insufficient credits', builtIn: false, at: now }), now)
  assert.equal(account.getAccount().state, 'ok')
  assert.deepEqual(listProviders().find((x: any) => x.id === p.id)?.status?.state, 'no_credit')
  assert.ok(sent.some((m) => m.t === 'providers' && m.providers.some((x: any) => x.status?.state === 'no_credit')))
  assert.equal(hub.getSession('or-1')!.blocked?.kind, 'provider')
  hub.sessionHealthy('or-1', now + 1000, 'anthropic/claude-sonnet-4')
  assert.equal(listProviders().find((x: any) => x.id === p.id)?.status, null)
  assert.equal(hub.getSession('or-1')!.blocked, null)
})
test('a session blocked by a limit whose reset has passed is blocked no more', async () => {
  await new Promise((r) => setTimeout(r, 5))
  hub.upsertSession('bl-1', { cwd: scratch, origin: 'terminal', state: 'idle' })
  hub.setBlocked('bl-1', { kind: 'limit', text: 'x', resetsAt: Date.now() - 1000, autoResumeAt: null }, Date.now() - 60_000)
  assert.equal(hub.getSession('bl-1')!.blocked, null)
  const resetsAt = Date.now() + 60_000
  hub.setBlocked('bl-1', { kind: 'limit', text: 'x', resetsAt, autoResumeAt: null }, Date.now())
  assert.equal(hub.getSession('bl-1')!.blocked?.resetsAt, resetsAt)
})

test('StopFailure: the session stops idle with why, and Claude Code\'s error never becomes its last words', async () => {
  const { handleHook } = await import('../src/hooks.ts')
  hub.upsertSession('sf-1', { cwd: scratch, origin: 'terminal', state: 'working', lastText: 'Done with the parser.' })
  await handleHook({ session_id: 'sf-1', hook_event_name: 'StopFailure', cwd: scratch, error: 'rate_limit', error_details: '429', last_assistant_message: "You've hit your session limit · resets 2am (Europe/Moscow)" }, {} as never, {} as never)
  const s = hub.getSession('sf-1')!
  assert.deepEqual([s.state, s.blocked?.kind, s.lastText], ['idle', 'limit', 'Done with the parser.'])
  assert.ok((s.blocked?.resetsAt ?? 0) > Date.now())
  // A subagent's own StopFailure isn't the session's.
  hub.upsertSession('sf-2', { cwd: scratch, origin: 'terminal', state: 'working' })
  await handleHook({ session_id: 'sf-2', hook_event_name: 'StopFailure', cwd: scratch, agent_id: 'a0123456789abcdef', error: 'rate_limit', last_assistant_message: "You've hit your session limit · resets 2am" }, {} as never, {} as never)
  assert.equal(hub.getSession('sf-2')!.blocked, null)
  account.tickAccount(Date.now() + 2 * 86400_000)
})

test('StopFailure is installed with the hooks and added to an older install, but never required', async () => {
  const { addOptionalHooks, installIntegration, integrationStatus, uninstallIntegration } = await import('../src/hooks.ts')
  const file = join(process.env.CLAUDE_CONFIG_DIR!, 'settings.json')
  assert.equal(addOptionalHooks(), false) // nothing installed: nothing added
  installIntegration()
  assert.ok(JSON.parse(readFileSync(file, 'utf8')).hooks.StopFailure)
  // An install from before StopFailure: still installed, and the hook is added at start.
  const s = JSON.parse(readFileSync(file, 'utf8'))
  delete s.hooks.StopFailure
  writeFileSync(file, JSON.stringify(s))
  assert.equal(integrationStatus().hooks.installed, true)
  assert.equal(addOptionalHooks(), true)
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).hooks.StopFailure[0].hooks[0].type, 'http')
  assert.equal(addOptionalHooks(), false)
  uninstallIntegration()
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).hooks?.StopFailure, undefined)
})

test('a session seen for the first time is announced at once, then only when it changes', () => {
  const n = sent.length
  hub.upsertSession('first-seen', { cwd: scratch, origin: 'terminal' })
  assert.deepEqual(sent.slice(n).filter((m) => m.t === 'session').map((m) => [m.session.id, m.session.state]), [['first-seen', 'idle']])
  const n2 = sent.length
  hub.upsertSession('first-seen', { cwd: scratch, origin: 'terminal' })
  assert.equal(sent.slice(n2).filter((m) => m.t === 'session').length, 0)
})

test("a fork's copy of its parent's history shows the limit but neither tells the account nor stops the fork", () => {
  // As Claude Code writes a fork: the parent's entries, same uuid and time, with forkedFrom.
  const copy = (o: any) => ({ ...o, sessionId: 'fork', forkedFrom: { sessionId: 'sess', messageUuid: o.uuid } })
  const st = read(copy(prompt('u1', '2026-10-14T12:30:00.000Z', 'carry on')), copy(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text)))
  assert.deepEqual(st.events.map((e) => [e.kind, e.kind === 'notice' ? e.blocker : null]), [['user', null], ['notice', 'limit']])
  assert.equal(st.blocker, null)
  assert.deepEqual(st.account, [])
  // Its own lines after the copy count as ever.
  const own = read(copy(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text)), prompt('u2', '2026-10-14T12:40:00.000Z', 'go on'), limitEntry('lim2', '2026-10-14T12:40:05.000Z', REAL[1]!.resetsAt, REAL[1]!.text))
  assert.equal(own.blocker?.id, 'lim2')
  assert.deepEqual(own.account.map((n) => n.kind), ['blocker'])
})

test('moved to another provider and read again (a daemon restart): its limit from before is neither the new provider\'s nor its blocker', async () => {
  const p = hubStore.saveProvider({ name: 'Elsewhere', kind: 'openrouter', apiKey: 'test-only-not-a-key' })
  const now = Date.now()
  const id = 'aaaaaaaa-0000-4000-8000-000000000101'
  const cwd = join(scratch, 'moved')
  const file = hub.transcriptPathFor(cwd, id)
  mkdirSync(dirname(file), { recursive: true })
  const at = (ms: number) => new Date(ms).toISOString()
  const resetsAt = Math.ceil((now + 3600_000) / 1000)
  writeFileSync(file, [prompt('m1', at(now - 120_000), 'carry on'), limitEntry('mlim', at(now - 60_000), resetsAt, "You've hit your session limit · resets 2am"), prompt('m2', at(now - 1000), 'go on')].map((l) => JSON.stringify(l)).join('\n') + '\n')
  // Moved half a minute ago, from the built-in provider, as "Continue on Elsewhere" records it.
  hubStore.saveManaged({ id, cwd, providerId: p.id, model: null, permissionMode: 'default', createdAt: now - 300_000, engine: 'term', providerAt: now - 30_000, providerFrom: 'anthropic' })
  const r = hub.upsertSession(id, { cwd, origin: 'hypernova', providerId: p.id, state: 'idle' })
  const st = hub.ensureParsed(r)
  assert.equal(account.providerStatus(p.id), null)
  assert.equal(hub.getSession(id)!.blocked, null)
  // The notice is still there, read as the built-in provider's limit it was.
  assert.equal(st.events.find((e) => e.id === 'mlim')?.kind === 'notice' && (st.events.find((e) => e.id === 'mlim') as any).blocker, 'limit')
  hubStore.deleteProvider(p.id)
})

test("a provider deleted under its sessions: their 401 and 402 are nobody's (least of all the account's), and each says it was removed", async () => {
  const runner = await import('../src/runner.ts')
  const p = hubStore.saveProvider({ name: 'Gone soon', kind: 'openrouter', apiKey: 'test-only-not-a-key' })
  const before = account.getAccount().state
  const now = Date.now()
  // A terminal still running on the old key, an SDK session between turns, one that ended.
  hub.upsertSession('rm-term', { cwd: scratch, origin: 'terminal', providerId: p.id, state: 'working' })
  hubStore.saveManaged({ id: 'rm-sdk', cwd: scratch, providerId: p.id, model: null, permissionMode: 'default', createdAt: now, engine: 'sdk' })
  hub.upsertSession('rm-sdk', { cwd: scratch, origin: 'hypernova', providerId: p.id, state: 'idle' })
  hub.upsertSession('rm-ended', { cwd: scratch, origin: 'hypernova', providerId: p.id, state: 'ended' })
  hubStore.deleteProvider(p.id)
  account.noteProviderRemoved(p.id, now)
  assert.equal(hub.getSession('rm-term')!.blocked, null)
  assert.deepEqual([hub.getSession('rm-sdk')!.blocked?.kind, hub.getSession('rm-sdk')!.blocked?.text], ['provider', hubStore.REMOVED_TEXT])
  assert.equal(hub.getSession('rm-ended')!.blocked?.kind, 'provider')
  // The terminal's next requests are refused: out of credit, then the key. Neither is the account's.
  const builtIn = hubStore.isSubscription(p.id)
  assert.equal(builtIn, false)
  hub.blockSession('rm-term', classifyApiError({ error: 'billing_error', status: 402, text: 'API Error: 402 Insufficient credits.', builtIn, at: now }), now)
  hub.blockSession('rm-term', classifyApiError({ error: 'authentication_failed', status: 401, text: 'API Error: 401 invalid x-api-key', builtIn, at: now }), now)
  assert.equal(account.getAccount().state, before)
  assert.equal(account.providerStatus(p.id), null)
  assert.equal(hub.getSession('rm-term')!.blocked?.kind, 'provider')
  // Still removed a while later (nothing clears it but a move).
  hub.reviewBlocked()
  assert.equal(hub.getSession('rm-sdk')!.blocked?.kind, 'provider')
  // A new session on it is refused, and the SDK session's next prompt goes nowhere.
  assert.throws(() => runner.createSession({ cwd: scratch, providerId: p.id, prompt: 'hello' }), (e: any) => e.status === 404 && e.code === 'no_provider')
  hub.upsertSession('rm-sdk', { blocked: null })
  runner.sendPrompt('rm-sdk', 'carry on')
  await until(() => hub.getSession('rm-sdk')!.blocked?.kind === 'provider')
  const evs = hub.eventsFor('rm-sdk')
  assert.deepEqual(evs.slice(-2).map((e: any) => [e.kind, e.kind === 'notice' ? e.text : e.text]), [['user', 'carry on'], ['notice', `Not sent. ${hubStore.REMOVED_TEXT}`]])
  assert.equal(hub.getSession('rm-sdk')!.state, 'idle')
  assert.equal(account.getAccount().state, before)
})
