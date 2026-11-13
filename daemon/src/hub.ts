// Modified by Leonardo Merza, 2026. See NOTICE.
// The daemon's in-memory model: sessions, their events, approvals and usage, plus the
// broadcast to every connected client (docs/PROTOCOL.md).
import { dbg } from './debug-log.ts'
import { questionWords } from './question-words.ts'
import { closeSync, existsSync, openSync, readFileSync, readSync, readdirSync, statSync, fstatSync, lstatSync } from 'node:fs'
import { basename, join } from 'node:path'
import { randomUUID } from 'node:crypto'
import { CLAUDE_DIR, installedClaudeVersion, log, outdatedClaude, projectNameOf, projectSlug, trimText, tail } from './util.ts'
import { fallbackTitle, feedLine, flushAbsorbed, isLauncher, maskSecrets, newParseState, newToolEvent, queueNow, queueView, squash, turnOutput, type Claim, type Ev, type ParseState, type QueuedPrompt, type ToolEv } from './normalize.ts'
import { recordReading, rateFor, type Rate } from './usage-rate.ts'
import { applyLinks, backgroundRunning, endSessionAgents, launchedInBackground, noteProcess } from './agents.ts'
import { getManaged, isSdk, isSubscription, managedSessions, listDevices, settings } from './store.ts'
import type { TermView } from './terms.ts'
import { registryBusy, type Menu } from './term-link.ts'
import { isHiddenCwd } from './term/hidden.ts'
import type { PlanWindow } from './usage-screen.ts'
import type { Blocked, Blocker, LimitNotice } from './blockers.ts'
import { cutByRestart, fromBeforeBoot, noteOpen, runsAgain, startAfterBoot } from './reboot.ts'
import { replacedOf, bringBack, setReplaced, stoppedProcess } from './rewound.ts'
import { deletedOf, setDeleted, undelete } from './deleted.ts'
import { offeredByResume } from './resume-offer.ts'
import { getAccount, noteBlocker, noteHealthy, noteLimitNotice, noteLogin, stillBlocks, usageStale } from './account.ts'
import { folderView } from './files.ts'
import { bypassBlockedByRoot } from './platform.ts'
import { linkOf } from './switch-book.ts'
import { blockedCount, forgetBlocked, noteBlocked, onBlockedChange, sawToolResult, takeRetryGrant } from './blocked.ts'
import { heldView, moveHeld, type HeldView } from './held.ts'
import { clearedFrom, linkCleared, namingTitle } from './cleared.ts'
import { TODO_TOOLS, todoNow, type TodoNow } from './todos.ts'
import { ruleString, type AlwaysChoice, type AlwaysScope } from './always.ts'
import type { Why } from './why.ts'
import { deaths, jobEnd, type JobSeen } from './job-deaths.ts'

export type SessionState = 'starting' | 'working' | 'needs_you' | 'idle' | 'error' | 'ended'
/** The tool call a turn is on (docs/PROTOCOL.md, Session.turn). */
export type TurnStep = { tool: string; command: string | null; startedAt: number; running: number }
/** What the status bar's opened panel says of a turn under way (docs/PROTOCOL.md, Session.turn). */
export type TurnNow = { waitedMs: number; waitingSince: number | null; tokens: number | null; step: TurnStep | null }
export type Session = {
  id: string
  title: string
  cwd: string
  projectName: string
  origin: 'hypernova' | 'terminal'
  state: SessionState
  providerId: string
  model: string | null
  /**
   * Claude Code's reasoning effort ("low"…"max"): what its status line last reported, else what it
   * was started with or last set to from the phone. Null when unknown (Claude Code's default, not
   * reported yet) and for Codex, whose effort goes with its model.
   */
  effort: string | null
  permissionMode: string
  /**
   * The session can switch to Bypass permissions: always for one the daemon runs itself, and for a
   * shared terminal only when Claude Code was started with bypass allowed (else Shift+Tab never
   * reaches it). True too while it is in bypass. The phone dims Bypass when this is false.
   */
  bypassAvailable: boolean
  createdAt: number
  lastActivityAt: number
  /**
   * When its turn started (epoch ms): the moment it went from idle, error or ended to starting,
   * working or needing you, as the daemon saw it, kept through a stop for the owner's answer; null
   * while it isn't in a turn. A session the daemon first sees busy (as after a restart) counts from
   * Claude Code's registry stamp, else from then. The session sheet's "This turn" and Home's
   * Working card's "for 12 min".
   */
  turnStartedAt?: number | null
  /** What the status bar's opened panel says of the turn under way (docs/PROTOCOL.md, Session.turn); absent out of a turn. */
  turn?: TurnNow
  lastText: string | null
  activity: string | null
  pendingApprovalIds: string[]
  /** While it waits on a reply in words (`question`) and nothing else: Claude's question, whole (questionTextOf). Absent otherwise. */
  questionText?: string
  stoppedForAway: boolean
  contextPct: number | null
  costUsd: number | null
  /** Prompts waiting until Claude can take them (Claude Code's queue, or the SDK runner's), oldest first. */
  queue: QueuedPrompt[]
  /** How many: queue.length. */
  queued: number
  /** The shared terminal this session runs in right now, with who has it open. */
  term: TermView | null
  /** A menu or dialog its terminal shows in place of the input box (one with no approval card). */
  menu: Menu | null
  /** Its terminal shows Claude Code's own sign-in (term-link.ts, loginScreen): true only while it does. */
  loginScreen?: boolean
  /** How many agents its main agent started are running now (agents.ts). */
  agentsRunning: number
  /** How many background commands it has running now, as Claude Code's status line counts them (agents.ts); absent while none. */
  shellsRunning?: number
  /** How many of those are Monitors holding it in Working (agents.ts, holdsWorking); absent while none. */
  monitorsRunning?: number
  /** Why Claude can't reply here now (a usage limit, signed out…): set when an API error stopped it, cleared by a real reply. */
  blocked: Blocked | null
  /**
   * Why it ended when nobody ended it: "mac_restart", it was open when the Mac restarted or shut
   * down, recently (reboot.ts), so the phone keeps it on Home to resume. Null otherwise, and
   * whenever it isn't ended.
   */
  endedBy: 'mac_restart' | null
  /**
   * The phone can browse its folder (files.ts): it's there, inside the projects folder, or in the
   * home folder while "Browse outside projects" is on. Follows the setting live. False: the phone
   * hides its file links (and offers the setting where it would help).
   */
  browsable: boolean
  /** Its folder is in the home folder, outside the projects folder (not a key place): the setting opens it. */
  outsideProjects: boolean
  /** "codex": an OpenAI Codex session (codex-link.ts). Absent for Claude Code's, as before Codex. */
  agent?: 'codex'
  /** The session this conversation came from when it switched agents, and the one it went on in (switch-link.ts). */
  switchedFrom?: string
  switchedTo?: string
  /** A `claude agents` job's id (settings.claudeAgents): the phone can stop or delete it there. Absent otherwise. */
  agentJob?: string
  /**
   * With [agentJob]: its process runs (Claude Code's registry has it), idle or not, so `claude stop`
   * has something to stop. False for a job that's done or stopped (only `claude agents`' list has it).
   */
  agentRunning?: boolean
  /**
   * A `claude agents` job whose process runs an older Claude Code than the one installed (it
   * updated itself since): the version it runs (its registry entry's) and the installed one.
   * `claude respawn` puts it on the new one. Absent otherwise, and for a job with no process.
   */
  agentOutdated?: { runs: string; installed: string }
  /**
   * A `claude agents` job Claude Code marked failed (job-deaths.ts): it died (a crash, an error exit,
   * its process gone mid-turn, an API error that ended it), with why in Claude Code's words when it
   * says. Until it works again or is deleted. Absent otherwise. Home's Completed card says it.
   */
  died?: { reason: string | null }
  /** Calls refused without the owner that he hasn't retried or dismissed (blocked.ts): its Blocked tab. */
  blockedCalls: number
  /**
   * A `claude agents` job that ended its turn asking the owner something in words (no dialog: its
   * input box is open): what it asks, as `claude agents` says it. The reply is a prompt like any
   * other, so the phone shows the question rather than "waiting in the terminal". Null otherwise.
   */
  question?: string | null
  /** Fork: prompts held until Claude Code's input box is back (held.ts), oldest first. Absent when none. */
  held?: HeldView[]
  /** One entry of [queue] can be removed or taken out to edit (queue-edit.ts). Absent: a holder started before it could. */
  queueEdit?: true
  /**
   * Open in a terminal Hypernova doesn't hold: Remove from list takes it to History and leaves that terminal
   * and its claude running, and it comes back when that claude works again. Absent otherwise, and from an
   * older daemon, which refuses to remove it.
   */
  removeLeavesOpen?: true
  /**
   * Claude's to-do list in short (todos.ts, [todoNow]): the item under way, done and total. Home's
   * Working card says "Running the tests 3/7" with it. Null when Claude made none.
   */
  todo?: TodoNow | null
}
type Rec = Omit<Session, 'endedBy' | 'browsable' | 'outsideProjects' | 'switchedFrom' | 'switchedTo' | 'agentJob' | 'agentRunning' | 'died' | 'blockedCalls'> & { transcriptPath: string; parse: ParseState | null; offset: number; carry: Buffer; pid: number | null; turnWaits?: { ms: number; since: number | null }; liveTokens?: number; liveAt?: number; liveBase?: number }
/** Run by Codex, not by Claude Code: no transcript, registry, hooks or terminal screen of Claude's to read. */
export const isCodexRec = (r: { agent?: string }) => r.agent === 'codex'

export type Approval = {
  id: string
  sessionId: string
  createdAt: number
  /** When it leaves the phone for nobody answering ([AwayRule]); null when it never does. */
  expiresAt: number | null
  /** At [expiresAt] Hypernova says no ([AwayRule] `deny`): only then has the phone a countdown to show. */
  autoDeny: boolean
  kind: 'tool' | 'question' | 'plan'
  toolName: string
  summary: string
  input: Record<string, unknown>
  reason: string | null
  canAlways: boolean
  /**
   * The allow rules Claude Code suggests for Always, as a settings file writes them
   * (`Bash(npm test *)`), and where it would put them; the phone shows them, editable, on its
   * Always sheet (always.ts). Empty and null when the suggestion holds no rule (a mode, a folder).
   */
  alwaysRules: string[]
  alwaysScope: AlwaysScope | null
  /** Why it asked (why.ts): Claude Code's own reason first, else Hypernova's reading of the rules; null for a question or a plan. */
  why: Why | null
  /** The tool can be allowed for the rest of the session at once (web and read tools). */
  canSession: boolean
  questions: unknown[] | null
  plan: string | null
  /** The agent that asks (one the main agent started), and what it's called; null for the main agent. */
  agentId: string | null
  agentLabel: string | null
}
/** What asks: the approval without what the daemon adds itself. */
export type ApprovalAsk = Omit<Approval, 'id' | 'createdAt' | 'expiresAt' | 'autoDeny' | 'canSession' | 'agentId' | 'agentLabel' | 'alwaysRules' | 'alwaysScope' | 'why'> & {
  agentId?: string | null
  agentLabel?: string | null
  alwaysRules?: string[]
  alwaysScope?: AlwaysScope | null
  why?: Why | null
}
/**
 * What 10 minutes without an answer does to an ask (docs/DECISIONS.md, "Never auto-deny"):
 * `terminal`, Claude Code's hook hands it back to its own dialog (hooks.ts); `deny`, Hypernova says
 * no and the session stops until you're back (Codex, which has no dialog to fall back to); `never`, nothing: it waits for the phone (a session the daemon
 * runs through the SDK, which has no dialog either).
 */
export type AwayRule = 'terminal' | 'deny' | 'never'
/** [always]: with `always`, where its rule goes and which rules, as the owner chose (always.ts); none, Claude Code's suggestion as it is. */
export type Answer = { decision: 'allow' | 'deny' | 'always' | 'session' | 'timeout' | 'terminal'; message?: string; answers?: Record<string, string>; always?: AlwaysChoice }

/**
 * Tools the owner can allow for a whole session with one answer. A research run fetches dozens
 * of sites, and Claude Code asks once per site; commands and edits stay per-command ("Always")
 * or go with a mode.
 */
export const SESSION_TOOLS = new Set(['WebFetch', 'WebSearch', 'Read', 'Glob', 'Grep', 'LS'])
const sessionAllowed = new Map<string, Set<string>>()
/** The owner allowed this tool for the rest of the session (subagents included). */
export const allowedForSession = (sessionId: string, tool: string) => !!sessionAllowed.get(sessionId)?.has(tool)
/** Rules an Always gave for "this session" only (Claude Code holds them; nothing saved), per session. */
const sessionAlways = new Map<string, Set<string>>()
export const forgetSessionAllowed = (sessionId: string) => {
  sessionAllowed.delete(sessionId)
  sessionAlways.delete(sessionId)
}
/** The tools allowed for the rest of the session from the phone (the rules in effect, permission-rules.ts). */
export const sessionAllowedTools = (sessionId: string): string[] => [...(sessionAllowed.get(sessionId) ?? [])]
/** The rules an Always added for this session only (the rules in effect, as the session's own). */
export const sessionAlwaysRules = (sessionId: string): string[] => [...(sessionAlways.get(sessionId) ?? [])]
/** Claude Code's own rule for it, so it stops asking too (session only, nothing saved). */
export const sessionRule = (tool: string) => [{ type: 'addRules', rules: [{ toolName: tool }], behavior: 'allow', destination: 'session' }]
/**
 * An approval waiting. [onScreen]: its Claude Code dialog has shown on the session's shared terminal;
 * [goneLooks]: the looks in a row since it last did (noteDialogOnScreen).
 */
type Pending = { approval: Approval; toolUseId: string | null; resolve: (a: Answer) => void; timer: NodeJS.Timeout | null; away: AwayRule; onScreen?: boolean; goneLooks?: number }

