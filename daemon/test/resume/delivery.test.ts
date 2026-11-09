import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeDelivery, type DeliveryPorts } from '../../src/resume/delivery.ts'
import type { SessionFacts, TypeOutcome } from '../../src/resume/contract.ts'
import './fakes.ts'

function ports(over: Partial<DeliveryPorts> = {}) {
  const calls: string[] = []
  const p: DeliveryPorts = {
    terminalOf: () => null,
    claudeAgentsOn: () => false,
    agentJobOf: () => null,
    attachDrifted: () => false,
    attachAgentsTerminal: async (sid, cwd, job) => (calls.push(`attach:${sid}:${cwd}:${job}`), 'att-1'),
    typeInto: async (t, text) => (calls.push(`type:${t}:${text}`), { ok: true }),
    isSdkSession: () => false,
    sendToSdk: (sid, text) => void calls.push(`sdk:${sid}:${text}`),
    sharedTerminalsAvailable: async () => true,
    startNewTerminal: (o) => void calls.push(`new:${JSON.stringify(o)}`),
    ...over,
  }
  return { p, calls }
}
const sess = (over: Partial<SessionFacts> = {}): SessionFacts => ({
  id: 's1', providerId: 'claude', cwd: '/w', state: 'idle', blocked: null, ...over,
})

test('types into the session’s own terminal', async () => {
  const { p, calls } = ports({ terminalOf: () => 'other' })
  assert.equal(await makeDelivery(p)(sess({ term: { id: 't1' } }), 'go'), 'sent')
  assert.deepEqual(calls, ['type:t1:go'])
})

test('falls back to the linked terminal', async () => {
  const { p, calls } = ports({ terminalOf: () => 't9' })
  assert.equal(await makeDelivery(p)(sess(), 'go'), 'sent')
  assert.deepEqual(calls, ['type:t9:go'])
})

test('each typing reason', async () => {
  const cases: [TypeOutcome, string][] = [
    [{ ok: false, reason: 'busy_input', text: 'x' }, 'owner_text'],
    [{ ok: false, reason: 'no_input' }, 'later'],
    [{ ok: false, reason: 'not_started' }, 'later'],
    [{ ok: false, reason: 'unreachable' }, 'later'],
    [{ ok: false, reason: 'gone' }, 'nowhere'],
    [{ ok: false }, 'nowhere'],
  ]
  for (const [out, want] of cases) {
    const { p } = ports({ typeInto: async () => out })
    assert.equal(await makeDelivery(p)(sess({ term: { id: 't1' } }), 'go'), want, JSON.stringify(out))
  }
})

test('agents mode with no terminal attaches to the job', async () => {
  const { p, calls } = ports({ claudeAgentsOn: () => true, agentJobOf: () => 'job-7' })
  assert.equal(await makeDelivery(p)(sess(), 'go'), 'sent')
  assert.deepEqual(calls, ['attach:s1:/w:job-7', 'type:att-1:go'])
})

test('agents mode, attaching failed: later', async () => {
  const { p, calls } = ports({ claudeAgentsOn: () => true, agentJobOf: () => 'job-7', attachAgentsTerminal: async () => null })
  assert.equal(await makeDelivery(p)(sess(), 'go'), 'later')
  assert.deepEqual(calls, [])
})

test('agents mode, a drifted attach is replaced; one that has not drifted is used', async () => {
  const drifted = ports({ claudeAgentsOn: () => true, agentJobOf: () => 'job-7', attachDrifted: () => true })
  assert.equal(await makeDelivery(drifted.p)(sess({ term: { id: 'old' } }), 'go'), 'sent')
  assert.deepEqual(drifted.calls, ['attach:s1:/w:job-7', 'type:att-1:go'])
  const fine = ports({ claudeAgentsOn: () => true, agentJobOf: () => 'job-7' })
  assert.equal(await makeDelivery(fine.p)(sess({ term: { id: 'old' } }), 'go'), 'sent')
  assert.deepEqual(fine.calls, ['type:old:go'])
})

test('agents mode with no job and no terminal goes on down', async () => {
  const { p, calls } = ports({ claudeAgentsOn: () => true, isSdkSession: () => true })
  assert.equal(await makeDelivery(p)(sess(), 'go'), 'sent')
  assert.deepEqual(calls, ['sdk:s1:go'])
})

test('agents mode is not used for an ended session', async () => {
  const { p, calls } = ports({ claudeAgentsOn: () => true, agentJobOf: () => 'job-7' })
  assert.equal(await makeDelivery(p)(sess({ state: 'ended' }), 'go'), 'sent')
  assert.equal(calls.length, 1)
  assert.ok(calls[0]!.startsWith('new:'))
})

test('an SDK session is sent to', async () => {
  const { p, calls } = ports({ isSdkSession: () => true })
  assert.equal(await makeDelivery(p)(sess(), 'go'), 'sent')
  assert.deepEqual(calls, ['sdk:s1:go'])
})

test('an ended session starts a new terminal when shared terminals are available', async () => {
  const { p, calls } = ports({ terminalOf: () => 't1' })
  assert.equal(await makeDelivery(p)(sess({ state: 'ended', providerId: 'zai' }), 'go'), 'sent')
  assert.deepEqual(calls, ['new:' + JSON.stringify({ cwd: '/w', providerId: 'zai', prompt: 'go', resume: 's1' })])
  const none = ports({ sharedTerminalsAvailable: async () => false })
  assert.equal(await makeDelivery(none.p)(sess({ state: 'ended' }), 'go'), 'nowhere')
  assert.deepEqual(none.calls, [])
})

test('nowhere to go', async () => {
  const { p, calls } = ports()
  assert.equal(await makeDelivery(p)(sess(), 'go'), 'nowhere')
  assert.deepEqual(calls, [])
})
