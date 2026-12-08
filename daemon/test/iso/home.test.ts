// An isolated session's ~/.claude as an allowlist (docs/SECURITY-MODEL.md, "Isolated sessions"): only the listed
// files and folders, nothing that carries a credential, our hooks in and the server's own loopback hooks out.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, symlinkSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { ALLOW_DIRS, REC_DIRS, pickMcp, prepareHome, sessionSettings } from '../../src/iso/home.ts'

const SECRET = 'S3cr3t-hook'

test('settings: loopback hooks, helpers, the status line and secret env out; our hooks in', () => {
  const owner = {
    model: 'opus',
    env: { ANTHROPIC_AUTH_TOKEN: 'sk-planted', MY_API_KEY: 'k', GITHUB_TOKEN: 'g', EDITOR: 'vim' },
    apiKeyHelper: '/bin/key', awsCredentialExport: 'x', statusLine: { type: 'command', command: 'bash ~/.x.sh' }, disableAllHooks: true,
    hooks: {
      PreToolUse: [{ matcher: '*', hooks: [{ type: 'http', url: 'http://127.0.0.1:47322/hooks/real-secret', timeout: 10 }, { type: 'command', command: 'mine.sh' }] }],
      Stop: [{ hooks: [{ type: 'http', url: 'http://localhost:47322/hooks/x' }] }],
    },
  }
  const s = sessionSettings(owner, SECRET) as any
  const text = JSON.stringify(s)
  for (const gone of ['sk-planted', 'real-secret', '/bin/key', '.x.sh', 'MY_API_KEY', 'GITHUB_TOKEN']) assert.ok(!text.includes(gone), `${gone} is out`)
  assert.equal(s.env.EDITOR, 'vim', 'plain env kept')
  assert.equal(s.model, 'opus')
  assert.equal(s.disableAllHooks, undefined)
  assert.equal(s.skipDangerousModePermissionPrompt, true)
  assert.deepEqual(s.hooks.PreToolUse[0].hooks, [{ type: 'command', command: 'mine.sh' }], 'the owner’s own hook kept')
  assert.equal(s.hooks.PreToolUse[1].hooks[0].url, `http://127.0.0.1:47322/hooks/${SECRET}`)
  assert.equal(s.hooks.PreToolUse[1].matcher, '*')
  assert.equal(s.hooks.Stop.length, 1, 'the loopback Stop hook replaced by ours')
  assert.equal(s.hooks.PermissionRequest[0].hooks[0].timeout, 660)
  assert.equal(s.hooks.SessionStart[0].hooks[0].type, 'command', 'SessionStart is a command (no http hook there)')
  assert.match(s.hooks.SessionStart[0].hooks[0].command, new RegExp(`/hooks/${SECRET}$`))
})

test('MCP: only the user’s servers and this folder’s, never another folder’s or anything else', () => {
  const dir = mkdtempSync(join(tmpdir(), 'iso-home-'))
  const file = join(dir, '.claude.json')
  writeFileSync(file, JSON.stringify({ oauthAccount: { emailAddress: 'a@b' }, mcpServers: { u: { command: 'u' } },
    projects: { '/p': { mcpServers: { l: { command: 'l' } }, history: ['x'] }, '/q': { mcpServers: { other: {} } } } }))
  assert.deepEqual(pickMcp(file, '/p'), { user: { u: { command: 'u' } }, local: { l: { command: 'l' } } })
  assert.deepEqual(pickMcp(file, '/r'), { user: { u: { command: 'u' } }, local: {} })
  symlinkSync(file, join(dir, 'link.json'))
  assert.deepEqual(pickMcp(join(dir, 'link.json'), '/p'), { user: {}, local: {} }, 'a link is not followed')
})

test('the run folder: fresh, allowlisted, plugins/data masked, memory copied, nothing else', () => {
  const top = realpathSync(mkdtempSync(join(tmpdir(), 'iso-home-')))
  const claude = join(top, 'claude')
  for (const d of ['skills/s', 'plugins/data/p', 'agents', 'projects/-p/memory', 'projects/-q', 'sessions']) mkdirSync(join(claude, d), { recursive: true })
  writeFileSync(join(claude, 'CLAUDE.md'), '# mine\n')
  writeFileSync(join(claude, '.credentials.json'), '{"planted":true}')
  writeFileSync(join(claude, 'history.jsonl'), 'secret history\n')
  writeFileSync(join(claude, 'projects', '-p', 'memory', 'MEMORY.md'), 'remember\n')
  writeFileSync(join(claude, 'projects', '-q', 'other.jsonl'), 'x\n')
  symlinkSync('/etc/passwd', join(claude, 'keybindings.json'))
  const runDir = join(top, 'run1')
  const p = prepareHome({ runDir, claudeDir: claude, configFile: join(top, 'none.json'), home: '/home/u', cwd: '/p', slug: '-p', secret: SECRET })
  assert.throws(() => prepareHome({ runDir, claudeDir: claude, configFile: '', home: '/home/u', cwd: '/p', slug: '-p', secret: SECRET }), /EEXIST/, 'never reused')
  assert.equal(statSync(runDir).mode & 0o777, 0o700)
  const top1 = readdirSync(join(runDir, 'claude')).sort()
  assert.deepEqual(top1, ['CLAUDE.md', 'agents', 'plugins', 'settings.json', 'skills', ...REC_DIRS].sort(), 'only the allowlist')
  assert.ok(!existsSync(join(runDir, 'claude', 'keybindings.json')), 'a linked file isn’t copied')
  assert.deepEqual(p.overlays.map((o) => o.folder), ['skills', 'plugins', 'agents'])
  assert.ok(ALLOW_DIRS.includes('plugins'))
  assert.ok(p.mounts.some((m) => m.dst === '/home/u/.claude/plugins/data' && m.readonly), 'plugins/data masked')
  assert.ok(p.mounts.some((m) => m.dst === '/host-claude/mcp.json' && m.readonly))
  assert.ok(p.mounts.some((m) => m.dst === '/run/hn' && m.readonly), 'the socket folder is read-only inside')
  assert.equal(readFileSync(join(runDir, 'rec', 'projects', '-p', 'memory', 'MEMORY.md'), 'utf8'), 'remember\n')
  assert.ok(!existsSync(join(runDir, 'rec', 'projects', '-q')), 'another project’s files stay out')
  const all = JSON.stringify(p) + readdirSync(runDir, { recursive: true }).join('\n')
  assert.ok(!all.includes('.credentials') && !all.includes('history.jsonl'), 'no credentials or history')
})
