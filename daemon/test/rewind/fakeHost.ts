// A stand-in host for rewind tests: it records every call in order and only does what a test tells it.
// It starts no process and sends no signal. Every file lives under the test's own mkdtemp folder.

import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import type { TestContext } from 'node:test'
import assert from 'node:assert/strict'
import type { ForkSession, RewindEvent, RewindHost, RewindSession } from '../../src/rewind/contract.ts'

export type Recorded = [string, ...unknown[]]

/** Every host method that changes something, or stops something. */
export const CHANGING = new Set([
  'saveManaged', 'addSession', 'endTerm', 'stopJob', 'interrupt', 'addLink', 'answerAsks', 'endAgents', 'replace',
])

export const ORIGINAL_ID = 'orig-5c1e-4a7b-9d22-0123456789ab'

/** The transcript every test reads. u-1 starts it; u-3 was queued while Claude worked; u-4 repeats u-2's words. */
export const TRANSCRIPT_LINES = [
  { type: 'summary', summary: 'A trip' },
  { type: 'user', uuid: 'u-1', parentUuid: null, sessionId: ORIGINAL_ID, message: { role: 'user', content: 'Plan the trip' } },
  { type: 'assistant', uuid: 'a-1', parentUuid: 'u-1', sessionId: ORIGINAL_ID, message: { role: 'assistant', content: [{ type: 'text', text: 'Here is a plan.' }] } },
  { type: 'user', uuid: 'u-2', parentUuid: 'a-1', sessionId: ORIGINAL_ID, message: { role: 'user', content: 'Pack bags' } },
  { type: 'assistant', uuid: 'a-2', parentUuid: 'u-2', sessionId: ORIGINAL_ID, message: { role: 'assistant', content: [{ type: 'text', text: 'Packing.' }] } },
  'this line {is not json',
  { type: 'attachment', uuid: 'x-1', parentUuid: 'a-2', sessionId: ORIGINAL_ID, attachment: { type: 'queued_command', prompt: 'Add a day in Kyoto', source_uuid: 'u-3' } },
  { type: 'assistant', uuid: 'a-3', parentUuid: 'x-1', sessionId: ORIGINAL_ID, message: { role: 'assistant', content: [{ type: 'text', text: 'Added Kyoto.' }] } },
  { type: 'user', uuid: 'u-4', parentUuid: 'a-3', sessionId: ORIGINAL_ID, message: { role: 'user', content: 'Pack bags' } },
  { type: 'assistant', uuid: 'a-4', parentUuid: 'u-4', sessionId: ORIGINAL_ID, message: { role: 'assistant', content: [{ type: 'text', text: 'Packing again.' }] } },
]

export const FILE_A = { path: '/uploads/map.png', name: 'map.png', mime: 'image/png', size: 2048 }

/** The daemon's events: u:9 is the daemon's own id for the second "Pack bags" (u-4). */
export const EVENTS: RewindEvent[] = [
  { id: 'u-1', kind: 'user', text: 'Plan the trip' },
  { id: 'e-a1', kind: 'assistant', text: 'Here is a plan.' },
  { id: 'u-2', kind: 'user', text: 'Pack bags', files: [FILE_A] },
  { id: 'u-3', kind: 'user', text: 'Add a day in Kyoto' },
  { id: 'u:9', kind: 'user', text: ' Pack bags ' },
  { id: 'u:10', kind: 'user' },
]

/** A simple reading of a transcript's person's messages, as the daemon's would give them. */
export function messagesIn(transcript: string): { id: string; text: string }[] {
  const out: { id: string; text: string }[] = []
  for (const line of transcript.split('\n')) {
    let e: any
    try { e = JSON.parse(line) } catch { continue }
    if (e?.type === 'user' && typeof e.message?.content === 'string') out.push({ id: e.uuid, text: e.message.content })
    if (e?.type === 'attachment' && e.attachment?.type === 'queued_command') out.push({ id: e.attachment.source_uuid, text: e.attachment.prompt })
  }
  return out
}

export type Options = {
  events?: RewindEvent[]
  messagesIn?: (t: string) => { id: string; text: string }[]
  loadFork?: () => Promise<ForkSession>
  forkResult?: (sessionId: string) => Promise<{ sessionId: string }>
  newId?: string
  /** The SDK writes the copy next to the original (default true). */
  forkWritesBeside?: boolean
  managed?: { model: string | null; context?: string } | null
  builtIn?: boolean
  term?: string | null
  terminalPid?: number | null
  job?: string | null
  runsItself?: boolean
  openElsewhere?: boolean
  endTerm?: (t: string) => Promise<boolean>
  stopJob?: (j: string) => Promise<{ ok: boolean; said: string }>
  interrupt?: (id: string) => Promise<void>
  linkedFrom?: string | null
  stopLimitMs?: number
  now?: number
}

