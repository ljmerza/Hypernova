// A new session in a folder Claude Code hasn't trusted, with `claude agents` on (docs/PROTOCOL.md, "A folder Claude Code
// hasn't trusted"). The owner (2026-12-07), after a new session couldn't start: `claude --bg` refuses a folder
// nobody has trusted, because a background job has no screen to ask on. Now the start is refused with Claude Code's own
// question for the phone to ask; Yes comes back as the same start with `trustWorkspace` and `confirmRun`, and the server
// answers Claude Code's question in a one-off plain `claude` there, then starts the session. With the real Claude Code
// in a throwaway home against the fake provider (nothing reaches a model). Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, locateClaude, sleep } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''
const place = await throwaway('hn-trust-', { clean: true, quiet: true, ports: true, make: ['logs', 'proj', 'nope', 'repo/sub'], env: realClaude ? { CLAUDE_BIN: bin } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const proj = place.at('proj')
const nope = place.at('nope')
const repo = place.at('repo')
const sub = place.at('repo', 'sub')
execFileSync('git', ['init', '-q', repo])

// The folder's own setting: a SessionStart hook that notes which session ran it. Trusting the folder lets it run in the
// session that starts; the one-off that answers the question runs no hook at all.
const hookRan = place.at('hook-ran.jsonl')
mkdirSync(join(proj, '.claude'), { recursive: true })
writeFileSync(join(proj, '.claude', 'settings.json'), JSON.stringify({ hooks: { SessionStart: [{ hooks: [{ type: 'command', command: `cat >> ${hookRan}; echo >> ${hookRan}` }] }] } }))

/** Every request's messages, as text, for counting what reached the model. */
const heard: string[] = []
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake'), onMessages: (_sid, body) => heard.push(JSON.stringify(body.messages ?? [])) })
useProvider(claudeDir, fake.url)
trustFolders(claudeDir, [])

const hub = await import('../src/hub.ts')
const hooks = await import('../src/hooks.ts')
const { settings } = await import('../src/store.ts')
const { scanTtys: scanTerms, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { TRUST_WORDS, trustHost } = await import('../src/folder-trust.ts')
const TOKEN = 'test-device-token-folder-trust-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })

// What the one-off showed: every screen it read, for the words.
const screens: string[] = []
const readScreen = trustHost.terminalScreen
trustHost.terminalScreen = async (id) => {
  const shot = await readScreen(id)
  if (shot) screens.push(shot.text)
  return shot
}

const until = (what: string, check: () => unknown, ms = 45_000) => waitFor(what, check, { ms, every: 150 })
const call = daemon.call
const config = () => JSON.parse(readFileSync(join(claudeDir, '.claude.json'), 'utf8'))
/** The folders Claude Code's own file says are trusted. */
const trusted = (): string[] => Object.entries(config().projects ?? {}).filter(([, v]: [string, any]) => v?.hasTrustDialogAccepted === true).map(([k]) => k)
const times = (words: string) => heard.filter((m) => m.includes(words)).length
const chatsIn = async (folder: string) => ((await call('GET', '/api/overview')).json?.chats ?? []).filter((s: { workFolder?: string; directory?: string }) => JSON.stringify(s).includes(folder))
const flat = (s: string) => s.replace(/\s+/g, ' ').trim()
const logText = () => readdirSync(place.logs).map((f) => readFileSync(join(place.logs, f), 'utf8')).join('')

const timers: NodeJS.Timeout[] = []
before(async () => {
  if (skip) return
  // The hooks in this throwaway home only: they reach this test's daemon, never the owner's.
  hooks.setupIntegration()
  settings.claudeAgents = true
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 400), setInterval(pollClaudeAgents, 1000))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  // This home's background daemon, then only what this test started: its holders and claude processes.
  if (realClaude) await stopAgentDaemon(bin, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})

test('a start in a folder Claude Code hasn’t trusted is refused with its trust question, and starts nothing', { skip, timeout: 120_000 }, async () => {
  const words = '[Hypernova test] trust refused first words'
  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: words })
  assert.equal(r.status, 409, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'folder_untrusted', JSON.stringify(r.json))
  assert.equal(r.json.refusal.directory, proj)
  assert.deepEqual(r.json.refusal.caution, [...TRUST_WORDS])
  assert.match(r.json.refusal.sentence, /hasn’t been told to trust this folder/)
  assert.deepEqual(trusted(), [])
  await sleep(2000)
  assert.equal(times(words), 0)
  assert.deepEqual(await chatsIn(proj), [])
})

