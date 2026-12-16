import { tempDir } from '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { spawnSync } from 'node:child_process'
import { openIntegration, SETTINGS_REFUSAL, editedBlockMessage } from '../../src/hooks/integration.ts'
import { fakeBin, fakeIntegration, pretty, PREFIX, type FakeIntegration } from '../hooks-support/integration-host.ts'

const URL_NOW = PREFIX + 'current-secret-0123'
const REQUIRED = ['PermissionRequest', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'UserPromptSubmit', 'Stop', 'Notification', 'SessionStart', 'SessionEnd']
const OPTIONAL = ['StopFailure', 'SubagentStop', 'PermissionDenied']
const TOOL = new Set(['PermissionRequest', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'PermissionDenied'])
const START_MARK = '# >>> hypernova shared terminals'

/** Change 3: our SessionStart entry is a command running our script (from `support`), timeout 5. */
const ELSEWHERE = '/elsewhere/hypernova'
function startCommand(support: string): string {
  const p = `"${path.join(support, 'bin', 'hypernova-session-start.sh').replace(/["\\$`]/g, (c) => '\\' + c)}"`
  return `[ -f ${p} ] && bash ${p} || :`
}

function ourGroup(event: string, url = URL_NOW, support = ELSEWHERE) {
  if (event === 'SessionStart') return { hooks: [{ type: 'command', command: startCommand(support), timeout: 5 }] }
  const hook = { type: 'http', url, timeout: event === 'PermissionRequest' ? 660 : 10 }
  return TOOL.has(event) ? { matcher: '*', hooks: [hook] } : { hooks: [hook] }
}

function fullInstall(url = URL_NOW, events = [...REQUIRED, ...OPTIONAL], support = ELSEWHERE): Record<string, unknown> {
  return Object.fromEntries(events.map((e) => [e, [ourGroup(e, url, support)]]))
}

const OTHERS = {
  env: { ANTHROPIC_API_KEY_HELPER: 'x', FOO: 'bar' },
  permissions: { allow: ['Bash(ls:*)'], deny: [], defaultMode: 'plan' },
  model: 'opus',
  hooks: {
    PreToolUse: [
      { matcher: 'Bash', hooks: [{ type: 'command', command: '/usr/local/bin/guard.sh' }] },
      { matcher: '*', hooks: [{ type: 'http', url: 'http://127.0.0.1:9999/other', timeout: 5 }] },
    ],
    Stop: [{ hooks: [{ type: 'command', command: 'say done' }] }],
    PostCompact: [{ hooks: [{ type: 'command', command: 'echo compact' }] }],
  },
}

function run(cmd: string, args: string[], opts: { input?: string; env: Record<string, string>; cwd?: string }) {
  return spawnSync(cmd, args, { input: opts.input ?? '', env: opts.env, cwd: opts.cwd, encoding: 'utf8', timeout: 10_000 })
}

function shellEnv(f: FakeIntegration, bin: string): Record<string, string> {
  return { PATH: `${bin}:/usr/bin:/bin`, HOME: f.home }
}

// ---- settings: hooks

test('install writes one group per event with our URL and timeout, ours last; status says installed', () => {
  const f = fakeIntegration()
  f.writeSettings(OTHERS)
  const st = openIntegration(f.host).install()
  const s = f.readSettings()
  const hooks = s.hooks as Record<string, unknown[]>
  for (const e of [...REQUIRED, ...OPTIONAL]) assert.deepEqual(hooks[e]!.at(-1), ourGroup(e, URL_NOW, f.support), e)
  assert.deepEqual(hooks.PreToolUse!.slice(0, 2), OTHERS.hooks.PreToolUse)
  assert.deepEqual(hooks.PostCompact, OTHERS.hooks.PostCompact)
  assert.deepEqual(st, { hooks: { installed: true }, statusLine: { installed: true, supported: true }, shell: { installed: true, supported: true } })
  assert.deepEqual(f.logs, [['integration installed']])
})

test('install then uninstall leaves the settings file exactly as it was (other hooks, env, other groups)', () => {
  const f = fakeIntegration()
  const original = f.writeSettings(OTHERS)
  const i = openIntegration(f.host)
  i.install()
  i.uninstall()
  assert.equal(f.readSettingsText(), original)
  assert.deepEqual(f.logs.at(-1), ['integration removed'])
})