export const AWAY_MS = 10 * 60_000
export const AWAY_MESSAGE =
  "The user didn't respond within 10 minutes and is probably away from their phone. Don't retry or work around this. Stop here and wait until they come back."

export type Window = { pct: number; resetsAt: number }
/** A reading offered to the meter; [pace]: the value the spend pace takes, when not [pct] (a floored one's). */
type Reading = Window & { pace?: number }
/**
 * A model's own weekly limit ("Fable", "Sonnet"), which only Claude Code's /usage screen shows
 * (usage-probe.ts). [resetsAt] is null when the screen gave none.
 */
export type ModelWindow = { label: string; pct: number; resetsAt: number | null }
/**
 * `stale`: signed out (or no plan, or on hold), so the last numbers known, not rolled forward.
 * `source` and `observedAt` are the status line's; [models] come from the usage probe (the daemon
 * always sends them, empty when there are none; optional only for callers that build a Usage).
 * [modelsObservedAt]: when they were last read; [modelsStale]: the last look couldn't read them
 * (the screen said the breakdown was unavailable), so these are the last good ones.
 */
export type Usage = { fiveHour: Window | null; sevenDay: Window | null; rate?: Rate | null; models?: ModelWindow[]; modelsObservedAt?: number | null; modelsStale?: boolean; probe?: ProbeHealth; source: 'official' | 'none' | 'stale'; observedAt: number | null }
/**
 * Whether the usage probe can read /usage (usage-probe.ts): `ok` false after 3 looks in a row that
 * couldn't, since the first of them; the per-model weeks are then the last ones read (stale).
 */
export type ProbeHealth = { ok: boolean; since: number | null }

// ── Clients ───────────────────────────────────────────────────────────────
/** `phone`: a paired device's feed, not the admin feed. `resync`: sends it a fresh snapshot. */
type Client = { send: (s: string) => void; phone?: boolean; resync?: () => void }
const clients = new Set<Client>()
export function addClient(c: Client): () => void {
  clients.add(c)
  return () => clients.delete(c)
}
/**
 * Who hears every message before it's sent (waiting messages, the usage probe). A tap must be quick and never throw.
 */
const taps: ((msg: object) => void)[] = []
export function tapBroadcast(f: (msg: object) => void): void {
  taps.push(f)
}
export function broadcast(msg: object): void {
  for (const t of taps) {
    try {
      t(msg)
    } catch (e) {
      log('broadcast tap failed', e)
    }
  }
  const s = JSON.stringify(msg)
  for (const c of clients) {
    try {
      c.send(s)
    } catch {}
  }
}
export const clientCount = () => clients.size
/** Feeds of paired devices (phones) connected now; the admin feed isn't one. */
export const phoneCount = () => [...clients].filter((c) => c.phone).length

// ── Sessions ──────────────────────────────────────────────────────────────
const sessions = new Map<string, Rec>()

export function transcriptPathFor(cwd: string, id: string): string {
  return join(CLAUDE_DIR, 'projects', projectSlug(cwd), `${id}.jsonl`)
}

export function view(r: Rec): Session {
  const { transcriptPath: _t, parse: _p, offset: _o, carry: _c, pid: _pid, turnWaits: _w, liveTokens: _lt, liveAt: _la, liveBase: _lb, ...rest } = r
  // Only sessions that switched agents carry the links, so nothing changes for the others.
  const link = linkOf(r.id)
  const s: Session = { ...rest, turnStartedAt: rest.turnStartedAt ?? null, endedBy: rest.state === 'ended' && !deletedOf(r.id) && cutByRestart(r.id) ? 'mac_restart' : null, ...folderView(r.cwd), ...(link.from ? { switchedFrom: link.from } : {}), ...(link.to ? { switchedTo: link.to } : {}), ...(agentJobs.has(r.id) ? { agentJob: agentJobs.get(r.id), agentRunning: r.pid != null } : {}), ...(agentDied.has(r.id) ? { died: { reason: agentDied.get(r.id) ?? null } } : {}), blockedCalls: blockedCount(r.id), ...heldView(r.id), ...(r.term?.unqueue || agentJobs.has(r.id) || isSdk(r.id) || isCodexRec(r) ? { queueEdit: true } : {}), ...(inForeignTerminal(r) ? { removeLeavesOpen: true as const } : {}), todo: r.todo ?? null }
  const pendingApprovalIds = [...pending.values()].filter((p) => p.approval.sessionId === r.id).map((p) => p.approval.id)
  const asked = pendingApprovalIds.length || r.menu?.permission ? null : questionTextOf(r)
  return { ...s, blocked: resume.view(s), bypassAvailable: s.bypassAvailable || s.permissionMode === 'bypassPermissions', pendingApprovalIds, ...(asked ? { questionText: asked } : {}) }
}

/**
 * Session [r] waits on a reply in words (`question`; not a sign-in): Claude's question, whole, from its
 * last words (question-words.ts), else from its last line when that wasn't cut, else `question` itself.
 */
function questionTextOf(r: Rec): string | null {
  const q = r.question
  if (!q || LOGIN_NEEDS.test(q)) return null
  const events = r.parse?.events ?? []
  let last: string | null = null
  for (let k = events.length - 1; k >= 0 && last === null; k--) {
    const e = events[k]!
    if (e.kind === 'user') break
    if (e.kind === 'assistant' && !e.streaming && /\S/.test(e.text)) last = e.text
  }
  return questionWords(last) ?? (r.lastText && !r.lastText.endsWith('…') ? questionWords(r.lastText) : null) ?? q
}

/**
 * Carrying on after a limit (resume.ts) hears of each session's blocks, replies and Claude Code's
 * limit notices, and adds its state to the block a session shows (`blocked.resume`).
 */
type ResumeHooks = {
  blocked: (id: string, b: Blocked | null, at: number) => void
  replied: (id: string, at: number) => void
  noticed: (id: string, n: LimitNotice, at: number) => void
  view: (s: Session) => Blocked | null
}
let resume: ResumeHooks = { blocked: () => {}, replied: () => {}, noticed: () => {}, view: (s) => s.blocked }
export function resumeWith(h: ResumeHooks): void {
  resume = h
}

export function getSession(id: string): Rec | undefined {
  return sessions.get(id)
}

export const listSessionRecs = (): Rec[] => [...sessions.values()]

// Its Blocked tab changed: the session again, for every client (blocked.ts). The count is read as
// it's sent, so upsertSession would see nothing new.
onBlockedChange((id) => {
  const r = sessions.get(id)
  if (r) broadcast({ t: 'session', session: view(r) })
})

/** Sessions added in bulk (History's older transcripts): no message for each, a snapshot once they're all in. */
let quietUpserts = false

export function listSessions(): Session[] {
  return [...sessions.values()].map(view).sort((a, b) => b.lastActivityAt - a.lastActivityAt)
}

export function upsertSession(id: string, patch: Partial<Rec> & { cwd?: string }): Rec {
  // Taken off Home (deleted.ts): it's History's, whatever comes in late about it (a stopped turn's
  // last words, a claude on its way out), until something resumes it.
  if (deletedOf(id) && patch.state !== 'ended') patch = { ...patch, state: 'ended', activity: null }
  let r = sessions.get(id)
  const was = r?.state ?? null
  // A session seen for the first time is news in itself, changed or not.
  let before = ''
  if (r && !quietUpserts) before = JSON.stringify(view(r))
  else if (!r) {
    const cwd = patch.cwd ?? process.env.HOME ?? '/'
    const m = getManaged(id)
    r = {
      id,
      // Emptied into by /clear: the card keeps the session's name until its first message names it.
      title: m?.title ?? sessions.get(clearedFrom(id) ?? '')?.title ?? 'New session',
      cwd,
      projectName: projectNameOf(cwd),
      origin: m ? 'hypernova' : 'terminal',
      state: 'idle',
      providerId: m?.providerId ?? 'anthropic',
      model: m?.model ?? null,
      effort: m?.effort ?? null,
      permissionMode: m?.permissionMode ?? 'default',
      bypassAvailable: !!m && m.engine !== 'term' && !bypassBlockedByRoot(),
      createdAt: m?.createdAt ?? Date.now(),
      lastActivityAt: Date.now(),
      lastText: null,
      activity: null,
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
      offset: 0,
      carry: Buffer.alloc(0),
      pid: null,
    }
    // A session a rewind replaced stays out of every list, whatever comes in late about it (a
    // stopped turn's last words, a claude on its way out): the caller gets a record nobody sees.
    if (!replacedOf(id)) sessions.set(id, r)
  }
  const turnSoFar = inTurn(r.state) ? (r.turnStartedAt ?? null) : null
  Object.assign(r, patch)
  if (was === null && !quietUpserts) dbg('session', 'new', { session: id, origin: r.origin, state: r.state })
  else if (was !== null && was !== r.state) dbg('session', 'state', { session: id, from: was, to: r.state })
  // The turn's clock: from the moment it went into a turn (or the better time the patch brings:
  // Claude Code's registry stamp), kept through a stop for the owner's answer, until it's out of it.
  if (patch.state) {
    r.turnStartedAt = !inTurn(patch.state) ? null : (patch.turnStartedAt ?? turnSoFar ?? Date.now())
    noteTurnState(r, turnSoFar == null)
  }
  // Running again (a prompt resumed it): no longer one a restart of the Mac cut short.
  if (patch.state && patch.state !== 'ended') runsAgain(id)
  // Ended: no dialog of its own waits any more.
  if (patch.state === 'ended') clearHandBack(id)
  if (patch.cwd) {
    r.projectName = projectNameOf(patch.cwd)
    if (!patch.transcriptPath) r.transcriptPath = transcriptPathFor(patch.cwd, id)
  }
  if (quietUpserts) return r
  const after = view(r)
  if (JSON.stringify(after) !== before && sessions.get(id) === r) broadcast({ t: 'session', session: after })
  return r
}

/** In a turn: starting, working, or stopped in it for the owner's answer. */
function inTurn(s: SessionState): boolean {
  return s === 'starting' || s === 'working' || s === 'needs_you'
}

/**
 * Session.turn's clock: the stops for the owner's answer, as they start and end, which Claude Code's
 * spinner doesn't count (measured on 2.1.317: 6s before a dialog that stood 25 seconds, 7s after it).
 * A new turn starts its count, tokens and steps afresh.
 */
function noteTurnState(r: Rec, newTurn: boolean): void {
  if (newTurn || !inTurn(r.state)) {
    r.turnWaits = { ms: 0, since: null }
    r.liveTokens = r.liveAt = r.liveBase = undefined
  }
  if (!inTurn(r.state)) {
    toolStarts.delete(r.id)
    r.turn = undefined
    return
  }
  const w = (r.turnWaits ??= { ms: 0, since: null })
  if (r.state === 'needs_you') w.since ??= Date.now()
  else if (w.since != null) {
    w.ms += Math.max(0, Date.now() - w.since)
    w.since = null
  }
  r.turn = turnNow(r)
}

/** When each tool call under way really started, by session: Claude Code runs several of one reply in turn, and says so as each starts (PreToolUse). */
const toolStarts = new Map<string, Map<string, number>>()

/** The call Claude is on and how many commands run with it, from the session's events (one of theirs running, this turn's). */
function stepNow(r: Rec): TurnStep | null {
  const evs = r.parse?.events ?? []
  const starts = toolStarts.get(r.id)
  // A call some older turn left "running" (its claude was killed) isn't this one's: a reply's calls are logged a moment before the turn's state says so.
  const from = (r.turnStartedAt ?? 0) - 5000
  let at = -1
  let on: ToolEv | null = null
  let running = 0
  for (let i = evs.length - 1, n = 0; i >= 0 && n < 400; i--, n++) {
    const e = evs[i]!
    if (e.kind !== 'tool' || e.status !== 'running' || e.ts < from) continue
    // Running in the background: not a step of this turn (the session sheet's Agents tab has those).
    if (isLauncher(e.name) && launchedInBackground(r.id, e.id)) continue
    const began = starts?.size ? starts.get(e.id) : e.ts
    if (began == null) continue
    if (typeof e.input.command === 'string') running++
    if (began > at) {
      at = began
      on = e
    }
  }
  if (!on) return null
  const command = typeof on.input.command === 'string' && on.input.command.trim() ? maskSecrets(on.input.command) : null
  return { tool: on.name, command, startedAt: at, running }
}

/** Session.turn as it stands. */
function turnNow(r: Rec): TurnNow {
  const w = r.turnWaits ?? { ms: 0, since: null }
  // A count from a prompt well before this turn started is the last turn's: this one's lines aren't read yet.
  const read = r.parse && r.parse.turnAt >= (r.turnStartedAt ?? 0) - 2000 ? turnOutput(r.parse) : 0
  const tokens = Math.max(read, r.liveTokens ?? 0)
  return { waitedMs: w.ms, waitingSince: w.since, tokens: tokens > 0 ? tokens : null, step: stepNow(r) }
}

/** Session.turn worked out again after a transcript line or a tool's event; clients hear only when it says something new. */
function refreshTurn(r: Rec): void {
  if (!inTurn(r.state)) return
  const t = turnNow(r)
  if (JSON.stringify(t) !== JSON.stringify(r.turn ?? null)) upsertSession(r.id, { turn: t })
}

/** The least time between two readings of a spinner's tokens that reach the clients (the screen is looked at every 800 ms). */
const SCREEN_TOKENS_MS = 5000
/**
 * Tokens read off a shared terminal's spinner (term-link.ts, spinnerOf): ahead of the transcript
 * while a reply is being written, where the transcript has nothing of it until a block is whole.
 * One reading in 5 seconds at most, so a long reply isn't a broadcast per look. A reading whose own
 * time is well past this turn's was taken before the turn changed: it's the last turn's tokens.
 */
