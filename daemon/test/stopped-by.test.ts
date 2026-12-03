// A stopped turn's one line in the chat and who stopped it (docs/PROTOCOL.md, "Stopped turns"), from Claude Code
// 2.1.335's Interrupt hook as recorded (fixtures/interrupt-hook.json) and the transcript's "[Request interrupted…"
// line; and the Interrupt hook named in Claude Code's settings only while the installed Claude Code knows it.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-stopped-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
for (const d of [process.env.HOME, process.env.ZDOTDIR, process.env.CLAUDE_CONFIG_DIR]) mkdirSync(d, { recursive: true })
after(() => rmSync(scratch, { recursive: true, force: true }))

const hub = await import('../src/hub.ts')
const hooks = await import('../src/hooks.ts')
const { forgetClaudeVersion } = await import('../src/util.ts')
const { postOut } = await import('../src/posts.ts')

const cwd = join(scratch, 'proj')
mkdirSync(cwd, { recursive: true })
const fx = JSON.parse(readFileSync(new URL('./fixtures/interrupt-hook.json', import.meta.url), 'utf8'))

/** A recorded payload for session [sid], its paths this test's own. */
const recorded = (name: 'esc' | 'client' | 'session' | 'system', sid: string) => ({
  ...fx[name],
  session_id: sid,
  cwd,
  transcript_path: hub.transcriptPathFor(cwd, sid),
})
const hook = (ev: object) => hooks.handleHook(ev, {} as never, {} as never)

function write(sid: string, lines: object[]): void {
  const path = hub.transcriptPathFor(cwd, sid)
  mkdirSync(dirname(path), { recursive: true })
  appendFileSync(path, lines.map((l) => JSON.stringify(l)).join('\n') + '\n')
}
const prompt = (sid: string, uuid: string, text: string) => ({
  type: 'user', uuid, sessionId: sid, cwd, timestamp: new Date().toISOString(), message: { role: 'user', content: text },
})
const reply = (sid: string, uuid: string, text: string) => ({
  type: 'assistant', uuid, sessionId: sid, cwd, timestamp: new Date().toISOString(),
  message: { id: `msg-${uuid}`, type: 'message', role: 'assistant', content: [{ type: 'text', text }] },
})
const interrupted = (sid: string, which: 'interrupted' | 'interruptedForTool', uuid?: string) => ({
  ...fx.transcript[which], sessionId: sid, session_id: sid, cwd, timestamp: new Date().toISOString(), ...(uuid ? { uuid } : {}),
})

/** A session in a terminal with one prompt read: [sid]'s turn under way. */
function started(sid: string): void {
  write(sid, [prompt(sid, `p-${sid}`, '[Hypernova test] count slowly')])
  hub.ensureParsed(hub.upsertSession(sid, { workFolder: cwd, startedIn: 'tty', condition: 'busy', transcriptPath: hub.transcriptPathFor(cwd, sid) }))
}
const stops = (sid: string) => hub.eventsFor(sid).filter((e: any) => e.kind === 'notice' && 'haltedBy' in e) as any[]
const feed = () => {
  const out: any[] = []
  hub.addClient({ send: (s: string) => out.push(JSON.parse(s)) })
  return out
}

test('Esc at the keyboard before any reply (recorded): one line, Stopped by a person, on the wire as haltedBy', async () => {
  const sid = 'st-esc-1'
  started(sid)
  const live = feed()
  assert.deepEqual(await hook(recorded('esc', sid)), {})
  const [line, ...more] = stops(sid)
  assert.equal(more.length, 0)
  assert.equal(line.text, 'Stopped.')
  assert.equal(line.tone, 'info')
  assert.equal(line.haltedBy, 'person')
  assert.equal(hub.eventsFor(sid).at(-1), line, 'last in the chat')
  const wire = postOut(line) as any
  assert.deepEqual([wire.category, wire.content, wire.mood, wire.haltedBy], ['heads_up', 'Stopped.', 'plain', 'person'])
  const sent = live.filter((m) => m.topic === 'post.added' && m.chatRef === sid)
  assert.equal(sent.at(-1).post.haltedBy, 'person', 'goes out live')
})

test('the transcript line, then the hook (the order Claude Code writes them): one line, the reader\'s, marked by the hook', async () => {
  const sid = 'st-line-first'
  started(sid)
  write(sid, [reply(sid, 'r1', 'Starting a slow command.'), interrupted(sid, 'interruptedForTool')])
  await hook(recorded('esc', sid))
  const lines = stops(sid)
  assert.equal(lines.length, 1)
  assert.equal(lines[0].id, fx.transcript.interruptedForTool.uuid)
  assert.equal(lines[0].haltedBy, 'person')
  hub.pollTranscripts()
  assert.equal(stops(sid).length, 1, 'read again: still one')
})

