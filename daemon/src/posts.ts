// A session's events as the apps read them (the chat's posts; docs/PROTOCOL.md, "Events"). The transcript
// reader (normalize/) and everything inside the server keep the reader's own names: events are written and
// changed in place there, so the one place they become the wire's is on the way out (the posts route, the
// live feed's post.added, an agent's posts). Field by field, from the wire plan's Event rows; a field with no
// row, and the values that are already in the wire's shape (a tool call's own input, a chart, why it asked),
// pass as they are. Attached files are the reader's {path, name, mime, size}: each goes out by the file rows.
import { fileOut } from './own-names.ts'

type Obj = Record<string, unknown>

/** Event keys. */
const KEYS: Record<string, string> = {
  approvalId: 'permitRef', blocker: 'holdup', chars: 'letterCount', chart: 'graph', clientId: 'sendRef',
  command: 'slashCall', diff: 'patch', durationMs: 'tookMs', error: 'trouble', exitCode: 'exitStatus',
  files: 'documents', id: 'ref', input: 'toolArgs', kind: 'category', name: 'handle', output: 'printout',
  path: 'location', resolution: 'settledAs', status: 'progress', streaming: 'stillComing', summary: 'gist',
  text: 'content', tone: 'mood', toolUseId: 'callRef', ts: 'stamp', unsent: 'notDelivered',
  ok: 'success', costUsd: 'dollars', turns: 'rounds',
}
/** Event values, by the (reader's) key that holds them. */
const VALUES: Record<string, Record<string, string>> = {
  kind: { approval: 'permit', notice: 'heads_up', result: 'outcome_text', thinking: 'reasoning', tool: 'call' },
  resolution: { allow: 'grant', deny: 'refuse', timeout: 'timed_out', terminal: 'tty' },
  status: { done: 'finished', running: 'in_flight', error: 'broke' },
  tone: { info: 'plain', warn: 'alert', error: 'broke' },
  // A notice's block: the Session.blocked words (batch wire-last); `signed_in` is the fork's own and stays.
  blocker: {
    limit: 'cap_hit', model: 'llm_capped', no_credit: 'credit_out', logged_out: 'signed_out',
    no_subscription: 'plan_absent', on_hold: 'paused_now', provider: 'backend',
  },
}
/** An event's `command` (a slash command it ran): the Command rows. */
const COMMAND_KEYS: Record<string, string> = { args: 'arguments', kind: 'category', name: 'handle' }
const COMMAND_KINDS: Record<string, string> = { bash: 'shell_command', prompt: 'words_sent', skill: 'ability' }
/** An event's `diff` (an edit's patch): the Diff rows. */
const DIFF_KEYS: Record<string, string> = { path: 'location', added: 'linesIn', removed: 'linesOut', hunks: 'chunks' }
const HUNK_KEYS: Record<string, string> = { oldStart: 'beforeFrom', oldLines: 'beforeLength', newStart: 'afterFrom', newLines: 'afterLength', lines: 'textRows' }
const rekey = (o: Obj, keys: Record<string, string>): Obj => Object.fromEntries(Object.entries(o).map(([k, v]) => [keys[k] ?? k, v]))
function diffOut(d: unknown): unknown {
  if (!isObj(d)) return d
  const out = rekey(d, DIFF_KEYS)
  if (Array.isArray(out.chunks)) out.chunks = out.chunks.map((h) => (isObj(h) ? rekey(h, HUNK_KEYS) : h))
  return out
}

/** An event's `unsent` (prompts that didn't reach Claude): the Unsent rows. */
const UNSENT_REASONS: Record<string, string> = { returned: 'handed_back', dropped: 'discarded' }

const isObj = (v: unknown): v is Obj => typeof v === 'object' && v !== null && !Array.isArray(v)

function commandOut(c: unknown): unknown {
  if (!isObj(c)) return c
  const out: Obj = {}
  for (const [k, v] of Object.entries(c)) {
    out[COMMAND_KEYS[k] ?? k] = k === 'kind' && typeof v === 'string' ? (COMMAND_KINDS[v] ?? v) : v
  }
  return out
}

function unsentOut(u: unknown): unknown {
  if (!isObj(u)) return u
  const out: Obj = {}
  for (const [k, v] of Object.entries(u)) {
    if (k === 'reason') out.cause = typeof v === 'string' ? (UNSENT_REASONS[v] ?? v) : v
    else if (k === 'prompts') out.drafts = Array.isArray(v) ? v.map((p) => (isObj(p) ? { content: p.text, sendRef: p.clientId } : p)) : v
    else out[k] = v
  }
  return out
}

/** One event under the wire's names. */
export function postOut(ev: unknown): unknown {
  if (!isObj(ev)) return ev
  const out: Obj = {}
  for (const [k, v] of Object.entries(ev)) {
    let value = v
    if (typeof v === 'string' && VALUES[k]) value = VALUES[k]![v] ?? v
    else if (k === 'command') value = commandOut(v)
    else if (k === 'unsent') value = unsentOut(v)
    else if (k === 'diff') value = diffOut(v)
    else if (k === 'files' && Array.isArray(v)) value = v.map(fileOut)
    out[KEYS[k] ?? k] = value
  }
  return out
}

/** A list of events under the wire's names. */
export const postsOut = (list: unknown): unknown => (Array.isArray(list) ? list.map(postOut) : list)

/** A live-feed message, with the event inside a post.added under the wire's names. */
export function messageOut(msg: unknown): unknown {
  if (isObj(msg) && msg.topic === 'post.added' && 'post' in msg) return { ...msg, post: postOut(msg.post) }
  return msg
}

/** The reverse, for an event a piece made in the wire's names that goes into the reader's keeping. */
const KEYS_IN: Record<string, string> = Object.fromEntries(Object.entries(KEYS).map(([a, b]) => [b, a]))
const VALUES_IN: Record<string, Record<string, string>> = Object.fromEntries(
  Object.entries(VALUES).map(([k, m]) => [k, Object.fromEntries(Object.entries(m).map(([a, b]) => [b, a]))]),
)
export function postIn(ev: unknown): unknown {
  if (!isObj(ev)) return ev
  const out: Obj = {}
  for (const [k, v] of Object.entries(ev)) {
    const key = KEYS_IN[k] ?? k
    let value = v
    if (typeof v === 'string' && VALUES_IN[key]) value = VALUES_IN[key]![v] ?? v
    else if (key === 'unsent' && isObj(v)) {
      const u: Obj = {}
      for (const [uk, uv] of Object.entries(v)) {
        if (uk === 'cause') u.reason = typeof uv === 'string' ? (Object.entries(UNSENT_REASONS).find(([, b]) => b === uv)?.[0] ?? uv) : uv
        else if (uk === 'drafts') u.prompts = Array.isArray(uv) ? uv.map((p) => (isObj(p) ? { text: p.content, clientId: p.sendRef } : p)) : uv
        else u[uk] = uv
      }
      value = u
    }
    out[key] = value
  }
  return out
}
