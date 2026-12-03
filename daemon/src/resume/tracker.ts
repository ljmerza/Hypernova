// The resume tracker: one record per stopped session, deciding whether, when and by whom it carries on.
import { readFileSync } from 'node:fs'
import { ResumeRefusal } from './contract.ts'
import type {
  AccountFacts,
  Block,
  BlockKind,
  Stoppage,
  CapAlert,
  ResumeHost,
  ResumeView,
  SessionFacts,
  TerminalPort,
  WhyWord,
} from './contract.ts'
import { operateClaudeSwitch } from './switch-terminal.ts'
import type { SwitchResult } from './switch-terminal.ts'

export type ResumeTracker = {
  start(): void
  onBlockChange(sessionId: string, block: Block | null, at: number): void
  onReply(sessionId: string, at: number): void
  onNotice(sessionId: string, notice: CapAlert, at: number): void
  blockForClients(session: SessionFacts): ClientBlock | null
  check(): Promise<void>
  setAutoContinue(sessionId: string, on: boolean, term?: TerminalPort): Promise<void>
  setLoginContinue(on: boolean): void
  continueWords(sessionId: string): string
  resumeFor(sessionId: string): PickUp | null
  forgetAll(): void
}

// ---- Change 3: the names clients see ----
// Records, inputs and logs keep today's names; only what goes to clients (and the account as the host now
// gives it) uses the protocol's new names. Every translation is in this one place.

export type PickUpCondition = 'scheduled' | 'inactive' | 'due'
export type PickUpActor = 'claude' | 'this_app'
export type PickUpBecause =
  | 'called_off'
  | 'preference'
  | 'way_off'
  | 'again_said'
  | 'quit'
  | 'suspended'
  | 'discarded'
  | 'no_refill'
  | 'returned_here'

/** The carrying-on view as clients get it (`pickUp`, and what `resumeFor` returns). Keys in this order. */
export type PickUp = {
  condition: PickUpCondition
  moment: number | null
  actor: PickUpActor
  canAbort: boolean
  canSchedule: boolean
  because: PickUpBecause | null
}

/** The block as clients get it from `blockForClients`. Keys in this order. */
export type ClientBlock = {
  cause: string
  content: string
  refillTime: number | null
  wakeTime: number | null
  pickUp: PickUp | null
}

/** The account as the host now gives it. Kept as a name for `AccountFacts` (Change 4: the contract types it). */
export type WireAccount = AccountFacts

export const WIRE = {
  state: { armed: 'scheduled', off: 'inactive', ready: 'due' },
  by: { claude: 'claude', hypernova: 'this_app' },
  why: {
    cancelled: 'called_off',
    setting: 'preference',
    far: 'way_off',
    repeated: 'again_said',
    exited: 'quit',
    slept: 'suspended',
    dropped: 'discarded',
    no_reset: 'no_refill',
    back: 'returned_here',
  },
  kind: {
    limit: 'cap_hit',
    model: 'llm_capped',
    no_credit: 'credit_out',
    logged_out: 'signed_out',
    no_subscription: 'plan_absent',
    on_hold: 'paused_now',
    provider: 'backend',
    signed_in: 'signed_in',
  },
  code: {
    no_session: 'chat_missing',
    needs_answer: 'permit_open',
    no_terminal: 'tty_missing',
    not_confirmed: 'ok_missing',
    not_limited: 'cap_not_hit',
    terminal_busy: 'tty_occupied',
    waiting: 'dialog_open',
    typing: 'unsent_text',
    not_available: 'cannot_carry_on',
  },
  /** The account's condition words, new → today's. */
  account: {
    fine: 'ok',
    capped: 'limited',
    credit_out: 'no_credit',
    signed_out: 'logged_out',
    plan_absent: 'no_subscription',
    paused_now: 'on_hold',
    unclear: 'unknown',
  },
} as const satisfies {
  state: Record<ResumeView['state'], PickUpCondition>
  by: Record<ResumeView['by'], PickUpActor>
  why: Record<WhyWord, PickUpBecause>
  kind: Record<BlockKind, string>
  code: Record<string, string>
  account: Record<string, string>
}

function pick(table: Readonly<Record<string, string>>, word: string): string {
  return Object.hasOwn(table, word) ? table[word]! : word
}

/** Today's view in the names clients see. */
export function toPickUp(v: ResumeView | null | undefined): PickUp | null {
  if (!v) return null
  return {
    condition: WIRE.state[v.state],
    moment: v.at ?? null,
    actor: WIRE.by[v.by],
    canAbort: v.canCancel,
    canSchedule: v.canArm,
    because: v.why == null ? null : WIRE.why[v.why],
  }
}

