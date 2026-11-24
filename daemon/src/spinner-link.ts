// A session's working word on its record (`Session.verb`; docs/PROTOCOL.md, "Working words"): what Claude Code's
// spinner shows for the turn, read each time the shared terminals' screens are read (terms.ts hands every screen
// the menu watcher reads to noteScreen); else, for a session with nothing to read, one word picked for the turn
// from the fallback list (spinner-words.ts). The record drops the word when the turn ends (hub/records).
import { join } from 'node:path'
import { getSession, listSessionRecs, tapBroadcast, upsertSession } from './hub.ts'
import { isSdk } from './store.ts'
import { CLAUDE_DIR, SUPPORT } from './util.ts'
import { fallbackWords, openLearned, ownVerbsFor, pickWord, verbOnScreen, type Learned } from './spinner-words.ts'

/** How long a session with a shared terminal is given for its spinner to be read before a word is picked. */
export const PICK_WAIT_MS = 3000

let learned: Learned = openLearned(join(SUPPORT, 'spinner-words.json'))
/** Tests: the learned words from another file. */
export function useLearnedFile(file: string, max?: number): void {
  learned = openLearned(file, max)
}
/** The words learned so far (tests, and nothing else reads them). */
export function learnedWords(): string[] {
  return learned.words()
}

/** Each session in a turn: which turn (its start), whether its screen gave a word, and the pick waiting. */
type Turn = { at: number; screen: boolean; timer: NodeJS.Timeout | null }
const turns = new Map<string, Turn>()

function forget(id: string): void {
  const t = turns.get(id)
  if (t?.timer) clearTimeout(t.timer)
  turns.delete(id)
}

/**
 * A screen a shared terminal showed ([termId], its text): the spinner's word goes on the session the terminal
 * runs, while it works. [drifted]: whether a `claude attach` terminal now shows another job than [sessionId]'s,
 * whose word isn't this session's. The word is learned unless it's one of the owner's own.
 */
export function noteScreen(termId: string, text: string, drifted: (sessionId: string) => boolean): void {
  const r = listSessionRecs().find((s) => s.tty?.ref === termId)
  if (!r || r.engine === 'codex' || r.condition !== 'busy' || r.roundLaunchTime == null) return
  const verb = verbOnScreen(text.split('\n'))
  if (!verb || drifted(r.ref)) return
  let t = turns.get(r.ref)
  if (!t || t.at !== r.roundLaunchTime) {
    forget(r.ref)
    t = { at: r.roundLaunchTime, screen: false, timer: null }
    turns.set(r.ref, t)
  }
  t.screen = true
  if (t.timer) {
    clearTimeout(t.timer)
    t.timer = null
  }
  if (r.verb === verb) return
  const own = ownVerbsFor(r.workFolder, CLAUDE_DIR)
  if (own?.mode !== 'replace' && !own?.verbs.includes(verb)) learned.learn(verb)
  upsertSession(r.ref, { verb })
}

/** A word from the fallback list for a session's turn, unless its screen gave one first. */
function pick(id: string, at: number): void {
  const t = turns.get(id)
  if (!t || t.at !== at) return
  t.timer = null
  if (t.screen) return
  const r = getSession(id)
  if (!r || r.engine === 'codex' || r.roundLaunchTime !== at || r.condition === 'resting' || r.condition === 'over' || r.condition === 'broke') return
  const word = pickWord(fallbackWords(learned.words(), ownVerbsFor(r.workFolder, CLAUDE_DIR)), `${id}:${at}`)
  if (word && r.verb !== word) upsertSession(id, { verb: word })
}

/** Every session clients hear of: a new turn starts its wait for a word, the end of one forgets it. */
function heard(msg: object): void {
  // What clients hear, in the wire's names (the live feed's chat.changed and chat.gone).
  const m = msg as { topic?: string; ref?: string; chat?: { ref: string; engine?: string; roundLaunchTime?: number | null } }
  if (m.topic === 'chat.gone' && typeof m.ref === 'string') return forget(m.ref)
  const s = m.topic === 'chat.changed' ? m.chat : undefined
  if (!s || typeof s.ref !== 'string') return
  if (s.engine === 'codex' || s.roundLaunchTime == null) return forget(s.ref)
  const known = turns.get(s.ref)
  if (known && known.at === s.roundLaunchTime) return
  forget(s.ref)
  const at = s.roundLaunchTime
  const t: Turn = { at, screen: false, timer: null }
  turns.set(s.ref, t)
  // Never inside the broadcast itself: the pick is a change of its own, after this one has gone out. A run in the
  // server's SDK has no terminal to read, so it gets its word at once; any other is given time for its terminal to
  // come up and be read first, so its word doesn't change from a pick to the screen's.
  t.timer = setTimeout(() => pick(s.ref, at), isSdk(s.ref) ? 0 : PICK_WAIT_MS)
  t.timer.unref?.()
}
// hub.ts can reach this module through an import cycle before its own pieces are made, so the tap is set once
// every module has run.
setImmediate(() => tapBroadcast(heard))
