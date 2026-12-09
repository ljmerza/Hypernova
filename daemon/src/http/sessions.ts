// One session's routes that aren't about sending it a message. openSessionRoutes(host) returns one Route:
// it answers what it matches and resolves false for anything else. Refusals are thrown as kit Refusals;
// the host's own refusals pass through as they are.
import { isAbsolute, resolve } from 'node:path'
import { answer, type Exchange, type Route } from './kit.ts'
import { deferredRoute, isDeferredPath } from './sessions-deferred.ts'
import { respawnAll, sessionMenu, termAction, type MenuVerb, type TermAction } from './sessions-term.ts'
import { asText, noSession, noTerminal, obj, refuse, terminalBusy, unique, unsupported, W } from './sessions-words.ts'

/** A session as the host gives it, in the wire's names (`Session` rows). */
export type SessionRec = {
  ref: string; condition: string; workFolder: string; transcriptPath: string
  llm?: string | null; backendRef?: string | null; askMode?: string | null
  pid?: number | null; monitorsRunning?: number; canSkipAsking?: boolean
  engineOutdated?: boolean
  dialog?: { ref: string; appearTime?: unknown } | null
  [k: string]: unknown
}
/** An event as the host gives it, in the wire's names (`Event` rows). */
export type Post = { ref: string; category: string; handle?: string; toolArgs?: unknown; printout?: string; [k: string]: unknown }
/** An approval's answer as the approvals piece takes it (`ApprovalAnswer` rows). */
export type ApprovalAnswer = { verdict: 'allow' | 'refuse' | 'remember' | 'chat'; sentence: unknown; responses: unknown; always?: unknown }
export type KeysSent = { ok: boolean; reason?: string; mode?: string | null }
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
  events(rec: SessionRec): Post[]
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
  answerMenu(term: string, menuId: string, pick: { choice?: number; alt: boolean; cancel: boolean; move?: -1 | 1; step?: number }): Promise<KeysSent>
  switchTermMode(term: string, mode: string): Promise<KeysSent>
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
  /** True when a rename must wait now: the prompt isn't free, or something already waits in the held line. */
  renameWaits(id: string): boolean
  /** Keeps the rename waiting; typed later as `/rename <name>`, replacing any rename still waiting. */
  holdRename(id: string, name: string): void
  /** The session was renamed now: its heading becomes the name and any older waiting rename is forgotten. */
  renamed(id: string, name: string): void
  checkScheduledStart(ns: any, confirmed: boolean): any
  attachedFiles(body: any, known?: readonly string[]): string[]
  continuesIn(id: string): string
  tooLate(id: string): void
  sharedTerminals(): Promise<boolean>
  // What other parts of the server answer
  sessionMcp(cwd: string): Promise<unknown>
  sessionMcpLive(id: string, o: { fresh: boolean }): Promise<unknown>
  sessionMcpTools(id: string, name: string): Promise<unknown>
  sessionMcpAct(id: string, action: unknown, name: unknown): Promise<{ response: { engine: string }; [k: string]: unknown }>
  listAgents(id: string): unknown
  validAgentId(id: string): boolean
  agentEvents(id: string, agentId: string, limit: number, after: string | null): unknown | null
  sessionUsage(rec: SessionRec & { llm: string | null | undefined }): unknown
  todosOf(events: Post[]): unknown | null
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
  rulesInEffect(cwd: string, session: { allow: string[] }): { settingFiles: { allow: string[]; ask: string[]; deny: string[]; [k: string]: unknown }[]; [k: string]: unknown }
  maskRule(rule: string): string
  allowSeveral(id: string, askIds: string[], by: 'phone' | 'mac'): { granted: string[]; vanished: string[] } | null
  /** Throws an error with code 'bad_scope' or 'bad_rule' (or its wire name 'rule_unreadable') and a message (and no status) when an Always choice is malformed. */
  readAlwaysChoice(body: any): unknown
  answerApproval(id: string, answer: ApprovalAnswer, by: 'phone' | 'mac'): boolean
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
  /** The item in the wire's shape (`DeferredItem` rows): its files are `documents`, each with its `location`. */
  deferredView(item: Deferred): { documents: { location: string }[]; [k: string]: unknown }
  editedText(item: Deferred, text: unknown, files?: string[]): unknown
  sendNow(id: string): Deferred
  withAttachments(text: string, files: string[]): string
  /** The scheduled-message store's refusal (code and message), or null for any other error. */
  deferredRefusal(e: unknown): { code: string; message: string } | null
}