export function noteScreenTokens(id: string, tokens: number, seconds: number | null = null): void {
  const r = sessions.get(id)
  if (!r || !inTurn(r.state)) return
  const now = Date.now()
  const w = r.turnWaits
  const turnS = (now - (r.turnStartedAt ?? now) - (w?.ms ?? 0)) / 1000
  if (seconds != null && seconds > turnS + 3) return
  if (now - (r.liveAt ?? 0) < SCREEN_TOKENS_MS) return
  r.liveAt = now
  r.liveTokens = tokens
  refreshTurn(r)
}

/**
 * Codex's own count, which has no spinner or transcript to read: its thread's output tokens so far
 * and those of the request just done ([last]). The first report of a turn says where the turn began.
 */
export function noteThreadOutput(id: string, total: number, last: number): void {
  const r = sessions.get(id)
  if (!r || !inTurn(r.state) || !(total >= 0)) return
  r.liveBase ??= total - (last >= 0 ? last : 0)
  r.liveTokens = total - r.liveBase
  refreshTurn(r)
}

/** Claude's to-do list in short (Session.todo), worked out again after a to-do tool's event. */
function refreshTodo(r: Rec): void {
  if (!r.parse) return
  const t = todoNow(r.parse.events)
  if (JSON.stringify(t) !== JSON.stringify(r.todo ?? null)) upsertSession(r.id, { todo: t })
}
const isTodoEvent = (ev: Ev | undefined) => ev?.kind === 'tool' && TODO_TOOLS.has(ev.name)

export function setState(id: string, state: SessionState, activity?: string | null): void {
  const r = sessions.get(id)
  if (!r) return
  // Claude Code's own permission dialog is on its screen (terms.ts, watchMenus): it needs you
  // until that closes, whatever another agent's tool call says meanwhile.
  if (state === 'working' && r.menu?.permission && r.state === 'needs_you') return
  const patch: Partial<Rec> = { state, lastActivityAt: Date.now() }
  if (activity !== undefined) patch.activity = activity
  if (state === 'idle' || state === 'ended') patch.activity = null
  upsertSession(id, patch)
}

/** A fresh history for a session, whose queued prompts claim the phone sends they came from. */
function freshParse(r: Rec): ParseState {
  const st = newParseState()
  st.claim = (content, ts) => claimPaste(r.term?.id, content, ts)
  st.claimRewritten = (ts) => claimRewritten(r.term?.id, ts)
  return st
}

/** Load (or reload) a session's history from its transcript. */
export function ensureParsed(r: Rec): ParseState {
  if (r.parse) return r.parse
  r.parse = freshParse(r)
  r.offset = 0
  r.carry = Buffer.alloc(0)
  // Read the whole file in 8 MB steps (big sessions can be tens of MB).
  for (let i = 0; i < 64; i++) {
    const before = r.offset
    readNew(r, true)
    if (r.offset === before) break
  }
  // Claude Code holds no queue while it's idle: what's left was read from before we watched
  // (its way out wasn't logged, or not in a shape we know). Prompts Claude took whose lines
  // aren't written yet show now.
  const st = r.parse
  flushAbsorbed(st, Infinity)
  if (st.queue.length && !registryBusy(r.pid)) st.queue = []
  st.queueChanged = true
  publishQueue(r)
  refreshTodo(r)
  refreshTurn(r)
  return st
}

/**
 * The session shows its queue as read so far. After the events read with it: a prompt Claude
 * took shows as its event before it leaves the queue, so it never vanishes in between.
 */
function publishQueue(r: Rec): void {
  const st = r.parse
  if (!st?.queueChanged) return
  st.queueChanged = false
  // An SDK session's queue is the runner's own (its transcript logs no prompt text), a Codex one's
  // the daemon's (codex-link.ts).
  if (isSdk(r.id) || isCodexRec(r)) return
  const queue = queueView(queueNow(st))
  upsertSession(r.id, { queue, queued: queue.length })
}

/** Empty a session's queue (Claude Code is idle, so nothing waits in it any more). */
function clearQueue(r: Rec): void {
  if (r.parse) {
    r.parse.queue = []
    for (const a of r.parse.absorbed.values()) a.entry = null
  }
  upsertSession(r.id, { queue: [], queued: 0 })
}

/**
 * Read new transcript bytes; returns ids of events that changed. [quiet]: a history read in bulk,
 * whose agents the phone asks for whole rather than one message each.
 */
function readNew(r: Rec, quiet = false): Set<string> {
  const touched = new Set<string>()
  if (!r.parse || !existsSync(r.transcriptPath)) return touched
  let rewoundAway = false
  // Whose an API error is: the owner's Claude account, or another provider's; before the session
  // moved to this provider ("Continue on…"), the one it ran on then.
  r.parse.builtIn = isSubscription(r.providerId)
  const m = getManaged(r.id)
  r.parse.movedAt = m?.providerAt ?? 0
  r.parse.builtInBefore = m?.providerFrom ? isSubscription(m.providerFrom) : r.parse.builtIn
  let fd: number | null = null
  try {
    fd = openSync(r.transcriptPath, 'r')
    const size = fstatSync(fd).size
    if (size < r.offset) {
      // Rewritten in place: start over.
      r.parse = freshParse(r)
      r.offset = 0
      r.carry = Buffer.alloc(0)
    }
    if (size === r.offset) return touched
    const buf = Buffer.alloc(Math.min(size - r.offset, 8 * 1024 * 1024))
    const n = readSync(fd, buf, 0, buf.length, r.offset)
    r.offset += n
    // Split on newline bytes and decode whole lines only, so a multi-byte character split
    // across reads isn't garbled.
    const bytes = Buffer.concat([r.carry, buf.subarray(0, n)])
    const lastNl = bytes.lastIndexOf(0x0a)
    r.carry = lastNl >= 0 ? Buffer.from(bytes.subarray(lastNl + 1)) : bytes
    const lines = lastNl >= 0 ? bytes.subarray(0, lastNl).toString('utf8').split('\n') : []
    for (const line of lines) {
      if (!line) continue
      let o: any
      try {
        o = JSON.parse(line)
      } catch {
        continue
      }
      const before = r.parse.events.length
      feedLine(r.parse, o)
      // Claude Code's own /rewind, typed in the terminal: this line goes on from an earlier point, and the
      // turns after it (the end of the list) are off the conversation (docs/PROTOCOL.md, "A rewind in the
      // terminal"). Every client takes them back.
      const dropped = r.parse.dropped.splice(0)
      for (const id of dropped) {
        touched.delete(id)
        if (!quiet) broadcast({ t: 'event.removed', sessionId: r.id, id })
      }
      if (dropped.length) rewoundAway = true
      for (const ev of r.parse.events.slice(before - dropped.length)) touched.add(ev.id)
      for (const id of touchedIds(o)) touched.add(id)
      // Earlier events this line changed (a command that turned out to be a skill).
      for (const id of r.parse.changed) touched.add(id)
      r.parse.changed.clear()
    }
  } catch (e) {
    log('transcript read failed', r.transcriptPath, e)
  } finally {
    if (fd != null) closeSync(fd)
  }
  const st = r.parse
  if (st) {
    // Calls refused without the owner, and calls that ran after all (blocked.ts).
    for (const id of touched) {
      const ev = st.byId.get(id)
      if (ev?.kind === 'tool') sawToolResult(r.id, ev)
    }
    // Agents and workflows the lines linked, and task ends (agents.ts).
    if (st.links.length) applyLinks(r.id, st.links.splice(0), quiet)
    // A turn the transcript shows starting after the main agent's Stop: it works again.
    if (st.turnAt) mainActive(r.id, st.turnAt)
    const patch: Partial<Rec> = {}
    const title = st.title ?? namingTitle(fallbackTitle(st))
    if (title && r.title !== trimText(title, 80)) patch.title = trimText(title, 80) ?? r.title
    if (st.lastText && r.lastText !== trimText(st.lastText, 200)) patch.lastText = trimText(st.lastText, 200)
    // Rewound to before the first reply: no last words are left.
    else if (rewoundAway && !st.lastText && r.lastText) patch.lastText = null
    // The model it uses now, from every reply and every /model since (the alias it started with,
    // "opus", gives way to the id). Only news changes it: the status line may know better meanwhile.
    if (st.model && (st.model !== modelSeen.get(r.id) || !r.model)) {
      modelSeen.set(r.id, st.model)
      if (!sameModel(st.model, r.model)) patch.model = st.model
    }
    if (Object.keys(patch).length) upsertSession(r.id, patch)
    applyAccount(r, st)
    refreshTurn(r)
  }
  return touched
}

// ── Its model ─────────────────────────────────────────────────────────────
/** The model each session's transcript said last, so a read that says nothing new changes nothing. */
const modelSeen = new Map<string, string>()
/** The model each session's status line said last. */
const statusModels = new Map<string, string>()
/** The same model, the 1M window or not ("claude-opus-5-5[1m]" is "claude-opus-5-5"). */
export const sameModel = (a: string | null | undefined, b: string | null | undefined) => !!a && !!b && a.replace(/\[1m\]$/i, '').toLowerCase() === b.replace(/\[1m\]$/i, '').toLowerCase()

/**
 * The model session [id]'s status line names ([at]: when its file was written). Claude Code
 * repaints it right after a /model, before any reply: a change it shows, newer than what the
 * transcript last said, is the session's model now (its "[1m]" kept, which replies never carry).
 */
export function noteStatusModel(id: string, model: unknown, at: number): void {
  if (typeof model !== 'string' || !model.trim()) return
  const r = sessions.get(id)
  if (!r) return
  const prev = statusModels.get(id)
  statusModels.set(id, model)
  if (prev === model || at < (r.parse?.modelAt ?? 0)) return
  if (model !== r.model && (!sameModel(model, r.model) || /\[1m\]$/i.test(model))) upsertSession(id, { model })
}

/** When the phone last set each session's effort: a status line written before then is older news. */
const effortSetAt = new Map<string, number>()
export const noteEffortSet = (id: string, at = Date.now()): void => void effortSetAt.set(id, at)
/**
 * Claude Code's status line says the effort it runs at (`effort.level`, 2.1.314; its own default
 * too, and a /effort typed in the terminal): the session shows that, unless the phone set one after
 * the line was written ([at]: the file's time).
 */
export function noteStatusEffort(id: string, level: unknown, at: number): void {
  if (typeof level !== 'string' || !/^[a-z]{2,16}$/.test(level)) return
  const r = sessions.get(id)
  if (!r || isCodexRec(r) || r.effort === level || at < (effortSetAt.get(id) ?? 0)) return
  upsertSession(id, { effort: level })
}

// ── What stops Claude (docs/PROTOCOL.md, "Account") ──────────────────────
/** The parser's blocker each session last showed (so a reread changes nothing), and when it stopped the session. */
const blockerKeys = new Map<string, string>()
const blockedAt = new Map<string, number>()

/** What a read told the account (API errors, replies, sign-ins, limit notices), then why this session can't reply. */
function applyAccount(r: Rec, st: ParseState): void {
  // Claude Code writes its limit notice a moment after the error, so one read often holds both.
  // The resume they're about is made when the block is set below: the notices are told to it
  // after that, in order, or an "armed" one would find nothing to arm.
  const notices: Array<{ notice: LimitNotice; at: number }> = []
  for (const n of st.account.splice(0)) {
    if (n.kind === 'blocker') noteBlocker(n.blocker, { at: n.at, sessionId: r.id, providerId: r.providerId })
    else if (n.kind === 'healthy') {
      noteHealthy(r.providerId, n.at, n.model)
      resume.replied(r.id, n.at)
      // Stopped by a StopFailure hook, whose error the transcript may not show yet: a reply since undoes it.
      if (r.blocked && n.at > (blockedAt.get(r.id) ?? 0)) setBlocked(r.id, null)
    } else if (n.kind === 'login') noteLogin(n.at)
    else {
      noteLimitNotice(n.notice, n.at)
      notices.push(n)
    }
  }
  const key = st.blocker ? JSON.stringify(st.blocker) : ''
  if ((blockerKeys.get(r.id) ?? '') !== key) {
    blockerKeys.set(r.id, key)
    setBlocked(r.id, st.blocker?.blocked ?? null, st.blocker?.at)
  }
  for (const n of notices) resume.noticed(r.id, n.notice, n.at)
}

/**
 * Why Claude can't reply in session [id] (null: it can), as of [at] when it stopped. One that no
 * longer holds (its reset passed, the account works again) isn't shown. Stopped just now while
 * it showed working: it's idle (the registry may not say so yet), not failed.
 */
export function setBlocked(id: string, b: Blocked | null, at = Date.now()): void {
  const r = sessions.get(id)
  if (!r) return
  const next = b && stillBlocks(b, r.providerId, at) ? b : null
  if (next) blockedAt.set(id, at)
  else blockedAt.delete(id)
  const patch: Partial<Rec> = {}
  if (JSON.stringify(next) !== JSON.stringify(r.blocked)) {
    patch.blocked = next
    resume.blocked(id, next, at)
  }
  if (next && r.state === 'working' && Date.now() - at < 120_000) Object.assign(patch, { state: 'idle', activity: null, lastActivityAt: Date.now() })
  if (Object.keys(patch).length) upsertSession(id, patch)
}

/** Sessions whose blocker no longer holds say so (the account or a provider changed, a reset passed). */
export function reviewBlocked(): void {
  for (const r of sessions.values()) if (r.blocked && !stillBlocks(r.blocked, r.providerId, blockedAt.get(r.id) ?? 0)) setBlocked(r.id, null)
}

/**
 * An API error stopped session [id], reported by a StopFailure hook or the SDK: the account (or
 * its provider) hears of it, and the session says why it stopped.
 */
export function blockSession(id: string, b: Blocker, at = Date.now()): void {
  const r = sessions.get(id)
  if (!r) return
  noteBlocker(b, { at, sessionId: id, providerId: r.providerId })
  if (b.kind) setBlocked(id, { kind: b.kind, text: b.text, resetsAt: b.resetsAt, autoResumeAt: null }, at)
}