test('install then uninstall with no settings file: no hooks or statusLine are left', () => {
  const f = fakeIntegration()
  const i = openIntegration(f.host)
  i.install()
  i.uninstall()
  assert.deepEqual(f.readSettings(), {})
})

test('installing twice changes nothing but the single group, and the status line is not wrapped twice', () => {
  const f = fakeIntegration()
  f.writeSettings({ ...OTHERS, statusLine: { type: 'command', command: 'npx ccstatusline', padding: 1 } })
  const i = openIntegration(f.host)
  i.install()
  const once = f.readSettingsText()
  i.install()
  assert.equal(f.readSettingsText(), once)
  const cmd = (f.readSettings().statusLine as { command: string }).command
  assert.equal(cmd.split('--then').length, 2)
})

test('install replaces our entries with a stale secret, and keeps a group shared with others', () => {
  const f = fakeIntegration()
  f.writeSettings({ hooks: { Stop: [{ hooks: [{ type: 'command', command: 'x' }, { type: 'http', url: PREFIX + 'old', timeout: 10 }] }] } })
  openIntegration(f.host).install()
  const stop = (f.readSettings().hooks as Record<string, unknown[]>).Stop!
  assert.deepEqual(stop, [{ hooks: [{ type: 'command', command: 'x' }] }, ourGroup('Stop')])
})

test('hooks.installed: every required event; optional ones missing still count as installed', () => {
  const f = fakeIntegration()
  const i = openIntegration(f.host)
  f.writeSettings({ hooks: fullInstall(URL_NOW, REQUIRED) })
  assert.equal(i.status().hooks.installed, true)
  f.writeSettings({ hooks: fullInstall(URL_NOW, REQUIRED.filter((e) => e !== 'Notification')) })
  assert.equal(i.status().hooks.installed, false)
  f.writeSettings({ hooks: { ...fullInstall(URL_NOW, REQUIRED), Stop: 'nope' } })
  assert.equal(i.status().hooks.installed, false)
  f.writeSettings({ hooks: { ...fullInstall(URL_NOW, REQUIRED), Stop: [{ hooks: 'x' }, null, 5] } })
  assert.equal(i.status().hooks.installed, false)
  f.writeSettings('{ broken')
  assert.equal(i.status().hooks.installed, false)
  f.writeSettings('[1,2]')
  assert.deepEqual(i.status().hooks, { installed: false })
})

test('a settings file that is not valid JSON is never overwritten: the exact 409', () => {
  assert.equal(SETTINGS_REFUSAL, 'Your ~/.claude/settings.json isn’t valid JSON right now, so Hypernova won’t touch it. Fix it (or ask Claude Code to) and try again.')
  for (const text of ['{ "hooks": ', '[]', '"text"', 'null', '']) {
    const f = fakeIntegration()
    f.writeSettings(text)
    fs.writeFileSync(f.rcPath, 'alias ll=ls\n')
    const i = openIntegration(f.host)
    for (const op of [() => i.install(), () => i.uninstall(), () => i.addMissingHooks(), () => i.healStaleSecret()]) {
      assert.throws(op, (e: Error & { status?: number }) => e.status === 409 && e.message === SETTINGS_REFUSAL)
    }
    assert.equal(f.readSettingsText(), text)
    assert.equal(fs.readFileSync(f.rcPath, 'utf8'), 'alias ll=ls\n')
    assert.equal(fs.existsSync(path.join(f.support, 'backups')), false)
  }
})

test('install and uninstall refuse a hooks that is not an object or an event that is not an array', () => {
  for (const s of [{ hooks: [] }, { hooks: 'x' }, { hooks: { Stop: { hooks: [] } } }, { hooks: { Other: 5 } }]) {
    const f = fakeIntegration()
    const text = f.writeSettings(s)
    const i = openIntegration(f.host)
    assert.throws(() => i.install(), (e: Error & { status?: number }) => e.status === 409 && e.message === SETTINGS_REFUSAL)
    assert.throws(() => i.uninstall(), (e: Error & { status?: number }) => e.status === 409)
    assert.equal(f.readSettingsText(), text)
  }
})

test('uninstall removes our entries from every event, not only ours; empty groups, events and hooks go', () => {
  const f = fakeIntegration()
  f.writeSettings({
    a: 1,
    hooks: {
      CustomEvent: [{ hooks: [{ type: 'http', url: PREFIX + 'whatever', timeout: 3 }] }],
      Stop: [{ hooks: [{ type: 'http', url: URL_NOW }, { type: 'command', command: 'keep' }] }],
    },
  })
  openIntegration(f.host).uninstall()
  assert.deepEqual(f.readSettings(), { a: 1, hooks: { Stop: [{ hooks: [{ type: 'command', command: 'keep' }] }] } })
})

