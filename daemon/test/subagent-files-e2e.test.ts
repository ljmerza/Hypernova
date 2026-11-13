// Where the real Claude Code puts a session's subagent transcripts and large tool results, and that the daemon finds them, with a
// session resumed from another folder of the same repository (a git worktree). Claude Code 2.1.322 kept that session's transcript
// and its agents in the first folder's project folder but saved a large tool result under the second's; 2.1.323 keeps them all
// together (docs/DECISIONS.md, "Claude Code 2.1.323"). `claude -p` in a throwaway home against the fake provider; nothing reaches
// a model. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync, spawn } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { homedir, tmpdir } from 'node:os'
import { dirname, join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const skip = realClaude ? false : 'Claude Code isn’t installed here'
const bin = realClaude ? realpathSync(realClaude) : ''
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-subfiles-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
const other = join(scratch, 'proj-other')
for (const d of ['home', 'tmp', 'claude', 'proj', 'logs']) mkdirSync(join(scratch, d), { recursive: true })
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
  HOME: join(scratch, 'home'),
  TMPDIR: join(scratch, 'tmp'),
  HYPERNOVA_LAN_PORT: '0',
})

const T = '[Hypernova test]'
const text = (m: any): string => (typeof m?.content === 'string' ? m.content : (m?.content ?? []).map((b: any) => (b.type === 'text' ? b.text : '')).join('\n'))
const { startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // The second turn: a command with a large output, then an agent, then words. The agent's own request answers at once.
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    if (text(users[0]).includes('AGENT-TASK')) return { blocks: [{ text: 'agent finished' }], outputTokens: 5 }
    const at = users.findLastIndex((m: any) => text(m).includes(T))
    if (!text(users[at]).includes('second turn')) return { blocks: [{ text: 'first reply' }], outputTokens: 5 }
    const done = users.slice(at).flatMap((m: any) => (Array.isArray(m.content) ? m.content : [])).filter((b: any) => b.type === 'tool_result').length
    const steps = [
      { tool: 'Bash', input: { command: 'seq 1 60000', description: 'Count' } },
      { tool: 'Agent', input: { description: 'Small task', prompt: 'AGENT-TASK: say you finished', subagent_type: 'general-purpose' } },
    ]
    return done < steps.length ? { blocks: [steps[done]], outputTokens: 5 } : { blocks: [{ text: 'second reply' }], outputTokens: 5 }
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }, disableAllHooks: true }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true }, [other]: { hasTrustDialogAccepted: true } } }))

const hub = await import('../src/hub.ts')
const agents = await import('../src/agents.ts')

const env = { ...process.env, DISABLE_AUTOUPDATER: '1', CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1' }
/** `claude -p` in [cwd], waited for without blocking the fake provider in this process. */
function claudeP(cwd: string, args: string[]): Promise<any> {
  return new Promise((ok, fail) => {
    const p = spawn(bin, ['-p', ...args, '--allowedTools', 'Bash,Agent', '--output-format', 'json'], { cwd, env, stdio: ['ignore', 'pipe', 'pipe'] })
    let out = ''
    let err = ''
    p.stdout.on('data', (c) => (out += c))
    p.stderr.on('data', (c) => (err += c))
    const timer = setTimeout(() => p.kill('SIGKILL'), 120_000)
    p.on('close', () => {
      clearTimeout(timer)
      try {
        ok(JSON.parse(out))
      } catch {
        fail(new Error(`claude -p said: ${out.slice(-400)} ${err.slice(-400)}`))
      }
    })
  })
}
const git = (...a: string[]) => execFileSync('git', ['-c', 'user.email=t@example.invalid', '-c', 'user.name=t', ...a], { cwd: proj, env: { ...env, GIT_CONFIG_NOSYSTEM: '1' }, stdio: 'pipe' })
/** Its version, as `claude --version` says it: [major, minor, patch]. */
const version = (): number[] => (/(\d+)\.(\d+)\.(\d+)/.exec(execFileSync(bin, ['--version'], { env, encoding: 'utf8' })) ?? []).slice(1).map(Number)
const atLeast = (v: number[], w: number[]) => v[0]! !== w[0]! ? v[0]! > w[0]! : v[1]! !== w[1]! ? v[1]! > w[1]! : v[2]! >= w[2]!

after(async () => {
  fake.server.closeAllConnections?.()
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

test('a session resumed from another folder: its agents and its saved output are next to its transcript, and the daemon finds them', { skip, timeout: 240_000 }, async () => {
  git('init', '-q')
  writeFileSync(join(proj, 'a.txt'), 'a\n')
  git('add', '.')
  git('commit', '-qm', 'a')
  git('worktree', 'add', '-q', other)

  const first = await claudeP(proj, [`${T} first turn`])
  assert.equal(first.result, 'first reply')
  const second = await claudeP(other, ['--resume', first.session_id, `${T} second turn`])
  assert.equal(second.result, 'second reply')
  const id = first.session_id as string
  assert.equal(second.session_id, id, 'the same session')

  // Its transcript stays where it began.
  const transcriptPath = hub.transcriptPathFor(proj, id)
  assert.ok(existsSync(transcriptPath), 'the transcript is in the first folder’s project folder')
  const folder = join(dirname(transcriptPath), id)

  // The agent: in the session's own subagents folder, and the daemon reads it from there.
  const r = hub.upsertSession(id, { cwd: other, transcriptPath, origin: 'terminal', state: 'idle' })
  hub.ensureParsed(r)
  const files = readdirSync(join(folder, 'subagents')).filter((f) => /^agent-.+\.jsonl$/.test(f))
  assert.equal(files.length, 1, 'one agent transcript')
  const agentId = files[0]!.slice('agent-'.length, -'.jsonl'.length)
  assert.equal(agents.agentFile(id, agentId), realpathSync(join(folder, 'subagents', files[0]!)))
  assert.ok(JSON.stringify(agents.agentEvents(id, agentId)?.events ?? []).includes('agent finished'), 'its events are read')

  // The large output: Claude Code names the file it saved it in.
  const saved = /saved to: (\S+)/.exec(readFileSync(transcriptPath, 'utf8'))?.[1]?.replace(/\\n.*$/, '')
  assert.ok(saved && existsSync(saved), `the saved output is where the transcript says: ${saved}`)
  if (atLeast(version(), [2, 1, 323])) assert.equal(dirname(saved!), join(folder, 'tool-results'), 'beside the transcript')
  assert.ok(!existsSync(join(dirname(hub.transcriptPathFor(other, id)), id, 'subagents')), 'no agents under the second folder')
})
