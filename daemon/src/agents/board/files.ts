// Small, careful readers of Claude Code's files. Nothing here throws: what can't be
// read is not there. Every read checks first that the file, links resolved, sits
// inside the folder it is allowed in (the session's subagents or run summaries folder).

import * as fs from 'node:fs'
import * as path from 'node:path'

export type FileStat = { size: number; mtime: number }

/** True when `p`, links resolved, is inside `root` (links resolved too). */
export function inside(p: string, root: string): boolean {
  try {
    const r = fs.realpathSync(root)
    const q = fs.realpathSync(p)
    return q.startsWith(r + path.sep)
  } catch {
    return false
  }
}

/** A folder's modification time, or null when there's no folder there. */
export function dirTime(p: string): number | null {
  try {
    const st = fs.statSync(p, { throwIfNoEntry: false })
    return st && st.isDirectory() ? st.mtimeMs : null
  } catch {
    return null
  }
}

/** A regular file's size and time, when it's inside `root`; else null. */
export function fileStat(p: string | null, root: string): FileStat | null {
  if (typeof p !== 'string' || p === '') return null
  try {
    const st = fs.statSync(p, { throwIfNoEntry: false })
    if (!st || !st.isFile()) return null
    if (!inside(p, root)) return null
    return { size: st.size, mtime: st.mtimeMs }
  } catch {
    return null
  }
}

/** The names in a folder (sorted), or null. */
export function readFolder(p: string): string[] | null {
  try {
    return fs.readdirSync(p).sort()
  } catch {
    return null
  }
}

/** Up to `len` bytes of a regular file inside `root`, from `pos`. */
export function readRange(p: string, root: string, pos: number, len: number): Buffer | null {
  if (!(len > 0) || !(pos >= 0)) return null
  if (!inside(p, root)) return null
  let fd: number | null = null
  try {
    fd = fs.openSync(p, fs.constants.O_RDONLY)
    if (!fs.fstatSync(fd).isFile()) return null
    const buf = Buffer.alloc(len)
    let got = 0
    while (got < len) {
      const n = fs.readSync(fd, buf, got, len - got, pos + got)
      if (n <= 0) break
      got += n
    }
    return buf.subarray(0, got)
  } catch {
    return null
  } finally {
    if (fd !== null) try { fs.closeSync(fd) } catch { /* nothing */ }
  }
}

/** A small regular file's whole text (at most `max` bytes), or null. */
export function readSmall(p: string, root: string, max: number): string | null {
  const st = fileStat(p, root)
  if (!st) return null
  if (st.size === 0) return ''
  const buf = readRange(p, root, 0, Math.min(st.size, max))
  return buf ? buf.toString('utf8') : null
}

export type LineState = { skip: boolean }

/**
 * The complete lines in `buf` (bytes read from where reading had got to), and how many
 * bytes they used. `state.skip`: a cut line comes first, dropped up to its line break.
 * A chunk as long as `max` with no line break in it is dropped whole (a line too long
 * to follow), and what follows it skipped to the next line break.
 */
export function takeLines(buf: Buffer, state: LineState, max: number): { lines: string[]; used: number } {
  let pos = 0
  if (state.skip) {
    const nl = buf.indexOf(10)
    if (nl < 0) {
      if (buf.length >= max) return { lines: [], used: buf.length }
      return { lines: [], used: 0 }
    }
    pos = nl + 1
    state.skip = false
  }
  const last = buf.lastIndexOf(10)
  if (last < pos) {
    if (buf.length >= max) {
      state.skip = true
      return { lines: [], used: buf.length }
    }
    return { lines: [], used: pos }
  }
  const text = buf.subarray(pos, last).toString('utf8')
  return { lines: text.split('\n'), used: last + 1 }
}

export function parseLine(line: string): Record<string, unknown> | null {
  const t = line.trim()
  if (t === '') return null
  try {
    const v: unknown = JSON.parse(t)
    return v !== null && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : null
  } catch {
    return null
  }
}

/** Whether the byte just before `pos` is a line break (a read starting there cuts no line). */
export function startsLine(p: string, root: string, pos: number): boolean {
  if (pos <= 0) return true
  const b = readRange(p, root, pos - 1, 1)
  return b !== null && b.length === 1 && b[0] === 10
}
