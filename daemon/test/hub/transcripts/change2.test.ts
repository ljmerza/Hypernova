// Change 2: the wire's new names. Events, the two event messages, the queue's prompts and a record made
// from a saved session (sessions.json, old names) as phones now receive them.

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { openTranscriptReader } from '../../../src/normalize/reader.ts'
import {
  makeHost, ports, userLine, replyLine, toolUseLine, toolResultLine, systemLine, queueLine, setMtime, CWD, T0,
} from './host.ts'

const keys = (o: object): string[] => Object.keys(o).sort()
const iso = (ms: number): string => new Date(ms).toISOString()

test('change 2: an event read from a transcript line has exactly the new keys and words, and a tool call\'s input keeps Claude Code\'s names', () => {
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

    assert.deepEqual(by('u1'), { ref: 'u1', category: 'user', stamp: T0 + 1, content: 'Fix the parser' })
    assert.deepEqual(by('t:m1'), { ref: 't:m1', category: 'assistant', stamp: T0 + 2, content: 'I will make the parser trim its input.', stillComing: false })

    // The tool call with its result.
    const edit = by('toolu_edit')
    assert.deepEqual(keys(edit), ['callRef', 'category', 'exitStatus', 'gist', 'handle', 'location', 'patch', 'printout', 'progress', 'ref', 'stamp', 'tookMs', 'toolArgs'])
    assert.deepEqual(edit, {
      ref: 'toolu_edit', category: 'call', stamp: T0 + 3, callRef: 'toolu_edit', handle: 'Edit', gist: 'project/parser.ts',
      toolArgs: { file_path: file, old_string: '=> s\n', new_string: '=> s.trim()\n' },
      progress: 'finished', printout: 'The file has been updated.', exitStatus: null, tookMs: 1000,
      patch: {
        location: file, linesIn: 1, linesOut: 1,
        chunks: [{ beforeFrom: 1, beforeLength: 1, afterFrom: 1, afterLength: 1, textRows: ['-export const parse = (s: string) => s', '+export const parse = (s: string) => s.trim()'] }],
      },
      location: file,
    })
    assert.deepEqual(keys(edit.toolArgs), ['file_path', 'new_string', 'old_string'], 'Claude Code\'s own input names are kept')

    // A tool call still running.
    const bash = by('toolu_bash')
    assert.equal(bash.category, 'call')
    assert.equal(bash.progress, 'in_flight')
    assert.deepEqual(bash.toolArgs, { command: 'npm test', description: 'Run the tests' })
    assert.equal(bash.printout, null)

    // A notice read from the transcript, and one the server makes.
    assert.deepEqual(by('w0'), { ref: 'w0', category: 'heads_up', stamp: T0 + 1005, content: 'Claude Code restarted', mood: 'alert' })
    s.t.notice('w1', 'Heads up')
    const made: any = st.events.at(-1)
    assert.deepEqual(keys(made), ['category', 'content', 'mood', 'ref', 'stamp'])
    assert.equal(made.category, 'heads_up')
    assert.equal(made.mood, 'plain')
    assert.match(made.ref, /^n:[0-9a-f-]{36}$/)

    // No event carries an old key.
    const old = ['id', 'kind', 'ts', 'text', 'status', 'toolUseId', 'name', 'summary', 'input', 'output', 'exitCode', 'durationMs', 'diff', 'path', 'tone', 'streaming']
    for (const e of st.events) for (const k of old) assert.equal(k in e, false, `${e.ref} has no ${k}`)
  } finally {
    s.close()
  }
})

test('change 2: a notice\'s holdup, a queued message handed back, and a slash command take their new words', () => {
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
  assert.deepEqual(st.byId.get('l2'), { ref: 'l2', category: 'heads_up', stamp: T0, content: 'You\'ve hit your session limit', mood: 'alert', holdup: 'cap_hit' })
  const back: any = st.events.find((e) => e.ref.startsWith('qn:'))
  assert.deepEqual({ ...back, ref: 'qn' }, {
    ref: 'qn', category: 'heads_up', stamp: T0 + 2, content: 'A queued message went back to the terminal’s input box.', mood: 'plain',
    notDelivered: { cause: 'handed_back', drafts: [{ content: 'Run the linter too', sendRef: null }] },
  })
  assert.deepEqual(st.byId.get('u2'), {
    ref: 'u2', category: 'user', stamp: T0 + 3, content: '/effort high', slashCall: { handle: '/effort', arguments: 'high', category: 'local' },
  })
})

test('change 2: the two event messages have the new shapes', () => {
  const s = makeHost()
  try {
    const path = s.transcript('c0', [systemLine('s0'), userLine('u1', 's0', 'first'), replyLine('a1', 'u1', 'm1', 'reply')])
    const r = s.rec('c0', { transcriptPath: path })
    s.t.ensureParsed(r)
    s.sent.length = 0
    s.t.notice('c0', 'Claude Code restarted', 'alert')
    const added = s.sent.at(-1)
    const ref = added.post.ref
    // As in wire/after/ws-event-notice.json.
    assert.deepEqual(added, {
      topic: 'post.added', chatRef: 'c0',
      post: { ref, category: 'heads_up', stamp: added.post.stamp, content: 'Claude Code restarted', mood: 'alert' },
    })
    s.t.emitEvent('c0', 'u1')
    assert.deepEqual(s.sent.at(-1), { topic: 'post.added', chatRef: 'c0', post: { ref: 'u1', category: 'user', stamp: T0, content: 'first' } })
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

test('change 2: the queue\'s prompts on the record have the new keys', () => {
  const s = makeHost()
  try {
    const path = s.transcript('q2', [userLine('u1', null, 'start'), queueLine('enqueue', 'Check the lexer as well', T0 + 1)])
    const r = s.rec('q2', { transcriptPath: path, tty: { ref: 'T9' } })
    s.opts.busy = true
    s.t.ensureParsed(r)
    assert.deepEqual(r.upcoming, [{ ref: 'q:1', content: 'Check the lexer as well', moment: T0 + 1, sendRef: null }])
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