/** Claude replied in session [id] (from [model], to a request sent at [at]): nothing stops it. */
export function sessionHealthy(id: string, at: number, model: string): void {
  const r = sessions.get(id)
  if (!r) return
  noteHealthy(r.providerId, at, model)
  resume.replied(id, at)
  if (r.blocked) setBlocked(id, null)
}

function touchedIds(o: any): string[] {
  const out: string[] = []
  const c = o?.message?.content
  if (Array.isArray(c)) for (const b of c) {
    if (b?.type === 'tool_result' && b.tool_use_id) {
      out.push(b.tool_use_id)
      resolveByToolUse(b.tool_use_id) // the terminal answered (allowed or denied) this tool's approval
    }
    if (b?.type === 'tool_use' && b.id) out.push(b.id)
    if (b?.type === 'text' && o.message?.id) out.push(`t:${o.message.id}`)
  }
  return out
}

export function eventsFor(id: string, limit = 400): Ev[] {
  const r = sessions.get(id)
  if (!r) return []
  const st = ensureParsed(r)
  return st.events.slice(-limit)
}

/** Add or replace an event and tell clients. */
export function putEvent(sessionId: string, ev: Ev): void {
  const r = sessions.get(sessionId)
  if (!r) return
  const st = ensureParsed(r)
  if (!st.byId.has(ev.id)) st.events.push(ev)
  else {
    const i = st.events.findIndex((e) => e.id === ev.id)
    if (i >= 0) st.events[i] = ev
  }
  st.byId.set(ev.id, ev)
  broadcast({ t: 'event', sessionId, event: ev })
  if (isTodoEvent(ev)) refreshTodo(r)
  if (ev.kind === 'tool') refreshTurn(r)
}

/** A read of session [id]'s transcript now, not at the next poll: what its queue holds this moment (queue-edit.ts). */
export function readQueueNow(id: string): void {
  const r = sessions.get(id)
  if (!r?.parse) return
  for (const t of readNew(r)) emitEvent(id, t)
  publishQueue(r)
}

/** One last read of a terminal session's transcript (lines written just before it ended). */
export function finalRead(id: string): void {
  const r = sessions.get(id)
  if (!r?.parse) return
  const touched = readNew(r)
  for (const t of flushAbsorbed(r.parse, Infinity)) touched.add(t)
  for (const t of touched) emitEvent(id, t)
  publishQueue(r)
}

/** Copy a parent session's history into a fork, which starts with the same conversation. */
export function seedFrom(id: string, parentId: string): void {
  const r = sessions.get(id)
  const p = sessions.get(parentId)
  if (!r || !p) return
  const src = ensureParsed(p)
  const st = ensureParsed(r)
  st.events = [...src.events.map((e) => ({ ...e })), ...st.events]
  st.byId = new Map(st.events.map((e) => [e.id, e]))
}

/**
 * A session's history read whole from elsewhere (a Codex thread): it takes the place of what the
 * session held, without a message per event. Events made since it was asked for stay after it.
 */
export function loadHistory(id: string, events: Ev[]): void {
  const r = sessions.get(id)
  if (!r) return
  const st = ensureParsed(r)
  const known = new Set(events.map((e) => e.id))
  st.events = [...events, ...st.events.filter((e) => !known.has(e.id))]
  st.byId = new Map(st.events.map((e) => [e.id, e]))
}

export function emitEvent(sessionId: string, id: string): void {
  const r = sessions.get(sessionId)
  const ev = r?.parse?.byId.get(id)
  if (ev) broadcast({ t: 'event', sessionId, event: ev })
  // An SDK session's results, and those the hooks bring before the transcript does (blocked.ts).
  if (ev?.kind === 'tool' && r && !isCodexRec(r)) sawToolResult(sessionId, ev)
  // Its to-do list moved on (a transcript line, a hook's result, the SDK's message).
  if (r && isTodoEvent(ev)) refreshTodo(r)
  if (r && ev?.kind === 'tool') refreshTurn(r)
}

export function notice(sessionId: string, text: string, tone: 'info' | 'warn' | 'error' = 'info'): void {
  putEvent(sessionId, { id: `n:${randomUUID()}`, kind: 'notice', ts: Date.now(), text, tone })
}

/** Take an event the daemon made (a notice that no longer holds) out of the session, and tell clients. */
export function dropEvent(sessionId: string, id: string): void {
  const st = sessions.get(sessionId)?.parse
  if (!st?.byId.delete(id)) return
  st.events = st.events.filter((e) => e.id !== id)
  broadcast({ t: 'event.removed', sessionId, id })
}

/**
 * How long a prompt Claude took from the queue waits for its step's lines (as a rule written
 * just after) before it shows from its queue entry.
 */
const ABSORBED_MS = 3000

/** Poll transcripts of live sessions Claude Code runs on its own (terminals) for new lines. */
export function pollTranscripts(): void {
  for (const r of sessions.values()) {
    if (isSdk(r.id) || isCodexRec(r) || !r.parse) continue
    if (r.state !== 'ended') {
      const touched = readNew(r)
      // A prompt Claude took from the queue 3 s ago whose step's lines are still held up.
      for (const id of flushAbsorbed(r.parse, Date.now() - ABSORBED_MS)) touched.add(id)
      for (const id of touched) emitEvent(r.id, id)
      publishQueue(r)
      if (touched.size) upsertSession(r.id, { lastActivityAt: Date.now() })
    }
    // Claude Code never holds a queue while it's idle: entries still here missed their way out
    // (a line in a shape we don't know). They go once it has been idle, and quiet, for 3 s: a
    // turn ends before the queue's next prompt starts the next one. So do prompts whose text
    // wasn't logged, which the session doesn't show.
    const left = r.queue.length || r.parse.queue.length
    if (left && (r.state === 'ended' || (r.state === 'idle' && Date.now() - r.lastActivityAt > 3000 && !registryBusy(r.pid)))) clearQueue(r)
  }
}

// ── Prompts the phone typed while Claude worked ──────────────────────────
// Claude Code logs a queued prompt with its text and no id. The daemon notes each prompt it
// types for a phone send, and a queue entry claims the oldest one typed into its terminal in
// the last minute with the same text (a paste's tags already off, a "!" line's "!" aside). An
// entry logged without text (queued while no model turn runs) borrows the oldest one noted at or
// before its own time, and its text, until the send's own entry shows up (normalize.ts, `lent`).
// A prompt typed while Claude was idle has no queue entry; one a hook of Claude Code's rewrote on
// the way in (a spellcheck plugin) no longer has the send's text either, so it claims the send
// typed just before it ([keepTyped], [claimRewritten]).
type Paste = { clientId: string; text: string; raw: string; bash: boolean; at: number; until?: number; typed?: boolean }
const pastes = new Map<string, Paste[]>()
const PASTE_MS = 60_000

/** The daemon is about to type [text], sent by the phone as [clientId], into terminal [termId]. */
export function notePaste(termId: string, clientId: string, text: string): void {
  const now = Date.now()
  const list = (pastes.get(termId) ?? []).filter((p) => now - p.at < PASTE_MS)
  list.push({ clientId, text: squash(text), raw: text.trim(), bash: text.trimStart().startsWith('!'), at: now })
  pastes.set(termId, list)
}

/**
 * It wasn't typed after all, or Claude Code didn't queue it: no queue entry may claim it. With
 * [afterMs], it was queued: Claude Code logs its entry at once, so it stays claimable only that
 * long, not for the rest of the minute, when a prompt typed on the Mac might take its name.
 */
export function forgetPaste(termId: string, clientId: string, afterMs = 0): void {
  const list = pastes.get(termId)
  if (!list) return
  if (afterMs > 0) {
    const until = Date.now() + afterMs
    for (const p of list) if (p.clientId === clientId) p.until = until
  } else pastes.set(termId, list.filter((p) => p.clientId !== clientId))
}

/**
 * It started a turn rather than being queued: no queue entry may claim it, but a prompt Claude
 * Code logs as rewritten may, for [ms] (a hook may take seconds before the prompt is logged).
 */
export function keepTyped(termId: string, clientId: string, ms: number): void {
  const until = Date.now() + ms
  for (const p of pastes.get(termId) ?? []) if (p.clientId === clientId) Object.assign(p, { until, typed: true })
}

/**
 * The phone send a prompt that a hook of Claude Code's rewrote (logged at [ts]) came from: the
 * oldest typed into terminal [termId] at or before it that wasn't queued. Null when none (typed on
 * the Mac).
 */
export function claimRewritten(termId: string | null | undefined, ts: number): Claim | null {
  const list = termId ? pastes.get(termId) : undefined
  if (!list) return null
  const now = Date.now()
  // Typed, or still being typed (the holder hasn't answered yet); not one Claude Code queued.
  const i = list.findIndex((p) => now - p.at < PASTE_MS && p.at <= ts && (p.typed ? now <= p.until! : p.until === undefined))
  if (i < 0) return null
  const p = list.splice(i, 1)[0]!
  return { clientId: p.clientId, bash: p.bash, text: p.raw }
}

/**
 * The phone send a prompt just queued (at [ts]) in terminal [termId] came from, taken, whether it
 * was a "!" line (Claude Code queues one without its "!"), and its text; null when none (typed on
 * the Mac). [content] null: Claude Code logged the prompt without its text, so it takes the oldest
 * send noted at or before it (typing is one prompt at a time, in order).
 */
export function claimPaste(termId: string | null | undefined, content: string | null, ts = Date.now()): Claim | null {
  const list = termId ? pastes.get(termId) : undefined
  if (!list) return null
  const now = Date.now()
  const live = (p: Paste) => now - p.at < PASTE_MS && !p.typed && (p.until === undefined || now <= p.until)
  const s = content === null ? null : squash(content)
  // Without text, only a send noted at or before the entry's own time. The daemon notes a send
  // before typing it, and Claude Code stamps its entry as Enter goes in, later, on the same
  // clock. So an entry stamped earlier is never the send's: a prompt typed on the Mac as a turn
  // ended, or an old entry read again.
  const i = list.findIndex((p) => live(p) && (s === null ? p.at <= ts : p.text === s))
  if (i < 0) return null
  const p = list.splice(i, 1)[0]!
  return { clientId: p.clientId, bash: p.bash, text: p.raw }
}

/**
 * One of the session's tools is running (its PreToolUse came, its PostToolUse hasn't): looked
 * for back to the prompt that started the turn.
 */
export function toolRunning(id: string): boolean {
  const evs = sessions.get(id)?.parse?.events ?? []
  for (let i = evs.length - 1, n = 0; i >= 0 && n < 400; i--, n++) {
    const e = evs[i]!
    // An agent's or a workflow's call launched in the background runs as long as it does, while the
    // turn moves on. A foreground agent's call holds the turn like any tool.
    if (e.kind === 'tool' && e.status === 'running' && !(isLauncher(e.name) && launchedInBackground(id, e.id))) return true
    if (e.kind === 'user' || e.kind === 'result') return false
  }
  return false
}

// ── Tool events from hooks or the SDK, with live Bash output ─────────────
export function startTool(sessionId: string, toolUseId: string, name: string, input: Record<string, unknown>): ToolEv {
  const r = sessions.get(sessionId)!
  const st = ensureParsed(r)
  let ev = st.byId.get(toolUseId) as ToolEv | undefined
  let starts = toolStarts.get(sessionId)
  if (!starts) toolStarts.set(sessionId, (starts = new Map()))
  starts.set(toolUseId, Date.now())
  if (!ev) {
    ev = newToolEvent(toolUseId, name, input, Date.now())
    putEvent(sessionId, ev)
  } else refreshTurn(r)
  if (name === 'Bash') watchBashOutput(sessionId, ev)
  return ev
}

const TASKS_BASE = `/private/tmp/claude-${process.getuid?.() ?? 501}`
function watchBashOutput(sessionId: string, ev: ToolEv): void {
  const t0 = Date.now() - 3000
  let fd: number | null = null
  let pos = 0
  let text = ''
  let lastSent = 0
  let tries = 0
  let claimedPath: string | null = null
  const timer = setInterval(() => {
    try {
      if (ev.status !== 'running' || tries++ > 6000) {
        clearInterval(timer)
        if (fd != null) closeSync(fd)
        if (claimedPath) claimed.delete(claimedPath)
        return
      }
      if (fd == null) {
        for (const slug of safeReaddir(TASKS_BASE)) {
          const dir = join(TASKS_BASE, slug, sessionId, 'tasks')
          for (const f of safeReaddir(dir)) {
            // A shell command's own ("b…"): agents' ("a…", a link to their transcript) and
            // workflows' ("w…") outputs sit in the same folder.
            if (!/^b[a-z0-9]+\.output$/.test(f)) continue
            const p = join(dir, f)
            try {
              const s = lstatSync(p)
              if (!s.isFile()) continue
              if (s.birthtimeMs >= t0 && !claimed.has(p)) {
                claimed.add(p)
                claimedPath = p
                fd = openSync(p, 'r')
                break
              }
            } catch {}
          }
          if (fd != null) break
        }
        if (fd == null) return
      }
      const size = fstatSync(fd).size
      if (size > pos) {
        const buf = Buffer.alloc(Math.min(size - pos, 1024 * 1024))
        const n = readSync(fd, buf, 0, buf.length, pos)
        pos += n
        text = tail(text + buf.subarray(0, n).toString('utf8'))
        if (Date.now() - lastSent > 250 && ev.status === 'running') {
          lastSent = Date.now()
          ev.output = text
          emitEvent(sessionId, ev.id)
        }
      }
    } catch {}
  }, 300)
}
const claimed = new Set<string>()
function safeReaddir(d: string): string[] {
  try {
    return readdirSync(d)
  } catch {
    return []
  }
}

// ── Approvals ─────────────────────────────────────────────────────────────
const pending = new Map<string, Pending>()
export const pendingApprovals = () => [...pending.values()].map((p) => p.approval)
export const hasPairedDevice = () => listDevices().length > 0

