// Live tool output, masked before it reaches a client (Change 1).
// Pure: what of an item's held text can go out now, masked, and what stays held.

/** Characters always kept back on an ordinary piece: a secret may still be arriving in them. */
export const KEEP_TAIL = 256
/** An item quiet this long lets out what's held, except an unfinished last line. */
export const QUIET_MS = 2000
/** Most raw text held per item; past it the oldest goes out. */
export const HOLD_LIMIT = 65536
/** How many cut points are tried before giving up on a cut. */
const TRIES = 64

export type Cut = { send: string; keep: string }

const isBreak = (ch: string | undefined) => ch !== undefined && /\s/.test(ch)

/** Just after the last line ending at or before `upTo` (0 when there's none). */
function lineEndBefore(held: string, upTo: number): number {
  if (upTo <= 0) return 0
  return Math.max(held.lastIndexOf('\n', upTo - 1), held.lastIndexOf('\r', upTo - 1)) + 1
}

/**
 * Splits what's held into a masked part to send and a raw part to keep.
 * - `piece`: everything but the last KEEP_TAIL characters, cut back to a line end, so the cut never falls
 *   inside the unfinished last line (and complete lines go out whole).
 * - `quiet`: every complete line.
 * A cut is used only where masking the two sides apart gives exactly the mask of the whole, so no mask is
 * split by it and what goes out is a prefix of the masked whole; otherwise it moves back to an earlier break.
 * Then, if more than HOLD_LIMIT would stay held, the oldest goes out anyway, at the first good cut at or after
 * the limit (or, failing that, all of it, masked).
 */
export function cutHeld(held: string, mask: (t: string) => string, mode: 'piece' | 'quiet'): Cut {
  const whole = mask(held)
  const clean = (c: number) => c === 0 || c === held.length || mask(held.slice(0, c)) + mask(held.slice(c)) === whole
  const want = lineEndBefore(held, mode === 'quiet' ? held.length : held.length - KEEP_TAIL)
  let cut = 0
  if (want > 0) {
    let tries = 0
    for (let c = want; c > 0 && tries < TRIES; c--) {
      if (c !== want && !isBreak(held[c - 1])) continue
      tries++
      if (clean(c)) { cut = c; break }
    }
  }
  if (held.length - cut > HOLD_LIMIT) {
    const least = held.length - HOLD_LIMIT
    cut = held.length
    let tries = 0
    for (let c = least; c < held.length && tries < TRIES; c++) {
      if (c !== least && !isBreak(held[c - 1])) continue
      tries++
      if (clean(c)) { cut = c; break }
    }
  }
  if (cut === 0) return { send: '', keep: held }
  if (cut === held.length) return { send: whole, keep: '' }
  return { send: mask(held.slice(0, cut)), keep: held.slice(cut) }
}
