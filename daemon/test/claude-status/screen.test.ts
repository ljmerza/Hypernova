// Reading Claude Code's /status, against its own screens as recorded from 2.1.327 and 2.1.326 in a
// throwaway home (test/fixtures/status-screens; the world's folder, the session id and the port made up).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { readStatusScreen } from '../../src/claude-status/screen.ts'
import { notOlderThan, fileOfName, issueOf, statusFacts } from '../../src/claude-status/view.ts'
import { screen } from './fake-host.ts'

const WORLD = '/tmp/hn-status-rec-'
const cfg = realpathSync(mkdtempSync(join(tmpdir(), 'hn-status-cfg-')))
test.after(() => rmSync(cfg, { recursive: true, force: true }))
const facts = (name: string) => {
  const s = readStatusScreen(screen(name))
  assert.equal(s.ok, true, `${name} reads as the Status tab`)
  return statusFacts(s, cfg)
}

test('2.1.327 with broken files: every problem with its file and Claude Code’s words', () => {
  const f = facts('327-problems.txt')
  assert.equal(f.version, '2.1.327')
  assert.equal(f.problemsShown, true)
  assert.deepEqual(f.signIn, { kind: 'auth_token', label: 'Auth token', value: 'ANTHROPIC_AUTH_TOKEN' })
  assert.equal(f.model, 'sonnet (claude-sonnet-5-5)')
  assert.deepEqual(f.settingSources, ['User settings', 'Command line arguments'])
  assert.equal(f.mcp, null)
  assert.equal(f.memory, null)
  assert.equal(f.moreProblems, 0)
  const files = f.problems.map((p) => p.file?.replace(/hn-status-rec-x+/, 'hn-status-rec-…') ?? null)
  assert.deepEqual(files, [
    join(cfg, 'settings.json'),
    `${WORLD}…/claude/agents/no-description.md`,
    `${WORLD}…/claude/agents/a-list.md`,
    `${WORLD}…/claude/output-styles/list-style.md`,
    null,
    null,
    null,
    join(cfg, 'keybindings.json'),
    join(cfg, 'keybindings.json'),
  ])
  assert.deepEqual(f.problems.map((p) => p.message), [
    'permissions.bogusKey isn\'t a permissions setting, so it\'s ignored',
    'not loaded: Missing required "description" field in frontmatter',
    'frontmatter: is a list or a single value, not a table',
    'frontmatter: is a list or a single value, not a table',
    'frontmatter: is a list or a single value, not a table',
    'frontmatter: did not parse as YAML (YAML Parse error: Unexpected character)',
    'frontmatter: is a list or a single value, not a table',
    'Unknown action "nonexistent:action" for "ctrl+shift+q" in Chat — this binding is ignored · Valid action namespaces: app:, strip:, history:, chat:, autocomplete:, confirm:, tabs:, transcript:, historySearch:, task:, theme:, help:, proactivityMenu:, attachments:, footer:, abovePrompt:,…',
    '"notakey" is not a modifier, so the binding "notakey+x" in Chat is ignored · Use ctrl, alt, shift, meta, or cmd before "+"; for keys pressed one after another, put a space between them, as in "ctrl+x ctrl+s"',
  ])
  assert.deepEqual(f.problems.slice(4, 7).map((p) => p.subject), ['/list-skill', '/broken-command', '/proj-command'])
  assert.deepEqual(f.problems[0]!.subject, 'User settings')
})

test('rows about the hidden terminal or the account aren’t taken; the rest are, in order', () => {
  const f = facts('327-problems.txt')
  const labels = f.rows.map((r) => r.label)
  assert.deepEqual(labels, ['Anthropic base URL', 'Managed settings (remote)', 'Organization policy', 'Auto mode server', 'Features'])
  for (const gone of ['Session ID', 'Session name', 'Peer address', 'cwd', 'Session kind', 'Email', 'Organization']) assert.ok(!labels.includes(gone), gone)
  assert.ok(!JSON.stringify(f).includes('0a1b2c3d-4e5f'), 'the session id is never taken')
})

