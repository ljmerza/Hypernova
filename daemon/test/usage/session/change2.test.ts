/** CHANGE-2: Fable 5.2, learned windows, `contextOf`, and the first look at a long transcript. */
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { turnCost, contextSize, llmInfo } from '../../../src/usage/session/prices.ts'
import { openSessionUsage } from '../../../src/usage/session/session.ts'
import type { SessionRef } from '../../../src/usage/session/contract.ts'
import { append, replyLine, compaction, fakeHost, layout, prompt, setMtime, writeStatus } from './helpers.ts'

const MB = 1024 * 1024
const HOUR = 3600_000

/** A status line file `<folder>/<id>.json` for `model` with `window`, modified at `mtimeMs` (default now). */
function status(folder: string, id: string, model: string, window: number, mtimeMs?: number): string {
  return writeStatus(folder, id, { session_id: id, model: { id: model, display_name: 'X' }, context_window: { context_window_size: window } }, mtimeMs)
}

/** A session `id` in `l`'s project folder whose only reply is `model` with prompt `used`. */
function session(l: ReturnType<typeof layout>, id: string, model: string, used: number, asked: string | null = null): SessionRef {
  const transcript = path.join(l.project, id + '.jsonl')
  fs.writeFileSync(transcript, prompt() + replyLine('m_' + id, model, { input_tokens: used }))
  return { id, transcriptPath: transcript, providerId: 'anthropic', model: asked }
}

/** A strip's `windowTokens` as a `contextOf` figure, to compare the two. */
function ctx(c: { bucket: number; percentUsed: number; precise: boolean } | null | undefined) {
  return c ? { window: c.bucket, pct: c.percentUsed, exact: c.precise } : null
}

// 1. The table.

test('change 2, table: Fable 5.2 has a name, a window and a price', () => {
  const info = llmInfo('claude-fable-5-2')
  assert.equal(info?.name, 'Fable 5.2')
  assert.equal(info?.window, 1_000_000)
  assert.deepEqual(info?.price, { input: 8, output: 40, write5m: 10, write1h: 16, read: 0.2, search: 0.01 })
  assert.equal(llmInfo('claude-fable-5-1')?.name, 'Fable 5.1')
  assert.equal(llmInfo('claude-fable-5')?.name, 'Fable 5')
  assert.equal(contextSize('claude-fable-5-2', 150_000, null), 1_000_000)
  assert.equal(turnCost('claude-fable-5-2', { input_tokens: 1_000_000 }), 8)
})

test('Opus 5.6 and Sonnet 5.6 have their own rows', () => {
  for (const [id, name, input, output, read] of [['claude-opus-5-6', 'Opus 5.6', 4, 20, 0.2], ['claude-sonnet-5-6', 'Sonnet 5.6', 2, 10, 0.1]] as const) {
    const info = llmInfo(`${id}-20261221`)
    assert.equal(info?.name, name)
    assert.equal(info?.window, 1_000_000)
    assert.deepEqual([info?.price?.input, info?.price?.output, info?.price?.read], [input, output, read])
  }
})

test('a model newer than the table has the big window and no price; an older or unknown one the usual window', () => {
  for (const id of ['claude-opus-5-7', 'claude-sonnet-6', 'claude-haiku-12-1']) {
    assert.equal(contextSize(id, 150_000, null), 1_000_000, id)
    assert.equal(turnCost(id, { input_tokens: 1000 }), null, id)
  }
  for (const id of ['claude-opus-4-9', 'claude-x-1', 'gpt-5', null]) assert.equal(contextSize(id, 150_000, null), 200_000, String(id))
})

test('change 2, table: a Fable 5.2 session on the subscription, priced', (t) => {
  const l = layout(t)
  append(l.transcript, prompt() + replyLine('m1', 'claude-fable-5-2', { input_tokens: 150_000, output_tokens: 10 }))
  const r = openSessionUsage(fakeHost(l.statusFolder)).sessionUsage(l.rec)
  assert.equal(r.llm, 'claude-fable-5-2')
  assert.equal(r.modelCaption, 'Fable 5.2')
  assert.equal(r.dollars, 1.2004)
  assert.equal(r.preciseCost, false)
  assert.deepEqual(r.windowTokens, { consumed: 150_000, bucket: 1_000_000, percentUsed: 15, precise: false })
})

