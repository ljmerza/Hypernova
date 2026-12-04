// The environment every test file sets up before it imports any product module, and small helpers
// that don't touch the product. Nothing here imports the product: a test file calls
// `prepareEnvironment(...)` first, and only then its own `await import('../host/<x>.ts')` lines.

import { chmod, copyFile, mkdir, mkdtemp, readdir, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

export type Scratch = {
  /** The scratch folder itself (removed at the end of the file). */
  root: string
  /** HYPERNOVA_SUPPORT: the server's state folder. */
  support: string
  /** HYPERNOVA_LOGS: the server's log folder. */
  logs: string
  /** CLAUDE_CONFIG_DIR: Claude Code's own folder. */
  claudeDir: string
  home: string
  zdot: string
  /** FAKE_CLAUDE_STATE: the stand-in's marker folder (`signed-in` lives here). */
  fakeState: string
  /** CLAUDE_BIN: this file's own copy of the stand-in. */
  bin: string
  /** Where the tests make their sessions' working folders. */
  work: string
}

const PREFIXES = ['HYPERNOVA_', 'CLAUDE_', 'FAKE_CLAUDE']

/**
 * Steps 1–6 of the environment: clears the variables, makes the scratch folder and its folders, copies the
 * stand-in (`fixture`, found by the caller next to itself) and writes the state files the server must find
 * at start (`stateFiles`: file name in the state folder → JSON value).
 */
export async function prepareEnvironment(fixture: string, stateFiles: Record<string, unknown> = {}): Promise<Scratch> {
  for (const name of Object.keys(process.env)) {
    if (PREFIXES.some((p) => name.startsWith(p))) delete process.env[name]
  }
  const root = await mkdtemp(join(tmpdir(), 'signin-carry-on-tests-'))
  const s: Scratch = {
    root,
    support: join(root, 'support'),
    logs: join(root, 'logs'),
    claudeDir: join(root, 'claude-config'),
    home: join(root, 'home'),
    zdot: join(root, 'zdot'),
    fakeState: join(root, 'fake-claude-state'),
    bin: join(root, 'bin', 'fake-claude.sh'),
    work: join(root, 'projects'),
  }
  for (const dir of [s.home, s.zdot, s.claudeDir, s.support, s.logs]) {
    await mkdir(dir, { recursive: true, mode: 0o700 })
    await chmod(dir, 0o700)
  }
  await mkdir(s.fakeState, { recursive: true })
  await writeFile(join(s.fakeState, 'signed-in'), '')
  await mkdir(join(root, 'bin'), { recursive: true })
  await copyFile(fixture, s.bin)
  await chmod(s.bin, 0o755)
  await mkdir(s.work, { recursive: true })

  process.env.HYPERNOVA_SUPPORT = s.support
  process.env.HYPERNOVA_LOGS = s.logs
  process.env.CLAUDE_CONFIG_DIR = s.claudeDir
  process.env.HOME = s.home
  process.env.ZDOTDIR = s.zdot
  process.env.FAKE_CLAUDE_STATE = s.fakeState
  process.env.CLAUDE_BIN = s.bin

  for (const [name, value] of Object.entries(stateFiles)) {
    await writeFile(join(s.support, name), JSON.stringify(value, null, 2) + '\n', { mode: 0o600 })
  }
  return s
}

/** Removes the scratch folder (the last step of every file). */
export async function removeScratch(s: Scratch): Promise<void> {
  await rm(s.root, { recursive: true, force: true })
}

export const sleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms))

/**
 * Waits (really) until the real clock is past `t`, and returns the real time then: a moment that is both
 * after `t` and not ahead of the real time.
 */
export async function realAfter(t: number): Promise<number> {
  while (Date.now() <= t) await sleep(Math.min(50, Math.max(1, t - Date.now() + 1)))
  return Date.now()
}

/** Lets whatever the last call queued (promises, immediates) run, without any clock moving. */
export const flush = () => new Promise<void>((resolve) => setImmediate(resolve))

/**
 * Polls `probe` until it gives something truthy, and returns that. Fails after `ms`, saying what was
 * awaited and (through `show`) what was there instead.
 */
export async function waitFor<T>(
  what: string,
  probe: () => T | null | undefined | false | Promise<T | null | undefined | false>,
  show?: () => unknown,
  ms = 15_000,
  every = 50,
): Promise<T> {
  const end = Date.now() + ms
  let lastError: unknown
  for (;;) {
    try {
      const got = await probe()
      if (got) return got
    } catch (e) {
      lastError = e
    }
    if (Date.now() > end) {
      let seen = ''
      try {
        seen = show ? `; last seen: ${JSON.stringify(show())}` : ''
      } catch {
        seen = ''
      }
      const why = lastError ? `; last error: ${String(lastError)}` : ''
      throw new Error(`timed out after ${ms} ms waiting for ${what}${seen}${why}`)
    }
    await sleep(every)
  }
}

/** Every file under `dir` (any depth), read whole and joined; '' when the folder isn't there. */
export async function readAllFiles(dir: string): Promise<string> {
  let names: string[]
  try {
    names = (await readdir(dir, { recursive: true })).map(String)
  } catch {
    return ''
  }
  const parts: string[] = []
  for (const name of names.sort()) {
    try {
      parts.push(await readFile(join(dir, name), 'utf8'))
    } catch {
      // a folder, or a file rotated away while reading
    }
  }
  return parts.join('\n')
}

/** A JSON file of the state folder, or undefined while it's missing or half written. */
export async function readStateFile(s: Scratch, name: string): Promise<Record<string, any> | undefined> {
  try {
    return JSON.parse(await readFile(join(s.support, name), 'utf8')) as Record<string, any>
  } catch {
    return undefined
  }
}

/** A plain view of something the product returns, for reading fields its stand-in doesn't spell out. */
export const view = (x: unknown) => (x ?? {}) as Record<string, any>
