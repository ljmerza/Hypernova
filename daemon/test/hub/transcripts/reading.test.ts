import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, symlinkSync, writeFileSync, appendFileSync } from 'node:fs'
import { join } from 'node:path'
import {
  makeHost, userLine, replyLine, toolUseLine, toolResultLine, systemLine, T0,
} from './host.ts'

function setup() {
  const s = makeHost()
  const path = join(s.claudeDir, 'projects', '-work-project', 'r1.jsonl')
  mkdirSync(join(s.claudeDir, 'projects', '-work-project'), { recursive: true })
  const r = s.rec('r1', { transcriptPath: path })
  return { s, r, path }
}

const lines = (...ls: object[]): string => ls.map((l) => JSON.stringify(l) + '\n').join('')
const eventIds = (s: ReturnType<typeof makeHost>): string[] => s.sent.filter((m) => m.topic === 'post.added').map((m) => m.post.ref)

test('ensureParsed reads the whole file once and later steps read only what was appended', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, lines(userLine('u1', null, 'hello'), replyLine('a1', 'u1', 'm1', 'hi there')))
    const st = s.t.ensureParsed(r)
    assert.equal(r.parse, st)
    assert.deepEqual(st.events.map((e) => e.ref), ['u1', 't:m1'])
    assert.equal(s.t.ensureParsed(r), st, 'a reading that is set is returned as it is')
    assert.equal(eventIds(s).length, 0, 'the first read is quiet')

    appendFileSync(path, lines(userLine('u2', 'a1', 'more', T0 + 1000)))
    s.t.readQueueNow('r1')
    assert.deepEqual(eventIds(s), ['u2'], 'only the appended line is told')
    assert.deepEqual(st.events.map((e) => e.ref), ['u1', 't:m1', 'u2'])

    s.sent.length = 0
    s.t.readQueueNow('r1')
    assert.deepEqual(eventIds(s), [], 'nothing new, nothing told')
  } finally {
    s.close()
  }
})

test('a parse set to null is read again from the start', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, lines(userLine('u1', null, 'hello'), replyLine('a1', 'u1', 'm1', 'hi')))
    const first = s.t.ensureParsed(r)
    r.parse = null
    const again = s.t.ensureParsed(r)
    assert.notEqual(again, first)
    assert.deepEqual(again.events.map((e) => e.ref), ['u1', 't:m1'])
  } finally {
    s.close()
  }
})

test('ensureParsed reads a transcript of more than one 8 MB step whole', () => {
  const { s, r, path } = setup()
  try {
    const big = 'x'.repeat(100_000)
    const ls: object[] = []
    for (let i = 0; i < 90; i++) ls.push(replyLine(`a${i}`, null, `m${i}`, `${i} ${big}`))
    writeFileSync(path, lines(...ls))
    const st = s.t.ensureParsed(r)
    assert.equal(st.events.length, 90)
    assert.equal(st.events[89].ref, 't:m89')
  } finally {
    s.close()
  }
})

test('rule 1: a transcript rewritten in place is read again from the start, into a new reading', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, lines(userLine('u1', null, 'first version of a long prompt'), replyLine('a1', 'u1', 'm1', 'a long reply here')))
    const old = s.t.ensureParsed(r)
    writeFileSync(path, lines(userLine('v1', null, 'new')))
    s.t.readQueueNow('r1')
    assert.notEqual(r.parse, old, 'a new reading replaced the old one')
    assert.deepEqual(r.parse!.events.map((e) => e.ref), ['v1'])
    assert.deepEqual(eventIds(s), ['v1'])
  } finally {
    s.close()
  }
})

test('rule 2: a character split across two reads is never garbled, and a half-written line is read whole next step', () => {
  const { s, r, path } = setup()
  try {
    const text = 'café 🚀 naïve ünïcödé'
    const line = Buffer.from(JSON.stringify(userLine('u2', null, text)) + '\n', 'utf8')
    const cut = line.indexOf(Buffer.from('🚀', 'utf8')) + 2 // in the middle of the rocket's four bytes
    writeFileSync(path, Buffer.concat([Buffer.from(lines(userLine('u1', null, 'start')), 'utf8'), line.subarray(0, cut)]))
    const st = s.t.ensureParsed(r)
    assert.deepEqual(st.events.map((e) => e.ref), ['u1'], 'the half-written line waits')
    appendFileSync(path, line.subarray(cut))
    s.t.readQueueNow('r1')
    const ev = st.byId.get('u2')
    assert.ok(ev && ev.category === 'user')
    assert.equal(ev.content, text)
    assert.equal(s.sent.find((m) => m.topic === 'post.added')?.post.content, text)
    assert.ok(!JSON.stringify(st.events).includes('�'), 'no replacement characters anywhere')
  } finally {
    s.close()
  }
})

