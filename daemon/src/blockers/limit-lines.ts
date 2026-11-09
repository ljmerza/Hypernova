// Claude Code's own lines about a usage limit and its automatic continue. Pure.

import type { LimitLineReading } from './types.ts'
import { readClockText } from './times.ts'

/** Removes `re` (anchored with $) from the end of `s`, looking only at the last `window` characters. */
function cutTail(s: string, re: RegExp, window: number): string {
  const tail = s.slice(-window)
  const m = re.exec(tail)
  return m ? s.slice(0, s.length - m[0].length) : s
}

export function stripTerminalTail(s: string): string {
  let t = typeof s === 'string' ? s.trim() : ''
  if (t.endsWith(' · esc to cancel')) t = t.slice(0, -' · esc to cancel'.length)
  for (const tail of [' · /rate-limit-options to re-arm', ' · /rate-limit-options to try again']) {
    if (t.endsWith(tail)) {
      t = t.slice(0, -tail.length)
      break
    }
  }
  t = cutTail(t, / \(\/rate-limit-options to [^)]{0,60}\)$/, 100)
  t = cutTail(t, /(?:; ?| )?\/rate-limit-options can arm it again\.?$/, 60)
  for (const tail of [' · press enter to continue', ' · send a prompt to continue']) {
    if (t.endsWith(tail)) {
      t = t.slice(0, -tail.length)
      break
    }
  }
  return t
}

const ARMED = /^(?:Usage limit reached(?: again)? · )?[Cc]ontinuing automatically(?: at)? (.{1,60}?)(?: · esc to cancel)?$/
const WILL_CONTINUE = /^Claude Code will continue automatically(?: at)? (.{1,60}?)\.(?:\s|$)/
const KEEP_OPEN = '. Keep this session open'

export function readLimitLine(s: string, at: number): LimitLineReading | null {
  if (typeof s !== 'string') return null
  const t = s.trim()
  const text = stripTerminalTail(t)

  if (/^Usage limit (?:reset|available again)(?!\w)/.test(t)) return { kind: 'reset', text }

  // Only short lines can be the whole "continuing automatically" form; don't scan long ones.
  const armed = t.length <= 160 ? ARMED.exec(t) : null
  if (armed) return { kind: 'armed', autoResumeAt: readClockText(armed[1]!, at), text }

  const will = WILL_CONTINUE.exec(t)
  if (will) {
    const keep = t.indexOf(KEEP_OPEN)
    return { kind: 'armed', autoResumeAt: readClockText(will[1]!, at), text: keep >= 0 ? t.slice(0, keep) + '.' : t }
  }

  if (/^Automatic continue cancelled · Claude Code exited(?!\w)/.test(t)) return { kind: 'off', why: 'exited', text }
  if (t.startsWith('Automatic continue cancelled')) return { kind: 'cancelled', text }
  if (t.startsWith('Automatic continue was turned off')) return { kind: 'off', why: 'setting', text }
  if (t.startsWith('Automatic continue stopped after repeated')) return { kind: 'off', why: 'repeated', text }
  if (t.startsWith('Automatic continue stopped')) return { kind: 'off', why: 'far', text }
  if (/^Usage limit has reset(?!\w)/.test(t)) return { kind: 'ready', why: 'slept', text }
  if (/^Automatic continue did not run(?!\w)/.test(t)) return { kind: 'ready', why: 'dropped', text }
  return null
}
