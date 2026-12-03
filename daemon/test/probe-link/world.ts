// The throwaway world every probe-link test file runs in. Call throwawayWorld() at the top of a test
// file, before its own `await import('../../src/…')` lines: the server's modules read the environment
// when they are first loaded.
//
// Everything the server and the stand-in Claude Code write goes under one fresh mkdtemp folder in the
// system's temporary folder, and remove() takes it away again.
import { chmodSync, mkdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join, relative, resolve, isAbsolute, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import { clearAgentEnv, scratchDir } from '../helpers/e2e.ts'

/** The stand-in Claude Code, found from this file's own folder. */
export const FAKE_CLAUDE: string = join(dirname(fileURLToPath(import.meta.url)), '..', 'fixtures', 'fake-claude-usage.mjs')

export type Scene = {
  scratch: string        // the real path of the test file's mkdtemp folder
  support: string        // HYPERNOVA_SUPPORT
  logs: string           // HYPERNOVA_LOGS
  config: string         // CLAUDE_CONFIG_DIR
  home: string           // HOME
  tmp: string            // TMPDIR
  bin: string            // CLAUDE_BIN: `<scratch>/bin/claude`, a script that starts the stand-in Claude Code under node
  state: string          // FAKE_USAGE_STATE: where the stand-in writes run.json
  screen: string         // FAKE_USAGE_SCREEN: the /usage screen the stand-in shows
  decoyUsed: string      // written by the `claude` put first on PATH, should anything start that one
  remove(): void
}

/**
 * Makes the world and points the environment at it. Variables that could point at a real Claude Code, a
 * provider or a running server are taken out first. The variables the probe must add to Claude Code's
 * environment are taken out or set to something else, so that only the server can make them right.
 * A program named `claude` is put first on PATH that starts nothing and only notes it was run: the probe
 * must start CLAUDE_BIN, and if anything looked `claude` up on PATH it finds this one, never a real one.
 */
export function throwawayWorld(prefix: string): Scene {
  const scratch = scratchDir(prefix)
  const at = (name: string): string => join(scratch, name)
  const w: Scene = {
    scratch,
    support: at('support'),
    logs: at('logs'),
    config: at('claude-config'),
    home: at('home'),
    tmp: at('tmp'),
    // Named exactly `claude`: the shared terminal answers the folder-trust question by itself only for a
    // program of that name. Its folder (`bin`) is not the decoy's (`path`), and `bin` is not on PATH.
    bin: at('bin/claude'),
    state: at('fake-state'),
    screen: at('usage-screen.txt'),
    decoyUsed: at('decoy-claude-was-run'),
    remove: () => rmSync(scratch, { recursive: true, force: true }),
  }
  for (const dir of [w.support, w.logs, w.home, w.tmp, w.state, join(w.config, 'projects'), join(w.config, 'sessions'), at('bin'), at('path')]) {
    mkdirSync(dir, { recursive: true })
  }
  writeFileSync(w.bin, `#!/bin/sh\nexec "${process.execPath}" "${FAKE_CLAUDE}" "$@"\n`)
  chmodSync(w.bin, 0o755)
  const decoy = join(at('path'), 'claude')
  writeFileSync(decoy, `#!/bin/sh\necho "$0 $*" >> "${w.decoyUsed}"\nexit 1\n`)
  chmodSync(decoy, 0o755)

  clearAgentEnv()
  for (const name of ['DISABLE_AUTOUPDATER', 'DISABLE_TELEMETRY', 'DISABLE_ERROR_REPORTING', 'CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC']) delete process.env[name]
  Object.assign(process.env, {
    HYPERNOVA_SUPPORT: w.support,
    HYPERNOVA_LOGS: w.logs,
    CLAUDE_CONFIG_DIR: w.config,
    HOME: w.home,
    TMPDIR: w.tmp,
    CLAUDE_BIN: w.bin,
    FAKE_USAGE_STATE: w.state,
    FAKE_USAGE_SCREEN: w.screen,
    // Not what the probe must give Claude Code, so a probe that only passes its own environment on fails.
    LANG: 'C',
    LC_ALL: 'C',
    PATH: `${at('path')}:${process.env.PATH ?? '/usr/bin:/bin'}`,
  })
  return w
}

/** A path's real path, or the path made absolute when it doesn't exist (any more). */
export function realpathOr(p: string): string {
  try {
    return realpathSync(p)
  } catch {
    return resolve(p)
  }
}

/** Whether [inner] is [outer] itself or somewhere inside it. */
export function within(inner: string, outer: string): boolean {
  const rel = relative(outer, inner)
  return rel === '' || (rel.split(sep)[0] !== '..' && !isAbsolute(rel))
}

/** Whether a process with this pid exists (signal 0 sends nothing). */
export function alive(pid: number): boolean {
  try {
    process.kill(pid, 0)
    return true
  } catch {
    return false
  }
}