test('backups: the settings file and the rc file are copied before a change, in a 0700 folder', () => {
  const f = fakeIntegration()
  const original = f.writeSettings(OTHERS)
  fs.writeFileSync(f.rcPath, 'export A=1\n')
  openIntegration(f.host).install()
  const dir = path.join(f.support, 'backups')
  assert.equal(fs.statSync(dir).mode & 0o777, 0o700)
  const names = fs.readdirSync(dir)
  const settings = names.filter((n) => /^settings-\d+\.json$/.test(n))
  const rc = names.filter((n) => /^zshrc-\d+$/.test(n))
  assert.equal(settings.length, 1)
  assert.equal(rc.length, 1)
  assert.equal(fs.readFileSync(path.join(dir, settings[0]!), 'utf8'), original)
  assert.equal(fs.readFileSync(path.join(dir, rc[0]!), 'utf8'), 'export A=1\n')
})

test('the status folder is made with mode 0700 on open', () => {
  const f = fakeIntegration()
  openIntegration(f.host)
  assert.equal(fs.statSync(path.join(f.support, 'statusline')).mode & 0o777, 0o700)
})

test('addMissingHooks: adds the optional events to an older install, only when every required one is there', () => {
  const f = fakeIntegration()
  const i = openIntegration(f.host)
  f.writeSettings({ x: 1, hooks: { ...fullInstall(URL_NOW, REQUIRED, f.support), SubagentStop: [ourGroup('SubagentStop')] } })
  assert.equal(i.addMissingHooks(), true)
  const hooks = f.readSettings().hooks as Record<string, unknown[]>
  assert.deepEqual(hooks.StopFailure, [ourGroup('StopFailure')])
  assert.deepEqual(hooks.PermissionDenied, [ourGroup('PermissionDenied')])
  assert.deepEqual(hooks.SubagentStop, [ourGroup('SubagentStop')])
  assert.deepEqual(f.logs, [['hooks: added StopFailure, PermissionDenied']])
  assert.equal(i.addMissingHooks(), false)
  const g = fakeIntegration()
  const text = g.writeSettings({ hooks: fullInstall(URL_NOW, REQUIRED.slice(1)) })
  assert.equal(openIntegration(g.host).addMissingHooks(), false)
  assert.equal(g.readSettingsText(), text)
})

test('healStaleSecret updates only our entries with another secret', () => {
  const f = fakeIntegration()
  f.writeSettings({
    hooks: {
      Stop: [{ hooks: [{ type: 'http', url: PREFIX + 'old-secret', timeout: 10 }, { type: 'http', url: 'http://127.0.0.1:1/hooks/old', timeout: 1 }] }],
      PreToolUse: [{ matcher: '*', hooks: [{ type: 'http', url: URL_NOW, timeout: 10 }] }, 'junk', { hooks: 5 }],
      Weird: 'not an array',
    },
  })
  const i = openIntegration(f.host)
  assert.equal(i.healStaleSecret(), true)
  assert.deepEqual(f.readSettings(), {
    hooks: {
      Stop: [{ hooks: [{ type: 'http', url: URL_NOW, timeout: 10 }, { type: 'http', url: 'http://127.0.0.1:1/hooks/old', timeout: 1 }] }],
      PreToolUse: [{ matcher: '*', hooks: [{ type: 'http', url: URL_NOW, timeout: 10 }] }, 'junk', { hooks: 5 }],
      Weird: 'not an array',
    },
  })
  assert.deepEqual(f.logs, [['hooks: the secret brought up to date']])
  assert.equal(i.healStaleSecret(), false)
})

test('secretPathMatches', () => {
  const i = openIntegration(fakeIntegration().host)
  assert.equal(i.secretPathMatches('/hooks/current-secret-0123'), true)
  assert.equal(i.secretPathMatches('/hooks/current-secret-0124'), false)
  assert.equal(i.secretPathMatches('/hooks/current-secret-012'), false)
  assert.equal(i.secretPathMatches('/hooks/current-secret-01234'), false)
  assert.equal(i.secretPathMatches(''), false)
  assert.equal(i.secretPathMatches('/hooks/'), false)
})

