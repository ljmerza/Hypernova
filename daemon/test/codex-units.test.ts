// Modified by Leonardo Merza, 2026. See NOTICE.
// What of Codex is the daemon's own rather than codex/'s (those tests are test/codex/): the TUI's
// arguments, the snapshot without Codex, and the shell function that comes with it.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir, userInfo } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-cxu-'))
process.env.HOME = join(scratch, 'home')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'home', '.claude')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_CODEX = join(scratch, 'no-codex-here')
for (const d of [process.env.HOME, process.env.ZDOTDIR, process.env.CLAUDE_CONFIG_DIR]) mkdirSync(d, { recursive: true })
after(() => rmSync(scratch, { recursive: true, force: true }))

const { codexTuiArgs, codexProxyPath } = await import('../src/term-link.ts')
const { codexState } = await import('../src/codex-link.ts')

test('the TUI goes to its holder’s socket, in its folder, with --remote after resume', () => {
  const remote = `unix://${codexProxyPath('abc')}`
  assert.deepEqual(codexTuiArgs('abc', [], '/p'), ['--remote', remote, '--cd', '/p'])
  assert.deepEqual(codexTuiArgs('abc', ['resume', 'T1'], '/p'), ['resume', '--remote', remote, '--cd', '/p', 'T1'])
  assert.deepEqual(codexTuiArgs('abc', ['-C', '/q', 'hi'], '/p'), ['--remote', remote, '-C', '/q', 'hi'])
})

test('no Codex here: the snapshot says nothing about it', () => {
  assert.equal(codexState(), null)
})

// The file the block goes in, for this machine's login shell: ~/.zshrc for zsh, ~/.bashrc for bash on Linux.
const { PLATFORM, shellRc } = await import('../src/platform.ts')
const shell = shellRc(PLATFORM, userInfo().shell, process.env, process.env.HOME!)
test('the shell block: a stale `codex` function goes, and Codex on brings Hypernova’s own', { skip: !shell && 'the login shell is neither zsh nor bash' }, async () => {
  const rc = shell!.path
  // As another tool left it: a codex function of its own inside Hypernova's markers.
  writeFileSync(rc, `export A=1\n\n# >>> hypernova shared terminals (lets your phone see and type into claude sessions; safe to delete) hn:sep=1\nfunction claude { command claude "$@"; }\nfunction codex {\n  "$HOME/x/hn" run-codex "$@"\n}\n# <<< hypernova shared terminals\n`)
  const hooks = await import('../src/hooks.ts')
  const { settings } = await import('../src/store.ts')
  settings.codex = false
  hooks.installIntegration()
  let text = readFileSync(rc, 'utf8')
  assert.match(text, /^export A=1\n/)
  assert.match(text, /function claude \{/)
  assert.doesNotMatch(text, /function codex/)
  settings.codex = true
  hooks.installIntegration()
  text = readFileSync(rc, 'utf8')
  assert.match(text, /function codex \{\n  if \[\[ -t 0 && -t 1 && -z "\$HYPERNOVA_TERM" && -z "\$HYPERNOVA_OFF"/)
  // The codex this shell would run: zsh's $commands, bash's `type -P`.
  assert.match(text, shell!.kind === 'zsh' ? /HYPERNOVA_CODEX="\$\{commands\[codex\]\}" .* run-codex "\$@"/ : /HYPERNOVA_CODEX="\$\(type -P codex\)" .* run-codex "\$@"/)
  assert.match(text, /command codex "\$@"/)
  assert.equal(text.split('# >>> hypernova shared terminals').length, 2, 'one block')
})
