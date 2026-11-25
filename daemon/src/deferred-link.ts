// Deferred messages (deferred/deferred.ts) connected to this daemon: what the store is told about
// sessions and limits, how a message goes, and what clients hear. docs/PROTOCOL.md, "Deferred messages".
import { randomUUID } from 'node:crypto'
import { basename, join } from 'node:path'
import { SUPPORT, log } from './util.ts'
import { broadcast, getSession, listSessions, notice, pendingApprovals, tapBroadcast, type Session } from './hub.ts'
import { getAccount } from './account.ts'
import { codexState } from './codex-link.ts'
import { wentOn } from './rewound.ts'
import { attachmentFile, splitAttachments, withAttachments, type Attachment } from './attachments.ts'
import { approvedMcp, approvedMcpArgs, type ApprovedMcp } from './mcp-view.ts'
import { startMode } from './start-modes.ts'
import { DeferredError, openDeferred, type Deferred, type DeferredStore, type DeliverResult, type NewSession, type SessionView, type When } from './deferred/deferred.ts'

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

/** A usage window as the Codex and account pieces show it on the wire. */
type WireWindow = { percentUsed: number; refillTime: number } | null | undefined
/** What this file reads of Codex's state and the account, under the wire's names (codex-link.ts and account.ts make them). */
type CodexSeen = { allowance?: { capped?: boolean; shortWindow?: WireWindow; weeklyWindow?: WireWindow } | null } | null
type AccountSeen = { condition: string; cap?: { bucket: string; refillTime: number | null; onCredits: boolean } | null }
const codexNow = (): CodexSeen => codexState() as unknown as CodexSeen
const accountNow = (): AccountSeen => getAccount() as unknown as AccountSeen

/** Stopped by a usage limit, with the reset if it's known (Infinity: limited, reset unknown); null: not limited. */
function limitedUntil(r: NonNullable<ReturnType<typeof getSession>>): number | null {
  if (r.engine === 'codex') {
    const u = codexNow()?.allowance
    if (!u?.capped) return null
    return [u.shortWindow, u.weeklyWindow].filter((w) => w && w.percentUsed >= 100).map((w) => w!.refillTime)[0] ?? Infinity
  }
  const b = r.heldUp
  if (b?.cause === 'cap_hit' || (b?.cause === 'llm_capped' && b.refillTime != null)) return b.refillTime ?? Infinity
  return null
}

function sessionView(id: string): SessionView {
  const sid = current(id)
  const r = getSession(sid)
  if (!r) return { exists: false, busy: false, needsPerson: false, limitedUntil: null }
  return {
    exists: true,
    busy: r.condition === 'busy' || r.condition === 'launching',
    needsPerson: r.condition === 'your_turn' || !!r.dialog || pendingApprovals().some((a) => a.chatRef === sid),
    limitedUntil: limitedUntil(r),
  }
}

/** The soonest known reset of a limit the account is under now; a window that's merely open doesn't count. */
function nextLimitReset(): number | null {
  const a = accountNow()
  return a.condition === 'capped' ? (a.cap?.refillTime ?? null) : null
}

/** A limit stopping new work on the account (one model's window, or credits still paying, don't), as the store wants it: the reset, or Infinity if unknown; null: not limited. */
function accountLimitedUntil(): number | null {
  const a = accountNow()
  if ((a.condition === 'capped' || a.condition === 'credit_out') && a.cap && a.cap.bucket !== 'model' && !a.cap.onCredits) return a.cap.refillTime ?? Infinity
  return null
}

// The prompt route's and New session's refusals (http.ts), by their wire codes, as the store's results.
const NEEDS_PERSON = new Set(['permit_open', 'dialog_open'])
const BUSY = new Set(['still_launching', 'unsent_text', 'tty_occupied'])
const GONE = new Set(['chat_missing', 'moved_on', 'folder_gone', 'workspace_missing'])
const REFUSED = new Set(['tty_missing', 'computer_privacy', 'opening_refused', 'workspace_not_given', 'words_missing', 'unknown_engine', 'ask_mode_wrong', 'skip_asking_as_root', 'depth_unknown', 'codex_missing', 'codex_outdated', 'agent_kit_absent', 'backend_missing'])

/**
 * What a client sees of a message, under the wire's names (docs/PROTOCOL.md, "Deferred messages"). The store
 * keeps its own names, because they are what deferred.json holds and an older daemon after a rollback reads it;
 * this is the one place they become the wire's. The store keeps its files as mentions in the text, as the
 * prompt will have them.
 */
export type DeferredView = {
  ref: string
  chatRef: string | null
  startChat: { directory: string; engine: 'claude' | 'codex'; askMode: string | null; heading: string | null } | null
  lastChatRef: string | null
  content: string
  schedule: WireWhen
  progress: string
  because: string | null
  madeTime: number
  revisedTime: number
  dueTime: number | null
  deliveredTime: number | null
  timesSent: number
  failuresInARow: number
  documents: Attachment[]
}
export type WireWhen =
  | { category: 'resting' }
  | { category: 'cap_hit' }
  | { category: 'once'; moment: number }
  | { category: 'weekly'; weekPattern: number[]; clock: string }

/** The store's status words on the wire (the DeferredItem.status rows). */
const STATUS_OUT: Record<string, string> = { waiting: 'queued_up', ready: 'due', held: 'stalled', sent: 'delivered', failed: 'broke' }
/** Why one is held or failed, on the wire (the DeferredItem.why rows); the fork's own words without a row stay. */
const WHY_OUT: Record<string, string> = { limited: 'capped', missed: 'lapsed', session_gone: 'chat_gone' }
/** The schedule's kinds on the wire (the DeferredItem.when.kind rows). */
const WHEN_OUT: Record<string, string> = { idle: 'resting', limit: 'cap_hit' }

