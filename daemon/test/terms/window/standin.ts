import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import type { WindowHost } from '../../../src/terms/window/window.ts'

export type Recorded = { file: string; args: string[]; timeoutMs: number }
export type Canned = string | Error | Promise<string>

/** A throwaway folder under the temporary folder; call the returned cleanup at the end. */
export function tempDir(): { dir: string; cleanup: () => void } {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'hn-window-test-'))
  return { dir, cleanup: () => fs.rmSync(dir, { recursive: true, force: true }) }
}

export type StandIn = {
  host: WindowHost
  calls: Recorded[]
  logs: unknown[][]
  /** Paths `exists` answers true for (besides real ones under the test's own folder). */
  present: Set<string>
  alivePids: Set<number>
  /** Decides each run's answer; the default answers '' for everything. */
  answer: (call: Recorded) => Canned
  holders: Map<string, { app: string | null; socket: string | null; windows: number }>
  setting: { app: string | null }
  claude: { path: string | null }
  unavailableError: Error
}

/** A host whose `run` records the call and answers as the test says: it never starts anything. */
export function standIn(supportDir: string, opts: { canOpen?: boolean; env?: Record<string, string | undefined> } = {}): StandIn {
  const s: StandIn = {
    calls: [],
    logs: [],
    present: new Set(),
    alivePids: new Set(),
    answer: () => '',
    holders: new Map(),
    setting: { app: null },
    claude: { path: null },
    unavailableError: new Error('not a Mac'),
    host: undefined as unknown as WindowHost,
  }
  s.host = {
    supportDir,
    nodePath: '/stand-in/node',
    hnScript: '/stand-in/hn.ts',
    env: opts.env ?? {},
    findClaude: () => s.claude.path,
    canOpenWindows: () => opts.canOpen ?? true,
    unavailable: () => s.unavailableError,
    terminalApp: () => s.setting.app,
    holder: (id) => s.holders.get(id) ?? null,
    run: (file, args, timeoutMs) => {
      const call = { file, args: [...args], timeoutMs }
      s.calls.push(call)
      try {
        const a = s.answer(call)
        if (a instanceof Error) return Promise.reject(a)
        return Promise.resolve(a)
      } catch (err) {
        return Promise.reject(err)
      }
    },
    exists: (p) => s.present.has(p) || (p.startsWith(supportDir) && fs.existsSync(p)),
    alive: (pid) => s.alivePids.has(pid),
    log: (...parts) => {
      s.logs.push(parts)
    },
  }
  return s
}

/** Lets pending promise callbacks run. */
export const settle = () => new Promise<void>((resolve) => setImmediate(resolve))
