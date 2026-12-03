// Rule 2: rewinding twice, through the real hub, rewind (and the Agent SDK's copy) and list of replaced sessions.
// One server for this file: the environment is set first, then the server's modules are loaded.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { join } from 'node:path'
import { conversation, openScratch, recordingStops, writeFileMaking } from './flow-helpers.ts'

const scratch = openScratch('rewind-flow-twice')
after(() => scratch.remove())

const hub = await import('../../../src/hub.ts')
const { backtrackTo: rewindTo } = await import('../../../src/rewind.ts')
const { replacedSessions, wentOn } = await import('../../../src/rewound.ts')
const { workspaceSlug: projectSlug } = await import('../../../src/util.ts')

type HubRecord = NonNullable<ReturnType<typeof hub.getChat>>

/** The record's `user` chat rows, in order. */
function userRows(rec: HubRecord): { id: string; text: string }[] {
  return hub.readerFor(rec).events.flatMap((e) => (e.kind === 'user' ? [{ id: e.id, text: e.text }] : []))
}

/**
 * Rule 2's steps on a fresh conversation (its own session ids), with both rewinds made `shared` or not.
 * [label] (`rule 2a` / `rule 2b`) starts every assertion message. Returns the stops' record after each rewind
 * and the first copy's id, so the caller checks what the stops were asked.
 */
async function rewindTwice(label: string, shared: boolean): Promise<{ firstId: string; askedAfterFirst: string[]; askedAfterSecond: string[] }> {
  const originalId = randomUUID()
  const cwd = scratch.cwd
  const title = 'Speed up the invoice export (rewound)'
  const transcriptPath = join(scratch.claudeDir, 'projects', projectSlug(cwd), `${originalId}.jsonl`)
  const convo = conversation(originalId, cwd, title, [
    { prompt: 'Profile the invoice export on the 2025 archive', reply: 'Most of the 9.4 s goes to formatting dates one row at a time.' },
    { prompt: 'Format the dates once per batch instead', reply: 'Done: the export now takes 1.8 s.' },
    { prompt: 'Add a test that pins the batch size at 500', reply: 'Added export.batch.test.ts; it passes.' },
  ])
  writeFileMaking(transcriptPath, convo.jsonl)

  const rec = hub.upsertChat(originalId, { workFolder: cwd, transcriptPath, heading: title, condition: 'resting', startedIn: 'tty', tty: null, pid: null })
  hub.readerFor(rec)
  const original = hub.getChat(originalId)
  assert.ok(original, `${label} setup: the original has a record before the rewind`)

  const { stops, asked } = recordingStops()

  // First rewind: to just before the third prompt.
  const first = await rewindTo(original, convo.prompts[2]!.id, shared, stops)
  const firstId = first.chat.ref
  const askedAfterFirst = [...asked]
  assert.notEqual(firstId, originalId, `${label}: the first copy is a session of its own`)
  assert.equal(first.chat.heading, title, `${label}: the first copy's title (as answered) is exactly the original's, not made longer or rewritten`)
  const firstRec = hub.getChat(firstId)
  assert.ok(firstRec, `${label}: the first copy has a record`)
  assert.equal(firstRec.heading, title, `${label}: the first copy's record title is exactly the original's`)
  const firstRows = userRows(firstRec)
  assert.equal(firstRows.length, 2, `${label}: the first copy's record has two user rows`)

  // Second rewind: the copy, to just before its own second prompt.
  const second = await rewindTo(firstRec, firstRows[1]!.id, shared, stops)
  const secondId = second.chat.ref
  assert.notEqual(secondId, firstId, `${label}: the second copy is a session of its own`)
  assert.notEqual(secondId, originalId, `${label}: the second copy is not the original`)
  assert.equal(second.chat.heading, title, `${label}: the second copy's title (as answered) is still exactly the same`)
  assert.equal(second.content, convo.prompts[1]!.text, `${label}: the answer's text is the rewound (second) prompt's text`)
  const secondRec = hub.getChat(secondId)
  assert.ok(secondRec, `${label}: the second copy has a record`)
  assert.equal(secondRec.heading, title, `${label}: the second copy's record title is still exactly the same`)
  assert.deepEqual(userRows(secondRec).map((r) => r.text), [convo.prompts[0]!.text], `${label}: the second copy's record has one user row, the first prompt's text`)
  assert.equal(hub.getChat(originalId), undefined, `${label}: the original has no record any more`)
  assert.equal(hub.getChat(firstId), undefined, `${label}: the first copy has no record any more`)
  assert.equal(secondRec.condition, 'resting', `${label}: the second copy is resting`)
  assert.equal(wentOn(originalId), secondId, `${label}: wentOn of the original is the second copy`)
  assert.equal(replacedSessions()[originalId], secondId, `${label}: replacedSessions() maps the original to the second copy`)
  return { firstId, askedAfterFirst, askedAfterSecond: asked.slice(askedAfterFirst.length) }
}

test('rule 2a: rewinding twice, both rewinds shared, keeps the title exactly, cuts the conversation each time, the original goes on to the second copy, and nothing is stopped', async () => {
  const { askedAfterFirst, askedAfterSecond } = await rewindTwice('rule 2a', true)
  assert.deepEqual(askedAfterFirst, [], 'rule 2a: the first (shared) rewind asked the stops nothing')
  assert.deepEqual(askedAfterSecond, [], 'rule 2a: the second (shared) rewind asked the stops nothing; the stops were never asked anything')
})

test('rule 2b: rewinding twice, neither rewind shared, does the same, and the second rewind interrupts the first copy once', async () => {
  const { firstId, askedAfterFirst, askedAfterSecond } = await rewindTwice('rule 2b', false)
  assert.deepEqual(askedAfterFirst, [], 'rule 2b: the first rewind asked the stops nothing (the original ran nowhere)')
  assert.deepEqual(askedAfterSecond, [`interrupt ${firstId}`], 'rule 2b: the second rewind asked the stops exactly one thing: interrupt the first copy (the server ran it)')
})