test('atStart with devCopy does nothing at all', () => {
  const f = fakeIntegration({ devCopy: true })
  const text = f.writeSettings({ hooks: fullInstall(PREFIX + 'stale', REQUIRED) })
  fs.writeFileSync(f.rcPath, `${START_MARK} old\nx\n# <<< hypernova shared terminals\n`)
  const i = openIntegration(f.host)
  i.atStart()
  i.refreshShellBlock()
  i.codexTurnedOn()
  assert.equal(f.readSettingsText(), text)
  assert.equal(fs.existsSync(path.join(f.support, 'backups')), false)
  assert.equal(fs.existsSync(path.join(f.support, 'bin')), false)
  assert.equal(fs.readFileSync(f.rcPath, 'utf8'), `${START_MARK} old\nx\n# <<< hypernova shared terminals\n`)
  assert.deepEqual(f.logs, [])
})

test('atStart heals the secret, adds missing hooks and rewrites our own script; never throws', () => {
  const f = fakeIntegration()
  f.writeSettings({ hooks: fullInstall(PREFIX + 'stale', REQUIRED, f.support), statusLine: { type: 'command', command: `bash "${f.support}/bin/statusline.sh"` } })
  const i = openIntegration(f.host)
  i.atStart()
  assert.deepEqual(f.readSettings().hooks, fullInstall(URL_NOW, [...REQUIRED, ...OPTIONAL], f.support))
  assert.ok(fs.readFileSync(path.join(f.support, 'bin', 'statusline.sh'), 'utf8').startsWith('#!/bin/bash\n'))
  const g = fakeIntegration()
  g.writeSettings('not json')
  openIntegration(g.host).atStart()
  assert.deepEqual(g.logs, [['left the hooks alone:', SETTINGS_REFUSAL]])
})

// ---- the status line

const PERSON_SCRIPT = '#!/bin/bash\n# my status line\ninput=$(cat)  \nmodel=$(printf \'%s\' "$input" | sed -n \'s/.*"model":"\\([^"]*\\)".*/\\1/p\')\necho "[$model] ok"\n'

function withScript(f: FakeIntegration, mode = 0o750): string {
  const p = path.join(f.home, '.claude', 'my status.sh')
  fs.writeFileSync(p, PERSON_SCRIPT, { mode })
  fs.chmodSync(p, mode)
  return p
}

test('a tappable script gets our block after input=$(cat); the settings keep its command; uninstall restores it byte for byte', () => {
  const f = fakeIntegration()
  const script = withScript(f)
  const statusLine = { type: 'command', command: 'bash "~/.claude/my status.sh"', padding: 0 }
  const original = f.writeSettings({ ...OTHERS, statusLine })
  const i = openIntegration(f.host)
  i.install()
  assert.deepEqual(f.readSettings().statusLine, statusLine)
  const tapped = fs.readFileSync(script, 'utf8')
  assert.ok(tapped.startsWith('#!/bin/bash\n# my status line\ninput=$(cat)  \n# >>> hypernova (shares usage with the Hypernova app; safe to delete)\n{ '))
  assert.ok(tapped.endsWith('# <<< hypernova\nmodel=$(printf \'%s\' "$input" | sed -n \'s/.*"model":"\\([^"]*\\)".*/\\1/p\')\necho "[$model] ok"\n'))
  assert.equal(fs.statSync(script).mode & 0o777, 0o750)
  assert.equal(i.status().statusLine.installed, true)
  i.install()
  assert.equal(fs.readFileSync(script, 'utf8'), tapped) // not tapped twice
  i.uninstall()
  assert.equal(fs.readFileSync(script, 'utf8'), PERSON_SCRIPT)
  assert.equal(fs.statSync(script).mode & 0o777, 0o750)
  assert.equal(f.readSettingsText(), original)
  assert.equal(i.status().statusLine.installed, false)
})

