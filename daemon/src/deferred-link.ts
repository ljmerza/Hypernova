// Deferred messages (deferred/deferred.ts) connected to this daemon: what the store is told about
// sessions and limits, how a message goes, and what clients hear. docs/PROTOCOL.md, "Deferred messages".
import { randomUUID } from 'node:crypto'
import { basename, join } from 'node:path'
import { SUPPORT, log } from './util.ts'
import { broadcast, getSession, listSessions, notice, pendingApprovals, tapBroadcast, type Session } from './hub.ts'
import { getAccount } from './account.ts'
import { codexState } from './codex/account.ts'
import { wentOn } from './rewound.ts'
import { attachmentFile, splitAttachments, withAttachments, type Attachment } from './attachments.ts'
import { approvedMcp, approvedMcpArgs, type ApprovedMcp } from './mcp-view.ts'
import { startMode } from './start-modes.ts'
import { DeferredError, openDeferred, type Deferred, type DeferredStore, type DeliverResult, type NewSession, type SessionView } from './deferred/deferred.ts'

/** What http.ts lends: where a session's conversation is now, the prompt route's own sending, and New session's own starting. */
export type DeferredOps = {
  current(id: string): string
  send(id: string, text: string): Promise<unknown>
  start(o: { agent: string; folder: string; permissionMode: string; prompt: string; title: string | null; mcpArgs?: string[] }): Promise<string>
}
let ops: DeferredOps | null = null
export function useDeferredOps(o: DeferredOps): void {
  ops = o
}

const current = (id: string) => (ops ? ops.current(id) : wentOn(id))

/** Stopped by a usage limit, with the reset if it's known (Infinity: limited, reset unknown); null: not limited. */
function limitedUntil(r: NonNullable<ReturnType<typeof getSession>>): number | null {
  if (r.agent === 'codex') {
    const u = codexState()?.usage
    if (!u?.limited) return null
    return [u.fiveHour, u.sevenDay].filter((w) => w && w.pct >= 100).map((w) => w!.resetsAt)[0] ?? Infinity
  }
  const b = r.blocked
  if (b?.kind === 'limit' || (b?.kind === 'model' && b.resetsAt != null)) return b.resetsAt ?? Infinity
  return null
}

function sessionView(id: string): SessionView {
  const sid = current(id)
  const r = getSession(sid)
  if (!r) return { exists: false, busy: false, needsPerson: false, limitedUntil: null }
  return {
    exists: true,
    busy: r.state === 'working' || r.state === 'starting',
    needsPerson: r.state === 'needs_you' || !!r.menu || pendingApprovals().some((a) => a.sessionId === sid),
    limitedUntil: limitedUntil(r),
  }
}

/** The soonest known reset of a limit the account is under now; a window that's merely open doesn't count. */
function nextLimitReset(): number | null {
  const a = getAccount()
  return a.state === 'limited' ? (a.limit?.resetsAt ?? null) : null
}

/** A limit stopping new work on the account (one model's window, or credits still paying, don't), as the store wants it: the reset, or Infinity if unknown; null: not limited. */
function accountLimitedUntil(): number | null {
  const a = getAccount()
  if ((a.state === 'limited' || a.state === 'no_credit') && a.limit && a.limit.window !== 'model' && !a.limit.usingCredits) return a.limit.resetsAt ?? Infinity
  return null
}

// The prompt route's and New session's refusals (http.ts), as the store's results.
const NEEDS_PERSON = new Set(['needs_answer', 'waiting'])
const BUSY = new Set(['starting', 'typing', 'terminal_busy'])
const GONE = new Set(['no_session', 'switched', 'folder_gone', 'bad_project'])
const REFUSED = new Set(['no_terminal', 'mac_privacy', 'unreadable', 'no_project', 'no_prompt', 'bad_agent', 'bad_mode', 'bypass_root', 'unknown_effort', 'no_codex', 'codex_too_old', 'sdk_missing', 'no_provider'])

/** What a client sees of a message: the store keeps its files as mentions in the text, as the prompt will have them. */
export type DeferredView = Deferred & { files: Attachment[] }
export function deferredView(item: Deferred): DeferredView {
  return { ...item, ...splitAttachments(item.text) }
}

/**
 * The text to store for an edit, as the prompt route would build it. Left out, [text] keeps the
 * words and [files] the files. What the store can't take (a text that isn't one, nothing at all) it refuses.
 */
