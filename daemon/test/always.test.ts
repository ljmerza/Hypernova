// What "Always" covers (always.ts; docs/PROTOCOL.md, "Approvals"; IDEAS PA2, PA3, PA6): the rule
// read and written as Claude Code does, the exact PermissionRequest decision for each scope the
// phone can choose (and for none, Claude Code's suggestion as it was), the answer's checks, the
// rules in effect for "this session", and "Allow these N", which only ever allows. Suggestions are
// written by hand in the shapes Claude Code 2.1.314 sends; no settings file is read or written.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, phoneCalls, scratchDir, usePorts } from './helpers/e2e.ts'

const scratch = scratchDir('hn-always-', false)
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
for (const d of [process.env.HOME, process.env.ZDOTDIR, process.env.CLAUDE_CONFIG_DIR]) mkdirSync(d, { recursive: true })

const { api: API } = await usePorts()

const hub = await import('../src/hub.ts')
const { onHookCall: handleHook } = await import('../src/hooks.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const always = await import('../src/always.ts')
const TOKEN = 'always-test-device-token-0123456789abcdef'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'Pixel' })

let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 50; i++) {
    try {
      if ((await call('GET', '/v1/health')).status === 200) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

const call = phoneCalls(API, TOKEN)

// Claude Code's own suggestion for `npm test --prefix daemon`: a prefix rule for the project's local
// file, written as 2.1.314 writes one (a space, then *).
const NPM = [{ type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'npm test *' }], behavior: 'allow', destination: 'localSettings' }]
const out = (decision: object) => ({ hookSpecificOutput: { hookEventName: 'PermissionRequest', decision } })

/** A PermissionRequest from session [sid]; resolves to what the hook hands Claude Code. */
function ask(sid: string, command: string, suggestions: unknown[] = NPM, tool = 'Bash', input: object = { command }) {
  const res = { on: () => {}, writableEnded: false }
  const answer = handleHook({ session_id: sid, cwd: join(scratch, 'projects', sid), hook_event_name: 'PermissionRequest', tool_name: tool, tool_input: input, permission_suggestions: suggestions }, {} as never, res as never)
  const a = hub.pendingPermits().filter((p) => p.chatRef === sid).at(-1)!
  return { answer, a }
}

// ── The rule, as Claude Code reads and writes it ─────────────────────────
test('a rule reads as Claude Code reads one: Tool or Tool(content), escapes undone, the rest refused', () => {
  const p = always.parseRule
  assert.deepEqual(p('Bash(npm test *)'), { toolName: 'Bash', ruleContent: 'npm test *' })
  // The older prefix form, as rules in files still have it.
  assert.deepEqual(p('Bash(npm test:*)'), { toolName: 'Bash', ruleContent: 'npm test:*' })
  assert.deepEqual(p('  WebFetch  '), { toolName: 'WebFetch' })
  assert.deepEqual(p('mcp__github__create_issue'), { toolName: 'mcp__github__create_issue' })
  assert.deepEqual(p('Read(//home/u/p/**)'), { toolName: 'Read', ruleContent: '//home/u/p/**' })
  // The whole tool, as Claude Code takes them.
  assert.deepEqual(p('Bash()'), { toolName: 'Bash' })
  assert.deepEqual(p('Bash(*)'), { toolName: 'Bash' })
  // Escaped parentheses and backslashes are the content's own.
  assert.deepEqual(p('Bash(echo \\(hi\\))'), { toolName: 'Bash', ruleContent: 'echo (hi)' })
  assert.deepEqual(p('Bash(printf a\\\\b)'), { toolName: 'Bash', ruleContent: 'printf a\\b' })
  for (const bad of ['', '   ', 'Bash(', 'Bash)', 'Bash(npm test', '(npm test)', 'Bash(npm) x', 'Ba sh', '1Bash', 'Bash(a\nb)', 'Bash(a\u0007b)', 7, null, 'B'.repeat(2001)]) {
    assert.equal(p(bad), null, `refused: ${JSON.stringify(bad)}`)
  }
  // Written back as Claude Code writes it: the same string.
  for (const s of ['Bash(npm test *)', 'Bash(npm test:*)', 'WebFetch', 'Bash(echo \\(hi\\))', 'Bash(printf a\\\\b)']) assert.equal(always.ruleString(p(s)!), s)
})

