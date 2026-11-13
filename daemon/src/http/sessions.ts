// One session's routes that aren't about sending it a message. openSessionRoutes(host) returns one Route:
// it answers what it matches and resolves false for anything else. Refusals are thrown as kit Refusals;
// the host's own refusals pass through as they are.
import { isAbsolute, resolve } from 'node:path'
import { answer, type Call, type Route } from './kit.ts'
import { deferredRoute } from './sessions-deferred.ts'
import { respawnAll, sessionMenu, termAction, TERM_ACTIONS, type MenuVerb, type TermAction } from './sessions-term.ts'
import { asText, noSession, noTerminal, obj, refuse, terminalBusy, unique, unsupported, W } from './sessions-words.ts'

export type SessionRec = {
  id: string; state: string; cwd: string; transcriptPath: string
  model?: string | null; providerId?: string | null; permissionMode?: string | null
  pid?: number | null; monitorsRunning?: number; bypassAvailable?: boolean
  agentOutdated?: boolean
  menu?: { id: string; shownAt?: unknown } | null
  [k: string]: unknown
}
export type Ev = { id: string; kind: string; name?: string; input?: unknown; output?: string; [k: string]: unknown }
export type Typed = { ok: boolean; reason?: string; mode?: string | null }
export type Deferred = { id: string; [k: string]: unknown }

export type SessionsHost = {
  machine: string
  claudeAgentsOn(): boolean
  log(...parts: unknown[]): void
  broadcast(msg: object): void
  // Sessions
  getSession(id: string): SessionRec | undefined
  listSessions(): SessionRec[]
  sessionView(id: string): unknown
  upsertSession(id: string, patch: Record<string, unknown>): void
  events(rec: SessionRec): Ev[]
  tail(text: string, max: number): string
  pendingApproval(id: string): boolean
  isLiveTerminal(id: string): boolean
  isSdk(id: string): boolean
  isCodex(id: string): boolean
  isCodexMode(mode: unknown): boolean
  getManagedModel(id: string): string | null
  removeFromHome(id: string, pid: number | null, leaveOpen?: boolean): void
  backgroundRunning(id: string): boolean
  // Terminals and jobs
  termOf(id: string): string | null
  attachDrifted(term: string, id: string): boolean
  agentJobOf(id: string): string | null
  attachAgentsTerm(id: string, cwd: string, job: string): Promise<string | null>
  endTermAndWait(term: string): Promise<boolean>
  agentJobCommand(verb: 'stop' | 'rm' | 'respawn', job: string): Promise<{ ok: boolean; said: string }>
  pressKeys(term: string, keys: string): void
  answerMenu(term: string, menuId: string, pick: { choice?: number; alt: boolean; cancel: boolean; move?: -1 | 1; step?: number }): Promise<Typed>
  switchTermMode(term: string, mode: string): Promise<Typed>
  terminalTicket(term: string, deviceId: string | null): string
  openOnComputer(term: string): Promise<unknown>
  // The server's own runs
  interruptRun(id: string): Promise<void>
  setRunMode(id: string, mode: string): Promise<'now' | 'next_turn'>
  // Codex
  ensureCodexHistory(id: string): Promise<void>
  renameCodex(id: string, name: string): Promise<unknown>
  interruptCodex(id: string): Promise<void>
  removeCodex(id: string): Promise<void>
  openCodexTerminal(id: string): Promise<string>
  setCodexMode(id: string, mode: string): 'now' | 'next_turn'
  codexSessionUsage(rec: SessionRec): unknown
  // From the sending piece
  promptSession(id: string, text: string, o?: { noFork?: boolean }): Promise<{ id: string; queued: boolean; forked?: boolean }>
  restartShared(id: string): Promise<void>
  checkScheduledStart(ns: any, confirmed: boolean): any
  attachedFiles(body: any, known?: readonly string[]): string[]
  continuesIn(id: string): string
  tooLate(id: string): void
  sharedTerminals(): Promise<boolean>
  // What other parts of the server answer
  sessionMcp(cwd: string): Promise<unknown>
  sessionMcpLive(id: string, o: { fresh: boolean }): Promise<unknown>
  sessionMcpTools(id: string, name: string): Promise<unknown>
  sessionMcpAct(id: string, action: unknown, name: unknown): Promise<{ reply: { agent: string }; [k: string]: unknown }>
  listAgents(id: string): unknown
  validAgentId(id: string): boolean
  agentEvents(id: string, agentId: string, limit: number, after: string | null): unknown | null
  sessionUsage(rec: SessionRec & { model: string | null | undefined }): unknown
  todosOf(events: Ev[]): unknown | null
  rewindTo(rec: SessionRec, eventId: string, shared: boolean): Promise<unknown>
  changesOf(cwd: string, wrote: string[], all: boolean): Promise<unknown>
  diffOf(cwd: string, path: string): Promise<unknown>
  toolPath(name: string | undefined, input: unknown): string | null
  previewSwitch(id: string, to: 'claude' | 'codex', context: string): Promise<unknown>
  commitSwitch(id: string, body: any): Promise<unknown>
  setAutoContinue(id: string, on: boolean): Promise<void>
  blockedList(id: string): unknown
  retryBlocked(id: string, blockedId: string, send: (sessionId: string, text: string) => Promise<{ id: string; queued: boolean }>): Promise<{ id: string; queued: boolean }>
  dismissBlocked(id: string, blockedId: string): boolean
  asideOf(id: string): unknown
  askAside(id: string, question: string): Promise<unknown>
  sessionRules(id: string): string[]
  rulesInEffect(cwd: string, session: { allow: string[] }): { sources: { allow: string[]; ask: string[]; deny: string[]; [k: string]: unknown }[]; [k: string]: unknown }
  maskRule(rule: string): string
  allowSeveral(id: string, askIds: string[], by: 'phone' | 'mac'): { allowed: string[]; gone: string[] } | null
  /** Throws an error with code 'bad_scope' or 'bad_rule' and a message (and no status) when an Always choice is malformed. */
  readAlwaysChoice(body: any): unknown
  answerApproval(id: string, answer: { decision: 'allow' | 'deny' | 'always' | 'session'; message: unknown; answers: unknown; always?: unknown }, by: 'phone' | 'mac'): boolean
  noteDecision(call: { deviceId: string | null; admin: boolean }): void
  // Held and queued messages
  holdsIt(id: string, heldId: string): boolean
  editHeld(id: string, heldId: string, text: string): 'ok' | 'gone' | 'sending'
  setHeldEditing(id: string, heldId: string, on: boolean): 'ok' | 'gone' | 'sending'
  removeHeld(id: string, heldId: string): 'ok' | 'gone' | 'sending'
  takeFromQueue(id: string, queueId: string, mode: 'remove' | 'edit'): Promise<{ ok: true; heldId?: string; text?: string } | { ok: false; code: string; pending?: string }>
  // Scheduled messages
  deferred(): {
    list(sessionId?: string): Deferred[]
    paused(): boolean
    pauseAll(on: boolean): void
    add(o: { sessionId?: unknown; newSession?: unknown; text: unknown; when: unknown }): Deferred
    edit(id: string, o: { text?: unknown; when?: unknown; newSession?: unknown }): Deferred
    cancel(id: string): boolean
    retry(id: string): Deferred
  }
  deferredView(item: Deferred): { files: { path: string }[]; [k: string]: unknown }
  editedText(item: Deferred, text: unknown, files?: string[]): unknown
  sendNow(id: string): Deferred
  withAttachments(text: string, files: string[]): string
  /** The scheduled-message store's refusal (code and message), or null for any other error. */
  deferredRefusal(e: unknown): { code: string; message: string } | null
}