function toClientBlock(b: Block, pickUp: PickUp | null): ClientBlock {
  return {
    cause: pick(WIRE.kind, b.kind),
    content: b.text,
    refillTime: b.resetsAt ?? null,
    wakeTime: b.autoResumeAt ?? null,
    pickUp,
  }
}

/** A refusal carrying the code clients see. */
function refuse(status: number, code: keyof typeof WIRE.code, words: string, extra?: Record<string, unknown>): ResumeRefusal {
  return new ResumeRefusal(status, WIRE.code[code], words, extra)
}

/** The account in the meanings the rules use (today's words), read from the host's new names. */
type IdentityNow = { state: string; since: number | null; limit: { resetsAt: number | null; usingCredits: boolean } | null }

function readIdentity(host: ResumeHost): IdentityNow {
  // Typed as AccountFacts, but a host may still hand over anything at run time: every field is checked.
  let a: AccountFacts | null | undefined
  try {
    a = host.account()
  } catch {
    a = null
  }
  if (!a || typeof a !== 'object') return { state: 'unknown', since: null, limit: null }
  const cap: Partial<NonNullable<AccountFacts['cap']>> | null = a.cap && typeof a.cap === 'object' ? a.cap : null
  return {
    state: typeof a.condition === 'string' ? pick(WIRE.account, a.condition) : 'unknown',
    since: typeof a.beganTime === 'number' ? a.beganTime : null,
    limit: cap ? { resetsAt: typeof cap.refillTime === 'number' ? cap.refillTime : null, usingCredits: cap.onCredits === true } : null,
  }
}

// ---- Words (exact) ----
export const WORDS = {
  noSession: 'That session no longer exists.',
  notLimited: 'This session isn’t waiting on a limit.',
  cantArm: 'This session can’t carry on by itself from here.',
  cantCancel: (machine: string) => `This can only be stopped in the terminal on the ${machine}.`,
  noTerminal: 'This session isn’t running in a shared terminal.',
  workingAgain: 'Claude is working again: the limit is over.',
  needsAnswer: 'Claude is waiting for your answer above. Answer it first.',
  beingChanged: 'The terminal is still being changed. Try again in a moment.',
  somethingShowing: 'Claude is showing something in the terminal. Open it to answer.',
  unsentText: 'There’s unsent text in the terminal. Open it to finish.',
  notOffered: 'Claude Code doesn’t offer that for this limit.',
  didntGoThrough: 'Didn’t go through. Open the terminal to check.',
  terminalSilent: 'The terminal didn’t answer. Try again in a moment.',
} as const

// ---- Times (exact) ----
const SECOND = 1000
const MINUTE = 60 * SECOND
const SIXTY_MINUTES = 60 * MINUTE
export const TIMES = {
  farAhead: 24 * SIXTY_MINUTES,
  subSpreadMin: 30 * SECOND,
  subSpreadRange: 60 * SECOND,
  providerSpreadMin: 5 * SECOND,
  providerSpreadRange: 15 * SECOND,
  tooLate: 30 * MINUTE,
  keep: 12 * SIXTY_MINUTES,
  noticeWindow: 5 * SECOND,
  noticeTimerExtra: 50,
  againWithin: 15 * MINUTE,
  againSlack: 1 * SECOND,
  loginFirst: 5 * SECOND,
  loginEach: 4 * SECOND,
  olderBy: 60 * SECOND,
  regularLook: 15 * SECOND,
  retry: 20 * SECOND,
  busyAge: 5 * SECOND,
  announceUntil: 25 * SECOND,
  subStillLimited: 5 * SECOND,
  providerStillLimited: 1 * SECOND,
  dueDelay: 1000,
  maxDelay: 2_147_483_647,
  maxRearms: 2,
} as const

const LIMIT_KINDS: ReadonlySet<BlockKind> = new Set<BlockKind>(['limit', 'model', 'provider'])

function isLimitKind(kind: BlockKind): boolean {
  return LIMIT_KINDS.has(kind)
}

function short(sid: string): string {
  return String(sid).slice(0, 8)
}

function isBusy(s: SessionFacts): boolean {
  return s.state === 'working' || s.state === 'starting'
}

/** The session's own shared terminal id, or null (the session's `term` is read once). */
function ownTermId(s: SessionFacts): string | null {
  const term = s.term
  return term && typeof term.id === 'string' && term.id !== '' ? term.id : null
}

function hasSharedTerm(s: SessionFacts): boolean {
  return ownTermId(s) !== null
}

function num(x: unknown): number {
  return typeof x === 'number' && Number.isFinite(x) ? x : 0
}

