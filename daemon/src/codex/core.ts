// openCodex(host): the connection, Codex threads as sessions, prompts, approvals,
// account and usage state.
import path from 'node:path'
import { randomUUID } from 'node:crypto'
import { ServerRefused, type AppServerLink, type WireMessage } from './appserver.ts'
import { FLOOR_VERSION, openInstall } from './install.ts'
import { openThreadBook, OFFERED_MODES } from './threadbook.ts'
import { rowsOfItem, rowOfTurnEnd, rowsOfHistory } from './timeline.ts'
import { cardOf, replyTo } from './asks.ts'
import { windowsOf, rolled } from './windows.ts'
import { cutHeld, QUIET_MS } from './liveoutput.ts'
import { CodexRefused, NO_CODEX_WORDS, messageOf, openConnection, type ConnectionTiming } from './connection.ts'
import type {
  Account, ChatEvent, CodexHost, ModelRow, QueueItem, SessionState, StartOpts, State, ThreadRecord,
  TimelineHelpers, Usage,
} from './contract.ts'

export { CodexRefused, type CodexRefusal } from './connection.ts'

const HOUR = 3_600_000
const SIX_HOURS = 6 * HOUR
const FIVE_HOURS = 5 * HOUR
const SEVEN_DAYS = 7 * 24 * HOUR

const READ_ONLY_POLICY = { type: 'readOnly', networkAccess: false }
const WORKSPACE_WRITE_POLICY = { type: 'workspaceWrite', writableRoots: [], networkAccess: false, excludeTmpdirEnvVar: false, excludeSlashTmp: false }

const NO_CONTEXT_TEXT = 'This conversation goes on from one the user had with another agent. No history was carried over.'

type Live = {
  turn: string | null
  turnStart: number
  clockOf: string | null
  lastEnd: number
  sentAt: Map<string, number>
  timers: Map<string, ReturnType<typeof setTimeout>>
  stopSpoke: boolean
  doneTurns: string[]
  count: { prompts: number; tools: Record<string, number>; files: number }
  sending: boolean
  stopAsked: boolean
  draining: boolean
  queue: QueueItem[]
  once: { model?: string; effort?: string }
  /** Live tool output not yet sent, per item (raw), with its quiet timer. */
  held: Map<string, { text: string; timer: ReturnType<typeof setTimeout> | null }>
}

type TokenMemory = { total: any; used: number | null; window: number | null; at: number }

function modeOfPolicy(p: any): string | null {
  switch (p?.type) {
    case 'readOnly': return 'read-only'
    case 'workspaceWrite': return 'workspace-write'
    case 'dangerFullAccess': return 'danger-full-access'
    default: return null
  }
}

const threadIdOf = (p: any): string | null =>
  typeof p?.threadId === 'string' ? p.threadId : typeof p?.thread?.id === 'string' ? p.thread.id : null