test('2.1.327 with the installer’s warnings too: those come first, with no file', () => {
  const f = facts('327-installer-and-problems.txt')
  assert.equal(f.problems.length, 12)
  assert.deepEqual(f.problems.slice(0, 3).map((p) => [p.file, p.subject]), [[null, null], [null, null], [null, null]])
  assert.match(f.problems[0]!.message, /^Native installation exists but ~\/\.local\/bin is not in your PATH\. Run: echo 'export PATH=/)
  assert.equal(f.problems[1]!.message, 'Running native installation but config install method is \'not set\'')
})

test('more than ten: the ten shown, and how many more', () => {
  const f = facts('327-more-problems.txt')
  assert.equal(f.problems.length, 10)
  assert.equal(f.moreProblems, 7)
})

test('2.1.327 with nothing wrong: no problems, and it does list them', () => {
  const f = facts('327-clean.txt')
  assert.equal(f.problemsShown, true)
  assert.deepEqual(f.problems, [])
  assert.equal(readStatusScreen(screen('327-clean.txt')).diagnosticsShown, false)
})

test('the MCP summary, without its "/mcp" pointer', () => {
  assert.equal(facts('327-mcp.txt').mcp, '1 failed')
})

test('an API key: the kind and where it comes from, never a key', () => {
  const f = facts('327-api-key.txt')
  assert.deepEqual(f.signIn, { kind: 'api_key', label: 'API key', value: 'ANTHROPIC_API_KEY' })
  assert.ok(!JSON.stringify(f).includes('sk-ant'))
})

test('2.1.327 in a narrow terminal: paths cut across lines are joined whole', () => {
  const s = readStatusScreen(screen('327-narrow.txt'))
  assert.equal(s.ok, true)
  assert.equal(s.cut, false)
  const f = statusFacts(s, cfg)
  assert.equal(f.version, '2.1.327')
  assert.equal(f.problems.length, 9)
  assert.match(f.problems[1]!.file!, /^\/tmp\/hn-status-rec-x+\/claude\/agents\/no-description\.md$/)
  assert.deepEqual(f.settingSources, ['User settings', 'Command line arguments'])
  assert.match(f.rows.find((r) => r.label === 'Features')!.value, /\/advisor/)
})

test('a tab taller than the screen is read as far as it goes, and said to be cut', () => {
  // The narrow recording with its last lines gone, as a screen too short for the whole tab shows it.
  const lines = screen('327-narrow.txt').split('\n')
  const s = readStatusScreen(lines.slice(0, lines.length - 8).join('\n'))
  assert.equal(s.ok, true)
  assert.equal(s.cut, true)
  assert.equal(statusFacts(s, cfg).problems.length, 8)
})

test('2.1.326: no problems list, so none is "not shown", and its installer warnings still read', () => {
  const clean = facts('326-clean.txt')
  assert.equal(clean.version, '2.1.326')
  assert.equal(clean.problemsShown, false)
  assert.deepEqual(clean.problems, [])
  const diag = facts('326-diagnostics.txt')
  assert.equal(diag.problemsShown, false)
  assert.equal(diag.problems.length, 3)
  assert.match(diag.problems[2]!.message, /^claude command at \/tmp\/hn-status-rec-x+\/home\/\.local\/bin\/claude missing or broken/)
})

test('a screen that isn’t the Status tab is not read', () => {
  for (const name of ['327-start.txt', '327-typed.txt']) assert.equal(readStatusScreen(screen(name)).ok, false, name)
  assert.equal(readStatusScreen('').ok, false)
})

test('a /name’s file is told from Claude Code’s folder: a skill, then a command, else none', () => {
  mkdirSync(join(cfg, 'skills', 'tidy'), { recursive: true })
  writeFileSync(join(cfg, 'skills', 'tidy', 'SKILL.md'), '---\n- a\n---\n')
  mkdirSync(join(cfg, 'commands', 'team'), { recursive: true })
  writeFileSync(join(cfg, 'commands', 'team', 'ship.md'), '---\n- a\n---\n')
  writeFileSync(join(cfg, 'commands', 'plain.md'), '---\n- a\n---\n')
  assert.equal(fileOfName('tidy', cfg), join(cfg, 'skills', 'tidy', 'SKILL.md'))
  assert.equal(fileOfName('team:ship', cfg), join(cfg, 'commands', 'team', 'ship.md'))
  assert.equal(fileOfName('plain', cfg), join(cfg, 'commands', 'plain.md'))
  assert.equal(fileOfName('plugin:other', cfg), null)
  assert.equal(fileOfName('../etc', cfg), null)
  assert.deepEqual(issueOf('/tidy frontmatter: is a list or a single value, not a table', cfg), {
    file: join(cfg, 'skills', 'tidy', 'SKILL.md'), subject: '/tidy', message: 'frontmatter: is a list or a single value, not a table',
  })
})

test('problems of other kinds: a large memory file, the sandbox, another settings source', () => {
  assert.deepEqual(issueOf('Large /home/someone/CLAUDE.md will impact performance (45.1k chars > 40.0k)', cfg), {
    file: '/home/someone/CLAUDE.md', subject: null, message: 'Large /home/someone/CLAUDE.md will impact performance (45.1k chars > 40.0k)',
  })
  assert.deepEqual(issueOf('Sandbox not running: bubblewrap is missing', cfg), { file: null, subject: 'Sandbox not running', message: 'bubblewrap is missing' })
  assert.deepEqual(issueOf('Project settings: hooks is ignored outside hooks', cfg), { file: null, subject: 'Project settings', message: 'hooks is ignored outside hooks' })
})

test('anything secret-looking is masked, as tool rows are', () => {
  const p = issueOf('Keybindings: bad binding near sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789', cfg)
  assert.ok(!p.message.includes('abcdefghijklmnop'))
  assert.match(p.message, /•••/)
  const s = readStatusScreen(screen('327-clean.txt').replace('http://127.0.0.1:48279', 'http://user:hunter22@127.0.0.1:48279'))
  const row = statusFacts(s, cfg).rows.find((r) => r.label === 'Anthropic base URL')!
  assert.ok(!row.value.includes('hunter22'))
})

test('a subscription’s sign-in, and one that isn’t in use, as /status writes them', () => {
  const sub = readStatusScreen(screen('327-clean.txt').replace('  Auth token:                 ANTHROPIC_AUTH_TOKEN', '  Login method:               Claude Max account'))
  assert.deepEqual(statusFacts(sub, cfg).signIn, { kind: 'subscription', label: 'Login method', value: 'Claude Max account' })
  const unused = readStatusScreen(screen('327-clean.txt').replace('ANTHROPIC_AUTH_TOKEN', 'ANTHROPIC_AUTH_TOKEN · not in use'))
  assert.deepEqual(statusFacts(unused, cfg).signIn, { kind: 'none', label: null, value: null })
})

test('versions are compared by number', () => {
  assert.equal(notOlderThan('2.1.327', '2.1.327'), true)
  assert.equal(notOlderThan('2.1.400', '2.1.327'), true)
  assert.equal(notOlderThan('2.2.0', '2.1.327'), true)
  assert.equal(notOlderThan('2.1.326', '2.1.327'), false)
  assert.equal(notOlderThan('2.1.99', '2.1.327'), false)
  assert.equal(notOlderThan(null, '2.1.327'), false)
})