// 2, 3. Learning.

test('change 2, learning: another session\'s status line, never asked about, gives the window', (t) => {
  const l = layout(t)
  status(l.statusFolder, 'OTHER', 'claude-x-1', 1_000_000)
  const s = session(l, 'S', 'claude-x-1', 150_000)
  const r = openSessionUsage(fakeHost(l.statusFolder)).sessionUsage(s)
  assert.deepEqual(r.windowTokens, { consumed: 150_000, bucket: 1_000_000, percentUsed: 15, precise: false })
})

test('change 2, learning: session A\'s own status line serves session B of the same model', (t) => {
  const l = layout(t)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const b = session(l, 'B', 'claude-x-1', 150_000)
  // First call: the folder pass happens, nothing to learn yet.
  assert.equal(u.sessionUsage(b).windowTokens?.bucket, 200_000)
  // A's status line appears; no folder pass is due, but asking about A learns from it at once.
  const a = session(l, 'A', 'claude-x-1', 100_000)
  status(l.statusFolder, 'A', 'claude-x-1', 1_000_000)
  assert.deepEqual(ctx(u.sessionUsage(a).windowTokens), { window: 1_000_000, pct: 10, exact: true })
  assert.deepEqual(ctx(u.sessionUsage(b).windowTokens), { window: 1_000_000, pct: 15, exact: false })
})

// 4. The window rule table.

test('change 2, the window rule: every row of the table', (t) => {
  const now = Date.now()
  type Row = { learned: Array<[string, number]>; model: string; used: number; asked: string | null; own: null | { model: string; window: number; ageMs: number }; want: [number, number, boolean] }
  const rows: Row[] = [
    { learned: [['claude-x-1', 1_000_000]], model: 'claude-x-1', used: 150_000, asked: null, own: null, want: [1_000_000, 15, false] },
    { learned: [['claude-x-1', 1_000_000]], model: 'claude-x-1', used: 150_000, asked: null, own: { model: 'claude-x-1', window: 500_000, ageMs: 0 }, want: [500_000, 30, true] },
    { learned: [['claude-x-1', 1_000_000]], model: 'claude-x-1', used: 150_000, asked: null, own: { model: 'claude-x-1', window: 500_000, ageMs: 7 * HOUR }, want: [1_000_000, 15, false] },
    { learned: [['claude-opus-5-5', 500_000]], model: 'claude-opus-5-5', used: 150_000, asked: null, own: null, want: [500_000, 30, false] },
    { learned: [], model: 'claude-opus-5-5', used: 150_000, asked: null, own: null, want: [1_000_000, 15, false] },
    { learned: [['claude-opus-4-6[1m]', 1_000_000], ['claude-opus-4-6', 200_000]], model: 'claude-opus-4-6', used: 150_000, asked: 'opus[1m]', own: null, want: [1_000_000, 15, false] },
    { learned: [['claude-opus-4-6[1m]', 1_000_000], ['claude-opus-4-6', 200_000]], model: 'claude-opus-4-6', used: 150_000, asked: 'opus', own: null, want: [200_000, 75, false] },
    { learned: [['claude-x-1', 200_000]], model: 'claude-x-1', used: 300_000, asked: null, own: null, want: [1_000_000, 30, false] },
  ]
  rows.forEach((row, i) => {
    const l = layout(t)
    // The learned windows come from other sessions' status lines, a minute old.
    row.learned.forEach(([model, window], j) => status(l.statusFolder, `L${j}`, model, window, now - 60_000))
    const s = session(l, 'S', row.model, row.used, row.asked)
    if (row.own) status(l.statusFolder, 'S', row.own.model, row.own.window, now - row.own.ageMs)
    const u = openSessionUsage(fakeHost(l.statusFolder))
    const r = u.sessionUsage(s)
    const [window, pct, exact] = row.want
    assert.deepEqual(r.windowTokens, { consumed: row.used, bucket: window, percentUsed: pct, precise: exact }, `row ${i + 1}`)
    assert.deepEqual(u.contextOf({ id: 'S', model: row.model, used: row.used, asked: row.asked }), { window, pct, exact }, `row ${i + 1}, contextOf`)
  })
})