test('the tapped script still prints the same, and the status JSON lands in the status folder', () => {
  const f = fakeIntegration()
  const script = withScript(f)
  f.writeSettings({ statusLine: { type: 'command', command: `sh "${script}"` } })
  openIntegration(f.host).install()
  const bin = fakeBin({ claude: 'echo "fake claude must not run" >&2; exit 3' })
  const json = '{"session_id":"abc-123","model":"opus","rate_limits":{"five_hour":{"used_percentage":42}}}'
  const r = run('bash', [script], { input: json, env: shellEnv(f, bin) })
  assert.equal(r.status, 0)
  assert.equal(r.stdout, '[opus] ok\n')
  assert.equal(r.stderr, '')
  assert.equal(fs.readFileSync(path.join(f.support, 'statusline', 'abc-123.json'), 'utf8'), json)
  assert.deepEqual(fs.readdirSync(path.join(f.support, 'statusline')), ['abc-123.json'])
})

test('no status line: our own command; uninstall removes it', () => {
  const f = fakeIntegration()
  const original = f.writeSettings({ a: 1 })
  const i = openIntegration(f.host)
  i.install()
  assert.deepEqual(f.readSettings().statusLine, { type: 'command', command: `bash "${f.support}/bin/statusline.sh"` })
  const own = path.join(f.support, 'bin', 'statusline.sh')
  assert.equal(fs.statSync(own).mode & 0o777, 0o755)
  const r = run('bash', [own], { input: '{"session_id":"s-1"}', env: shellEnv(f, fakeBin({})) })
  assert.equal(r.stdout, '')
  assert.equal(fs.readFileSync(path.join(f.support, 'statusline', 's-1.json'), 'utf8'), '{"session_id":"s-1"}')
  i.uninstall()
  assert.equal(f.readSettingsText(), original)
})

test("a wrapped status line runs the person's command with the same stdin, and uninstall gives it back", () => {
  const f = fakeIntegration()
  const theirs = `tr a-z A-Z; printf ' ünï "q" %s' "$HOME"`
  const statusLine = { type: 'command', command: theirs, padding: 2 }
  const original = f.writeSettings({ ...OTHERS, statusLine })
  const i = openIntegration(f.host)
  i.install()
  const sl = f.readSettings().statusLine as { type: string; command: string; padding: number }
  assert.equal(sl.padding, 2)
  assert.equal(sl.type, 'command')
  assert.equal(sl.command, `bash "${f.support}/bin/statusline.sh" --then ${Buffer.from(theirs, 'utf8').toString('base64')}`)
  const bin = fakeBin({ claude: 'exit 3', hn: 'exit 3' })
  const json = '{"session_id":"wrap-1","model":"x"}'
  const direct = run('/bin/sh', ['-c', theirs], { input: json, env: shellEnv(f, bin) })
  const wrapped = run('/bin/sh', ['-c', sl.command], { input: json, env: shellEnv(f, bin) })
  assert.equal(wrapped.status, 0)
  assert.equal(wrapped.stdout, direct.stdout)
  assert.equal(wrapped.stdout, `{"SESSION_ID":"WRAP-1","MODEL":"X"} ünï "q" ${f.home}`)
  assert.equal(fs.readFileSync(path.join(f.support, 'statusline', 'wrap-1.json'), 'utf8'), json)
  assert.equal(i.status().statusLine.installed, true)
  i.uninstall()
  assert.equal(f.readSettingsText(), original)
})

test('a script that reads its input another way is wrapped, not edited', () => {
  const f = fakeIntegration()
  const p = path.join(f.home, 'other.sh')
  fs.writeFileSync(p, '#!/bin/bash\nread -r line\necho "got"\n', { mode: 0o755 })
  f.writeSettings({ statusLine: { type: 'command', command: p } })
  openIntegration(f.host).install()
  assert.equal(fs.readFileSync(p, 'utf8'), '#!/bin/bash\nread -r line\necho "got"\n')
  assert.ok((f.readSettings().statusLine as { command: string }).command.includes('--then'))
})

test("a session id with ../ in it can't name a path outside the status folder", () => {
  const f = fakeIntegration()
  openIntegration(f.host).install()
  const own = path.join(f.support, 'bin', 'statusline.sh')
  const env = shellEnv(f, fakeBin({}))
  for (const id of ['../../evil', '..', 'a/../../b', '/tmp/x', 'a b', '$(touch pwned)', '']) {
    const r = run('bash', [own], { input: JSON.stringify({ session_id: id }), env, cwd: f.dir })
    assert.equal(r.status, 0)
  }
  assert.deepEqual(fs.readdirSync(path.join(f.support, 'statusline')), ['unknown.json'])
  assert.equal(fs.existsSync(path.join(f.support, 'evil.json')), false)
  assert.equal(fs.existsSync(path.join(f.dir, 'pwned')), false)
  assert.equal(fs.existsSync(path.join(f.dir, 'evil.json')), false)
  // a missing status folder: silent, prints nothing, exits fine
  fs.rmSync(path.join(f.support, 'statusline'), { recursive: true })
  const r = run('bash', [own], { input: '{"session_id":"x"}', env })
  assert.deepEqual([r.status, r.stdout, r.stderr], [0, '', ''])
})

