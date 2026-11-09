// The resume tracker (Part E): decides whether a stopped session carries on, when and how.
import { readFileSync } from 'node:fs'
import type {
  Block,
  BlockKind,
  Entry,
  LimitNotice,
  ResumeHost,
  ResumeView,
  SessionFacts,
  TerminalPort,
} from './contract.ts'
import { ResumeRefusal } from './contract.ts'
import { operateClaudeSwitch } from './switch-terminal.ts'

export type ResumeTracker = {
  start(): void
  onBlockChange(sessionId: string, block: Block | null, at: number): void
  onReply(sessionId: string, at: number): void
  onNotice(sessionId: string, notice: LimitNotice, at: number): void
  blockForClients(session: SessionFacts): Block | null
  check(): Promise<void>
  setAutoContinue(sessionId: string, on: boolean, term?: TerminalPort): Promise<void>
  setLoginContinue(on: boolean): void
  continueWords(sessionId: string): string
  resumeFor(sessionId: string): ResumeView | null
  forgetAll(): void
}

const SEC = 1000
const MIN = 60 * SEC
const HOUR = 60 * MIN

export const DAY_WINDOW = 24 * HOUR
export const MAX_REARMS = 2
export const LATE = 30 * MIN
export const READY_LIFE = 12 * HOUR
export const NOTICE_WAIT = 5 * SEC
export const AGAIN_WINDOW = 15 * MIN
export const LOGIN_FIRST = 5 * SEC
export const LOGIN_SPACING = 4 * SEC
export const BEFORE_SIGNOUT = 60 * SEC
export const SWEEP_MS = 15 * SEC
export const RETRY_MS = 20 * SEC
export const MAX_TIMER = 2147483647
export const DUE_AFTER_PASS = 1000

const SUB_JITTER = { base: 30000, span: 60000 }
const PROVIDER_JITTER = { base: 5000, span: 15000 }

const MSG = {
  noSession: 'That session no longer exists.',
  notLimited: 'This session isn’t waiting on a limit.',
  notAvailableOn: 'This session can’t carry on by itself from here.',
  noTerminal: 'This session isn’t running in a shared terminal.',
  workingAgain: 'Claude is working again: the limit is over.',
  needsAnswer: 'Claude is waiting for your answer above. Answer it first.',
  beingChanged: 'The terminal is still being changed. Try again in a moment.',
  menuOpen: 'Claude is showing something in the terminal. Open it to answer.',
  typing: 'There’s unsent text in the terminal. Open it to finish.',
  notOffered: 'Claude Code doesn’t offer that for this limit.',
  notConfirmed: 'Didn’t go through. Open the terminal to check.',
  terminalBusy: 'The terminal didn’t answer. Try again in a moment.',
}

function limitLike(kind: BlockKind): boolean {
  return kind === 'limit' || kind === 'model' || kind === 'provider'
}
function busy(s: SessionFacts): boolean {
  return s.state === 'working' || s.state === 'starting'
}
function short(sid: string): string {
  return sid.slice(0, 8)
}