const SESSION = /^\/v1\/sessions\/([A-Za-z0-9_-]+)(\/.*)?$/
const APPROVAL = /^\/v1\/approvals\/([A-Za-z0-9_-]+)$/
const AGENT_EVENTS = /^\/agents\/([^/]+)\/events$/
const BLOCKED = /^\/blocked\/([A-Za-z0-9_-]+)$/
const BLOCKED_RETRY = /^\/blocked\/([A-Za-z0-9_-]+)\/retry$/
const HELD = /^\/held\/([A-Za-z0-9_-]+)$/
const QUEUE = /^\/queue\/([A-Za-z0-9_:%-]+)$/
const QUEUE_EDIT = /^\/queue\/([A-Za-z0-9_:%-]+)\/edit$/
const ASK_ID = /^[A-Za-z0-9_-]{1,64}$/
const MENU_VERBS: ReadonlySet<string> = new Set(['rename', 'stop', 'respawn', 'restart'])

/** The host's fields are read on each call, never here (the server's modules load in a circle). */
export function openSessionRoutes(host: SessionsHost): Route {
  return async (call: Call): Promise<boolean> => {
    const path = call.path
    if (path === '/v2/deferred' || path.startsWith('/v2/deferred/')) {
      await deferredRoute(host, call)
      return true
    }
    if (path === '/v1/jobs/respawn') {
      if (call.method !== 'POST') return false
      await respawnAll(host, call)
      return true
    }
    const a = APPROVAL.exec(path)
    if (a) {
      if (call.method !== 'POST') return false
      await approve(host, call, a[1]!)
      return true
    }
    const s = SESSION.exec(path)
    if (!s) return false
    return sessionRoute(host, call, s[1]!, s[2] ?? '')
  }
}

