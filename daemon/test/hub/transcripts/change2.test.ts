// Change 2: the wire's new names. The two event messages and a record made from a saved session
// (sessions.json, old names) as phones now receive them. Change 3 put events and the queue's prompts back
// to the reader's own names inside the server: the tests here that read them were moved to those names.

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { openTranscriptReader } from '../../../src/normalize/reader.ts'
import {
  makeHost, ports, postOut, userLine, replyLine, toolUseLine, toolResultLine, systemLine, queueLine, setMtime, CWD, T0,
} from './host.ts'

const keys = (o: object): string[] => Object.keys(o).sort()
const iso = (ms: number): string => new Date(ms).toISOString()

test('change 2: an event read from a transcript line has exactly the reader\'s keys and words (since change 3), and a tool call\'s input keeps Claude Code\'s names', () => {
  const s = makeHost()
  try {
    const file = '/work/project/parser.ts'
    const input = { file_path: file, old_string: '=> s\n', new_string: '=> s.trim()\n' }
    const path = s.transcript('w1', [
      systemLine('s0', T0),
      userLine('u1', 's0', 'Fix the parser', T0 + 1),
      replyLine('a1', 'u1', 'm1', 'I will make the parser trim its input.', T0 + 2),
      toolUseLine('a2', 'a1', 'm2', 'toolu_edit', 'Edit', input, T0 + 3),
      toolResultLine('r1', 'a2', 'toolu_edit', 'The file has been updated.', T0 + 1003, {
        filePath: file,
        structuredPatch: [{ oldStart: 1, oldLines: 1, newStart: 1, newLines: 1, lines: ['-export const parse = (s: string) => s', '+export const parse = (s: string) => s.trim()'] }],
      }),
      toolUseLine('a3', 'r1', 'm3', 'toolu_bash', 'Bash', { command: 'npm test', description: 'Run the tests' }, T0 + 1004),
      { type: 'system', subtype: 'informational', level: 'warning', content: 'Claude Code restarted', uuid: 'w0', parentUuid: 'a3', isSidechain: false, cwd: CWD, timestamp: iso(T0 + 1005) },
    ])
    const r = s.rec('w1', { transcriptPath: path })
    const st = s.t.ensureParsed(r)
    const by = (id: string): any => st.byId.get(id)

    assert.deepEqual(by('u1'), { id: 'u1', kind: 'user', ts: T0 + 1, text: 'Fix the parser' })
    assert.deepEqual(by('t:m1'), { id: 't:m1', kind: 'assistant', ts: T0 + 2, text: 'I will make the parser trim its input.', streaming: false })

    // The tool call with its result.
    const edit = by('toolu_edit')
    assert.deepEqual(keys(edit), ['diff', 'durationMs', 'exitCode', 'id', 'input', 'kind', 'name', 'output', 'path', 'status', 'summary', 'toolUseId', 'ts'])
    assert.deepEqual(edit, {
      id: 'toolu_edit', kind: 'tool', ts: T0 + 3, toolUseId: 'toolu_edit', name: 'Edit', summary: 'project/parser.ts',
      input: { file_path: file, old_string: '=> s\n', new_string: '=> s.trim()\n' },
      status: 'done', output: 'The file has been updated.', exitCode: null, durationMs: 1000,
      diff: {
        path: file, added: 1, removed: 1,
        hunks: [{ oldStart: 1, oldLines: 1, newStart: 1, newLines: 1, lines: ['-export const parse = (s: string) => s', '+export const parse = (s: string) => s.trim()'] }],
      },
      path: file,
    })
    assert.deepEqual(keys(edit.input), ['file_path', 'new_string', 'old_string'], 'Claude Code\'s own input names are kept')

    // A tool call still running.
    const bash = by('toolu_bash')
    assert.equal(bash.kind, 'tool')
    assert.equal(bash.status, 'running')
    assert.deepEqual(bash.input, { command: 'npm test', description: 'Run the tests' })
    assert.equal(bash.output, null)

    // A notice read from the transcript, and one the server makes.
    assert.deepEqual(by('w0'), { id: 'w0', kind: 'notice', ts: T0 + 1005, text: 'Claude Code restarted', tone: 'warn' })
    s.t.notice('w1', 'Heads up')
    const made: any = st.events.at(-1)
    assert.deepEqual(keys(made), ['id', 'kind', 'text', 'tone', 'ts'])
    assert.equal(made.kind, 'notice')
    assert.equal(made.tone, 'info')
    assert.match(made.id, /^n:[0-9a-f-]{36}$/)

    // No event carries a wire name.
    const wire = ['ref', 'category', 'stamp', 'content', 'progress', 'callRef', 'handle', 'gist', 'toolArgs', 'printout', 'exitStatus', 'tookMs', 'patch', 'location', 'mood', 'stillComing']
    for (const e of st.events) for (const k of wire) assert.equal(k in e, false, `${e.id} has no ${k}`)
  } finally {
    s.close()
  }
})

