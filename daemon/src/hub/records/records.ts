// The records piece: one record per session, the connected clients, and what phones see of a record.
// It starts no process and reads no file; everything it knows comes through its host.

import type {
  HoldUp, Obstacle, Subscriber, Post, CapAlert, ChatRecord, Records, RecordsHost, CarryOnHooks, Chat,
  ChatState, TurnNow, TurnStep,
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

const inTurn = (s: ChatState | undefined): boolean => s === 'launching' || s === 'busy' || s === 'your_turn'

/** A Blocker's kind as a session's `heldUp.cause` says it (the table's Session.blocked.kind and Session.kind rows). */
const CAUSE_WORDS: Record<string, string> = {
  limit: 'cap_hit', provider: 'backend', no_credit: 'credit_out', no_subscription: 'plan_absent', on_hold: 'paused_now',
  logged_out: 'signed_out', model: 'llm_capped', // Change 5
}
const causeOf = (kind: string): string => Object.hasOwn(CAUSE_WORDS, kind) ? CAUSE_WORDS[kind]! : kind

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
  const clients = new Set<Subscriber>()
  const taps: Array<(msg: object) => void> = []
  const recs = new Map<string, ChatRecord>()
  const privs = new Map<string, Priv>()
  let quiet = 0
  const defaultHooks: CarryOnHooks = {
    blocked() {},
    replied() {},
    noticed() {},
    view: (s) => s.heldUp,
  }
  let hooks: CarryOnHooks = defaultHooks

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

  function inForeignTerminal(r: ChatRecord): boolean {
    return r.startedIn === 'tty' && r.condition !== 'over' && r.pid != null && r.tty == null &&
      host.agentJobOf(r.ref) == null && r.engine !== 'codex' && !host.isSdk(r.ref)
  }

  function newRec(id: string, patch: Partial<ChatRecord>): ChatRecord {
    const m = host.managed(id)
    const now = Date.now()
    let title = m?.title
    if (title == null) {
      const from = host.clearedFrom(id)
      title = from != null ? recs.get(from)?.heading : undefined
    }
    const cwd = patch.workFolder ?? host.home()
    // Managed keeps its disk names (title, providerId, model…); the record takes the wire's.
    return {
      ref: id,
      heading: title ?? 'New session',
      workFolder: cwd,
      workspaceName: host.projectNameOf(cwd),
      startedIn: m ? 'this_app' : 'tty',
      condition: 'resting',
      backendRef: m?.providerId ?? 'anthropic',
      llm: m?.model ?? null,
      depth: m?.effort ?? null,
      askMode: m?.permissionMode ?? 'default',
      canSkipAsking: !!m && m.engine !== 'term' && !host.bypassBlockedByRoot(),
      madeTime: m?.createdAt ?? now,
      recentTime: now,
      latestWords: null,
      busyWith: null,
      todo: null,
      openPermitRefs: [],
      pausedAway: false,
      contextUsedPercent: null,
      dollars: null,
      upcoming: [],
      waitingCount: 0,
      tty: null,
      dialog: null,
      busyWorkerCount: 0,
      heldUp: null,
      transcriptPath: transcriptPathFor(cwd, id),
      parse: null,
      pid: null,
    }
  }

  /** Claude's last words: the newest finished assistant text after the newest user event. */
  function lastWords(r: ChatRecord): string | null {
    const evs = r.parse?.events
    if (!evs) return null
    for (let i = evs.length - 1; i >= 0; i--) {
      const e = evs[i]!
      if (e.kind === 'user') return null
      if (e.kind === 'assistant' && !e.streaming && isStr(e.text) && e.text.trim() !== '') return e.text
    }
    return null
  }

  function questionText(r: ChatRecord, approvals: string[]): string | undefined {
    if (approvals.length > 0 || r.dialog?.permission) return undefined
    const q = r.inquiry
    if (!isStr(q) || q === '' || /^login required\b/i.test(q)) return undefined
    const words = lastWords(r)
    const a = words != null ? host.questionWords(words) : null
    if (a != null) return a
    if (r.latestWords != null && !r.latestWords.endsWith('…')) {
      const b = host.questionWords(r.latestWords)
      if (b != null) return b
    }
    return q
  }

  function view(r: ChatRecord): Chat {
    const id = r.ref
    const approvals = host.pendingApprovalIds(id)
    const folder = host.folderView(r.workFolder)
    const link = host.switchLink(id)
    const job = host.agentJobOf(id)
    const died = host.jobDied(id)
    const held = host.heldView(id)
    // The host's answers keep their shapes; they take the wire's names here, as the view is made.
    const s: Chat = {
      ref: id,
      heading: r.heading,
      workFolder: r.workFolder,
      workspaceName: r.workspaceName,
      startedIn: r.startedIn,
      condition: r.condition,
      backendRef: r.backendRef,
      llm: r.llm,
      depth: r.depth,
      askMode: r.askMode,
      canSkipAsking: r.canSkipAsking || r.askMode === 'bypassPermissions',
      madeTime: r.madeTime,
      recentTime: r.recentTime,
      roundLaunchTime: r.roundLaunchTime ?? null,
      round: r.round,
      latestWords: r.latestWords,
      busyWith: r.busyWith,
      todo: r.todo ?? null,
      openPermitRefs: approvals,
      inquiryWords: questionText(r, approvals),
      pausedAway: r.pausedAway,
      contextUsedPercent: r.contextUsedPercent,
      dollars: r.dollars,
      upcoming: r.upcoming,
      waitingCount: r.waitingCount,
      tty: r.tty,
      dialog: r.dialog,
      loginScreen: r.loginScreen,
      busyWorkerCount: r.busyWorkerCount,
      shellsRunning: r.shellsRunning,
      monitorsRunning: r.monitorsRunning,
      heldUp: r.heldUp,
      closedBy: r.condition === 'over' && !host.isDeleted(id) && host.cutByRestart(id) ? 'computer_restart' : null,
      canOpenFolder: folder.browsable,
      beyondWorkspaces: folder.outsideProjects,
      engine: r.engine,
      movedFrom: link.from,
      movedTo: link.to,
      runsAsJob: job ?? undefined,
      engineBusy: job != null ? r.pid != null : undefined,
      engineOutdated: r.engineOutdated,
      died: died ? { cause: died.reason } : undefined,
      blockedCalls: host.blockedCount(id),
      inquiry: r.inquiry,
      parked: held.held,
      upcomingEdit: r.tty?.unqueue === true || job != null || host.isSdk(id) || r.engine === 'codex' ? true : undefined,
      removeLeavesOpen: inForeignTerminal(r) ? true : undefined,
      verb: isStr(r.verb) && r.verb.trim() !== '' ? r.verb : undefined,
      reviewPrCount: Number.isInteger(r.reviewPrCount) && (r.reviewPrCount as number) >= 1 ? r.reviewPrCount : undefined,
    }
    // Optional fields the record doesn't have are absent, not undefined keys.
    const o = s as Record<string, unknown>
    for (const k of Object.keys(o)) if (o[k] === undefined) delete o[k]
    s.heldUp = hooks.view(s)
    return s
  }

  function heldRec(id: string): ChatRecord | undefined {
    return recs.get(id)
  }

  // ── The turn ────────────────────────────────────────────────────────────────────────────────

  function stepOf(r: ChatRecord, p: Priv): TurnStep | null {
    const evs = r.parse?.events ?? []
    const since = (r.roundLaunchTime ?? 0) - STEP_SLACK_MS
    const noted = p.toolStarts.size > 0
    let best: { ev: Post; began: number } | null = null
    let running = 0
    const stop = Math.max(0, evs.length - STEP_EVENTS)
    for (let i = evs.length - 1; i >= stop; i--) {
      const e = evs[i]!
      if (e.kind !== 'tool' || e.status !== 'running' || !(e.ts >= since)) continue
      const name = toolName(e)
      const useId = isStr(e.toolUseId) ? e.toolUseId : e.id
      if (host.isLauncher(name) && host.launchedInBackground(r.ref, useId)) continue
      let began: number
      if (!noted) began = e.ts
      else {
        const at = p.toolStarts.get(useId)
        if (at == null) continue
        began = at
      }
      if (isStr(shortcutOf(e))) running++
      if (!best || began > best.began) best = { ev: e, began }
    }
    if (!best) return null
    const cmd = shortcutOf(best.ev)
    return {
      function: toolName(best.ev),
      invocation: isStr(cmd) && cmd.trim() !== '' ? host.maskSecrets(cmd) : null,
      launchTime: best.began,
      inFlight: running,
    }
  }

  function turnNow(r: ChatRecord, p: Priv): TurnNow {
    const start = r.roundLaunchTime ?? 0
    const parse = r.parse
    const fromTranscript = parse && parse.turnAt >= start - TURN_AT_SLACK_MS ? host.turnOutput(parse) : 0
    const tokens = Math.max(fromTranscript || 0, p.live || 0)
    return {
      waitedMs: p.waitedMs,
      waitingSince: p.waitingSince,
      units: tokens === 0 ? null : tokens,
      currentTool: stepOf(r, p),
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
  function clock(r: ChatRecord, p: Priv, was: ChatState, patch: Partial<ChatRecord>): void {
    const now = Date.now()
    const wasIn = inTurn(was)
    if (!inTurn(r.condition)) {
      if (wasIn) {
        p.lastOutAt = now
        // Change 2: the working word belongs to the turn, unless this very patch names it.
        if (!('verb' in patch)) delete r.verb
      }
      r.roundLaunchTime = null
      resetTurnCounts(p)
      delete r.round
      p.toolStarts.clear()
      return
    }
    if (patch.roundLaunchTime != null) {
      // Change 1: coming into a turn, a stamp no later than when the last turn ended is that turn's start, not this one's.
      const stale = !wasIn && p.lastOutAt != null && patch.roundLaunchTime <= p.lastOutAt
      r.roundLaunchTime = stale ? now : patch.roundLaunchTime
    }
    else if (!(wasIn && r.roundLaunchTime != null)) r.roundLaunchTime = now
    if (!wasIn) resetTurnCounts(p)
    if (r.condition === 'your_turn') {
      if (p.waitingSince == null) p.waitingSince = now
    } else if (p.waitingSince != null) {
      p.waitedMs += now - p.waitingSince
      p.waitingSince = null
    }
    r.round = turnNow(r, p)
  }

  function refreshTurn(r: ChatRecord): void {
    if (heldRec(r.ref) !== r || !inTurn(r.condition)) return
    const t = turnNow(r, priv(r.ref))
    if (!same(t, r.round)) upsertSession(r.ref, { round: t })
  }

  // ── upsertSession ───────────────────────────────────────────────────────────────────────────

  function upsertSession(id: string, patchIn: Partial<ChatRecord>): ChatRecord {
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
    if (host.isDeleted(id) && patch.condition !== 'over') patch = { ...patch, condition: 'over', busyWith: null }
    const was = r.condition
    // 2. The patch, as given (undefined included).
    const o = r as unknown as Record<string, unknown>
    for (const k of Object.keys(patch)) {
      if (k === 'ref') continue
      o[k] = (patch as Record<string, unknown>)[k]
    }
    // 3. Debug.
    if (held && quiet === 0) {
      if (isNew) host.dbg('session', 'new', { session: id, origin: r.startedIn, state: r.condition })
      else if (was !== r.condition) host.dbg('session', 'state', { session: id, from: was, to: r.condition })
    }
    // 4. The turn clock, and who hears of it.
    if (patch.condition !== undefined) {
      clock(r, p, was, patch)
      if (held) {
        if (r.condition !== 'over') host.runsAgain(id)
        else host.sessionEnded(id)
      }
    }
    // 5. A new cwd.
    if (patch.workFolder !== undefined) {
      r.workspaceName = host.projectNameOf(r.workFolder)
      if (patch.transcriptPath === undefined) r.transcriptPath = transcriptPathFor(r.workFolder, id)
    }
    // 6. The view, when it changed.
    if (held && quiet === 0) {
      const v = view(r)
      if (isNew || JSON.stringify(v) !== before) broadcast({ topic: 'chat.changed', chat: v })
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
    broadcast(replacedBy !== undefined ? { topic: 'chat.gone', ref: id, replacedBy } : { topic: 'chat.gone', ref: id })
    return true
  }

  function setState(id: string, state: ChatState, activity?: string | null): void {
    const r = recs.get(id)
    if (!r) return
    // A permission dialog on screen keeps "needs you": another call doesn't hide it.
    if (r.condition === 'your_turn' && r.dialog?.permission && state === 'busy') return
    const patch: Partial<ChatRecord> = { condition: state, recentTime: Date.now() }
    if (activity !== undefined) patch.busyWith = activity
    if (state === 'resting' || state === 'over') patch.busyWith = null
    upsertSession(id, patch)
  }

  // ── What stops Claude ───────────────────────────────────────────────────────────────────────

  function setBlocked(id: string, b: HoldUp | null, at: number = Date.now()): void {
    const r = recs.get(id)
    if (!r) return
    const p = priv(id)
    const show = b != null && host.stillBlocks(b, r.backendRef, at) ? b : null
    p.blockedAt = show ? at : null
    const patch: Partial<ChatRecord> = {}
    if (!same(show, r.heldUp)) {
      patch.heldUp = show
      hooks.blocked(id, show, at)
    }
    const now = Date.now()
    if (show && r.condition === 'busy' && now - at < STOPPED_JUST_NOW_MS) {
      patch.condition = 'resting'
      patch.busyWith = null
      patch.recentTime = now
    }
    if (Object.keys(patch).length > 0) upsertSession(id, patch)
  }

  function sessionHealthy(id: string, at: number, model: string): void {
    const r = recs.get(id)
    if (!r) return
    host.noteHealthy(r.backendRef, at, model)
    hooks.replied(id, at)
    if (r.heldUp) setBlocked(id, null)
  }

  function applyAccount(r: ChatRecord): void {
    const parse = r.parse
    if (!parse) return
    const id = r.ref
    const notes = parse.account.splice(0, parse.account.length)
    const kept: Array<{ notice: CapAlert; at: number }> = []
    for (const n of notes) {
      switch (n.kind) {
        case 'blocker':
          host.noteBlocker(n.blocker, { at: n.at, sessionId: id, providerId: r.backendRef })
          break
        case 'healthy': {
          host.noteHealthy(r.backendRef, n.at, n.model)
          hooks.replied(id, n.at)
          const began = privs.get(id)?.blockedAt ?? 0
          if (r.heldUp && began < n.at) setBlocked(id, null)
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
    listSessions: () => [...recs.values()].map(view).sort((a, b) => b.recentTime - a.recentTime),
    view,
    upsertSession,
    quietly,
    resend(id) {
      const r = recs.get(id)
      if (r) broadcast({ topic: 'chat.changed', chat: view(r) })
    },
    removeRecord,
    setState,
    isLiveTerminal(id) {
      const r = recs.get(id)
      return !!r && r.startedIn === 'tty' && r.condition !== 'over' && r.pid != null
    },
    inForeignTerminal,
    projectsFromSessions() {
      const out = new Map<string, { lastActivityAt: number; count: number }>()
      for (const r of recs.values()) {
        const e = out.get(r.workFolder)
        if (e) { e.count++; e.lastActivityAt = Math.max(e.lastActivityAt, r.recentTime) }
        else out.set(r.workFolder, { lastActivityAt: r.recentTime, count: 1 })
      }
      return out
    },
    anythingWorking() {
      for (const r of recs.values()) {
        if (!host.isSubscription(r.backendRef)) continue
        if (r.condition === 'busy' || host.backgroundRunning(r.ref)) return true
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
      if (!same(todo, r.todo)) upsertSession(r.ref, { todo })
    },
    noteScreenTokens(id, tokens, seconds = null) {
      const r = recs.get(id)
      if (!r || !inTurn(r.condition)) return
      const p = priv(id)
      const now = Date.now()
      if (seconds != null) {
        const own = (now - (r.roundLaunchTime ?? now) - p.waitedMs) / 1000
        if (seconds > own + SCREEN_SECONDS_SLACK) return
      }
      if (p.lastScreenAt != null && now - p.lastScreenAt < SCREEN_EVERY_MS) return
      p.live = tokens
      p.lastScreenAt = now
      refreshTurn(r)
    },
    noteThreadOutput(id, total, last) {
      const r = recs.get(id)
      if (!r || !inTurn(r.condition) || !(total >= 0)) return
      const p = priv(id)
      if (p.threadStart == null) p.threadStart = last < 0 ? total : total - last
      p.live = total - p.threadStart
      refreshTurn(r)
    },

    sameModel,
    modelFromTranscript(r, model) {
      if (model == null) return null
      const p = priv(r.ref)
      if (model === p.transcriptModel && r.llm) return null
      p.transcriptModel = model
      return sameModel(model, r.llm) ? null : model
    },
    noteStatusModel(id, model, at) {
      if (!isStr(model) || model.trim() === '') return
      const r = recs.get(id)
      if (!r) return
      const p = priv(id)
      const prev = p.statusModel
      p.statusModel = model
      if (prev === model || at < (r.parse?.modelAt ?? 0)) return
      if (model !== r.llm && (!sameModel(model, r.llm) || /\[1m\]$/i.test(model))) upsertSession(id, { llm: model })
    },
    noteEffortSet(id, at = Date.now()) {
      priv(id).effortSetAt = at
    },
    noteStatusEffort(id, level, at) {
      if (!isStr(level) || !/^[a-z]{2,16}$/.test(level)) return
      const r = recs.get(id)
      if (!r || r.engine === 'codex' || r.depth === level) return
      const setAt = privs.get(id)?.effortSetAt
      if (setAt != null && at < setAt) return
      upsertSession(id, { depth: level })
    },

    applyAccount,
    setBlocked,
    reviewBlocked() {
      for (const r of [...recs.values()]) {
        if (!r.heldUp) continue
        if (!host.stillBlocks(r.heldUp, r.backendRef, privs.get(r.ref)?.blockedAt ?? 0)) setBlocked(r.ref, null)
      }
    },
    blockSession(id, b: Obstacle, at = Date.now()) {
      const r = recs.get(id)
      if (!r) return
      host.noteBlocker(b, { at, sessionId: id, providerId: r.backendRef })
      // The Blocker keeps its names; as the session's heldUp it takes the session's names and words.
      if (b.kind != null) setBlocked(id, { cause: causeOf(b.kind), content: b.text, refillTime: b.resetsAt, wakeTime: null }, at)
    },
    sessionHealthy,
    resumeWith(h) { hooks = h },
  }
}

function toolName(e: Post): string {
  if (isStr(e.name)) return e.name
  if (isStr(e.tool)) return e.tool   // a fallback for the name, in the reader's names like every event field
  return ''
}

function shortcutOf(e: Post): unknown {
  const input = e.input
  return input != null && typeof input === 'object' ? (input as Record<string, unknown>).command : undefined
}