test('No: the client sends nothing more, so nothing is trusted and nothing starts', { skip, timeout: 120_000 }, async () => {
  const words = '[Hypernova test] trust declined first words'
  const r = await call('POST', '/api/chats', { workspacePath: nope, prompt: words })
  assert.equal(r.json?.refusal?.cause, 'folder_untrusted', JSON.stringify(r.json))
  await sleep(3000)
  assert.deepEqual(trusted(), [])
  assert.equal(times(words), 0)
  assert.deepEqual(await chatsIn(nope), [])
})

test('a trust without the server’s required confirm, or for another folder, is refused, and nothing is trusted or started', { skip, timeout: 120_000 }, async () => {
  const words = '[Hypernova test] trust unconfirmed first words'
  for (const confirmRun of [undefined, false, 'true']) {
    const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: words, trustWorkspace: proj, ...(confirmRun === undefined ? {} : { confirmRun }) })
    assert.equal(r.status, 403, JSON.stringify(r.json))
    assert.equal(r.json.refusal.cause, 'confirm_run')
  }
  for (const other of [nope, scratch]) {
    const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: words, trustWorkspace: other, confirmRun: true })
    assert.equal(r.status, 400, JSON.stringify(r.json))
    assert.equal(r.json.refusal.cause, 'trust_elsewhere')
  }
  assert.equal(screens.length, 0, 'no one-off Claude Code started')
  await sleep(2000)
  assert.deepEqual(trusted(), [])
  assert.equal(times(words), 0)
  assert.deepEqual(await chatsIn(proj), [])
})

test('a folder inside a repository whose root is above it is refused even with a confirm: Claude Code would trust the whole repository', { skip, timeout: 120_000 }, async () => {
  const words = '[Hypernova test] trust repository first words'
  const r = await call('POST', '/api/chats', { workspacePath: sub, prompt: words })
  assert.equal(r.status, 409, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'trust_refused')
  assert.ok(r.json.refusal.sentence.includes(`part of the repository at ${repo}`), r.json.refusal.sentence)
  const yes = await call('POST', '/api/chats', { workspacePath: sub, prompt: words, trustWorkspace: sub, confirmRun: true })
  assert.equal(yes.status, 409, JSON.stringify(yes.json))
  assert.equal(yes.json.refusal.cause, 'trust_refused')
  assert.equal(screens.length, 0, 'no one-off Claude Code started')
  assert.deepEqual(trusted(), [])
  assert.equal(times(words), 0)
})

test('Yes: the folder alone is trusted through Claude Code’s own question, then the session starts in the background and runs its prompt', { skip, timeout: 240_000 }, async (t) => {
  const words = '[Hypernova test] trusted then started first words'
  const t0 = Date.now()
  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: words, trustWorkspace: proj, confirmRun: true, askMode: 'default' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  // Claude Code's own file: this folder, and nothing above it.
  assert.deepEqual(trusted(), [proj])
  // The question the one-off answered was the real one, with Claude Code's words and this folder's path.
  // Claude Code 2.1.353 asks "Trust this folder?"; 2.1.337 to 2.1.352 drew "Accessing workspace:".
  const asked = screens.find((s) => s.includes('Trust this folder?') || s.includes('Accessing workspace:'))
  assert.ok(asked, 'the trust question was on the screen')
  for (const w of TRUST_WORDS) assert.ok(flat(asked).includes(flat(w)), w)
  assert.ok(asked.includes(proj))
  assert.ok(!/part of the repository/.test(asked))
  // Started as a `claude agents` job, and the prompt reached the model once.
  await until('the first prompt to reach the model', () => times(words) > 0, 90_000)
  assert.ok(hub.agentJobOf(id), 'a claude agents job')
  const transcript = hub.transcriptFile(hub.getChat(id)!.workFolder, id)
  await until('the first prompt in the transcript', () => existsSync(transcript) && readFileSync(transcript, 'utf8').includes(words))
  // Only the started session is listed: the one-off never shows.
  await sleep(1500)
  const shown = await chatsIn(proj)
  assert.deepEqual(shown.map((s: { ref: string }) => s.ref), [id], JSON.stringify(shown, null, 1) + '\n' + logText().split('\n').filter((l) => /trust|shared terminal|agents job/.test(l)).join('\n'))
  // The one-off left no transcript, and ran no hook of the folder's: every SessionStart noted is the started session's.
  const transcripts = readdirSync(join(claudeDir, 'projects'), { recursive: true }).map(String).filter((f) => f.endsWith('.jsonl'))
  assert.deepEqual(transcripts.map((f) => f.split('/').pop()), [`${id}.jsonl`])
  const ran = existsSync(hookRan) ? readFileSync(hookRan, 'utf8').split('\n').filter((l) => l.trim()).map((l) => JSON.parse(l).session_id) : []
  for (const s of ran) assert.equal(s, id, 'a hook ran in a session other than the started one')
  t.diagnostic(`SessionStart hooks noted: ${ran.length}; trusted and started in ${Date.now() - t0} ms`)
})