/**
 * Asks the phone. [away]: what 10 minutes without an answer does ([AwayRule]); by default Codex's
 * ask is denied and Claude Code's handed back to its terminal (its hook).
 */
export function requestApproval(a: ApprovalAsk, toolUseId: string | null, signal?: AbortSignal, away?: AwayRule): Promise<Answer> {
  // Already allowed for this session: no need to ask (a subagent that started before, say).
  if (a.kind === 'tool' && allowedForSession(a.sessionId, a.toolName)) {
    log(`approval not asked in ${a.sessionId.slice(0, 8)}: ${a.toolName} allowed for the session`)
    return Promise.resolve({ decision: 'session' })
  }
  // The owner allowed this very call with Allow & retry a moment ago (blocked.ts).
  if (a.kind === 'tool' && takeRetryGrant(a.sessionId, a.toolName, a.input)) {
    log(`approval not asked in ${a.sessionId.slice(0, 8)}: ${a.toolName} allowed by Allow & retry`)
    return Promise.resolve({ decision: 'allow' })
  }
  const id = randomUUID()
  const now = Date.now()
  const rec = sessions.get(a.sessionId)
  const rule: AwayRule = away ?? (rec && isCodexRec(rec) ? 'deny' : 'terminal')
  const approval: Approval = {
    ...a,
    agentId: a.agentId ?? null,
    agentLabel: a.agentLabel ?? null,
    alwaysRules: a.canAlways ? (a.alwaysRules ?? []) : [],
    alwaysScope: a.canAlways ? (a.alwaysScope ?? null) : null,
    why: a.kind === 'tool' ? (a.why ?? null) : null,
    canSession: a.kind === 'tool' && SESSION_TOOLS.has(a.toolName),
    id,
    createdAt: now,
    expiresAt: rule === 'never' ? null : now + AWAY_MS,
    autoDeny: rule === 'deny',
  }
  return new Promise<Answer>((resolve) => {
    const timer = rule === 'never' ? null : setTimeout(() => finish(id, { decision: 'timeout' }, 'timeout'), AWAY_MS)
    pending.set(id, { approval, toolUseId, resolve, timer, away: rule })
    // By code only: never the command or anything else of the input (docs/PROTOCOL.md, "Approvals", "In the log").
    log(`approval opened ${id.slice(0, 8)} in ${a.sessionId.slice(0, 8)}: ${a.kind}${a.kind === 'tool' ? ` ${a.toolName}` : ''}, ${a.agentId ? 'an agent' : 'main agent'}, call ${toolUseId ? 'paired' : 'not paired'}`)
    putEvent(a.sessionId, { id: `a:${id}`, kind: 'approval', ts: now, approvalId: id, summary: a.summary, resolution: null })
    waitStarted.set(id, { toolUseId, at: now })
    setState(a.sessionId, 'needs_you', a.summary)
    broadcast({ t: 'approval', approval })
    // Claude Code closed the hook: its own dialog was answered No or Esc, the turn was stopped, or the hook gave up.
    signal?.addEventListener('abort', () => finish(id, { decision: 'terminal' }, 'terminal', 'hung_up'), { once: true })
  })
}

export function answerApproval(id: string, ans: Answer, by: 'phone' | 'mac'): boolean {
  const p = pending.get(id)
  if (ans.decision === 'session' && p?.approval.canSession) {
    // This tool for the rest of the session: this one, the same ones already waiting, and later ones.
    const { sessionId, toolName } = p.approval
    let set = sessionAllowed.get(sessionId)
    if (!set) sessionAllowed.set(sessionId, (set = new Set()))
    set.add(toolName)
    const ok = finish(id, ans, by)
    for (const q of [...pending.values()]) if (q.approval.sessionId === sessionId && q.approval.toolName === toolName) finish(q.approval.id, ans, by)
    return ok
  }
  // An Always for this session only: Claude Code holds the rule; the rules in effect say it too.
  if (ans.decision === 'always' && ans.always?.scope === 'session' && p) {
    const rules = ans.always.rules ? ans.always.rules.map(ruleString) : p.approval.alwaysRules
    let set = sessionAlways.get(p.approval.sessionId)
    if (!set) sessionAlways.set(p.approval.sessionId, (set = new Set()))
    for (const r of rules) set.add(r)
  }
  return finish(id, ans.decision === 'session' ? { ...ans, decision: 'allow' } : ans, by)
}

/**
 * "Allow these N" (IDEAS PA6): several asks of one session allowed with one answer, each as its
 * own Allow. Only Allow, only a tool's asks (a question or a plan needs its own answer), never
 * another session's: an id that is waiting but isn't one refuses the lot (null) before any is
 * answered. Ids no longer waiting (answered elsewhere a moment ago) come back in [gone].
 */
export function allowSeveral(sessionId: string, ids: string[], by: 'phone' | 'mac'): { allowed: string[]; gone: string[] } | null {
  for (const id of ids) {
    const p = pending.get(id)
    if (p && (p.approval.sessionId !== sessionId || p.approval.kind !== 'tool')) return null
  }
  const allowed: string[] = []
  const gone: string[] = []
  for (const id of new Set(ids)) (pending.has(id) && finish(id, { decision: 'allow' }, by) ? allowed : gone).push(id)
  return { allowed, gone }
}

/**
 * A terminal session moved on (new prompt, stop, end): any approval we still hold was answered
 * there. [mainOnly]: the main agent's turn moved on (a prompt, its Stop), which says nothing about
 * agents still at work in the background, whose approvals keep waiting. [why]: the log's word for it
 * (`turn_moved_on`, `session_ended`, `removed`…).
 */
export function resolveSession(sessionId: string, mainOnly = false, why = 'moved_on'): void {
  for (const p of [...pending.values()]) if (p.approval.sessionId === sessionId && !(mainOnly && p.approval.agentId)) finish(p.approval.id, { decision: 'terminal' }, 'terminal', why)
  settleHandBack(sessionId, (a) => !(mainOnly && a.agentId))
}

/** Whitespace as one space, so a command read off a screen's wrapped lines compares with the call's. */
const flatCommand = (s: string) => s.replace(/\s+/g, ' ').trim()
/** Claude Code's dialog [d], read off a screen, is the one asking approval [p]: the same command, or for a tool with none, a dialog with none. */
function dialogIsFor(p: Pending, d: { command: string | null }): boolean {
  const cmd = (p.approval.input as Record<string, unknown> | null)?.command
  if (typeof cmd !== 'string') return d.command === null
  if (d.command === null) return false
  const asked = flatCommand(cmd)
  const shown = flatCommand(d.command).replace(/…$/, '')
  return asked === shown || (shown.length >= 20 && asked.startsWith(shown))
}

/**
 * What session [sid]'s shared terminal shows at a look (terms.ts, watchMenus; never a holder that
 * drifted to another job): Claude Code's permission dialog, or none. An approval whose dialog showed
 * there, then didn't for two looks in a row, was answered in the terminal (docs/PROTOCOL.md,
 * "Settled elsewhere"): it closes now, as Claude Code keeps the hook's request open after a Yes until
 * the tool has finished, which for a long command is its whole run.
 */
export function noteDialogOnScreen(sid: string, dialog: { command: string | null } | null): void {
  for (const p of [...pending.values()]) {
    if (p.approval.sessionId !== sid || p.approval.kind !== 'tool') continue
    if (dialog && dialogIsFor(p, dialog)) {
      p.onScreen = true
      p.goneLooks = 0
    } else if (p.onScreen && (p.goneLooks = (p.goneLooks ?? 0) + 1) >= 2) finish(p.approval.id, { decision: 'terminal' }, 'terminal', 'dialog_closed')
  }
}

/** A terminal session's tool finished: if we still hold its approval, the terminal answered it. */
export function resolveByToolUse(toolUseId: string): void {
  for (const p of pending.values()) if (p.toolUseId === toolUseId) finish(p.approval.id, { decision: 'terminal' }, 'terminal', 'tool_ran')
  for (const sid of [...handBacks.keys()]) settleHandBack(sid, (a) => a.toolUseId === toolUseId)
}

// ── Asks handed back to Claude Code's own dialog ─────────────────────────
// One notice per session however many asks went back (a session's agents ask too), said once
// where the asks go. It names the phone's card once one shows (terms.ts reads the dialog off a
// shared terminal: watchMenus, then noteTermDialog), and goes once the asks are answered: their
// tools finish, the turn or the agent moves on, the session ends, or the dialog it watched closed.
type HandBackAsk = { toolUseId: string | null; agentId: string | null }
type HandBack = { noticeId: string; at: number; asks: HandBackAsk[]; card: boolean; seen: boolean; gone: number }
const handBacks = new Map<string, HandBack>()
export const HANDED_BACK = {
  terminal: 'Still waiting for your answer: the question is now in the session’s terminal. Open the terminal to answer it.',
  card: 'Still waiting for your answer below.',
}

function handBack(sid: string, ask: HandBackAsk): void {
  let hb = handBacks.get(sid)
  if (!hb) handBacks.set(sid, (hb = { noticeId: `n:${randomUUID()}`, at: Date.now(), asks: [], card: false, seen: false, gone: 0 }))
  hb.asks.push(ask)
  putHandBack(sid, hb)
}
function putHandBack(sid: string, hb: HandBack): void {
  putEvent(sid, { id: hb.noticeId, kind: 'notice', ts: hb.at, text: hb.card ? HANDED_BACK.card : HANDED_BACK.terminal, tone: 'info' })
}
/** The notice goes: nothing handed back waits any more. */
function clearHandBack(sid: string): void {
  const hb = handBacks.get(sid)
  if (!hb) return
  handBacks.delete(sid)
  dropEvent(sid, hb.noticeId)
}
/** Asks of session [sid] that [answered] says were answered (in its terminal); the notice goes with the last. */
export function settleHandBack(sid: string, answered: (a: HandBackAsk) => boolean): void {
  const hb = handBacks.get(sid)
  if (!hb) return
  hb.asks = hb.asks.filter((a) => !answered(a))
  if (!hb.asks.length) clearHandBack(sid)
}
/**
 * What session [sid]'s shared terminal showed at a look (terms.ts, watchMenus; never one that
 * drifted to another job): Claude Code's permission dialog or not, and whether the phone has it as
 * a card. A dialog seen, then gone for two looks in a row, was answered.
 */
export function noteTermDialog(sid: string, dialog: boolean, card: boolean): void {
  const hb = handBacks.get(sid)
  if (!hb) return
  if (dialog) {
    hb.seen = true
    hb.gone = 0
    if (card && !hb.card) {
      hb.card = true
      putHandBack(sid, hb)
    }
  } else if (hb.seen && ++hb.gone >= 2) clearHandBack(sid)
}

const waitStarted = new Map<string, { toolUseId: string | null; at: number }>()
/**
 * Approval [id] is over: answered [by] a client, or settled elsewhere ("terminal"), or nobody answered
 * ("timeout"). [why]: how, for the log, when [by] alone doesn't say (`tool_ran`, `hung_up`, `turn_moved_on`…).
 */
function finish(id: string, ans: Answer, by: string, why?: string): boolean {
  const p = pending.get(id)
  if (!p) return false
  pending.delete(id)
  // A tool's clock starts when it's allowed, not while it waits for the answer.
  const w = waitStarted.get(id)
  waitStarted.delete(id)
  const how = why ?? (ans.decision === 'timeout' ? (p.away === 'terminal' ? 'timeout_handed_back' : p.away === 'deny' ? 'timeout_denied' : 'timeout') : by)
  log(`approval closed ${id.slice(0, 8)} in ${p.approval.sessionId.slice(0, 8)}: ${how}, ${ans.decision === 'terminal' ? 'unknown' : ans.decision}, after ${Math.round((Date.now() - p.approval.createdAt) / 1000)}s`)
  const tev = w?.toolUseId ? sessions.get(p.approval.sessionId)?.parse?.byId.get(w.toolUseId) : undefined
  if (tev && tev.kind === 'tool') tev.ts = Date.now()
  if (p.timer) clearTimeout(p.timer)
  const sid = p.approval.sessionId
  // "terminal": answered on the Mac (allowed, denied or cancelled; we can't tell which).
  const r = sessions.get(sid)
  // A Claude Code ask nobody answered goes back to its own dialog (hooks.ts): handed to the terminal, not denied.
  const handedBack = ans.decision === 'timeout' && p.away === 'terminal'
  const decision = ans.decision === 'terminal' || handedBack ? 'unknown' : ans.decision === 'deny' || ans.decision === 'timeout' ? 'deny' : 'allow'
  const resolution = handedBack ? 'terminal' : ans.decision === 'timeout' ? 'timeout' : ans.decision === 'terminal' ? 'terminal' : (decision as 'allow' | 'deny')
  const ev = r?.parse?.byId.get(`a:${id}`)
  if (ev && ev.kind === 'approval') {
    ev.resolution = resolution
    emitEvent(sid, ev.id)
  }
  broadcast({ t: 'approval.resolved', id, sessionId: sid, decision, by })
  if (ans.decision === 'timeout') {
    if (p.away === 'deny') {
      // Codex's own approvals have no terminal dialog to fall back to: it stops until you're back.
      if (p.approval.kind === 'tool') noteBlocked(sid, { tool: p.approval.toolName, input: p.approval.input, reason: 'away', toolUseId: p.toolUseId })
      upsertSession(sid, { stoppedForAway: true })
      notice(sid, r && isCodexRec(r) ? 'Paused: nobody answered for 10 minutes, so Hypernova said no and stopped Codex until you’re back.' : 'Paused: nobody answered for 10 minutes, so Hypernova said no and asked Claude to wait for you.', 'warn')
    } else {
      // Claude Code: never a "no" (owner, 2026-10-30). Its hook hands the question back (hooks.ts),
      // and Claude Code asks in its own dialog; the session waits there, needing you, not paused.
      handBack(sid, { toolUseId: p.toolUseId, agentId: p.approval.agentId })
    }
  }
  if (r && ![...pending.values()].some((x) => x.approval.sessionId === sid)) {
    // An agent asked while the main agent was idle: it goes back to idle, its agents to work.
    if (r.state === 'needs_you') setState(sid, mainIdle.has(sid) && backgroundRunning(sid) ? 'idle' : 'working', r.activity)
    else upsertSession(sid, {})
  }
  try {
    p.resolve(ans)
  } catch (e) {
    log('approval resolve failed', e)
  }
  return true
}

