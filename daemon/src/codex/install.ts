// Finding the Codex program, its version, the version floor and the shared app-server socket.
import { execFile, execFileSync } from 'node:child_process'
import { existsSync, statSync } from 'node:fs'
import path from 'node:path'
import type { InstallCheck } from './contract.ts'

export const FLOOR_VERSION = '0.163.0'
export const CHECKED_VERSION = '0.164.0'

export function versionAtLeast(v: string, min: string): boolean {
  const parts = (s: string) => s.split(/[.-]/).map((p) => { const n = Number(p); return Number.isNaN(n) ? 0 : n })
  const a = parts(v)
  const b = parts(min)
  const n = Math.max(a.length, b.length)
  for (let i = 0; i < n; i++) {
    const x = a[i] ?? 0
    const y = b[i] ?? 0
    if (x !== y) return x > y
  }
  return true
}

export function newestOf(found: readonly string[], versionOf: (bin: string) => string | null): string | null {
  if (found.length === 0) return null
  let best: string = found[0]!
  let bestVersion: string | null = versionOf(best)
  for (const bin of found.slice(1)) {
    const v = versionOf(bin)
    if (v === null) continue
    if (bestVersion === null || (versionAtLeast(v, bestVersion) && !versionAtLeast(bestVersion, v))) {
      best = bin
      bestVersion = v
    }
  }
  return best
}

export type InstallDeps = {
  env: Record<string, string | undefined>
  platform: string
  homeDir: string
  packageManagerDirs: (home: string) => string[]
  loginShell: () => string
  underWsl: () => boolean
  onWindowsDrive: (p: string) => boolean
  trace: (area: string, event: string, fields?: object) => void
  describeExit: (e: unknown) => unknown
  describeArgs: (a: string[]) => { sub: string; flags: string[] }
}

export type Install = {
  locate(): string | null
  versionOf(bin: string): string | null
  check(): InstallCheck
  sharedSocket(bin: string): Promise<string>
}

const NOT_STARTED = 'Codex’s app server didn’t start. Run `codex app-server daemon start` to see why.'

function isFile(p: string): boolean {
  try { return statSync(p).isFile() } catch { return false }
}

export function openInstall(deps: InstallDeps): Install {
  const versions = new Map<string, string | null>()
  // The login shell is asked once per process (per install object): undefined = not asked yet.
  let shellLookup: string | null | undefined

  function versionOf(bin: string): string | null {
    let key = bin
    try { key = `${bin}:${statSync(bin).mtimeMs}` } catch { /* key by the bin alone */ }
    if (versions.has(key)) return versions.get(key)!
    let found: string | null = null
    try {
      const out = execFileSync(bin, ['--version'], { timeout: 10_000, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
      found = /\d+\.\d+\.\d+/.exec(out)?.[0] ?? null
    } catch {
      found = null
    }
    versions.set(key, found)
    return found
  }

  function askLoginShell(): string | null {
    if (shellLookup !== undefined) return shellLookup
    shellLookup = null
    try {
      const out = execFileSync(deps.loginShell(), ['-lc', 'command -v codex'], { timeout: 5000, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim()
      if (out.startsWith('/') && existsSync(out) && !(deps.platform === 'linux' && deps.onWindowsDrive(out) && deps.underWsl())) {
        shellLookup = out
      }
    } catch {
      shellLookup = null
    }
    return shellLookup
  }

  function locate(): string | null {
    const forced = deps.env.HYPERNOVA_CODEX
    if (forced && isFile(forced)) return forced
    const home = deps.homeDir
    const fixed = deps.platform === 'darwin'
      ? [path.join(home, '.local/bin/codex'), '/opt/homebrew/bin/codex', '/usr/local/bin/codex']
      : [path.join(home, '.local/bin/codex'), '/usr/local/bin/codex', '/usr/bin/codex']
    let dirs: string[] = []
    try { dirs = deps.packageManagerDirs(home) } catch { dirs = [] }
    const candidates = [...fixed, ...dirs.map((d) => path.join(d, 'codex'))]
    const present = candidates.filter(isFile)
    if (present.length === 1) return present[0]!
    if (present.length > 1) return newestOf(present, versionOf)
    if (forced) return null
    return askLoginShell()
  }

  function check(): InstallCheck {
    const p = locate()
    const version = p ? versionOf(p) : null
    return { path: p, version, ok: version !== null && versionAtLeast(version, FLOOR_VERSION) }
  }

  function run(bin: string, args: string[], timeout: number): Promise<string> {
    return new Promise((resolve, reject) => {
      execFile(bin, args, { timeout, encoding: 'utf8' }, (error, stdout, stderr) => {
        const summary = deps.describeArgs(args)
        deps.trace('proc', 'exit', { bin: 'codex', sub: summary.sub, flags: summary.flags, exit: error ? deps.describeExit(error) : 0 })
        if (error) {
          const said = String(stderr ?? '').trim()
          reject(new Error(said || error.message))
        } else {
          resolve(String(stdout))
        }
      })
    })
  }

  async function runningSocket(bin: string): Promise<string | null> {
    let out: string
    try { out = await run(bin, ['app-server', 'daemon', 'version'], 15_000) } catch { return null }
    let status: any
    try { status = JSON.parse(out) } catch { return null }
    if (!status || status.status !== 'running' || typeof status.socketPath !== 'string') return null
    const p: string = status.socketPath
    return p.startsWith('~/') ? path.join(deps.homeDir, p.slice(2)) : p
  }

  async function sharedSocket(bin: string): Promise<string> {
    const override = deps.env.HYPERNOVA_CODEX_SOCKET
    if (override) return override
    const first = await runningSocket(bin)
    if (first) return first
    await run(bin, ['app-server', 'daemon', 'start'], 60_000)
    const second = await runningSocket(bin)
    if (second) return second
    throw new Error(NOT_STARTED)
  }

  return { locate, versionOf, check, sharedSocket }
}