test('the suggestion’s rules and scope: only its allow rules, once each, in its order', () => {
  const s = [
    { type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'git status:*' }, { toolName: 'Bash', ruleContent: 'echo (x)' }], behavior: 'allow', destination: 'localSettings' },
    { type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'git status:*' }], behavior: 'allow', destination: 'localSettings' },
    { type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'rm:*' }], behavior: 'deny', destination: 'localSettings' },
    { type: 'addDirectories', directories: ['/tmp/x'], destination: 'session' },
  ]
  assert.deepEqual(always.suggestedRules(s), ['Bash(git status:*)', 'Bash(echo \\(x\\))'])
  assert.equal(always.suggestedScope(s), 'project')
  assert.equal(always.suggestedScope([{ type: 'addRules', rules: [{ toolName: 'WebSearch' }], behavior: 'allow', destination: 'userSettings' }]), 'everywhere')
  assert.equal(always.suggestedScope([{ type: 'addRules', rules: [{ toolName: 'Read' }], behavior: 'allow', destination: 'session' }]), 'session')
  // A mode or a folder only: nothing to edit.
  assert.deepEqual(always.suggestedRules([{ type: 'setMode', mode: 'acceptEdits', destination: 'session' }]), [])
  assert.equal(always.suggestedScope([{ type: 'setMode', mode: 'acceptEdits', destination: 'session' }]), null)
  assert.deepEqual(always.suggestedRules(undefined), [])
})

// ── The decision Claude Code gets, per scope ─────────────────────────────
test('the approval carries Claude Code’s rule and scope for the phone’s Always sheet', async () => {
  const { answer, a } = ask('al-carry', 'npm test --prefix daemon')
  assert.equal(a.canRemember, true)
  assert.deepEqual(a.alwaysRules, ['Bash(npm test *)'])
  assert.equal(a.alwaysScope, 'project')
  hub.settlePermit(a.ref, { verdict: 'allow' }, 'phone')
  assert.deepEqual(await answer, out({ behavior: 'allow' }))
  // No suggestion: no Always, nothing to show.
  const none = ask('al-carry', 'ls', [])
  assert.equal(none.a.canRemember, false)
  assert.deepEqual(none.a.alwaysRules, [])
  assert.equal(none.a.alwaysScope, null)
  hub.settlePermit(none.a.ref, { verdict: 'allow' }, 'phone')
  await none.answer
})

test('Always with no scope: Claude Code’s suggestion exactly as it came (an older phone)', async () => {
  const { answer, a } = ask('al-plain', 'npm test --prefix daemon')
  assert.equal((await call('POST', `/api/permits/${a.ref}`, { verdict: 'remember' })).status, 200)
  assert.deepEqual(await answer, out({ behavior: 'allow', updatedPermissions: NPM }))
})

test('this session: the rule to the session only (nothing saved), and the rules in effect say so', async () => {
  const { answer, a } = ask('al-session', 'npm test --prefix daemon')
  assert.equal((await call('POST', `/api/permits/${a.ref}`, { verdict: 'remember', reach: 'session', policies: ['Bash(npm test *)'] })).status, 200)
  assert.deepEqual(
    await answer,
    out({ behavior: 'allow', updatedPermissions: [{ type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'npm test *' }], behavior: 'allow', destination: 'session' }] }),
  )
  const r = await call('GET', '/api/chats/al-session/rules-in-force')
  assert.equal(r.status, 200)
  assert.deepEqual(r.json.rulesInForce.settingFiles.find((x: any) => x.layer === 'chat').allow, ['Bash(npm test *)'])
})

test('this project: the project’s local file (localSettings), with the rule as edited', async () => {
  const { answer, a } = ask('al-project', 'npm test --prefix daemon')
  assert.equal((await call('POST', `/api/permits/${a.ref}`, { verdict: 'remember', reach: 'project', policies: ['Bash(npm test --prefix daemon *)'] })).status, 200)
  assert.deepEqual(
    await answer,
    out({ behavior: 'allow', updatedPermissions: [{ type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'npm test --prefix daemon *' }], behavior: 'allow', destination: 'localSettings' }] }),
  )
})

test('everywhere: the user’s settings (userSettings), widened to the whole tool', async () => {
  const { answer, a } = ask('al-everywhere', 'npm test --prefix daemon')
  assert.equal((await call('POST', `/api/permits/${a.ref}`, { verdict: 'remember', reach: 'everywhere', policies: ['Bash'] })).status, 200)
  assert.deepEqual(await answer, out({ behavior: 'allow', updatedPermissions: [{ type: 'addRules', rules: [{ toolName: 'Bash' }], behavior: 'allow', destination: 'userSettings' }] }))
})