function need(host: SessionsHost, id: string) {
  const rec = host.getSession(id)
  if (!rec) throw noSession()
  return rec
}

function pairedOnly(call: Call): void {
  // Only a paired device: the admin token alone doesn't name one.
  if (!call.deviceId) throw refuse(401, 'unauthorized', W.unauthorized)
}

async function sessionRoute(host: SessionsHost, call: Call, id: string, rest: string): Promise<boolean> {
  const { method } = call
  const q = call.url.searchParams
  const send = (body: unknown) => answer(call.res, 200, body)

  // The session menu.
  if (rest === '') {
    if (method !== 'DELETE') return false
    await sessionMenu(host, call, id, 'delete')
    return true
  }
  const verb = rest.slice(1)
  if (MENU_VERBS.has(verb)) {
    if (method !== 'POST') return false
    await sessionMenu(host, call, id, verb as MenuVerb)
    return true
  }
  if (TERM_ACTIONS.has(verb)) {
    await termAction(host, call, id, verb as TermAction)
    return true
  }

  switch (rest) {
    case '/mcp': {
      if (method !== 'GET') return false
      pairedOnly(call)
      const rec = need(host, id)
      if (host.isCodex(id)) throw refuse(409, 'not_claude', W.notClaude)
      send(await host.sessionMcp(rec.cwd))
      return true
    }
    case '/mcp/live':
    case '/mcp/live/tools': {
      pairedOnly(call)
      const tools = rest === '/mcp/live/tools'
      if (method === 'GET') {
        send(tools ? await host.sessionMcpTools(id, q.get('name') ?? '') : await host.sessionMcpLive(id, { fresh: q.get('fresh') === '1' }))
        return true
      }
      if (method === 'POST' && !tools) {
        const body = obj(await call.body())
        const r = await host.sessionMcpAct(id, body.action, body.name)
        host.broadcast({ t: 'agent_settings', agent: r.reply.agent })
        send(r)
        return true
      }
      return false
    }
    case '/agents':
      if (method !== 'GET') return false
      need(host, id)
      send(host.listAgents(id))
      return true
    case '/usage':
    case '/todos':
    case '/rewind':
      await usageTodosRewind(host, call, id, rest)
      return true
    case '/changes': {
      if (method !== 'GET') return false
      const rec = need(host, id)
      send({ changes: await host.changesOf(rec.cwd, wrote(host, rec), q.get('all') === '1') })
      return true
    }
    case '/changes/diff': {
      if (method !== 'GET') return false
      const rec = need(host, id)
      send(await host.diffOf(rec.cwd, q.get('path') ?? ''))
      return true
    }
    case '/permissions':
      if (method !== 'GET') return false
      await permissions(host, call, id)
      return true
    case '/btw': {
      if (method !== 'GET' && method !== 'POST') return false
      need(host, id)
      if (method === 'GET') send({ aside: host.asideOf(id) })
      else send({ aside: await host.askAside(id, asText(obj(await call.body()).question)) })
      return true
    }
    case '/switch/preview': {
      if (method !== 'POST') return false
      const body = obj(await call.body())
      const to = body.to
      if (to !== 'claude' && to !== 'codex') throw refuse(400, 'bad_agent', W.badSwitchAgent)
      const context = body.context === undefined ? 'recent' : body.context
      if (context !== 'recent' && context !== 'all' && context !== 'none') throw refuse(400, 'bad_context', W.badContext)
      send(await host.previewSwitch(id, to, context))
      return true
    }
    case '/switch':
      if (method !== 'POST') return false
      send({ session: await host.commitSwitch(id, obj(await call.body())) })
      return true
    case '/auto-continue': {
      if (method !== 'POST') return false
      if (host.isCodex(id)) throw unsupported()
      const body = obj(await call.body())
      if (typeof body.on !== 'boolean') throw refuse(400, 'bad_on', W.badOn)
      await host.setAutoContinue(id, body.on)
      send({ session: host.sessionView(id) })
      return true
    }
    case '/blocked':
      if (method !== 'GET') return false
      need(host, id)
      send({ blocked: host.blockedList(id) })
      return true
    case '/allow':
      if (method !== 'POST') return false
      await allowSeveral(host, call, id)
      return true
  }

  let m = AGENT_EVENTS.exec(rest)
  if (m) {
    if (method !== 'GET') return false
    await agentEvents(host, call, id, m[1]!)
    return true
  }
  m = BLOCKED_RETRY.exec(rest)
  if (m) {
    if (method !== 'POST') return false
    need(host, id)
    // Never a fork: Allow & retry sends to the session as it is.
    const r = await host.retryBlocked(id, m[1]!, (sessionId, text) => host.promptSession(sessionId, text, { noFork: true }))
    send({ session: host.sessionView(r.id), queued: r.queued, blocked: host.blockedList(id) })
    return true
  }
  m = BLOCKED.exec(rest)
  if (m) {
    if (method !== 'DELETE') return false
    need(host, id)
    if (!host.dismissBlocked(id, m[1]!)) throw refuse(404, 'no_blocked', W.noBlocked)
    send({ blocked: host.blockedList(id) })
    return true
  }
  m = HELD.exec(rest)
  if (m) {
    if (method !== 'PUT' && method !== 'DELETE') return false
    await held(host, call, id, m[1]!)
    return true
  }
  m = QUEUE.exec(rest)
  if (m) {
    if (method !== 'DELETE') return false
    await queue(host, call, id, m[1]!, 'remove')
    return true
  }
  m = QUEUE_EDIT.exec(rest)
  if (m) {
    if (method !== 'POST') return false
    await queue(host, call, id, m[1]!, 'edit')
    return true
  }
  return false
}

