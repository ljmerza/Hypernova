// The session records and the approvals speak the wire's names (hub/records, hub/approvals). The pieces written
// before the rename that read and change them through their hosts (the hooks, the SDK runner, Codex, the agents
// board, carrying on after a limit, the account) keep the server's own names, as their files on disk do. This file
// turns one into the other at those hosts, field by field, from the wire plan's Session, Session.blocked,
// Session.term, Approval and ApprovalAnswer rows. A field with no row keeps its name.

type Obj = Record<string, unknown>
const isObj = (v: unknown): v is Obj => typeof v === 'object' && v !== null && !Array.isArray(v)
const flip = (m: Record<string, string>): Record<string, string> => Object.fromEntries(Object.entries(m).map(([k, v]) => [v, k]))
const word = (m: Record<string, string>, v: unknown): unknown => (typeof v === 'string' && Object.hasOwn(m, v) ? m[v] : v)

/** A session's state: the server's own word and the record's (Session.state rows). */
export type OwnState = 'starting' | 'working' | 'needs_you' | 'idle' | 'error' | 'ended'
export type Condition = 'launching' | 'busy' | 'your_turn' | 'resting' | 'broke' | 'over'
const STATE: Record<OwnState, Condition> = { starting: 'launching', working: 'busy', needs_you: 'your_turn', idle: 'resting', error: 'broke', ended: 'over' }
const STATE_BACK = flip(STATE) as Record<Condition, OwnState>
export const conditionOf = (state: OwnState): Condition => STATE[state] ?? (state as unknown as Condition)
export const ownState = (condition: string | null | undefined): OwnState | null =>
  condition == null ? null : (STATE_BACK[condition as Condition] ?? (condition as OwnState))

/** Session keys (the Session rows): the server's own name → the record's. */
const KEYS: Record<string, string> = {
  activity: 'busyWith', agent: 'engine', agentJob: 'runsAsJob', agentOutdated: 'engineOutdated', agentRunning: 'engineBusy',
  agentsRunning: 'busyWorkerCount', blocked: 'heldUp', browsable: 'canOpenFolder', bypassAvailable: 'canSkipAsking',
  contextPct: 'contextUsedPercent', costUsd: 'dollars', createdAt: 'madeTime', cwd: 'workFolder', effort: 'depth',
  endedBy: 'closedBy', held: 'parked', id: 'ref', lastActivityAt: 'recentTime', lastText: 'latestWords', menu: 'dialog',
  model: 'llm', origin: 'startedIn', outsideProjects: 'beyondWorkspaces', pendingApprovalIds: 'openPermitRefs',
  permissionMode: 'askMode', projectName: 'workspaceName', providerId: 'backendRef', question: 'inquiry',
  questionText: 'inquiryWords', queue: 'upcoming', queued: 'waitingCount', queueEdit: 'upcomingEdit', state: 'condition',
  stoppedForAway: 'pausedAway', switchedFrom: 'movedFrom', switchedTo: 'movedTo', term: 'tty', title: 'heading',
  turn: 'round', turnStartedAt: 'roundLaunchTime',
}
const KEYS_BACK = flip(KEYS)
const WHO_STARTED: Record<string, string> = { hypernova: 'this_app', terminal: 'tty' }
const ENDED_BY: Record<string, string> = { mac_restart: 'computer_restart' }
const TERM_KEYS: Record<string, string> = { id: 'ref', mac: 'computerCols', phone: 'handsetCols' }
const QUEUE_KEYS: Record<string, string> = { id: 'ref', text: 'content', files: 'documents', at: 'moment', clientId: 'sendRef' }
/** An attached file (the Attachment rows). */
const FILE_KEYS: Record<string, string> = { path: 'location', name: 'handle', mime: 'mediaType', size: 'byteCount' }

const rekey = (o: Obj, keys: Record<string, string>): Obj => Object.fromEntries(Object.entries(o).map(([k, v]) => [keys[k] ?? k, v]))
const rekeyEach = (v: unknown, keys: Record<string, string>): unknown => (Array.isArray(v) ? v.map((x) => (isObj(x) ? rekey(x, keys) : x)) : v)

