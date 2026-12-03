// Group 3: no Codex installed (nothing said of it), and the `codex` function in the shell block following
// the Codex setting. No listeners: the modules are called directly. The login shell's startup file written
// here is the one inside this test's own throwaway home (or ZDOTDIR), never the real one.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { userInfo } from 'node:os'
import { dirname, join } from 'node:path'
import { clearAgentEnv, scratchDir, throwawayEnv } from '../helpers/e2e.ts'

// ── The world, before any of the server's modules load ────────────────────────────────────────────────
const scratch = scratchDir('hn-routes-shell-')
const home = join(scratch, 'home')
const zdot = join(scratch, 'zdot')
const claudeConfig = join(home, '.claude')
const binDir = join(scratch, 'bin')
const pretendClaude = join(binDir, 'pretend-agent')
for (const dir of [home, zdot, claudeConfig, binDir, join(scratch, 'tmp')]) mkdirSync(dir, { recursive: true })
writeFileSync(pretendClaude, '#!/bin/sh\necho "3.1.4 (Claude Code)"\nexit 0\n', { mode: 0o755 })

clearAgentEnv()
throwawayEnv(scratch, {
  HOME: home,
  ZDOTDIR: zdot,
  CLAUDE_CONFIG_DIR: claudeConfig,
  CLAUDE_BIN: pretendClaude,
  HYPERNOVA_CODEX: join(scratch, 'nothing-installed-here', 'codex'),
})

const { settings } = await import('../../src/store.ts')
const { setupIntegration: installIntegration } = await import('../../src/hooks.ts')
const { codexSummary: codexState } = await import('../../src/codex-link.ts')
const { THIS_OS: PLATFORM, startupFile: shellRc } = await import('../../src/platform.ts')

after(() => {
  rmSync(scratch, { recursive: true, force: true })
})

const START = '# >>> hypernova shared terminals (lets your phone see and type into claude sessions; safe to delete) hn:sep=1'
const END = '# <<< hypernova shared terminals'

// ── R7 ─────────────────────────────────────────────────────────────────────────────────────────────────

test('with no Codex installed the server says nothing of Codex', () => {
  assert.equal(codexState(), null)
})

// ── R6 ─────────────────────────────────────────────────────────────────────────────────────────────────

const loginShell = userInfo().shell
const rc = shellRc(PLATFORM, loginShell, process.env, home)

test(
  "the shell block's codex function comes and goes with the Codex setting, replacing another tool's",
  { skip: rc ? false : `the login shell (${loginShell ?? 'none'}) is neither zsh nor bash, so there is no startup file to write` },
  async () => {
    assert.ok(rc)
    assert.ok(rc.path.startsWith(scratch), `the startup file is inside the throwaway world: ${rc.path}`)
    const mine = `export ORCHARD_LAMP=${randomBytes(5).toString('hex')}`
    const othersWord = `relay-${randomBytes(5).toString('hex')}`
    mkdirSync(dirname(rc.path), { recursive: true })
    writeFileSync(
      rc.path,
      [mine, '', START, 'function claude { command claude "$@"; }', `function codex { ${othersWord}-launcher --wrapped "$@"; }`, END, ''].join('\n'),
    )
    const read = (): string => readFileSync(rc.path, 'utf8')

    // Codex off: the block is rewritten without any codex function.
    settings.codex = false
    await installIntegration()
    const off = read()
    assert.ok(off.startsWith(mine), `the person's own line stays first:\n${off}`)
    assert.match(off, /^[ \t]*function claude \{/m, `a claude function:\n${off}`)
    assert.ok(!off.includes('function codex'), `no codex function while Codex is off:\n${off}`)
    assert.ok(!off.includes(othersWord), `nothing of the other tool's codex function is left:\n${off}`)

    // Codex on: the block carries the server's codex function.
    settings.codex = true
    await installIntegration()
    const on = read()
    const lines = on.split('\n')
    const at = lines.findIndex((l) => l.trimStart().startsWith('function codex {'))
    assert.ok(at >= 0, `a codex function while Codex is on:\n${on}`)
    assert.ok(
      (lines[at + 1] ?? '').startsWith('  if [[ -t 0 && -t 1 && -z "$HYPERNOVA_TERM" && -z "$HYPERNOVA_OFF"'),
      `the codex function opens with the terminal check:\n${on}`,
    )
    const setter = rc.kind === 'zsh' ? 'HYPERNOVA_CODEX="${commands[codex]}"' : 'HYPERNOVA_CODEX="$(type -P codex)"'
    const runLine = lines.find((l) => {
      const s = l.indexOf(setter)
      if (s < 0) return false
      const rest = l.slice(s + setter.length)
      const r = rest.indexOf('run-codex "$@"')
      return r > 0 && rest.slice(0, r).trim().length > 0
    })
    assert.ok(runLine, `a line setting this shell's Codex (${setter}) and running the helper's run-codex "$@":\n${on}`)
    assert.ok(on.includes('command codex "$@"'), `Codex itself when the helper isn't used:\n${on}`)
    assert.equal(on.split(START).length - 1, 1, `the start marker appears exactly once:\n${on}`)
    assert.ok(!on.includes(othersWord), `nothing of the other tool's codex function is left:\n${on}`)
  },
)
