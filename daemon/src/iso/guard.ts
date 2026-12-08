// The one way the server reads a file an isolated session could have written (its Claude Code folder: transcripts,
// the registry, todos). The session can write anything there, so every read here: names checked before any open,
// every folder on the way an lstat'd real folder (never a link), the file opened without following a link and
// without waiting on a fifo, a regular file only, and size caps on the file and each line.
import { closeSync, constants, fstatSync, lstatSync, openSync, readSync, readdirSync } from 'node:fs'
import { join } from 'node:path'

export const TRANSCRIPT_MAX = 256 * 1024 * 1024
export const LINE_MAX = 16 * 1024 * 1024

export type Refusal = { refused: 'bad_name' | 'folder_link' | 'missing' | 'not_regular' | 'too_big' }
export type Opened = { fd: number; size: number }

const SAFE_PART = /^[A-Za-z0-9._-]{1,255}$/
const okPart = (p: string): boolean => SAFE_PART.test(p) && p !== '.' && p !== '..'

/** Each folder of [parts] under [root] is a real folder (lstat), not a link; null when one isn't. */
function realFolders(root: string, parts: string[]): string | Refusal {
  let at = root
  try {
    if (!lstatSync(at).isDirectory()) return { refused: 'folder_link' }
  } catch {
    return { refused: 'missing' }
  }
  for (const part of parts) {
    at = join(at, part)
    try {
      const s = lstatSync(at)
      if (!s.isDirectory()) return { refused: 'folder_link' }
    } catch {
      return { refused: 'missing' }
    }
  }
  return at
}

const OPEN_FLAGS = constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK

/** Opens [name] in [root]/[folders...] for reading, or says why not. The caller closes the fd. */
export function openRecordFile(root: string, folders: string[], name: string, pattern?: RegExp, max = TRANSCRIPT_MAX): Opened | Refusal {
  if (!folders.every(okPart) || !okPart(name) || (pattern && !pattern.test(name))) return { refused: 'bad_name' }
  const dir = realFolders(root, folders)
  if (typeof dir !== 'string') return dir
  let fd: number
  try {
    fd = openSync(join(dir, name), OPEN_FLAGS)
  } catch (e) {
    const code = (e as NodeJS.ErrnoException).code
    return { refused: code === 'ENOENT' ? 'missing' : 'not_regular' }
  }
  try {
    const s = fstatSync(fd)
    if (!s.isFile()) {
      closeSync(fd)
      return { refused: 'not_regular' }
    }
    if (s.size > max) {
      closeSync(fd)
      return { refused: 'too_big' }
    }
    return { fd, size: s.size }
  } catch {
    closeSync(fd)
    return { refused: 'not_regular' }
  }
}

/** The whole of a small regular file at [path] (opened without following a link), or null. */
export function readSmall(path: string, max: number): Buffer | null {
  let fd: number
  try {
    fd = openSync(path, OPEN_FLAGS)
  } catch {
    return null
  }
  try {
    const s = fstatSync(fd)
    if (!s.isFile() || s.size > max) return null
    return readAt(fd, 0, s.size)
  } catch {
    return null
  } finally {
    closeSync(fd)
  }
}

/** Reads up to [len] bytes at [pos]. */
export function readAt(fd: number, pos: number, len: number): Buffer {
  const buf = Buffer.allocUnsafe(len)
  let got = 0
  while (got < len) {
    const n = readSync(fd, buf, got, len - got, pos + got)
    if (n <= 0) break
    got += n
  }
  return buf.subarray(0, got)
}

/** The names in [root]/[folders...], every folder on the way a real one; null when one isn't. */
export function listRealDir(root: string, folders: string[]): string[] | null {
  if (!folders.every(okPart)) return null
  const dir = realFolders(root, folders)
  if (typeof dir !== 'string') return null
  try {
    return readdirSync(dir)
  } catch {
    return null
  }
}

/** Whole lines of [data] (without their newline), lines longer than [max] left out and counted, and the unfinished rest. */
export function splitCapped(data: Buffer, max = LINE_MAX): { lines: Buffer[]; dropped: number; rest: Buffer } {
  const lines: Buffer[] = []
  let dropped = 0
  let start = 0
  for (;;) {
    const nl = data.indexOf(0x0a, start)
    if (nl < 0) break
    if (nl - start > max) dropped++
    else if (nl > start) lines.push(data.subarray(start, nl))
    start = nl + 1
  }
  return { lines, dropped, rest: data.subarray(start) }
}
