// Modified by Leonardo Merza, 2026. See NOTICE.
// Transcripts as the hub reads them: the session's queue, phone sends claiming their prompts, titles
// in History (docs/PROTOCOL.md, "Reading transcripts"). The reading itself is tested in
// test/normalize/. Every fixture is written by hand in the shapes Claude Code 2.1 records; none is
// copied from a real transcript.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

// The daemon's modules create its support folder when loaded; keep that, and Claude Code's
// folder, in a scratch directory instead of the owner's.
const scratch = mkdtempSync(join(tmpdir(), 'hypernova-test-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
after(() => rmSync(scratch, { recursive: true, force: true }))

const { feedLine, newParseState, queueNow, queueView, typedCommand } = await import('../src/normalize.ts')
type Ev = import('../src/normalize.ts').Ev

// ── Fixture helpers ──────────────────────────────────────────────────────
const T0 = Date.parse('2026-10-14T10:00:00.000Z')
let tick = 0
const at = () => new Date(T0 + tick++ * 1000).toISOString()
const base = (uuid: string, parentUuid: string | null) => ({ uuid, parentUuid, timestamp: at(), sessionId: 'sess-1', cwd: '/tmp/demo', isSidechain: false })
const user = (uuid: string, parentUuid: string | null, content: unknown, extra: object = {}) => ({ ...base(uuid, parentUuid), type: 'user', message: { role: 'user', content }, ...extra })
const assistant = (uuid: string, parentUuid: string | null, text: string) => ({ ...base(uuid, parentUuid), type: 'assistant', message: { id: `msg-${uuid}`, role: 'assistant', model: 'claude-test', content: [{ type: 'text', text }] } })

/** Built-in command record: name, message, args, joined by a newline and 12 spaces. */
const builtIn = (name: string, args = '') => {
  const gap = '\n            '
  return `<command-name>${name}</command-name>${gap}<command-message>${name.slice(1)}</command-message>${gap}<command-args>${args}</command-args>`
}
/** Skill or prompt command record: message first, no indent, no args line without args. */
const skill = (name: string, args?: string) =>
  `<command-message>${name.slice(1)}</command-message>\n<command-name>${name}</command-name>${args ? `\n<command-args>${args}</command-args>` : ''}`

/** Events without timestamps, for comparing. */
const shape = (events: Ev[]) => events.map(({ ts: _ts, ...e }) => e)

// ── Prompts typed while Claude works ─────────────────────────────────────
/** A queued prompt handed to Claude between two steps (Claude Code 2.1's shape). */
const queued = (uuid: string, parentUuid: string | null, sourceUuid: string, prompt: unknown, extra: object = {}, origin: object = { kind: 'human' }) => ({
  ...base(uuid, parentUuid),
  type: 'attachment',
  attachment: { type: 'queued_command', prompt, source_uuid: sourceUuid, delivery_id: `d-${uuid}`, commandMode: 'prompt', origin, humanTurn: true, timestamp: at(), ...extra },
})

// ── Claude Code's queue (queue-operation entries) ────────────────────────
/** A queue-operation entry (Claude Code 2.1's shape: no uuid, no parent). */
const qop = (operation: string, extra: object = {}) => ({ type: 'queue-operation', operation, timestamp: at(), sessionId: 'sess-1', ...extra })
const feed = (st: import('../src/normalize.ts').ParseState, ...entries: object[]) => {
  for (const e of entries) feedLine(st, JSON.parse(JSON.stringify(e)))
  return st
}
const queueTexts = (st: import('../src/normalize.ts').ParseState) => st.queue.map((e) => [e.content, e.clientId])

// ── Pasted text (Claude Code 2.1.299 wraps it in <pasted_content> tags) ──
/** A paste as Claude Code logs it: its id at both ends, the paste on lines of its own. */
const pasted = (body: string, id = 'd6ee') => `<pasted_content id="${id}">\n${body}\n</pasted_content id="${id}">\n`
const SPEC = Array.from({ length: 40 }, (_, i) => `[Hypernova test] line ${i + 1} of a long pasted spec.`).join('\n')

test('the session carries its queue live, a queued phone send claims its entry, and an idle session clears what is left', async () => {
  const { addClient, upsertSession, ensureParsed, pollTranscripts, getSession, notePaste } = await import('../src/hub.ts')
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', '-tmp-queue')
  mkdirSync(dir, { recursive: true })
  const id = 'cccccccc-0000-4000-8000-000000000001'
  const path = join(dir, `${id}.jsonl`)
  const line = (e: object) => JSON.stringify(e) + '\n'
  writeFileSync(path, line(user('u1', null, 'refactor the sky')) + line(qop('enqueue', { content: 'from before we watched' })))
  const r = upsertSession(id, { cwd: '/tmp/queue', transcriptPath: path, state: 'working', term: { id: 'term-q', mac: 1, phone: 0 } })
  ensureParsed(r)
  // Claude Code isn't busy (no registry): a queue read from before is empty.
  assert.deepEqual(getSession(id)!.queue, [])
  const sent: any[] = []
  const remove = addClient({ send: (s) => sent.push(JSON.parse(s)) })
  try {
    notePaste('term-q', 'phone-8', 'and the docs')
    appendFileSync(path, line(qop('enqueue', { content: 'and the docs' })))
    pollTranscripts()
    assert.deepEqual(
      getSession(id)!.queue.map((q) => [q.text, q.clientId]),
      [['and the docs', 'phone-8']],
    )
    assert.equal(getSession(id)!.queued, 1)
    assert.ok(sent.some((m) => m.t === 'session' && m.session.id === id && m.session.queue.length === 1))
    appendFileSync(path, line(qop('remove', { reason: 'absorbed_mid_turn', content: 'and the docs', commandUuid: 'src-d' })))
    pollTranscripts()
    // Claude has it, but it shows as queued until its event comes, so it never vanishes in between.
    assert.equal(getSession(id)!.queued, 1)
    // The step's lines are held up: 3 s on, the prompt shows from its queue entry, and then leaves the queue.
    const at = (f: (m: any) => boolean) => sent.findIndex(f)
    const isEvent = (m: any) => m.t === 'event' && m.sessionId === id && m.event.id === 'src-d'
    assert.equal(at(isEvent), -1)
    const realNow = Date.now
    Date.now = () => realNow() + 3500
    try {
      pollTranscripts()
    } finally {
      Date.now = realNow
    }
    assert.equal(sent[at(isEvent)]?.event.clientId, 'phone-8')
    assert.equal(getSession(id)!.queued, 0)
    assert.ok(at(isEvent) < at((m) => m.t === 'session' && m.session.id === id && m.session.queued === 0), 'the event comes before the queue empties')
    // An entry whose way out never shows: gone once the session has been idle a moment.
    appendFileSync(path, line(qop('enqueue', { content: 'lost in a new format' })))
    pollTranscripts()
    assert.equal(getSession(id)!.queued, 1)
    upsertSession(id, { state: 'idle', lastActivityAt: Date.now() - 5000 })
    pollTranscripts()
    assert.deepEqual(getSession(id)!.queue, [])
  } finally {
    remove()
  }
})

test('a phone send queued behind a "!" line (logged without text) shows in the session\'s queue and arrives with its send', async () => {
  const { addClient, upsertSession, ensureParsed, pollTranscripts, getSession, notePaste } = await import('../src/hub.ts')
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', '-tmp-blank')
  mkdirSync(dir, { recursive: true })
  const id = 'cccccccc-0000-4000-8000-000000000003'
  const path = join(dir, `${id}.jsonl`)
  const line = (e: object) => JSON.stringify(e) + '\n'
  // Stamped now, as Claude Code stamps an entry it writes as the phone's prompt goes in.
  const now = (e: object) => line({ ...e, timestamp: new Date().toISOString() })
  writeFileSync(path, line(user('b0', null, '<bash-input>python3 slow.py</bash-input>')))
  const r = upsertSession(id, { cwd: '/tmp/blank', transcriptPath: path, state: 'working', term: { id: 'term-b2', mac: 1, phone: 0 } })
  ensureParsed(r)
  const sent: any[] = []
  const remove = addClient({ send: (s) => sent.push(JSON.parse(s)) })
  try {
    notePaste('term-b2', 'pb-1', '[Hypernova test] Phone during bash, say fig.')
    appendFileSync(path, now(qop('enqueue')))
    pollTranscripts()
    assert.deepEqual(
      getSession(id)!.queue.map((q) => [q.text, q.clientId]),
      [['[Hypernova test] Phone during bash, say fig.', 'pb-1']],
    )
    // One typed on the Mac behind the same line: nothing to show for it, and the phone's keeps its name.
    appendFileSync(path, now(qop('enqueue')))
    pollTranscripts()
    assert.equal(getSession(id)!.queued, 1)
    appendFileSync(path, now(qop('dequeue')) + now(user('u1', 'b0', '[Hypernova test] Phone during bash, say fig.', { promptSource: 'queued' })))
    pollTranscripts()
    const mine = sent.filter((m) => m.t === 'event' && m.sessionId === id && m.event.id === 'u1')
    assert.deepEqual(
      mine.map((m) => m.event.clientId),
      ['pb-1'],
    )
    assert.deepEqual(getSession(id)!.queue, [])
    // The Mac's prompt never showed its way out: it goes once the session has been idle a moment.
    assert.equal(r.parse!.queue.length, 1)
    upsertSession(id, { state: 'idle', lastActivityAt: Date.now() - 5000 })
    pollTranscripts()
    assert.equal(r.parse!.queue.length, 0)
  } finally {
    remove()
  }
})

test('a long paste the phone queued claims its send, shows as its text, and arrives once', async () => {
  const { addClient, upsertSession, ensureParsed, pollTranscripts, getSession, notePaste } = await import('../src/hub.ts')
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', '-tmp-paste')
  mkdirSync(dir, { recursive: true })
  const id = 'cccccccc-0000-4000-8000-000000000002'
  const path = join(dir, `${id}.jsonl`)
  const line = (e: object) => JSON.stringify(e) + '\n'
  writeFileSync(path, line(user('u1', null, 'start a long step')))
  const r = upsertSession(id, { cwd: '/tmp/paste', transcriptPath: path, state: 'working', term: { id: 'term-l', mac: 1, phone: 0 } })
  ensureParsed(r)
  const sent: any[] = []
  const remove = addClient({ send: (s) => sent.push(JSON.parse(s)) })
  try {
    notePaste('term-l', 'long-1', SPEC)
    const logged = pasted(SPEC).trimEnd()
    appendFileSync(path, line(qop('enqueue', { content: logged })))
    pollTranscripts()
    assert.deepEqual(
      getSession(id)!.queue.map((q) => [q.text, q.clientId]),
      [[`${SPEC.slice(0, 299)}…`, 'long-1']],
    )
    // Claude takes it between two steps: the step's lines, then the queued prompt and its user entry.
    appendFileSync(
      path,
      line(qop('remove', { reason: 'absorbed_mid_turn', content: logged, commandUuid: 'src-l' })) +
        line(assistant('a1', 'u1', 'Still on it.')) +
        line(queued('q1', 'a1', 'src-l', `\n\n${pasted(SPEC)}`)) +
        line(user('src-l', 'q1', `\n\n${pasted(SPEC)}`)),
    )
    pollTranscripts()
    const mine = sent.filter((m) => m.t === 'event' && m.sessionId === id && m.event.id === 'src-l')
    assert.deepEqual(
      mine.map((m) => [m.event.text, m.event.clientId]),
      [[SPEC, 'long-1']],
    )
    assert.deepEqual(getSession(id)!.queue, [])
  } finally {
    remove()
  }
})

test('typed into a shared terminal while Claude works: prompts and "!" lines are queued, slash commands not, and a send not queued is forgotten', async () => {
  const { createServer } = await import('node:net')
  const { Frames, MSG, msg, metaPath, sockPath } = await import('../src/term-link.ts')
  const { scanTerms, typeInto } = await import('../src/terms.ts')
  const { claimPaste, claimRewritten } = await import('../src/hub.ts')
  const tid = 'fa4e0001aa'
  // A holder that says Claude Code queued every prompt but one (Claude was busy).
  let hello = () => {}
  const ready = new Promise<void>((r) => (hello = r))
  const conns = new Set<import('node:net').Socket>()
  const server = createServer((s) => {
    conns.add(s)
    const frames = new Frames((type, p) => {
      if (type !== MSG) return
      const m = JSON.parse(p.toString('utf8'))
      if (m.t === 'hello') {
        s.write(msg({ t: 'hello', v: 1, id: tid, caps: ['replace', 'mode', 'queued'], cols: 100, rows: 34, title: '', childPid: null, tty: 0, phone: 0, started: true }))
        hello()
      } else if (m.t === 'paste') s.write(msg({ t: 'pasted', id: m.id, ok: true, queued: m.text !== 'started a turn' }))
    })
    s.on('data', (b: Buffer) => frames.push(b))
  })
  await new Promise<void>((r) => server.listen(sockPath(tid), r))
  writeFileSync(metaPath(tid), JSON.stringify({ v: 1, id: tid, pid: process.pid, childPid: null, cwd: '/tmp/holder', args: [], origin: 'hypernova', sessionId: null, createdAt: Date.now(), terminal: { app: null }, title: '', tty: 0, phone: 0 }))
  try {
    scanTerms()
    await ready
    const send = async (text: string, clientId: string) => (await typeInto(tid, text, false, clientId)).queued
    // /cost opens its panel at once, even while Claude works.
    assert.equal(await send('/cost', 'cmd-1'), false)
    assert.equal(await send('!echo hi-from-bash', 'bash-1'), true)
    assert.equal(await send('and the tests', 'p-1'), true)
    assert.equal(await send('started a turn', 'p-2'), false)
    assert.equal(claimPaste(tid, '/cost'), null)
    assert.equal(claimPaste(tid, 'started a turn'), null)
    assert.deepEqual(claimPaste(tid, 'echo hi-from-bash'), { clientId: 'bash-1', bash: true, text: '!echo hi-from-bash' })
    // A queued send stays claimable a few seconds after the holder answered, and no longer.
    const realNow = Date.now
    Date.now = () => realNow() + 6000
    try {
      assert.equal(claimPaste(tid, 'and the tests'), null)
    } finally {
      Date.now = realNow
    }
    assert.deepEqual(claimPaste(tid, 'and the tests'), { clientId: 'p-1', bash: false, text: 'and the tests' })
    // The prompt that started a turn waits for its own entry, should a hook rewrite it; no command does.
    assert.deepEqual(claimRewritten(tid, Date.now()), { clientId: 'p-2', bash: false, text: 'started a turn' })
    assert.equal(claimRewritten(tid, Date.now()), null)
  } finally {
    for (const s of conns) s.destroy()
    await new Promise<void>((r) => server.close(() => r()))
    rmSync(metaPath(tid), { force: true })
    rmSync(sockPath(tid), { force: true })
    scanTerms()
  }
})

test('a queue entry claims the phone send with its text; a prompt typed on the Mac, or one forgotten, claims nothing', async () => {
  const { claimPaste, notePaste, forgetPaste } = await import('../src/hub.ts')
  notePaste('term-p', 'phone-9', SPEC)
  notePaste('term-p', 'phone-10', 'short one')
  notePaste('term-p', 'phone-13', '!echo hi-from-bash')
  forgetPaste('term-p', 'phone-10')
  assert.equal(claimPaste('term-p', 'short one'), null)
  assert.equal(claimPaste('term-p', 'typed on the Mac'), null)
  // The entry's text, its tags already off; line breaks don't count.
  assert.deepEqual(claimPaste('term-p', `${SPEC}\n`), { clientId: 'phone-9', bash: false, text: SPEC })
  // Claude Code queues a "!" line without its "!".
  assert.deepEqual(claimPaste('term-p', 'echo hi-from-bash'), { clientId: 'phone-13', bash: true, text: '!echo hi-from-bash' })
  assert.equal(claimPaste(null, 'anything'), null)
})

test('an entry logged without text claims the oldest send typed before it, never one typed after', async () => {
  const { claimPaste, notePaste } = await import('../src/hub.ts')
  notePaste('term-b', 'phone-30', '[Hypernova test] first')
  notePaste('term-b', 'phone-31', '[Hypernova test] second')
  // After both: a clock that ticks between them mustn't make the second look typed after this entry.
  const now = Date.now()
  // Read again from an old transcript: older than both sends.
  assert.equal(claimPaste('term-b', null, now - 60_000), null)
  assert.deepEqual(claimPaste('term-b', null, now), { clientId: 'phone-30', bash: false, text: '[Hypernova test] first' })
  assert.deepEqual(claimPaste('term-b', null, now), { clientId: 'phone-31', bash: false, text: '[Hypernova test] second' })
  assert.equal(claimPaste('term-b', null, now), null)
})

test('a prompt typed on the Mac as a turn ends, logged without text just before a phone send, never takes its name', async () => {
  const { claimPaste, notePaste, forgetPaste } = await import('../src/hub.ts')
  const iso = (ms: number) => new Date(ms).toISOString()
  const st = newParseState()
  st.claim = (content, ts) => claimPaste('term-c', content, ts)
  const now = Date.now()
  feed(st, user('u0', null, 'build it'), qop('enqueue', { timestamp: iso(now - 1500) }))
  // The phone's send is typed 1.5 s later; meanwhile the Mac's prompt starts the next turn, so
  // the phone's own entry is logged with its text.
  notePaste('term-c', 'phone-40', 'run the tests')
  forgetPaste('term-c', 'phone-40', 5000)
  assert.deepEqual(queueView(queueNow(st)), [])
  feed(st, qop('dequeue', { timestamp: iso(now - 1490) }), user('u1', 'u0', 'fix the sky', { timestamp: iso(now - 1480), promptSource: 'typed' }))
  assert.deepEqual(shape(st.events).at(-1), { id: 'u1', kind: 'user', text: 'fix the sky' })
  feed(st, qop('enqueue', { timestamp: iso(Date.now()), content: 'run the tests' }))
  assert.deepEqual(queueTexts(st), [['run the tests', 'phone-40']])
})

test('a prompt a hook rewrote on its way in (a spellcheck plugin) carries the phone send typed just before it; others claim nothing', async () => {
  const { claimPaste, claimRewritten, keepTyped, notePaste } = await import('../src/hub.ts')
  const iso = (ms: number) => new Date(ms).toISOString()
  const st = newParseState()
  st.claim = (content, ts) => claimPaste('term-r', content, ts)
  st.claimRewritten = (ts) => claimRewritten('term-r', ts)
  const photo = '@"/home/me/.local/share/hypernova/attachments/3a80dfb84087/photo.jpg"\n\n'
  // The owner's case: typed while Claude was idle as "clip board", logged as "clipboard".
  notePaste('term-r', 'phone-50', `${photo}should copy to clip board`)
  keepTyped('term-r', 'phone-50', 20_000)
  // A queue entry never takes a prompt that started a turn, even one with the same text.
  assert.equal(claimPaste('term-r', `${photo}should copy to clip board`), null)
  const t = Date.now()
  feed(st, user('u1', null, `${photo}should copy to clipboard`, { timestamp: iso(t), promptSource: 'typed', promptRewritten: true }))
  const names = (n: number) => st.events.slice(-n).map((e) => (e.kind === 'user' ? (e.clientId ?? null) : undefined))
  assert.deepEqual(names(1), ['phone-50'])
  // The same words sent again on purpose: two sends, two prompts, each its own name.
  notePaste('term-r', 'phone-51', 'fix teh sky')
  keepTyped('term-r', 'phone-51', 20_000)
  feed(st, user('u2', 'u1', 'fix the sky', { timestamp: iso(t + 1000), promptSource: 'typed', promptRewritten: true }))
  notePaste('term-r', 'phone-52', 'fix teh sky')
  keepTyped('term-r', 'phone-52', 20_000)
  feed(st, user('u3', 'u2', 'fix the sky', { timestamp: iso(t + 2000), promptSource: 'typed', promptRewritten: true }))
  assert.deepEqual(names(2), ['phone-51', 'phone-52'])
  // Rewritten but typed on the Mac (no send left), or not rewritten at all: nobody's.
  feed(st, user('u4', 'u3', 'and the tests', { timestamp: iso(t + 3000), promptSource: 'typed', promptRewritten: true }))
  notePaste('term-r', 'phone-53', 'and the docs')
  keepTyped('term-r', 'phone-53', 20_000)
  feed(st, user('u5', 'u4', 'and the docs', { timestamp: iso(t + 4000), promptSource: 'typed' }))
  assert.deepEqual(names(2), [null, null])
  // Never a send typed after the prompt was logged, nor one past its window.
  assert.equal(claimRewritten('term-r', t - 1), null)
  const realNow = Date.now
  Date.now = () => realNow() + 21_000
  try {
    assert.equal(claimRewritten('term-r', Date.now()), null)
  } finally {
    Date.now = realNow
  }
})

test('a task notification queued without text as a phone send is typed gives the send back to its own entry', async () => {
  const { claimPaste, notePaste, forgetPaste } = await import('../src/hub.ts')
  const iso = (ms: number) => new Date(ms).toISOString()
  const st = newParseState()
  st.claim = (content, ts) => claimPaste('term-d', content, ts)
  feed(st, user('u0', null, 'build it'))
  notePaste('term-d', 'phone-41', 'and update the docs')
  const t = Date.now()
  feed(st, qop('enqueue', { timestamp: iso(t) }), qop('dequeue', { timestamp: iso(t + 10) }), user('n1', 'u0', '<task-notification>done</task-notification>', { timestamp: iso(t + 20), promptSource: 'system' }))
  forgetPaste('term-d', 'phone-41', 5000)
  feed(st, qop('enqueue', { timestamp: iso(t + 300), content: 'and update the docs' }))
  // Shown once, as the phone's; the notification's placeholder is nobody's.
  assert.deepEqual(
    queueView(queueNow(st)).map((q) => [q.text, q.clientId]),
    [['and update the docs', 'phone-41']],
  )
  feed(st, qop('remove', { timestamp: iso(t + 5000), reason: 'absorbed_mid_turn', content: 'and update the docs', commandUuid: 'src-d' }), queued('q1', 'n1', 'src-d', 'and update the docs'))
  assert.deepEqual(shape(st.events).at(-1), { id: 'src-d', kind: 'user', text: 'and update the docs', clientId: 'phone-41' })
  assert.deepEqual(queueView(queueNow(st)), [])
})

test('UserPromptSubmit while a tool runs (a prompt being queued) leaves the activity alone', async () => {
  const { upsertSession, ensureParsed, startTool, getSession, setState } = await import('../src/hub.ts')
  const { handleHook } = await import('../src/hooks.ts')
  const id = 'dddddddd-0000-4000-8000-000000000001'
  const r = upsertSession(id, { cwd: '/tmp/hooks', transcriptPath: join(scratch, 'none.jsonl'), origin: 'terminal' })
  ensureParsed(r)
  startTool(id, 'tool-1', 'Read', { file_path: '/tmp/hooks/spec.md' })
  setState(id, 'working', 'Read: hooks/spec.md')
  const hook = { session_id: id, hook_event_name: 'UserPromptSubmit', cwd: '/tmp/hooks', prompt: 'and the tests' }
  await handleHook(hook, {} as never, {} as never)
  assert.equal(getSession(id)!.activity, 'Read: hooks/spec.md')
  // A prompt that starts a turn is Claude thinking.
  setState(id, 'idle')
  await handleHook(hook, {} as never, {} as never)
  assert.equal(getSession(id)!.activity, 'Thinking')
})

// ── Titles ───────────────────────────────────────────────────────────────

// Fake keys, built from pieces so nothing in this file looks like a real one.
const FAKE = {
  telegram: '7123456789:' + 'AAH'.repeat(4) + 'fakeFAKEfake' + '0123456789_-x',
  anthropic: 'sk-' + 'ant-api03-' + 'notAkey0'.repeat(4),
  github: 'ghp_' + 'n0tAk3y'.repeat(6),
  githubPat: 'github_' + 'pat_' + '11AAAA0000_' + 'n0tAk3y'.repeat(4),
  slack: 'xox' + 'b-' + '1234567890-0987654321-' + 'n0tAk3y',
  aws: 'AKIA' + 'N0TAREALKEY12345',
  sha: 'deadbeef0'.repeat(4) + 'cafe',
  base64: Buffer.from('test only, not a real key: 0123456789').toString('base64'),
}

test('History titles (hub discovery) follow the same rule', async () => {
  const { discover, getSession, ensureParsed } = await import('../src/hub.ts')
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', '-tmp-demo')
  mkdirSync(dir, { recursive: true })
  const write = (id: string, entries: object[]) => writeFileSync(join(dir, `${id}.jsonl`), entries.map((e) => JSON.stringify(e)).join('\n') + '\n')
  write('aaaaaaaa-0000-4000-8000-000000000001', [user('r1', null, builtIn('/effort', 'high')), user('u1', 'r1', 'tune the corona')])
  write('aaaaaaaa-0000-4000-8000-000000000002', [user('r1', null, builtIn('/effort', 'high')), user('r2', 'r1', builtIn('/model', 'opus'))])
  // The AI's title comes after the first prompt; a /rename is followed by the AI's title again.
  const aiTitle = { type: 'ai-title', aiTitle: 'Warmer sun', sessionId: 'x' }
  write('aaaaaaaa-0000-4000-8000-000000000003', [user('u1', null, 'make the sun warmer'), aiTitle])
  write('aaaaaaaa-0000-4000-8000-000000000004', [user('u1', null, 'make the sun warmer'), aiTitle, { type: 'custom-title', customTitle: 'sun-01', sessionId: 'x' }, aiTitle])
  discover()
  const one = getSession('aaaaaaaa-0000-4000-8000-000000000001')!
  const two = getSession('aaaaaaaa-0000-4000-8000-000000000002')!
  assert.equal(one.title, 'tune the corona')
  assert.equal(two.title, '/effort high')
  assert.equal(getSession('aaaaaaaa-0000-4000-8000-000000000003')!.title, 'Warmer sun')
  assert.equal(getSession('aaaaaaaa-0000-4000-8000-000000000004')!.title, 'sun-01')
  // Opening the session reads the whole transcript and keeps the same title.
  ensureParsed(one)
  ensureParsed(two)
  assert.equal(getSession(one.id)!.title, 'tune the corona')
  assert.equal(getSession(two.id)!.title, '/effort high')
})

test('History and open sessions mask keys in titles too', async () => {
  const { discover, getSession, ensureParsed } = await import('../src/hub.ts')
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', '-tmp-demo')
  mkdirSync(dir, { recursive: true })
  const id = 'aaaaaaaa-0000-4000-8000-000000000005'
  writeFileSync(join(dir, `${id}.jsonl`), [user('r1', null, skill('/telegram:configure', FAKE.telegram))].map((e) => JSON.stringify(e)).join('\n') + '\n')
  discover()
  assert.equal(getSession(id)!.title, '/telegram:configure •••')
  ensureParsed(getSession(id)!)
  assert.equal(getSession(id)!.title, '/telegram:configure •••')
})

test('a command that turns out to be a skill is sent to the phone again', async () => {
  const { addClient, upsertSession, ensureParsed, pollTranscripts } = await import('../src/hub.ts')
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', '-tmp-live')
  mkdirSync(dir, { recursive: true })
  const id = 'bbbbbbbb-0000-4000-8000-000000000001'
  const path = join(dir, `${id}.jsonl`)
  const line = (e: object) => JSON.stringify(e) + '\n'
  writeFileSync(path, line(user('r1', null, skill('/hyper-cosmos', 'make a page'))))
  const r = upsertSession(id, { cwd: '/tmp/live', transcriptPath: path, state: 'working' })
  ensureParsed(r)
  const sent: any[] = []
  const remove = addClient({ send: (s) => sent.push(JSON.parse(s)) })
  try {
    appendFileSync(path, line(user('b1', 'r1', [{ type: 'text', text: 'Base directory for this skill: /tmp/hc\n\nBody.' }], { isMeta: true })))
    pollTranscripts()
    const ev = sent.find((m) => m.t === 'event' && m.sessionId === id && m.event.id === 'r1')
    assert.ok(ev, 'the command event was sent again')
    assert.deepEqual(ev.event.command, { name: '/hyper-cosmos', args: 'make a page', kind: 'skill' })
    // Nothing is sent again on the next look.
    sent.length = 0
    pollTranscripts()
    assert.equal(sent.filter((m) => m.t === 'event' && m.sessionId === id).length, 0)
  } finally {
    remove()
  }
})

test("only Claude Code's settings-like commands are local; its prompt-type built-ins are prompts", async () => {
  const { isBuiltinCommand } = await import('../src/commands.ts')
  assert.equal(typedCommand('/effort high', isBuiltinCommand)?.kind, 'local')
  assert.equal(typedCommand('/init', isBuiltinCommand)?.kind, 'prompt')
  assert.equal(typedCommand('/code-review', isBuiltinCommand)?.kind, 'prompt')
})
