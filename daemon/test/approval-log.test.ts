// The daemon's log says when an approval opens and how it closes, by code only: no command, no input,
// so a session found "waiting for you" can be read from daemon.log afterwards (docs/PROTOCOL.md,
// "Approvals", "In the log"). Driven through the real hook route and hub, as Claude Code drives them.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { EventEmitter } from 'node:events'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-approval-log-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
for (const d of [process.env.HOME, process.env.ZDOTDIR, process.env.CLAUDE_CONFIG_DIR]) mkdirSync(d, { recursive: true })
const hub = await import('../src/hub.ts')
after(() => {
  // A failed assertion can leave an ask waiting, and its 10 minutes would hold the run open; so would
  // a Bash row still running (its output is watched until it ends).
  for (const a of hub.pendingApprovals()) hub.resolveSession(a.chatRef)
  for (const a of asked) if (a.toolUseId) void handleHook({ ...a.base, hook_event_name: 'PostToolUseFailure', tool_use_id: a.toolUseId, error: 'ended' }, {} as never, response() as never)
  rmSync(scratch, { recursive: true, force: true })
})
const store = await import('../src/store.ts')
const { handleHook } = await import('../src/hooks.ts')
store.addDevice({ id: 'log-phone', name: 'Phone', model: 'Pixel', createdAt: Date.now(), lastSeenAt: Date.now() }, 'approval-log-device-token-0123456789abcdef')

/** The hook's response, closed early when Claude Code hangs up. */
const response = () => Object.assign(new EventEmitter(), { writableEnded: false })
const logText = () => readFileSync(join(process.env.HYPERNOVA_LOGS!, 'daemon.log'), 'utf8')
/** The log's lines about approvals of session [sid] (its first 8 characters, as the log writes it). */
const linesOf = (sid: string) => logText().split('\n').filter((l) => /approval (opened|closed|not asked)/.test(l) && l.includes(sid.slice(0, 8)))
const SECRET = 'do-not-log-this-0f9e8d'

let n = 0
/** A session of its own, a PreToolUse for call [toolUseId] (unless null), then the PermissionRequest for it. */
function ask(o: { toolUseId?: string | null; agentId?: string } = {}) {
  const sid = `${(++n).toString(16).padStart(8, '0')}-log-session`
  const cwd = join(scratch, 'p')
  const input = { command: `curl https://example.invalid/${SECRET}`, description: `fetch ${SECRET}` }
  const base = { session_id: sid, cwd, tool_name: 'Bash', tool_input: input, ...(o.agentId ? { agent_id: o.agentId, agent_type: 'general-purpose' } : {}) }
  const toolUseId = o.toolUseId === undefined ? `toolu_log_${n}` : o.toolUseId
  if (toolUseId) void handleHook({ ...base, hook_event_name: 'PreToolUse', tool_use_id: toolUseId }, {} as never, response() as never)
  const res = response()
  const reply = handleHook({ ...base, hook_event_name: 'PermissionRequest', permission_suggestions: [] }, {} as never, res as never)
  const waiting = () => hub.pendingApprovals().filter((a) => a.chatRef === sid)
  const out = { sid, toolUseId, base, res, reply, waiting }
  asked.push(out)
  return out
}
const asked: { toolUseId: string | null; base: object }[] = []

test('an approval opening is logged with its kind, tool and whether its call was paired, never what it runs', async () => {
  const a = ask()
  assert.equal(a.waiting().length, 1)
  const [opened] = linesOf(a.sid)
  assert.match(opened!, new RegExp(`approval opened ${a.waiting()[0]!.ref.slice(0, 8)} in ${a.sid.slice(0, 8)}: tool Bash, main agent, call paired`))
  hub.answerApproval(a.waiting()[0]!.ref, { verdict: 'refuse' }, 'phone')
  await a.reply
  assert.doesNotMatch(logText(), new RegExp(SECRET))
})