test('nothing is garbled or lost between reads: a line cut between any two of its bytes is read whole', () => {
  const { s, r, path } = setup()
  try {
    const line = Buffer.from(JSON.stringify(userLine('u1', null, 'ü€𝄞 done')) + '\n', 'utf8')
    writeFileSync(path, '')
    const st = s.t.ensureParsed(r)
    for (let i = 0; i < line.length; i++) {
      appendFileSync(path, line.subarray(i, i + 1))
      s.t.readQueueNow('r1')
    }
    const ev = st.byId.get('u1')
    assert.ok(ev && ev.category === 'user' && ev.content === 'ü€𝄞 done')
  } finally {
    s.close()
  }
})

test('nothing read is ever run: empty lines and lines that are not JSON are skipped', () => {
  const { s, r, path } = setup()
  try {
    ;(globalThis as any).__ran = false
    writeFileSync(path, '\n   \nnot json at all\n{"broken": \n' + 'globalThis.__ran = true\n' +
      lines(userLine('u1', null, '"); globalThis.__ran = true; ("')) + '[1,2]\nnull\n42\n')
    const st = s.t.ensureParsed(r)
    assert.deepEqual(st.events.map((e) => e.ref), ['u1'])
    assert.equal((globalThis as any).__ran, false)
  } finally {
    s.close()
  }
})

test('rule 3: a rewind typed in the terminal takes its events back from every phone and empties the last words', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, lines(
      systemLine('s0'),
      userLine('u1', 's0', 'first'),
      replyLine('a1', 'u1', 'm1', 'first reply'),
      userLine('u2', 'a1', 'second'),
      replyLine('a2', 'u2', 'm2', 'second reply'),
    ))
    s.t.ensureParsed(r)
    assert.equal(r.latestWords, 'second reply')
    s.sent.length = 0
    s.upserts.length = 0
    // Rewound to before the first prompt: the new prompt's parent is the line before the first one.
    appendFileSync(path, lines(userLine('u3', 's0', 'try again', T0 + 5000)))
    s.t.readQueueNow('r1')
    const removed = s.sent.filter((m) => m.topic === 'post.gone')
    assert.deepEqual(removed.map((m) => m.ref), ['u1', 't:m1', 'u2', 't:m2'])
    assert.ok(removed.every((m) => m.chatRef === 'r1'))
    assert.deepEqual(eventIds(s), ['u3'], 'removed ones are not told as changed')
    assert.equal(r.latestWords, null, 'a rewind to before the first reply empties the last words')
    assert.deepEqual(r.parse!.events.map((e) => e.ref), ['u3'])
  } finally {
    s.close()
  }
})

test('rule 3: a rewind to a later prompt keeps the last words of what is left', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, lines(
      systemLine('s0'),
      userLine('u1', 's0', 'first'),
      replyLine('a1', 'u1', 'm1', 'first reply'),
      userLine('u2', 'a1', 'second'),
      replyLine('a2', 'u2', 'm2', 'second reply'),
    ))
    s.t.ensureParsed(r)
    s.sent.length = 0
    appendFileSync(path, lines(userLine('u3', 'a1', 'second, again', T0 + 5000)))
    s.t.readQueueNow('r1')
    assert.deepEqual(s.sent.filter((m) => m.topic === 'post.gone').map((m) => m.ref), ['u2', 't:m2'])
    assert.equal(r.latestWords, 'first reply')
  } finally {
    s.close()
  }
})

test('rule 3: a quiet read sends no removals', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, lines(
      systemLine('s0'),
      userLine('u1', 's0', 'first'),
      replyLine('a1', 'u1', 'm1', 'first reply'),
      userLine('u3', 's0', 'try again', T0 + 5000),
    ))
    const st = s.t.ensureParsed(r)
    assert.deepEqual(st.events.map((e) => e.ref), ['u3'])
    assert.equal(s.sent.filter((m) => m.topic === 'post.gone').length, 0)
    assert.deepEqual(st.dropped, [], 'the dropped ids were taken from the reading')
  } finally {
    s.close()
  }
})

test('title, last words and model reach the record in one upsert; nothing is upserted when nothing changed', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, lines(userLine('u1', null, 'Fix the login page'), replyLine('a1', 'u1', 'm1', 'Done: fixed it.')))
    s.t.ensureParsed(r)
    const named = s.upserts.filter((u) => 'heading' in u.patch || 'latestWords' in u.patch || 'llm' in u.patch)
    assert.equal(named.length, 1)
    assert.deepEqual(named[0].patch, { heading: 'Fix the login page', latestWords: 'Done: fixed it.', llm: 'claude-opus-5-5' })
    s.upserts.length = 0
    s.t.readQueueNow('r1')
    s.t.pollTranscripts()
    assert.deepEqual(s.upserts, [])
  } finally {
    s.close()
  }
})

