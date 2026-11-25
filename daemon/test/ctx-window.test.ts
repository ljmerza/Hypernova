// The context figure (CTX) from the window Claude Code reports (docs/DECISIONS.md, "CTX from the window Claude Code
// reports"): the session strip (/usage) and Home's card (the record's contextPct) show the same steady number for a
// session, whatever the age of its status line and however long its transcript. Fixtures are written by hand.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, utimesSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { randomUUID } from 'node:crypto'

// Scratch state, never the owner's.
const scratch = mkdtempSync(join(realpathSync(tmpdir()), 'hypernova-ctx-'))
process.env.HOME = join(scratch, 'home')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HYPERNOVA_BOOTED_AT = String(Date.now() - 24 * 3600_000)
mkdirSync(process.env.HOME, { recursive: true })
after(() => rmSync(scratch, { recursive: true, force: true }))

const su: Record<string, any> = await import('../src/session-usage.ts')
const { sessionUsage } = su
const { handleMessage } = await import('../src/runner/stream.ts')
const { getSession, upsertSession } = await import('../src/hub.ts')
const { ownView, patchIn } = await import('../src/own-names.ts')
type Turn = import('../src/runner/stream.ts').Turn
type RunnerHost = import('../src/runner/contract.ts').RunnerHost

const projectDir = join(scratch, 'claude', 'projects', 'ctx')
mkdirSync(projectDir, { recursive: true })
const statusDir = join(scratch, 'support', 'statusline')
mkdirSync(statusDir, { recursive: true })

const reply = (sid: string, msgId: string, model: string, usage: object) => ({
  type: 'assistant', uuid: randomUUID(), sessionId: sid, isSidechain: false, timestamp: new Date().toISOString(),
  message: { id: msgId, type: 'message', role: 'assistant', model, content: [{ type: 'text', text: 'ok' }], usage },
})
const prompt = (sid: string, text: string) => ({ type: 'user', uuid: randomUUID(), sessionId: sid, isSidechain: false, message: { role: 'user', content: text } })
const lines = (...o: object[]) => o.map((x) => JSON.stringify(x)).join('\n') + '\n'

function session(model: string, used: number): { sid: string; path: string } {
  const sid = randomUUID()
  const path = join(projectDir, `${sid}.jsonl`)
  writeFileSync(path, lines(prompt(sid, 'go'), reply(sid, 'm1', model, { input_tokens: 5, cache_read_input_tokens: used - 5, output_tokens: 7 })))
  return { sid, path }
}
function statusLine(sid: string, model: string, window: number, ageMs = 0): void {
  const file = join(statusDir, `${sid}.json`)
  writeFileSync(file, JSON.stringify({ session_id: sid, model: { id: model, display_name: 'Some model' }, context_window: { context_window_size: window } }))
  if (ageMs > 0) {
    const t = (Date.now() - ageMs) / 1000
    utimesSync(file, t, t)
  }
}
const ask = (s: { sid: string; path: string }, model: string | null = null) =>
  sessionUsage({ id: s.sid, transcriptPath: s.path, providerId: 'anthropic', model })

// Before any other call: the first look learns from every status line in the folder, not only the asked session's.
test('a window is learned from any session’s status line, even one never asked about', () => {
  const other = randomUUID()
  statusLine(other, 'claude-opus-9-9', 1_000_000)
  const s = session('claude-opus-9-9', 150_000)
  const u = ask(s)
  assert.deepEqual(u.windowTokens, { consumed: 150_000, bucket: 1_000_000, percentUsed: 15, precise: false })
  // Remembered in a small file under the support folder, so a restart keeps it.
  const file = join(scratch, 'support', 'context-windows.json')
  assert.ok(existsSync(file), 'the learned windows are kept on disk')
  assert.match(readFileSync(file, 'utf8'), /claude-opus-9-9/)
})

test('a Fable 5.2 session at 150k reads 15% with its status line missing or stale, never 75%', () => {
  const s = session('claude-fable-5-2', 150_000)
  assert.deepEqual(ask(s).windowTokens, { consumed: 150_000, bucket: 1_000_000, percentUsed: 15, precise: false })
  statusLine(s.sid, 'claude-fable-5-2', 1_000_000, 7 * 3600_000)
  assert.deepEqual(ask(s).windowTokens, { consumed: 150_000, bucket: 1_000_000, percentUsed: 15, precise: false })
  // Its name is known now; its price isn't, so its cost stays unpriced as before.
  const u = ask(s)
  assert.equal(u.modelCaption, 'Fable 5.2')
  assert.equal(u.dollars, null)
  assert.equal(su.callCost('claude-fable-5-2', { input_tokens: 1000 }), null)
})