test('closed by the tool running elsewhere (its PostToolUse): tool_ran, and the session leaves needs you', async () => {
  const a = ask()
  assert.equal(hub.getSession(a.sid)?.condition, 'your_turn')
  void handleHook({ ...a.base, hook_event_name: 'PostToolUse', tool_use_id: a.toolUseId, tool_response: { stdout: '' } }, {} as never, response() as never)
  assert.deepEqual(await a.reply, {})
  assert.equal(a.waiting().length, 0)
  assert.notEqual(hub.getSession(a.sid)?.condition, 'your_turn')
  assert.match(linesOf(a.sid).at(-1)!, /approval closed \w{8} in \w{8}: tool_ran, unknown, after \d+s/)
})

test('closed by Claude Code hanging up (No or Esc in its dialog): hung_up', async () => {
  const a = ask()
  a.res.emit('close')
  assert.deepEqual(await a.reply, {})
  assert.match(linesOf(a.sid).at(-1)!, /approval closed \w{8} in \w{8}: hung_up, unknown/)
})

test('closed by the turn moving on, or the session ending', async () => {
  const stop = ask()
  void handleHook({ session_id: stop.sid, cwd: join(scratch, 'p'), hook_event_name: 'Stop' }, {} as never, response() as never)
  await stop.reply
  assert.match(linesOf(stop.sid).at(-1)!, /approval closed \w{8} in \w{8}: turn_moved_on, unknown/)
  const end = ask()
  void handleHook({ session_id: end.sid, cwd: join(scratch, 'p'), hook_event_name: 'SessionEnd', reason: 'other' }, {} as never, response() as never)
  await end.reply
  assert.match(linesOf(end.sid).at(-1)!, /approval closed \w{8} in \w{8}: session_ended, unknown/)
})

test('its dialog seen on the shared terminal, then gone two looks in a row: answered there (dialog_closed), before any PostToolUse', async () => {
  const a = ask()
  const command = `curl https://example.invalid/${SECRET}`
  // Not seen yet: a look with no dialog closes nothing (the dialog comes a moment after the hook).
  hub.noteDialogOnScreen(a.sid, null)
  hub.noteDialogOnScreen(a.sid, null)
  assert.equal(a.waiting().length, 1)
  // Another command's dialog isn't this one's; its own, wrapped over lines as a screen has it, is.
  hub.noteDialogOnScreen(a.sid, { command: 'rm -rf build' })
  hub.noteDialogOnScreen(a.sid, null)
  hub.noteDialogOnScreen(a.sid, null)
  assert.equal(a.waiting().length, 1)
  hub.noteDialogOnScreen(a.sid, { command: command.replace('https://', 'https://\n  ') })
  hub.noteDialogOnScreen(a.sid, null)
  assert.equal(a.waiting().length, 1, 'one look is not enough')
  hub.noteDialogOnScreen(a.sid, { command })
  hub.noteDialogOnScreen(a.sid, null)
  hub.noteDialogOnScreen(a.sid, null)
  assert.equal(a.waiting().length, 0)
  assert.deepEqual(await a.reply, {}, 'no decision: Claude Code’s own dialog had it')
  assert.notEqual(hub.getSession(a.sid)?.condition, 'your_turn')
  assert.match(linesOf(a.sid).at(-1)!, /: dialog_closed, unknown/)
})

test('answered from a phone: phone, with the decision; an agent’s and an unpaired call say so when opened', async () => {
  const a = ask({ toolUseId: null, agentId: 'a0123456789abcdef' })
  assert.match(linesOf(a.sid)[0]!, /: tool Bash, an agent, call not paired/)
  hub.answerApproval(a.waiting()[0]!.ref, { verdict: 'allow' }, 'phone')
  await a.reply
  assert.match(linesOf(a.sid).at(-1)!, /approval closed \w{8} in \w{8}: phone, allow/)
  assert.doesNotMatch(logText(), new RegExp(SECRET))
})
