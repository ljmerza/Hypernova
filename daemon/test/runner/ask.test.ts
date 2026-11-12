import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { AskOptions, PermissionResult } from '../../src/runner/contract.ts'
import { addSession, deferred, setup, settle, ticks } from './support.ts'

/** A running turn on s1 whose canUseTool the test calls itself. */
async function asking(t: { after(fn: () => void): void }, m: Record<string, unknown> = {}) {
  const env = setup()
  const gate = deferred()
  t.after(() => { gate.resolve(); env.host.cleanup() })
  addSession(env.host, 's1', { cwd: '/proj', ...m })
  env.fq.scripts.push([{ wait: gate.promise }, { msg: { type: 'result', is_error: false } }])
  env.runner.sendPrompt('s1', 'go')
  await ticks()
  const can = env.fq.calls[0]!.options.canUseTool
  return { ...env, gate, can: (name: string, input: Record<string, unknown>, opts: AskOptions = {}) => can(name, input, opts) }
}

test('an attachment read is allowed without asking, with the rewritten input', async (t) => {
  const { host, can } = await asking(t)
  host.attachment = true
  const r = await can('Read', { file_path: 'a.png' })
  assert.deepEqual(r, { behavior: 'allow', updatedInput: { file_path: '/attachments/s1/a.png' } })
  assert.equal(host.asks.length, 0)
  host.attachmentReadInput = () => null
  assert.deepEqual(await can('Read', { file_path: 'b' }), { behavior: 'allow', updatedInput: { file_path: 'b' } })
})

test('the ask for a tool: every field', async (t) => {
  const { host, can } = await asking(t)
  const signal = new AbortController().signal
  host.answers.push({ decision: 'allow' })
  const input = { command: 'rm -rf build' }
  const r = await can('Bash', input, {
    signal, suggestions: [{ r: 'Bash(rm:*)' }], agentID: 'ag1', toolUseID: 'tu7', title: 'Claude wants to run rm', decisionReason: 'ignored',
  })
  assert.deepEqual(r, { behavior: 'allow', updatedInput: input })
  const [ask, toolUseId, sig, away] = host.of('requestApproval')[0]!
  assert.equal(toolUseId, 'tu7')
  assert.equal(sig, signal)
  assert.equal(away, 'never')
  assert.deepEqual(ask, {
    sessionId: 's1', kind: 'tool', toolName: 'Bash', summary: 'Bash: Bash(command)', input,
    reason: 'Claude wants to run rm', canAlways: true, alwaysRules: ['rule:Bash(rm:*)'], alwaysScope: 'project',
    why: { from: 'rules' }, questions: null, plan: null, agentId: 'ag1', agentLabel: 'Agent ag1',
  })
})

test('reason from decisionReason, else null; no suggestions: canAlways false; empty agent id is none', async (t) => {
  const { host, can } = await asking(t)
  host.answers.push({ decision: 'allow' }, { decision: 'allow' })
  await can('Edit', {}, { decisionReason: 'outside the project', suggestions: [], agentID: '' })
  await can('Edit', {}, {})
  const [a, b] = host.asks
  assert.equal(a!.reason, 'outside the project')
  assert.equal(a!.canAlways, false)
  assert.equal(a!.agentId, null)
  assert.equal(a!.agentLabel, null)
  assert.equal(b!.reason, null)
  assert.equal(b!.canAlways, false)
  assert.equal(host.of('requestApproval')[1]![1], null)
})

test('why it asked: SDK first, then suggestions, then rules with the live mode and own rules deduplicated', async (t) => {
  const { host, can } = await asking(t, { permissionMode: 'acceptEdits' })
  host.answers.push({ decision: 'deny' }, { decision: 'deny' }, { decision: 'deny' }, { decision: 'deny' })
  host.why = { sdk: { from: 'sdk' }, suggestions: { from: 'sugg' }, rules: { from: 'rules' }, throws: false }
  await can('Bash', { command: 'x' }, { suggestions: [{ r: 1 }] })
  assert.deepEqual(host.asks[0]!.why, { from: 'sdk' })
  assert.equal(host.of('whyFromSuggestions').length, 0)
  host.why.sdk = null
  await can('Bash', { command: 'x' }, { suggestions: [{ r: 1 }] })
  assert.deepEqual(host.asks[1]!.why, { from: 'sugg' })
  assert.deepEqual(host.of('whyFromSuggestions')[0], [[{ r: 1 }]])
  assert.equal(host.of('whyFromRules').length, 0)
  host.why.suggestions = null
  host.sessions.get('s1')!.permissionMode = 'plan'
  await can('Bash', { command: 'x' })
  assert.deepEqual(host.asks[2]!.why, { from: 'rules' })
  assert.deepEqual(host.of('rulesInEffect'), [['/proj', { allow: ['Read', 'Grep', 'Bash(ls:*)'] }]])
  assert.deepEqual(host.of('whyFromRules')[0], ['Bash', { command: 'x' }, 'plan', '/proj', { cwd: '/proj', own: { allow: ['Read', 'Grep', 'Bash(ls:*)'] } }])
  // no live mode: the record's
  host.sessions.get('s1')!.permissionMode = null
  await can('Bash', {})
  assert.equal(host.of('whyFromRules')[1]![2], 'acceptEdits')
})