export function openResumeTracker(host: ResumeHost): ResumeTracker {
  const records = new Map<string, Stoppage>()
  const switching = new Set<string>()
  let started = false
  let looking = false
  let timer: { cancel(): void } | null = null
  let regular: { cancel(): void } | null = null

  // ---- Loading ----
  try {
    const stored = host.loadStored()
    if (Array.isArray(stored)) {
      for (const el of stored) {
        if (el && typeof el === 'object' && !Array.isArray(el) && typeof (el as { sid?: unknown }).sid === 'string') {
          const rec = { ...(el as Stoppage) }
          records.delete(rec.sid)
          records.set(rec.sid, rec)
        }
      }
    }
  } catch {
    // opening never throws
  }

  // ---- Small helpers ----
  const log = (...parts: (string | number)[]): void => {
    try {
      host.log('resume', ...parts)
    } catch {
      // logging must not break the tracker
    }
  }

  const save = (): void => {
    try {
      host.saveStored([...records.values()])
    } catch {
      log('save_failed')
    }
  }

  const publish = (sid: string): void => {
    try {
      host.publish(sid)
    } catch {
      log('publish_failed', short(sid))
    }
  }

  /** A record changed, was made or removed: save the whole list, announce, plan timers outside a look. */
  const changed = (sid: string, announce = true): void => {
    save()
    if (announce) publish(sid)
    if (!looking) planTimers(false)
  }

  const put = (rec: Stoppage): void => {
    records.delete(rec.sid)
    records.set(rec.sid, rec)
    changed(rec.sid)
  }

  const remove = (sid: string): void => {
    if (!records.has(sid)) return
    records.delete(sid)
    log('gone', short(sid))
    changed(sid)
  }

  const isCurrent = (rec: Stoppage): boolean => records.get(rec.sid) === rec

  const isSub = (providerId: string): boolean => {
    try {
      return host.isSubscription(providerId)
    } catch {
      return false
    }
  }

  const spread = (subscription: boolean): number => {
    const r = Math.min(1, Math.max(0, num(host.random())))
    return subscription
      ? TIMES.subSpreadMin + Math.round(r * TIMES.subSpreadRange)
      : TIMES.providerSpreadMin + Math.round(r * TIMES.providerSpreadRange)
  }

  const settingOff = (): boolean => {
    try {
      const raw = readFileSync(host.claudeSettingsPath, 'utf8')
      const v: unknown = JSON.parse(raw)
      return !!v && typeof v === 'object' && !Array.isArray(v) && (v as Record<string, unknown>).autoContinueAtUsageLimit === false
    } catch {
      return false
    }
  }

  const deliverable = (s: SessionFacts): boolean => hasSharedTerm(s) || host.isSdkSession(s.id) || s.state === 'ended'

  const currentReset = (rec: Stoppage): number | null => {
    if (!isSub(rec.providerId)) {
      const t = host.providerTrouble(rec.providerId)
      if (t && t.state === 'limited') return t.resetsAt ?? rec.resetsAt ?? null
    }
    return rec.resetsAt ?? null
  }

  const isLoginCommand = (name: string | null): boolean => {
    if (name === null || name === undefined) return false
    return name.replace(/^\//, '') === 'login'
  }

  const personWroteSince = (sid: string, t: number): boolean => {
    for (const item of host.timeline(sid)) {
      if (item.isUser && item.ts > t && !isLoginCommand(item.commandName)) return true
    }
    return false
  }

  const latestMessageAfter = (sid: string, t: number): boolean => {
    for (const item of host.timeline(sid)) {
      if (item.isUser) return item.ts > t
    }
    return false
  }

  const isAgain = (earlier: Stoppage | undefined, blockAt: number, now: number): boolean => {
    if (!earlier || earlier.state !== 'fired' || earlier.firedAt == null) return false
    return blockAt >= earlier.firedAt - TIMES.againSlack && now - earlier.firedAt < TIMES.againWithin
  }

  /** The daemon's schedule (mutates). */
  const daemonSchedule = (rec: Stoppage, now: number): void => {
    rec.by = 'hypernova'
    const reset = currentReset(rec)
    if (reset == null) {
      rec.state = 'off'
      rec.at = null
      rec.why = 'no_reset'
    } else if (reset - now > TIMES.farAhead) {
      rec.state = 'off'
      rec.at = reset
      rec.why = 'far'
    } else {
      rec.state = 'armed'
      rec.at = Math.max(reset, now) + spread(isSub(rec.providerId))
      rec.why = null
    }
  }

  const madeReady = (rec: Stoppage, why: WhyWord | null, now: number): void => {
    rec.state = 'ready'
    rec.at = now
    rec.why = why
    if (rec.liftedAt == null) rec.liftedAt = now
  }

  const lift = (rec: Stoppage, now: number): void => {
    rec.liftedAt = now
    if (rec.state !== 'armed') {
      rec.state = 'ready'
      rec.at = now
      if (rec.kind === 'provider') rec.why = 'back'
      else if (rec.why !== 'cancelled' && rec.why !== 'repeated' && rec.why !== 'exited') rec.why = null
    }
    log('lifted', short(rec.sid), rec.state)
  }

  // ---- The view ----
  const viewOf = (rec: Stoppage, s: SessionFacts, now: number): ResumeView | null => {
    if (rec.state !== 'armed' && rec.state !== 'off' && rec.state !== 'ready') return null
    if (rec.by === 'claude' && !rec.noticed && now - num(rec.createdAt) < TIMES.noticeWindow) return null
    const canCancel = rec.state === 'armed' && (rec.by === 'hypernova' || hasSharedTerm(s))
    let canArm = false
    if (rec.state === 'off') {
      if (rec.by === 'claude') canArm = hasSharedTerm(s) && rec.why !== 'far'
      else if (rec.why === 'exited') canArm = true
      else {
        const reset = currentReset(rec)
        canArm = deliverable(s) && reset != null && reset - now <= TIMES.farAhead && rec.why !== 'no_reset'
      }
    }
    return { state: rec.state, at: rec.at ?? null, by: rec.by, canCancel, canArm, why: rec.why ?? null }
  }

  // ---- Timers ----
  function planTimers(endOfLook: boolean): void {
    if (!started) return
    const now = host.now()
    let nearest: number | null = null
    for (const rec of records.values()) {
      let m: number | null = null
      if (rec.state === 'armed' && rec.by === 'hypernova' && typeof rec.at === 'number') m = rec.at
      else if (rec.by === 'claude' && !rec.noticed && now - num(rec.createdAt) < TIMES.noticeWindow) {
        m = num(rec.createdAt) + TIMES.noticeWindow + TIMES.noticeTimerExtra
      }
      if (m !== null && (nearest === null || m < nearest)) nearest = m
    }
    if (timer) {
      timer.cancel()
      timer = null
    }
    if (nearest !== null) {
      let delay = nearest - now
      if (endOfLook && delay <= 0) delay = TIMES.dueDelay
      delay = Math.min(TIMES.maxDelay, Math.max(0, delay))
      // Change 1: the handle is kept even after it fires, so the next plan cancels it.
      timer = host.setTimer(() => {
        void tracker.check()
      }, delay)
    }
    if (records.size > 0) {
      if (!regular) regular = host.every(() => void tracker.check(), TIMES.regularLook)
    } else if (regular) {
      regular.cancel()
      regular = null
    }
  }

  // ---- New records ----
  const baseRecord = (s: SessionFacts, block: Block, at: number, now: number): Stoppage => ({
    sid: s.id,
    providerId: s.providerId,
    since: at,
    kind: block.kind,
    text: block.text,
    resetsAt: block.resetsAt ?? null,
    state: 'off',
    at: block.resetsAt ?? null,
    by: 'hypernova',
    why: null,
    rearms: 0,
    createdAt: now,
    noticed: false,
    noticeAt: 0,
    firedAt: null,
    liftedAt: null,
  })

  const newRecord = (s: SessionFacts, block: Block, at: number, rearms: number, now: number): Stoppage | null => {
    const rec = baseRecord(s, block, at, now)
    rec.rearms = rearms
    if (isSub(s.providerId)) {
      if (block.kind !== 'limit' && block.kind !== 'model') return null
      if (!host.isSdkSession(s.id)) {
        if (block.autoResumeAt != null) {
          rec.state = 'armed'
          rec.by = 'claude'
          rec.at = block.autoResumeAt
          rec.noticed = true
          rec.noticeAt = at
        } else {
          rec.state = 'off'
          rec.by = 'claude'
          if (rec.resetsAt != null && rec.resetsAt - now > TIMES.farAhead) rec.why = 'far'
          else if (settingOff()) rec.why = 'setting'
        }
        return rec
      }
      if (block.kind === 'model') {
        rec.why = 'no_reset'
      } else if (settingOff()) {
        rec.why = 'setting'
      } else if (rearms > TIMES.maxRearms) {
        rec.why = 'repeated'
      } else {
        daemonSchedule(rec, now)
      }
      return rec
    }
    if (block.kind !== 'provider') return null
    const trouble = host.providerTrouble(s.providerId)
    if (trouble && trouble.state === 'limited') {
      rec.resetsAt = trouble.resetsAt ?? block.resetsAt ?? null
      if (!deliverable(s)) {
        rec.state = 'off'
        rec.at = rec.resetsAt
      } else if (rearms > TIMES.maxRearms) {
        rec.state = 'off'
        rec.at = rec.resetsAt
        rec.why = 'repeated'
      } else {
        daemonSchedule(rec, now)
      }
    } else if (trouble && trouble.state === 'down') {
      rec.state = 'off'
      rec.at = null
      rec.why = 'no_reset'
    } else {
      rec.state = 'hidden'
      rec.at = null
    }
    return rec
  }

  const loginRecord = (s: SessionFacts, block: Block, at: number, earlier: Stoppage | undefined, now: number): Stoppage => {
    const rec = baseRecord(s, block, at, now)
    rec.kind = 'logged_out'
    rec.resetsAt = null
    rec.state = 'hidden'
    rec.at = null
    rec.by = 'hypernova'
    rec.rearms = 0
    rec.login = true
    // Change 1: a login record carries "again" through its firedAt, whatever its state.
    if (
      earlier &&
      earlier.login === true &&
      earlier.firedAt != null &&
      at >= earlier.firedAt - TIMES.againSlack &&
      now - earlier.firedAt < TIMES.againWithin
    ) {
      rec.why = 'repeated'
      rec.firedAt = earlier.firedAt
    }
    return rec
  }

  // ---- The sign-in pass ----
  const signInPass = (now: number): void => {
    const acct = readIdentity(host)
    if (acct.state !== 'ok' && acct.state !== 'limited') return
    const underLimit = acct.state === 'limited' && !(acct.limit && acct.limit.usingCredits)
    const list = [...records.values()]
      .filter((r) => r.login === true && r.state === 'hidden')
      .sort((a, b) => num(a.since) - num(b.since))
    let armedBefore = 0
    for (const rec of list) {
      if (!isCurrent(rec)) continue
      const s = host.session(rec.sid)
      if (!s) continue
      if (isBusy(s) || s.state === 'ended' || host.jobStopped(rec.sid) || personWroteSince(rec.sid, num(rec.since))) {
        remove(rec.sid)
      } else if (underLimit) {
        const reset = acct.limit?.resetsAt ?? null
        if (reset != null && reset - now > TIMES.farAhead && rec.why == null) {
          rec.why = 'far'
          changed(rec.sid, false)
        }
      } else if (!host.loginContinue() || rec.why != null) {
        rec.state = 'ready'
        rec.at = now
        rec.liftedAt = now
        log('signed_in', short(rec.sid), 'ready')
        changed(rec.sid)
      } else {
        const wait = TIMES.loginFirst + TIMES.loginEach * armedBefore
        armedBefore += 1
        rec.state = 'armed'
        rec.at = now + wait
        rec.liftedAt = now
        log('signed_in', short(rec.sid), 'armed', 'in', Math.round(wait / 1000))
        changed(rec.sid)
      }
    }
  }

  // ---- Carrying on ----
  const carryOn = async (rec: Stoppage, s: SessionFacts, now: number): Promise<void> => {
    const sid = rec.sid
    if (rec.login === true) {
      const acct = readIdentity(host)
      const ok = acct.state === 'ok' || (acct.state === 'limited' && !!acct.limit && acct.limit.usingCredits)
      if (!ok) {
        rec.state = 'hidden'
        rec.at = null
        rec.liftedAt = null
        changed(sid)
        return
      }
      if (personWroteSince(sid, num(rec.since))) {
        remove(sid)
        return
      }
      if (!host.loginContinue()) {
        rec.state = 'ready'
        rec.at = now
        rec.liftedAt = now
        changed(sid)
        return
      }
    }
    if (rec.at != null && now - rec.at > TIMES.tooLate) {
      madeReady(rec, 'slept', now)
      log('slept', short(sid))
      changed(sid)
      return
    }
    const sub = isSub(rec.providerId)
    if (sub) {
      const acct = readIdentity(host)
      const reset = acct.limit?.resetsAt ?? null
      if (acct.state === 'limited' && acct.limit && !acct.limit.usingCredits && reset != null && reset - now > TIMES.subStillLimited) {
        rec.at = reset + spread(true)
        changed(sid)
        return
      }
    } else {
      const t = host.providerTrouble(rec.providerId)
      if (t && t.state === 'limited' && t.resetsAt != null && t.resetsAt - now > TIMES.providerStillLimited) {
        rec.at = t.resetsAt + spread(false)
        changed(sid)
        return
      }
      if (t && t.state === 'down') {
        rec.state = 'off'
        rec.why = 'no_reset'
        rec.at = null
        changed(sid)
        return
      }
      if (t && (t.state === 'no_credit' || t.state === 'bad_key')) {
        rec.state = 'hidden'
        rec.why = null
        rec.at = null
        changed(sid)
        return
      }
    }
    if (host.hasOpenApproval(sid) || s.menu != null || s.state === 'needs_you') {
      rec.at = now + TIMES.retry
      changed(sid)
      return
    }
    const words = rec.login === true ? host.words.afterLogin : sub ? host.words.afterSubscription : host.words.afterProvider
    let outcome: string
    try {
      outcome = await host.deliver(s, words)
    } catch {
      outcome = 'error'
    }
    if (!isCurrent(rec)) return
    if (outcome === 'sent') {
      rec.state = 'fired'
      rec.firedAt = now
      log('carried_on', short(sid), 'by', rec.by)
    } else if (outcome === 'owner_text') {
      madeReady(rec, 'dropped', now)
      log('dropped', short(sid))
    } else if (outcome === 'nowhere') {
      madeReady(rec, rec.why ?? null, now)
      log('nowhere', short(sid))
    } else {
      rec.at = now + TIMES.retry
      log('deliver_later', short(sid))
    }
    changed(sid)
  }

  // ---- One record in a look ----
  const lookAt = async (rec: Stoppage, now: number): Promise<void> => {
    const sid = rec.sid
    const s = host.session(sid)
    if (!s) {
      const from = Math.max(num(rec.createdAt), num(rec.liftedAt))
      if (now - from > TIMES.keep) remove(sid)
      return
    }
    if (s.providerId !== rec.providerId) {
      remove(sid)
      return
    }
    if (rec.state === 'fired') {
      if (now - num(rec.firedAt ?? rec.createdAt) > TIMES.againWithin) remove(sid)
      return
    }
    if (rec.state === 'ready') {
      if (now - num(rec.at ?? rec.createdAt) > TIMES.keep || isBusy(s)) remove(sid)
      return
    }
    if (rec.login === true && (s.state === 'ended' || host.jobStopped(sid))) {
      remove(sid)
      return
    }
    if (rec.login === true && rec.state === 'hidden') return
    if (isBusy(s) && now - num(rec.createdAt) > TIMES.busyAge) {
      remove(sid)
      return
    }

    if (s.state === 'ended') {
      if (rec.state === 'armed' && rec.by === 'claude') {
        rec.state = 'off'
        rec.by = 'hypernova'
        rec.why = 'exited'
        // Change 1: `at` is kept, and the look goes on with the rows below.
        log('exited', short(sid))
        changed(sid)
      } else if (!(rec.by === 'hypernova' && (rec.state === 'armed' || rec.why === 'exited'))) {
        remove(sid)
        return
      }
    }
    if (rec.by === 'hypernova' && rec.kind === 'provider') {
      const t = host.providerTrouble(rec.providerId)
      if (t && (t.state === 'no_credit' || t.state === 'bad_key') && rec.state !== 'hidden') {
        rec.state = 'hidden'
        rec.at = null
        rec.why = null
        changed(sid)
        return
      }
      if (rec.state === 'armed' && t && t.state === 'limited' && t.resetsAt != null && (rec.at == null || t.resetsAt > rec.at)) {
        daemonSchedule(rec, now)
        changed(sid)
        return
      }
    }
    if (s.blocked == null && (rec.state === 'off' || rec.state === 'hidden') && now - num(rec.createdAt) > TIMES.busyAge) {
      lift(rec, now)
      changed(sid)
      return
    }
    if (rec.state === 'armed' && rec.at != null && now >= rec.at) {
      if (rec.by === 'hypernova') {
        await carryOn(rec, s, now)
      } else if (now - rec.at > TIMES.tooLate && s.state !== 'working') {
        madeReady(rec, 'slept', now)
        log('slept', short(sid))
        changed(sid)
      }
    }
  }

  // ---- The tracker ----
  const tracker: ResumeTracker = {
    start(): void {
      started = true
      planTimers(false)
    },

    onBlockChange(sessionId: string, block: Block | null, at: number): void {
      const s = host.session(sessionId)
      if (!s) return
      const now = host.now()
      const rec = records.get(sessionId)

      if (block === null) {
        if (!rec || rec.state === 'fired' || rec.state === 'ready') return
        if (rec.login === true && rec.state === 'hidden') {
          signInPass(now)
          planTimers(false)
          return
        }
        if (isBusy(s)) {
          remove(sessionId)
          return
        }
        lift(rec, now)
        changed(sessionId)
        return
      }

      if (block.kind === 'logged_out') {
        if (rec && rec.login === true && rec.since === at && rec.state !== 'fired') return
        const acct = readIdentity(host)
        const make =
          isSub(s.providerId) && acct.state === 'logged_out' && (acct.since == null || at >= acct.since - TIMES.olderBy)
        if (make) {
          const lr = loginRecord(s, block, at, rec, now)
          log('followed', short(sessionId), 'login', lr.why ?? '-')
          put(lr)
        } else if (rec) {
          remove(sessionId)
        }
        return
      }

      if (!isLimitKind(block.kind)) {
        if (rec) remove(sessionId)
        return
      }

      if (rec && rec.since === at && rec.state !== 'fired') {
        const newReset = block.resetsAt ?? null
        if (newReset !== (rec.resetsAt ?? null)) {
          rec.resetsAt = newReset
          if (rec.by === 'hypernova' && (rec.state === 'armed' || rec.why === 'no_reset')) daemonSchedule(rec, now)
          log('reset_changed', short(sessionId), rec.state)
          changed(sessionId)
        }
        return
      }

      const again = rec !== undefined && rec.login !== true && isAgain(rec, at, now)
      const rearms = again && rec ? num(rec.rearms) + 1 : 0
      const made = newRecord(s, block, at, rearms, now)
      if (!made) {
        if (rec) remove(sessionId)
        return
      }
      if (made.state === 'armed' && made.at != null) {
        log('armed', short(sessionId), 'by', made.by, 'in', Math.round((made.at - now) / 1000))
      } else {
        log('followed', short(sessionId), made.state, made.why ?? '-')
      }
      put(made)
    },

    onReply(sessionId: string, at: number): void {
      const rec = records.get(sessionId)
      if (rec && at > num(rec.since)) remove(sessionId)
    },

    onNotice(sessionId: string, notice: CapAlert, at: number): void {
      const now = host.now()
      const rec = records.get(sessionId)
      if (!rec) {
        if (notice.kind !== 'ready') return
        if (now - at > TIMES.keep) return
        const s = host.session(sessionId)
        if (!s || s.state === 'working') return
        if (latestMessageAfter(sessionId, at)) return
        const made: Stoppage = {
          sid: sessionId,
          providerId: s.providerId,
          since: at,
          kind: 'limit',
          text: notice.text,
          resetsAt: null,
          state: 'ready',
          at,
          by: 'claude',
          why: notice.why,
          rearms: 0,
          createdAt: now,
          noticed: true,
          noticeAt: at,
          firedAt: null,
          liftedAt: at,
        }
        log('noticed', short(sessionId), 'ready', notice.why)
        put(made)
        return
      }
      if (rec.login === true) return
      if (at < num(rec.since) - TIMES.olderBy) return
      if (at < num(rec.noticeAt)) return
      rec.noticed = true
      rec.noticeAt = at
      switch (notice.kind) {
        case 'reset':
          log('noticed', short(sessionId), 'reset')
          remove(sessionId)
          return
        case 'armed':
          rec.state = 'armed'
          rec.by = 'claude'
          rec.at = notice.autoResumeAt ?? rec.resetsAt ?? null
          rec.why = null
          break
        case 'cancelled':
          rec.state = rec.liftedAt != null ? 'ready' : 'off'
          rec.by = 'claude'
          rec.at = rec.liftedAt ?? rec.resetsAt ?? null
          rec.why = 'cancelled'
          break
        case 'off':
          rec.state = 'off'
          rec.at = rec.resetsAt ?? null
          rec.why = notice.why
          rec.by = notice.why === 'exited' ? 'hypernova' : 'claude'
          break
        case 'ready':
          rec.state = 'ready'
          rec.by = 'claude'
          rec.at = at
          rec.why = notice.why
          if (rec.liftedAt == null) rec.liftedAt = at
          break
      }
      log('noticed', short(sessionId), notice.kind, rec.state)
      changed(sessionId)
    },

    blockForClients(session: SessionFacts): ClientBlock | null {
      const now = host.now()
      const rec = records.get(session.id)
      const b = session.blocked ?? null
      if (!rec) {
        if (!b) return null
        if (isLimitKind(b.kind)) return toClientBlock(b, null)
        return toClientBlock(b, toPickUp(b.resume))
      }
      if (b && !isLimitKind(b.kind)) return toClientBlock(b, toPickUp(b.resume))
      const view = viewOf(rec, session, now)
      if (b) {
        let autoResumeAt: number | null
        if (view && view.state === 'armed') autoResumeAt = view.at
        else if (rec.by === 'claude' && !rec.noticed) autoResumeAt = b.autoResumeAt ?? null
        else autoResumeAt = null
        return toClientBlock({ ...b, autoResumeAt }, toPickUp(view))
      }
      if (!view || (view.state !== 'armed' && view.state !== 'ready')) return null
      if (rec.login === true) {
        if (view.state !== 'ready') return null
        return toClientBlock({ kind: 'signed_in', text: rec.text, resetsAt: null, autoResumeAt: null }, toPickUp(view))
      }
      return toClientBlock(
        { kind: rec.kind, text: rec.text, resetsAt: rec.resetsAt ?? null, autoResumeAt: view.state === 'armed' ? view.at : null },
        toPickUp(view),
      )
    },

    async check(): Promise<void> {
      if (looking) return
      looking = true
      try {
        const now = host.now()
        signInPass(now)
        for (const rec of [...records.values()]) {
          if (!isCurrent(rec)) continue
          await lookAt(rec, now)
        }
        for (const rec of records.values()) {
          const age = now - num(rec.createdAt)
          if (rec.by === 'claude' && !rec.noticed && age >= TIMES.noticeWindow && age <= TIMES.announceUntil) publish(rec.sid)
        }
      } finally {
        looking = false
        planTimers(true)
      }
    },

    async setAutoContinue(sessionId: string, on: boolean, term?: TerminalPort): Promise<void> {
      const s = host.session(sessionId)
      if (!s) throw refuse(404, 'no_session', WORDS.noSession)
      const now = host.now()
      const rec = records.get(sessionId)
      const view = rec ? viewOf(rec, s, now) : null
      if (!rec || !view || view.state === 'ready') throw refuse(409, 'not_limited', WORDS.notLimited)
      if ((view.state === 'armed') === on) return
      if (on && !view.canArm) throw refuse(409, 'not_available', WORDS.cantArm)
      if (!on && !view.canCancel) throw refuse(409, 'not_available', WORDS.cantCancel(host.machineWord))

      if (rec.by === 'hypernova') {
        if (on) {
          rec.rearms = 0
          if (rec.why === 'exited' && rec.resetsAt == null) rec.resetsAt = now
          daemonSchedule(rec, now)
        } else {
          rec.state = 'off'
          rec.at = currentReset(rec)
          rec.why = 'cancelled'
        }
        log('switch', short(sessionId), on ? 'on' : 'off', 'by', 'hypernova', rec.state)
        changed(sessionId)
        return
      }

      const termId = ownTermId(s) ?? host.terminalOf(sessionId)
      if (!termId) throw refuse(409, 'no_terminal', WORDS.noTerminal)
      if (isBusy(s)) throw refuse(409, 'not_limited', WORDS.workingAgain)
      if (host.hasOpenApproval(sessionId)) throw refuse(409, 'needs_answer', WORDS.needsAnswer)
      if (switching.has(sessionId)) throw refuse(409, 'waiting', WORDS.beingChanged)

      switching.add(sessionId)
      try {
        const startNoticeAt = num(rec.noticeAt)
        const confirmed = (): boolean => {
          if (!isCurrent(rec)) return false
          if (!(num(rec.noticeAt) > startNoticeAt)) return false
          return on ? rec.state === 'armed' : rec.state !== 'armed'
        }
        let result: SwitchResult
        try {
          const port = term ?? host.terminal(termId)
          result = await operateClaudeSwitch(port, host.readers, on, confirmed)
        } catch {
          result = { ok: false, code: 'not_confirmed' }
        }
        log('switch', short(sessionId), on ? 'on' : 'off', result.ok ? 'ok' : result.code)
        if (!result.ok) {
          switch (result.code) {
            case 'working':
              throw refuse(409, 'not_limited', WORDS.workingAgain)
            case 'waiting':
              throw refuse(409, 'waiting', WORDS.somethingShowing)
            case 'typing':
              throw refuse(
                409,
                'typing',
                WORDS.unsentText,
                typeof result.pending === 'string' && result.pending !== '' ? { pending: result.pending } : undefined,
              )
            case 'not_available':
              throw refuse(409, 'not_available', WORDS.notOffered)
            case 'terminal_busy':
              throw refuse(409, 'terminal_busy', WORDS.terminalSilent)
            default:
              throw refuse(409, 'not_confirmed', WORDS.didntGoThrough)
          }
        }
        if (!isCurrent(rec)) return
        const after = host.now()
        if (on && rec.state !== 'armed') {
          const parsed = result.time ? host.parseClockPhrase(result.time, after) : null
          rec.state = 'armed'
          rec.by = 'claude'
          rec.at = parsed ?? rec.resetsAt ?? null
          rec.why = null
          rec.noticed = true
          changed(sessionId)
        } else if (!on && rec.state === 'armed') {
          rec.state = 'off'
          rec.why = 'cancelled'
          rec.at = rec.resetsAt ?? null
          rec.noticed = true
          changed(sessionId)
        }
      } finally {
        switching.delete(sessionId)
      }
    },

    setLoginContinue(on: boolean): void {
      if (host.loginContinue() === on) return
      host.storeLoginContinue(on)
      log('login_continue', on ? 'on' : 'off')
    },

    continueWords(sessionId: string): string {
      const rec = records.get(sessionId)
      return rec && rec.login === true ? host.words.manualAfterLogin : host.words.manual
    },

    resumeFor(sessionId: string): PickUp | null {
      const rec = records.get(sessionId)
      if (!rec) return null
      const s = host.session(sessionId)
      if (!s) return null
      return toPickUp(viewOf(rec, s, host.now()))
    },

    forgetAll(): void {
      if (records.size === 0) return
      const ids = [...records.keys()]
      records.clear()
      save()
      for (const id of ids) publish(id)
      log('forgot', ids.length)
      if (!looking) planTimers(false)
    },
  }

  return tracker
}