// 5. Persistence.

test('change 2, persistence: a second module with the same windows file uses what the first learned', (t) => {
  const l = layout(t)
  const windowsFile = path.join(l.root, 'state', 'windows.json')
  status(l.statusFolder, 'OTHER', 'claude-x-1', 1_000_000)
  const s = session(l, 'S', 'claude-x-1', 150_000)
  assert.equal(openSessionUsage(fakeHost(l.statusFolder, true, windowsFile)).sessionUsage(s).windowTokens?.bucket, 1_000_000)
  const st = fs.statSync(windowsFile)
  assert.equal(st.mode & 0o777, 0o600)
  assert.equal(fs.statSync(path.dirname(windowsFile)).mode & 0o777, 0o700)
  assert.deepEqual(fs.readdirSync(path.dirname(windowsFile)), ['windows.json'], 'no temporary file left behind')

  const empty = path.join(l.root, 'empty-status')
  fs.mkdirSync(empty)
  const r = openSessionUsage(fakeHost(empty, true, windowsFile)).sessionUsage(s)
  assert.deepEqual(r.windowTokens, { consumed: 150_000, bucket: 1_000_000, percentUsed: 15, precise: false })
})

// 6. A broken windows file.

test('change 2, a broken windows file is treated as empty, and its good entries are still used', (t) => {
  const l = layout(t)
  const s = session(l, 'S', 'claude-x-1', 150_000)
  const good = { window: 1_000_000, from: 1_700_000_000_000 }
  const cases: Array<[string, string | Buffer, number]> = [
    ['not JSON', '{not json', 200_000],
    ['over 64 KiB', JSON.stringify({ version: 1, windows: { 'claude-x-1': good }, pad: 'x'.repeat(65 * 1024) }), 200_000],
    ['an array', JSON.stringify([{ 'claude-x-1': good }]), 200_000],
    ['windows not an object', JSON.stringify({ version: 1, windows: [good] }), 200_000],
    ['null', 'null', 200_000],
    ['empty', '', 200_000],
    ['a bad window', JSON.stringify({ version: 1, windows: { 'claude-x-1': { window: 999 } } }), 200_000],
    ['a fractional window', JSON.stringify({ version: 1, windows: { 'claude-x-1': { window: 1_000_000.5 } } }), 200_000],
    ['a window too big', JSON.stringify({ version: 1, windows: { 'claude-x-1': { window: 100_000_001 } } }), 200_000],
    ['mixed', JSON.stringify({
      version: 1,
      windows: {
        'Claude-X-1': { window: 500_000 },           // upper case: not a valid id
        'claude x 1': { window: 500_000 },           // a space
        ['claude-' + 'y'.repeat(130)]: { window: 500_000 }, // too long
        'claude-z-1': { window: '500000' },          // a string window
        'claude-w-1': 7,                             // not an object
        'claude-x-1': good,                          // good
      },
    }), 1_000_000],
  ]
  for (const [name, body, want] of cases) {
    const windowsFile = path.join(l.root, `w-${name.replace(/\W/g, '_')}.json`)
    fs.writeFileSync(windowsFile, body)
    const u = openSessionUsage(fakeHost(l.statusFolder, true, windowsFile))
    let r!: ReturnType<typeof u.sessionUsage>
    assert.doesNotThrow(() => { r = u.sessionUsage(s) }, name)
    assert.equal(r.windowTokens?.bucket, want, name)
  }
})

test('change 2, a windows file that cannot be written: no throw, what was learned still serves', (t) => {
  const l = layout(t)
  const blocker = path.join(l.root, 'blocker')
  fs.writeFileSync(blocker, 'a file, not a folder')
  const windowsFile = path.join(blocker, 'windows.json')
  status(l.statusFolder, 'OTHER', 'claude-x-1', 1_000_000)
  const s = session(l, 'S', 'claude-x-1', 150_000)
  const u = openSessionUsage(fakeHost(l.statusFolder, true, windowsFile))
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 1_000_000)
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 1_000_000)
  assert.equal(fs.readFileSync(blocker, 'utf8'), 'a file, not a folder')
})

