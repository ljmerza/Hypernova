// The few file operations the saved sign-ins need, over any path they're given (the places come from the caller, so a test
// uses a throwaway home): read a regular file's text, write a file whole by a temporary file and a rename keeping the file's own
// permissions, and make a folder only the owner can enter. Nothing here logs, and nothing reads a path it wasn't given.
import { chmodSync, closeSync, existsSync, fsyncSync, mkdirSync, openSync, readFileSync, realpathSync, renameSync, statSync, unlinkSync, writeSync, fchmodSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { basename, dirname, join } from 'node:path'

/** The most of one file read: Claude Code's config file holds a history and can be large, a credentials file never is. */
export const MAX_READ = 16 * 1024 * 1024

export class Unreadable extends Error {}

/** The file's text; null when there is none. A folder, a device, a file over [MAX_READ] or one that can't be read: Unreadable. */
export function readText(path: string): string | null {
  let st
  try {
    st = statSync(path)
  } catch (e) {
    const code = (e as NodeJS.ErrnoException).code
    if (code === 'ENOENT' || code === 'ENOTDIR') return null
    throw new Unreadable(`${basename(path)} can’t be read`)
  }
  if (!st.isFile() || st.size > MAX_READ) throw new Unreadable(`${basename(path)} isn’t a file this reads`)
  try {
    return readFileSync(path, 'utf8')
  } catch {
    throw new Unreadable(`${basename(path)} can’t be read`)
  }
}

/** The file's permission bits, or [fallback] when there is no file. */
export function modeOf(path: string, fallback = 0o600): number {
  try {
    return statSync(path).mode & 0o777
  } catch {
    return fallback
  }
}

/**
 * Writes [text] as the whole of [path]: a new file beside it with the file's own permissions ([fallback] if there is none), then a
 * rename over it, so a reader sees the old text or the new and never half. A link is followed to its file, so the link stays.
 * The folder must be there.
 */
export function writeKeeping(path: string, text: string, fallback = 0o600): void {
  const target = existsSync(path) ? realpathSync(path) : path
  const mode = modeOf(target, fallback)
  const tmp = join(dirname(target), `.${basename(target)}.${process.pid}.${randomBytes(6).toString('hex')}.tmp`)
  let fd: number | null = null
  try {
    fd = openSync(tmp, 'wx', mode)
    fchmodSync(fd, mode)
    const buf = Buffer.from(text, 'utf8')
    let off = 0
    while (off < buf.length) off += writeSync(fd, buf, off, buf.length - off)
    fsyncSync(fd)
    closeSync(fd)
    fd = null
    renameSync(tmp, target)
  } catch (err) {
    if (fd !== null) {
      try {
        closeSync(fd)
      } catch {}
    }
    try {
      unlinkSync(tmp)
    } catch {}
    throw err
  }
}

/** A folder only the owner may enter, made (and its owner-only mode made sure of) if it isn't there. */
export function privateFolder(path: string): void {
  mkdirSync(path, { recursive: true, mode: 0o700 })
  chmodSync(path, 0o700)
}

export function dropFile(path: string): void {
  try {
    unlinkSync(path)
  } catch (e) {
    if ((e as NodeJS.ErrnoException).code !== 'ENOENT') throw e
  }
}