export function editedText(item: Deferred, text: unknown, files?: string[]): unknown {
  const was = splitAttachments(item.text)
  const words = text === undefined ? was.text : text
  return typeof words === 'string' ? withAttachments(words.trim(), files ?? was.files.map((f) => f.path)) : words
}

/** The files messages still to go will need: the 30-day cleanup leaves them. A sent or cancelled message's aren't here. */
export function waitingAttachments(): string[] {
  return deferred().list().filter((i) => i.status !== 'sent').flatMap((i) => splitAttachments(i.text).files.map((f) => f.path))
}

/** What was last said for a folder about MCP servers held back, so a repeat doesn't say it every day (a restart says it once more). */
const saidHeld = new Map<string, string>()

/** How many names a note and a notice list before "and N more". The names come from the folder's own file, so they're kept short too. */
const NAMES_SHOWN = 5
const NAME_LONG = 60

function heldWords(guard: ApprovedMcp): string | null {
  if (guard.strict) return 'A .mcp.json there couldn’t be read, so no MCP servers were started.'
  if (!guard.held.length) return null
  const names = guard.held.slice(0, NAMES_SHOWN).map((n) => (n.length > NAME_LONG ? `${n.slice(0, NAME_LONG)}…` : n))
  const more = guard.held.length - names.length
  return `Left out MCP servers you haven’t approved: ${names.join(', ')}${more > 0 ? ` and ${more} more` : ''}.`
}

/** Say what was held back: in the session's chat every time, to the phone when the words change. */
function sayHeld(sessionId: string, folder: string, guard: ApprovedMcp): void {
  const words = heldWords(guard)
  if (!words) {
    saidHeld.delete(folder)
    return
  }
  notice(sessionId, words, 'warn')
  if (saidHeld.get(folder) === words) return
  saidHeld.set(folder, words)
  broadcast({ t: 'note', note: { id: `no_${randomUUID()}`, automationId: null, runId: null, name: 'Scheduled session', text: `Started in ${basename(folder)}. ${words}`, to: 'phone', at: Date.now(), ask: null } })
}

/** Start the new session for a scheduled message: only approved MCP servers, a mode never set to Bypass by itself. */
async function startFresh(ns: NewSession, prompt: string): Promise<string> {
  // Codex reads MCP servers from its own user file only, so there's nothing of a folder's to hold back.
  const guard = ns.agent === 'claude' ? await approvedMcp(ns.folder) : null
  const id = await ops!.start({
    agent: ns.agent,
    folder: ns.folder,
    // Null is the agent's own default as New session offers it, which is never Bypass (start-modes.ts).
    permissionMode: ns.permissionMode ?? startMode(ns.agent),
    prompt,
    title: ns.title,
    ...(guard ? { mcpArgs: approvedMcpArgs(guard) } : {}),
  })
  if (guard) sayHeld(id, ns.folder, guard)
  return id
}

async function deliver(item: { id: string; sessionId: string | null; newSession: NewSession | null; text: string }): Promise<DeliverResult> {
  // Never on the store's own stack: sending changes the session, and that comes back to it.
  await Promise.resolve()
  if (!ops) return { ok: false, code: 'error', message: 'Not ready yet.' }
  const { text, files } = splitAttachments(item.text)
  const gone = files.find((f) => !attachmentFile(f.path))
  if (gone) return { ok: false, code: 'refused', message: `${gone.name} is no longer on this server.` }
  try {
    // Built again rather than sent as stored: the store trims, and a prompt of files alone must end in its space.
    const prompt = withAttachments(text, files.map((f) => f.path))
    if (item.newSession) {
      if (item.newSession.agent === 'codex' && codexState()?.usage?.limited) return { ok: false, code: 'limited', message: 'Codex is at its limit.' }
      return { ok: true, sessionId: await startFresh(item.newSession, prompt) }
    }
    await ops.send(item.sessionId!, prompt)
    return { ok: true }
  } catch (e) {
    const code = (e as { code?: unknown }).code
    const message = (e as Error).message
    if (typeof code === 'string' && NEEDS_PERSON.has(code)) return { ok: false, code: 'needs_person', message }
    if (typeof code === 'string' && BUSY.has(code)) return { ok: false, code: 'busy', message }
    if (typeof code === 'string' && GONE.has(code)) return { ok: false, code: 'gone', message }
    if (typeof code === 'string' && REFUSED.has(code)) return { ok: false, code: 'refused', message }
    return { ok: false, code: 'error', message }
  }
}