test('a throwing why-reader gives null and the ask still goes out; no why for question or plan', async (t) => {
  const { host, can } = await asking(t)
  host.why.throws = true
  host.answers.push({ decision: 'allow' }, { decision: 'deny' }, { decision: 'deny' })
  const r = await can('Bash', {})
  assert.equal(r.behavior, 'allow')
  assert.equal(host.asks[0]!.why, null)
  assert.ok(host.of('log').length > 0)
  host.why.throws = false
  await can('AskUserQuestion', { questions: [] })
  await can('ExitPlanMode', { plan: 'p' })
  assert.equal(host.asks[1]!.why, null)
  assert.equal(host.asks[2]!.why, null)
  assert.equal(host.of('whyFromSdk').length, 1)
})

test('the ask for a question and a plan', async (t) => {
  const { host, can } = await asking(t)
  host.answers.push({ decision: 'deny' }, { decision: 'deny' }, { decision: 'deny' }, { decision: 'deny' })
  const qs = [{ question: 'Which?', options: [] }]
  await can('AskUserQuestion', { questions: qs })
  await can('AskUserQuestion', {})
  await can('ExitPlanMode', { plan: '1. do it' })
  await can('ExitPlanMode', {})
  const [q1, q2, p1, p2] = host.asks
  assert.equal(q1!.kind, 'question')
  assert.equal(q1!.summary, 'AskUserQuestion(questions)')
  assert.equal(q1!.questions, qs)
  assert.equal(q1!.plan, null)
  assert.equal(q2!.questions, null)
  assert.equal(p1!.kind, 'plan')
  assert.equal(p1!.summary, 'ExitPlanMode(plan)')
  assert.equal(p1!.plan, '1. do it')
  assert.equal(p1!.questions, null)
  assert.equal(p2!.plan, '')
})

async function answer(t: { after(fn: () => void): void }, name: string, input: Record<string, unknown>, ans: unknown, opts: AskOptions = {}) {
  const env = await asking(t)
  env.host.answers.push(ans)
  const r: PermissionResult = await env.can(name, input, opts)
  return { r, ...env }
}

const DENIED = 'The user denied this from Hypernova.'

test('answer table: timeout and terminal, for every kind', async (t) => {
  for (const name of ['Bash', 'AskUserQuestion', 'ExitPlanMode']) {
    assert.deepEqual((await answer(t, name, {}, { decision: 'timeout', answers: { a: 'b' } })).r, { behavior: 'deny', message: 'Nobody answered in time.' })
    assert.deepEqual((await answer(t, name, {}, { decision: 'terminal', message: 'x' })).r, { behavior: 'deny', message: 'Cancelled.' })
  }
})

test('answer table: questions', async (t) => {
  const input = { questions: [{ question: 'Q' }] }
  assert.deepEqual((await answer(t, 'AskUserQuestion', input, { decision: 'allow', answers: { Q: 'yes' } })).r,
    { behavior: 'allow', updatedInput: { questions: [{ question: 'Q' }], answers: { Q: 'yes' } } })
  assert.deepEqual((await answer(t, 'AskUserQuestion', input, { decision: 'deny', answers: { Q: 'yes' }, message: 'nah' })).r,
    { behavior: 'deny', message: 'nah' })
  assert.deepEqual((await answer(t, 'AskUserQuestion', input, { decision: 'allow' })).r,
    { behavior: 'deny', message: 'The user chose not to answer.' })
  assert.deepEqual((await answer(t, 'AskUserQuestion', input, { decision: 'deny' })).r,
    { behavior: 'deny', message: 'The user chose not to answer.' })
  // an unrecognised decision is never an allow, even with answers
  assert.deepEqual((await answer(t, 'AskUserQuestion', input, { decision: 'maybe', answers: { Q: 'yes' } })).r,
    { behavior: 'deny', message: 'The user chose not to answer.' })
  // the input object itself is not changed
  const { r } = await answer(t, 'AskUserQuestion', input, { decision: 'allow', answers: { Q: 'y' } })
  assert.notEqual((r as any).updatedInput, input)
  assert.ok(!('answers' in input))
})

