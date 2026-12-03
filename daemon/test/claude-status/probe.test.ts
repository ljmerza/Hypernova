// The status probe's rules, against a stand-in terminal: only `/status` is typed and one Esc pressed, every
// terminal is ended and its transcript deleted, two reads never run at once, and what's kept and for how long.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, realpathSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { RETAIN_MS, STATUS_COLS, STATUS_ROWS, openStatusProbe, whyWords } from '../../src/claude-status/probe.ts'
import { fakeClock, fakeHost, screen } from './fake-host.ts'

const dir = realpathSync(mkdtempSync(join(tmpdir(), 'hn-status-probe-')))
test.after(() => rmSync(dir, { recursive: true, force: true }))

test('a read types /status and nothing else, presses one Esc, ends its terminal and deletes its transcript', async () => {
  const { host, seen } = fakeHost(join(dir, 'a'), {})
  const probe = openStatusProbe(host, fakeClock())
  const r = await probe.read()
  assert.equal(r.ok, true)
  assert.deepEqual(seen.typed, ['/status'])
  assert.deepEqual(seen.keys, ['\x1b'])
  assert.deepEqual(seen.ended, ['t1'])
  assert.equal(seen.deleted.length, 1)
  assert.deepEqual(seen.killed, [])
  const started = seen.started[0]!
  assert.equal(started.cwd, join(dir, 'a'))
  assert.deepEqual(started.args.slice(0, 2), ['--settings', '{"disableAllHooks":true}'])
  assert.equal(started.args[2], '--session-id')
  assert.equal(seen.deleted[0], started.args[3])
  assert.equal(started.cols, STATUS_COLS)
  assert.equal(started.rows, STATUS_ROWS)
  if (r.ok) {
    assert.equal(r.facts.version, '2.1.327')
    assert.equal(r.facts.problems.length, 9)
  }
})

test('it waits for the tab to settle, so the diagnostics that come after the rows are read', async () => {
  const { host } = fakeHost(join(dir, 'b'), { status: [screen('327-clean.txt'), screen('327-clean.txt'), screen('327-problems.txt')] })
  const r = await openStatusProbe(host, fakeClock()).read()
  assert.equal(r.ok, true)
  if (r.ok) assert.equal(r.facts.problems.length, 9)
})

test('MCP servers still connecting are waited on, then taken as they are', async () => {
  const pending = screen('327-mcp.txt').replace('1 failed · /mcp', '1 pending · /mcp')
  const clock = fakeClock()
  const { host } = fakeHost(join(dir, 'c'), { status: pending })
  const began = clock.now()
  const r = await openStatusProbe(host, clock).read()
  assert.equal(r.ok, true)
  if (r.ok) assert.equal(r.facts.mcp, '1 pending')
  assert.ok(clock.now() - began >= 12_000, 'waited for the pending server')
  const { host: settled } = fakeHost(join(dir, 'c2'), { status: [pending, pending, screen('327-mcp.txt')] })
  const r2 = await openStatusProbe(settled, fakeClock()).read()
  if (r2.ok) assert.equal(r2.facts.mcp, '1 failed')
})

test('no box, a dialog, a refusal to type, a terminal gone and no tab are each a reason, and still clean up', async () => {
  const cases: [Parameters<typeof fakeHost>[1], string][] = [
    [{ start: 'nothing here yet' }, 'no_input'],
    [{ refuseTyping: 'busy' }, 'not_typed: busy'],
    [{ dead: true }, 'ended'],
    [{ status: null }, 'no_screen'],
  ]
  for (const [script, why] of cases) {
    const { host, seen } = fakeHost(join(dir, 'd'), script)
    const r = await openStatusProbe(host, fakeClock()).read()
    assert.equal(r.ok, false)
    if (!r.ok) assert.equal(r.why, why)
    assert.equal(seen.ended.length, 1, `${why}: ended`)
    assert.equal(seen.deleted.length, 1, `${why}: transcript deleted`)
    assert.ok(seen.typed.every((t) => t === '/status'))
  }
  const { host, seen } = fakeHost(join(dir, 'd2'), {})
  host.menuOn = () => ({ title: 'Do you trust the files?', options: [{ label: 'Yes' }] })
  host.inputBox = () => null
  const r = await openStatusProbe(host, fakeClock()).read()
  assert.equal(r.ok, false)
  if (!r.ok) assert.equal(r.why, 'blocked: Do you trust the files?')
  assert.deepEqual(seen.typed, [], 'a dialog is never answered')
  assert.equal(whyWords('no_input'), 'Claude Code didn’t open its prompt in time.')
  assert.equal(whyWords('blocked: Pick one'), 'Claude Code stopped at a question first: Pick one.')
})

