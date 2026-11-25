// A prompt left queued when a turn ends starts a turn of its own, and that turn's clock starts with it.
//
// What Claude Code 2.1.326 does, measured against the fake provider (docs/DECISIONS.md, "The turn clock
// and modes when a session comes back"): a prompt typed while the last reply is written gets its
// UserPromptSubmit then, inside the first turn. The first turn's Stop follows; the queued turn then
// starts with no hook of its own (the next is its first PreToolUse), and Claude Code's registry stays
// `busy` throughout, rewriting `statusUpdatedAt` for the new turn some tens of milliseconds after the
// Stop. A registry read (every 500 ms) that lands between the Stop and that rewrite sees `busy` with
// the first turn's stamp. Here those events are put in that order by hand, through the real hub and
// the real hooks: no timers and no Claude Code.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir } from './helpers/e2e.ts'

const scratch = scratchDir('hn-turn-queued-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
const registry = join(process.env.CLAUDE_CONFIG_DIR, 'sessions')
for (const d of [process.env.HOME, process.env.ZDOTDIR, registry]) mkdirSync(d, { recursive: true })
const cwd = join(scratch, 'proj')
mkdirSync(cwd, { recursive: true })

// Live processes to stand for Claude Code's, so their registry entries count.
const procs = [spawn('sleep', ['60'], { stdio: 'ignore' }), spawn('sleep', ['60'], { stdio: 'ignore' }), spawn('sleep', ['60'], { stdio: 'ignore' })]
after(() => {
  for (const p of procs) p.kill('SIGKILL')
  rmSync(scratch, { recursive: true, force: true })
})

const hub = await import('../src/hub.ts')
const { handleHook } = await import('../src/hooks.ts')

const hookOf = (sid: string) => (name: string, more: Record<string, unknown> = {}) =>
  handleHook({ session_id: sid, cwd, hook_event_name: name, permission_mode: 'default', ...more }, {} as never, { on() {}, writableEnded: true } as never)
/** Claude Code's registry entry for a session, as it writes one. */
const registered = (pid: number, sid: string, status: 'busy' | 'idle', statusUpdatedAt: number, startedAt: number) =>
  writeFileSync(
    join(registry, `${pid}.json`),
    JSON.stringify({ pid, sessionId: sid, cwd, kind: 'interactive', status, statusUpdatedAt, updatedAt: statusUpdatedAt, startedAt }),
  )
const turnStartedAt = (sid: string) => hub.view(hub.getSession(sid)!).roundLaunchTime
const tool = (id: string) => ({ tool_name: 'Bash', tool_input: { command: 'sleep 4' }, tool_use_id: id })

/** Turn one under way since 20 s ago, with a second prompt typed while its last reply is written. */
async function turnOneWithAQueuedPrompt(pid: number, sid: string): Promise<number> {
  const hook = hookOf(sid)
  const firstBusy = Date.now() - 20_000
  await hook('UserPromptSubmit', { prompt: '[Hypernova test] one' })
  registered(pid, sid, 'busy', firstBusy, firstBusy - 1000)
  hub.pollRegistry()
  assert.ok(turnStartedAt(sid) !== null, 'turn one has a clock')
  // The queued prompt's UserPromptSubmit comes now, inside turn one: the same turn.
  const before = turnStartedAt(sid)
  await hook('UserPromptSubmit', { prompt: '[Hypernova test] a turn of its own' })
  assert.equal(turnStartedAt(sid), before)
  return firstBusy
}

test('a queued prompt’s own turn counts from its own start, not from the registry’s stamp of the turn before', async () => {
  const sid = '6b1f0c2e-6f4e-4d4b-9a51-0d3c5b7e9a11'
  const pid = procs[0]!.pid!
  const hook = hookOf(sid)
  const firstBusy = await turnOneWithAQueuedPrompt(pid, sid)

  // Turn one ends. Claude Code goes straight on to the queued prompt; its registry hasn't been rewritten yet.
  await hook('Stop', { last_assistant_message: 'First.' })
  const stoppedAt = Date.now()
  assert.equal(hub.getSession(sid)!.condition, 'resting')
  assert.equal(turnStartedAt(sid), null, 'out of the turn, no clock')

  // The registry is read in that moment: busy, with turn one's stamp.
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)!.condition, 'busy')
  const two = turnStartedAt(sid)!
  assert.ok(
    two >= stoppedAt,
    `the new turn counts from after the last one ended: it started ${((stoppedAt - two) / 1000).toFixed(1)}s before that (turn one's stamp: ${two === firstBusy})`,
  )
  assert.ok(Date.now() - two < 2000, 'and it reads near 0, as the terminal’s spinner does')

  // Claude Code then rewrites its stamp for the new turn, and the new turn's first tool call comes: the same turn.
  registered(pid, sid, 'busy', Date.now(), firstBusy - 1000)
  hub.pollRegistry()
  await hook('PreToolUse', tool('toolu_q1'))
  assert.equal(turnStartedAt(sid), two)
})

test('read after Claude Code rewrote its stamp for the queued turn, the new stamp is the turn’s start', async () => {
  const sid = '8d3b2e4a-8b6a-4f6d-9c73-2f5e7d9a1c33'
  const pid = procs[1]!.pid!
  const hook = hookOf(sid)
  const firstBusy = await turnOneWithAQueuedPrompt(pid, sid)
  await hook('Stop', { last_assistant_message: 'First.' })
  await new Promise((r) => setTimeout(r, 5))
  const rewritten = Date.now()
  registered(pid, sid, 'busy', rewritten, firstBusy - 1000)
  hub.pollRegistry()
  assert.equal(turnStartedAt(sid), rewritten)
})

test('a turn already under way when the server first sees the session still counts from the registry’s stamp', () => {
  const sid = '7c2a1d3f-7a5f-4e5c-8b62-1e4d6c8f0b22'
  const pid = procs[2]!.pid!
  const at = Date.now() - 42_000
  registered(pid, sid, 'busy', at, at - 1000)
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)!.condition, 'busy')
  assert.equal(turnStartedAt(sid), at)
})
