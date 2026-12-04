// Claude Code's own /status read by the daemon, with the real Claude Code in a throwaway home against the
// stand-in provider: a broken agent, skill, command, style and keybinding file and a settings mistake in its
// folder, GET /api/engines/health-report through the real HTTP side, and the probe's hidden terminal. Proves the
// problems arrive each with its file, that no prompt reaches the provider, and that nothing is left behind.
// HN_E2E_CLAUDE names another build (2.1.326 has no problems list: then it must say so, not "none").
// Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, readFileSync, readdirSync, symlinkSync, writeFileSync } from 'node:fs'
import { basename, join } from 'node:path'
import { CLAUDE_MISSING, locateClaude } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, useProvider } from './helpers/kit.ts'

const located = locateClaude()
const place = await throwaway('hn-cc-status-', { clean: true, quiet: true, ports: true })
const scratch = place.dir
/** The holder answers the folder-trust question only for a program called claude, as it's always installed: a build named by its version gets a link of that name. */
const realClaude = ((found) => {
  if (!found || basename(found) === 'claude') return found
  mkdirSync(join(scratch, 'bin'), { recursive: true })
  symlinkSync(found, join(scratch, 'bin', 'claude'))
  return join(scratch, 'bin', 'claude')
})(located)
if (realClaude) process.env.CLAUDE_BIN = realClaude
const claudeDir = place.claude!
const API = place.api!

const { launchStub: startFake } = await import('./fake-provider/server.ts')
const prompts: string[] = []
const fake = await startFake({ dir: join(scratch, 'fake'), onMessages: (sid) => void prompts.push(sid) })
useProvider(claudeDir, fake.url, { permissions: { allow: [], notASetting: true } })
trustFolders(claudeDir, [])
// What's broken, in Claude Code's own folder: the probe reads in a hidden folder of its own, so a project's isn't seen.
const put = (rel: string, text: string) => {
  mkdirSync(join(claudeDir, rel, '..'), { recursive: true })
  writeFileSync(join(claudeDir, rel), text)
}
put('agents/no-description.md', '---\nname: no-description\n---\n[Hypernova test] an agent with no description.\n')
put('agents/a-list.md', '---\n- one\n- two\n---\n[Hypernova test] an agent whose front matter is a list.\n')
put('skills/list-skill/SKILL.md', '---\n- one\n---\n[Hypernova test] a skill whose front matter is a list.\n')
put('commands/broken-command.md', '---\ndescription: "unterminated\nallowed-tools: [\n---\n[Hypernova test] a command.\n')
put('output-styles/list-style.md', '---\n- one\n---\n[Hypernova test] a style.\n')
put('keybindings.json', JSON.stringify({ bindings: [{ context: 'Chat', bindings: { 'ctrl+shift+q': 'nonexistent:action' } }] }))

const { openListeners: startServers } = await import('../src/http.ts')
const { STATUS_PROBE_HOME: STATUS_DIR } = await import('../src/claude-status.ts')
const hub = await import('../src/hub.ts')
const terms = await import('../src/terms.ts')
const TOKEN = 'test-device-token-claude-status-0123456789'
// The test opens the listeners itself; the kit only pairs the phone and closes them at the end.
const { call } = await pairedDaemon({ token: TOKEN, phone: { name: 'Phone', model: 'P' }, start: 'later' })

let closeServers: (() => Promise<void>) | null = null
after(async () => {
  await closeServers?.()
  if (realClaude) await stopAgentDaemon(realClaude, scratch)
  endRecorded([join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})

/** Every file under [dir], as paths from it. */
const filesUnder = (dir: string): string[] => (existsSync(dir) ? readdirSync(dir, { recursive: true }).map(String) : [])

test('real Claude Code: /status read by the server, problems each with its file, no prompt sent', { skip: realClaude ? false : CLAUDE_MISSING, timeout: 120_000 }, async () => {
  closeServers = startServers()
  for (let i = 0; i < 100; i++) {
    try {
      if ((await fetch(`http://127.0.0.1:${API}/api/health`)).ok) break
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
  const transcriptsBefore = filesUnder(join(claudeDir, 'projects')).filter((f) => f.endsWith('.jsonl'))
  // What the daemon does meanwhile: find holders and read Claude Code's registry. No session ever shows.
  const shown: string[] = []
  const watch = setInterval(() => {
    terms.scanTtys()
    hub.scanRegistry()
    for (const v of hub.listChats()) shown.push(v.ref)
  }, 100)
  let r: Awaited<ReturnType<typeof call>>
  try {
    r = await call('GET', '/api/engines/health-report?engine=claude')
  } finally {
    clearInterval(watch)
  }
  assert.deepEqual(shown, [], 'the hidden terminal is never listed as a session')
  assert.equal(r.status, 200, r.text)
  const s = r.json
  assert.equal(s.trouble, null, `read: ${s.trouble}`)
  assert.equal(s.present, true)
  assert.match(s.release, /^\d+\.\d+\.\d+$/)
  assert.ok(typeof s.moment === 'number')
  assert.deepEqual(s.signIn, { category: 'auth_token', caption: 'Auth token', setTo: 'ANTHROPIC_AUTH_TOKEN' })
  assert.ok(s.settingSources.includes('User settings'), JSON.stringify(s.settingSources))
  assert.ok(typeof s.llm === 'string' && s.llm.length > 0)
  const [maj, min, patch] = s.release.split('.').map(Number)
  const lists = maj > 2 || (maj === 2 && (min > 1 || (min === 1 && patch >= 327)))
  assert.equal(s.problemsShown, lists)
  const fileOf = (end: string) => s.problems.find((p: any) => p.document?.endsWith(end))
  if (lists) {
    assert.ok(fileOf('/agents/no-description.md'), JSON.stringify(s.problems, null, 1))
    assert.match(fileOf('/agents/no-description.md').sentence, /^not loaded: Missing required "description" field/)
    assert.ok(fileOf('/agents/a-list.md'))
    assert.ok(fileOf('/output-styles/list-style.md'))
    assert.ok(fileOf('/skills/list-skill/SKILL.md'), 'the skill named /list-skill is told from its folder')
    assert.ok(fileOf('/commands/broken-command.md'), 'and the command from its')
    assert.match(fileOf('/keybindings.json').sentence, /Unknown action "nonexistent:action"/)
    assert.match(fileOf('/settings.json').sentence, /notASetting/)
  } else {
    assert.ok(!fileOf('/agents/no-description.md'), 'an older version says nothing of the files, and the page says it isn’t shown')
  }
  // No turn: nothing reached the provider, and no transcript was left in the probe's folder or anywhere else.
  assert.deepEqual(prompts, [])
  const after = filesUnder(join(claudeDir, 'projects')).filter((f) => f.endsWith('.jsonl'))
  assert.deepEqual(after, transcriptsBefore)
  // Its terminal is gone (its holder's file goes a moment after it ends).
  const TERMS = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  const held = () => filesUnder(TERMS).filter((f) => f.endsWith('.json') || f.endsWith('.spec'))
  for (let i = 0; i < 50 && held().length > 0; i++) await new Promise((res) => setTimeout(res, 100))
  assert.deepEqual(held(), [], 'the hidden terminal was ended')
  assert.ok(existsSync(STATUS_DIR), 'it read in a folder of its own')
  // Opening the page again answers from what's kept: no second terminal.
  const again = await call('GET', '/api/engines/health-report?engine=claude')
  assert.equal(again.json.moment, s.moment)
})