// 7. Bounds.

test('change 2, bounds: 70 models learned leaves 64, those learned from the oldest files dropped', (t) => {
  const l = layout(t)
  const now = Date.now()
  for (let i = 0; i < 70; i++) status(l.statusFolder, `L${i}`, `claude-m-${i}`, 300_000 + i * 1000, now - (70 - i) * 60_000)
  const windowsFile = path.join(l.root, 'windows.json')
  const u = openSessionUsage(fakeHost(l.statusFolder, true, windowsFile))
  const r = (i: number) => u.sessionUsage(session(l, `S${i}`, `claude-m-${i}`, 150_000)).windowTokens?.bucket
  assert.equal(r(0), 200_000, 'the oldest is dropped')
  assert.equal(r(5), 200_000, 'the sixth oldest is dropped')
  assert.equal(r(6), 306_000)
  assert.equal(r(69), 369_000)
  const text = fs.readFileSync(windowsFile, 'utf8')
  assert.ok(!text.includes('"claude-m-5"') && text.includes('"claude-m-6"'))
  assert.equal((text.match(/"claude-m-\d+"/g) ?? []).length, 64)
})

// 8. Disagreement.

test('change 2, disagreement: the more recently modified file wins, whatever the order', (t) => {
  const now = Date.now()
  const l = layout(t)
  status(l.statusFolder, 'a-newer', 'claude-x-1', 600_000, now - 60_000)
  status(l.statusFolder, 'z-older', 'claude-x-1', 300_000, now - 120_000)
  status(l.statusFolder, 'm-oldest', 'claude-x-1', 400_000, now - 180_000)
  const s = session(l, 'S', 'claude-x-1', 150_000)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 600_000)

  // Asking about the older session (its own file is read on every call) doesn't change it.
  u.sessionUsage(session(l, 'z-older', 'claude-x-1', 1))
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 600_000)

  // A file modified later than the one it was learned from: its window wins.
  status(l.statusFolder, 'z-older', 'claude-x-1', 800_000)
  u.sessionUsage(session(l, 'z-older', 'claude-x-1', 1))
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 800_000)
})

// 9. No write when nothing changed.

test('change 2, no write when nothing new was learned', (t) => {
  const l = layout(t)
  const windowsFile = path.join(l.root, 'windows.json')
  const realNow = Date.now()
  let clock = realNow
  t.mock.method(Date, 'now', () => clock)
  status(l.statusFolder, 'OTHER', 'claude-x-1', 1_000_000, realNow - 60_000)
  const s = session(l, 'S', 'claude-x-1', 150_000)
  status(l.statusFolder, 'S', 'claude-x-1', 1_000_000, realNow - 30_000)
  const u = openSessionUsage(fakeHost(l.statusFolder, true, windowsFile))
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 1_000_000)
  const before = fs.statSync(windowsFile)
  setMtime(windowsFile, 1_600_000_000_000)

  // Again; then after a minute (a folder pass); then with a status file rewritten, same window.
  u.sessionUsage(s)
  u.contextOf({ id: 'S', model: 'claude-x-1', used: 1, asked: null })
  clock += 61_000
  u.sessionUsage(s)
  status(l.statusFolder, 'OTHER', 'claude-x-1', 1_000_000)
  clock += 61_000
  u.sessionUsage(s)
  const after = fs.statSync(windowsFile)
  assert.equal(after.mtimeMs, 1_600_000_000_000, 'not rewritten')
  assert.equal(after.ino, before.ino)

  // Something new is written.
  status(l.statusFolder, 'NEW', 'claude-y-1', 500_000)
  clock += 61_000
  u.sessionUsage(s)
  assert.notEqual(fs.statSync(windowsFile).mtimeMs, 1_600_000_000_000)
  assert.ok(fs.readFileSync(windowsFile, 'utf8').includes('claude-y-1'))
})

// 10. A folder pass at most once a minute.

