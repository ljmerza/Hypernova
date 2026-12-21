// When `hypernova isolated run` is refused for how many run (docs/PROTOCOL.md, "From the server's command", "How many at
// once"): the limit is the owner's (iso/setup.ts, `commandLimit`: 1, 3, 5, 10 or unlimited), the places taken are the
// containers the command started that still hold one (iso/command.ts), and a start that goes on takes the next one alone.
import { Refusal } from '../http/kit.ts'
import type { CommandLimit } from './setup.ts'

/** One place taken: a container the command started, with its session's id; null while it's only just starting or ending. */
export type Taken = { run: string; id: string | null }

/** What a limit is called in a refusal's first word ("Three isolated sessions at a time"). */
const WORDS: Record<number, string> = { 1: 'One', 3: 'Three', 5: 'Five', 10: 'Ten' }

/**
 * The refusal of a start now, or null when it may go: at the limit, or while another start is still going on (they're taken one
 * after another). Lowering the limit below how many run stops none: it only refuses here until fewer run. [running] on the
 * refusal lists each id that holds a place, and [runningIn] the first (what the one-at-a-time answer had).
 */
export function startRefusal(limit: CommandLimit, taken: Taken[], isStarting: boolean): Refusal | null {
  const full = limit !== 'unlimited' && taken.length >= limit
  if (!isStarting && !full) return null
  const ids = taken.map((t) => t.id).filter((id): id is string => id !== null)
  const other = taken.length - ids.length
  const first = limit === 1 ? 'One isolated session at a time from this command' : limit === 'unlimited' ? 'Isolated sessions from this command' : `${WORDS[limit]} isolated sessions at a time from this command`
  const some = taken.length === 1
  const who = `${ids.join(', ')} still ${ids.length === 1 ? 'runs' : 'run'}`
  const more = other === 0 ? '' : ids.length === 0 ? `${other === 1 ? 'another is' : `${other} others are`} just starting or ending` : `, and ${other === 1 ? 'one more is' : `${other} more are`} just starting or ending`
  const why = !full ? 'another is just starting at this moment. Try again in a moment'
    : ids.length === 0 ? more : `${who}${more}. Stop ${some ? 'it' : 'one'} first, or wait for ${some ? 'its end' : 'one to end'}`
  return new Refusal(409, 'isolated_run_busy', `${first}: ${why}${why.endsWith('.') ? '' : '.'}`, { running: ids, ...(ids[0] ? { runningIn: ids[0] } : {}) })
}
