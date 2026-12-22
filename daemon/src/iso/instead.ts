// "Always use isolated agents" (docs/PROTOCOL.md, "Sub-agents sent to isolated sessions"; docs/SECURITY-MODEL.md, risk 28):
// while it is in force, the server answers Claude Code's PreToolUse on its own sub-agent tool with a deny that says to start
// an isolated session instead. It only ever denies, and only that tool: anything it isn't sure of goes on as if there were
// no such thing, so the owner's own hooks and permission rules decide as before. Asked on the server's own hook route only:
// an isolated session's hooks come over its container's socket (iso/hooksock.ts) and never get here.
import { createHash } from 'node:crypto'
import { isolatedHere } from './here.ts'
import { commandOn, noteMode } from './setup.ts'

/** What the denied call is answered with: Claude reads it as the tool's error. */
export const SENT_BACK = 'The owner of this server chose “Always use isolated agents”: start an isolated session for this instead of a sub-agent. ' +
  '`hypernova isolated guide` says how; give it a copy, never the real folder. ' +
  'If it can’t be one (a small thing, or it needs the real folder, a sign-in or the house’s network), or the start is refused, ' +
  'ask for this same sub-agent again: the second ask goes through.'

/** Claude Code's sub-agent tool: `Agent`, and `Task` on older versions. */
const TOOLS: ReadonlySet<unknown> = new Set(['Agent', 'Task'])
/** The built-in sub-agent types that are there to read, and change nothing. */
const ONLY_READ: ReadonlySet<unknown> = new Set(['Explore', 'Plan', 'claude-code-guide'])
const SESSION_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
/** A check that took longer than this lets the call through. */
const SLOW_MS = 500
/** How many sent back are remembered, the oldest forgotten first. A restart forgets them all: one more is sent back. */
const REMEMBERED = 500

const sent = new Set<string>()

export type InsteadHost = {
  isIsolated: (id: string) => boolean
  /** One of the server's own one-off runs, or a `claude -p` or Agent SDK run it didn't start. */
  isNobodys: (id: string) => boolean
  isCodex: (id: string) => boolean
  /** Whether an isolated start would go now (iso/command.ts, startWouldGo). */
  canStart: () => boolean
  log: (...parts: unknown[]) => void
  now?: () => number
}

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

/** The deny for a hook's event, or null: the call goes on as it would. */
export function sentBack(h: InsteadHost, ev: unknown): object | null {
  try {
    if (!isObj(ev) || ev.hook_event_name !== 'PreToolUse' || !TOOLS.has(ev.tool_name)) return null
    if (noteMode() !== 'always' || !commandOn() || !isolatedHere()) return null
    const id = ev.session_id
    const input = ev.tool_input
    if (typeof id !== 'string' || !SESSION_ID.test(id) || !isObj(input) || ONLY_READ.has(input.subagent_type)) return null
    const now = h.now ?? Date.now
    const from = now()
    if (h.isIsolated(id) || h.isCodex(id) || h.isNobodys(id) || !h.canStart()) return null
    if (now() - from > SLOW_MS) return null
    // The same work for the same kind of sub-agent: its short description may be said otherwise the second time.
    const key = `${id} ${createHash('sha256').update(JSON.stringify([input.subagent_type ?? null, input.prompt ?? null])).digest('hex')}`
    if (sent.has(key)) return null
    h.log('isolated: a sub-agent sent back', id.slice(0, 8))
    sent.add(key)
    if (sent.size > REMEMBERED) sent.delete(sent.values().next().value!)
    return { hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision: 'deny', permissionDecisionReason: SENT_BACK } }
  } catch {
    return null
  }
}