test('the Mac tap uses the Application Support folder and full paths', () => {
  const f = fakeIntegration({ onMac: true })
  openIntegration(f.host).install()
  const own = fs.readFileSync(path.join(f.support, 'bin', 'statusline.sh'), 'utf8')
  assert.ok(own.includes('d="$HOME/Library/Application Support/Hypernova/statusline"'))
  assert.ok(own.includes('/usr/bin/sed -n') && own.includes('| /usr/bin/head -n 1') && own.includes('/bin/mv -f'))
})

// ---- the shell block

function blockFor(f: FakeIntegration, sep: number, created: boolean, opts: { bash?: boolean; codex?: boolean; mac?: string } = {}): string {
  const hn = '"$HOME/.local/share/hypernova/bin/hn"'
  const which = (n: string) => (opts.bash ? `$(type -P ${n})` : `\${commands[${n}]}`)
  const fn = (n: string, env: string, sub: string) => [
    `function ${n} {`,
    `  if [[ -t 0 && -t 1 && -z "$HYPERNOVA_TERM" && -z "$HYPERNOVA_OFF" && -x ${hn} ]]; then`,
    `    ${env}="${which(n)}" ${hn} ${sub} "$@"`,
    '    local rc=$?',
    '    (( rc != 97 )) && return $rc',
    '  fi',
    `  command ${n} "$@"`,
    '}',
  ]
  return [
    `# >>> hypernova shared terminals (lets your phone see and type into claude sessions; safe to delete) hn:sep=${sep}${created ? ',new' : ''}`,
    ...(opts.mac ? [opts.mac] : []),
    ...fn('claude', 'HYPERNOVA_CLAUDE', 'run'),
    ...(opts.codex ? fn('codex', 'HYPERNOVA_CODEX', 'run-codex') : []),
    `function hn { ${hn} "$@"; }`,
    '# <<< hypernova shared terminals',
  ].join('\n') + '\n'
}

test('the shell block: exact text for zsh, bash with Codex, and a Mac', () => {
  const f = fakeIntegration()
  fs.writeFileSync(f.rcPath, 'export A=1\n')
  openIntegration(f.host).install()
  assert.equal(fs.readFileSync(f.rcPath, 'utf8'), 'export A=1\n\n' + blockFor(f, 1, false))
  const g = fakeIntegration({ shellKind: 'bash', codex: true, rcPath: '', rcName: '~/.bashrc' })
  const rc = path.join(g.home, '.bashrc')
  g.host.rcPath = rc
  fs.writeFileSync(rc, 'x')
  openIntegration(g.host).install()
  assert.equal(fs.readFileSync(rc, 'utf8'), 'x\n\n' + blockFor(g, 2, false, { bash: true, codex: true }))
  const m = fakeIntegration({ onMac: true })
  openIntegration(m.host).install()
  assert.equal(fs.readFileSync(m.rcPath, 'utf8'), blockFor(m, 0, true, { mac: 'export PATH="$HOME/.local/bin:$PATH"' }))
})

test('the shell block round-trips byte for byte: with and without a final newline, and a created file', () => {
  for (const before of ['alias ll="ls -l"\n', 'alias ll="ls -l"', 'a\n\n\n', '\n']) {
    const f = fakeIntegration()
    fs.writeFileSync(f.rcPath, before)
    const i = openIntegration(f.host)
    i.install()
    assert.equal(i.status().shell.installed, true)
    i.install()
    i.refreshShellBlock()
    i.uninstall()
    assert.equal(fs.readFileSync(f.rcPath, 'utf8'), before, JSON.stringify(before))
    assert.equal(i.status().shell.installed, false)
  }
  const f = fakeIntegration()
  const i = openIntegration(f.host)
  i.install()
  assert.ok(fs.readFileSync(f.rcPath, 'utf8').includes('hn:sep=0,new'))
  assert.equal(fs.statSync(f.rcPath).mode & 0o777, 0o644)
  i.uninstall()
  assert.equal(fs.existsSync(f.rcPath), false)
  // an existing empty file stays
  const g = fakeIntegration()
  fs.writeFileSync(g.rcPath, '')
  const j = openIntegration(g.host)
  j.install()
  j.uninstall()
  assert.equal(fs.readFileSync(g.rcPath, 'utf8'), '')
})