test('answer table: plans; an allow switches the mode to default', async (t) => {
  const input = { plan: 'do it' }
  const a = await answer(t, 'ExitPlanMode', input, { decision: 'allow' }, {})
  assert.deepEqual(a.r, { behavior: 'allow', updatedInput: input })
  assert.equal((a.r as any).updatedInput, input)
  await ticks()
  assert.equal(a.host.managed.get('s1')!.permissionMode, 'default')
  assert.ok(a.host.of('upsertSession').some((u) => (u[1] as any).permissionMode === 'default'))
  assert.deepEqual(a.fq.calls[0]!.q.modeCalls, ['default'])
  assert.deepEqual((await answer(t, 'ExitPlanMode', input, { decision: 'deny', message: 'add tests' })).r,
    { behavior: 'deny', message: 'The user wants to keep planning: add tests' })
  assert.deepEqual((await answer(t, 'ExitPlanMode', input, { decision: 'deny' })).r,
    { behavior: 'deny', message: 'The user wants to keep planning. Ask what to change.' })
  const odd = await answer(t, 'ExitPlanMode', input, { decision: 'whatever' })
  assert.deepEqual(odd.r, { behavior: 'deny', message: DENIED })
  await ticks()
  assert.equal(odd.host.of('saveManaged').length, 0)
})

test('a plan allow whose mode switch fails still allows, and nothing is left unhandled', async (t) => {
  const env = await asking(t)
  env.host.saveManaged = () => { throw new Error('disk full') }
  env.host.answers.push({ decision: 'allow' })
  const r = await env.can('ExitPlanMode', { plan: 'x' })
  assert.equal(r.behavior, 'allow')
  await ticks()
  assert.ok(env.host.of('log').some((l) => l.some((p) => p instanceof Error && p.message === 'disk full')))
})

test('answer table: tools', async (t) => {
  const input = { command: 'ls' }
  const sugg = [{ r: 'Bash(ls:*)' }]
  assert.deepEqual((await answer(t, 'Bash', input, { decision: 'deny', message: 'not now' })).r, { behavior: 'deny', message: 'not now' })
  assert.deepEqual((await answer(t, 'Bash', input, { decision: 'deny' })).r, { behavior: 'deny', message: DENIED })
  assert.deepEqual((await answer(t, 'Bash', input, { decision: 'deny', message: '' })).r, { behavior: 'deny', message: DENIED })
  assert.deepEqual((await answer(t, 'Bash', input, { decision: 'always', always: 'project' }, { suggestions: sugg })).r,
    { behavior: 'allow', updatedInput: input, updatedPermissions: [{ always: sugg, choice: 'project' }] })
  assert.deepEqual((await answer(t, 'Bash', input, { decision: 'session' })).r,
    { behavior: 'allow', updatedInput: input, updatedPermissions: [{ session: 'Bash' }] })
  const allow = await answer(t, 'Bash', input, { decision: 'allow', answers: { x: 'y' } })
  assert.deepEqual(allow.r, { behavior: 'allow', updatedInput: input })
  assert.equal((allow.r as any).updatedInput, input)
})

test('anything unrecognised is denied, never allowed', async (t) => {
  for (const ans of [{ decision: 'yes' }, { decision: 'ALLOW' }, {}, null, undefined, 'allow', { decision: 1 }, { decision: 'allow ' }]) {
    const { r } = await answer(t, 'Bash', { command: 'ls' }, ans === undefined ? { decision: undefined } : ans)
    assert.deepEqual(r, { behavior: 'deny', message: DENIED }, JSON.stringify(ans))
  }
})

test('a rejected ask is never an allow (the rejection passes on)', async (t) => {
  const env = await asking(t)
  env.host.requestApproval = () => Promise.reject(new Error('cancelled'))
  await assert.rejects(env.can('Bash', {}), /cancelled/)
})

test('every tool other than an attachment read waits for the person', async (t) => {
  const env = await asking(t)
  const pending = deferred<any>()
  env.host.requestApproval = () => pending.promise
  let settled = false
  const p = env.can('Read', { file_path: '/etc/hosts' }).then((r) => { settled = true; return r })
  await ticks()
  assert.equal(settled, false)
  pending.resolve({ decision: 'allow' })
  assert.equal((await p).behavior, 'allow')
})

test('the away rule is never', async (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  const { sdkAwayRule } = runner
  assert.equal(sdkAwayRule(), 'never')
  void settle
})
