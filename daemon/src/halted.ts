// A stopped turn's one line in the chat, and who stopped it (docs/PROTOCOL.md, "Stopped turns"). The transcript
// reader makes the line from Claude Code's "[Request interrupted…" entry, saying nobody in particular; Claude Code
// 2.1.335 and newer also send an Interrupt hook that says who, which marks that line, or makes it when Claude Code
// wrote no entry (a turn stopped before Claude answered anything). One line per turn either way.
import { randomUUID } from 'node:crypto'
import type { Post, HaltedBy } from './normalize/contract.ts'

/** The hook's `source` as the wire says it: a person (here, at the keyboard, or Hypernova's own Stop), another session's Claude, or Claude Code itself. */
export function haltedByOf(source: string | null): HaltedBy {
  switch (source) {
    case 'user':
      return 'person'
    case 'session':
      return 'other_chat'
    case 'system':
      return 'claude_code'
    default:
      return 'unclear'
  }
}

export type HaltHost = {
  /** Reads what the session's transcript has added, so a line Claude Code has just written is in the list. */
  catchUp(id: string): void
  /** The session's events as read, or null when it has none. */
  events(id: string): Post[] | null
  putEvent(id: string, ev: Post): void
  emitEvent(id: string, eventId: string): void
}

/**
 * The Interrupt hook for the main agent's turn: the turn's stop line says [by]. A line the reader made saying
 * nobody in particular takes [by]; a line that already says who stays as it is; with none since the turn's prompt,
 * a new one is added at the end.
 */
export function markHalted(host: HaltHost, id: string, by: HaltedBy, now = Date.now()): void {
  host.catchUp(id)
  const list = host.events(id)
  if (!list) return
  for (let i = list.length - 1; i >= 0; i--) {
    const e = list[i]!
    if (e.kind === 'user') break
    if (e.kind === 'notice' && e.haltedBy !== undefined) {
      if (e.haltedBy === 'unclear' && by !== 'unclear') {
        e.haltedBy = by
        host.emitEvent(id, e.id)
      }
      return
    }
  }
  host.putEvent(id, { id: `halt:${randomUUID()}`, kind: 'notice', ts: now, text: 'Stopped.', tone: 'info', haltedBy: by })
}