test('an older block without hn:sep is found and removed (sep from the blank line before it)', () => {
  const old = `${START_MARK} (old words)\nfunction claude { command claude "$@"; }\n# <<< hypernova shared terminals\n`
  for (const [before, after] of [['a\n\n' + old, 'a\n'], ['a\n' + old, 'a\n'], [old + 'tail\n', 'tail\n']]) {
    const f = fakeIntegration()
    fs.writeFileSync(f.rcPath, before!)
    openIntegration(f.host).uninstall()
    assert.equal(fs.readFileSync(f.rcPath, 'utf8'), after)
  }
  // and reinstalled over in the new form
  const f = fakeIntegration()
  fs.writeFileSync(f.rcPath, 'a\n\n' + old)
  openIntegration(f.host).install()
  assert.equal(fs.readFileSync(f.rcPath, 'utf8'), 'a\n\n' + blockFor(f, 1, false))
})

test('edited markers give the exact 409 and change nothing', () => {
  const msg = editedBlockMessage('~/.zshrc')
  assert.equal(msg, 'The Hypernova block in ~/.zshrc was edited, so Hypernova won’t change that file. Remove the lines between “>>> hypernova” and “<<< hypernova” yourself, then try again.')
  const end = '# <<< hypernova shared terminals'
  for (const rc of [`${START_MARK}\nx\n`, `x\n${end}\n`, `${end}\n${START_MARK}\n`, `${START_MARK}\n${START_MARK}\n${end}\n`, `${START_MARK}\n${end}\n${end}\n`]) {
    const f = fakeIntegration()
    const settings = f.writeSettings(OTHERS)
    fs.writeFileSync(f.rcPath, rc)
    const i = openIntegration(f.host)
    assert.throws(() => i.install(), (e: Error & { status?: number }) => e.status === 409 && e.message === msg)
    assert.equal(f.readSettingsText(), settings)
    assert.equal(fs.readFileSync(f.rcPath, 'utf8'), rc)
    assert.equal(fs.existsSync(path.join(f.support, 'backups')), false)
    i.refreshShellBlock()
    assert.equal(fs.readFileSync(f.rcPath, 'utf8'), rc)
    // uninstall carries on with the rest and logs the refusal
    i.uninstall()
    assert.equal(fs.readFileSync(f.rcPath, 'utf8'), rc)
    assert.deepEqual(f.logs.filter((l) => l[0] === 'left the rc file alone:').at(-1), ['left the rc file alone:', msg])
  }
})

test('the shell function runs the fake claude when not in a terminal, and hn is a function', () => {
  const f = fakeIntegration({ shellKind: 'bash' })
  fs.writeFileSync(f.rcPath, '# mine\n')
  openIntegration(f.host).install()
  const bin = fakeBin({ claude: 'echo "fake claude: $*"', codex: 'echo "fake codex"' })
  fs.mkdirSync(path.join(f.support, 'bin'), { recursive: true })
  fs.writeFileSync(path.join(f.support, 'bin', 'hn'), '#!/bin/sh\necho "fake hn: $*"\n', { mode: 0o755 })
  const r = run('bash', ['-c', `source "${f.rcPath}"; type claude | head -n 1; claude --x "a b"; hn status`], { env: shellEnv(f, bin) })
  assert.equal(r.stderr, '')
  assert.equal(r.stdout, 'claude is a function\nfake claude: --x a b\nfake hn: status\n')
})

