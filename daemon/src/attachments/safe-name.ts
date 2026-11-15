/** The longest a saved name may be, in characters (code points). */
export const MAX_NAME_CHARS = 120
/** The longest extension kept when cutting, the dot included. */
const MAX_EXT_CHARS = 12
/** File systems commonly cap one name at 255 bytes; stay under it whatever the characters. */
const MAX_NAME_BYTES = 255

// `"`, `:`, C0 controls, DEL + C1 controls, line/paragraph separators,
// embedding/override controls U+202A–U+202E and isolates U+2066–U+2069.
// `/` and `\` cannot survive the last-part step, but are listed for defence in depth.
const UNSAFE = /[":/\\\u0000-\u001f\u007f-\u009f\u2028\u2029\u202a-\u202e\u2066-\u2069]/gu

function cutChars(chars: string[], max: number): string[] {
  if (chars.length <= max) return chars
  const name = chars.join('')
  const dot = name.lastIndexOf('.')
  let ext: string[] = []
  if (dot > 0) {
    const e = Array.from(name.slice(dot))
    if (e.length > 1 && e.length <= MAX_EXT_CHARS) ext = e
  }
  return chars.slice(0, max - ext.length).concat(ext)
}

/** The name an upload is saved under: one plain file name, never a path, never disguised. */
export function safeName(input: string): string {
  const raw = String(input ?? '')
  const parts = raw.split(/[/\\]/)
  let name = (parts[parts.length - 1] ?? '').normalize('NFC')
  name = name.replace(UNSAFE, '-')
  name = name.replace(/^[.\s]+/u, '').trim()
  let chars = cutChars(Array.from(name), MAX_NAME_CHARS)
  // Keep under the file system's byte limit too (4-byte characters × 120 would pass it).
  while (chars.length > 0 && Buffer.byteLength(chars.join(''), 'utf8') > MAX_NAME_BYTES) {
    chars = cutChars(chars, chars.length - 1)
  }
  name = chars.join('').trim()
  // A cut can expose nothing new at the start, but re-check in case it left only dots/space.
  name = name.replace(/^[.\s]+/u, '').trim()
  return name || 'file'
}