test('the hook before the transcript has the line: still one line, the hook\'s', async () => {
  const sid = 'st-hook-first'
  started(sid)
  await hook(recorded('esc', sid))
  write(sid, [interrupted(sid, 'interrupted', 'late-line')])
  hub.pollTranscripts()
  const lines = stops(sid)
  assert.equal(lines.length, 1)
  assert.ok(lines[0].id.startsWith('halt:'), lines[0].id)
  assert.equal(lines[0].haltedBy, 'person')
})

test('who stopped it, as recorded: a Stop over the client is a person; another session; Claude Code', async () => {
  for (const [name, by] of [['client', 'person'], ['session', 'other_chat'], ['system', 'claude_code']] as const) {
    const sid = `st-src-${name}`
    started(sid)
    await hook(recorded(name, sid))
    assert.deepEqual(stops(sid).map((e) => e.haltedBy), [by], name)
  }
})

test('one line per stopped turn: a second turn stopped gets its own', async () => {
  const sid = 'st-two-turns'
  started(sid)
  await hook(recorded('esc', sid))
  write(sid, [prompt(sid, 'p2', '[Hypernova test] again')])
  hub.pollTranscripts()
  await hook(recorded('session', sid))
  assert.deepEqual(stops(sid).map((e) => e.haltedBy), ['person', 'other_chat'])
})

test('Claude Code older than 2.1.335 (no hook): the line alone, Stopped. with nobody named', () => {
  const sid = 'st-older'
  started(sid)
  write(sid, [interrupted(sid, 'interrupted', 'old-line')])
  hub.pollTranscripts()
  const lines = stops(sid)
  assert.equal(lines.length, 1)
  assert.deepEqual([lines[0].id, lines[0].text, lines[0].haltedBy], ['old-line', 'Stopped.', 'unclear'])
  assert.equal((postOut(lines[0]) as any).haltedBy, 'unclear')
})

test('a subagent\'s Interrupt (agent_id set) adds nothing', async () => {
  const sid = 'st-agent'
  started(sid)
  await hook({ ...recorded('esc', sid), agent_id: 'a1234', agent_type: 'general-purpose' })
  assert.equal(stops(sid).length, 0)
})

// ---- The hook in Claude Code's settings, by the installed version

const settingsFile = join(process.env.CLAUDE_CONFIG_DIR!, 'settings.json')
/** An installed Claude Code named as Claude Code's own installer names its versions. */
function installed(version: string): void {
  const bin = join(scratch, 'versions', version)
  mkdirSync(dirname(bin), { recursive: true })
  if (!existsSync(bin)) {
    writeFileSync(bin, '#!/bin/sh\necho "' + version + ' (Claude Code)"\n')
    chmodSync(bin, 0o755)
  }
  process.env.CLAUDE_BIN = bin
  forgetClaudeVersion()
}
const interruptGroups = () => (JSON.parse(readFileSync(settingsFile, 'utf8')).hooks?.Interrupt ?? null) as any[] | null

test('installing on 2.1.335 names Interrupt; on 2.1.334 it takes ours out and keeps someone else\'s', () => {
  writeFileSync(settingsFile, JSON.stringify({ hooks: { Interrupt: [{ hooks: [{ type: 'command', command: 'true' }] }] } }))
  installed('2.1.335')
  hooks.installIntegration()
  const groups = interruptGroups()!
  assert.equal(groups.length, 2)
  assert.deepEqual(groups[0], { hooks: [{ type: 'command', command: 'true' }] }, 'someone else\'s first, as it was')
  assert.equal(groups[1].hooks[0].type, 'http')
  assert.equal(groups[1].hooks[0].timeout, 10)
  assert.ok(String(groups[1].hooks[0].url).includes('/hooks/'))
  assert.equal(groups[1].matcher, undefined)

  installed('2.1.334')
  hooks.installIntegration()
  assert.deepEqual(interruptGroups(), [{ hooks: [{ type: 'command', command: 'true' }] }])
  assert.equal(hooks.integrationStatus().hooks.installed, true, 'the rest of ours stays')

  writeFileSync(settingsFile, JSON.stringify({}))
  installed('2.1.336')
  hooks.installIntegration()
  assert.equal(interruptGroups()!.length, 1, 'a newer one knows it too')
  installed('2.1.331')
  hooks.installIntegration()
  assert.equal(interruptGroups(), null, 'only ours was there: the event goes')
  hooks.uninstallIntegration()
})
