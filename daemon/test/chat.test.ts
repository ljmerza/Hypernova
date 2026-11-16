// Modified by Leonardo Merza, 2026. See NOTICE.
// The chat's own calls: a session's usage (tokens, cost, the context window), Claude's to-do list,
// and "Rewind to here" (docs/PROTOCOL.md, "Session usage, the to-do list and Rewind", "Rewind"). Fixtures are written by hand
// in the shapes Claude Code records; none is copied from a real transcript.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { randomUUID } from 'node:crypto'

// Scratch state, never the owner's; a real path (no /var → /private/var link), as the SDK names
// a project's folder after the real one.
const scratch = mkdtempSync(join(realpathSync(tmpdir()), 'hypernova-chat-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
// A machine that's been up for a day, whatever this one's real uptime: a real pid with a start time a minute old is only
// looked at by the code under test if the machine booted before that, and reboot.ts skips it otherwise.
process.env.HYPERNOVA_BOOTED_AT = String(Date.now() - 24 * 3600_000)
after(() => rmSync(scratch, { recursive: true, force: true }))

const { callCost, contextWindow, modelInfo, sessionUsage } = await import('../src/session-usage.ts')
const { rewindTo, RewindError } = await import('../src/rewind.ts')
const { addClient, applyAgentList, discover, emitEvent, ensureParsed, getSession, listSessions, pendingApprovals, pollRegistry, requestApproval, setState, upsertSession, view } = await import('../src/hub.ts')
const { getManaged, saveManaged, settings } = await import('../src/store.ts')
const { replacedOf, replacedSessions, wentOn } = await import('../src/rewound.ts')
const { linkOf, addLink } = await import('../src/switch-book.ts')
const { projectSlug } = await import('../src/util.ts')
type Ev = import('../src/normalize.ts').Ev

const cwd = join(scratch, 'repo')
mkdirSync(cwd, { recursive: true })
const projectDir = join(scratch, 'claude', 'projects', projectSlug(cwd))
mkdirSync(projectDir, { recursive: true })

let tick = 0
const at = () => new Date(Date.parse('2026-10-16T08:00:00Z') + tick++ * 1000).toISOString()
const base = (sid: string, uuid: string, parentUuid: string | null) => ({ uuid, parentUuid, timestamp: at(), sessionId: sid, cwd, isSidechain: false, userType: 'external', version: '2.1.301' })
const prompt = (sid: string, uuid: string, parent: string | null, text: string) => ({ ...base(sid, uuid, parent), type: 'user', message: { role: 'user', content: text } })
const reply = (sid: string, uuid: string, parent: string | null, msgId: string, text: string, usage: object, model = 'claude-opus-5-5') => ({
  ...base(sid, uuid, parent),
  type: 'assistant',
  message: { id: msgId, type: 'message', role: 'assistant', model, content: [{ type: 'text', text }], usage },
})
const lines = (...o: object[]) => o.map((x) => JSON.stringify(x)).join('\n') + '\n'

// ── Prices and windows ───────────────────────────────────────────────────
test('knows the models by name, version and window', () => {
  assert.equal(modelInfo('claude-opus-5-5')?.name, 'Opus 5.5')
  assert.equal(modelInfo('claude-opus-4-5-20251101')?.name, 'Opus 4.5')
  assert.equal(modelInfo('claude-opus-4-20250514')?.name, 'Opus 4')
  assert.equal(modelInfo('claude-sonnet-4-5-20250929')?.name, 'Sonnet 4.5')
  assert.equal(modelInfo('claude-haiku-4-5-20251001')?.name, 'Haiku 4.5')
  assert.equal(modelInfo('openai/gpt-5'), null)
  assert.equal(contextWindow('claude-sonnet-4-5-20250929', 50_000, null), 200_000)
  assert.equal(contextWindow('claude-sonnet-4-5-20250929', 50_000, 'sonnet[1m]'), 1_000_000)
  // A prompt bigger than the usual window can only have been in the big one.
  assert.equal(contextWindow('claude-sonnet-4-5-20250929', 250_000, null), 1_000_000)
  assert.equal(contextWindow('claude-opus-5-5', 10, null), 1_000_000)
})

test('prices a call at list prices, cache writes by how long they last', () => {
  // Opus 5.5: $4 in, $20 out, $5 / $8 cache writes, $0.20 cache reads, per million.
  const c = callCost('claude-opus-5-5', { input_tokens: 1_000_000, output_tokens: 100_000, cache_read_input_tokens: 1_000_000, cache_creation_input_tokens: 300_000, cache_creation: { ephemeral_5m_input_tokens: 200_000, ephemeral_1h_input_tokens: 100_000 } })
  assert.equal(c!.toFixed(4), (4 + 2 + 0.2 + 1 + 0.8).toFixed(4))
  assert.equal(callCost('some-other-model', { input_tokens: 5 }), null)
})

// ── A session's usage ────────────────────────────────────────────────────
test('adds up a session and its agents, each message once, and the context of the last reply', () => {
  const sid = randomUUID()
  const path = join(projectDir, `${sid}.jsonl`)
  const u1 = { input_tokens: 10, output_tokens: 100, cache_read_input_tokens: 20_000, cache_creation_input_tokens: 5_000 }
  writeFileSync(
    path,
    lines(
      prompt(sid, 'p1', null, 'Fix the bug'),
      // One message, logged once per content block with its usage repeated (output grows).
      reply(sid, 'a1', 'p1', 'msg_1', 'Looking.', { ...u1, output_tokens: 50 }),
      reply(sid, 'a2', 'a1', 'msg_1', 'Found it.', u1),
      reply(sid, 'a3', 'a2', 'msg_2', 'Done.', { input_tokens: 5, output_tokens: 10, cache_read_input_tokens: 30_000, cache_creation_input_tokens: 0 }),
    ),
  )
  const agentDir = join(projectDir, sid, 'subagents')
  mkdirSync(agentDir, { recursive: true })
  writeFileSync(join(agentDir, 'agent-a0123456789abcdef.jsonl'), lines({ ...reply(sid, 'g1', null, 'msg_g', 'Agent done.', { input_tokens: 1000, output_tokens: 1000 }, 'claude-haiku-4-5-20251001'), isSidechain: true }))
  const rec = { id: sid, transcriptPath: path, providerId: 'anthropic', model: null }
  const u = sessionUsage(rec)
  assert.deepEqual(u.tokens, { input: 10 + 5 + 1000, output: 100 + 10 + 1000, cacheRead: 50_000, cacheWrite: 5_000 })
  assert.equal(u.agentTokens, 2000)
  assert.equal(u.model, 'claude-opus-5-5')
  assert.equal(u.modelName, 'Opus 5.5')
  assert.deepEqual(u.context, { used: 30_005, window: 1_000_000, pct: 3, exact: false })
  assert.equal(u.costExact, false)
  const want = callCost('claude-opus-5-5', u1)! + callCost('claude-opus-5-5', { input_tokens: 5, output_tokens: 10, cache_read_input_tokens: 30_000 })! + callCost('claude-haiku-4-5-20251001', { input_tokens: 1000, output_tokens: 1000 })!
  assert.equal(u.costUsd, Math.round(want * 10000) / 10000)

  // Only what was added is read next time; a compaction empties the context until the next reply.
  appendFileSync(path, lines({ ...base(sid, 'c1', 'a3'), type: 'system', subtype: 'compact_boundary', content: 'Conversation compacted' }))
  assert.equal(sessionUsage(rec).context, null)
  appendFileSync(path, lines(reply(sid, 'a4', 'c1', 'msg_3', 'Back.', { input_tokens: 3, output_tokens: 3, cache_read_input_tokens: 9_000 })))
  assert.equal(sessionUsage(rec).context?.used, 9_003)

  // Claude Code's status line, when it has one for this session, knows the window and the cost.
  mkdirSync(join(scratch, 'support', 'statusline'), { recursive: true })
  writeFileSync(join(scratch, 'support', 'statusline', `${sid}.json`), JSON.stringify({ session_id: sid, model: { id: 'claude-opus-5-5', display_name: 'Opus 5.5' }, cost: { total_cost_usd: 1.25 }, context_window: { context_window_size: 200_000 } }))
  const s = sessionUsage(rec)
  assert.deepEqual([s.costUsd, s.costExact, s.context?.window, s.context?.exact], [1.25, true, 200_000, true])
})

test('a fork does not count its parent’s spend, but its context is the conversation’s', () => {
  const sid = randomUUID()
  const path = join(projectDir, `${sid}.jsonl`)
  writeFileSync(path, lines({ ...reply(sid, 'a1', null, 'msg_old', 'Old.', { input_tokens: 100, output_tokens: 100, cache_read_input_tokens: 40_000 }), forkedFrom: { sessionId: 'x', messageUuid: 'y' } }))
  const u = sessionUsage({ id: sid, transcriptPath: path, providerId: 'anthropic', model: null })
  assert.equal(u.tokens.input + u.tokens.output + u.tokens.cacheRead, 0)
  assert.equal(u.context?.used, 40_100)
})

// ── Rewind: the copy replaces the original, whatever ran it ──────────────
/** A conversation of [n] exchanges, on record as Claude Code wrote it; the prompts' ids. */
function conversation(title: string, n = 2, patch: Parameters<typeof upsertSession>[1] = {}) {
  const sid = randomUUID()
  const path = join(projectDir, `${sid}.jsonl`)
  const prompts: string[] = []
  const out: object[] = [{ type: 'custom-title', customTitle: title, sessionId: sid }]
  let parent: string | null = null
  for (let i = 0; i < n; i++) {
    const [p, a] = [randomUUID(), randomUUID()]
    out.push(prompt(sid, p, parent, `Task ${i + 1}`), reply(sid, a, p, `msg_${a}`, `Answer ${i + 1}.`, { input_tokens: 1, output_tokens: 1 }))
    prompts.push(p)
    parent = a
  }
  writeFileSync(path, lines(...out))
  upsertSession(sid, { cwd, transcriptPath: path, title, state: 'idle', ...patch })
  ensureParsed(getSession(sid)!)
  return { sid, path, prompts, rec: getSession(sid)! }
}

/** Stops that only say what they were asked to do. */
function fakeStops(o: { term?: boolean; job?: { ok: boolean; said: string } } = {}) {
  const calls: string[] = []
  return {
    calls,
    stops: {
      endTerm: async (id: string) => (calls.push(`term ${id}`), o.term ?? true),
      stopJob: async (job: string) => (calls.push(`job ${job}`), o.job ?? { ok: true, said: '' }),
      interrupt: async (id: string) => void calls.push(`interrupt ${id}`),
    },
  }
}

test('a rewind stops a claude agents job; its list and its dying process don’t bring it back, a new claude does', async () => {
  const { sid, prompts, rec } = conversation('A job', 2, { state: 'working', origin: 'terminal', term: { id: 't-attach', mac: 0, phone: 1 }, pid: process.pid })
  settings.claudeAgents = true
  const registry = join(scratch, 'claude', 'sessions')
  mkdirSync(registry, { recursive: true })
  const entry = join(registry, `${process.pid}.json`)
  try {
    applyAgentList([{ id: 'job-1', sessionId: sid, cwd, state: 'working' }])
    const f = fakeStops()
    const r = await rewindTo(rec, prompts[1]!, true, f.stops)
    // The holder first: it only watched, and would hold the job open.
    assert.deepEqual(f.calls, ['term t-attach', 'job job-1'])
    assert.equal(r.originalStays, null)
    assert.equal(getSession(sid), undefined)
    // `claude agents --all` lists a stopped job for good.
    applyAgentList([{ id: 'job-1', sessionId: sid, cwd, state: 'done' }])
    assert.equal(getSession(sid), undefined)
    // The claude it stopped, still on its way out.
    writeFileSync(entry, JSON.stringify({ pid: process.pid, sessionId: sid, cwd, kind: 'interactive', status: 'busy', startedAt: Date.now() - 60_000, updatedAt: Date.now() }))
    pollRegistry()
    assert.equal(getSession(sid), undefined)
    // `claude --resume` by hand: another claude, started since. It's an ordinary session again.
    rmSync(entry)
    writeFileSync(join(registry, `${process.ppid}.json`), JSON.stringify({ pid: process.ppid, sessionId: sid, cwd, kind: 'interactive', status: 'busy', startedAt: Date.now() + 1000, updatedAt: Date.now() }))
    pollRegistry()
    assert.equal(getSession(sid)?.state, 'working')
    assert.equal(replacedOf(sid), null)
    assert.equal(wentOn(sid), sid)
  } finally {
    settings.claudeAgents = false
    rmSync(join(registry, `${process.ppid}.json`), { force: true })
    rmSync(entry, { force: true })
    upsertSession(sid, { pid: null, state: 'ended' })
    applyAgentList([])
  }
})

test('rewinding twice: the title never changes, each original goes, and the first id follows to the last', async () => {
  const a = conversation('Old one (rewound)', 3)
  const first = await rewindTo(a.rec, a.prompts[2]!, true, fakeStops().stops)
  assert.equal(first.session.title, 'Old one (rewound)', 'exactly as it was: not made worse, not rewritten')
  const b = getSession(first.session.id)!
  const inB = ensureParsed(b).events.filter((e) => e.kind === 'user').map((e) => e.id)
  assert.equal(inB.length, 2)
  const second = await rewindTo(b, inB[1]!, true, fakeStops().stops)
  assert.equal(second.session.title, 'Old one (rewound)')
  assert.equal(second.text, 'Task 2')
  assert.deepEqual(ensureParsed(getSession(second.session.id)!).events.filter((e) => e.kind === 'user').map((e) => (e.kind === 'user' ? e.text : '')), ['Task 1'])
  assert.equal(getSession(a.sid), undefined)
  assert.equal(getSession(b.id), undefined)
  assert.equal(getSession(second.session.id)?.state, 'idle')
  assert.equal(wentOn(a.sid), second.session.id)
  assert.equal(replacedSessions()[a.sid], second.session.id)
})