test('a terminal that won’t end is sent SIGTERM', async () => {
  const { host, seen } = fakeHost(join(dir, 'e'), {})
  host.endTerminal = async () => false
  await openStatusProbe(host, fakeClock()).read()
  assert.deepEqual(seen.killed, [4242])
})

test('two asks at once share one read', async () => {
  const { host, seen } = fakeHost(join(dir, 'f'), {})
  const probe = openStatusProbe(host, fakeClock())
  const [a, b] = await Promise.all([probe.get(), probe.refresh()])
  assert.equal(seen.started.length, 1)
  assert.equal(a.moment, b.moment)
})

test('a read is kept 5 minutes; Read again reads afresh, but not twice within 5 seconds', async () => {
  const clock = fakeClock()
  const { host, seen } = fakeHost(join(dir, 'g'), {})
  const probe = openStatusProbe(host, clock)
  const first = await probe.get()
  assert.equal(first.moment, clock.now())
  clock.t += RETAIN_MS - 1
  assert.equal((await probe.get()).moment, first.moment)
  assert.equal(seen.started.length, 1)
  clock.t += 1
  await probe.get()
  assert.equal(seen.started.length, 2)
  await probe.refresh()
  assert.equal(seen.started.length, 2, 'Read again just after a read answers from it')
  clock.t += 5_000
  await probe.refresh()
  assert.equal(seen.started.length, 3)
})

test('a failed read keeps the last good facts, says why, and is tried again after a minute', async () => {
  const clock = fakeClock()
  const h = fakeHost(join(dir, 'h'), {})
  const probe = openStatusProbe(h.host, clock)
  const good = await probe.get()
  h.set({ start: 'nothing' })
  clock.t += RETAIN_MS
  const failed = await probe.get()
  assert.equal(failed.trouble, 'Claude Code didn’t open its prompt in time.')
  assert.equal(failed.moment, good.moment)
  assert.equal(failed.release, '2.1.327')
  const tries = h.seen.started.length
  clock.t += 59_000
  await probe.get()
  assert.equal(h.seen.started.length, tries, 'a failure is kept a minute')
  h.set({})
  clock.t += 1_000
  const again = await probe.get()
  assert.equal(again.trouble, null)
  assert.equal(h.seen.started.length, tries + 1)
})

test('with no Claude Code nothing starts, and the answer says so', async () => {
  const { host, seen } = fakeHost(join(dir, 'i'), { claude: null })
  const probe = openStatusProbe(host, fakeClock())
  const s = await probe.get()
  assert.equal(s.present, false)
  assert.equal(s.moment, null)
  assert.equal(s.release, null)
  assert.deepEqual(s.problems, [])
  assert.equal(s.problemsShown, false)
  assert.equal((await probe.refresh()).present, false)
  assert.equal(seen.started.length, 0)
})

test('never read: empty facts and no error', () => {
  const { host } = fakeHost(join(dir, 'j'), {})
  const s = openStatusProbe(host, fakeClock()).current()
  assert.deepEqual(s, {
    engine: 'claude', present: true, busyChecking: false, trouble: null,
    release: null, signIn: null, llm: null, settingSources: [], mcp: null, instructionFiles: null, problemsShown: false, problems: [], moreProblems: 0, fields: [], moment: null,
  })
})