/** An attached file in the transcript reader's names (path, name, mime, size) as the wire has it; one already so is unchanged. */
export function fileOut(f: unknown): unknown {
  return isObj(f) ? rekey(f, FILE_KEYS) : f
}
/** A file the attachments piece made (the wire's names) in the transcript reader's names. */
export function fileIn(f: unknown): unknown {
  return isObj(f) ? rekey(f, flip(FILE_KEYS)) : f
}
/** A queued prompt in the transcript reader's names (id, text, files, at, clientId) as a session's `upcoming` holds it. */
export function queuedOut(q: unknown): unknown {
  if (!isObj(q)) return q
  const out = rekey(q, QUEUE_KEYS)
  if (Array.isArray(out.documents)) out.documents = out.documents.map(fileOut)
  return out
}

// ── What stops Claude: the server's own block and a session's heldUp ─────────────────────────────

/** The block as the server's pieces keep it (blockers/types.ts StopFacts, resume/contract.ts Block). */
export type OwnBlock = { kind: string; text: string; resetsAt: number | null; autoResumeAt: number | null; resume?: unknown }
/** A session's heldUp, as the records keep and send it (Session.blocked rows). */
export type HeldUp = { cause: string; content: string; refillTime: number | null; wakeTime: number | null; pickUp?: unknown }
const CAUSE: Record<string, string> = { limit: 'cap_hit', model: 'llm_capped', logged_out: 'signed_out', provider: 'backend', no_credit: 'credit_out', no_subscription: 'plan_absent', on_hold: 'paused_now' }
const PICKUP_KEYS: Record<string, string> = { state: 'condition', at: 'moment', by: 'actor', canCancel: 'canAbort', canArm: 'canSchedule', why: 'because' }
const PICKUP_STATE: Record<string, string> = { armed: 'scheduled', off: 'inactive', ready: 'due' }
const PICKUP_BY: Record<string, string> = { hypernova: 'this_app' }
const PICKUP_WHY: Record<string, string> = {
  back: 'returned_here', cancelled: 'called_off', dropped: 'discarded', exited: 'quit', far: 'way_off', no_reset: 'no_refill',
  repeated: 'again_said', setting: 'preference', slept: 'suspended',
}

function pickUpOut(r: unknown): unknown {
  if (!isObj(r)) return r
  const o = rekey(r, PICKUP_KEYS)
  return { ...o, condition: word(PICKUP_STATE, o.condition), actor: word(PICKUP_BY, o.actor), because: word(PICKUP_WHY, o.because) }
}
function pickUpIn(p: unknown): unknown {
  if (!isObj(p)) return p
  const o = rekey(p, flip(PICKUP_KEYS))
  return { ...o, state: word(flip(PICKUP_STATE), o.state), by: word(flip(PICKUP_BY), o.by), why: word(flip(PICKUP_WHY), o.why) }
}

/** The server's block as a session's heldUp; null stays null, and one already in the record's names is unchanged. */
export function heldUpOf(b: OwnBlock | HeldUp | null | undefined): HeldUp | null {
  if (!b) return null
  if ('cause' in b) return b
  const h: HeldUp = { cause: word(CAUSE, b.kind) as string, content: b.text, refillTime: b.resetsAt, wakeTime: b.autoResumeAt }
  if (b.resume !== undefined) h.pickUp = pickUpOut(b.resume)
  return h
}
/** A session's heldUp as the server's pieces keep a block. */
export function blockOf(h: HeldUp | OwnBlock | null | undefined): OwnBlock | null {
  if (!h) return null
  if ('kind' in h) return h
  const b: OwnBlock = { kind: word(flip(CAUSE), h.cause) as string, text: h.content, resetsAt: h.refillTime, autoResumeAt: h.wakeTime }
  if (h.pickUp !== undefined) b.resume = pickUpIn(h.pickUp)
  return b
}

// ── Session records ─────────────────────────────────────────────────────────────────────────────

