// Helpers for wsl-install-hint.test.ts: take shell function definitions out of the install script's
// text, and run `wsl_hint` in a bash of its own (no terminal, environment built from nothing).
// The script's path is given by the caller (a test file directly in daemon/test/ works it out).

import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

/**
 * The text of shell function `name`'s definition in `script`: from the line `name() {` to the end of
 * that line when it closes there (a one-line definition), otherwise to the first line that is just `}`.
 * Throws when there isn't exactly one such definition.
 */
export function functionDefinition(script: string, name: string): string {
  const lines = script.split('\n')
  const opener = new RegExp(`^${name.replace(/[^A-Za-z0-9_]/g, '\\$&')}\\(\\)\\s*\\{`)
  const starts = lines.flatMap((line, i) => (opener.test(line) ? [i] : []))
  if (starts.length !== 1) {
    throw new Error(`expected one definition of ${name}() in the script, found ${starts.length}`)
  }
  const start = starts[0]
  if (/\}\s*$/.test(lines[start])) return lines[start]
  const end = lines.findIndex((line, i) => i > start && line === '}')
  if (end < 0) throw new Error(`the definition of ${name}() never closes with a line "}"`)
  return lines.slice(start, end + 1).join('\n')
}

/** The script's lines with heredoc bodies blanked out (they're text, not commands). */
export function linesOutsideHeredocs(script: string): string[] {
  const lines = script.split('\n')
  const out: string[] = []
  let delimiter: string | null = null
  let stripTabs = false
  for (const line of lines) {
    if (delimiter !== null) {
      out.push('')
      if ((stripTabs ? line.replace(/^\t+/, '') : line) === delimiter) delimiter = null
      continue
    }
    out.push(line)
    // `<<EOF`, `<<-EOF`, `<<'EOF'`, `<<"EOF"`, but not a here-string `<<<`.
    const m = /(?<!<)<<(?!<)(-?)\s*(['"]?)([A-Za-z_][A-Za-z0-9_]*)\2/.exec(line)
    if (m) {
      stripTabs = m[1] === '-'
      delimiter = m[3]
    }
  }
  return out
}

/** A line with its comment and quoted strings removed: what's left is what the shell would run. */
export function commandPart(line: string): string {
  return line
    .replace(/'[^']*'/g, "''")
    .replace(/"(?:[^"\\]|\\.)*"/g, '""')
    .replace(/(^|\s)#.*$/, '$1')
}

export interface HintCase {
  /** The version file's text; null for no file at all. */
  version: string | null
  /** Whether the systemd folder exists. */
  systemd: boolean
  /** Variables besides PATH=/usr/bin:/bin. */
  env?: Record<string, string>
}

export interface HintResult {
  status: number | null
  signal: NodeJS.Signals | null
  stdout: string
  stderr: string
  error?: Error
}

/** A runner of `wsl_hint` built from the script's own `say` and `wsl_hint`, with a mkdtemp folder. */
export class HintRunner {
  readonly root: string
  readonly program: string
  #count = 0

  constructor(scriptText: string) {
    this.program = [
      'set -euo pipefail',
      functionDefinition(scriptText, 'say'),
      functionDefinition(scriptText, 'wsl_hint'),
      'wsl_hint "$1" "$2"',
    ].join('\n')
    this.root = mkdtempSync(join(tmpdir(), 'wsl-hint-'))
  }

  run(c: HintCase): HintResult {
    const dir = join(this.root, `case-${++this.#count}`)
    mkdirSync(dir)
    const versionFile = join(dir, 'version')
    if (c.version !== null) writeFileSync(versionFile, c.version)
    const systemdDir = join(dir, 'run', 'systemd', 'system')
    if (c.systemd) mkdirSync(systemdDir, { recursive: true })
    const r = spawnSync('/bin/bash', ['-c', this.program, 'wsl-hint', versionFile, systemdDir], {
      env: { PATH: '/usr/bin:/bin', ...c.env },
      cwd: dir,
      stdio: ['ignore', 'pipe', 'pipe'],
      encoding: 'utf8',
      timeout: 10_000,
      killSignal: 'SIGKILL',
    })
    return { status: r.status, signal: r.signal, stdout: r.stdout, stderr: r.stderr, error: r.error }
  }

  cleanup(): void {
    rmSync(this.root, { recursive: true, force: true })
  }
}
