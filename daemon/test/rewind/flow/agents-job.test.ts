// Rule 1: rewinding a session that runs as a `claude agents` job, through the real hub, rewind, settings, job list,
// registry and list of replaced sessions. One server for this file: the environment is set first, then the
// server's modules are loaded.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { rmSync } from 'node:fs'
import { join } from 'node:path'
import type { AgentJob } from '../../../src/hub.ts'
import { conversation, openScratch, recordingStops, writeFileMaking, writeRegistry } from './flow-helpers.ts'

const scratch = openScratch('rewind-flow-job')
after(() => scratch.remove())

const hub = await import('../../../src/hub.ts')
const { backtrackTo: rewindTo } = await import('../../../src/rewind.ts')
const { replacedOf, wentOn } = await import('../../../src/rewound.ts')
const { settings } = await import('../../../src/store.ts')
const { workspaceSlug: projectSlug } = await import('../../../src/util.ts')

test('rule 1: rewinding a session that runs as a claude agents job stops its terminal then its job, hides it until a claude resumed by hand shows up', async () => {
  const originalId = randomUUID()
  const termId = `term-flow-${originalId.slice(0, 8)}`
  const jobId = `job-flow-${originalId.slice(0, 8)}`
  const cwd = scratch.cwd
  const transcriptPath = join(scratch.claudeDir, 'projects', projectSlug(cwd), `${originalId}.jsonl`)
  const convo = conversation(originalId, cwd, 'Reconcile the March ledger', [
    { prompt: 'Find why the March ledger is off by 42.17', reply: 'Two refunds were booked twice; both are on 14 March.' },
    { prompt: 'Undo the second booking of each refund', reply: 'Done: the March ledger now balances.' },
  ])
  writeFileMaking(transcriptPath, convo.jsonl)

  const stoppedRegistry = join(scratch.claudeDir, 'sessions', `flow-stopped-${originalId.slice(0, 8)}.json`)
  const resumedRegistry = join(scratch.claudeDir, 'sessions', `flow-resumed-${originalId.slice(0, 8)}.json`)
  const job: AgentJob = { id: jobId, sessionId: originalId, cwd, name: 'Reconcile the March ledger', state: 'working', startedAt: Date.now() - 5 * 60_000, pid: process.pid }

  settings.claudeAgents = true
  try {
    const rec = hub.upsertChat(originalId, {
      workFolder: cwd,
      transcriptPath,
      heading: 'Reconcile the March ledger',
      condition: 'busy',
      startedIn: 'tty',
      tty: { ref: termId, computerCols: 0, handsetCols: 0 },
      pid: process.pid,
    })
    hub.readerFor(rec)
    hub.applyAgentList([job])

    const current = hub.getChat(originalId)
    assert.ok(current, 'rule 1 setup: the original has a record before the rewind')
    const { stops, asked } = recordingStops()
    const answer = await rewindTo(current, convo.prompts[1]!.id, true, stops)

    assert.deepEqual(asked, [`term ${termId}`, `job ${jobId}`], 'rule 1: the stops are asked to end its terminal (by its id) and then to stop its job (by the job id), and nothing else')
    assert.equal(answer.originalStays, null, 'rule 1: originalStays is null when every stop succeeded')
    assert.equal(hub.getChat(originalId), undefined, 'rule 1: getSession of the original is undefined after the rewind')

    hub.applyAgentList([{ ...job, state: 'done', pid: null }])
    assert.equal(hub.getChat(originalId), undefined, 'rule 1: the job listed as ended (done) does not bring the original back')

    const now = Date.now()
    writeRegistry(scratch.claudeDir, `flow-stopped-${originalId.slice(0, 8)}`, {
      pid: process.pid,
      sessionId: originalId,
      cwd,
      kind: 'interactive',
      status: 'busy',
      startedAt: now - 60_000,
      updatedAt: now,
    })
    hub.scanRegistry()
    assert.equal(hub.getChat(originalId), undefined, 'rule 1: a registry file for the claude that was stopped (same pid, started a minute ago, busy) does not bring the original back')

    rmSync(stoppedRegistry, { force: true })
    writeRegistry(scratch.claudeDir, `flow-resumed-${originalId.slice(0, 8)}`, {
      pid: process.ppid,
      sessionId: originalId,
      cwd,
      kind: 'interactive',
      status: 'busy',
      startedAt: Date.now() + 1_000,
      updatedAt: Date.now(),
    })
    hub.scanRegistry()
    const back = hub.getChat(originalId)
    assert.ok(back, 'rule 1: a registry file for another process started after the rewind (a claude resumed by hand) makes the original a session again')
    assert.equal(back.condition, 'busy', 'rule 1: the original brought back by a busy resumed claude is busy')
    assert.equal(replacedOf(originalId), null, 'rule 1: replacedOf of the brought-back original is null')
    assert.equal(wentOn(originalId), originalId, 'rule 1: wentOn of the brought-back original is itself')
  } finally {
    settings.claudeAgents = false
    rmSync(stoppedRegistry, { force: true })
    rmSync(resumedRegistry, { force: true })
    hub.upsertChat(originalId, { pid: null, condition: 'over' })
    hub.applyAgentList([])
  }
})