/** One field in the server's own names, as the record holds it. */
function valueIn(key: string, v: unknown): unknown {
  switch (key) {
    case 'state': return typeof v === 'string' ? conditionOf(v as OwnState) : v
    case 'origin': return word(WHO_STARTED, v)
    case 'endedBy': return word(ENDED_BY, v)
    case 'term': return isObj(v) ? rekey(v, TERM_KEYS) : v
    case 'blocked': return heldUpOf(v as OwnBlock | null)
    case 'queue': return Array.isArray(v) ? v.map(queuedOut) : v
    default: return v
  }
}
/** One field of the record, in the server's own names. */
function valueOut(key: string, v: unknown): unknown {
  switch (key) {
    case 'state': return typeof v === 'string' ? ownState(v) : v
    case 'origin': return word(flip(WHO_STARTED), v)
    case 'endedBy': return word(flip(ENDED_BY), v)
    case 'term': return isObj(v) ? rekey(v, flip(TERM_KEYS)) : v
    case 'blocked': return blockOf(v as HeldUp | null)
    case 'queue': return rekeyEach(v, flip(QUEUE_KEYS))
    default: return v
  }
}

/** A change to a session, from a piece that names its fields the server's own way, as the records take it. */
export function patchIn(patch: Obj): Obj {
  const out: Obj = {}
  for (const [k, v] of Object.entries(patch)) out[KEYS[k] ?? k] = valueIn(k, v)
  return out
}

const RECORD = Symbol('record')
/** The record behind a view made by ownView (or the object itself). */
export function recordOf<T>(v: T): T {
  return isObj(v) && (v as Obj & { [RECORD]?: T })[RECORD] !== undefined ? (v as unknown as { [RECORD]: T })[RECORD] : v
}

/**
 * A session's record as a piece that names its fields the server's own way reads it, live: reading `state` reads
 * the record's `condition` now, setting `lastActivityAt` sets its `recentTime`. A field with no row (the record's
 * private ones: parse, transcriptPath, pid) is the record's own.
 */
export function ownView<T extends object>(r: T): T
export function ownView<T extends object>(r: T | undefined): T | undefined
export function ownView<T extends object>(r: T | undefined): T | undefined {
  if (!r) return r
  return new Proxy(r, {
    get(t, k, recv) {
      if (k === RECORD) return t
      if (typeof k === 'string' && Object.hasOwn(KEYS, k)) return valueOut(k, (t as Obj)[KEYS[k]!])
      if (typeof k === 'string' && Object.hasOwn(KEYS_BACK, k)) return undefined   // only the server's own name is read here
      return Reflect.get(t, k, recv)
    },
    set(t, k, v) {
      if (typeof k === 'string' && Object.hasOwn(KEYS, k)) (t as Obj)[KEYS[k]!] = valueIn(k, v)
      else (t as Obj)[k as string] = v
      return true
    },
    has(t, k) {
      if (typeof k === 'string' && Object.hasOwn(KEYS, k)) return KEYS[k]! in t
      if (typeof k === 'string' && Object.hasOwn(KEYS_BACK, k)) return false
      return k in t
    },
    ownKeys(t) {
      return Reflect.ownKeys(t).map((k) => (typeof k === 'string' && Object.hasOwn(KEYS_BACK, k) ? KEYS_BACK[k]! : k))
    },
    getOwnPropertyDescriptor(t, k) {
      if (typeof k !== 'string') return Reflect.getOwnPropertyDescriptor(t, k)
      const real = Object.hasOwn(KEYS, k) ? KEYS[k]! : Object.hasOwn(KEYS_BACK, k) ? null : k
      if (real === null) return undefined
      const d = Reflect.getOwnPropertyDescriptor(t, real)
      return d ? { ...d, value: Object.hasOwn(KEYS, k) ? valueOut(k, d.value) : d.value } : undefined
    },
  })
}

/**
 * A session as phones see it, for a piece that reads it in the server's own names and also hands it on as it is
 * (the agent switch answers with the new session): reading `id` or `term` gives the session's `ref` and `tty` in
 * those names, while its own keys, as JSON or anyone listing them sees them, stay the wire's.
 */
export function readableView<T extends object>(s: T): T {
  return new Proxy(s, {
    get(t, k, recv) {
      if (k === RECORD) return t
      if (typeof k === 'string' && Object.hasOwn(KEYS, k) && !(k in t)) return valueOut(k, (t as Obj)[KEYS[k]!])
      return Reflect.get(t, k, recv)
    },
  })
}