test('change 2, a folder pass at most once a minute; the asked session\'s own file at once', (t) => {
  const l = layout(t)
  const realNow = Date.now()
  let clock = realNow
  t.mock.method(Date, 'now', () => clock)
  const s = session(l, 'S', 'claude-y-1', 150_000)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 200_000)

  status(l.statusFolder, 'OTHER', 'claude-y-1', 500_000)
  clock += 30_000
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 200_000, 'no pass yet')
  assert.equal(u.contextOf({ id: 'S', model: 'claude-y-1', used: 150_000, asked: null }).window, 200_000)

  // The asked session's own file is learned at once.
  const s2 = session(l, 'S2', 'claude-z-1', 100_000)
  status(l.statusFolder, 'S2', 'claude-z-1', 400_000)
  u.sessionUsage(s2)
  assert.deepEqual(ctx(u.sessionUsage(session(l, 'S3', 'claude-z-1', 100_000)).windowTokens), { window: 400_000, pct: 25, exact: false })
  // contextOf learns from its asked session's own file too.
  status(l.statusFolder, 'S4', 'claude-v-1', 800_000)
  assert.deepEqual(u.contextOf({ id: 'S4', model: 'claude-v-1', used: 80_000, asked: null }), { window: 800_000, pct: 10, exact: true })
  assert.deepEqual(u.contextOf({ id: 'S5', model: 'claude-v-1', used: 80_000, asked: null }), { window: 800_000, pct: 10, exact: false })

  clock += 29_000
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 200_000, '59 s: still no pass')
  clock += 2_000
  assert.equal(u.sessionUsage(s).windowTokens?.bucket, 500_000, '61 s: the pass learned it')
})

// 11. contextOf equals sessionUsage's context.

test('change 2, contextOf gives exactly sessionUsage\'s window, pct and exact', (t) => {
  const l = layout(t)
  status(l.statusFolder, 'OWN', 'claude-x-1[1m]', 700_000)
  status(l.statusFolder, 'OTHER', 'claude-x-2', 400_000)
  status(l.statusFolder, 'BIG', 'claude-x-3[1m]', 900_000)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const cases: Array<[string, string, number, string | null, [number, boolean]]> = [
    ['OWN', 'claude-x-1', 140_000, null, [700_000, true]],          // its own status line
    ['S1', 'claude-x-2', 100_000, null, [400_000, false]],          // a learned window
    ['S2', 'claude-sonnet-4-5', 50_000, null, [200_000, false]],    // the table
    ['S3', 'claude-sonnet-4-5', 50_000, 'sonnet[1m]', [1_000_000, false]], // asked [1m], the table
    ['S4', 'claude-x-3', 90_000, 'x[1M]', [900_000, false]],        // asked [1m], a learned [1m] window
    ['S5', 'claude-x-3', 90_000, null, [200_000, false]],           // not asked: the [1m] one isn't used
  ]
  for (const [id, model, used, asked, [window, exact]] of cases) {
    const r = u.sessionUsage(session(l, id, model, used, asked))
    const c = u.contextOf({ id, model, used, asked })
    assert.deepEqual(ctx(r.windowTokens), c, id)
    assert.equal(c.window, window, id)
    assert.equal(c.exact, exact, id)
  }
  // A used that isn't a finite number, or is below 0, counts as 0.
  for (const used of [NaN, -5, Infinity]) {
    assert.deepEqual(u.contextOf({ id: 'S2', model: 'claude-sonnet-4-5', used, asked: null }), { window: 200_000, pct: 0, exact: false })
  }
  // No model: the table's fallback; an unsafe id: no status line looked up.
  assert.deepEqual(u.contextOf({ id: '../OWN', model: 'claude-x-1', used: 1000, asked: null }), { window: 200_000, pct: 1, exact: false })
  assert.deepEqual(u.contextOf({ id: 'X', model: null, used: 1000, asked: null }), { window: 200_000, pct: 1, exact: false })
})

// 12. The first look at a long transcript.

/** User lines of about 100 KB each, `n` of them. */
function filler(n: number): string {
  const pad = 'f'.repeat(100_000)
  let s = ''
  for (let i = 0; i < n; i++) s += JSON.stringify({ type: 'user', isSidechain: false, message: { role: 'user', content: pad }, uuid: 'f' + i }) + '\n'
  return s
}

