// Pure header helpers.

/** `<kind>; filename="<ascii>"; filename*=UTF-8''<encoded>` */
export function dispositionHeader(name: string, kind: 'attachment' | 'inline' = 'attachment'): string {
  // One `_` per character (code point), not per UTF-16 unit.
  const ascii = name.replace(/[^\x20-\x7e]|["\\]/gu, '_')
  const encoded = encodeURIComponent(name.toWellFormed()).replace(
    /['()*]/g,
    c => '%' + c.charCodeAt(0).toString(16).toUpperCase(),
  )
  return `${kind}; filename="${ascii}"; filename*=UTF-8''${encoded}`
}

const RANGE = /^bytes=(\d*)-(\d*)$/

/** One `bytes=` range over a file [size] bytes long; null for the whole file, 'bad' for unsatisfiable. */
export function readRangeHeader(
  header: string | undefined,
  size: number,
): { start: number; end: number } | null | 'bad' {
  if (header === undefined || header === null) return null
  const match = RANGE.exec(header.replace(/^ +| +$/g, ''))
  if (!match) return null
  const first = match[1]!
  const second = match[2]!
  if (first === '' && second === '') return 'bad'
  let start: number
  let end: number
  if (first === '') {
    const suffix = Number(second)
    if (suffix === 0) return 'bad'
    start = Math.max(0, size - suffix)
    end = size - 1
  } else {
    start = Number(first)
    end = second === '' ? size - 1 : Math.min(Number(second), size - 1)
  }
  if (start >= size || end < start) return 'bad'
  return { start, end }
}
