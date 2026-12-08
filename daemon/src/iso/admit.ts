// Which new session ids an isolated session's hook socket takes (docs/SECURITY-MODEL.md, "Isolated sessions", "The hook
// channel"). A hook alone never makes a session: the socket's own id (the one the server started) is taken, and a new one
// only when the run's Claude Code moved to it. Measured on Claude Code 2.1.339: subagents' and fork subagents' hooks carry
// their session's own id (and an agent_id), so they bring no new one. What does: /clear (the session's SessionEnd with
// reason "clear", then the next one's SessionStart from "clear") and a branch or fork of the conversation (Claude Code
// writes the new transcript, its lines `forkedFrom` the session they came from).

/** A run's admission state: the /clear waiting for its successor. */
export type AdmitState = { clearedFrom: { id: string; at: number } | null }

/** How long a /clear waits for its successor's SessionStart. */
export const CLEAR_WINDOW_MS = 60_000
/** How much of a new transcript is read to find what it was forked from. */
export const CHILD_HEAD_MAX = 256 * 1024

/** Notes an event from an admitted id [id] (in [ids]) that a successor may follow: its SessionEnd from /clear. */
export function noteEvent(st: AdmitState, id: string, ev: Record<string, unknown>, ids: Set<string>, now: number): void {
  if (ev.hook_event_name !== 'SessionEnd') return
  if (ev.reason === 'clear' && ids.has(id)) st.clearedFrom = { id, at: now }
  else if (st.clearedFrom?.id === id) st.clearedFrom = null
}

export type AdmitFacts = {
  /** The ids already admitted. */
  ids: Set<string>
  /** The start of the run's own transcript for [id] (read through the guard), or null when there's none. */
  readChild: (id: string) => Buffer | null
  now: number
}

/** Whether the new id [id], named by [ev], is one the run's Claude Code moved to. */
export function admits(st: AdmitState, id: string, ev: Record<string, unknown>, f: AdmitFacts): boolean {
  const c = st.clearedFrom
  if (c && ev.hook_event_name === 'SessionStart' && ev.source === 'clear' && f.now - c.at <= CLEAR_WINDOW_MS && f.ids.has(c.id)) {
    st.clearedFrom = null
    return true
  }
  return forkedFromAdmitted(id, f)
}

/** Whether the run's transcript for [id] has a line of [id]'s forked from an admitted id. */
function forkedFromAdmitted(id: string, f: AdmitFacts): boolean {
  const head = f.readChild(id)
  if (!head) return false
  for (const line of head.subarray(0, CHILD_HEAD_MAX).toString('utf8').split('\n')) {
    if (!line.includes('"forkedFrom"')) continue
    let o: Record<string, any>
    try {
      o = JSON.parse(line)
    } catch {
      continue
    }
    if (o?.sessionId === id && typeof o.forkedFrom?.sessionId === 'string' && f.ids.has(o.forkedFrom.sessionId)) return true
  }
  return false
}
