// "Tell agents about it" (docs/PROTOCOL.md, "The note at a session's start"; docs/SECURITY-MODEL.md, risk 28): what the server
// answers Claude Code's SessionStart hook while the setting `isolatedNote` is on: a few words in the new session's context
// about `hypernova isolated`. Asked by the script the integration installs (hooks/integration.ts), on the server's own hook
// route only: an isolated session's hooks come over its container's socket (iso/hooksock.ts) and never get here.
import { isolatedHere } from './here.ts'
import { commandOn, noteOn, obstacle } from './setup.ts'

/** At most 110 words: every new session carries them. */
export const NOTE = 'Hypernova on this server can run a separate Claude Code agent shut in a container, with one folder and the internet. ' +
  'It is for work that should run by itself, or that is risky on the real files. ' +
  'Start one ONLY when the owner asks for it or agrees to it in this conversation: you may offer it, then wait for their yes. ' +
  'It gets a copy of the project, never the real folder. Whoever starts it watches it, and stops it when it is done. ' +
  'Before you start one, run `hypernova isolated guide`, which says how.'

/** A session that starts with an empty context: new, after a /clear, after a compaction. A resumed one still has the note. */
const EMPTY_CONTEXT: ReadonlySet<unknown> = new Set(['startup', 'clear', 'compact'])
const SESSION_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

export type NoteHost = {
  isIsolated: (id: string) => boolean
  /** One of the server's own one-off runs, or a `claude -p` or Agent SDK run it didn't start: nobody there to ask or agree. */
  isNobodys: (id: string) => boolean
  log: (...parts: unknown[]) => void
}

export const isSessionStart = (ev: unknown): ev is Record<string, unknown> =>
  typeof ev === 'object' && ev !== null && (ev as Record<string, unknown>).hook_event_name === 'SessionStart'

/** The answer to a SessionStart hook: the note, or `{}`. The installed script passes on exactly this shape, in this order. */
export function startAnswer(h: NoteHost, ev: Record<string, unknown>): object {
  const id = ev.session_id
  if (!noteOn() || !commandOn() || !isolatedHere()) return {}
  if (!EMPTY_CONTEXT.has(ev.source) || ev.agent_id || typeof id !== 'string' || !SESSION_ID.test(id)) return {}
  if (h.isIsolated(id) || h.isNobodys(id) || obstacle() !== null) return {}
  h.log('isolated note: told', id.slice(0, 8), ev.source)
  return { hookSpecificOutput: { hookEventName: 'SessionStart', additionalContext: NOTE } }
}