test('symlinks stay symlinks and modes are kept: settings and rc file', () => {
  const f = fakeIntegration()
  const dots = tempDir('hn-dots-')
  const realSettings = path.join(dots, 'settings.json')
  const original = pretty(OTHERS)
  fs.writeFileSync(realSettings, original, { mode: 0o640 })
  fs.chmodSync(realSettings, 0o640)
  fs.symlinkSync(realSettings, f.settingsFile)
  const realRc = path.join(dots, 'zshrc')
  fs.writeFileSync(realRc, 'export Z=1\n', { mode: 0o600 })
  fs.chmodSync(realRc, 0o600)
  fs.symlinkSync(realRc, f.rcPath)
  const i = openIntegration(f.host)
  i.install()
  assert.ok(fs.lstatSync(f.settingsFile).isSymbolicLink())
  assert.ok(fs.lstatSync(f.rcPath).isSymbolicLink())
  assert.equal(fs.statSync(realSettings).mode & 0o777, 0o640)
  assert.equal(fs.statSync(realRc).mode & 0o777, 0o600)
  assert.ok(fs.readFileSync(realSettings, 'utf8').includes(URL_NOW))
  assert.ok(fs.readFileSync(realRc, 'utf8').includes(START_MARK))
  i.uninstall()
  assert.ok(fs.lstatSync(f.settingsFile).isSymbolicLink())
  assert.ok(fs.lstatSync(f.rcPath).isSymbolicLink())
  assert.equal(fs.readFileSync(realSettings, 'utf8'), original)
  assert.equal(fs.readFileSync(realRc, 'utf8'), 'export Z=1\n')
})

test('a new settings file is written 0600', () => {
  const f = fakeIntegration()
  openIntegration(f.host).install()
  assert.equal(fs.statSync(f.settingsFile).mode & 0o777, 0o600)
})

test('an unsupported shell: no rc file is touched; status says unsupported', () => {
  const f = fakeIntegration({ shellKind: null })
  fs.writeFileSync(f.rcPath, `${START_MARK}\n`) // even edited markers don't matter then
  const st = openIntegration(f.host).install()
  assert.deepEqual(st.shell, { installed: true, supported: false })
  assert.equal(fs.readFileSync(f.rcPath, 'utf8'), `${START_MARK}\n`)
})

test('refreshShellBlock rewrites a present block to point at this hn, and leaves a file without one alone', () => {
  const f = fakeIntegration()
  fs.writeFileSync(f.rcPath, 'a\n')
  openIntegration(f.host).install()
  const g = openIntegration({ ...f.host, hnPath: '/opt/other place/hn' })
  g.refreshShellBlock()
  const text = fs.readFileSync(f.rcPath, 'utf8')
  assert.ok(text.includes(`-x '/opt/other place/hn' ]]`))
  assert.ok(text.startsWith('a\n\n# >>> hypernova shared terminals'))
  const h = fakeIntegration()
  fs.writeFileSync(h.rcPath, 'b\n')
  openIntegration(h.host).refreshShellBlock()
  assert.equal(fs.readFileSync(h.rcPath, 'utf8'), 'b\n')
})

test('codexTurnedOn installs the shell block only without Claude Code and without our hooks', () => {
  const f = fakeIntegration({ claude: false, codex: true })
  fs.writeFileSync(f.rcPath, 'a\n')
  openIntegration(f.host).codexTurnedOn()
  assert.ok(fs.readFileSync(f.rcPath, 'utf8').includes('function codex {'))
  for (const over of [{ claude: true }, { shellKind: null }, { devCopy: true }] as const) {
    const g = fakeIntegration({ claude: false, codex: true, ...over })
    fs.writeFileSync(g.rcPath, 'a\n')
    openIntegration(g.host).codexTurnedOn()
    assert.equal(fs.readFileSync(g.rcPath, 'utf8'), 'a\n')
  }
  const h = fakeIntegration({ claude: false, codex: true })
  h.writeSettings({ hooks: fullInstall() })
  fs.writeFileSync(h.rcPath, 'a\n')
  openIntegration(h.host).codexTurnedOn()
  assert.equal(fs.readFileSync(h.rcPath, 'utf8'), 'a\n')
})

test('shell paths outside home are single-quoted', () => {
  const f = fakeIntegration({ hnPath: "/opt/it's/hn" })
  openIntegration(f.host).install()
  assert.ok(fs.readFileSync(f.rcPath, 'utf8').includes(`function hn { '/opt/it'\\''s/hn' "$@"; }`))
})

test('uninstall with nothing of ours leaves the settings file untouched, formatting and all, and makes none', () => {
  const f = fakeIntegration()
  const text = f.writeSettings('{\n    "model": "opus",\n    "hooks": { "Stop": [] }\n}')
  openIntegration(f.host).uninstall()
  assert.equal(f.readSettingsText(), text)
  assert.equal(fs.existsSync(path.join(f.support, 'backups')), false)
  const g = fakeIntegration()
  openIntegration(g.host).uninstall()
  assert.equal(fs.existsSync(g.settingsFile), false)
})