const SESSION = /^\/api\/chats\/([A-Za-z0-9_-]+)(\/.*)?$/
const APPROVAL = /^\/api\/permits\/([A-Za-z0-9_-]+)$/
const AGENT_EVENTS = /^\/workers\/([^/]+)\/posts$/
const BLOCKED = /^\/stopped-calls\/([A-Za-z0-9_-]+)$/
const BLOCKED_RETRY = /^\/stopped-calls\/([A-Za-z0-9_-]+)\/again$/
const HELD = /^\/parked\/([A-Za-z0-9_-]+)$/
const QUEUE = /^\/upcoming\/([A-Za-z0-9_:%-]+)$/
const QUEUE_EDIT = /^\/upcoming\/([A-Za-z0-9_:%-]+)\/reopen$/
const ASK_ID = /^[A-Za-z0-9_-]{1,64}$/
/** The session menu's path words and what each does. */
const MENU_VERBS: Readonly<Record<string, MenuVerb>> = { retitle: 'rename', end: 'stop', relaunch: 'respawn', reboot: 'restart' }
/** The terminal actions' path words and what each does (any method). */
const TERM_PATHS: Readonly<Record<string, TermAction>> = {
  posts: 'events', halt: 'interrupt', tty: 'terminal', 'show-window': 'open', dialog: 'menu', 'ask-mode': 'mode',
}