// ── Usage ─────────────────────────────────────────────────────────────────
const FIVE_HOURS = 5 * 3600_000
const WEEK = 7 * 24 * 3600_000
let usage: Usage = { fiveHour: null, sevenDay: null, models: [], modelsObservedAt: null, modelsStale: false, probe: { ok: true, since: null }, source: 'none', observedAt: null }
export const getUsage = (): Usage => {
  // Signed out, no plan or on hold: the status line stops reporting limits, so the last numbers
  // stay as they were, marked stale, rather than rolling into fresh, empty windows.
  if (usageStale()) return { ...usage, source: 'stale' }
  const now = Date.now()
  const roll = (w: Window | null, period: number): Window | null => {
    if (!w) return null
    if (w.resetsAt && now > w.resetsAt) return { pct: 0, resetsAt: w.resetsAt + Math.ceil((now - w.resetsAt) / period) * period }
    return w
  }
  // A model's week rolls over like the all-models one: empty from its reset until the next look.
  const models = (usage.models ?? []).map((m) => (m.resetsAt == null ? m : { ...m, ...roll({ pct: m.pct, resetsAt: m.resetsAt }, WEEK)! }))
  const fiveHour = roll(usage.fiveHour, FIVE_HOURS)
  const sevenDay = roll(usage.sevenDay, WEEK)
  // The spend rate shows only while a session or its agents work: idle, the meters don't move.
  return { ...usage, fiveHour, sevenDay, rate: rateFor(anythingWorking(), fiveHour, sevenDay, now), models }
}
/**
 * A session on the subscription works, or agents it started run in the background: when Usage has
 * a spend rate, and when the usage probe looks often (usage-probe.ts). One on another provider
 * doesn't spend the subscription's windows, so it counts for neither. The probe's own Claude Code
 * is never one: it runs in a hidden folder, so it is never a session (pollRegistry, term/hidden.ts).
 */
export function anythingWorking(): boolean {
  for (const r of sessions.values()) if ((r.state === 'working' || backgroundRunning(r.id)) && isSubscription(r.providerId)) return true
  return false
}
const limitedIn = (k: 'five' | 'seven'): boolean => {
  const a = getAccount()
  return a.state === 'limited' && a.limit?.window === (k === 'five' ? 'five_hour' : 'seven_day')
}
/** When each window's numbers were true, and whether a limit Claude Code hit set them. */
const usageAt = { five: 0, seven: 0 }
const usageForced = { five: false, seven: false }
/**
 * When a reading last said there is no 5-hour window (Claude Code reported the week and no session
 * window: Max dropped it, 2026-10-31). A 5-hour reading as old as that or older, an idle session's
 * status line still carrying one, doesn't bring the old window back.
 */
let fiveGoneAt = 0
/**
 * Merge a reading true as of [observedAt]: a later reset wins; within the same window the newest
 * reading wins, even when it's lower (the owner reset his limits on claude.ai and the meter stayed
 * at 94%: "within a window usage only grows" kept idle sessions' old numbers). Readings within a
 * second of each other keep the higher. A limit Claude Code hit ([forced]) stands until a newer
 * reading or the reset. [noFive]: the reading lists every window Claude Code reports and the
 * 5-hour one isn't among them, so, newer than the last 5-hour reading, there is none (null), not
 * the last one rolled into empty windows (unless the account is stopped at that limit now).
 */
export function offerUsage(five: Reading | null, seven: Reading | null, observedAt: number, forced = false, noFive = false): void {
  const pick = (k: 'five' | 'seven', cur: Window | null, next: Reading | null): Window | null => {
    if (!next || !Number.isFinite(next.pct)) return cur
    if (k === 'five' && !forced && observedAt <= fiveGoneAt) return cur
    const take = () => {
      usageAt[k] = Math.max(usageAt[k], observedAt)
      usageForced[k] = forced
      recordReading(k, next.pace ?? next.pct, next.resetsAt, observedAt, forced)
      return { pct: next.pct, resetsAt: next.resetsAt }
    }
    if (!cur) return take()
    if (Math.abs(next.resetsAt - cur.resetsAt) > 120_000) return next.resetsAt > cur.resetsAt ? take() : cur
    if (forced) return next.pct >= cur.pct || observedAt > usageAt[k] ? take() : cur
    // Stopped at this window's limit: the meter stays full whatever a status line still says (they
    // lag), until the account is out of it.
    if (usageForced[k] && limitedIn(k)) return cur
    if (observedAt > usageAt[k] + 1000) return take()
    if (observedAt >= usageAt[k] - 1000 && !usageForced[k] && next.pct > cur.pct) return take()
    return cur
  }
  let nf = pick('five', usage.fiveHour, five)
  if (noFive && !five && observedAt > usageAt.five && !(usageForced.five && limitedIn('five'))) {
    fiveGoneAt = Math.max(fiveGoneAt, observedAt)
    usageAt.five = Math.max(usageAt.five, observedAt)
    usageForced.five = false
    nf = null
  }
  const ns = pick('seven', usage.sevenDay, seven)
  if (JSON.stringify([nf, ns]) === JSON.stringify([usage.fiveHour, usage.sevenDay])) return
  usage = { ...usage, fiveHour: nf, sevenDay: ns, source: 'official', observedAt: Math.max(usage.observedAt ?? 0, observedAt) }
  sendUsage()
}

/**
 * The 5-hour window and the all-models week as Claude Code's /usage screen showed them at
 * [observedAt] (the usage probe, usage-probe.ts): official readings like a status line's, merged by
 * the same rules. The screen gives the reset to the minute: one within two minutes of the window
 * already known keeps that one's (a status line's is to the second), and a row with no reset, or
 * one no such window could have (further off than the window is long), takes the known window's
 * while that hasn't ended, else is passed over. [noFive]: the screen had the week's row and no
 * "Current session" row, so the plan has no 5-hour window (any more).
 */
export function offerScreenUsage(five: PlanWindow | null, seven: PlanWindow | null, observedAt: number, noFive = false): void {
  const fit = (w: PlanWindow | null, cur: Window | null, period: number): Reading | null => {
    if (!w || !Number.isFinite(w.pct)) return null
    const r = w.resetsAt
    const at = r != null && r > 0 && r <= observedAt + period + 5 * 60_000 ? (cur && Math.abs(r - cur.resetsAt) <= 120_000 ? cur.resetsAt : r) : cur && cur.resetsAt > observedAt ? cur.resetsAt : null
    if (at == null) return null
    // The screen floors to a whole percent and a status line doesn't: in the same window, a reading
    // less than a point below the one known is that same reading, not a drop (the meter ticked
    // back). For the pace, a floored percent is taken at the middle of the point it stands for.
    const pace = w.pct < 100 ? w.pct + 0.5 : w.pct
    if (cur && at === cur.resetsAt && w.pct < cur.pct && cur.pct - w.pct < 1) return { pct: cur.pct, resetsAt: at, pace: Math.max(cur.pct, pace) }
    return { pct: w.pct, resetsAt: at, pace }
  }
  offerUsage(fit(five, usage.fiveHour, FIVE_HOURS), fit(seven, usage.sevenDay, WEEK), observedAt, false, noFive && !five)
}

/** The usage probe's health changed (usage-probe.ts): clients hear it with the usage. */
export function setProbeHealth(ok: boolean, since: number | null): void {
  if (usage.probe?.ok === ok && usage.probe?.since === since) return
  usage = { ...usage, probe: { ok, since } }
  if (!ok) usage = { ...usage, modelsStale: true }
  sendUsage()
}

/**
 * The per-model weeks the usage probe just read off /usage (usage-probe.ts). They replace the
 * last ones whole: a model whose row is gone has no week of its own any more.
 */
export function offerModelUsage(models: ModelWindow[], now = Date.now()): void {
  const next = models.map((m) => ({ label: m.label, pct: m.pct, resetsAt: m.resetsAt }))
  usage = { ...usage, models: next, modelsObservedAt: now, modelsStale: false }
  sendUsage()
}

/**
 * The usage probe saw /usage say its per-model breakdown is unavailable (rate limited, partial
 * data): the last good rows and their age stay, marked stale.
 */
export function markModelUsageStale(): void {
  if (usage.modelsStale) return
  usage = { ...usage, modelsStale: true }
  sendUsage()
}

/** What clients last heard about usage. */
let usageSent = ''
export function sendUsage(): void {
  const u = getUsage()
  usageSent = JSON.stringify(u)
  broadcast({ t: 'usage', usage: u })
}
/**
 * A window reset with nothing new to read (no session ran since): clients hear the fresh window
 * now, not at the next reading. Called every few seconds.
 */
export function tickUsage(): void {
  if (JSON.stringify(getUsage()) !== usageSent) sendUsage()
}

/**
 * Claude Code was refused for the 5-hour or weekly limit: that window is used up until it resets
 * at [resetsAt]. Status lines from the same window can't lower it (usage only grows within one),
 * however stale the numbers they still carry.
 */
export function forceUsage(window: 'five_hour' | 'seven_day', resetsAt: number, observedAt: number): void {
  const full = { pct: 100, resetsAt }
  offerUsage(window === 'five_hour' ? full : null, window === 'seven_day' ? full : null, observedAt, true)
}

// ── Discovery ─────────────────────────────────────────────────────────────
/**
 * What's read while the daemon starts: conversations touched in the last 30 days, the 300 most recent.
 * (It was a week and 40, which the owner's Mac passes in four or five days.) The rest of what /resume
 * would offer comes in just after, without holding the start up ([discoverOlder]).
 */
const HISTORY_MS = 30 * 24 * 3600_000
const HISTORY_MAX = 300

/**
 * Managed sessions plus recent transcripts, so the phone has history; then the ones a restart of
 * the Mac cut short (reboot.ts), now that each one's last activity is known.
 */
export function discover(): void {
  const byId = transcriptsById()
  for (const m of managedSessions()) {
    // Replaced by a rewind: its record and its transcript stay, and show nowhere (rewound.ts).
    if (replacedOf(m.id)) continue
    const t = byId.get(m.id)
    // Shared-terminal sessions come back to life through the registry if their terminal still runs.
    // Last active when its transcript was last written, not when it started, or it sinks in the list.
    upsertSession(m.id, { cwd: m.cwd, origin: 'hypernova', state: m.engine === 'term' || deletedOf(m.id) ? 'ended' : 'idle', createdAt: m.createdAt, lastActivityAt: Math.max(m.createdAt, t?.mtime ?? 0), ...(t ? { transcriptPath: t.path } : {}) })
  }
  const files = [...byId].filter(([, f]) => Date.now() - f.mtime < HISTORY_MS).sort((a, b) => b[1].mtime - a[1].mtime)
  for (const [id, f] of files.slice(0, HISTORY_MAX)) {
    if (!replacedOf(id)) fromTranscript(id, f)
  }
  // Nothing runs yet (the registry and the terminals come next): an ended session's last activity
  // says whether a restart of the Mac cut it short recently. One the owner took off Home stays off.
  startAfterBoot(
    (id) => {
      const r = sessions.get(id)
      return r && r.state === 'ended' && !isSdk(id) && !deletedOf(id) ? r.lastActivityAt : undefined
    },
    () => managedSessions().filter((m) => m.engine === 'term' && !deletedOf(m.id)).map((m) => m.id),
  )
}

/** Every transcript by its session id. A managed session's is used wherever Claude Code wrote it (the folder is named after the real path, which a symlinked cwd doesn't give) and however old. */
function transcriptsById(): Map<string, { path: string; mtime: number }> {
  const root = join(CLAUDE_DIR, 'projects')
  const byId = new Map<string, { path: string; mtime: number }>()
  for (const slug of safeReaddir(root)) {
    for (const f of safeReaddir(join(root, slug))) {
      if (!f.endsWith('.jsonl')) continue
      const p = join(root, slug, f)
      try {
        const s = statSync(p)
        const id = basename(f, '.jsonl')
        // The same id in two folders: the one written last.
        if ((byId.get(id)?.mtime ?? -1) < s.mtimeMs) byId.set(id, { path: p, mtime: s.mtimeMs })
      } catch {}
    }
  }
  return byId
}

/** Claude Code has a transcript of [r], where its folder says or (a symlinked cwd) in another project's. */
function hasTranscript(r: Rec): boolean {
  if (existsSync(r.transcriptPath)) return true
  const root = join(CLAUDE_DIR, 'projects')
  return safeReaddir(root).some((slug) => existsSync(join(root, slug, `${r.id}.jsonl`)))
}

/** Session [id] as its transcript [f] has it, for History; false for one that lists nothing. */
function fromTranscript(id: string, f: { path: string; mtime: number }): boolean {
  const head = readHead(f.path)
  // The usage probe's, if its transcript outlived it (term/hidden.ts).
  if (!head.cwd || isHiddenCwd(head.cwd)) return false
  const r = upsertSession(id, { cwd: head.cwd, transcriptPath: f.path })
  if (!isSdk(id) || deletedOf(id)) r.state = 'ended'
  r.lastActivityAt = f.mtime
  if (r.createdAt > f.mtime) r.createdAt = head.ts ?? f.mtime
  if (head.title && r.title === 'New session') r.title = trimText(head.title, 80) ?? r.title
  // Where it left off, for its card, before anyone opens it.
  if (head.lastText && !r.lastText) r.lastText = trimText(head.lastText, 200)
  return true
}