export function openCodex(host: CodexHost, timing: ConnectionTiming = {}) {
  const install = openInstall({
    env: process.env,
    platform: host.platform,
    homeDir: host.homeDir,
    packageManagerDirs: (home) => host.packageManagerDirs(home),
    loginShell: () => host.loginShell(),
    underWsl: () => host.underWsl(),
    onWindowsDrive: (p) => host.onWindowsDrive(p),
    trace: (a, e, f) => host.trace(a, e, f),
    describeExit: (e) => host.describeExit(e),
    describeArgs: (a) => host.describeArgs(a),
  })
  const threads = openThreadBook(
    path.join(host.stateDir, 'codex-threads.json'),
    (p, fb) => host.readJsonFile(p, fb),
    (p, v) => host.writeJsonFile(p, v),
  )
  const helpers: TimelineHelpers = {
    toolRow: (id, name, input, ts) => host.toolRow(id, name, input, ts),
    userRow: (id, ts, prompt) => host.userRow(id, ts, prompt),
    joinFiles: (t, f) => host.joinFiles(t, f),
    maskSecrets: (t) => host.maskSecrets(t),
    keepTail: (t) => host.keepTail(t),
  }

  const conn = openConnection(host, install, { notification: onNotification, serverRequest: onServerRequest }, timing)
  const { needLink, liveLink } = conn

  // ---- in-memory thread state ----
  const following = new Set<string>()
  const historyRead = new Set<string>()
  const waiting = new Map<string, { cwd: string; origin: 'hypernova' | 'terminal' }>()
  const lives = new Map<string, Live>()
  const tokens = new Map<string, TokenMemory>()
  const asksWaiting = new Map<string | number, AbortController>()
  const inFlight = new Map<string, Promise<any>>()

  // ---- account state ----
  let account: Account | null = null
  let usage: Usage | null = null
  let accountReadAt = 0
  let accountRead: Promise<State | null> | null = null
  let lastAnnounced: string | null = null
  let modelsCache: { at: number; rows: ModelRow[] } | null = null
  /** Codex's `model/list` as it came, the visible ones: [modelsCache]'s rows are these with the owner's default marked. */
  let modelsRaw: any[] | null = null

  function live(id: string): Live {
    let l = lives.get(id)
    if (!l) {
      l = {
        turn: null, turnStart: 0, clockOf: null, lastEnd: 0, sentAt: new Map(), timers: new Map(),
        stopSpoke: false, doneTurns: [], count: { prompts: 0, tools: {}, files: 0 },
        sending: false, stopAsked: false, draining: false, queue: [], once: {}, held: new Map(),
      }
      lives.set(id, l)
    }
    return l
  }

  /** A turn begins: its clock starts, its counts and "Stop already spoke" start over. */
  function newTurnClock(lv: Live, turnId: string | null): void {
    lv.turnStart = now()
    lv.clockOf = turnId
    // A Stop asked while this turn was being sent already spoke for it.
    if (!lv.stopAsked) lv.stopSpoke = false
    lv.count = { prompts: 0, tools: {}, files: 0 }
  }

  function forgetLive(id: string): void {
    const l = lives.get(id)
    if (l) {
      for (const t of l.timers.values()) clearTimeout(t)
      dropHeld(l)
    }
    lives.delete(id)
  }

  /** One run at a time per key; a second call while one runs shares it. */
  function single<T>(key: string, f: () => Promise<T>): Promise<T> {
    const running = inFlight.get(key)
    if (running) return running
    const p = f().finally(() => { if (inFlight.get(key) === p) inFlight.delete(key) })
    inFlight.set(key, p)
    return p
  }

  const known = (id: string) => threads.has(id) && !!host.session(id)
  const noSession = () => new CodexRefused(404, 'no_session', 'That session no longer exists.')
  const now = () => Date.now()

  function basics(t: ThreadRecord): Record<string, unknown> {
    return {
      agent: 'codex', cwd: t.cwd, title: t.title, origin: t.origin, providerId: 'codex', model: t.model,
      permissionMode: t.mode, createdAt: t.createdAt, transcriptPath: '', bypassAvailable: false,
    }
  }

  function setState(id: string, state: SessionState, activity: string | null = null): void {
    host.setState(id, state, activity)
  }

  /** idle without it looking like new activity. */
  function quietIdle(id: string): void {
    const before = host.session(id)?.lastActivityAt
    const rec = host.updateSession(id, { state: 'idle', activity: null })
    if (before !== undefined) rec.lastActivityAt = before
  }

  function publishQueue(id: string): void {
    const rows = host.queueRows(live(id).queue)
    host.updateSession(id, { queue: rows, queued: rows.length })
  }

  // ---- settling and abandoning turns ----

  function settle(id: string, stopped: boolean): void {
    const lv = lives.get(id)
    if (lv) dropHeld(lv)
    if (!host.session(id)) return
    const from = live(id).turnStart
    for (const ev of host.chatOf(id).events) {
      if (!(ev.ts >= from)) continue
      if (ev.kind === 'assistant' && ev.streaming === true) {
        ev.streaming = false
        host.resendEvent(id, ev.id)
      } else if (ev.kind === 'tool' && ev.status === 'running') {
        ev.status = stopped ? 'error' : 'done'
        host.resendEvent(id, ev.id)
      }
    }
  }

  function noteDone(lv: Live, turnId: unknown): void {
    if (turnId === null || turnId === undefined) return
    lv.doneTurns.push(String(turnId))
    while (lv.doneTurns.length > 8) lv.doneTurns.shift()
  }

  function abandon(id: string): void {
    const lv = live(id)
    dropHeld(lv)
    if (!lv.turn) return
    if (host.session(id)) settle(id, true)
    noteDone(lv, lv.turn)
    lv.turn = null
    const s = host.session(id)
    if (s && (s.state === 'working' || s.state === 'needs_you')) setState(id, 'idle')
  }

  // ---- following threads ----

  async function afterResume(id: string, r: any, fresh: boolean): Promise<void> {
    following.add(id)
    const t = threads.get(id)
    if (!t) return
    const decides = t.origin === 'hypernova' || t.chosen === true
    const changes: Partial<ThreadRecord> = { started: true }
    const sessionPatch: Record<string, unknown> = {}
    if (!decides) {
      const mode = modeOfPolicy(r?.sandbox)
      if (mode && mode !== t.mode) { changes.mode = mode; sessionPatch.permissionMode = mode }
      if (typeof r?.model === 'string' && r.model !== t.model) { changes.model = r.model; sessionPatch.model = r.model }
    }
    threads.patch(id, changes)
    if (Object.keys(sessionPatch).length > 0 && host.session(id)) host.updateSession(id, sessionPatch)
    const active = r?.thread?.status?.type === 'active'
    const lv = live(id)
    if (lv.turn && !active) {
      historyRead.delete(id)
      abandon(id)
    }
    if (fresh) historyRead.delete(id)
    await loadHistory(id)
    const s = host.session(id)
    if (!s) return
    if (active) setState(id, 'working', 'Working')
    else if (s.state === 'ended' || s.state === 'starting') quietIdle(id)
    void runQueue(id)
  }

  function join(id: string, connect: boolean = false): Promise<boolean> {
    if (following.has(id)) return Promise.resolve(true)
    return single('join:' + id, async () => {
      if (following.has(id)) return true
      let l: AppServerLink | null
      if (connect) l = await needLink()
      else {
        l = liveLink()
        if (!l) return false
      }
      const t = threads.get(id)
      const fresh = !t?.started
      let r: any
      try {
        r = await l.call('thread/resume', { threadId: id, excludeTurns: true })
      } catch (e) {
        if (e instanceof ServerRefused && /no rollout/i.test(e.message)) return false
        throw e
      }
      if (!threads.has(id)) return false
      await afterResume(id, r, fresh)
      return true
    })
  }

  function followTerminal(id: string, cwd: string, origin: 'hypernova' | 'terminal'): Promise<boolean> {
    if (threads.has(id)) return join(id)
    waiting.set(id, { cwd, origin })
    return single('terminal:' + id, async () => {
      const l = liveLink()
      if (!l) return false
      let r: any
      try {
        r = await l.call('thread/resume', { threadId: id, excludeTurns: true })
      } catch (e) {
        if (e instanceof ServerRefused && /no rollout/i.test(e.message)) return false
        throw e
      }
      if (threads.has(id)) {
        // Someone else wrote it down while we waited: it's known now.
        waiting.delete(id)
        return true
      }
      if (!waiting.has(id)) return false
      waiting.delete(id)
      const at = now()
      const rec: ThreadRecord = {
        id, cwd, title: 'New session',
        model: typeof r?.model === 'string' ? r.model : null,
        effort: null,
        mode: modeOfPolicy(r?.sandbox) ?? 'read-only',
        createdAt: at, lastActivityAt: at, origin, started: true,
      }
      threads.save(rec)
      host.updateSession(id, { ...basics(rec), state: 'idle', lastActivityAt: at })
      host.chatOf(id)
      await afterResume(id, r, true)
      return true
    })
  }

  function rejoinAll(): void {
    following.clear()
    const t0 = now()
    for (const t of threads.list()) {
      if (!host.session(t.id) || host.isOffHome(t.id)) continue
      const shown = !!host.session(t.id)?.term
      const recent = t.started && t0 - Number(t.lastActivityAt) < SIX_HOURS
      if (shown || recent) join(t.id).catch((e) => host.log('codex: join failed', t.id.slice(0, 8), messageOf(e)))
    }
    for (const [id, w] of waiting) {
      followTerminal(id, w.cwd, w.origin).catch(() => {})
    }
  }

  function stopFollowing(id: string): void {
    if (!following.has(id)) return
    following.delete(id)
    const l = liveLink()
    if (l) l.call('thread/unsubscribe', { threadId: id }).catch(() => {})
  }

  // ---- history ----

  function loadHistory(id: string): Promise<void> {
    const t = threads.get(id)
    if (!t || historyRead.has(id)) return Promise.resolve()
    if (!t.started) {
      historyRead.add(id)
      return Promise.resolve()
    }
    const l = liveLink()
    if (!l) return Promise.resolve()
    return single('history:' + id, async () => {
      try {
        const r: any = await l.call('thread/read', { threadId: id, includeTurns: true }, 60_000)
        historyRead.add(id)
        if (!host.session(id)) return
        const rows = rowsOfHistory(r?.thread, helpers)
        host.setHistory(id, rows)
        const turns: any[] = Array.isArray(r?.thread?.turns) ? r.thread.turns : []
        const last = turns[turns.length - 1]
        const lv = live(id)
        if (last?.status === 'inProgress' && !lv.turn && !(last.id !== undefined && lv.doneTurns.includes(String(last.id)))) {
          lv.turn = typeof last.id === 'string' ? last.id : String(last.id ?? '')
          lv.turnStart = typeof last.startedAt === 'number' ? last.startedAt * 1000 : now()
          lv.clockOf = lv.turn
        }
        const lastAssistant = [...rows].reverse().find((e) => e.kind === 'assistant')
        if (lastAssistant && lastAssistant.text) host.updateSession(id, { lastText: host.clip(String(lastAssistant.text), 200) })
      } catch (e) {
        host.log(`codex history read failed ${id.slice(0, 8)} ${messageOf(e)}`)
      }
    })
  }

  // ---- live events ----

  function throttled(id: string, evId: string, ms: number): void {
    const lv = live(id)
    const last = lv.sentAt.get(evId) ?? 0
    const t = now()
    if (t - last >= ms) {
      lv.sentAt.set(evId, t)
      host.resendEvent(id, evId)
      return
    }
    if (lv.timers.has(evId)) return
    const timer = setTimeout(() => {
      lv.timers.delete(evId)
      if (lives.get(id) !== lv || !host.session(id)) return
      lv.sentAt.set(evId, now())
      host.resendEvent(id, evId)
    }, ms - (t - last))
    timer.unref?.()
    lv.timers.set(evId, timer)
  }

  /** Drops what's held of live output: the finished item carries the full masked output. */
  function dropHeld(lv: Live, itemId?: string): void {
    for (const [k, h] of lv.held) {
      if (itemId !== undefined && k !== itemId) continue
      if (h.timer) clearTimeout(h.timer)
      lv.held.delete(k)
    }
  }

  /** Sends what can go out of an item's held output, masked; the rest stays held. */
  function letOut(id: string, lv: Live, itemId: string, mode: 'piece' | 'quiet'): void {
    const h = lv.held.get(itemId)
    if (!h) return
    const ev = host.session(id) ? host.chatOf(id).byId.get(itemId) : undefined
    if (!ev || ev.kind !== 'tool') { dropHeld(lv, itemId); return }
    const { send, keep } = cutHeld(h.text, (t) => host.maskSecrets(t), mode)
    h.text = keep
    if (!send) return
    ev.output = host.keepTail(String(ev.output ?? '') + send)
    throttled(id, itemId, 250)
  }

  /** A piece of live tool output: held, masked as a whole, and let out once no secret can still be arriving in it. */
  function onOutputPiece(id: string, lv: Live, itemId: string, delta: string): void {
    let h = lv.held.get(itemId)
    if (!h) { h = { text: '', timer: null }; lv.held.set(itemId, h) }
    h.text += delta
    letOut(id, lv, itemId, 'piece')
    const cur = lv.held.get(itemId)
    if (!cur) return
    if (cur.timer) clearTimeout(cur.timer)
    cur.timer = null
    if (!cur.text) { lv.held.delete(itemId); return }
    const timer = setTimeout(() => {
      if (lv.held.get(itemId) !== cur) return
      cur.timer = null
      if (lives.get(id) !== lv) { dropHeld(lv, itemId); return }
      letOut(id, lv, itemId, 'quiet')
      if (lv.held.get(itemId) === cur && !cur.text) lv.held.delete(itemId)
    }, QUIET_MS)
    timer.unref?.()
    cur.timer = timer
  }

  function onItem(id: string, p: any, done: boolean): void {
    const item = p?.item
    if (!item || typeof item !== 'object') return
    const lv = live(id)
    if (done && item.id !== undefined) dropHeld(lv, String(item.id))
    if (done && item.type === 'userMessage') lv.count.prompts += 1
    const chat = host.chatOf(id)
    if (item.type === 'userMessage' && chat.byId.has('u:' + (item.clientId ?? item.id))) return
    const prev = chat.byId.get('t:' + item.id) ?? chat.byId.get(String(item.id))
    const ts = prev?.ts ?? now()
    const rows = rowsOfItem(item, ts, helpers, !done)
    for (const r of rows) host.putEvent(id, r)
    if (done) {
      for (const r of rows) {
        if (r.kind !== 'tool') continue
        const name = String(r.name).startsWith('mcp__') ? 'MCP' : String(r.name)
        lv.count.tools[name] = (lv.count.tools[name] ?? 0) + 1
        if (name === 'Edit' || name === 'Write') lv.count.files += 1
      }
      if (item.type === 'agentMessage') {
        const text = String(item.text ?? '')
        if (text.trim()) host.updateSession(id, { lastText: host.clip(text, 200), lastActivityAt: now() })
      }
    }
    if (!lv.turn || rows.length === 0) return
    if (item.type === 'agentMessage' && !done) setState(id, 'working', 'Writing')
    else if (item.type !== 'agentMessage' && !done && rows[0]!.kind === 'tool') setState(id, 'working', `${rows[0]!.name}: ${rows[0]!.summary}`)
    else if (done && item.type !== 'userMessage') setState(id, 'working', 'Thinking')
  }

  function onTurnCompleted(id: string, p: any): void {
    const turn = p?.turn
    const lv = live(id)
    const t = now()
    const start = lv.turn || lv.turnStart ? lv.turnStart : t
    const stopped = turn?.status === 'interrupted'
    settle(id, stopped)
    const end = rowOfTurnEnd(turn ? { ...turn, durationMs: turn.durationMs ?? (t - start) } : turn, t)
    if (end && !(end.kind === 'notice' && lv.stopSpoke)) host.putEvent(id, end)
    if (turn?.id !== undefined && turn?.id !== null) noteDone(lv, turn.id)
    const s = host.session(id)
    host.activity.noteCodexTurn({
      thread: id, title: s?.title, cwd: s?.cwd, at: start,
      ms: typeof turn?.durationMs === 'number' ? turn.durationMs : t - start,
      ownerMessages: lv.count.prompts, tools: lv.count.tools, filesEdited: lv.count.files,
    })
    lv.count = { prompts: 0, tools: {}, files: 0 }
    lv.lastEnd = t
    lv.turn = null
    host.settleAsksOf(id)
    threads.patch(id, { lastActivityAt: t })
    setState(id, 'idle')
    // the "a turn ended" listeners
    void runQueue(id)
    refreshAccount().catch(() => {})
  }

  function onTokenUsage(id: string, p: any): void {
    const t = p?.tokenUsage
    const window = Number(t?.modelContextWindow)
    const used = Number(t?.last?.inputTokens)
    tokens.set(id, { total: t?.total ?? null, used: used >= 0 ? used : null, window: window > 0 ? window : null, at: now() })
    const total = t?.total
    if (total) {
      const threadTotal = { input: Number(total.inputTokens) || 0, cached: Number(total.cachedInputTokens) || 0, output: Number(total.outputTokens) || 0 }
      const lv = live(id)
      const s = host.session(id)
      if (lv.turn || (lv.lastEnd > 0 && now() - lv.lastEnd < 10_000)) {
        host.activity.noteCodexUsage({ thread: id, cwd: s?.cwd, at: lv.turn ? lv.turnStart : now(), threadTotal })
      } else {
        host.activity.noteCodexBaseline({ thread: id, threadTotal })
      }
    }
    if (window > 0 && used >= 0) host.updateSession(id, { contextPct: Math.min(100, Math.round(used / window * 100)) })
    host.noteOutputTokens(id, Number(total?.outputTokens), Number(t?.last?.outputTokens))
  }

  function onStatus(id: string, status: any): void {
    // Following: this one reaches every connection, joined or not.
    const type = status?.type
    if (type === 'notLoaded') following.delete(id)
    else if ((type === 'active' || type === 'idle') && !following.has(id)) {
      const w = waiting.get(id)
      if (w) followTerminal(id, w.cwd, w.origin).catch(() => {})
      else if (threads.has(id)) join(id).catch(() => {})
    }
  }

  function forgetThread(id: string): void {
    forgetLive(id)
    following.delete(id)
    historyRead.delete(id)
    waiting.delete(id)
    tokens.delete(id)
    threads.drop(id)
    host.forgetSession(id)
  }

  function onNotification(_link: AppServerLink, m: WireMessage): void {
    const method = m.method
    const p = m.params ?? {}
    if (method === 'account/rateLimits/updated') {
      if (p.rateLimits) { usage = windowsOf(p.rateLimits); announce() }
      return
    }
    if (method === 'account/updated') {
      refreshAccount().catch(() => {})
      return
    }
    if (method === 'serverRequest/resolved') {
      const ac = asksWaiting.get(p.requestId)
      if (ac) { asksWaiting.delete(p.requestId); ac.abort() }
      return
    }
    const id = threadIdOf(p)
    if (id === null) return
    if (method === 'thread/status/changed') onStatus(id, p.status)
    if (method === 'thread/deleted') {
      if (threads.has(id)) forgetThread(id)
      return
    }
    if (!known(id)) return
    const lv = live(id)
    switch (method) {
      case 'turn/started': {
        const turnId = p.turn?.id ?? null
        // turn/start's answer may already have made this the running turn: then it isn't a new one,
        // and what was counted or said for it since stays.
        const already = turnId !== null && lv.turn === turnId && lv.clockOf === turnId
        lv.turn = turnId
        if (!already) newTurnClock(lv, turnId)
        threads.patch(id, { started: true, lastActivityAt: now() })
        const s = host.session(id)!
        if (!already || (s.state !== 'working' && s.state !== 'needs_you')) setState(id, 'working', 'Thinking')
        return
      }
      case 'item/started':
        onItem(id, p, false)
        return
      case 'item/completed':
        onItem(id, p, true)
        return
      case 'item/agentMessage/delta': {
        if (typeof p.itemId !== 'string' || typeof p.delta !== 'string') return
        const evId = 't:' + p.itemId
        const ev = host.chatOf(id).byId.get(evId)
        if (ev && ev.kind === 'assistant') {
          ev.text = String(ev.text ?? '') + p.delta
          throttled(id, evId, 120)
        } else {
          host.putEvent(id, { id: evId, kind: 'assistant', ts: now(), text: p.delta, streaming: true })
          lv.sentAt.set(evId, now())
        }
        return
      }
      case 'item/commandExecution/outputDelta': {
        if (typeof p.itemId !== 'string' || typeof p.delta !== 'string') return
        const ev = host.chatOf(id).byId.get(p.itemId)
        if (!ev || ev.kind !== 'tool' || ev.status !== 'running') return
        onOutputPiece(id, lv, p.itemId, p.delta)
        return
      }
      case 'item/reasoning/summaryTextDelta':
      case 'item/reasoning/textDelta': {
        if (typeof p.itemId !== 'string' || typeof p.delta !== 'string') return
        const evId = 'th:' + p.itemId
        const ev = host.chatOf(id).byId.get(evId)
        if (ev && ev.kind === 'thinking') {
          ev.chars = (Number(ev.chars) || 0) + p.delta.length
          throttled(id, evId, 250)
        } else {
          host.putEvent(id, { id: evId, kind: 'thinking', ts: now(), chars: p.delta.length })
          lv.sentAt.set(evId, now())
        }
        return
      }
      case 'thread/name/updated': {
        const name = host.clip(typeof p.threadName === 'string' ? p.threadName.trim() : '', 80)
        if (!name) return
        threads.patch(id, { title: name })
        host.updateSession(id, { title: name })
        return
      }
      case 'thread/status/changed': {
        const s = host.session(id)!
        const type = p.status?.type
        if (type === 'systemError') setState(id, 'error')
        else if (type === 'idle' && s.state === 'working' && !lv.turn) setState(id, 'idle')
        else if (type === 'notLoaded' && s.state !== 'working') setState(id, 'ended')
        if (type === 'notLoaded' || type === 'systemError') dropHeld(lv)
        return
      }
      case 'thread/tokenUsage/updated':
        onTokenUsage(id, p)
        return
      case 'error':
        if (!p.willRetry && p.error?.message) host.addNotice(id, String(p.error.message), 'error')
        else if (p.willRetry && lv.turn) setState(id, 'working', 'Retrying')
        return
      case 'turn/completed':
        onTurnCompleted(id, p)
        return
    }
  }

  // ---- approvals ----

  function changedPathsOf(id: string) {
    return (itemId: string): string[] => {
      if (!host.session(id)) return []
      return host.chatOf(id).events
        .filter((e) => e.kind === 'tool' && (e.id === itemId || e.id.startsWith(itemId + '#')) && e.path)
        .map((e) => String(e.path))
    }
  }

  function onServerRequest(link: AppServerLink, m: WireMessage): void {
    const p = m.params ?? {}
    const id = p.threadId
    if (typeof id !== 'string' || !known(id) || m.id === undefined || m.id === null) return
    const card = cardOf(m, id, changedPathsOf(id), { maskSecrets: (t) => host.maskSecrets(t), toolLine: (n, i) => host.toolLine(n, i) })
    if (!card) {
      host.addNotice(id, 'Codex is asking something Hypernova can’t show. Open the terminal to answer it.', 'warn')
      return
    }
    const requestId = m.id
    const ac = new AbortController()
    asksWaiting.set(requestId, ac)
    void (async () => {
      let answer
      try {
        answer = await host.askOwner(card, typeof p.itemId === 'string' ? p.itemId : null, ac.signal)
      } finally {
        if (asksWaiting.get(requestId) === ac) asksWaiting.delete(requestId)
      }
      if (answer.decision === 'terminal') return
      if (link.isOpen) {
        try { link.reply(requestId, replyTo(m, answer)) } catch (e) { host.log('codex: answer failed', messageOf(e)) }
      }
      if (answer.decision === 'timeout') stopTurn(id).catch(() => {})
    })().catch((e) => host.log('codex: approval failed', messageOf(e)))
  }

  function abortAllAsks(): void {
    const all = [...asksWaiting.values()]
    asksWaiting.clear()
    for (const ac of all) ac.abort()
  }

  // ---- prompts ----

  function inputItems(text: string): unknown[] {
    const sp = host.splitPrompt(text)
    const items: unknown[] = []
    if (sp.text.trim() || sp.files.length === 0) items.push({ type: 'text', text: sp.text, text_elements: [] })
    for (const f of sp.files) {
      if (typeof f.mime === 'string' && f.mime.startsWith('image/')) items.push({ type: 'localImage', path: f.path })
      else items.push({ type: 'mention', name: f.name, path: f.path })
    }
    return items
  }

  function rulesFor(t: ThreadRecord): Record<string, unknown> {
    if (t.origin !== 'hypernova' && t.chosen !== true) return {}
    return {
      sandboxPolicy: t.mode === 'workspace-write' ? { ...WORKSPACE_WRITE_POLICY, writableRoots: [] } : { ...READ_ONLY_POLICY },
      approvalPolicy: 'on-request',
      approvalsReviewer: 'user',
    }
  }

  async function startTurn(id: string, text: string, clientId?: string | null): Promise<void> {
    const lv = live(id)
    lv.sending = true
    try {
      let l = await needLink()
      if (!following.has(id)) {
        if (!threads.get(id)?.started) {
          throw new CodexRefused(409, 'not_started', 'Codex never wrote this conversation down, so it can’t go on. Start a new one.')
        }
        if (!(await join(id))) throw new CodexRefused(409, 'not_started', 'Codex can’t continue this conversation yet. Try again in a moment.')
        l = liveLink() ?? l
      }
      const t = threads.get(id)
      if (!t) throw noSession()
      const cuid = clientId ?? 'hn-' + randomUUID()
      host.updateSession(id, { stoppedForAway: false })
      const once = { ...lv.once }
      let r: any
      try {
        r = await l.call('turn/start', { threadId: id, clientUserMessageId: cuid, input: inputItems(text), ...rulesFor(t), ...once })
      } catch (e) {
        if (e instanceof ServerRefused) {
          if (host.session(id)) {
            host.addNotice(id, `Codex didn’t take that message: ${e.message}`, 'error')
            setState(id, 'idle')
          }
          throw new CodexRefused(502, 'codex_refused', e.message)
        }
        throw e
      }
      if (lv.once.model === once.model) delete lv.once.model
      if (lv.once.effort === once.effort) delete lv.once.effort
      if (!host.session(id)) return
      const row = host.userRow('u:' + cuid, now(), text)
      if (row.kind === 'user') row.clientId = cuid
      host.putEvent(id, row)
      threads.patch(id, { started: true, lastActivityAt: now() })
      const turn = r?.turn
      if (typeof turn?.id === 'string' && turn.status === 'inProgress' && !lv.doneTurns.includes(turn.id)) {
        if (!lv.turn) {
          lv.turn = turn.id
          if (lv.clockOf !== turn.id) newTurnClock(lv, turn.id)
        }
        const s = host.session(id)
        if (s && s.state !== 'working' && s.state !== 'needs_you') setState(id, 'working', 'Thinking')
      }
      if (lv.stopAsked && lv.turn) {
        lv.stopAsked = false
        l.call('turn/interrupt', { threadId: id, turnId: lv.turn }).catch(() => {})
      }
    } finally {
      lv.sending = false
      lv.stopAsked = false
      if (!lv.turn && lv.queue.length > 0 && !lv.draining) queueMicrotask(() => { void runQueue(id) })
    }
  }

  async function runQueue(id: string): Promise<void> {
    const lv = lives.get(id)
    if (!lv || lv.draining) return
    lv.draining = true
    try {
      while (!lv.turn && !lv.sending && lv.queue.length > 0 && known(id) && lives.get(id) === lv) {
        const item = lv.queue.shift()!
        publishQueue(id)
        try {
          await startTurn(id, item.content, item.clientId)
        } catch (e) {
          host.log('codex: queued message not sent', id.slice(0, 8), messageOf(e))
          if (!host.session(id)) break
          host.putEvent(id, {
            id: 'n:' + randomUUID(), kind: 'notice', ts: now(), text: 'A queued message wasn’t sent.', tone: 'warn',
            unsent: { reason: 'dropped', prompts: host.unsentOf([item]) },
          })
        }
      }
    } finally {
      lv.draining = false
    }
  }

  async function sendPrompt(id: string, text: string, clientId?: string): Promise<{ queued: boolean }> {
    if (!known(id)) throw noSession()
    const lv = live(id)
    if (lv.turn || lv.sending || lv.queue.length > 0) {
      lv.queue.push({ id: 'q:' + randomUUID(), content: text, at: now(), clientId: clientId ?? null })
      publishQueue(id)
      void runQueue(id)
      return { queued: true }
    }
    await startTurn(id, text, clientId)
    return { queued: false }
  }

  function takeFromQueue(id: string, queueId: string, withBehind: boolean): QueueItem[] | null {
    const lv = lives.get(id)
    if (!lv) return null
    const i = lv.queue.findIndex((q) => q.id === queueId)
    if (i < 0) return null
    const removed = lv.queue.splice(i, withBehind ? lv.queue.length - i : 1)
    if (host.session(id)) publishQueue(id)
    return removed
  }

  async function stopTurn(id: string): Promise<void> {
    if (!known(id)) throw noSession()
    const lv = live(id)
    if (lv.queue.length > 0) {
      const items = lv.queue.splice(0)
      publishQueue(id)
      const n = items.length
      host.putEvent(id, {
        id: 'n:' + randomUUID(), kind: 'notice', ts: now(),
        text: n === 1 ? 'Stopped. 1 queued message wasn’t sent.' : `Stopped. ${n} queued messages weren’t sent.`,
        tone: 'info', unsent: { reason: 'dropped', prompts: host.unsentOf(items) },
      })
      lv.stopSpoke = true
    }
    if (lv.turn) {
      const l = await needLink()
      await l.call('turn/interrupt', { threadId: id, turnId: lv.turn })
    } else if (lv.sending) {
      lv.stopAsked = true
    }
  }

  // ---- starting ----

  async function startConversation(o: StartOpts): Promise<string> {
    if (!install.check().ok) throw new CodexRefused(409, 'no_codex', NO_CODEX_WORDS)
    if (!(o.prompt ?? '').trim() && o.context === undefined) throw new CodexRefused(400, 'no_prompt', 'Write what you want Codex to do.')
    if (!host.isCodexOn()) conn.setEnabled(true)
    const l = await needLink()
    // Only an offered mode is ever put on the wire (never danger-full-access).
    const mode = o.mode !== undefined && OFFERED_MODES.includes(o.mode) ? o.mode : 'read-only'
    const params: Record<string, unknown> = { cwd: o.cwd, sandbox: mode, approvalPolicy: 'on-request', approvalsReviewer: 'user' }
    if (o.model) params.model = o.model
    let r: any
    try {
      r = await l.call('thread/start', params)
    } catch (e) {
      if (e instanceof ServerRefused) throw new CodexRefused(502, 'codex_refused', e.message)
      throw e
    }
    const id = r?.thread?.id
    if (typeof id !== 'string') throw new CodexRefused(502, 'codex_refused', 'Codex didn’t start a thread.')
    following.add(id)
    historyRead.add(id)
    const at = now()
    const rec: ThreadRecord = {
      id, cwd: o.cwd,
      title: host.clip(o.title ?? (o.prompt ? host.titleOfPrompt(o.prompt) : 'New session'), 80) ?? 'New session',
      model: typeof r?.model === 'string' ? r.model : o.model ?? null,
      effort: o.effort ?? (typeof r?.reasoningEffort === 'string' ? r.reasoningEffort : null),
      mode, createdAt: at, lastActivityAt: at, origin: 'hypernova', started: false,
    }
    threads.save(rec)
    host.updateSession(id, { ...basics(rec), state: 'starting', lastActivityAt: at })
    host.chatOf(id)
    if (o.effort) live(id).once.effort = o.effort
    try {
      if (o.context !== undefined) {
        const text = o.context.trim() || NO_CONTEXT_TEXT
        await l.call('thread/inject_items', { threadId: id, items: [{ type: 'message', role: 'user', content: [{ type: 'input_text', text }] }] })
        threads.patch(id, { started: true })
      }
      if ((o.prompt ?? '').trim()) await sendPrompt(id, o.prompt!, o.clientId)
      else setState(id, 'idle')
    } catch (e) {
      if (!(e instanceof CodexRefused && e.code === 'codex_refused')) {
        host.addNotice(id, `Codex didn’t start this: ${messageOf(e)}`, 'error')
      }
      setState(id, threads.get(id)?.started ? 'idle' : 'ended')
      throw e
    }
    return id
  }

  // ---- the session menu ----

  function setModelFor(id: string, model: string, effort?: string | null): 'now' | 'next_turn' {
    const changes: Partial<ThreadRecord> = { model }
    if (effort !== undefined) changes.effort = effort
    threads.patch(id, changes)
    const lv = live(id)
    lv.once.model = model
    if (effort) lv.once.effort = effort
    if (host.session(id)) host.updateSession(id, { model })
    return lv.turn ? 'next_turn' : 'now'
  }

  function setSandboxFor(id: string, mode: string): 'now' | 'next_turn' {
    threads.patch(id, { mode, chosen: true })
    if (host.session(id)) host.updateSession(id, { permissionMode: mode })
    return lives.get(id)?.turn ? 'next_turn' : 'now'
  }

  async function renameThread(id: string, name: string): Promise<'codex' | 'hypernova'> {
    if (!known(id)) throw noSession()
    let where: 'codex' | 'hypernova' = 'hypernova'
    if (threads.get(id)!.started) {
      const l = await needLink()
      try {
        await l.call('thread/name/set', { threadId: id, name })
        where = 'codex'
      } catch (e) {
        if (e instanceof ServerRefused && (e.code === -32601 || /method not found|unknown variant/i.test(e.message))) {
          host.log('codex: this Codex can’t name threads;', e.message)
        } else {
          throw new CodexRefused(502, 'codex_refused', messageOf(e))
        }
      }
    }
    threads.patch(id, { title: name })
    host.updateSession(id, { title: name })
    return where
  }

  async function removeFromList(id: string): Promise<void> {
    if (!known(id)) throw noSession()
    if (lives.get(id)?.turn) await stopTurn(id).catch(() => {})
    stopFollowing(id)
    host.takeOffHome(id)
  }

  async function bringBack(id: string): Promise<void> {
    if (!known(id)) throw noSession()
    host.bringBackOntoHome(id)
    if (threads.get(id)!.started) await join(id, true)
    if (host.session(id)?.state === 'ended') host.updateSession(id, { state: 'idle', activity: null })
    host.updateSession(id, { lastActivityAt: now() })
  }

  function restoreOnBoot(): void {
    for (const t of threads.list()) {
      const rec = host.updateSession(t.id, { ...basics(t), state: 'ended', lastActivityAt: t.lastActivityAt })
      rec.lastActivityAt = t.lastActivityAt
    }
  }

  // ---- account, usage, models ----

  function describe(at: number = now()): State | null {
    const c = install.check()
    if (!c.path) return null
    const on = host.isCodexOn()
    const problem = !c.ok
      ? `Hypernova needs Codex ${FLOOR_VERSION} or later (this one is ${c.version ?? 'unknown'}).`
      : on ? conn.problem() : null
    return {
      available: c.ok,
      enabled: on,
      connected: conn.isLinked(),
      version: c.version,
      min: FLOOR_VERSION,
      path: c.path,
      problem,
      account: on && account ? { signedIn: account.signedIn, type: account.type, planType: account.planType } : null,
      usage: on && usage
        ? { fiveHour: rolled(usage.fiveHour, FIVE_HOURS, at), sevenDay: rolled(usage.sevenDay, SEVEN_DAYS, at), limited: usage.limited, observedAt: usage.observedAt }
        : null,
      startMode: host.startMode(),
    }
  }

  function announce(): void {
    const s = describe()
    const json = JSON.stringify(s)
    if (json === lastAnnounced) return
    lastAnnounced = json
    host.broadcast({ t: 'codex', codex: s })
  }

  function refreshAccount(): Promise<State | null> {
    if (accountRead) return accountRead
    const p = (async () => {
      accountReadAt = now()
      try {
        const l = await needLink()
        const r: any = await l.call('account/read', {})
        const a = r?.account
        account = {
          signedIn: !!a,
          type: typeof a?.type === 'string' ? a.type : null,
          planType: typeof a?.planType === 'string' ? a.planType : null,
        }
        if (account.signedIn) {
          try {
            const rl: any = await l.call('account/rateLimits/read', {})
            if (rl?.rateLimits) usage = windowsOf(rl.rateLimits)
          } catch (e) {
            host.log('codex: rate limits read failed', messageOf(e))
          }
        }
      } catch (e) {
        host.log('codex: account read failed', messageOf(e))
      }
      announce()
      return describe()
    })().finally(() => { if (accountRead === p) accountRead = null })
    accountRead = p
    return p
  }

  function everyFewSeconds(at: number = now()): void {
    announce()
    if (!host.isCodexOn() || !conn.isLinked()) return
    const age = at - accountReadAt
    const signedIn = account?.signedIn === true
    if ((!signedIn && age > 30_000) || age > 10 * 60_000) refreshAccount().catch(() => {})
  }

  /**
   * Codex's models, its own list kept for an hour ([fresh]: asked again now), and which is the default read again on every
   * ask: `config.toml`'s `model` and its effort, which the Default model card or a /model in Codex's own terminal can
   * change under the daemon. A config that can't be read on a later ask leaves the rows as they were.
   */
  async function listModels(fresh: boolean = false): Promise<ModelRow[]> {
    let l: Awaited<ReturnType<typeof needLink>> | null = null
    if (fresh || !modelsCache || !modelsRaw || now() - modelsCache.at >= HOUR) {
      l = await needLink()
      const r: any = await l.call('model/list', {})
      modelsRaw = (Array.isArray(r?.data) ? r.data : []).filter((m: any) => m && !m.hidden && typeof m.model === 'string')
      modelsCache = { at: now(), rows: [] }
    }
    let config: any = null
    try {
      // A kept list asks only a connection that's up: no new one is started just for this.
      l ??= liveLink()
      if (!l) throw new Error('no connection')
      const c: any = await l.call('config/read', {})
      config = c?.config ?? null
    } catch {
      // A list just read goes on with Codex's own default; one kept from before keeps what it said.
      if (modelsCache!.rows.length) return modelsCache!.rows
      config = null
    }
    const ownModel = typeof config?.model === 'string' ? config.model : null
    const ownEffort = typeof config?.model_reasoning_effort === 'string' ? config.model_reasoning_effort : null
    const visible: any[] = modelsRaw!
    const ownVisible = ownModel !== null && visible.some((m) => m.model === ownModel)
    const rows: ModelRow[] = visible.map((m) => {
      const efforts: string[] = Array.isArray(m.supportedReasoningEfforts)
        ? m.supportedReasoningEfforts.map((e: any) => e?.reasoningEffort).filter((e: unknown): e is string => typeof e === 'string')
        : []
      const isDefault = ownVisible ? m.model === ownModel : m.isDefault === true
      const defaultEffort = isDefault && ownVisible && ownEffort !== null && efforts.includes(ownEffort)
        ? ownEffort
        : typeof m.defaultReasoningEffort === 'string' ? m.defaultReasoningEffort : null
      return {
        value: m.model,
        name: String(m.displayName ?? m.model),
        description: typeof m.description === 'string' ? m.description : null,
        efforts, defaultEffort, isDefault,
      }
    })
    modelsCache = { at: modelsCache!.at, rows }
    return rows
  }

  function usageStrip(rec: { id: string; model: string | null }): object {
    const mem = tokens.get(rec.id)
    const total = mem?.total ?? {}
    const cached = Number(total.cachedInputTokens ?? 0)
    const used = mem?.used ?? null
    const window = mem?.window ?? null
    const u = describe()?.usage ?? null
    return {
      model: rec.model,
      modelName: modelsCache?.rows.find((m) => m.value === rec.model)?.name ?? null,
      context: used !== null && window !== null ? { used, window, pct: Math.min(100, Math.round(used / window * 100)), exact: true } : null,
      tokens: {
        input: Math.max(0, Number(total.inputTokens ?? 0) - cached),
        output: Number(total.outputTokens ?? 0),
        cacheRead: cached,
        cacheWrite: Number(total.cacheWriteInputTokens ?? 0),
      },
      agentTokens: 0,
      costUsd: null,
      costExact: false,
      fiveHour: u?.fiveHour ?? null,
      sevenDay: u?.sevenDay ?? null,
      usageSource: u ? 'official' : 'none',
      updatedAt: mem?.at ?? 0,
    }
  }

  // ---- wiring ----

  conn.onConnect(() => rejoinAll())
  conn.onConnect(() => { refreshAccount().catch(() => {}) })
  conn.onConnectionChange(() => {
    if (conn.isLinked()) return
    abortAllAsks()
    // No more pieces come for these items on the lost link.
    for (const lv of lives.values()) dropHeld(lv)
  })
  conn.onConnectionChange(() => announce())

  return {
    // install & state
    check: () => install.check(),
    locate: () => install.locate(),
    isEnabled: conn.isEnabled,
    setEnabled: conn.setEnabled,
    startLink: conn.startLink,
    needLink,
    liveLink,
    isLinked: conn.isLinked,
    socketInUse: conn.socketInUse,
    problem: conn.problem,
    onConnectionChange: conn.onConnectionChange,
    onTurnedOn: conn.onTurnedOn,
    // threads
    knows: (id: string) => threads.has(id),
    record: (id: string) => threads.get(id),
    records: () => threads.list(),
    saveRecord: (t: ThreadRecord) => threads.save(t),
    dropRecord: (id: string) => threads.drop(id),
    isOfferedMode: (m: unknown) => typeof m === 'string' && OFFERED_MODES.includes(m),
    offeredModes: OFFERED_MODES,
    // sessions
    restoreOnBoot,
    startConversation,
    sendPrompt,
    takeFromQueue,
    stopTurn,
    setModelFor,
    setSandboxFor,
    renameThread,
    removeFromList,
    bringBack,
    loadHistory,
    stopFollowing,
    followTerminal,
    // account, usage, models
    describe,
    announce,
    everyFewSeconds,
    refreshAccount,
    listModels,
    usageStrip,
    forTests: {
      dropLink: () => conn.dropLink(),
      forgetTurnClock(id: string): void {
        const lv = live(id)
        lv.turn = null
        lv.lastEnd = 0
      },
      turnOf: (id: string): string | null => lives.get(id)?.turn ?? null,
      /** Live output held back per item: item id → raw characters held. */
      heldOf: (id: string): Record<string, number> => Object.fromEntries([...(lives.get(id)?.held ?? new Map()).entries()].map(([k, h]) => [k, h.text.length])),
    },
  }
}

export type Codex = ReturnType<typeof openCodex>
export type { ChatEvent }