export function openResumeTracker(host: ResumeHost): ResumeTracker {
  const entries = new Map<string, Entry>()
  let started = false
  let timer: { cancel(): void } | null = null
  let sweep: { cancel(): void } | null = null
  let running = false
  const switching = new Set<string>()

  // ---- loading -------------------------------------------------------------------------------
  let raw: unknown = []
  try {
    raw = host.loadStored()
  } catch {
    raw = []
  }
  if (Array.isArray(raw)) {
    for (const el of raw) {
      if (el && typeof el === 'object' && !Array.isArray(el) && typeof (el as { sid?: unknown }).sid === 'string') {
        const e = { ...(el as Entry) }
        entries.set(e.sid, e)
      }
    }
  }

  // ---- bookkeeping ---------------------------------------------------------------------------
  function save(): void {
    host.saveStored([...entries.values()])
  }
  function changed(e: Entry): void {
    entries.set(e.sid, e)
    save()
    host.publish(e.sid)
    if (!running) replan()
  }
  function remove(sid: string): void {
    if (!entries.has(sid)) return
    entries.delete(sid)
    save()
    host.publish(sid)
    if (!running) replan()
  }

  function replan(afterPass = false): void {
    if (!started) return
    const now = host.now()
    if (timer) {
      timer.cancel()
      timer = null
    }
    let next: number | null = null
    for (const e of entries.values()) {
      let t: number | null = null
      if (e.state === 'armed' && e.by === 'hypernova' && e.at !== null && e.at !== undefined) t = e.at
      else if (e.by === 'claude' && !e.noticed && now - e.createdAt < NOTICE_WAIT) t = e.createdAt + NOTICE_WAIT + 50
      if (t !== null && (next === null || t < next)) next = t
    }
    if (next !== null) {
      // A moment already due when a pass finishes (a session not known yet, or an entry that came due while
      // another was being delivered) gets a 1 s timer: no spinning, and no waiting for the 15 s sweep.
      const ms = afterPass && next <= now ? DUE_AFTER_PASS : Math.max(0, Math.min(next - now, MAX_TIMER))
      timer = host.setTimer(() => void check(), ms)
    }
    if (entries.size > 0 && !sweep) sweep = host.every(() => void check(), SWEEP_MS)
    else if (entries.size === 0 && sweep) {
      sweep.cancel()
      sweep = null
    }
  }

  // ---- facts ---------------------------------------------------------------------------------
  function claudeSettingOff(): boolean {
    try {
      const parsed: unknown = JSON.parse(readFileSync(host.claudeSettingsPath, 'utf8'))
      return (
        !!parsed &&
        typeof parsed === 'object' &&
        (parsed as Record<string, unknown>).autoContinueAtUsageLimit === false
      )
    } catch {
      return false
    }
  }
  /** "Has a shared terminal": the session's own `term` field alone (Change 1). */
  function hasSharedTerminal(s: SessionFacts): boolean {
    return !!s.term?.id
  }
  /** Which terminal to operate for Claude Code's switch, once the switch is allowed. */
  function terminalIdOf(s: SessionFacts): string | null {
    return s.term?.id || host.terminalOf(s.id) || null
  }
  function deliverable(s: SessionFacts): boolean {
    return hasSharedTerminal(s) || host.isSdkSession(s.id) || s.state === 'ended'
  }
  function currentReset(e: Entry): number | null {
    if (!host.isSubscription(e.providerId)) {
      const t = host.providerTrouble(e.providerId)
      if (t && t.state === 'limited') return t.resetsAt ?? e.resetsAt
    }
    return e.resetsAt
  }
  function jitterAfter(reset: number, subscription: boolean): number {
    const j = subscription ? SUB_JITTER : PROVIDER_JITTER
    return reset + Math.round(j.base + host.random() * j.span)
  }
  function wroteSince(sid: string, since: number): boolean {
    for (const item of host.timeline(sid)) {
      if (item.ts <= since) break
      if (item.isUser && item.commandName !== '/login') return true
    }
    return false
  }
  function lastUserAfter(sid: string, at: number): boolean {
    for (const item of host.timeline(sid)) {
      if (item.isUser) return item.ts > at
    }
    return false
  }

  /** Arming on this daemon's behalf. */
  function armByDaemon(e: Entry, now: number): void {
    e.by = 'hypernova'
    const reset = currentReset(e)
    if (reset === null || reset === undefined) {
      e.state = 'off'
      e.at = null
      e.why = 'no_reset'
    } else if (reset - now > DAY_WINDOW) {
      e.state = 'off'
      e.at = reset
      e.why = 'far'
    } else {
      e.state = 'armed'
      e.at = jitterAfter(Math.max(reset, now), host.isSubscription(e.providerId))
      e.why = null
    }
  }

  function makeReady(e: Entry, now: number, why: Entry['why']): void {
    e.state = 'ready'
    e.at = now
    e.why = why
    if (e.liftedAt === null || e.liftedAt === undefined) e.liftedAt = now
  }

  // ---- new entries ---------------------------------------------------------------------------
  function newEntry(s: SessionFacts, block: Block, at: number, rearms: number, now: number): Entry | null {
    const e: Entry = {
      sid: s.id,
      providerId: s.providerId,
      since: at,
      kind: block.kind,
      text: block.text,
      resetsAt: block.resetsAt,
      state: 'off',
      at: block.resetsAt,
      by: 'hypernova',
      why: null,
      rearms,
      createdAt: now,
      noticed: false,
      noticeAt: 0,
      firedAt: null,
      liftedAt: null,
    }
    if (host.isSubscription(s.providerId)) {
      if (block.kind !== 'limit' && block.kind !== 'model') return null
      if (!host.isSdkSession(s.id)) {
        e.by = 'claude'
        if (block.autoResumeAt !== null && block.autoResumeAt !== undefined) {
          e.state = 'armed'
          e.at = block.autoResumeAt
          e.noticed = true
          e.noticeAt = at
          return e
        }
        if (block.resetsAt !== null && block.resetsAt - now > DAY_WINDOW) e.why = 'far'
        else if (claudeSettingOff()) e.why = 'setting'
        return e
      }
      if (block.kind === 'model') {
        e.why = 'no_reset'
        return e
      }
      if (claudeSettingOff()) {
        e.why = 'setting'
        return e
      }
      if (rearms > MAX_REARMS) {
        e.why = 'repeated'
        return e
      }
      armByDaemon(e, now)
      return e
    }
    if (block.kind !== 'provider') return null
    const trouble = host.providerTrouble(s.providerId)
    if (trouble && trouble.state === 'limited') {
      const reset = trouble.resetsAt ?? block.resetsAt
      e.resetsAt = reset
      if (!deliverable(s)) {
        e.at = reset
        return e
      }
      if (rearms > MAX_REARMS) {
        e.at = reset
        e.why = 'repeated'
        return e
      }
      armByDaemon(e, now)
      return e
    }
    if (trouble && trouble.state === 'down') {
      e.at = null
      e.why = 'no_reset'
      return e
    }
    e.state = 'hidden'
    e.at = null
    return e
  }

  function loginEntry(s: SessionFacts, block: Block, at: number, prev: Entry | undefined, now: number): Entry | null {
    if (!host.isSubscription(s.providerId)) return null
    const acct = host.account()
    if (acct.state !== 'logged_out') return null
    if (acct.since !== null && acct.since !== undefined && at < acct.since - BEFORE_SIGNOUT) return null
    const flipping =
      !!prev &&
      prev.login === true &&
      prev.firedAt !== null &&
      prev.firedAt !== undefined &&
      at >= prev.firedAt - 1000 &&
      now - prev.firedAt < AGAIN_WINDOW
    return {
      sid: s.id,
      providerId: s.providerId,
      since: at,
      kind: 'logged_out',
      text: block.text,
      resetsAt: null,
      state: 'hidden',
      at: null,
      by: 'hypernova',
      why: flipping ? 'repeated' : null,
      rearms: 0,
      createdAt: now,
      noticed: false,
      noticeAt: 0,
      firedAt: flipping && prev ? prev.firedAt : null,
      liftedAt: null,
      login: true,
    }
  }

  // ---- lifting and the sign-in pass ----------------------------------------------------------
  function lift(e: Entry, now: number): void {
    e.liftedAt = now
    if (e.state !== 'armed') {
      e.state = 'ready'
      e.at = now
      if (e.kind === 'provider') e.why = 'back'
      else if (e.why !== 'cancelled' && e.why !== 'repeated' && e.why !== 'exited') e.why = null
    }
    host.log('resume', short(e.sid), 'lifted', e.state)
    changed(e)
  }

  function signInPass(now: number): void {
    const acct = host.account()
    if (acct.state !== 'ok' && acct.state !== 'limited') return
    const underLimit = acct.state === 'limited' && acct.limit !== null && acct.limit !== undefined && !acct.limit.usingCredits
    const waiting = [...entries.values()].filter((e) => e.login === true && e.state === 'hidden').sort((a, b) => a.since - b.since)
    let armedBefore = 0
    for (const e of waiting) {
      if (entries.get(e.sid) !== e) continue
      const s = host.session(e.sid)
      if (!s) continue
      if (busy(s) || s.state === 'ended' || host.jobStopped(e.sid) || wroteSince(e.sid, e.since)) {
        remove(e.sid)
        continue
      }
      if (underLimit) {
        const reset = acct.limit?.resetsAt ?? null
        if (reset !== null && reset - now > DAY_WINDOW && e.why === null) {
          e.why = 'far'
          save()
        }
        continue
      }
      if (!host.loginContinue() || e.why !== null) {
        e.state = 'ready'
        e.at = now
        e.liftedAt = now
        host.log('resume', short(e.sid), 'signed in', 'ready')
        changed(e)
      } else {
        e.state = 'armed'
        e.at = now + LOGIN_FIRST + armedBefore * LOGIN_SPACING
        e.liftedAt = now
        armedBefore += 1
        host.log('resume', short(e.sid), 'signed in', 'armed', Math.round((e.at - now) / SEC))
        changed(e)
      }
    }
  }

  // ---- views ---------------------------------------------------------------------------------
  function viewOf(e: Entry, s: SessionFacts, now: number): ResumeView | null {
    if (e.state === 'hidden' || e.state === 'fired') return null
    if (e.by === 'claude' && !e.noticed && now - e.createdAt < NOTICE_WAIT) return null
    const hasTerm = hasSharedTerminal(s)
    const canCancel = e.state === 'armed' && (e.by === 'hypernova' || hasTerm)
    let canArm = false
    if (e.state === 'off') {
      if (e.by === 'claude') canArm = hasTerm && e.why !== 'far'
      else if (e.why === 'exited') canArm = true
      else {
        const reset = currentReset(e)
        canArm = deliverable(s) && reset !== null && reset !== undefined && reset - now <= DAY_WINDOW && e.why !== 'no_reset'
      }
    }
    return { state: e.state, at: e.at ?? null, by: e.by, canCancel, canArm, why: e.why ?? null }
  }

  // ---- fire ----------------------------------------------------------------------------------
  async function fire(e: Entry, s: SessionFacts, now: number): Promise<void> {
    if (e.login === true) {
      const acct = host.account()
      const fine = acct.state === 'ok' || (acct.state === 'limited' && acct.limit?.usingCredits === true)
      if (!fine) {
        e.state = 'hidden'
        e.at = null
        e.liftedAt = null
        changed(e)
        return
      }
      if (wroteSince(e.sid, e.since)) {
        remove(e.sid)
        return
      }
      if (!host.loginContinue()) {
        e.state = 'ready'
        e.at = now
        e.liftedAt = now
        changed(e)
        return
      }
    }
    if (e.at !== null && e.at !== undefined && now - e.at > LATE) {
      makeReady(e, now, 'slept')
      changed(e)
      return
    }
    const subscription = host.isSubscription(e.providerId)
    if (subscription) {
      const acct = host.account()
      const lim = acct.limit
      if (acct.state === 'limited' && lim && lim.resetsAt !== null && lim.resetsAt > now + 5000 && !lim.usingCredits) {
        e.at = jitterAfter(lim.resetsAt, true)
        changed(e)
        return
      }
    } else {
      const t = host.providerTrouble(e.providerId)
      if (t && t.state === 'limited') {
        if (t.resetsAt !== null && t.resetsAt > now + 1000) {
          e.at = jitterAfter(t.resetsAt, false)
          changed(e)
          return
        }
      } else if (t) {
        if (t.state === 'down') {
          e.state = 'off'
          e.why = 'no_reset'
        } else {
          e.state = 'hidden'
          e.why = null
        }
        e.at = null
        changed(e)
        return
      }
    }
    if (host.hasOpenApproval(e.sid) || (s.menu !== null && s.menu !== undefined) || s.state === 'needs_you') {
      e.at = now + RETRY_MS
      changed(e)
      return
    }
    const words = e.login === true ? host.words.afterLogin : subscription ? host.words.afterSubscription : host.words.afterProvider
    const outcome = await host.deliver(s, words)
    if (entries.get(e.sid) !== e) return // replaced or gone while it was being delivered
    switch (outcome) {
      case 'later':
        e.at = now + RETRY_MS
        break
      case 'owner_text':
        makeReady(e, now, 'dropped')
        break
      case 'nowhere':
        makeReady(e, now, e.why ?? null)
        break
      case 'sent':
        host.log('resume', short(e.sid), 'carried on', e.by)
        e.state = 'fired'
        e.firedAt = now
        break
      default:
        e.at = now + RETRY_MS
    }
    changed(e)
  }

  // ---- the pass ------------------------------------------------------------------------------
  async function checkEntry(e: Entry, now: number): Promise<void> {
    const s = host.session(e.sid)
    if (!s) {
      if (now - Math.max(e.createdAt, e.liftedAt ?? 0) > READY_LIFE) remove(e.sid)
      return
    }
    if (s.providerId !== e.providerId) {
      remove(e.sid)
      return
    }
    if (e.state === 'fired') {
      if (e.firedAt !== null && e.firedAt !== undefined && now - e.firedAt > AGAIN_WINDOW) remove(e.sid)
      return
    }
    if (e.state === 'ready') {
      if ((e.at !== null && e.at !== undefined && now - e.at > READY_LIFE) || busy(s)) remove(e.sid)
      return
    }
    if (e.login === true) {
      if (s.state === 'ended' || host.jobStopped(e.sid)) {
        remove(e.sid)
        return
      }
      if (e.state === 'hidden') return
    }
    if (busy(s) && now - e.createdAt > NOTICE_WAIT) {
      remove(e.sid)
      return
    }
    if (s.state === 'ended') {
      if (e.by === 'claude' && e.state === 'armed') {
        e.state = 'off'
        e.by = 'hypernova'
        e.why = 'exited'
        changed(e)
      } else if (e.by === 'hypernova' && (e.state === 'armed' || e.why === 'exited')) {
        // it can carry on in a new terminal
      } else {
        remove(e.sid)
        return
      }
    }
    if (e.kind === 'provider' && e.by === 'hypernova') {
      const t = host.providerTrouble(e.providerId)
      if (t && (t.state === 'no_credit' || t.state === 'bad_key') && e.state !== 'hidden') {
        e.state = 'hidden'
        e.at = null
        e.why = null
        changed(e)
      } else if (e.state === 'armed' && t && t.state === 'limited' && t.resetsAt !== null && (e.at === null || t.resetsAt > e.at)) {
        armByDaemon(e, now)
        changed(e)
      }
    }
    if (s.blocked === null && (e.state === 'off' || e.state === 'hidden') && now - e.createdAt > NOTICE_WAIT) {
      lift(e, now)
    }
    if (e.state === 'armed' && e.at !== null && e.at !== undefined && now >= e.at) {
      if (e.by === 'hypernova') await fire(e, s, now)
      else if (now - e.at > LATE && s.state !== 'working') {
        makeReady(e, now, 'slept')
        changed(e)
      }
    }
  }

  async function check(): Promise<void> {
    if (running) return
    running = true
    try {
      const now = host.now()
      signInPass(now)
      for (const e of [...entries.values()]) {
        if (entries.get(e.sid) !== e) continue
        await checkEntry(e, now)
      }
      for (const e of entries.values()) {
        const age = now - e.createdAt
        if (e.by === 'claude' && !e.noticed && age >= NOTICE_WAIT && age <= 25 * SEC) host.publish(e.sid)
      }
    } finally {
      running = false
      replan(true)
    }
  }

  // ---- events --------------------------------------------------------------------------------
  function onBlockChange(sid: string, block: Block | null, at: number): void {
    const s = host.session(sid)
    if (!s) return
    const e = entries.get(sid)
    const now = host.now()
    if (block) {
      if (block.kind === 'logged_out') {
        if (e && e.login === true && e.since === at && e.state !== 'fired') return
        const le = loginEntry(s, block, at, e, now)
        if (le) {
          host.log('resume', short(sid), 'following signed-out session')
          changed(le)
        } else if (e) remove(sid)
        return
      }
      if (!limitLike(block.kind)) {
        if (e) remove(sid)
        return
      }
      if (e && e.since === at && e.state !== 'fired') {
        if (block.resetsAt !== e.resetsAt) {
          e.resetsAt = block.resetsAt
          if (e.by === 'hypernova' && (e.state === 'armed' || e.why === 'no_reset')) armByDaemon(e, now)
          changed(e)
        }
        return
      }
      const again =
        !!e &&
        e.state === 'fired' &&
        e.firedAt !== null &&
        e.firedAt !== undefined &&
        at >= e.firedAt - 1000 &&
        now - e.firedAt < AGAIN_WINDOW
      const rearms = again && e && e.login !== true ? e.rearms + 1 : 0
      const ne = newEntry(s, block, at, rearms, now)
      if (!ne) {
        if (e) remove(sid)
        return
      }
      if (ne.state === 'armed' && ne.at !== null) {
        host.log('resume', short(sid), 'armed', ne.by, Math.round((ne.at - now) / SEC))
      }
      changed(ne)
      return
    }
    if (!e || e.state === 'fired' || e.state === 'ready') return
    if (e.login === true && e.state === 'hidden') {
      signInPass(now)
      return
    }
    if (busy(s)) {
      remove(sid)
      return
    }
    lift(e, now)
  }

  function onReply(sid: string, at: number): void {
    const e = entries.get(sid)
    if (e && at > e.since) remove(sid)
  }

  function onNotice(sid: string, n: LimitNotice, at: number): void {
    const e = entries.get(sid)
    const now = host.now()
    if (e && (e.login === true || at < e.since - BEFORE_SIGNOUT)) return
    if (!e) {
      if (n.kind !== 'ready') return
      if (now - at > READY_LIFE) return
      const s = host.session(sid)
      if (!s || s.state === 'working') return
      if (lastUserAfter(sid, at)) return
      changed({
        sid,
        providerId: s.providerId,
        since: at,
        kind: 'limit',
        text: n.text,
        resetsAt: null,
        state: 'ready',
        at,
        by: 'claude',
        why: n.why,
        rearms: 0,
        createdAt: now,
        noticed: true,
        noticeAt: at,
        firedAt: null,
        liftedAt: at,
      })
      return
    }
    if (at < e.noticeAt) return
    e.noticed = true
    e.noticeAt = at
    switch (n.kind) {
      case 'reset':
        remove(sid)
        return
      case 'armed':
        e.state = 'armed'
        e.by = 'claude'
        e.at = n.autoResumeAt ?? e.resetsAt
        e.why = null
        break
      case 'cancelled':
        e.state = e.liftedAt !== null && e.liftedAt !== undefined ? 'ready' : 'off'
        e.by = 'claude'
        e.at = e.liftedAt ?? e.resetsAt
        e.why = 'cancelled'
        break
      case 'off':
        e.state = 'off'
        e.at = e.resetsAt
        e.why = n.why
        e.by = n.why === 'exited' ? 'hypernova' : 'claude'
        break
      case 'ready':
        e.state = 'ready'
        e.by = 'claude'
        e.at = at
        e.why = n.why
        if (e.liftedAt === null || e.liftedAt === undefined) e.liftedAt = at
        break
    }
    changed(e)
  }

  // ---- clients -------------------------------------------------------------------------------
  function resumeFor(sid: string): ResumeView | null {
    const e = entries.get(sid)
    const s = host.session(sid)
    if (!e || !s) return null
    return viewOf(e, s, host.now())
  }

  function blockForClients(session: SessionFacts): Block | null {
    const b = session.blocked
    const e = entries.get(session.id)
    if (!e) {
      if (!b) return null
      return limitLike(b.kind) ? { ...b, resume: null } : b
    }
    const view = viewOf(e, session, host.now())
    if (b) {
      if (!limitLike(b.kind)) return b
      const autoResumeAt =
        view && view.state === 'armed' ? view.at : e.by === 'claude' && !e.noticed ? (b.autoResumeAt ?? null) : null
      return { ...b, resume: view, autoResumeAt }
    }
    if (!view || (view.state !== 'armed' && view.state !== 'ready')) return null
    if (e.login === true) {
      if (view.state !== 'ready') return null
      return { kind: 'signed_in', text: e.text, resetsAt: null, autoResumeAt: null, resume: view }
    }
    return {
      kind: e.kind,
      text: e.text,
      resetsAt: e.resetsAt,
      autoResumeAt: view.state === 'armed' ? view.at : null,
      resume: view,
    }
  }

  // ---- the switch ----------------------------------------------------------------------------
  function refusalFor(code: string, pending?: string): ResumeRefusal {
    switch (code) {
      case 'working':
        return new ResumeRefusal(409, 'not_limited', MSG.workingAgain)
      case 'waiting':
        return new ResumeRefusal(409, 'waiting', MSG.menuOpen)
      case 'typing':
        return pending !== undefined && pending !== ''
          ? new ResumeRefusal(409, 'typing', MSG.typing, { pending })
          : new ResumeRefusal(409, 'typing', MSG.typing)
      case 'not_available':
        return new ResumeRefusal(409, 'not_available', MSG.notOffered)
      case 'terminal_busy':
        return new ResumeRefusal(409, 'terminal_busy', MSG.terminalBusy)
      default:
        return new ResumeRefusal(409, 'not_confirmed', MSG.notConfirmed)
    }
  }

  async function setAutoContinue(sid: string, on: boolean, term?: TerminalPort): Promise<void> {
    const s = host.session(sid)
    if (!s) throw new ResumeRefusal(404, 'no_session', MSG.noSession)
    const e = entries.get(sid)
    const now = host.now()
    const view = e ? viewOf(e, s, now) : null
    if (!e || !view || view.state === 'ready') throw new ResumeRefusal(409, 'not_limited', MSG.notLimited)
    const armed = view.state === 'armed'
    if (on === armed) return
    if (on && !view.canArm) throw new ResumeRefusal(409, 'not_available', MSG.notAvailableOn)
    if (!on && !view.canCancel) {
      throw new ResumeRefusal(409, 'not_available', `This can only be stopped in the terminal on the ${host.machineWord}.`)
    }

    if (e.by === 'hypernova') {
      if (on) {
        e.rearms = 0
        if (e.why === 'exited' && (e.resetsAt === null || e.resetsAt === undefined)) e.resetsAt = now
        armByDaemon(e, now)
      } else {
        e.state = 'off'
        e.at = currentReset(e)
        e.why = 'cancelled'
      }
      host.log('resume', short(sid), on ? 'on' : 'off', 'by', 'hypernova', e.state)
      changed(e)
      return
    }

    const termId = terminalIdOf(s)
    if (!termId) throw new ResumeRefusal(409, 'no_terminal', MSG.noTerminal)
    if (busy(s)) throw new ResumeRefusal(409, 'not_limited', MSG.workingAgain)
    if (host.hasOpenApproval(sid)) throw new ResumeRefusal(409, 'needs_answer', MSG.needsAnswer)
    if (switching.has(sid)) throw new ResumeRefusal(409, 'waiting', MSG.beingChanged)
    switching.add(sid)
    try {
      const startNoticeAt = e.noticeAt
      const confirmed = (): boolean => {
        const cur = entries.get(sid)
        if (!cur || cur.noticeAt <= startNoticeAt) return false
        return on ? cur.state === 'armed' : cur.state !== 'armed'
      }
      const port = term ?? host.terminal(termId)
      const result = await operateClaudeSwitch(port, host.readers, on, confirmed)
      host.log('resume', short(sid), 'switch', on ? 'on' : 'off', result.ok ? 'ok' : result.code)
      if (!result.ok) throw refusalFor(result.code, result.pending)
      const cur = entries.get(sid)
      if (!cur) return
      if (on && cur.state !== 'armed') {
        const when = result.time ? host.parseClockPhrase(result.time, host.now()) : null
        cur.state = 'armed'
        cur.at = when ?? cur.resetsAt
        cur.why = null
        cur.noticed = true
        changed(cur)
      } else if (!on && cur.state === 'armed') {
        cur.state = 'off'
        cur.why = 'cancelled'
        cur.at = cur.resetsAt
        cur.noticed = true
        changed(cur)
      }
    } finally {
      switching.delete(sid)
    }
  }

  // ---- the rest ------------------------------------------------------------------------------
  function setLoginContinue(on: boolean): void {
    if (host.loginContinue() === on) return
    host.storeLoginContinue(on)
    host.log('resume', 'login continue', on ? 'on' : 'off')
  }

  function continueWords(sid: string): string {
    return entries.get(sid)?.login === true ? host.words.manualAfterLogin : host.words.manual
  }

  function forgetAll(): void {
    const sids = [...entries.keys()]
    if (sids.length === 0) return
    entries.clear()
    save()
    for (const sid of sids) host.publish(sid)
    replan()
  }

  function start(): void {
    started = true
    replan()
  }

  return {
    start,
    onBlockChange,
    onReply,
    onNotice,
    blockForClients,
    check,
    setAutoContinue,
    setLoginContinue,
    continueWords,
    resumeFor,
    forgetAll,
  }
}