/** The host's fields are read on each call, never here (the server's modules load in a circle). */
export function openSessionRoutes(host: SessionsHost): Route {
  return async (call: Exchange): Promise<boolean> => {
    const path = call.path
    if (isDeferredPath(path)) {
      await deferredRoute(host, call)
      return true
    }
    if (path === '/api/background-jobs/relaunch') {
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

function pairedOnly(call: Exchange): void {
  // Only a paired device: the admin token alone doesn't name one.
  if (!call.deviceId) throw refuse(401, 'not_signed', W.unauthorized)
}

async function sessionRoute(host: SessionsHost, call: Exchange, id: string, rest: string): Promise<boolean> {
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
  if (Object.hasOwn(MENU_VERBS, verb)) {
    if (method !== 'POST') return false
    await sessionMenu(host, call, id, MENU_VERBS[verb]!)
    return true
  }
  if (Object.hasOwn(TERM_PATHS, verb)) {
    await termAction(host, call, id, TERM_PATHS[verb]!)
    return true
  }

  switch (rest) {
    case '/tool-servers': {
      if (method !== 'GET') return false
      pairedOnly(call)
      const rec = need(host, id)
      if (host.isCodex(id)) throw refuse(409, 'not_claude', W.notClaude)
      send(await host.sessionMcp(rec.workFolder))
      return true
    }
    case '/tool-servers/connected':
    case '/tool-servers/connected/tool-list': {
      pairedOnly(call)
      const tools = rest === '/tool-servers/connected/tool-list'
      if (method === 'GET') {
        send(tools ? await host.sessionMcpTools(id, q.get('handle') ?? '') : await host.sessionMcpLive(id, { fresh: q.get('recheck') === '1' }))
        return true
      }
      if (method === 'POST' && !tools) {
        const body = obj(await call.body())
        const r = await host.sessionMcpAct(id, body.intent, body.handle)
        host.broadcast({ topic: 'preferences.changed', engine: r.response.engine })
        send(r)
        return true
      }
      return false
    }
    case '/workers':
      if (method !== 'GET') return false
      need(host, id)
      send(host.listAgents(id))
      return true
    case '/spend':
    case '/checklist':
    case '/go-back':
      await usageTodosRewind(host, call, id, rest)
      return true
    case '/git-status': {
      if (method !== 'GET') return false
      const rec = need(host, id)
      send({ gitStatus: await host.changesOf(rec.workFolder, wrote(host, rec), q.get('everything') === '1') })
      return true
    }
    case '/git-status/patch': {
      if (method !== 'GET') return false
      const rec = need(host, id)
      send(await host.diffOf(rec.workFolder, q.get('location') ?? ''))
      return true
    }
    case '/rules-in-force':
      if (method !== 'GET') return false
      await permissions(host, call, id)
      return true
    case '/aside': {
      if (method !== 'GET' && method !== 'POST') return false
      need(host, id)
      if (method === 'GET') send({ aside: host.asideOf(id) })
      else send({ aside: await host.askAside(id, asText(obj(await call.body()).inquiry)) })
      return true
    }
    case '/move-engine/dry-run': {
      if (method !== 'POST') return false
      const body = obj(await call.body())
      const to = body.toward
      if (to !== 'claude' && to !== 'codex') throw refuse(400, 'unknown_engine', W.badSwitchAgent)
      // The wire's `carryOver` words (was `windowTokens`, Change 5); previewSwitch gets the old words, as before.
      const word = body.carryOver === undefined ? 'latest' : body.carryOver
      if (typeof word !== 'string' || !Object.hasOwn(CARRY_OVER, word)) throw refuse(400, 'carry_over_wrong', W.badContext)
      send(await host.previewSwitch(id, to, CARRY_OVER[word]!))
      return true
    }
    case '/move-engine':
      if (method !== 'POST') return false
      send({ chat: await host.commitSwitch(id, obj(await call.body())) })
      return true
    case '/carry-on': {
      if (method !== 'POST') return false
      if (host.isCodex(id)) throw unsupported()
      const body = obj(await call.body())
      if (typeof body.engaged !== 'boolean') throw refuse(400, 'switch_value_wrong', W.badOn)
      await host.setAutoContinue(id, body.engaged)
      send({ chat: host.sessionView(id) })
      return true
    }
    case '/stopped-calls':
      if (method !== 'GET') return false
      need(host, id)
      send({ stoppedCalls: host.blockedList(id) })
      return true
    case '/grant-all':
      if (method !== 'POST') return false
      await allowSeveral(host, call, id)
      return true
  }

  let m = AGENT_EVENTS.exec(rest)
  if (m) {
    if (method !== 'GET') return false
    await workerPosts(host, call, id, m[1]!)
    return true
  }
  m = BLOCKED_RETRY.exec(rest)
  if (m) {
    if (method !== 'POST') return false
    need(host, id)
    // Never a fork: Allow & retry sends to the session as it is.
    const r = await host.retryBlocked(id, m[1]!, (sessionId, text) => host.promptSession(sessionId, text, { noFork: true }))
    send({ chat: host.sessionView(r.id), addedToUpcoming: r.queued, stoppedCalls: host.blockedList(id) })
    return true
  }
  m = BLOCKED.exec(rest)
  if (m) {
    if (method !== 'DELETE') return false
    need(host, id)
    if (!host.dismissBlocked(id, m[1]!)) throw refuse(404, 'no_blocked', W.noBlocked)
    send({ stoppedCalls: host.blockedList(id) })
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

async function usageTodosRewind(host: SessionsHost, call: Exchange, id: string, rest: string): Promise<void> {
  const rec = need(host, id)
  const { method } = call
  if (rest === '/spend' && method === 'GET') {
    if (host.isCodex(id)) {
      answer(call.res, 200, { spend: host.codexSessionUsage(rec) })
      return
    }
    const saved = host.getManagedModel(id)
    const own = rec.llm
    const llm = typeof own === 'string' && ONE_MILLION.test(own) ? own : typeof saved === 'string' && ONE_MILLION.test(saved) ? saved : own
    answer(call.res, 200, { spend: host.sessionUsage({ ...rec, llm }) })
    return
  }
  if (rest === '/checklist' && method === 'GET') {
    answer(call.res, 200, host.todosOf(host.events(rec)) ?? { checklist: [], revisedTime: null })
    return
  }
  if (rest === '/go-back' && method === 'POST') {
    if (host.isCodex(id)) throw unsupported()
    const body = obj(await call.body())
    if (typeof body.postRef !== 'string' || body.postRef === '') throw refuse(400, 'sentence_missing', W.noMessage)
    answer(call.res, 200, await host.rewindTo(rec, body.postRef, await host.sharedTerminals()))
    return
  }
  throw refuse(405, 'wrong_verb', W.method)
}

/** The files this session's own tools wrote, absolute, without repeats. */
function wrote(host: SessionsHost, rec: SessionRec): string[] {
  const out: string[] = []
  for (const e of host.events(rec)) {
    if (e.category !== 'call' || e.handle === 'Read') continue
    const p = host.toolPath(e.handle, e.toolArgs)
    if (typeof p !== 'string' || p === '') continue
    out.push(isAbsolute(p) ? p : resolve(rec.workFolder, p))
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

async function workerPosts(host: SessionsHost, call: Exchange, id: string, raw: string): Promise<void> {
  need(host, id)
  const agentId = agentIdOk(host, raw)
  if (agentId === null) throw refuse(400, 'unknown_engine', W.badAgent)
  const q = call.url.searchParams
  const n = Math.trunc(Number(q.get('most') ?? ''))
  const limit = Number.isNaN(n) || n === 0 ? 200 : Math.min(1000, Math.max(1, n))
  const r = host.agentEvents(id, agentId, limit, q.get('fromMark'))
  if (r === null || r === undefined) throw refuse(404, 'engine_missing', W.noAgent(host.machine))
  answer(call.res, 200, r)
}

async function permissions(host: SessionsHost, call: Exchange, id: string): Promise<void> {
  const rec = need(host, id)
  if (host.isCodex(id)) throw unsupported()
  const r = host.rulesInEffect(rec.workFolder, { allow: unique(host.sessionRules(id)) })
  // A rule can hold a secret: every list of every source leaves masked.
  const mask = (list: unknown): string[] => (Array.isArray(list) ? list.map(x => host.maskRule(String(x))) : [])
  const settingFiles = (Array.isArray(r.settingFiles) ? r.settingFiles : []).map(s => ({ ...s, allow: mask(s.allow), ask: mask(s.ask), deny: mask(s.deny) }))
  answer(call.res, 200, { rulesInForce: { ...r, settingFiles } })
}

/** The carry-over preview's `carryOver` words (the `switch/preview body.context` value rows) → previewSwitch's words. */
const CARRY_OVER: Readonly<Record<string, string>> = { latest: 'recent', whole: 'all', nothing: 'none' }

// ---- Approvals ----

/**
 * The verdicts in the wire's words (`ApprovalAnswer.decision` rows: allow → grant, deny → refuse, always → remember,
 * session → chat), and the word the host gets for each: `grant` reaches it as `allow` (Change 5).
 */
const VERDICTS: Readonly<Record<string, ApprovalAnswer['verdict']>> = { grant: 'allow', refuse: 'refuse', remember: 'remember', chat: 'chat' }
/** A malformed Always choice's codes (the approvals piece's), and the wire's code for each. */
const CHOICE_CODES: Readonly<Record<string, string>> = { bad_scope: 'bad_scope', bad_rule: 'rule_unreadable', rule_unreadable: 'rule_unreadable' }

async function approve(host: SessionsHost, call: Exchange, id: string): Promise<void> {
  const body = obj(await call.body())
  const verdict = body.verdict
  if (typeof verdict !== 'string' || !Object.hasOwn(VERDICTS, verdict)) throw refuse(400, 'verdict_wrong', W.badDecision)
  const a: ApprovalAnswer = {
    verdict: VERDICTS[verdict]!,
    sentence: body.sentence,
    responses: body.responses,
  }
  if (verdict === 'remember') {
    // A malformed Always choice answers nothing.
    try {
      a.always = host.readAlwaysChoice(body)
    } catch (e) {
      const code = (e as { code?: unknown } | null)?.code
      if (typeof code === 'string' && Object.hasOwn(CHOICE_CODES, code)) {
        throw refuse(400, CHOICE_CODES[code]!, asText((e as { message?: unknown }).message))
      }
      throw e
    }
  }
  if (!host.answerApproval(id, a, call.admin ? 'mac' : 'phone')) throw refuse(409, 'settled_already', W.resolved)
  host.noteDecision(call)
  answer(call.res, 200, { success: true })
}

async function allowSeveral(host: SessionsHost, call: Exchange, id: string): Promise<void> {
  need(host, id)
  const ids = obj(await call.body()).refs
  const ok = Array.isArray(ids) && ids.length >= 1 && ids.length <= 50 && ids.every(x => typeof x === 'string' && ASK_ID.test(x))
  if (!ok) throw refuse(400, 'ref_list_wrong', W.badIds)
  const r = host.allowSeveral(id, ids as string[], call.admin ? 'mac' : 'phone')
  if (r === null) throw refuse(400, 'ref_list_wrong', W.otherSession)
  for (let i = 0; i < r.granted.length; i++) host.noteDecision(call)
  answer(call.res, 200, r)
}

// ---- Held and queued messages ----

async function held(host: SessionsHost, call: Exchange, id: string, heldId: string): Promise<void> {
  need(host, id)
  const where = host.holdsIt(id, heldId) ? id : host.continuesIn(id)
  let r: 'ok' | 'gone' | 'sending'
  if (call.method === 'PUT') {
    const body = obj(await call.body())
    if (typeof body.openForChange === 'boolean' && body.content === undefined) {
      r = host.setHeldEditing(where, heldId, body.openForChange)
    } else {
      const text = asText(body.content).trim()
      if (text === '') throw refuse(400, 'nothing_given', W.empty)
      r = host.editHeld(where, heldId, text)
    }
  } else {
    r = host.removeHeld(where, heldId)
  }
  if (r === 'gone') {
    host.tooLate(where)
    throw refuse(404, 'parked_missing', W.noHeld)
  }
  if (r === 'sending') {
    host.tooLate(where)
    throw refuse(409, 'sending', W.sending)
  }
  answer(call.res, 200, { chat: host.sessionView(where) })
}

async function queue(host: SessionsHost, call: Exchange, id: string, raw: string, mode: 'remove' | 'edit'): Promise<void> {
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
        // The host's `pending` is answered as `unsentText` (the `Error` row, Change 3).
        throw refuse(409, 'unsent_text', W.typing(host.machine), r.pending !== undefined ? { unsentText: r.pending } : undefined)
      case 'waiting':
        throw refuse(409, 'dialog_open', W.waitingQueue)
      case 'unreadable':
        throw refuse(409, 'upcoming_unreadable', W.queueUnreadable)
      case 'no_terminal':
        throw noTerminal()
      default:
        throw terminalBusy()
    }
  }
  const out: Record<string, unknown> = { chat: host.sessionView(where) }
  if (r.heldId !== undefined) {
    out.parkedRef = r.heldId
    out.content = r.text ?? ''
  }
  answer(call.res, 200, out)
}