function longTranscript(l: ReturnType<typeof layout>): void {
  fs.writeFileSync(l.transcript, prompt() +
    replyLine('msg_early', 'claude-sonnet-4-5', { input_tokens: 1000, output_tokens: 10 }) +
    filler(100) + // ~10 MB
    replyLine('msg_mid', 'claude-sonnet-4-5', { input_tokens: 2000, output_tokens: 20 }) +
    filler(150) + // ~15 MB
    replyLine('msg_last', 'claude-opus-5-5', { input_tokens: 3, output_tokens: 30, cache_read_input_tokens: 123_000, cache_creation_input_tokens: 453 }))
  assert.ok(fs.statSync(l.transcript).size > 2 * 8 * MB)
}

test('change 2, first look: the context and model are those of the last reply in the whole file', (t) => {
  const l = layout(t)
  longTranscript(l)
  const u = openSessionUsage(fakeHost(l.statusFolder))
  const r = u.sessionUsage(l.rec)
  assert.equal(r.llm, 'claude-opus-5-5')
  assert.equal(r.modelCaption, 'Opus 5.5')
  assert.deepEqual(r.windowTokens, { consumed: 123_456, bucket: 1_000_000, percentUsed: 12, precise: false })
  // The counts are still only the front's.
  assert.deepEqual(r.units, { promptUnits: 1000, replyUnits: 10, reusedUnits: 0, storedUnits: 0 })
})

test('change 2, first look: a compaction after the last reply empties the context', (t) => {
  const l = layout(t)
  longTranscript(l)
  append(l.transcript, compaction())
  const r = openSessionUsage(fakeHost(l.statusFolder)).sessionUsage(l.rec)
  assert.equal(r.windowTokens, null)
  assert.equal(r.llm, 'claude-opus-5-5')
})

test('change 2, first look: no reply in the end: no context, the model read so far', (t) => {
  const l = layout(t)
  fs.writeFileSync(l.transcript, prompt() + replyLine('msg_early', 'claude-sonnet-4-5', { input_tokens: 1000 }) + filler(200))
  const r = openSessionUsage(fakeHost(l.statusFolder)).sessionUsage(l.rec)
  assert.equal(r.windowTokens, null)
  assert.equal(r.llm, 'claude-sonnet-4-5')
})

test('change 2, first look: a reply appended while catching up shows; once caught up nothing is counted twice', (t) => {
  const l = layout(t)
  longTranscript(l)
  const agent = path.join(l.subagents, 'agent-a0123456789abcdef.jsonl')
  append(agent, replyLine('msg_g', 'claude-haiku-4-5-20251001', { input_tokens: 1000, output_tokens: 1000 }, { isSidechain: true }))
  const u = openSessionUsage(fakeHost(l.statusFolder))
  let r = u.sessionUsage(l.rec)
  assert.equal(r.windowTokens?.consumed, 123_456)

  append(l.transcript, replyLine('msg_new', 'claude-haiku-4-5-20251001', { input_tokens: 7, cache_read_input_tokens: 50_000 }))
  r = u.sessionUsage(l.rec)
  assert.equal(r.llm, 'claude-haiku-4-5-20251001')
  assert.deepEqual(r.windowTokens, { consumed: 50_007, bucket: 200_000, percentUsed: 25, precise: false })

  for (let i = 0; i < 4; i++) r = u.sessionUsage(l.rec)
  const fresh = openSessionUsage(fakeHost(l.statusFolder))
  let f = fresh.sessionUsage(l.rec)
  for (let i = 0; i < 5; i++) f = fresh.sessionUsage(l.rec)
  assert.deepEqual(r.units, { promptUnits: 1000 + 2000 + 3 + 7 + 1000, replyUnits: 10 + 20 + 30 + 1000, reusedUnits: 173_000, storedUnits: 453 })
  assert.deepEqual(r.units, f.units)
  assert.equal(r.workerUnits, 2000)
  assert.equal(r.workerUnits, f.workerUnits)
  assert.equal(r.dollars, f.dollars)
  assert.deepEqual(r.windowTokens, f.windowTokens)
  assert.equal(r.llm, f.llm)
})
