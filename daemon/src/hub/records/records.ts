// The records piece: one record per session, the connected clients, and what phones see of a record.
// It starts no process and reads no file; everything it knows comes through its host.

import type {
  Blocked, Blocker, Client, Ev, LimitNotice, Rec, Records, RecordsHost, ResumeHooks, Session,
  SessionState, TurnNow, TurnStep,
} from './contract.ts'

export type * from './contract.ts'

/** What the module keeps of a session beside its record: never part of a view. */
type Priv = {
  // The turn clock
  waitedMs: number                 // stops for the person's answer ended this turn
  waitingSince: number | null      // the stop going on, when one is
  live: number                     // the latest live token reading this turn (screen or Codex), 0: none
  lastScreenAt: number | null      // when the last screen reading was accepted
  threadStart: number | null       // Codex: the thread's output count when this turn began
  toolStarts: Map<string, number>  // toolUseId → when its PreToolUse hook said it started
  lastOutAt: number | null         // when the record last went out of a turn (null: never since it was made)
  // Model and effort
  transcriptModel: string | null   // the last model the transcript said
  statusModel: string | null       // the last model the status line said
  effortSetAt: number | null       // when a phone last set the effort
  // What stops Claude
  blockedAt: number | null         // when the block the record shows began
  txBlocker: string                // the last transcript blocker applied, as JSON ('null': none)
}

function freshPriv(): Priv {
  return {
    waitedMs: 0, waitingSince: null, live: 0, lastScreenAt: null, threadStart: null, toolStarts: new Map(), lastOutAt: null,
    transcriptModel: null, statusModel: null, effortSetAt: null, blockedAt: null, txBlocker: 'null',
  }
}

const inTurn = (s: SessionState | undefined): boolean => s === 'starting' || s === 'working' || s === 'needs_you'

/** How far back a tool event may be before the turn's start and still be this turn's (ms). */
const STEP_SLACK_MS = 5000
/** How far back the transcript's turn start may be before turnStartedAt and still be this turn's (ms). */
const TURN_AT_SLACK_MS = 2000
/** How many of the newest events are looked through for the step. */
const STEP_EVENTS = 400
/** A screen reading is taken at most this often (ms). */
const SCREEN_EVERY_MS = 5000
/** A screen's seconds this far above the turn's own are a reading from before the turn changed. */
const SCREEN_SECONDS_SLACK = 3
/** A block this recent on a working session means it was stopped just now (ms). */
const STOPPED_JUST_NOW_MS = 120_000

const isStr = (v: unknown): v is string => typeof v === 'string'
const same = (a: unknown, b: unknown): boolean => JSON.stringify(a ?? null) === JSON.stringify(b ?? null)