test('a learned window is used for another session of the same model; the session’s own fresh status line still wins', () => {
  const a = session('claude-sonnet-9-9', 100_000)
  statusLine(a.sid, 'claude-sonnet-9-9', 1_000_000)
  assert.deepEqual(ask(a).windowTokens, { consumed: 100_000, bucket: 1_000_000, percentUsed: 10, precise: true })
  const b = session('claude-sonnet-9-9', 150_000)
  assert.deepEqual(ask(b).windowTokens, { consumed: 150_000, bucket: 1_000_000, percentUsed: 15, precise: false })
  statusLine(b.sid, 'claude-sonnet-9-9', 500_000)
  assert.deepEqual(ask(b).windowTokens, { consumed: 150_000, bucket: 500_000, percentUsed: 30, precise: true })
})

/** One SDK assistant message through the runner's stream, with the daemon's own records behind it. */
function sdkReply(id: string, model: string, used: number): void {
  const host = {
    upsertSession: (sid: string, patch: Record<string, unknown>) => void upsertSession(sid, patchIn(patch) as never),
    getSession: (sid: string) => ownView(getSession(sid)),
    sessionHealthy: () => {},
    feedAssistantBlock: () => {},
    emitEvent: () => {},
    setState: () => {},
    trimText: (text: string) => text,
    contextPct: (sid: string, m: string | null, n: number) => su.sdkContextPct?.(sid, m, n),
  } as unknown as RunnerHost
  const t = { id, p: { events: [], byId: new Map() }, scripts: new Map(), askedAt: 0 } as unknown as Turn
  handleMessage(host, t, { type: 'assistant', message: { id: 'm1', model, content: [{ type: 'text', text: 'ok' }], usage: { input_tokens: 5, cache_read_input_tokens: used - 5, output_tokens: 7 } } })
}

test('an SDK-run Opus 5.5 session at 300k reads 30% on Home, the same as its strip', () => {
  const s = session('claude-opus-5-5', 300_000)
  upsertSession(s.sid, { workFolder: scratch, startedIn: 'this_app', llm: 'claude-opus-5-5', transcriptPath: s.path } as never)
  sdkReply(s.sid, 'claude-opus-5-5', 300_000)
  assert.equal(getSession(s.sid)?.contextUsedPercent, 30)
  assert.equal(ask(s, 'claude-opus-5-5').windowTokens?.percentUsed, 30)
})

test('Home’s record and the session’s usage agree for a learned window and for Fable 5.2', () => {
  for (const [model, used] of [['claude-opus-5-5', 150_000], ['claude-sonnet-9-9', 150_000],['claude-fable-5-2', 150_000], ['claude-haiku-4-5-20251001', 50_000]] as const) {
    const s = session(model, used)
    upsertSession(s.sid, { workFolder: scratch, startedIn: 'this_app', llm: model, transcriptPath: s.path } as never)
    sdkReply(s.sid, model, used)
    assert.equal(getSession(s.sid)?.contextUsedPercent, ask(s, model).windowTokens?.percentUsed, model)
  }
})

test('the first look at a transcript over 8 MB gives its last reply’s figure, and the totals count each reply once', () => {
  const sid = randomUUID()
  const path = join(projectDir, `${sid}.jsonl`)
  const early = { input_tokens: 1000, output_tokens: 10 }
  const late = { input_tokens: 5, cache_read_input_tokens: 149_995, output_tokens: 20 }
  writeFileSync(path, lines(prompt(sid, 'go'), reply(sid, 'm1', 'claude-opus-5-5', early)))
  const filler = lines(prompt(sid, 'x'.repeat(100_000)))
  for (let i = 0; i < 100; i++) appendFileSync(path, filler) // about 10 MB
  appendFileSync(path, lines(reply(sid, 'm2', 'claude-opus-5-5', late)))
  const s = { sid, path }
  const first = ask(s)
  assert.equal(first.windowTokens?.consumed, 150_000, 'the first look is the last reply’s, not an early one’s')
  let u = first
  for (let i = 0; i < 5; i++) u = ask(s)
  assert.equal(u.windowTokens?.consumed, 150_000)
  assert.deepEqual(u.units, { promptUnits: 1005, replyUnits: 30, reusedUnits: 149_995, storedUnits: 0 })
})
