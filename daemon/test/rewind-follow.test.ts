// Claude Code's own /rewind, typed in a session's terminal (docs/PROTOCOL.md, "Reading transcripts",
// "A rewind in the terminal"). It keeps the session id and the file, writes nothing when it rewinds, and
// logs the next line with the entry before the rewound message as its parent: the later turns stay in
// the file, off the conversation. The fixtures are real transcripts of Claude Code 2.1.322 against the
// fake provider, cut down to the fields the reader looks at (fixtures/rewind-transcripts).
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-rwfollow-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
for (const d of [process.env.HOME, process.env.ZDOTDIR, process.env.CLAUDE_CONFIG_DIR]) mkdirSync(d, { recursive: true })
after(() => rmSync(scratch, { recursive: true, force: true }))

const hub = await import('../src/hub.ts')
const { wholeTranscript: parseTranscript, freshReadState: newParseState, readOneLine: feedLine } = await import('../src/normalize.ts')

const FIX = join(import.meta.dirname, 'fixtures', 'rewind-transcripts')
const lines = (name: string) => readFileSync(join(FIX, name), 'utf8').split('\n').filter(Boolean)
const said = (st: { events: any[] }) => st.events.filter((e) => e.kind === 'user' || e.kind === 'assistant').map((e) => `${e.kind}: ${e.text}`)
const T = '[Hypernova test]'

test('a rewound transcript reads as the conversation the terminal is in: the turns rewound away are gone', () => {
  const st = parseTranscript(lines('rewound.jsonl').join('\n'))
  assert.deepEqual(said(st), [`user: ${T} alpha one`, `assistant: Answer to: ${T} alpha one`, `user: ${T} alpha after rewind`, `assistant: Answer to: ${T} alpha after rewind`])
  assert.equal(st.lastText, `Answer to: ${T} alpha after rewind`)
  assert.equal(st.firstPrompt, `${T} alpha one`, 'the title stays the session’s first message')
})

test('read a line at a time, the line after the rewind takes the later turns out and names them', () => {
  const all = lines('rewound.jsonl').map((l) => JSON.parse(l))
  const branch = all.findIndex((o) => o.type === 'user' && o.message?.content === `${T} alpha after rewind`)
  const st = newParseState()
  for (const o of all.slice(0, branch)) feedLine(st, o)
  assert.deepEqual(said(st).filter((s) => s.startsWith('user')), [`user: ${T} alpha one`, `user: ${T} alpha two`, `user: ${T} alpha three`], 'before it, nothing says a rewind happened')
  const gone = st.events.slice(2).map((e) => e.id)
  assert.equal(st.dropped.length, 0)
  feedLine(st, all[branch])
  assert.deepEqual(st.dropped, gone, 'every event after the point it went back to, in order')
  for (const id of gone) assert.ok(!st.byId.has(id))
  assert.deepEqual(said(st), [`user: ${T} alpha one`, `assistant: Answer to: ${T} alpha one`, `user: ${T} alpha after rewind`])
  assert.equal(st.lastText, `Answer to: ${T} alpha one`, 'the last reply still in the conversation')
})

test('rewound to before the first message: Claude Code logs the next prompt after the old last line, and the reader keeps what its own /resume shows', () => {
  const st = parseTranscript(lines('rewound-to-start.jsonl').join('\n'))
  assert.deepEqual(said(st).filter((s) => s.startsWith('user: [')), [`user: ${T} delta one`, `user: ${T} delta two`, `user: ${T} delta from the start`])
  assert.equal(st.dropped.length, 0)
})

test('lines that point back without a message of the owner’s in between are no rewind: parallel tool results, hook lines', () => {
  const at = (s: number) => new Date(Date.UTC(2026, 10, 10, 12, 0, s)).toISOString()
  const ls = [
    { type: 'user', uuid: 'p1', parentUuid: null, timestamp: at(0), message: { role: 'user', content: 'run both' } },
    { type: 'assistant', uuid: 'a1', parentUuid: 'p1', timestamp: at(1), message: { id: 'm1', model: 'm', content: [{ type: 'tool_use', id: 'x', name: 'Bash', input: { command: 'ls' } }] } },
    { type: 'assistant', uuid: 'a2', parentUuid: 'a1', timestamp: at(1), message: { id: 'm1', model: 'm', content: [{ type: 'tool_use', id: 'y', name: 'Bash', input: { command: 'pwd' } }] } },
    { type: 'attachment', uuid: 'h1', parentUuid: 'a1', timestamp: at(2), attachment: { type: 'hook_success' } },
    { type: 'user', uuid: 'r1', parentUuid: 'a1', timestamp: at(2), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'x', content: 'a b' }] } },
    { type: 'user', uuid: 'r2', parentUuid: 'a2', timestamp: at(2), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'y', content: '/p' }] } },
    { type: 'assistant', uuid: 'a3', parentUuid: 'r2', timestamp: at(3), message: { id: 'm2', model: 'm', content: [{ type: 'text', text: 'Both ran.' }] } },
  ]
  const st = newParseState()
  for (const o of ls) feedLine(st, o)
  assert.deepEqual(st.events.map((e) => e.id), ['p1', 'x', 'y', 't:m2'])
  assert.deepEqual(st.dropped, [])
})

test('the server takes them back from every client, and the card’s last words are the conversation’s', () => {
  const sid = '6e61266a-4a4c-4d66-bbba-b42456a9f5f8'
  const cwd = join(scratch, 'proj')
  mkdirSync(cwd, { recursive: true })
  const all = lines('rewound.jsonl')
  const branch = all.findIndex((l) => l.includes(`"content":"${T} alpha after rewind"`))
  const path = hub.transcriptFile(cwd, sid)
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, all.slice(0, branch).join('\n') + '\n')
  hub.upsertChat(sid, { workFolder: cwd, condition: 'resting' })
  hub.readerFor(hub.getChat(sid)!)
  const before = hub.postsFor(sid).map((e) => e.id)
  assert.equal(hub.getChat(sid)!.latestWords, `Answer to: ${T} alpha three`)
  const out: any[] = []
  hub.joinClient({ send: (s) => out.push(JSON.parse(s)) })
  appendFileSync(path, all.slice(branch).join('\n') + '\n')
  hub.scanTranscripts()
  const removed = out.filter((m) => m.topic === 'post.gone' && m.chatRef === sid).map((m) => m.ref)
  assert.deepEqual(removed, before.slice(2), 'alpha two and three, their replies, gone from every client')
  assert.deepEqual(said({ events: hub.postsFor(sid) }), [`user: ${T} alpha one`, `assistant: Answer to: ${T} alpha one`, `user: ${T} alpha after rewind`, `assistant: Answer to: ${T} alpha after rewind`])
  assert.ok(!out.some((m) => m.topic === 'post.added' && m.chatRef === sid && removed.includes(m.post.ref)), 'nothing taken back is sent again')
  assert.equal(hub.getChat(sid)!.latestWords, `Answer to: ${T} alpha after rewind`)
})