test('change 2: a notice\'s blocker, a queued message handed back, and a slash command keep the reader\'s words (since change 3)', () => {
  const reader = openTranscriptReader({
    ...ports,
    classifyError: (e) => ({ kind: 'limit', tone: 'warn', text: String(e.text ?? ''), resetsAt: null }),
  })
  const st = reader.readWhole([
    { type: 'assistant', uuid: 'l2', isApiErrorMessage: true, timestamp: iso(T0), message: { id: 'x', model: '<synthetic>', role: 'assistant', content: [{ type: 'text', text: 'You\'ve hit your session limit' }] } },
    queueLine('enqueue', 'Run the linter too', T0 + 1),
    queueLine('popAll', 'Run the linter too', T0 + 2),
    userLine('u2', 'l2', '<command-name>/effort</command-name>\n<command-message>effort</command-message>\n<command-args>high</command-args>', T0 + 3),
  ].map((l) => JSON.stringify(l)).join('\n'))
  assert.deepEqual(st.byId.get('l2'), { id: 'l2', kind: 'notice', ts: T0, text: 'You\'ve hit your session limit', tone: 'warn', blocker: 'limit' })
  const back: any = st.events.find((e) => e.id.startsWith('qn:'))
  assert.deepEqual({ ...back, id: 'qn' }, {
    id: 'qn', kind: 'notice', ts: T0 + 2, text: 'A queued message went back to the terminal’s input box.', tone: 'info',
    unsent: { reason: 'returned', prompts: [{ text: 'Run the linter too', clientId: null }] },
  })
  assert.deepEqual(st.byId.get('u2'), {
    id: 'u2', kind: 'user', ts: T0 + 3, text: '/effort high', command: { name: '/effort', args: 'high', kind: 'local' },
  })
})

test('change 2: the two event messages have the new shapes', () => {
  const s = makeHost()
  try {
    const path = s.transcript('c0', [systemLine('s0'), userLine('u1', 's0', 'first'), replyLine('a1', 'u1', 'm1', 'reply')])
    const r = s.rec('c0', { transcriptPath: path })
    s.t.ensureParsed(r)
    s.sent.length = 0
    s.t.notice('c0', 'Claude Code restarted', 'warn')
    const added = s.sent.at(-1)
    const ref = r.parse!.events.at(-1)!.id
    // As in wire/after/ws-event-notice.json; the post is what the host's postOut gives (Change 3).
    assert.deepEqual(added, { topic: 'post.added', chatRef: 'c0', post: postOut(r.parse!.byId.get(ref)!) })
    s.t.emitEvent('c0', 'u1')
    assert.deepEqual(s.sent.at(-1), { topic: 'post.added', chatRef: 'c0', post: postOut({ id: 'u1', kind: 'user', ts: T0, text: 'first' }) })
    // As in wire/after/ws-event-removed.json.
    s.t.dropEvent('c0', ref)
    assert.deepEqual(s.sent.at(-1), { topic: 'post.gone', chatRef: 'c0', ref })
    // A rewind typed in the terminal sends the same message.
    s.sent.length = 0
    s.append(path, [userLine('u2', 's0', 'again', T0 + 10)])
    s.t.readQueueNow('c0')
    const gone = s.sent.filter((m) => m.topic === 'post.gone')
    assert.deepEqual(gone, [{ topic: 'post.gone', chatRef: 'c0', ref: 'u1' }, { topic: 'post.gone', chatRef: 'c0', ref: 't:m1' }])
    assert.equal(s.sent.some((m) => 't' in m || 'sessionId' in m || 'event' in m), false, 'no old key in any message')
  } finally {
    s.close()
  }
})

test('change 2: the queue\'s prompts on the record are as the reader\'s queueView gives them (since change 3)', () => {
  const s = makeHost()
  try {
    const path = s.transcript('q2', [userLine('u1', null, 'start'), queueLine('enqueue', 'Check the lexer as well', T0 + 1)])
    const r = s.rec('q2', { transcriptPath: path, tty: { ref: 'T9' } })
    s.opts.busy = true
    s.t.ensureParsed(r)
    assert.deepEqual(r.upcoming, [{ id: 'q:1', text: 'Check the lexer as well', at: T0 + 1, clientId: null }])
    assert.equal(r.waitingCount, 1)
    const u = s.upserts.find((x) => 'upcoming' in x.patch)!
    assert.deepEqual(keys(u.patch), ['upcoming', 'waitingCount'])
  } finally {
    s.close()
  }
})

test('change 2: a record made from a saved session (old names, as on disk) carries its folder and creation time under the new names', () => {
  const s = makeHost()
  try {
    const created = Date.now() - 5 * 24 * 60 * 60 * 1000
    // sessions.json as the server writes it: its keys keep their old names.
    const saved = join(s.root, 'sessions.json')
    writeFileSync(saved, JSON.stringify([
      { id: 'disk-term', cwd: '/home/me/Projects/app', createdAt: created, engine: 'term' },
      { id: 'disk-sdk', cwd: '/home/me/Projects/lib', createdAt: created, engine: 'sdk' },
    ]))
    const tp = s.transcript('disk-term', [{ ...userLine('u1', null, 'hello'), cwd: '/home/me/Projects/app' }], '-home-me-Projects-app')
    setMtime(tp, created + 1000)
    s.opts.managed.push(...JSON.parse(readFileSync(saved, 'utf8')))
    s.t.discover()
    const term = s.recs.get('disk-term')!
    assert.equal(term.workFolder, '/home/me/Projects/app')
    assert.equal(term.madeTime, created)
    assert.equal(term.startedIn, 'this_app')
    assert.equal(term.condition, 'over')
    assert.equal(term.transcriptPath, tp)
    const sdk = s.recs.get('disk-sdk')!
    assert.equal(sdk.workFolder, '/home/me/Projects/lib')
    assert.equal(sdk.madeTime, created)
    assert.equal(sdk.recentTime, created)
    assert.equal(sdk.condition, 'resting')
    for (const u of s.upserts.filter((x) => x.id.startsWith('disk-'))) {
      for (const k of ['cwd', 'createdAt', 'origin', 'state', 'lastActivityAt']) assert.equal(k in u.patch, false, `no ${k} in the patch`)
    }
    // The saved file itself is untouched and still reads with its old names.
    assert.deepEqual(JSON.parse(readFileSync(saved, 'utf8')).map((m: any) => keys(m)), [['createdAt', 'cwd', 'engine', 'id'], ['createdAt', 'cwd', 'engine', 'id']])
  } finally {
    s.close()
  }
})