/** A notification through the same message automations' notes use, with none of the message's words. */
function notifyHeld(item: Deferred): void {
  const fresh = item.newSession != null
  const text = item.status === 'failed'
    ? (fresh ? 'A scheduled session couldn’t start. Open Scheduled to see why.' : 'A waiting message couldn’t be sent. Open it to see why.')
    : (fresh ? 'A scheduled session needs you before it can start.' : 'A waiting message needs you before it can go.')
  broadcast({ t: 'note', note: { id: `no_${randomUUID()}`, automationId: null, runId: null, name: fresh ? 'Scheduled session' : 'Waiting message', text, to: 'phone', at: Date.now(), ask: null } })
}

let store: DeferredStore | null = null

/** The daemon's one store, opened on first use (the routes may come before [startDeferred]). */
export function deferred(): DeferredStore {
  store ??= openDeferred({
    storeFile: join(SUPPORT, 'deferred.json'),
    deliver,
    session: sessionView,
    nextLimitReset,
    accountLimitedUntil,
    onChange: (items) => broadcast({ t: 'deferred', items: items.map(deferredView) }),
    onHeld: notifyHeld,
    warn: (m) => log('deferred:', m),
  })
  return store
}

/** "Send now": one-time items go as soon as the session can take them; a repeating one gets a one-time copy, so its schedule stays. */
export function sendNow(id: string): Deferred {
  const s = deferred()
  const item = s.list().find((i) => i.id === id)
  if (!item) throw new DeferredError('not_found', 'no such item')
  if (item.when.kind === 'repeat') {
    const target = item.newSession ? { newSession: item.newSession } : { sessionId: item.sessionId! }
    return s.add({ ...target, text: item.text, when: { kind: 'at', at: Date.now() } })
  }
  if (item.status === 'held' || item.status === 'failed') return s.retry(id)
  if (item.status === 'ready') return item
  return s.edit(id, { when: { kind: 'at', at: Date.now() } })
}

const seen = new Map<string, string>()
const keyOf = (s: Session) => JSON.stringify([s.state, s.pendingApprovalIds.length, !!s.menu, s.blocked?.kind ?? null, s.blocked?.resetsAt ?? null])
const inTurn = (state: string) => state === 'working' || state === 'starting' || state === 'needs_you'

/** What's waiting for session [id], by the id each item names (a rewind or /clear can have moved it on). */
const waitingOn = (id: string) => [...new Set(deferred().list().filter((i) => i.status !== 'sent' && i.sessionId != null && current(i.sessionId) === id).map((i) => i.sessionId!))]

function sessionSeen(s: Session): void {
  const key = keyOf(s)
  const before = seen.get(s.id)
  if (key === before) return
  seen.set(s.id, key)
  // First sight isn't a change: a session the daemon has only just met didn't finish anything.
  const finished = before !== undefined && inTurn((JSON.parse(before) as string[])[0]!) && (s.state === 'idle' || s.state === 'error')
  for (const sid of waitingOn(s.id)) {
    if (finished) deferred().sessionWentIdle(sid)
    else deferred().sessionChanged(sid)
  }
}

const stopped = (state: string) => state === 'limited' || state === 'no_credit'

/** Starts the store and its taps: after the sessions are known, or items would look at sessions not read yet. */
export function startDeferred(): void {
  const s = deferred()
  for (const v of listSessions()) seen.set(v.id, keyOf(v))
  let accountLimited = stopped(getAccount().state)
  let codexLimited = codexState()?.usage?.limited === true
  tapBroadcast((m: any) => {
    if (m.t === 'session') sessionSeen(m.session)
    else if (m.t === 'session.removed') {
      seen.delete(m.id)
      for (const sid of waitingOn(m.id)) s.sessionChanged(sid)
    } else if (m.t === 'account') {
      if (accountLimited && m.account.state === 'ok') s.limitReset()
      accountLimited = stopped(m.account.state)
    } else if (m.t === 'codex') {
      const now = m.codex?.usage?.limited === true
      if (codexLimited && !now) s.limitReset()
      codexLimited = now
    }
  })
  s.start()
}