/**
 * The rest of History (docs/PROTOCOL.md, "History"), after [discover]: every other transcript /resume
 * would offer, from every project, however old, and every session the owner took off Home, whatever
 * /resume makes of it. Never one a rewind replaced. Read a few at a time so the daemon goes on answering
 * meanwhile, silently, then the phones get one fresh snapshot. How many came in.
 */
export async function discoverOlder(): Promise<number> {
  const rest = [...transcriptsById()].filter(([id]) => !sessions.has(id)).sort((a, b) => b[1].mtime - a[1].mtime)
  let added = 0
  let i = 0
  for (const [id, f] of rest) {
    if (++i % OLDER_BATCH === 0) await new Promise((go) => setImmediate(go))
    if (sessions.has(id) || replacedOf(id)) continue
    if (!deletedOf(id) && !offeredByResume(f.path)) continue
    quietUpserts = true
    try {
      if (fromTranscript(id, f)) added++
    } finally {
      quietUpserts = false
    }
  }
  if (added) for (const c of clients) c.resync?.()
  return added
}

/** How many of the older transcripts are looked at between two turns of the event loop. */
const OLDER_BATCH = 20

/** A transcript's start is read until its folder and first prompt are known, this far at most. */
const HEAD_MAX = 8 * 1024 * 1024

/**
 * /clear moved a terminal or a job from session [from] on to [to]: the card carries on under the same name
 * until [to]'s first message names it, rather than Claude Code's own name for a session nothing has been said
 * in (2.1.322: the folder and two letters, `proj-a0`). The old one keeps its name in History.
 */
export function carryClearedTitle(from: string, to: string): void {
  const r = sessions.get(to)
  const title = sessions.get(from)?.title
  if (!r || !title || r.title === title) return
  const st = r.parse
  if (st && (st.title ?? namingTitle(fallbackTitle(st)))) return
  upsertSession(to, { title })
}

function readHead(path: string): { cwd: string | null; title: string | null; ts: number | null; lastText: string | null } {
  let cwd: string | null = null
  let title: string | null = null
  let ts: number | null = null
  let lastText: string | null = null
  let fd: number | null = null
  try {
    fd = openSync(path, 'r')
    const size = fstatSync(fd).size
    const st = newParseState()
    // Whole lines, in growing steps. A first prompt with pasted screenshots is one line of hundreds
    // of KB: a fixed 256 KB head ended inside it, found no folder, and left the conversation out of
    // the phone's lists altogether.
    let pos = 0
    let held: Buffer[] = []
    scan: while (pos < Math.min(size, HEAD_MAX)) {
      const chunk = Buffer.alloc(Math.min(pos ? 512 * 1024 : 64 * 1024, size - pos))
      const n = readSync(fd, chunk, 0, chunk.length, pos)
      if (n <= 0) break
      pos += n
      let from = 0
      for (let nl = chunk.indexOf(0x0a); nl >= 0 && nl < n; nl = chunk.indexOf(0x0a, from)) {
        const line = Buffer.concat([...held, chunk.subarray(from, nl)]).toString('utf8')
        held = []
        from = nl + 1
        try {
          const o = JSON.parse(line)
          if (o.cwd && !cwd) cwd = o.cwd
          if (o.timestamp && !ts) ts = Date.parse(o.timestamp)
          feedLine(st, o)
        } catch {}
        // Past the old head with the folder known, a session with no plain prompt (commands only)
        // has nothing more to give from its start.
        if (cwd && (st.firstPrompt || pos >= 256 * 1024)) break scan
      }
      if (from < n) held.push(chunk.subarray(from, n))
    }
    // Titles are re-appended near the end of the file, usually after the first prompt (so the
    // loop above stopped before them). A custom title (/rename) beats the AI's, as it does once
    // the session is open, though Claude Code writes the AI's right after it. Those last lines carry
    // the folder too, for a first line longer than the head.
    const len = Math.min(64 * 1024, size)
    const end = Buffer.alloc(len)
    readSync(fd, end, 0, len, size - len)
    const lines = end.toString('utf8').split('\n').reverse()
    for (const line of cwd ? [] : lines) {
      if (!line.includes('"cwd"')) continue
      try {
        const o = JSON.parse(line)
        if (typeof o.cwd === 'string' && o.cwd) cwd = o.cwd
      } catch {}
      if (cwd) break
    }
    let custom: string | null = null
    let ai: string | null = null
    for (const line of lines) {
      if (!line.includes('"custom-title"') && !line.includes('"ai-title"')) continue
      try {
        const o = JSON.parse(line)
        if (o.type === 'custom-title' && o.customTitle) custom = o.customTitle
        else if (o.type === 'ai-title' && o.aiTitle && !ai) ai = o.aiTitle
      } catch {}
      if (custom) break
    }
    title = custom ?? st.title ?? ai ?? namingTitle(fallbackTitle(st))
    // Claude's last words: the main agent's last reply with text (not Claude Code's own error lines).
    for (const line of lines) {
      if (!line.includes('"assistant"')) continue
      try {
        const o = JSON.parse(line)
        if (o.type !== 'assistant' || o.isSidechain || o.isApiErrorMessage || o.message?.model === '<synthetic>') continue
        const texts = (Array.isArray(o.message?.content) ? o.message.content : []).filter((b: any) => b?.type === 'text' && typeof b.text === 'string' && b.text.trim())
        if (texts.length) lastText = texts[texts.length - 1].text
      } catch {}
      if (lastText) break
    }
  } catch {
  } finally {
    if (fd != null) closeSync(fd)
  }
  return { cwd, title, ts, lastText }
}

// ── Restarts ──────────────────────────────────────────────────────────────
// A session moving to another provider restarts in its shared terminal: the old claude gets SIGHUP,
// runs its SessionEnd hook and leaves the registry while the conversation goes on in a new one. By
// session id, the old process's pid (null when unknown) and until when its end is still expected.
const restarting = new Map<string, { pid: number | null; until: number }>()

/** Session [id]'s claude process [pid] is being replaced: its end, for [ms] from now, isn't the session's. */
export function markRestarting(id: string, pid: number | null, ms: number): void {
  restarting.set(id, { pid, until: Date.now() + ms })
}
/** The restart didn't happen (the old process is still there): it's the session's again. */
export function clearRestarting(id: string): void {
  restarting.delete(id)
}
/** Session [id] is being restarted: the process ending now is the old one. */
export function isRestarting(id: string, now = Date.now()): boolean {
  const r = restarting.get(id)
  if (r && r.until <= now) restarting.delete(id)
  return !!r && r.until > now
}
/**
 * [pid] is the process a restart replaces. When its pid wasn't known, none is: the new claude's
 * registry entry must still count (only the old one's SessionEnd hook, which carries no pid, is
 * passed over), and an old one that never registered has no entry to pass over.
 */
function replacedProcess(id: string, pid: number | null): boolean {
  if (!isRestarting(id)) return false
  const old = restarting.get(id)!.pid
  return old != null && old === pid
}

/** `claude agents` sessions (Claude Code's background daemon): session id → the job id `claude attach` takes. */
const agentJobs = new Map<string, string>()
export const agentJobOf = (id: string): string | null => agentJobs.get(id) ?? null

/** The session id of `claude agents` job [job], from Claude Code's registry; null until it registers. */
export function sessionOfAgentJob(job: string): string | null {
  const dir = join(CLAUDE_DIR, 'sessions')
  for (const f of safeReaddir(dir)) {
    if (!f.endsWith('.json')) continue
    try {
      const o = JSON.parse(readFileSync(join(dir, f), 'utf8'))
      if (o?.kind === 'bg' && o.jobId === job && o.sessionId) return o.sessionId
    } catch {}
  }
  return null
}

/** A `claude agents` job as `claude agents --json --all` lists it (claude-agents.ts). */
export type AgentJob = { id: string; sessionId: string; cwd: string; name?: string | null; state?: string | null; startedAt?: number | null; pid?: number | null }

/** Each listed job's state there ("working", "blocked", "done"), by session id: the list `claude agents` shows. */
const agentStates = new Map<string, string>()
/** Jobs Claude Code marked failed (job-deaths.ts), by session id: why, in its words (null when it doesn't say). */
const agentDied = new Map<string, string | null>()
/** `claude agents` shows the job as blocked: it waits on the owner, whatever its process says. */
const agentBlocked = (id: string) => agentStates.get(id) === 'blocked'
/** `claude agents` shows job session [id] stopped or over: no process of its own to carry on in. */
export const agentStopped = (id: string) => ['stopped', 'done', 'failed'].includes(agentStates.get(id) ?? '')

/**
 * What blocked `claude agents` job [job] waits for, in its own words (`needs` in its state file:
 * "approve Bash: …", "answer: …", or Claude's question). Null when it can't be read. An ask this
 * daemon's restart handed back reads "PermissionRequest hook failed: socket hang up · approve
 * Bash: …" there (Claude Code 2.1.316): what it waits for is the part after the hook's failure.
 */
function agentNeeds(job: string | undefined): string | null {
  if (!job) return null
  try {
    const o = JSON.parse(readFileSync(join(CLAUDE_DIR, 'jobs', job, 'state.json'), 'utf8'))
    const needs = typeof o?.needs === 'string' ? o.needs.trim().replace(/^\w+ hook failed: [^·]*·\s*/, '') : ''
    return needs ? trimText(needs, 300) : null
  } catch {
    return null
  }
}

/**
 * What `claude agents` job [job]'s state file says of it: its state there ("working", "blocked") and its
 * session. A job blocked on a dialog before its first prompt ("2 new MCP servers need approval") has no
 * registry entry yet (sessionOfAgentJob), only this (Claude Code 2.1.323, undocumented). Null when it
 * can't be read.
 */
export function agentJobState(job: string): { state: string | null; sessionId: string | null } | null {
  try {
    const o = JSON.parse(readFileSync(join(CLAUDE_DIR, 'jobs', job, 'state.json'), 'utf8'))
    if (!o || typeof o !== 'object') return null
    return { state: typeof o.state === 'string' ? o.state : null, sessionId: typeof o.sessionId === 'string' && o.sessionId ? o.sessionId : null }
  } catch {
    return null
  }
}

/** A job resumed with no prompt (`claude --bg --resume <id>`) says this; it waits on nothing. */
const FIRST_PROMPT = 'send a prompt to start'
/** How a job's `needs` opens while the login stops it (Claude Code 2.1.317): "login required — run /login · API Error: 401 …". */
const LOGIN_NEEDS = /^login required\b/i

/** When a job this daemon just started was noted: a list read before it started doesn't count against it. */
const jobNoted = new Map<string, number>()
const JOB_NOTED_MS = 15_000

/** Job [job] was just started for session [id]: known at once, so a prompt typed now reaches it through `claude attach` rather than a second claude. */
export function noteAgentJob(id: string, job: string): void {
  agentJobs.set(id, job)
  agentStates.set(id, 'working')
  jobNoted.set(id, Date.now())
}

/** A dialog's `needs` (a permission, AskUserQuestion's options, a plan): not a question in words. */
const dialogNeeds = (n: string) => /^(approve |answer: |awaiting input)/.test(n)

/** Blocked [id], its box open (no dialog): the question to show; null for a dialog or when unknown. */
function questionOf(id: string): string | null {
  if (!agentBlocked(id)) return null
  const n = agentNeeds(agentJobs.get(id))
  return n && !dialogNeeds(n) ? n : null
}

/** /clear in a job: it goes on under session [to]. What waited for the old one goes with it. */
function jobMoved(job: string, to: string): void {
  for (const [sid, j] of agentJobs) {
    if (j === job && sid !== to && linkCleared(sid, to)) {
      moveHeld(sid, to)
      carryClearedTitle(sid, to)
    }
  }
}

/**
 * The whole `claude agents` list (settings.claudeAgents): every job is a session here, whether or
 * not its process still runs, so a finished one stays on Home (at the bottom, done) rather than
 * going to History, and one stopped on a question stays at the top. Each keeps its job id, so typing
 * into it goes through `claude attach` (the same conversation, which wakes a stopped job) rather
 * than a `--resume` copy. A job no longer listed (deleted there) ends here once its process is gone.
 */