// ---- Read-only things ----

const ONE_MILLION = /\[1m\]/i

async function usageTodosRewind(host: SessionsHost, call: Call, id: string, rest: string): Promise<void> {
  const rec = need(host, id)
  const { method } = call
  if (rest === '/usage' && method === 'GET') {
    if (host.isCodex(id)) {
      answer(call.res, 200, { usage: host.codexSessionUsage(rec) })
      return
    }
    const saved = host.getManagedModel(id)
    const own = rec.model
    const model = typeof own === 'string' && ONE_MILLION.test(own) ? own : typeof saved === 'string' && ONE_MILLION.test(saved) ? saved : own
    answer(call.res, 200, { usage: host.sessionUsage({ ...rec, model }) })
    return
  }
  if (rest === '/todos' && method === 'GET') {
    answer(call.res, 200, host.todosOf(host.events(rec)) ?? { todos: [], updatedAt: null })
    return
  }
  if (rest === '/rewind' && method === 'POST') {
    if (host.isCodex(id)) throw unsupported()
    const body = obj(await call.body())
    if (typeof body.eventId !== 'string' || body.eventId === '') throw refuse(400, 'no_message', W.noMessage)
    answer(call.res, 200, await host.rewindTo(rec, body.eventId, await host.sharedTerminals()))
    return
  }
  throw refuse(405, 'method', W.method)
}

/** The files this session's own tools wrote, absolute, without repeats. */
function wrote(host: SessionsHost, rec: SessionRec): string[] {
  const out: string[] = []
  for (const e of host.events(rec)) {
    if (e.kind !== 'tool' || e.name === 'Read') continue
    const p = host.toolPath(e.name, e.input)
    if (typeof p !== 'string' || p === '') continue
    out.push(isAbsolute(p) ? p : resolve(rec.cwd, p))
  }
  return unique(out)
}

/** A sub-agent id names a file: it is checked before anything is done with it. */
export function agentIdOk(host: SessionsHost, raw: string): string | null {
  let id: string
  try {
    id = decodeURIComponent(raw)
  } catch {
    return null
  }
  if (id === '' || id.includes('/') || id.includes('\\') || id.includes('..') || id.includes('\0')) return null
  return host.validAgentId(id) ? id : null
}

async function agentEvents(host: SessionsHost, call: Call, id: string, raw: string): Promise<void> {
  need(host, id)
  const agentId = agentIdOk(host, raw)
  if (agentId === null) throw refuse(400, 'bad_agent', W.badAgent)
  const q = call.url.searchParams
  const n = Math.trunc(Number(q.get('limit') ?? ''))
  const limit = Number.isNaN(n) || n === 0 ? 200 : Math.min(1000, Math.max(1, n))
  const r = host.agentEvents(id, agentId, limit, q.get('after'))
  if (r === null || r === undefined) throw refuse(404, 'no_agent', W.noAgent(host.machine))
  answer(call.res, 200, r)
}

