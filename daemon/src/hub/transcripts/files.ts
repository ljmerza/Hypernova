// Reading files a piece at a time: only regular files, never run, never written.

import { closeSync, constants, fstatSync, openSync, readSync } from 'node:fs'

export const MB = 1024 * 1024
export const KB = 1024

// Opens a file for reading without blocking on a FIFO or device, and without following a final link
// when `noLink` is set. Returns null when it isn't a regular file (the descriptor is closed).
export function openRegular(path: string, noLink = false): { fd: number; size: number; birth: number } | null {
  const flags = constants.O_RDONLY | (constants.O_NONBLOCK ?? 0) | (noLink ? constants.O_NOFOLLOW ?? 0 : 0)
  const fd = openSync(path, flags)
  try {
    const s = fstatSync(fd)
    if (!s.isFile()) {
      closeSync(fd)
      return null
    }
    return { fd, size: s.size, birth: s.birthtimeMs || s.ctimeMs }
  } catch (e) {
    closeSync(fd)
    throw e
  }
}

// Reads up to `max` bytes at `pos`; fewer when the file ends first.
export function bytesAt(fd: number, pos: number, max: number): Buffer {
  const buf = Buffer.allocUnsafe(max)
  let got = 0
  while (got < max) {
    const n = readSync(fd, buf, got, max - got, pos + got)
    if (n <= 0) break
    got += n
  }
  return buf.subarray(0, got)
}

// Whole lines in `data` (split on newline bytes) and what's left after the last newline, still as bytes,
// so a character cut at the end of a read is decoded only once it's whole.
export function splitLines(data: Buffer): { lines: Buffer[]; rest: Buffer } {
  const lines: Buffer[] = []
  let start = 0
  for (;;) {
    const nl = data.indexOf(10, start)
    if (nl < 0) break
    lines.push(data.subarray(start, nl))
    start = nl + 1
  }
  return { lines, rest: Buffer.from(data.subarray(start)) }
}

// A line's JSON object, or undefined for an empty line or one that isn't JSON.
export function parseLine(line: Buffer | string): unknown {
  const s = typeof line === 'string' ? line : line.toString('utf8')
  if (!s.trim()) return undefined
  try {
    return JSON.parse(s)
  } catch {
    return undefined
  }
}