test('a scope without rules keeps Claude Code’s; the rest of its suggestion stays, to the session for "this session"', async () => {
  const mixed = [...NPM, { type: 'addDirectories', directories: ['/srv/shared'], destination: 'localSettings' }, { type: 'setMode', mode: 'acceptEdits', destination: 'session' }]
  const one = ask('al-mixed', 'npm test --prefix daemon', mixed)
  assert.equal((await call('POST', `/api/permits/${one.a.ref}`, { verdict: 'remember', reach: 'everywhere' })).status, 200)
  assert.deepEqual(
    await one.answer,
    out({
      behavior: 'allow',
      updatedPermissions: [
        { type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'npm test *' }], behavior: 'allow', destination: 'userSettings' },
        { type: 'addDirectories', directories: ['/srv/shared'], destination: 'localSettings' },
        { type: 'setMode', mode: 'acceptEdits', destination: 'session' },
      ],
    }),
  )
  const two = ask('al-mixed', 'npm test --prefix daemon', mixed)
  assert.equal((await call('POST', `/api/permits/${two.a.ref}`, { verdict: 'remember', reach: 'session', policies: ['Bash(npm test *)'] })).status, 200)
  assert.deepEqual(
    await two.answer,
    out({
      behavior: 'allow',
      updatedPermissions: [
        { type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'npm test *' }], behavior: 'allow', destination: 'session' },
        { type: 'addDirectories', directories: ['/srv/shared'], destination: 'session' },
        { type: 'setMode', mode: 'acceptEdits', destination: 'session' },
      ],
    }),
  )
})

test('an Always that names a bad scope or rule is refused and the ask still waits', async () => {
  const { answer, a } = ask('al-bad', 'npm test --prefix daemon')
  for (const [body, code] of [
    [{ verdict: 'remember', reach: 'projectSettings', policies: ['Bash'] }, 'bad_scope'],
    [{ verdict: 'remember', policies: ['Bash'] }, 'bad_scope'],
    [{ verdict: 'remember', reach: 'project', policies: [] }, 'rule_unreadable'],
    [{ verdict: 'remember', reach: 'project', policies: ['Bash(npm test'] }, 'rule_unreadable'],
    [{ verdict: 'remember', reach: 'project', policies: ['Bash(a)', 'not a rule'] }, 'rule_unreadable'],
    [{ verdict: 'remember', reach: 'project', policies: 'Bash' }, 'rule_unreadable'],
    [{ verdict: 'remember', reach: 'project', policies: Array.from({ length: 21 }, (_, i) => `Bash(x${i})`) }, 'rule_unreadable'],
  ] as const) {
    const r = await call('POST', `/api/permits/${a.ref}`, body)
    assert.equal(r.status, 400, JSON.stringify(body))
    assert.equal(r.json.refusal.cause, code)
  }
  assert.ok(hub.pendingPermits().some((p) => p.ref === a.ref))
  hub.settlePermit(a.ref, { verdict: 'refuse' }, 'phone')
  await answer
})

// ── Allow these N ─────────────────────────────────────────────────────────
test('allow these N: each listed ask allowed as its own Allow; the others wait, nothing is denied', async () => {
  const sid = 'al-batch'
  const one = ask(sid, 'npm test')
  const two = ask(sid, 'git status')
  const three = ask(sid, 'rm -rf build')
  const other = ask('al-batch-other', 'ls')
  const q = ask(sid, '', [], 'AskUserQuestion', { questions: [{ question: 'Which?', header: 'Pick', multiSelect: false, options: [{ label: 'A' }, { label: 'B' }] }] })

  // Another session's ask, or a question, refuses the lot before any is answered.
  for (const ids of [[one.a.ref, other.a.ref], [one.a.ref, q.a.ref]]) {
    const r = await call('POST', `/api/chats/${sid}/grant-all`, { refs: ids })
    assert.equal(r.status, 400)
    assert.equal(r.json.refusal.cause, 'ref_list_wrong')
  }
  for (const body of [{}, { refs: [] }, { refs: ['x y'] }, { refs: [7] }]) assert.equal((await call('POST', `/api/chats/${sid}/grant-all`, body)).status, 400)
  assert.equal((await call('POST', '/api/chats/no-such-session/grant-all', { refs: [one.a.ref] })).status, 404)
  assert.ok([one, two, three, other, q].every((x) => hub.pendingPermits().some((p) => p.ref === x.a.ref)))

  // One of them was answered a moment ago elsewhere: it's gone, the rest are allowed.
  hub.settlePermit(two.a.ref, { verdict: 'allow' }, 'mac')
  const r = await call('POST', `/api/chats/${sid}/grant-all`, { refs: [one.a.ref, two.a.ref, three.a.ref, one.a.ref] })
  assert.equal(r.status, 200)
  assert.deepEqual(r.json, { granted: [one.a.ref, three.a.ref], vanished: [two.a.ref] })
  // Each a plain Allow: no rule is added for any of them.
  assert.deepEqual(await one.answer, out({ behavior: 'allow' }))
  assert.deepEqual(await three.answer, out({ behavior: 'allow' }))
  // Not listed: still waiting for its own answer.
  assert.ok(hub.pendingPermits().some((p) => p.ref === other.a.ref))
  assert.ok(hub.pendingPermits().some((p) => p.ref === q.a.ref))
  hub.settlePermit(other.a.ref, { verdict: 'refuse' }, 'phone')
  assert.equal((await other.answer as any).hookSpecificOutput.decision.behavior, 'deny')
  hub.settlePermit(q.a.ref, { verdict: 'refuse' }, 'phone')
  await q.answer
})
