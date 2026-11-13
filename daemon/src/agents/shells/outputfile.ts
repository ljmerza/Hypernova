// Reading the end of a background command's output file, and nothing else of it.
//
// The file is looked at only when its path is absolute, contains no "..", and its file
// name is exactly "<task id>.output"; it must itself be a regular file (checked with
// lstat, and opened with O_NOFOLLOW so a link swapped in afterwards is refused too).
// Only its last 128 bytes are ever read, and only when its size changed since the last
// look (unless the caller forces a look). Nothing read is kept, logged or returned
// except the parsed end.

import { closeSync, constants, fstatSync, lstatSync, openSync, readSync } from 'node:fs'
import { basename, isAbsolute } from 'node:path'

export const TAIL_BYTES = 128

export type FileEnd = { status: 'done' | 'error' | 'stopped'; exitCode: number | null; at: number }

/** What the module remembers between looks at one file. */
export type LookState = { size: number | null }

export function pathAllowed(path: unknown, taskId: string): path is string {
  if (typeof path !== 'string' || path.length === 0) return false
  if (path.includes('\0')) return false
  if (!isAbsolute(path)) return false
  if (path.includes('..')) return false
  return basename(path) === `${taskId}.output`
}

const END_RE = /(?:^|[\r\n])\[(exited with code (-?\d+)|killed|process exited while detached; exit code unknown)\]\s*$/

/** Parses how a command ended from the last bytes of its output file; null: it doesn't say. */
export function parseEnd(tail: string): { status: 'done' | 'error' | 'stopped'; exitCode: number | null } | null {
  const m = END_RE.exec(tail)
  if (!m) return null
  if (m[1] === 'killed') return { status: 'stopped', exitCode: null }
  if (m[2] === undefined) return { status: 'done', exitCode: null }
  const code = Number(m[2])
  if (!Number.isSafeInteger(code)) return null
  return code === 0 ? { status: 'done', exitCode: 0 } : { status: 'error', exitCode: code }
}

/**
 * Looks at a command's output file. Returns its end, or null when it says nothing
 * (path refused, missing, unreadable, not a regular file, unchanged size, no end line).
 */
export function lookAtOutput(path: string | null, taskId: string, state: LookState, force: boolean): FileEnd | null {
  if (!pathAllowed(path, taskId)) return null
  let fd: number | null = null
  try {
    const st = lstatSync(path)
    if (!st.isFile()) {
      state.size = null
      return null
    }
    const changed = state.size !== st.size
    state.size = st.size
    if (!changed && !force) return null
    fd = openSync(path, constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0) | (constants.O_NONBLOCK ?? 0))
    const fst = fstatSync(fd)
    if (!fst.isFile() || fst.ino !== st.ino || fst.dev !== st.dev) return null
    state.size = fst.size
    const len = Math.min(TAIL_BYTES, fst.size)
    if (len <= 0) return null
    const buf = Buffer.alloc(len)
    let got = 0
    while (got < len) {
      const n = readSync(fd, buf, got, len - got, fst.size - len + got)
      if (n <= 0) break
      got += n
    }
    const end = parseEnd(buf.subarray(0, got).toString('utf8'))
    if (!end) return null
    const at = Number.isFinite(fst.mtimeMs) ? Math.floor(fst.mtimeMs) : Date.now()
    return { ...end, at }
  } catch {
    return null
  } finally {
    if (fd !== null) {
      try { closeSync(fd) } catch { /* nothing to do */ }
    }
  }
}