export function openRecords(host: RecordsHost): Records {
  const clients = new Set<Client>()
  const taps: Array<(msg: object) => void> = []
  const recs = new Map<string, Rec>()
  const privs = new Map<string, Priv>()
  let quiet = 0
  const defaultHooks: ResumeHooks = {
    blocked() {},
    replied() {},
    noticed() {},
    view: (s) => s.blocked,
  }
  let hooks: ResumeHooks = defaultHooks

  const priv = (id: string): Priv => {
    let p = privs.get(id)
    if (!p) { p = freshPriv(); privs.set(id, p) }
    return p
  }

  // ── Clients ─────────────────────────────────────────────────────────────────────────────────

  function broadcast(msg: object): void {
    for (const f of [...taps]) {
      try { f(msg) } catch (error) { host.log('broadcast tap failed', error) }
    }
    const s = JSON.stringify(msg)
    for (const c of [...clients]) {
      try { c.send(s) } catch { /* a dead feed: skipped */ }
    }
  }

  // ── Records ─────────────────────────────────────────────────────────────────────────────────

  function transcriptPathFor(cwd: string, id: string): string {
    return `${host.claudeDir()}/projects/${host.projectSlug(cwd)}/${id}.jsonl`
  }

  function inForeignTerminal(r: Rec): boolean {
    return r.origin === 'terminal' && r.state !== 'ended' && r.pid != null && r.term == null &&
      host.agentJobOf(r.id) == null && r.agent !== 'codex' && !host.isSdk(r.id)
  }

  function newRec(id: string, patch: Partial<Rec>): Rec {
    const m = host.managed(id)
    const now = Date.now()
    let title = m?.title
    if (title == null) {
      const from = host.clearedFrom(id)
      title = from != null ? recs.get(from)?.title : undefined
    }
    const cwd = patch.cwd ?? host.home()
    return {
      id,
      title: title ?? 'New session',
      cwd,
      projectName: host.projectNameOf(cwd),
      origin: m ? 'hypernova' : 'terminal',
      state: 'idle',
      providerId: m?.providerId ?? 'anthropic',
      model: m?.model ?? null,
      effort: m?.effort ?? null,
      permissionMode: m?.permissionMode ?? 'default',
      bypassAvailable: !!m && m.engine !== 'term' && !host.bypassBlockedByRoot(),
      createdAt: m?.createdAt ?? now,
      lastActivityAt: now,
      lastText: null,
      activity: null,
      todo: null,
      pendingApprovalIds: [],
      stoppedForAway: false,
      contextPct: null,
      costUsd: null,
      queue: [],
      queued: 0,
      term: null,
      menu: null,
      agentsRunning: 0,
      blocked: null,
      transcriptPath: transcriptPathFor(cwd, id),
      parse: null,
      pid: null,
    }
  }

  /** Claude's last words: the newest finished assistant text after the newest user event. */
  function lastWords(r: Rec): string | null {
    const evs = r.parse?.events
    if (!evs) return null
    for (let i = evs.length - 1; i >= 0; i--) {
      const e = evs[i]!
      if (e.kind === 'user') return null
      if (e.kind === 'assistant' && !e.streaming && isStr(e.text) && e.text.trim() !== '') return e.text
    }
    return null
  }

  function questionText(r: Rec, approvals: string[]): string | undefined {
    if (approvals.length > 0 || r.menu?.permission) return undefined
    const q = r.question
    if (!isStr(q) || q === '' || /^login required\b/i.test(q)) return undefined
    const words = lastWords(r)
    const a = words != null ? host.questionWords(words) : null
    if (a != null) return a
    if (r.lastText != null && !r.lastText.endsWith('…')) {
      const b = host.questionWords(r.lastText)
      if (b != null) return b
    }
    return q
  }

  function view(r: Rec): Session {
    const id = r.id
    const approvals = host.pendingApprovalIds(id)
    const folder = host.folderView(r.cwd)
    const link = host.switchLink(id)
    const job = host.agentJobOf(id)
    const died = host.jobDied(id)
    const held = host.heldView(id)
    const s: Session = {
      id,
      title: r.title,
      cwd: r.cwd,
      projectName: r.projectName,
      origin: r.origin,
      state: r.state,
      providerId: r.providerId,
      model: r.model,
      effort: r.effort,
      permissionMode: r.permissionMode,
      bypassAvailable: r.bypassAvailable || r.permissionMode === 'bypassPermissions',
      createdAt: r.createdAt,
      lastActivityAt: r.lastActivityAt,
      turnStartedAt: r.turnStartedAt ?? null,
      turn: r.turn,
      lastText: r.lastText,
      activity: r.activity,
      todo: r.todo ?? null,
      pendingApprovalIds: approvals,
      questionText: questionText(r, approvals),
      stoppedForAway: r.stoppedForAway,
      contextPct: r.contextPct,
      costUsd: r.costUsd,
      queue: r.queue,
      queued: r.queued,
      term: r.term,
      menu: r.menu,
      loginScreen: r.loginScreen,
      agentsRunning: r.agentsRunning,
      shellsRunning: r.shellsRunning,
      monitorsRunning: r.monitorsRunning,
      blocked: r.blocked,
      endedBy: r.state === 'ended' && !host.isDeleted(id) && host.cutByRestart(id) ? 'mac_restart' : null,
      browsable: folder.browsable,
      outsideProjects: folder.outsideProjects,
      agent: r.agent,
      switchedFrom: link.from,
      switchedTo: link.to,
      agentJob: job ?? undefined,
      agentRunning: job != null ? r.pid != null : undefined,
      agentOutdated: r.agentOutdated,
      died: died ? { reason: died.reason } : undefined,
      blockedCalls: host.blockedCount(id),
      question: r.question,
      held: held.held,
      queueEdit: r.term?.unqueue === true || job != null || host.isSdk(id) || r.agent === 'codex' ? true : undefined,
      removeLeavesOpen: inForeignTerminal(r) ? true : undefined,
      verb: isStr(r.verb) && r.verb.trim() !== '' ? r.verb : undefined,
    }
    // Optional fields the record doesn't have are absent, not undefined keys.
    const o = s as Record<string, unknown>
    for (const k of Object.keys(o)) if (o[k] === undefined) delete o[k]
    s.blocked = hooks.view(s)
    return s
  }

  function heldRec(id: string): Rec | undefined {
    return recs.get(id)
  }

  // ── The turn ────────────────────────────────────────────────────────────────────────────────

  function stepOf(r: Rec, p: Priv): TurnStep | null {
    const evs = r.parse?.events ?? []
    const since = (r.turnStartedAt ?? 0) - STEP_SLACK_MS
    const noted = p.toolStarts.size > 0
    let best: { ev: Ev; began: number } | null = null
    let running = 0
    const stop = Math.max(0, evs.length - STEP_EVENTS)
    for (let i = evs.length - 1; i >= stop; i--) {
      const e = evs[i]!
      if (e.kind !== 'tool' || e.status !== 'running' || !(e.ts >= since)) continue
      const name = toolName(e)
      const useId = isStr(e.toolUseId) ? e.toolUseId : e.id
      if (host.isLauncher(name) && host.launchedInBackground(r.id, useId)) continue
      let began: number
      if (!noted) began = e.ts
      else {
        const at = p.toolStarts.get(useId)
        if (at == null) continue
        began = at
      }
      if (isStr(commandOf(e))) running++
      if (!best || began > best.began) best = { ev: e, began }
    }
    if (!best) return null
    const cmd = commandOf(best.ev)
    return {
      tool: toolName(best.ev),
      command: isStr(cmd) && cmd.trim() !== '' ? host.maskSecrets(cmd) : null,
      startedAt: best.began,
      running,
    }
  }

  function turnNow(r: Rec, p: Priv): TurnNow {
    const start = r.turnStartedAt ?? 0
    const parse = r.parse
    const fromTranscript = parse && parse.turnAt >= start - TURN_AT_SLACK_MS ? host.turnOutput(parse) : 0
    const tokens = Math.max(fromTranscript || 0, p.live || 0)
    return {
      waitedMs: p.waitedMs,
      waitingSince: p.waitingSince,
      tokens: tokens === 0 ? null : tokens,
      step: stepOf(r, p),
    }
  }

  function resetTurnCounts(p: Priv): void {
    p.waitedMs = 0
    p.waitingSince = null
    p.live = 0
    p.lastScreenAt = null
    p.threadStart = null
  }

  /** The turn clock, when a patch has a state. */
  function clock(r: Rec, p: Priv, was: SessionState, patch: Partial<Rec>): void {
    const now = Date.now()
    const wasIn = inTurn(was)
    if (!inTurn(r.state)) {
      if (wasIn) {
        p.lastOutAt = now
        // Change 2: the working word belongs to the turn, unless this very patch names it.
        if (!('verb' in patch)) delete r.verb
      }
      r.turnStartedAt = null
      resetTurnCounts(p)
      delete r.turn
      p.toolStarts.clear()
      return
    }
    if (patch.turnStartedAt != null) {
      // Change 1: coming into a turn, a stamp no later than when the last turn ended is that turn's start, not this one's.
      const stale = !wasIn && p.lastOutAt != null && patch.turnStartedAt <= p.lastOutAt
      r.turnStartedAt = stale ? now : patch.turnStartedAt
    }
    else if (!(wasIn && r.turnStartedAt != null)) r.turnStartedAt = now
    if (!wasIn) resetTurnCounts(p)
    if (r.state === 'needs_you') {
      if (p.waitingSince == null) p.waitingSince = now
    } else if (p.waitingSince != null) {
      p.waitedMs += now - p.waitingSince
      p.waitingSince = null
    }
    r.turn = turnNow(r, p)
  }

  function refreshTurn(r: Rec): void {
    if (heldRec(r.id) !== r || !inTurn(r.state)) return
    const t = turnNow(r, priv(r.id))
    if (!same(t, r.turn)) upsertSession(r.id, { turn: t })
  }

  // ── upsertSession ───────────────────────────────────────────────────────────────────────────

  function upsertSession(id: string, patchIn: Partial<Rec>): Rec {
    let r = recs.get(id)
    const isNew = !r
    let held = true
    let before: string | null = null
    let p: Priv
    if (r) {
      if (quiet === 0) before = JSON.stringify(view(r))
      p = priv(id)
    } else {
      r = newRec(id, patchIn)
      if (host.isReplaced(id)) {
        held = false
        p = freshPriv()           // scratch: an unheld record keeps nothing beside it
      } else {
        // Kept: starts or an effort a phone set that were noted just before the record was made.
        p = priv(id)
        recs.set(id, r)
      }
    }
    // 1. Taken off Home: whatever comes in late, it stays ended.
    let patch = patchIn
    if (host.isDeleted(id) && patch.state !== 'ended') patch = { ...patch, state: 'ended', activity: null }
    const was = r.state
    // 2. The patch, as given (undefined included).
    const o = r as unknown as Record<string, unknown>
    for (const k of Object.keys(patch)) {
      if (k === 'id') continue
      o[k] = (patch as Record<string, unknown>)[k]
    }
    // 3. Debug.
    if (held && quiet === 0) {
      if (isNew) host.dbg('session', 'new', { session: id, origin: r.origin, state: r.state })
      else if (was !== r.state) host.dbg('session', 'state', { session: id, from: was, to: r.state })
    }
    // 4. The turn clock, and who hears of it.
    if (patch.state !== undefined) {
      clock(r, p, was, patch)
      if (held) {
        if (r.state !== 'ended') host.runsAgain(id)
        else host.sessionEnded(id)
      }
    }
    // 5. A new cwd.
    if (patch.cwd !== undefined) {
      r.projectName = host.projectNameOf(r.cwd)
      if (patch.transcriptPath === undefined) r.transcriptPath = transcriptPathFor(r.cwd, id)
    }
    // 6. The view, when it changed.
    if (held && quiet === 0) {
      const v = view(r)
      if (isNew || JSON.stringify(v) !== before) broadcast({ t: 'session', session: v })
    }
    return r
  }

  function quietly<T>(f: () => T): T {
    quiet++
    try { return f() } finally { quiet-- }
  }

  function removeRecord(id: string, replacedBy?: string): boolean {
    if (!recs.has(id)) return false
    recs.delete(id)
    privs.delete(id)
    host.dbg('session', 'removed', { session: id, replacedBy: replacedBy ?? null })
    broadcast(replacedBy !== undefined ? { t: 'session.removed', id, replacedBy } : { t: 'session.removed', id })
    return true
  }

  function setState(id: string, state: SessionState, activity?: string | null): void {
    const r = recs.get(id)
    if (!r) return
    // A permission dialog on screen keeps "needs you": another call doesn't hide it.
    if (r.state === 'needs_you' && r.menu?.permission && state === 'working') return
    const patch: Partial<Rec> = { state, lastActivityAt: Date.now() }
    if (activity !== undefined) patch.activity = activity
    if (state === 'idle' || state === 'ended') patch.activity = null
    upsertSession(id, patch)
  }

  // ── What stops Claude ───────────────────────────────────────────────────────────────────────

  function setBlocked(id: string, b: Blocked | null, at: number = Date.now()): void {
    const r = recs.get(id)
    if (!r) return
    const p = priv(id)
    const show = b != null && host.stillBlocks(b, r.providerId, at) ? b : null
    p.blockedAt = show ? at : null
    const patch: Partial<Rec> = {}
    if (!same(show, r.blocked)) {
      patch.blocked = show
      hooks.blocked(id, show, at)
    }
    const now = Date.now()
    if (show && r.state === 'working' && now - at < STOPPED_JUST_NOW_MS) {
      patch.state = 'idle'
      patch.activity = null
      patch.lastActivityAt = now
    }
    if (Object.keys(patch).length > 0) upsertSession(id, patch)
  }

  function sessionHealthy(id: string, at: number, model: string): void {
    const r = recs.get(id)
    if (!r) return
    host.noteHealthy(r.providerId, at, model)
    hooks.replied(id, at)
    if (r.blocked) setBlocked(id, null)
  }

  function applyAccount(r: Rec): void {
    const parse = r.parse
    if (!parse) return
    const id = r.id
    const notes = parse.account.splice(0, parse.account.length)
    const kept: Array<{ notice: LimitNotice; at: number }> = []
    for (const n of notes) {
      switch (n.kind) {
        case 'blocker':
          host.noteBlocker(n.blocker, { at: n.at, sessionId: id, providerId: r.providerId })
          break
        case 'healthy': {
          host.noteHealthy(r.providerId, n.at, n.model)
          hooks.replied(id, n.at)
          const began = privs.get(id)?.blockedAt ?? 0
          if (r.blocked && began < n.at) setBlocked(id, null)
          break
        }
        case 'login':
          host.noteLogin(n.at)
          break
        case 'notice':
          host.noteLimitNotice(n.notice, n.at)
          kept.push({ notice: n.notice, at: n.at })
          break
      }
    }
    const tb = parse.blocker ?? null
    const key = JSON.stringify(tb)
    const p = priv(id)
    if (key !== p.txBlocker) {
      p.txBlocker = key
      setBlocked(id, tb ? tb.blocked : null, tb ? tb.at : Date.now())
    }
    for (const k of kept) hooks.noticed(id, k.notice, k.at)
  }

  // ── Model and effort ────────────────────────────────────────────────────────────────────────

  function sameModel(a: string | null | undefined, b: string | null | undefined): boolean {
    if (!isStr(a) || !isStr(b) || a === '' || b === '') return false
    const norm = (s: string) => s.toLowerCase().replace(/\[1m\]$/, '')
    return norm(a) === norm(b)
  }

  // ── The API ─────────────────────────────────────────────────────────────────────────────────

  return {
    addClient(c) {
      clients.add(c)
      return () => { clients.delete(c) }
    },
    tapBroadcast(f) { taps.push(f) },
    broadcast,
    clientCount: () => clients.size,
    phoneCount: () => [...clients].filter((c) => c.phone === true).length,
    resyncClients() {
      for (const c of [...clients]) c.resync?.()
    },

    transcriptPathFor,
    getSession: (id) => recs.get(id),
    listSessionRecs: () => [...recs.values()],
    listSessions: () => [...recs.values()].map(view).sort((a, b) => b.lastActivityAt - a.lastActivityAt),
    view,
    upsertSession,
    quietly,
    resend(id) {
      const r = recs.get(id)
      if (r) broadcast({ t: 'session', session: view(r) })
    },
    removeRecord,
    setState,
    isLiveTerminal(id) {
      const r = recs.get(id)
      return !!r && r.origin === 'terminal' && r.state !== 'ended' && r.pid != null
    },
    inForeignTerminal,
    projectsFromSessions() {
      const out = new Map<string, { lastActivityAt: number; count: number }>()
      for (const r of recs.values()) {
        const e = out.get(r.cwd)
        if (e) { e.count++; e.lastActivityAt = Math.max(e.lastActivityAt, r.lastActivityAt) }
        else out.set(r.cwd, { lastActivityAt: r.lastActivityAt, count: 1 })
      }
      return out
    },
    anythingWorking() {
      for (const r of recs.values()) {
        if (!host.isSubscription(r.providerId)) continue
        if (r.state === 'working' || host.backgroundRunning(r.id)) return true
      }
      return false
    },

    noteToolStart(id, toolUseId, at) {
      priv(id).toolStarts.set(toolUseId, at)
    },
    refreshTurn,
    refreshTodo(r) {
      if (!r.parse) return
      const todo = host.todoNow(r.parse.events)
      if (!same(todo, r.todo)) upsertSession(r.id, { todo })
    },
    noteScreenTokens(id, tokens, seconds = null) {
      const r = recs.get(id)
      if (!r || !inTurn(r.state)) return
      const p = priv(id)
      const now = Date.now()
      if (seconds != null) {
        const own = (now - (r.turnStartedAt ?? now) - p.waitedMs) / 1000
        if (seconds > own + SCREEN_SECONDS_SLACK) return
      }
      if (p.lastScreenAt != null && now - p.lastScreenAt < SCREEN_EVERY_MS) return
      p.live = tokens
      p.lastScreenAt = now
      refreshTurn(r)
    },
    noteThreadOutput(id, total, last) {
      const r = recs.get(id)
      if (!r || !inTurn(r.state) || !(total >= 0)) return
      const p = priv(id)
      if (p.threadStart == null) p.threadStart = last < 0 ? total : total - last
      p.live = total - p.threadStart
      refreshTurn(r)
    },

    sameModel,
    modelFromTranscript(r, model) {
      if (model == null) return null
      const p = priv(r.id)
      if (model === p.transcriptModel && r.model) return null
      p.transcriptModel = model
      return sameModel(model, r.model) ? null : model
    },
    noteStatusModel(id, model, at) {
      if (!isStr(model) || model.trim() === '') return
      const r = recs.get(id)
      if (!r) return
      const p = priv(id)
      const prev = p.statusModel
      p.statusModel = model
      if (prev === model || at < (r.parse?.modelAt ?? 0)) return
      if (model !== r.model && (!sameModel(model, r.model) || /\[1m\]$/i.test(model))) upsertSession(id, { model })
    },
    noteEffortSet(id, at = Date.now()) {
      priv(id).effortSetAt = at
    },
    noteStatusEffort(id, level, at) {
      if (!isStr(level) || !/^[a-z]{2,16}$/.test(level)) return
      const r = recs.get(id)
      if (!r || r.agent === 'codex' || r.effort === level) return
      const setAt = privs.get(id)?.effortSetAt
      if (setAt != null && at < setAt) return
      upsertSession(id, { effort: level })
    },

    applyAccount,
    setBlocked,
    reviewBlocked() {
      for (const r of [...recs.values()]) {
        if (!r.blocked) continue
        if (!host.stillBlocks(r.blocked, r.providerId, privs.get(r.id)?.blockedAt ?? 0)) setBlocked(r.id, null)
      }
    },
    blockSession(id, b: Blocker, at = Date.now()) {
      const r = recs.get(id)
      if (!r) return
      host.noteBlocker(b, { at, sessionId: id, providerId: r.providerId })
      if (b.kind != null) setBlocked(id, { kind: b.kind, text: b.text, resetsAt: b.resetsAt, autoResumeAt: null }, at)
    },
    sessionHealthy,
    resumeWith(h) { hooks = h },
  }
}

function toolName(e: Ev): string {
  if (isStr(e.name)) return e.name
  if (isStr(e.tool)) return e.tool
  return ''
}

function commandOf(e: Ev): unknown {
  const input = e.input
  return input != null && typeof input === 'object' ? (input as Record<string, unknown>).command : undefined
}
