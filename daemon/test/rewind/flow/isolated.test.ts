// Rule 3: rewinding an isolated session (run in a container, its transcript kept by the server in a folder of its own),
// through the real hub, rewind (and the isolated part's copy) and list of replaced sessions. The server reads its list
// of isolated sessions once, so this file is a server of its own: the environment and that list come first, then the
// server's modules are loaded.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { existsSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { conversation, openScratch, recordingStops, writeFileMaking } from './flow-helpers.ts'

const scratch = openScratch('rewind-flow-iso')
after(() => scratch.remove())

// The session this file rewinds: on the server's list of isolated sessions before the server loads.
const originalId = randomUUID()
writeFileMaking(
  join(scratch.support, 'iso', 'sessions.json'),
  JSON.stringify({
    [originalId]: {
      cwd: scratch.cwd,
      network: 'internet',
      folders: [{ path: scratch.cwd, writable: true }],
      madeTime: Date.now() - 60 * 60 * 1000,
    },
  }),
)

const hub = await import('../../../src/hub.ts')
const { backtrackTo } = await import('../../../src/rewind.ts')
const { wentOn } = await import('../../../src/rewound.ts')
const { isIsolated, mirrorPathFor } = await import('../../../src/iso/sessions.ts')

type HubRecord = NonNullable<ReturnType<typeof hub.getChat>>

/** The record's `user` chat rows, in order. */
function userRows(rec: HubRecord): { id: string; text: string }[] {
  return hub.readerFor(rec).events.flatMap((e) => (e.kind === 'user' ? [{ id: e.id, text: e.text }] : []))
}

/** Every file and folder under [dir], as paths relative to it (none when it doesn't exist). */
function everythingUnder(dir: string): string[] {
  return existsSync(dir) ? readdirSync(dir, { recursive: true, encoding: 'utf8' }) : []
}

test('rule 3: rewinding an isolated session makes an isolated copy from the server-kept transcript, kept only in the server\'s folder, and the original goes on to it', async () => {
  const cwd = scratch.cwd
  const title = 'Tighten the CSV importer'
  const transcriptPath = mirrorPathFor(cwd, originalId)
  const convo = conversation(originalId, cwd, title, [
    { prompt: 'Reject rows whose amount column is empty', reply: 'Empty amounts now fail with "row 7: amount missing".' },
    { prompt: 'Accept a comma as the decimal separator too', reply: 'Done: "12,50" now reads as 12.5.' },
  ])
  // Only the server's own copy: nothing under $CLAUDE_CONFIG_DIR.
  writeFileMaking(transcriptPath, convo.jsonl)

  assert.equal(isIsolated(originalId), true, 'rule 3 setup: the original is on the server\'s list of isolated sessions')
  const rec = hub.upsertChat(originalId, { workFolder: cwd, transcriptPath, heading: title, condition: 'resting', startedIn: 'tty', tty: null, pid: null })
  hub.readerFor(rec)
  const original = hub.getChat(originalId)
  assert.ok(original, 'rule 3 setup: the original has a record before the rewind')

  const { stops, asked } = recordingStops()
  const answer = await backtrackTo(original, convo.prompts[1]!.id, true, stops)
  const copyId = answer.chat.ref

  assert.notEqual(copyId, originalId, 'rule 3: the answer\'s copy is a new session id')
  assert.equal(isIsolated(copyId), true, 'rule 3: isIsolated of the copy is true')

  const copyPath = mirrorPathFor(cwd, copyId)
  assert.ok(existsSync(copyPath), 'rule 3: the copy\'s transcript is at mirrorPathFor(cwd, copy)')
  const projects = join(scratch.claudeDir, 'projects')
  assert.deepEqual(
    everythingUnder(projects).filter((p) => p.includes(copyId)),
    [],
    'rule 3: there is no file for the copy anywhere under $CLAUDE_CONFIG_DIR/projects/',
  )

  const copyRec = hub.getChat(copyId)
  assert.ok(copyRec, 'rule 3: the copy has a record')
  assert.deepEqual(userRows(copyRec).map((r) => r.text), [convo.prompts[0]!.text], 'rule 3: the copy\'s record has one user row, the first prompt\'s text')
  assert.equal(copyRec.transcriptPath, copyPath, 'rule 3: the copy\'s record\'s transcriptPath is mirrorPathFor(cwd, copy)')

  assert.equal(hub.getChat(originalId), undefined, 'rule 3: the original has no record any more')
  assert.equal(wentOn(originalId), copyId, 'rule 3: wentOn of the original is the copy')
  assert.deepEqual(asked, [], 'rule 3: the stops were never asked anything')
})