async function permissions(host: SessionsHost, call: Call, id: string): Promise<void> {
  const rec = need(host, id)
  if (host.isCodex(id)) throw unsupported()
  const r = host.rulesInEffect(rec.cwd, { allow: unique(host.sessionRules(id)) })
  // A rule can hold a secret: every list of every source leaves masked.
  const mask = (list: unknown): string[] => (Array.isArray(list) ? list.map(x => host.maskRule(String(x))) : [])
  const sources = (Array.isArray(r.sources) ? r.sources : []).map(s => ({ ...s, allow: mask(s.allow), ask: mask(s.ask), deny: mask(s.deny) }))
  answer(call.res, 200, { permissions: { ...r, sources } })
}

// ---- Approvals ----

const DECISIONS: ReadonlySet<string> = new Set(['allow', 'deny', 'always', 'session'])

async function approve(host: SessionsHost, call: Call, id: string): Promise<void> {
  const body = obj(await call.body())
  const decision = body.decision
  if (typeof decision !== 'string' || !DECISIONS.has(decision)) throw refuse(400, 'bad_decision', W.badDecision)
  const a: { decision: 'allow' | 'deny' | 'always' | 'session'; message: unknown; answers: unknown; always?: unknown } = {
    decision: decision as 'allow' | 'deny' | 'always' | 'session',
    message: body.message,
    answers: body.answers,
  }
  if (decision === 'always') {
    // A malformed Always choice answers nothing.
    try {
      a.always = host.readAlwaysChoice(body)
    } catch (e) {
      const code = (e as { code?: unknown } | null)?.code
      if (code === 'bad_scope' || code === 'bad_rule') throw refuse(400, code, asText((e as { message?: unknown }).message))
      throw e
    }
  }
  if (!host.answerApproval(id, a, call.admin ? 'mac' : 'phone')) throw refuse(409, 'resolved', W.resolved)
  host.noteDecision(call)
  answer(call.res, 200, { ok: true })
}

async function allowSeveral(host: SessionsHost, call: Call, id: string): Promise<void> {
  need(host, id)
  const ids = obj(await call.body()).ids
  const ok = Array.isArray(ids) && ids.length >= 1 && ids.length <= 50 && ids.every(x => typeof x === 'string' && ASK_ID.test(x))
  if (!ok) throw refuse(400, 'bad_ids', W.badIds)
  const r = host.allowSeveral(id, ids as string[], call.admin ? 'mac' : 'phone')
  if (r === null) throw refuse(400, 'bad_ids', W.otherSession)
  for (let i = 0; i < r.allowed.length; i++) host.noteDecision(call)
  answer(call.res, 200, r)
}

// ---- Held and queued messages ----

async function held(host: SessionsHost, call: Call, id: string, heldId: string): Promise<void> {
  need(host, id)
  const where = host.holdsIt(id, heldId) ? id : host.continuesIn(id)
  let r: 'ok' | 'gone' | 'sending'
  if (call.method === 'PUT') {
    const body = obj(await call.body())
    if (typeof body.editing === 'boolean' && body.text === undefined) {
      r = host.setHeldEditing(where, heldId, body.editing)
    } else {
      const text = asText(body.text).trim()
      if (text === '') throw refuse(400, 'empty', W.empty)
      r = host.editHeld(where, heldId, text)
    }
  } else {
    r = host.removeHeld(where, heldId)
  }
  if (r === 'gone') {
    host.tooLate(where)
    throw refuse(404, 'no_held', W.noHeld)
  }
  if (r === 'sending') {
    host.tooLate(where)
    throw refuse(409, 'sending', W.sending)
  }
  answer(call.res, 200, { session: host.sessionView(where) })
}

async function queue(host: SessionsHost, call: Call, id: string, raw: string, mode: 'remove' | 'edit'): Promise<void> {
  need(host, id)
  const where = host.continuesIn(id)
  let queueId: string
  try {
    queueId = decodeURIComponent(raw)
  } catch {
    throw refuse(404, 'no_queued', W.noQueued) // not an id any queue could hold
  }
  const r = await host.takeFromQueue(where, queueId, mode)
  if (!r.ok) {
    switch (r.code) {
      case 'gone':
        host.tooLate(where)
        throw refuse(404, 'no_queued', W.noQueued)
      case 'typing':
        throw refuse(409, 'typing', W.typing(host.machine), r.pending !== undefined ? { pending: r.pending } : undefined)
      case 'waiting':
        throw refuse(409, 'waiting', W.waitingQueue)
      case 'unreadable':
        throw refuse(409, 'queue_unreadable', W.queueUnreadable)
      case 'no_terminal':
        throw noTerminal()
      default:
        throw terminalBusy()
    }
  }
  const out: Record<string, unknown> = { session: host.sessionView(where) }
  if (r.heldId !== undefined) {
    out.heldId = r.heldId
    out.text = r.text ?? ''
  }
  answer(call.res, 200, out)
}