function whenOut(w: When): WireWhen {
  switch (w.kind) {
    case 'at': return { category: 'once', moment: w.at }
    case 'repeat': return { category: 'weekly', weekPattern: w.days, clock: w.time }
    default: return { category: (WHEN_OUT[w.kind] ?? w.kind) as 'resting' | 'cap_hit' }
  }
}

export function deferredView(item: Deferred): DeferredView {
  const { text, files } = splitAttachments(item.text)
  const ns = item.newSession
  return {
    ref: item.id,
    chatRef: item.sessionId,
    startChat: ns ? { directory: ns.folder, engine: ns.agent, askMode: ns.permissionMode, heading: ns.title } : null,
    lastChatRef: item.lastSessionId,
    content: text,
    schedule: whenOut(item.when),
    progress: STATUS_OUT[item.status] ?? item.status,
    because: item.why === null ? null : (WHY_OUT[item.why] ?? item.why),
    madeTime: item.createdAt,
    revisedTime: item.updatedAt,
    dueTime: item.nextAt,
    deliveredTime: item.lastSentAt,
    timesSent: item.timesSent,
    failuresInARow: item.failuresInARow,
    documents: files,
  }
}

/**
 * The text to store for an edit, as the prompt route would build it. Left out, [text] keeps the
 * words and [files] the files. What the store can't take (a text that isn't one, nothing at all) it refuses.
 */
export function editedText(item: Deferred, text: unknown, files?: string[]): unknown {
  const was = splitAttachments(item.text)
  const words = text === undefined ? was.text : text
  return typeof words === 'string' ? withAttachments(words.trim(), files ?? was.files.map((f) => f.location)) : words
}

/** The files messages still to go will need: the 30-day cleanup leaves them. A sent or cancelled message's aren't here. */
export function waitingAttachments(): string[] {
  return deferred().list().filter((i) => i.status !== 'sent').flatMap((i) => splitAttachments(i.text).files.map((f) => f.location))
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
  broadcast({ topic: 'notice.raised', notice: { ref: `no_${randomUUID()}`, routineRef: null, executionRef: null, handle: 'Scheduled session', content: `Started in ${basename(folder)}. ${words}`, toward: 'handset', moment: Date.now(), checkFirst: null } })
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
  const gone = files.find((f) => !attachmentFile(f.location))
  if (gone) return { ok: false, code: 'refused', message: `${gone.handle} is no longer on this server.` }
  try {
    // Built again rather than sent as stored: the store trims, and a prompt of files alone must end in its space.
    const prompt = withAttachments(text, files.map((f) => f.location))
    if (item.newSession) {
      if (item.newSession.agent === 'codex' && codexNow()?.allowance?.capped) return { ok: false, code: 'limited', message: 'Codex is at its limit.' }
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
  broadcast({ topic: 'notice.raised', notice: { ref: `no_${randomUUID()}`, routineRef: null, executionRef: null, handle: fresh ? 'Scheduled session' : 'Waiting message', content: text, toward: 'handset', moment: Date.now(), checkFirst: null } })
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
    onChange: (items) => broadcast({ topic: 'later.changed', scheduled: items.map(deferredView) }),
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
const keyOf = (s: Session) => JSON.stringify([s.condition, s.openPermitRefs.length, !!s.dialog, s.heldUp?.cause ?? null, s.heldUp?.refillTime ?? null])
const inTurn = (state: string) => state === 'busy' || state === 'launching' || state === 'your_turn'

/** What's waiting for session [id], by the id each item names (a rewind or /clear can have moved it on). */
const waitingOn = (id: string) => [...new Set(deferred().list().filter((i) => i.status !== 'sent' && i.sessionId != null && current(i.sessionId) === id).map((i) => i.sessionId!))]

function sessionSeen(s: Session): void {
  const key = keyOf(s)
  const before = seen.get(s.ref)
  if (key === before) return
  seen.set(s.ref, key)
  // First sight isn't a change: a session the daemon has only just met didn't finish anything.
  const finished = before !== undefined && inTurn((JSON.parse(before) as string[])[0]!) && (s.condition === 'resting' || s.condition === 'broke')
  for (const sid of waitingOn(s.ref)) {
    if (finished) deferred().sessionWentIdle(sid)
    else deferred().sessionChanged(sid)
  }
}

const stopped = (state: string) => state === 'capped' || state === 'credit_out'

/** Starts the store and its taps: after the sessions are known, or items would look at sessions not read yet. */
export function startDeferred(): void {
  const s = deferred()
  for (const v of listSessions()) seen.set(v.ref, keyOf(v))
  let accountLimited = stopped(accountNow().condition)
  let codexLimited = codexNow()?.allowance?.capped === true
  tapBroadcast((m: any) => {
    if (m.topic === 'chat.changed') sessionSeen(m.chat)
    else if (m.topic === 'chat.gone') {
      seen.delete(m.ref)
      for (const sid of waitingOn(m.ref)) s.sessionChanged(sid)
    } else if (m.topic === 'identity.changed') {
      if (accountLimited && m.identity.condition === 'fine') s.limitReset()
      accountLimited = stopped(m.identity.condition)
    } else if (m.topic === 'codex.changed') {
      const now = m.codex?.allowance?.capped === true
      if (codexLimited && !now) s.limitReset()
      codexLimited = now
    }
  })
  s.start()
}
