// Running git: read-only, never prompting, no pager, no external diff, bounded in time and output.
import { spawn } from 'node:child_process'

/** Given before the subcommand on every invocation. */
export const GIT_GLOBAL_ARGS: readonly string[] = [
  '--no-optional-locks',
  '-c', 'core.quotepath=off',
  '-c', 'core.fsmonitor=false',
  // Change 5: no hook, no external diff from the configuration, never into a submodule.
  '-c', 'core.hooksPath=/dev/null',
  '-c', 'diff.external=',
  '-c', 'diff.ignoreSubmodules=all',
  '-c', 'status.submoduleSummary=false',
]

export type GitResult = {
  /** False when git could not be started at all (then it said nothing and failed). */
  started: boolean
  /** Exit code; null when it was killed or never started. */
  code: number | null
  out: Buffer
  /** The output reached its limit and git was stopped. */
  limited: boolean
  /** The time limit passed and git was stopped. */
  timedOut: boolean
}

export type GitOptions = {
  timeoutMs: number
  maxBytes: number
  /** Extra `-c` settings or options placed before the subcommand, after the fixed ones. */
  globals?: readonly string[]
  /** Extra environment entries. */
  env?: Record<string, string>
  /** Change 5: start this program, with its arguments first, instead of `git`. */
  place?: { program: string; args: readonly string[] } | null
}

/** The environment git runs with; built at each call so the current PATH is used. */
export function gitEnv(extra?: Record<string, string>): NodeJS.ProcessEnv {
  return {
    ...process.env,
    GIT_TERMINAL_PROMPT: '0',
    GIT_PAGER: 'cat',
    PAGER: 'cat',
    GIT_EXTERNAL_DIFF: '',
    LC_ALL: 'C',
    GIT_OPTIONAL_LOCKS: '0',
    ...extra,
  }
}

export function runGit(cwd: string, args: readonly string[], opts: GitOptions): Promise<GitResult> {
  return new Promise<GitResult>((resolve) => {
    const chunks: Buffer[] = []
    let size = 0
    let limited = false
    let timedOut = false
    let settled = false
    let timer: NodeJS.Timeout | undefined

    const finish = (started: boolean, code: number | null) => {
      if (settled) return
      settled = true
      if (timer) clearTimeout(timer)
      resolve({ started, code, out: Buffer.concat(chunks, size), limited, timedOut })
    }

    let child
    try {
      const gitArgs = [...GIT_GLOBAL_ARGS, ...(opts.globals ?? []), ...args]
      const place = opts.place ?? null
      child = spawn(place ? place.program : 'git', place ? [...place.args, ...gitArgs] : gitArgs, {
        cwd,
        env: gitEnv(opts.env),
        stdio: ['ignore', 'pipe', 'ignore'],
        windowsHide: true,
      })
    } catch {
      finish(false, null)
      return
    }

    const stop = () => {
      try { child.kill('SIGKILL') } catch { /* already gone */ }
      child.stdout?.destroy()
      finish(true, null)
    }

    child.on('error', () => {
      // An error before the process ran means it could not start.
      finish(child.pid !== undefined, null)
    })

    child.stdout?.on('data', (chunk: Buffer) => {
      if (settled) return
      const room = opts.maxBytes - size
      if (chunk.length >= room) {
        if (room > 0) { chunks.push(chunk.subarray(0, room)); size += room }
        limited = true
        stop()
        return
      }
      chunks.push(chunk)
      size += chunk.length
    })

    child.on('close', (code) => finish(true, code))

    timer = setTimeout(() => {
      timedOut = true
      stop()
    }, Math.max(0, opts.timeoutMs))
  })
}
