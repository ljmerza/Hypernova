// Shared set-up for the usage tests. Imports no product module: each test file
// calls these before its own `await import('../host/…')` lines.

import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

export type Scratch = {
  /** The scratch folder (real path). */
  root: string
  /** A plain folder to hand to calls that take a working folder. */
  work: string
}

export type Looks = {
  /** FAKE_USAGE_STATE. */
  state: string
  /** Where the stand-in writes run.json each time it starts. */
  runJson: string
  /** Prepared copy of usage-api-screens/weeks.txt (the default FAKE_USAGE_SCREEN). */
  weeksScreen: string
  /** Prepared copy of usage-api-screens/no-breakdown.txt. */
  noBreakdownScreen: string
  /** CLAUDE_BIN: the shell script that runs the stand-in, `<scratch>/bin/claude`. */
  bin: string
}

const DROPPED_PREFIXES = ['HYPERNOVA_', 'CLAUDE_', 'FAKE_USAGE']

/**
 * Steps 1 to 3 of the environment: drop every HYPERNOVA_*, CLAUDE_* and FAKE_USAGE* variable, make a
 * scratch folder in the system's temporary folder (real path), and point HYPERNOVA_SUPPORT,
 * HYPERNOVA_LOGS, CLAUDE_CONFIG_DIR, HOME and TMPDIR into it (HOME, CLAUDE_CONFIG_DIR and TMPDIR made).
 */
export function makeScratch(label: string): Scratch {
  for (const name of Object.keys(process.env)) {
    if (DROPPED_PREFIXES.some((p) => name.startsWith(p))) delete process.env[name]
  }
  const root = realpathSync(mkdtempSync(join(tmpdir(), `usage-${label}-`)))

  process.env.HYPERNOVA_SUPPORT = join(root, 'support')
  process.env.HYPERNOVA_LOGS = join(root, 'logs')
  process.env.CLAUDE_CONFIG_DIR = join(root, 'claude-config')
  process.env.HOME = join(root, 'home')
  process.env.TMPDIR = join(root, 'tmp')
  for (const dir of [process.env.HOME, process.env.CLAUDE_CONFIG_DIR, process.env.TMPDIR]) {
    mkdirSync(dir, { recursive: true })
  }

  const work = join(root, 'work')
  mkdirSync(work, { recursive: true })
  return { root, work }
}

/**
 * Step 4, for a file that looks: FAKE_USAGE_STATE (made), FAKE_USAGE_SCREEN (a prepared copy of
 * weeks.txt) and CLAUDE_BIN (a 0755 shell script exec'ing this node with the stand-in screen, named
 * exactly `claude` in `<scratch>/bin/`).
 * `screensDir` and `fakeScript` are found by the calling test file from its own `import.meta.dirname`.
 */
export function prepareLooks(s: Scratch, screensDir: string, fakeScript: string): Looks {
  const state = join(s.root, 'fake-state')
  mkdirSync(state, { recursive: true })

  const screens = join(s.root, 'screens')
  mkdirSync(screens, { recursive: true })
  const weeksScreen = prepareScreen(join(screensDir, 'weeks.txt'), join(screens, 'weeks.txt'))
  const noBreakdownScreen = prepareScreen(join(screensDir, 'no-breakdown.txt'), join(screens, 'no-breakdown.txt'))

  // Named exactly `claude` (Change 1): the server answers Claude Code's folder trust prompt by itself
  // only for a program of that name. It sits in a folder of its own and is never put on PATH.
  const binDir = join(s.root, 'bin')
  mkdirSync(binDir, { recursive: true })
  const bin = join(binDir, 'claude')
  writeFileSync(bin, `#!/bin/sh\nexec ${shellQuote(process.execPath)} ${shellQuote(fakeScript)} "$@"\n`)
  chmodSync(bin, 0o755)

  process.env.FAKE_USAGE_STATE = state
  process.env.FAKE_USAGE_SCREEN = weeksScreen
  process.env.CLAUDE_BIN = bin

  return { state, runJson: join(state, 'run.json'), weeksScreen, noBreakdownScreen, bin }
}

/** Removes the scratch folder and everything in it. */
export function removeScratch(s: Scratch): void {
  rmSync(s.root, { recursive: true, force: true })
}

/** True when the stand-in screen has been started since run.json was last removed. */
export function screenStarted(l: Looks): boolean {
  return existsSync(l.runJson)
}

export function forgetScreenRun(l: Looks): void {
  rmSync(l.runJson, { force: true })
}

/** A screen fixture copied to `dest` with every `@WEEK@` made a date a few days ahead (`Feb 9,`). */
export function prepareScreen(src: string, dest: string): string {
  const text = readFileSync(src, 'utf8')
  writeFileSync(dest, text.replaceAll('@WEEK@', screenDate(Date.now() + 3 * DAY, 'Europe/Berlin')))
  return dest
}

/** A date as the /usage screen writes a reset's day: the month's first three letters, the day, a comma. */
export function screenDate(ms: number, timeZone: string): string {
  const parts = new Intl.DateTimeFormat('en-US', { timeZone, month: 'short', day: 'numeric' }).formatToParts(ms)
  const month = parts.find((p) => p.type === 'month')?.value ?? ''
  const day = parts.find((p) => p.type === 'day')?.value ?? ''
  return `${month.slice(0, 3)} ${day},`
}

/**
 * A time as Claude Code writes it in the usage answer: microseconds and an offset
 * (`…T07:00:00.123456+00:00`). `micro`: the three digits after the milliseconds.
 */
export function ccTime(ms: number, micro = '000'): string {
  // toISOString: YYYY-MM-DDTHH:MM:SS.mmmZ (23 characters before the Z)
  return `${new Date(ms).toISOString().slice(0, 23)}${micro}+00:00`
}

/** The start of the hour `hoursAhead` hours from now, plus `extraMs` (epoch ms). */
export function hourAhead(hoursAhead: number, extraMs = 0): number {
  const h = Math.floor(Date.now() / HOUR) * HOUR
  return h + hoursAhead * HOUR + extraMs
}

/** The whole second at or before `ms`. */
export function toSecond(ms: number): number {
  return Math.floor(ms / 1000) * 1000
}

export const MINUTE = 60_000
export const HOUR = 60 * MINUTE
export const DAY = 24 * HOUR

function shellQuote(s: string): string {
  return `'${s.replaceAll("'", `'\\''`)}'`
}
