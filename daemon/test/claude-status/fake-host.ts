// A stand-in for the status probe's host: a "terminal" that shows a recorded screen, then the recorded
// /status tab once `/status` is typed, and that writes down everything done to it. No program runs.
import { mkdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import type { StatusClock, StatusHost } from '../../src/claude-status/probe.ts'

export const SCREENS = join(import.meta.dirname, '..', 'fixtures', 'status-screens')
export const screen = (name: string) => readFileSync(join(SCREENS, name), 'utf8')

export type Script = {
  /** What the terminal shows before anything is typed. */
  start?: string | null
  /** What it shows once `/status` is typed; a list is shown one after another, the last kept. */
  status?: string | string[] | null
  /** typeInto answers this instead of taking the text. */
  refuseTyping?: string
  /** The terminal is gone from the start. */
  dead?: boolean
  claude?: string | null
}

export type Observed = { typed: string[]; keys: string[]; started: { args: string[]; cwd: string; cols: number; rows: number; extraEnv: Record<string, string> }[]; ended: string[]; killed: number[]; deleted: string[] }

/** A clock that moves only when the probe sleeps, so no test waits for real seconds. */
export function fakeClock(start = 1_800_000_000_000): StatusClock & { t: number } {
  const c = { t: start, now: () => c.t, sleep: async (ms: number) => void (c.t += ms) }
  return c
}

export function fakeHost(folder: string, script: Script): { host: StatusHost; seen: Observed; set(s: Script): void } {
  let s = script
  const seen: Observed = { typed: [], keys: [], started: [], ended: [], killed: [], deleted: [] }
  let typed = false
  let shown = 0
  const host: StatusHost = {
    folder,
    claudeConfigDir: join(folder, 'cfg'),
    findClaude: () => (s.claude === undefined ? '/stand-in/claude' : s.claude),
    hideFolder: (dir) => {
      mkdirSync(dir, { recursive: true })
      return dir
    },
    transcriptFolders: (configDir, cwd) => [join(configDir, 'projects', cwd.replace(/[^A-Za-z0-9]/g, '-'))],
    deleteTranscript: (_c, _cwd, sessionId) => {
      seen.deleted.push(sessionId)
      return true
    },
    guardFlags: async () => ['--settings', '{"disableAllHooks":true}'],
    env: { DISABLE_AUTOUPDATER: '1' },
    newTerminalId: () => `t${seen.started.length + 1}`,
    startTerminal: (o) => {
      typed = false
      shown = 0
      seen.started.push({ args: o.args, cwd: o.cwd, cols: o.cols, rows: o.rows, extraEnv: o.extraEnv })
      return 4242
    },
    linkTerminal: () => {},
    terminalScreen: async () => {
      if (s.dead) return null
      if (!typed) return s.start === null ? null : { text: s.start ?? screen('327-start.txt') }
      const list = s.status === null ? null : Array.isArray(s.status) ? s.status : [s.status ?? screen('327-problems.txt')]
      if (!list) return { text: screen('327-typed.txt') }
      const text = list[Math.min(shown, list.length - 1)]!
      shown++
      return { text }
    },
    terminalAlive: () => !s.dead,
    typeInto: async (_id, text) => {
      seen.typed.push(text)
      if (s.refuseTyping) return { ok: false, reason: s.refuseTyping }
      typed = true
      return { ok: true }
    },
    pressKeys: (_id, keys) => void seen.keys.push(keys),
    endTerminal: async (id) => {
      seen.ended.push(id)
      return true
    },
    killProcess: (pid) => void seen.killed.push(pid),
    inputBox: (lines) => (lines.some((l) => /^❯/.test(l)) ? {} : null),
    menuOn: () => null,
    log: () => {},
    debug: () => {},
  }
  return { host, seen, set: (n) => void (s = n) }
}
