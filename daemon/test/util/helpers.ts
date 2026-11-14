// Every test that touches util.ts goes through here: util.ts is imported only in a child process whose
// environment is built from nothing, inside the test's own mkdtemp folder, with a fake `claude`.
// Nothing here imports util.ts into the test's own process.
import { mkdtempSync, mkdirSync, rmSync, writeFileSync, readFileSync, existsSync, chmodSync, realpathSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { spawnSync, spawn } from 'node:child_process'

export const WORK = join(dirname(dirname(fileURLToPath(import.meta.url))), '..', 'src')
export const UTIL = join(WORK, 'util.ts')
export const NODE_DIR = dirname(process.execPath)

export type Env = Record<string, string | undefined>

export type Sandbox = {
  root: string
  home: string
  bin: string
  support: string
  logs: string
  claudeDir: string
  /** The fake program CLAUDE_BIN points at by default (not created until `fakeClaude` writes it). */
  fake: string
  counter: string
  env: (extra?: Env) => Record<string, string>
  fakeClaude: (path: string, output: string, opts?: { exitCode?: number }) => string
  runs: () => number
  run: <T = unknown>(body: string, opts?: RunOpts) => T
  runRaw: (body: string, opts?: RunOpts) => { status: number | null; stdout: string; stderr: string; result: unknown }
  start: (body: string, opts?: RunOpts) => { done: Promise<{ code: number | null; stderr: string; result: unknown }> }
  cleanup: () => void
}

export type RunOpts = { env?: Env; util?: string; timeout?: number; /** Code run before util.ts is imported. */ pre?: string }

let scriptN = 0

export function sandbox(): Sandbox {
  const root = realpathSync(mkdtempSync(join(tmpdir(), 'util-test-')))
  const home = join(root, 'home')
  const bin = join(root, 'bin')
  mkdirSync(home)
  mkdirSync(bin)
  // Child scripts get a package scope of their own, so a test's broken <root>/package.json can't stop them loading.
  const scripts = join(root, 'scripts')
  mkdirSync(scripts)
  writeFileSync(join(scripts, 'package.json'), '{"type":"module"}\n')
  const support = join(home, 'support')
  const logs = join(home, 'logs')
  const claudeDir = join(home, 'claude-config')
  const fake = join(root, 'fake', 'claude')
  const counter = join(root, 'runs.txt')
  // bash -l reads only the fake home's startup files: PATH becomes the test's own folder, so nothing else is found.
  writeFileSync(join(home, '.bash_profile'), `PATH='${bin}'\nexport PATH\n`)

  const env = (extra: Env = {}): Record<string, string> => {
    const base: Env = {
      HOME: home,
      HYPERNOVA_SUPPORT: support,
      HYPERNOVA_LOGS: logs,
      CLAUDE_CONFIG_DIR: claudeDir,
      CLAUDE_BIN: fake,
      PATH: `${bin}:${NODE_DIR}`,
      ...extra,
    }
    const out: Record<string, string> = {}
    for (const [k, v] of Object.entries(base)) if (v !== undefined) out[k] = v
    return out
  }

  const fakeClaude = (path: string, output: string, opts: { exitCode?: number } = {}): string => {
    mkdirSync(dirname(path), { recursive: true })
    const quoted = output.replace(/'/g, `'\\''`)
    writeFileSync(path, `#!/bin/sh\necho run >> '${counter}'\nprintf '%s\\n' '${quoted}'\nexit ${opts.exitCode ?? 0}\n`)
    chmodSync(path, 0o755)
    return path
  }

  const runs = (): number => (existsSync(counter) ? readFileSync(counter, 'utf8').split('\n').filter(Boolean).length : 0)

  const script = (body: string, util: string, pre = ''): { file: string; result: string } => {
    const n = ++scriptN
    const file = join(scripts, `child-${process.pid}-${n}.mjs`)
    const result = join(scripts, `result-${process.pid}-${n}.json`)
    writeFileSync(
      file,
      `import * as fs from 'node:fs'\nimport * as path from 'node:path'\nimport * as os from 'node:os'\n${pre}\n` +
        `const u = await import(${JSON.stringify(pathToFileURL(util).href)})\n` +
        `const out = await (async () => {\n${body}\n})()\n` +
        `fs.writeFileSync(${JSON.stringify(result)}, JSON.stringify(out === undefined ? null : out))\n`,
    )
    return { file, result }
  }

  const readResult = (file: string): unknown => (existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : undefined)

  const runRaw = (body: string, opts: RunOpts = {}) => {
    const s = script(body, opts.util ?? UTIL, opts.pre)
    const r = spawnSync(process.execPath, [s.file], {
      env: env(opts.env),
      cwd: root,
      encoding: 'utf8',
      timeout: opts.timeout ?? 60_000,
      stdio: ['ignore', 'pipe', 'pipe'],
    })
    return { status: r.status, stdout: r.stdout ?? '', stderr: r.stderr ?? '', result: readResult(s.result) }
  }

  const run = <T,>(body: string, opts: RunOpts = {}): T => {
    const r = runRaw(body, opts)
    if (r.status !== 0 || r.result === undefined) throw new Error(`child failed (${r.status}):\n${r.stderr}`)
    return r.result as T
  }

  const start = (body: string, opts: RunOpts = {}) => {
    const s = script(body, opts.util ?? UTIL, opts.pre)
    const child = spawn(process.execPath, [s.file], { env: env(opts.env), cwd: root, stdio: ['ignore', 'ignore', 'pipe'] })
    let stderr = ''
    child.stderr.on('data', (d: Buffer) => (stderr += d.toString()))
    const done = new Promise<{ code: number | null; stderr: string; result: unknown }>((resolve) =>
      child.on('close', (code) => resolve({ code, stderr, result: readResult(s.result) })),
    )
    return { done }
  }

  const cleanup = (): void => rmSync(root, { recursive: true, force: true })

  return { root, home, bin, support, logs, claudeDir, fake, counter, env, fakeClaude, runs, run, runRaw, start, cleanup }
}

/** Runs `fn` with a fresh sandbox, removed afterwards. */
export async function withSandbox<T>(fn: (s: Sandbox) => T | Promise<T>): Promise<T> {
  const s = sandbox()
  try {
    return await fn(s)
  } finally {
    s.cleanup()
  }
}

/** The system-wide places a Linux `findClaude` looks; a test that needs them absent skips when one exists. */
export const SYSTEM_CANDIDATES = ['/usr/local/bin/claude', '/usr/bin/claude', '/opt/homebrew/bin/claude']
export const systemClaudePresent = (): string | undefined => SYSTEM_CANDIDATES.find((p) => existsSync(p))