export type Fixture = {
  dir: string
  session: RewindSession
  host: RewindHost
  calls: Recorded[]
  names(): string[]
  changes(): Recorded[]
  /** The original's transcript bytes are exactly as they were. */
  assertTranscriptUntouched(): void
  newId: string
  besidePath: string
}

export function fixture(t: TestContext, opts: Options = {}, sessionOver: Partial<RewindSession> = {}): Fixture {
  const dir = mkdtempSync(join(tmpdir(), 'rewind-test-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const projects = join(dir, 'projects', '-work-trip')
  mkdirSync(projects, { recursive: true })
  const transcriptPath = join(projects, `${ORIGINAL_ID}.jsonl`)
  const text = TRANSCRIPT_LINES.map((l) => (typeof l === 'string' ? l : JSON.stringify(l))).join('\n') + '\n'
  writeFileSync(transcriptPath, text)
  const original = readFileSync(transcriptPath)

  const newId = opts.newId ?? 'copy-77aa-4b1c-8e3f-fedcba987654'
  const besidePath = join(projects, `${newId}.jsonl`)
  const session: RewindSession = {
    id: ORIGINAL_ID,
    cwd: join(dir, 'trip'),
    transcriptPath,
    title: 'Trip planning (rewound)',
    providerId: 'anthropic',
    model: 'claude-sonnet-x',
    effort: 'high',
    permissionMode: 'acceptEdits',
    createdAt: 1_700_000_000_000,
    costUsd: 1.25,
    pid: null,
    state: 'idle',
    ...sessionOver,
  }

  const calls: Recorded[] = []
  const rec = (name: string, ...args: unknown[]) => { calls.push([name, ...args]) }
  const writesBeside = opts.forkWritesBeside ?? true

  const fork: ForkSession = async (sessionId, options) => {
    rec('fork', sessionId, options)
    if (opts.forkResult) return opts.forkResult(sessionId)
    if (writesBeside) writeFileSync(besidePath, '{"type":"summary"}\n')
    return { sessionId: newId }
  }

  const host: RewindHost = {
    eventsOf(s) { rec('eventsOf', s.id); return opts.events ?? EVENTS },
    messagesIn(tr) { rec('messagesIn'); return (opts.messagesIn ?? messagesIn)(tr) },
    sameWords(a, b) { rec('sameWords', a, b); return a.trim() === b.trim() },
    transcriptPathFor(cwd, id) { rec('transcriptPathFor', cwd, id); return join(dir, 'elsewhere', `${id}.jsonl`) },
    loadFork() { rec('loadFork'); return opts.loadFork ? opts.loadFork() : Promise.resolve(fork) },
    managedOf(id) { rec('managedOf', id); return opts.managed === undefined ? null : opts.managed },
    isBuiltInProvider(id) { rec('isBuiltInProvider', id); return opts.builtIn ?? id === 'anthropic' },
    saveManaged(r) { rec('saveManaged', r) },
    addSession(id, f) { rec('addSession', id, f) },
    viewOf(id) { rec('viewOf', id); return { view: id, replacedSeen: calls.some((c) => c[0] === 'replace') } },
    termOf(id) { rec('termOf', id); return opts.term ?? null },
    terminalPid(tid) { rec('terminalPid', tid); return opts.terminalPid ?? null },
    jobOf(id) { rec('jobOf', id); return opts.job ?? null },
    runsItself(id) { rec('runsItself', id); return opts.runsItself ?? false },
    openElsewhere(id) { rec('openElsewhere', id); return opts.openElsewhere ?? false },
    endTerm(tid) { rec('endTerm', tid); return opts.endTerm ? opts.endTerm(tid) : Promise.resolve(true) },
    stopJob(j) { rec('stopJob', j); return opts.stopJob ? opts.stopJob(j) : Promise.resolve({ ok: true, said: '' }) },
    interrupt(id) { rec('interrupt', id); return opts.interrupt ? opts.interrupt(id) : Promise.resolve() },
    linkedFrom(id) { rec('linkedFrom', id); return opts.linkedFrom ?? null },
    addLink(from, to) { rec('addLink', from, to) },
    answerAsks(id) { rec('answerAsks', id) },
    endAgents(id) { rec('endAgents', id) },
    replace(id, to, pid) { rec('replace', id, to, pid) },
    log(...parts) { rec('log', ...parts) },
    now: () => opts.now ?? 1_800_000_000_000,
  }
  if (opts.stopLimitMs !== undefined) host.stopLimitMs = opts.stopLimitMs

  return {
    dir,
    session,
    host,
    calls,
    names: () => calls.map((c) => c[0]),
    changes: () => calls.filter((c) => CHANGING.has(c[0])),
    assertTranscriptUntouched() {
      assert.deepEqual(readFileSync(transcriptPath), original, 'the original transcript must be byte for byte the same')
    },
    newId,
    besidePath,
  }
}