export function applyAgentList(list: AgentJob[]): void {
  const seen = new Set<string>()
  const watched: JobSeen[] = []
  for (const j of list) {
    // A job a rewind replaced: stopped, and `claude agents` lists it for good; nothing here does (rewound.ts).
    if (!j?.id || !j.sessionId || !j.cwd || isSdk(j.sessionId) || isHiddenCwd(j.cwd) || replacedOf(j.sessionId)) continue
    // Taken off Home here, so `claude rm` has run (deleted.ts): a list read before it did still names
    // the job. Started since: `claude --resume <id> --bg` or /resume in the agent view brought it back.
    const removed = deletedOf(j.sessionId)
    if (removed && (typeof j.startedAt !== 'number' || stoppedProcess(removed, j.pid, j.startedAt))) continue
    if (removed) undelete(j.sessionId)
    seen.add(j.sessionId)
    jobMoved(j.id, j.sessionId)
    agentJobs.set(j.sessionId, j.id)
    // Resumed with no prompt yet: `claude agents` calls that blocked, and nothing is asked of the owner.
    // Nor once the login it says it needs is back: its state file says so until its next prompt.
    const needs = j.state === 'blocked' ? agentNeeds(j.id) : null
    const waitsForNothing = needs === FIRST_PROMPT || (needs != null && LOGIN_NEEDS.test(needs) && getAccount().state !== 'logged_out')
    agentStates.set(j.sessionId, waitsForNothing ? 'idle' : String(j.state ?? ''))
    let r = sessions.get(j.sessionId)
    if (!r) {
      // Older than History reaches back (discover): last active when its transcript was last written.
      let mtime = 0
      try {
        mtime = statSync(transcriptPathFor(j.cwd, j.sessionId)).mtimeMs
      } catch {}
      r = upsertSession(j.sessionId, { cwd: j.cwd, origin: 'terminal', state: 'ended', lastActivityAt: mtime || Number(j.startedAt) || Date.now(), createdAt: Number(j.startedAt) || Date.now() })
    }
    if (j.name && r.title === 'New session') upsertSession(r.id, { title: trimText(j.name, 80) ?? r.title })
    // Died (job-deaths.ts): its state file says failed, and why. One at work or blocked is alive.
    const end = j.state === 'working' || j.state === 'blocked' ? null : jobEnd(j.id)
    const dead = j.state === 'failed' || end?.state === 'failed'
    const reason = dead ? (end?.reason ?? null) : null
    watched.push({ job: j.id, sessionId: j.sessionId, state: dead ? 'failed' : String(j.state ?? ''), reason, respawning: !!end?.respawning })
    const diedBefore = agentDied.has(r.id) ? (agentDied.get(r.id) ?? null) : undefined
    if ((dead ? reason : undefined) !== diedBefore) {
      if (dead) agentDied.set(r.id, reason)
      else agentDied.delete(r.id)
      broadcast({ t: 'session', session: view(r) })
    }
    // Its process runs: the registry has its state (pollRegistry). Stopped: the list's.
    if (r.pid) continue
    const state: SessionState = waitsForNothing ? 'idle' : j.state === 'blocked' ? 'needs_you' : j.state === 'working' ? 'starting' : 'idle'
    // Stopped on the owner: no dialog can show without a process, so what it waits for is a reply.
    const waitsOn = state === 'needs_you' ? agentNeeds(j.id) : null
    // Unless it's a dialog a `claude attach` holder shows (one blocked before its first prompt has a process
    // but no registry entry yet): the menu on the session says it, not "… — attach to respond".
    const question = waitsOn && !(r.term && dialogNeeds(waitsOn)) ? waitsOn : null
    if (r.state !== state || (r.question ?? null) !== question) upsertSession(r.id, { state, activity: question, question })
  }
  for (const [id] of agentJobs) {
    if (seen.has(id) || Date.now() - (jobNoted.get(id) ?? 0) < JOB_NOTED_MS) continue
    jobNoted.delete(id)
    agentJobs.delete(id)
    agentStates.delete(id)
    agentDied.delete(id)
    const r = sessions.get(id)
    if (!r || r.pid || r.state === 'ended') continue
    // `claude rm` in a terminal goes to History, as a removal here does. A shell job (`claude --bg
    // --exec`, gone by itself minutes after it ends) never was a conversation: nothing to resume.
    if (hasTranscript(r) || getManaged(id)) upsertSession(id, { state: 'ended', activity: null })
    else forgetSession(id)
  }
  // A job that died since it was last seen alive: the phone says so once (a banner or a
  // notification, docs/PROTOCOL.md, "Session menu"). Finished, stopped or deleted ones never.
  for (const d of deaths.see(watched)) {
    log('claude agents job died:', d.job, d.reason ?? '(no reason given)')
    broadcast({ t: 'job.died', sessionId: d.sessionId, job: d.job, reason: d.reason, at: d.at })
  }
}

/** A session that no longer exists anywhere (a Codex thread deleted in Codex; a shell job that left `claude agents`): gone from every list. */
export function forgetSession(id: string): void {
  agentJobs.delete(id)
  agentStates.delete(id)
  agentDied.delete(id)
  forgetBlocked(id)
  if (sessions.delete(id)) broadcast({ t: 'session.removed', id })
}

/**
 * Taken off Home by the owner (the Session menu's Remove from list): it ends here and goes to History,
 * after a restart too, until something resumes it (deleted.ts). [pid]: its claude, on its way out. [open]:
 * that claude stays running in a terminal Hypernova doesn't hold, untouched, and brings it back to Home
 * when it works again (pollRegistry, hooks.ts).
 */
export function removeFromHome(id: string, pid: number | null, open = false): void {
  dbg('session', 'removed', { session: id })
  setDeleted(id, pid, Date.now(), open)
  resolveSession(id, false, 'removed')
  forgetSessionAllowed(id)
  mainEnded(id)
  endSessionAgents(id)
  agentJobs.delete(id)
  agentStates.delete(id)
  agentDied.delete(id)
  jobNoted.delete(id)
  forgetBlocked(id)
  runsAgain(id)
  upsertSession(id, { state: 'ended', activity: null, question: null, pid: null, stoppedForAway: false, agentOutdated: undefined, blocked: null })
}

/**
 * A rewind's copy takes over from session [id] (rewind.ts): gone from every list, for clients too,
 * its transcript left alone and hidden (rewound.ts). [by] is the session that replaced it, [pid]
 * the claude that was stopped. What the owner allowed for the session goes on with it.
 */
export function replaceSession(id: string, by: string, pid: number | null): void {
  const allowed = sessionAllowed.get(id)
  if (allowed) sessionAllowed.set(by, new Set(allowed))
  const always = sessionAlways.get(id)
  if (always) sessionAlways.set(by, new Set(always))
  forgetSessionAllowed(id)
  agentJobs.delete(id)
  agentStates.delete(id)
  agentDied.delete(id)
  forgetBlocked(id)
  mainEnded(id)
  setReplaced(id, by, pid)
  if (sessions.delete(id)) broadcast({ t: 'session.removed', id, replacedBy: by })
}

/** Live interactive sessions from Claude Code's registry (~/.claude/sessions/<pid>.json). */
export function pollRegistry(): void {
  const dir = join(CLAUDE_DIR, 'sessions')
  const live = new Set<string>()
  // The Claude Code installed now, read once a poll and only when a job asks (claude agents jobs).
  let installed: string | null | undefined
  const installedNow = () => (installed === undefined ? (installed = installedClaudeVersion()) : installed)
  for (const f of safeReaddir(dir)) {
    if (!f.endsWith('.json')) continue
    let o: any
    try {
      o = JSON.parse(readFileSync(join(dir, f), 'utf8'))
    } catch {
      continue
    }
    // With settings.claudeAgents, `claude agents` sessions count too (their job id kept for `claude attach`).
    // Only jobs `claude agents` lists (applyAgentList): its pre-started spares (`claude bg-spare`)
    // register as "bg" with a job id too, though no one ever started them.
    const agents = settings.claudeAgents === true && o?.kind === 'bg' && typeof o.jobId === 'string' && agentStates.has(o.sessionId)
    if (!o?.sessionId || !o.pid || (o.kind !== 'interactive' && !agents) || isSdk(o.sessionId)) continue
    // The daemon's own Claude Code (the usage probe), in a folder marked hidden (term/hidden.ts).
    if (isHiddenCwd(o.cwd)) continue
    // Left from before the Mac last booted: its pid is some other process's now, and the
    // conversation isn't running (it resumes in place, not in a fork).
    if (fromBeforeBoot(o.startedAt)) continue
    try {
      process.kill(o.pid, 0)
    } catch {
      continue
    }
    // The old claude of a restart, still on its way out: not the session's process any more.
    if (replacedProcess(o.sessionId, o.pid)) continue
    // Replaced by a rewind (rewound.ts): the claude it stopped is on its way out; any other resumed it.
    const replaced = replacedOf(o.sessionId)
    if (replaced && stoppedProcess(replaced, o.pid, o.startedAt)) continue
    if (replaced) bringBack(o.sessionId)
    // Deleted (deleted.ts): the same, the claude it stopped on its way out, any other resumed it. A claude
    // left running in a terminal Hypernova doesn't hold stays in History while it rests, and at work again
    // (busy, or waiting on the owner) it's back on Home.
    const deleted = deletedOf(o.sessionId)
    if (deleted && stoppedProcess(deleted, o.pid, o.startedAt) && !(deleted.open && (o.status === 'busy' || o.status === 'waiting'))) continue
    if (deleted) undelete(o.sessionId)
    live.add(o.sessionId)
    if (agents) {
      jobMoved(o.jobId, o.sessionId)
      agentJobs.set(o.sessionId, o.jobId)
    }
    const r = sessions.get(o.sessionId) ?? upsertSession(o.sessionId, { cwd: o.cwd, origin: 'terminal', lastActivityAt: Number(o.statusUpdatedAt ?? o.updatedAt) || Date.now() })
    // Before the first read: whether Claude Code is busy says whether a queue read from the file still holds.
    // Set directly, so upsertSession's compare below can't see what the pid alone changes (removeLeavesOpen):
    // that's sent after it.
    const foreignBefore = inForeignTerminal(r)
    r.pid = o.pid
    noteProcess(r.id, o.startedAt)
    ensureParsed(r)
    // Claude Code's own permission dialog on its screen (terms.ts) waits on the owner like an approval.
    const hasPending = [...pending.values()].some((p) => p.approval.sessionId === r.id) || !!r.menu?.permission
    // Claude Code stays busy while agents run in the background after the main turn's Stop: the
    // main agent is idle then, and the session says so (its agents say they're at work).
    const busy = o.status === 'busy' && !(mainIdle.has(r.id) && backgroundRunning(r.id))
    // A `claude agents` job blocked on the owner can sit idle in the registry: its list says it waits.
    const state: SessionState = hasPending ? 'needs_you' : busy ? 'working' : o.status === 'waiting' || (agents && agentBlocked(o.sessionId)) ? 'needs_you' : 'idle'
    // Blocked with no dialog (the registry doesn't say waiting): Claude asked in words.
    const question = agents && state === 'needs_you' && !hasPending && o.status !== 'waiting' ? questionOf(o.sessionId) : null
    const patch: Partial<Rec> = { pid: o.pid, question }
    if (question) patch.activity = question
    // A job keeps the Claude Code it started on until `claude respawn` (AG4).
    if (agents) patch.agentOutdated = typeof o.version === 'string' ? outdatedClaude(o.version, installedNow()) : undefined
    // Claude Code stamps status changes; use that rather than "now" (a daemon restart isn't activity).
    const at = Number(o.statusUpdatedAt ?? o.updatedAt) || r.lastActivityAt
    if (r.state !== state) Object.assign(patch, { state, lastActivityAt: Math.max(r.lastActivityAt, at) })
    // Busy since its stamp: the turn's start, also when the daemon first sees it mid-turn (a restart).
    const busyAt = Number(o.statusUpdatedAt) || 0
    if (state === 'working' && r.turnStartedAt == null && busyAt > 0 && busyAt <= Date.now()) patch.turnStartedAt = busyAt
    if (state === 'idle') patch.activity = null
    if (o.name && r.title === 'New session') patch.title = o.name
    upsertSession(r.id, patch)
    if (inForeignTerminal(r) !== foreignBefore && sessions.get(r.id) === r) broadcast({ t: 'session', session: view(r) })
  }
  for (const r of sessions.values()) {
    // Its SessionEnd came first: once its process has gone too, the session has none, so
    // `claude agents`' list decides where a job is (applyAgentList), and it's still on Home.
    if (r.pid && !live.has(r.id) && r.state === 'ended' && !isSdk(r.id) && !replacedProcess(r.id, r.pid)) {
      try {
        process.kill(r.pid, 0)
      } catch {
        r.pid = null
      }
    }
    if (r.pid && !live.has(r.id) && r.state !== 'ended' && !isSdk(r.id) && !replacedProcess(r.id, r.pid)) {
      const pid = r.pid
      upsertSession(r.id, { state: 'ended', activity: null, pid: null, agentOutdated: undefined })
      // Its process is gone (quit without a SessionEnd, or crashed): so is its background work. A
      // process still there was only missing from one read (its file caught mid-write): it comes
      // back on the next poll, and its agents never stopped.
      try {
        process.kill(pid, 0)
      } catch {
        mainEnded(r.id)
        endSessionAgents(r.id)
      }
    }
  }
  // The sessions open now, so that after a restart of the Mac the daemon knows which ones it cut
  // short (reboot.ts). One whose mark ran out goes back to History: its clients hear of it.
  const open = [...sessions.values()].filter((r) => r.state !== 'ended' && !isSdk(r.id) && !isCodexRec(r)).map((r) => r.id)
  for (const id of noteOpen(open)) if (sessions.has(id)) upsertSession(id, {})
}

// ── The main agent's own turn ─────────────────────────────────────────────
// When the main turn stopped (its Stop hook), by session, until a later turn starts: a prompt, a
// main-agent tool call, or a turn the transcript shows starting (a task notification's, say).
const mainIdle = new Map<string, number>()

/** The main agent's turn ended (its Stop hook). */
export function mainStopped(id: string): void {
  mainIdle.set(id, Date.now())
}

/** The main agent works again, as of [at] (Mac time): only a turn after its Stop counts. */
export function mainActive(id: string, at = Date.now()): void {
  const stopped = mainIdle.get(id)
  if (stopped != null && at > stopped) mainIdle.delete(id)
}

/** The session ended: nothing more to remember about its main agent's turn. */
export function mainEnded(id: string): void {
  mainIdle.delete(id)
}

export const isLiveTerminal = (id: string) => {
  const r = sessions.get(id)
  return !!r && r.origin === 'terminal' && r.state !== 'ended' && !!r.pid
}

/** Open in a terminal Hypernova doesn't hold: a live claude in a terminal, no shared terminal of its, no job, not Codex. */
function inForeignTerminal(r: Rec): boolean {
  return r.origin === 'terminal' && r.state !== 'ended' && !!r.pid && !r.term && !agentJobs.has(r.id) && !isCodexRec(r) && !isSdk(r.id)
}

export function projectsFromSessions(): Map<string, { lastActivityAt: number; count: number }> {
  const out = new Map<string, { lastActivityAt: number; count: number }>()
  for (const r of sessions.values()) {
    const p = out.get(r.cwd) ?? { lastActivityAt: 0, count: 0 }
    p.count++
    p.lastActivityAt = Math.max(p.lastActivityAt, r.lastActivityAt)
    out.set(r.cwd, p)
  }
  return out
}