test('the title is cut to 80 characters and the last words to 200, and a model of null changes nothing', () => {
  const { s, r, path } = setup()
  try {
    s.opts.model = () => null
    writeFileSync(path, lines({ type: 'custom-title', customTitle: 'T'.repeat(100) }, replyLine('a1', null, 'm1', 'w'.repeat(300))))
    s.t.ensureParsed(r)
    assert.equal(r.heading, 'T'.repeat(79) + '…')
    assert.equal(r.latestWords, 'w'.repeat(199) + '…')
    assert.equal(r.llm, null)
  } finally {
    s.close()
  }
})

test('toolResultSeen for each tool result read, sawToolResult for each changed tool event, links with the quiet flag, mainActive with the turn', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, lines(
      userLine('u1', null, 'run it', T0),
      toolUseLine('a1', 'u1', 'm1', 'toolu_1', 'Bash', { command: 'sleep 100', run_in_background: true }, T0 + 10),
      toolResultLine('r1x', 'a1', 'toolu_1', 'Command running in background with ID: bg1', T0 + 20, { stdout: '', stderr: '', backgroundTaskId: 'bg1' }),
    ))
    s.t.ensureParsed(r)
    assert.deepEqual(s.of('toolResultSeen'), [['toolu_1']])
    assert.ok(s.of('sawToolResult').some((a) => a[0] === 'r1' && a[1] === 'toolu_1'))
    assert.equal(s.links.length, 1)
    assert.equal(s.links[0].quiet, true)
    assert.equal(s.links[0].links[0].kind, 'shell')
    assert.deepEqual(r.parse!.links, [], 'links are taken from the reading')
    assert.deepEqual(s.of('mainActive').at(-1), ['r1', T0])

    appendFileSync(path, lines(
      toolUseLine('a2', 'r1x', 'm2', 'toolu_2', 'Bash', { command: 'sleep 5', run_in_background: true }, T0 + 30),
      toolResultLine('r2x', 'a2', 'toolu_2', 'Command running in background with ID: bg2', T0 + 40, { stdout: '', stderr: '', backgroundTaskId: 'bg2' }),
      userLine('u2', 'r2x', 'next', T0 + 50),
    ))
    s.calls.length = 0
    s.t.readQueueNow('r1')
    assert.deepEqual(s.of('toolResultSeen'), [['toolu_2']])
    assert.ok(s.of('sawToolResult').some((a) => a[1] === 'toolu_2'))
    assert.equal(s.links.at(-1)!.quiet, false)
    assert.deepEqual(s.of('mainActive').at(-1), ['r1', T0 + 50])
    assert.ok(s.of('applyAccount').length >= 1 && s.of('refreshTurn').length >= 1)
  } finally {
    s.close()
  }
})

test('the read failure is logged as transcript read failed with its path', () => {
  const { s, r, path } = setup()
  try {
    symlinkSync(path, path) // a link to itself: opening it fails with ELOOP
    s.t.ensureParsed(r)
    const log = s.logs.find((l) => l[0] === 'transcript read failed')
    assert.ok(log)
    assert.equal(log[1], path)
    assert.ok(log[2] instanceof Error)
  } finally {
    s.close()
  }
})

test('only regular files are read: a missing transcript reads nothing and logs nothing, a folder in its place is not read', () => {
  const { s, r, path } = setup()
  try {
    const st = s.t.ensureParsed(r)
    assert.deepEqual(st.events, [])
    assert.deepEqual(s.logs, [])
    mkdirSync(path)
    r.parse = null
    assert.deepEqual(s.t.ensureParsed(r).events, [])
    assert.deepEqual(s.logs, [])
  } finally {
    s.close()
  }
})

test('the reading is told whose an API error would be', () => {
  const { s, r, path } = setup()
  try {
    writeFileSync(path, '')
    s.opts.managed.push({ id: 'r1', cwd: '/w', createdAt: 0, providerAt: 1234, providerFrom: 'sub' })
    r.backendRef = 'api'
    const st = s.t.ensureParsed(r)
    assert.equal(st.builtIn, false)
    assert.equal(st.movedAt, 1234)
    assert.equal(st.builtInBefore, true)
  } finally {
    s.close()
  }
})

test('a record never held is read but changes reach nobody', () => {
  const s = makeHost()
  try {
    const path = s.transcript('loose', [userLine('u1', null, 'hello there'), replyLine('a1', 'u1', 'm1', 'hi')])
    const r = { ...s.recs.get('nothing') ?? {}, ref: 'loose', heading: 'New session', workFolder: '/w', startedIn: 'tty', condition: 'resting', backendRef: 'sub',
      llm: null, latestWords: null, recentTime: 0, madeTime: 0, upcoming: [], waitingCount: 0, tty: null, transcriptPath: path, parse: null, pid: null } as any
    s.t.ensureParsed(r)
    assert.equal(r.heading, 'hello there')
    assert.equal(s.recs.has('loose'), false)
    assert.deepEqual(s.upserts, [])
  } finally {
    s.close()
  }
})
