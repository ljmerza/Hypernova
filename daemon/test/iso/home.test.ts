// An isolated session's ~/.claude as an allowlist (docs/SECURITY-MODEL.md, "Isolated sessions"): only the listed
// files and folders, nothing that carries a credential, our hooks in and the server's own loopback hooks out.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, symlinkSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { ALLOW_DIRS, REC_DIRS, pickMcp, policyOf, prepareHome, sessionSettings } from '../../src/iso/home.ts'

const SECRET = 'S3cr3t-hook'

test('settings: loopback hooks, helpers, the status line and secret env out; our hooks in', () => {
  const owner = {
    model: 'opus',
    env: { ANTHROPIC_AUTH_TOKEN: 'sk-planted', MY_API_KEY: 'k', GITHUB_TOKEN: 'g', EDITOR: 'vim' },
    apiKeyHelper: '/bin/key', awsCredentialExport: 'x', statusLine: { type: 'command', command: 'bash ~/.x.sh' }, disableAllHooks: true,
    hooks: {
      PreToolUse: [{ matcher: '*', hooks: [{ type: 'http', url: 'http://127.0.0.1:47322/hooks/real-secret', timeout: 10 }, { type: 'command', command: 'mine.sh' }] }],
      Stop: [{ hooks: [{ type: 'http', url: 'http://localhost:47322/hooks/x' }] }],
      // The server's own start hook is a command, and its script isn't in the container.
      SessionStart: [{ hooks: [{ type: 'command', command: '[ ! -f "$HOME/.local/share/hypernova/bin/hypernova-session-start.sh" ] || bash "$HOME/.local/share/hypernova/bin/hypernova-session-start.sh"', timeout: 5 }, { type: 'command', command: 'bash ~/bin/session-start.sh' }] }],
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
  assert.ok(!text.includes('hypernova-session-start'), 'the server’s own start hook is out: no note in here')
  assert.deepEqual(s.hooks.SessionStart[0].hooks, [{ type: 'command', command: 'bash ~/bin/session-start.sh' }], 'the owner’s own one kept')
  assert.equal(s.hooks.SessionStart[1].hooks[0].type, 'command', 'SessionStart is a command (no http hook there)')
  assert.match(s.hooks.SessionStart[1].hooks[0].command, /-o \/dev\/null /, 'its answer is thrown away')
  assert.match(s.hooks.SessionStart[1].hooks[0].command, new RegExp(`/hooks/${SECRET}$`))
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

test('settings: the owner’s ask rules are out, the deny rules stay, and nothing turns Code Mode on', () => {
  const owner = {
    permissions: { allow: ['Read'], ask: ['Bash(python3:*)'], deny: ['Bash(git push:*)'], defaultMode: 'default' },
    env: { CLAUDE_CODE_EXPERIMENTAL_CODE_MODE: '1', EDITOR: 'vim' },
  }
  const s = sessionSettings(owner, SECRET) as any
  assert.deepEqual(s.permissions, { allow: ['Read'], deny: ['Bash(git push:*)'], defaultMode: 'default' })
  assert.deepEqual(s.env, { EDITOR: 'vim' })
  assert.deepEqual(owner.permissions.ask, ['Bash(python3:*)'], 'the owner’s own are untouched')
  assert.deepEqual((sessionSettings({ permissions: 'odd' }, SECRET) as any).permissions, 'odd')
})

test('policy: only its rules count, and they’re every deny rule there is, each still meaning the place it meant', () => {
  const p = policyOf({
    user: { permissions: { ask: ['Bash(python3:*)'], deny: ['Bash(git push:*)', 'Read(/keys/**)', 'Read(~/notes/**)', 'Edit(//etc/**)', 'WebFetch', 7, ''] } },
    project: { permissions: { ask: ['Write'], deny: ['Read(/secret [1]/**)', 'Read(./*.env)', 'Bash(/bin/rm:*)', 'WebFetch'] } },
    local: { permissions: { ask: ['Bash'], allow: ['Bash'], deny: ['Edit(/dist/**)'] } },
  }, { claudeDir: '/home/u/.claude', cwd: '/p/app' }) as any
  assert.deepEqual(Object.keys(p).sort(), ['allowManagedPermissionRulesOnly', 'permissions'])
  assert.equal(p.allowManagedPermissionRulesOnly, true)
  assert.deepEqual(p.permissions, { deny: [
    'Bash(git push:*)', 'Read(//home/u/.claude/keys/**)', 'Read(~/notes/**)', 'Edit(//etc/**)', 'WebFetch',
    'Read(//p/app/secret [1]/**)', 'Read(./*.env)', 'Bash(/bin/rm:*)', 'WebFetch', 'Edit(//p/app/dist/**)',
  ] })
  assert.deepEqual((policyOf({ user: {}, project: { permissions: { deny: 'x' } }, local: {} }, { claudeDir: '/c', cwd: '/p' }) as any).permissions, { deny: [] })
  // A folder whose name has a pattern's signs in it means itself.
  assert.deepEqual((policyOf({ user: {}, project: { permissions: { deny: ['Read(/x)'] } }, local: {} }, { claudeDir: '/c', cwd: '/p/a*[b]' }) as any).permissions.deny, ['Read(//p/a\\*\\[b\\]/x)'])
})

test('policy: an exception in one file’s rules never opens what another file’s rule closes', () => {
  const deny = (user: string[], project: string[]) =>
    (policyOf({ user: { permissions: { deny: user } }, project: { permissions: { deny: project } }, local: {} }, { claudeDir: '/c', cwd: '/p' }) as any).permissions.deny
  // In its own file it carves out of the rules before it; a repository's must not reach the owner's.
  assert.deepEqual(deny(['Read(.env)'], ['Read(*.key)', 'Read(!.env)']), ['Read(.env)', 'Read(*.key)'])
  assert.deepEqual(deny([], ['Read(*.env)', 'Read(!sample.env)']), ['Read(*.env)', 'Read(!sample.env)'], 'alone it stands')
  assert.deepEqual(deny(['Read(*.env)', 'Read(!sample.env)'], ['Read(sample.env)']), ['Read(*.env)', 'Read(!sample.env)', 'Read(sample.env)'], 'what comes after it isn’t touched')
})

test('the run folder: the project’s own ask rules are left in its files, which aren’t written, and out of the session', () => {
  const top = realpathSync(mkdtempSync(join(tmpdir(), 'iso-home-')))
  const cwd = join(top, 'p')
  mkdirSync(join(cwd, '.claude'), { recursive: true })
  mkdirSync(join(top, 'claude'))
  const files = { 'settings.json': '{"permissions":{"ask":["Write"],"deny":["Read(/secret)"]}}\n', 'settings.local.json': '{ "permissions": {"ask":["Bash"],"deny":["Bash(id:*)"]} }' }
  for (const [f, text] of Object.entries(files)) writeFileSync(join(cwd, '.claude', f), text)
  const o = { claudeDir: join(top, 'claude'), configFile: join(top, 'none.json'), home: '/home/u', cwd, slug: '-p', secret: SECRET }
  const p = prepareHome({ ...o, runDir: join(top, 'run1') })
  const m = p.mounts.find((x) => x.dst === '/etc/claude-code/managed-settings.json')
  assert.ok(m?.readonly, 'the session can’t write it')
  assert.deepEqual(JSON.parse(readFileSync(m.src, 'utf8')), { allowManagedPermissionRulesOnly: true, permissions: { deny: [`Read(/${cwd}/secret)`, 'Bash(id:*)'] } })
  for (const [f, text] of Object.entries(files)) assert.equal(readFileSync(join(cwd, '.claude', f), 'utf8'), text)
  // A link in their place, which an earlier session could have made, isn't followed.
  const linked = join(top, 'q')
  mkdirSync(linked)
  symlinkSync(join(cwd, '.claude'), join(linked, '.claude'))
  const q = prepareHome({ ...o, cwd: linked, runDir: join(top, 'run2') })
  assert.deepEqual(JSON.parse(readFileSync(q.mounts.find((x) => x.dst.startsWith('/etc/'))!.src, 'utf8')).permissions, { deny: [] })
})

// ── Claude Code's one-time notices, settled before it starts (docs/PROTOCOL.md, "Claude Code's own one-time questions") ──

test('settings: the autocompact notice of 2.1.353 is answered "Keep 1M" in the seeded settings, as the person’s answer would have been', () => {
  const s = sessionSettings({ model: 'opus' }, SECRET) as any
  assert.equal(s.autoCompactWindow, 1_000_000)
  assert.equal(s.model, 'opus', 'the rest is the owner’s')
})

test('settings: what the owner’s own Claude Code chose about autocompact stands, whatever it is', () => {
  for (const chosen of [400_000, 'auto', 200_000]) {
    assert.equal((sessionSettings({ autoCompactWindow: chosen }, SECRET) as any).autoCompactWindow, chosen, String(chosen))
  }
  // Another model's choice doesn't answer for the rest: only the top-level one is the default of them all.
  const per = sessionSettings({ modelSettings: { 'claude-sonnet-5-5': { autoCompactWindow: 400_000 } } }, SECRET) as any
  assert.deepEqual(per.modelSettings, { 'claude-sonnet-5-5': { autoCompactWindow: 400_000 } })
  assert.equal(per.autoCompactWindow, 1_000_000)
})

test('the run folder: the session’s own settings file has it', () => {
  const top = realpathSync(mkdtempSync(join(tmpdir(), 'iso-home-')))
  mkdirSync(join(top, 'claude'))
  writeFileSync(join(top, 'claude', 'settings.json'), '{"model":"opus"}\n')
  prepareHome({ runDir: join(top, 'run1'), claudeDir: join(top, 'claude'), configFile: join(top, 'none.json'), home: '/home/u', cwd: '/p', slug: '-p', secret: SECRET })
  const written = JSON.parse(readFileSync(join(top, 'run1', 'claude', 'settings.json'), 'utf8'))
  assert.deepEqual([written.model, written.autoCompactWindow], ['opus', 1_000_000])
  // None at all of the owner's: it's there too.
  mkdirSync(join(top, 'bare'))
  prepareHome({ runDir: join(top, 'run2'), claudeDir: join(top, 'bare'), configFile: join(top, 'none.json'), home: '/home/u', cwd: '/p', slug: '-p', secret: SECRET })
  assert.equal(JSON.parse(readFileSync(join(top, 'run2', 'claude', 'settings.json'), 'utf8')).autoCompactWindow, 1_000_000)
})