// ── Asks and answers ────────────────────────────────────────────────────────────────────────────

/** An ask as the hooks, the SDK runner and Codex make it (Claude Code's and the server's own names). */
export type OwnAsk = {
  sessionId: string; kind: 'tool' | 'question' | 'plan'; toolName: string; summary: string; input: Record<string, unknown>
  reason: string | null; canAlways: boolean; alwaysRules?: string[]; alwaysScope?: unknown; why?: unknown
  questions: unknown[] | null; plan: string | null; agentId?: string | null; agentLabel?: string | null
}
/** The person's answer as those pieces read it. */
export type OwnAnswer = { decision: 'allow' | 'deny' | 'always' | 'session' | 'timeout' | 'terminal'; message?: string; answers?: Record<string, string>; always?: unknown }

const ASK_KIND: Record<string, string> = { tool: 'call', question: 'inquiry', plan: 'proposal' }
const VERDICT: Record<string, OwnAnswer['decision']> = { allow: 'allow', refuse: 'deny', remember: 'always', chat: 'session', timed_out: 'timeout', terminal: 'terminal' }

/**
 * A question list as Claude Code (and Codex) write it — {question, header, multiSelect, options: [{label, description}]} —
 * in the wire's names (the Question and Question.options rows: inquiry, chip, pickMany, alternatives, caption, about).
 * Anything else on an entry passes as it is; an entry that isn't an object is dropped.
 */
export function inquiriesOf(qs: unknown[] | null): Obj[] | null {
  if (!Array.isArray(qs)) return null
  return qs.filter(isObj).map((q) => {
    const { question, header, multiSelect, options, ...rest } = q
    return {
      ...rest,
      inquiry: question,
      chip: header,
      pickMany: multiSelect,
      alternatives: Array.isArray(options)
        ? options.filter(isObj).map((o) => {
            const { label, description, ...more } = o
            return { ...more, caption: label, about: description }
          })
        : options,
    }
  })
}

/** An ask in the pieces' own names as the approvals take it (the Approval rows). */
export function askIn(a: OwnAsk) {
  const out = {
    chatRef: a.sessionId,
    category: word(ASK_KIND, a.kind) as 'call' | 'inquiry' | 'proposal',
    function: a.toolName,
    gist: a.summary,
    toolArgs: a.input,
    cause: a.reason,
    canRemember: a.canAlways,
    inquiries: inquiriesOf(a.questions),
    proposal: a.plan,
  } as Obj
  if (a.alwaysRules !== undefined) out.alwaysRules = a.alwaysRules
  if (a.alwaysScope !== undefined) out.alwaysScope = a.alwaysScope
  if (a.why !== undefined) out.because = a.why
  if (a.agentId !== undefined) out.workerRef = a.agentId
  if (a.agentLabel !== undefined) out.workerCaption = a.agentLabel
  return out as {
    chatRef: string; category: 'call' | 'inquiry' | 'proposal'; function: string; gist: string; toolArgs: Record<string, unknown>
    cause: string | null; canRemember: boolean; inquiries: unknown[] | null; proposal: string | null
    alwaysRules?: string[]; alwaysScope?: never; because?: never; workerRef?: string | null; workerCaption?: string | null
  }
}
/** The approvals' answer (the ApprovalAnswer rows) in the pieces' own names. A word it doesn't know allows nothing. */
export function answerOut(a: { verdict: string; sentence?: string; responses?: Record<string, string>; always?: unknown }): OwnAnswer {
  const out: OwnAnswer = { decision: VERDICT[a.verdict] ?? (a.verdict as OwnAnswer['decision']) }
  if (a.sentence !== undefined) out.message = a.sentence
  if (a.responses !== undefined) out.answers = a.responses
  if (a.always !== undefined) out.always = a.always
  return out
}

/** Where a Codex session's new name is kept (the rename answer's persisted), in the wire's words: codex stays, hypernova is this_app. */
export const nameKeptIn = (where: string): string => (where === 'hypernova' ? 'this_app' : where)
