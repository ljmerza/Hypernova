// The daemon's picture of every session and what clients hear of it (docs/PROTOCOL.md). The work is done by five
// pieces written from descriptions and kept as they came: hub/records/ (the records, the clients and the view sent
// to them, the turn's clock, model, effort and blocks), hub/transcripts/ (reading transcripts, events, the queue,
// which send a queued prompt came from, a command's live output, History), hub/approvals/ (asks waiting on the
// owner and how each closes), hub/registry/ (Claude Code's process registry and `claude agents` list, removal,
// restarts, the main agent's own turn) and hub/usage/ (the usage meter). This file hands them the daemon and each
// other, and exports them under the names the rest of the daemon uses. Every export is a function declaration, so a
// module that reaches this one through an import cycle can hold on to it before this file has run.
import { join } from 'node:path'
import { dbg } from './debug-log.ts'
import { postOut } from './posts.ts'
import { questionWords } from './question-words.ts'
import { CLAUDE_DIR, installedClaudeVersion, log, outdatedClaude, workspaceNameOf, workspaceSlug, tail, clipText } from './util.ts'
import { guessedTitle, readOneLine, releaseAbsorbed, startsWorkers, hideSecrets, freshReadState, newToolPost, upcomingNow, upcomingView, squash, turnOutput, type Ev, type ReadState, type ToolEv } from './normalize.ts'
import { paceFor, logSample, type Pace } from './usage-rate.ts'
import { chartsAfterLine, noteChartCall } from './charts.ts'
import { linkWorkers, detachedRunning, endChatWorkers, startedDetached, noteProcess } from './agents.ts'
import { managedFor, runsInSdk, paysByPlan, listPhones, managedChats, settings } from './store.ts'
import type { TtyView } from './terms.ts'
import { registryBusy, type Dialog } from './term-link.ts'
import { concealedCwd } from './term/hidden.ts'
import type { PlanWindow } from './usage-screen.ts'
import type { Blocker, LimitNotice } from './blockers.ts'
/** A session's heldUp (the Session.blocked rows); the server's pieces keep their own block (own-names.ts converts). */
import { blockOf, fileOut, heldUpOf, type HeldUp as Blocked } from './own-names.ts'
import { endedByRestart, predatesBoot, rememberOpen, restartsOnBoot, beginAfterBoot } from './reboot.ts'
import { bringBack, replacedOf, setReplaced, stoppedProcess, wentOn } from './rewound.ts'
import { deletedOf, setDeleted, undelete } from './deleted.ts'
import { offeredByResume } from './resume-offer.ts'
import { openHeadless } from './headless.ts'
import { isolationOf, mirrorPathFor, starterWentOn, stickyOf } from './iso/sessions.ts'
import { getIdentity, noteObstacle, noteBackendFine, noteCapAlert, noteSignin, stillObstructs, allowanceStale } from './account.ts'
import { folderAccess } from './files.ts'
import { bypassRefusedForRoot } from './platform.ts'
import { hopOf } from './switch-book.ts'
import { blockedCount, forgetBlocked, noteBlocked, onBlockedChange, sawToolResult, takeRetryGrant } from './blocked.ts'
import { heldView, moveHeld, pendingName, type HeldView } from './held.ts'
import { clearedFrom, linkCleared, namingTitle } from './cleared.ts'
import { TODO_TOOLS, todoNow, type TodoNow } from './todos.ts'
import { ruleString } from './always.ts'
import { deaths, jobEnd } from './job-deaths.ts'
import { prCacheReader, reviewCount } from './pr-review.ts'
import { openRecords, type Subscriber, type ChatRecord as RecordsRec, type Chat as RecordsSession } from './hub/records/records.ts'
import { openTranscripts } from './hub/transcripts/transcripts.ts'
import type { TranscriptsHost } from './hub/transcripts/contract.ts'
import { ABSENT_TEXT, ABSENT_MS, HANDED_BACK as HANDED_BACK_WORDS, CHAT_TOOLS, openApprovals, type Answer, type HandedBackAsk } from './hub/approvals/approvals.ts'
import { openRegistry, type AgentJob } from './hub/registry/registry.ts'
import { openUsage, type ModelWindow, type Reading, type Usage as MeterUsage } from './hub/usage/usage.ts'

export type { ChatState as SessionState, TurnStep, TurnNow } from './hub/records/records.ts'
export type { Approval, ApprovalAsk, AwayRule, Answer } from './hub/approvals/approvals.ts'
export type { Window, ModelWindow, ProbeHealth } from './hub/usage/usage.ts'
export type { LlmBucket } from './hub/usage/contract.ts'
export type { AgentJob } from './hub/registry/registry.ts'
export { ABSENT_TEXT as AWAY_MESSAGE, ABSENT_MS as AWAY_MS, CHAT_TOOLS as SESSION_TOOLS }
/** The notice's two wordings for asks handed back to Claude Code's own dialog. */
export const HANDED_BACK: { readonly terminal: string; readonly card: string } = HANDED_BACK_WORDS
/** The usage clients get, with the spend pace's own type. */
export type Allowance = Omit<MeterUsage, 'rate'> & { rate?: Pace | null }
/** What carrying on after a limit (resume.ts) hears of each session, and what it adds to the block a session shows. */
type CarryOnHooks = {
  blocked(sessionId: string, block: Blocked | null, at: number): void
  replied(sessionId: string, at: number): void
  noticed(sessionId: string, notice: LimitNotice, at: number): void
  view(session: Chat): Blocked | null
}

/** A session as clients receive it, with the daemon's own types for what the records piece passes through. */
export type Chat = Omit<RecordsSession, 'tty' | 'dialog' | 'heldUp' | 'parked' | 'todo'> & {
  tty: TtyView | null
  dialog: Dialog | null
  heldUp: Blocked | null
  parked?: HeldView[]
  todo: TodoNow | null
  /** The name a pending rename gives it (held.ts); absent when none waits. */
  pendingHeading?: string
}
/** A session's record: what a client sees of it, its transcript as read so far, its process. */
type ChatRecord = Omit<RecordsRec, 'tty' | 'dialog' | 'heldUp' | 'parked' | 'todo' | 'parse'> & Pick<Chat, 'tty' | 'dialog' | 'heldUp'> & { todo?: TodoNow | null; parse: ReadState | null }

/**
 * The pieces' debug lines, all about a session. Each is its own call with fixed words, as the debug log's
 * check reads them from the source (debug-log.test.ts).
 */
function sessionDebug(event: string, fields?: Record<string, unknown>): void {
  if (event === 'new') dbg('session', 'new', fields as never)
  else if (event === 'state') dbg('session', 'state', fields as never)
  else if (event === 'removed') dbg('session', 'removed', fields as never)
}

/** A notice's tone as the transcript reader keeps it; the wire's words (plain, alert) are taken too. */
const TONE = { info: 'info', warn: 'warn', error: 'error', plain: 'info', alert: 'warn' } as const
/** The usage meter's window words as the account names its limit's window on the wire. */
const BUCKET = { five_hour: 'short_window', seven_day: 'weekly_window' } as const
/** What this file reads of the account, under the wire's names (account.ts makes it). */
type AccountSeen = { condition: string; cap?: { bucket: string } | null }
const accountNow = (): AccountSeen => getIdentity() as unknown as AccountSeen

/** Sessions of the server's own one-off Claude Code runs in a person's folder (trust/trust.ts): never listed. */
const quietChats = new Set<string>()
/** [id] is (or no longer is) one of the server's own one-off runs, passed over as a session run through the SDK is. */
export function quietChat(id: string, on: boolean): void {
  if (on) quietChats.add(id)
  else quietChats.delete(id)
}
/** Whether [id] is one of the server's own one-off runs (quietChat). */
export const isQuietChat = (id: string): boolean => quietChats.has(id)
const notListed = (id: string): boolean => runsInSdk(id) || quietChats.has(id)
/**
 * `claude -p` and Agent SDK runs the server didn't start (headless.ts): the registry poll and History's reading at start
 * pass them over, and their hooks are ignored. The server's own are known by its saved record or its quiet one-offs;
 * one the person took off Home back when such runs were listed keeps its removal mark, and its place in History.
 */
const headless = openHeadless({
  claudeDir: () => CLAUDE_DIR,
  own: (id) => managedFor(id) !== undefined || quietChats.has(id) || deletedOf(id) != null,
  listed: (id) => records.getSession(id) !== undefined,
})
/** Whether a hook for [id] comes from a `claude -p` or Agent SDK run the server didn't start: then it's ignored. */
export function headlessHook(id: string): boolean {
  return headless.fromHook(id)
}

/** The pieces reach each other only through these, so none is needed before all are open. */
const asRec = (r: unknown): ChatRecord => r as ChatRecord
const raw = (r: ChatRecord): RecordsRec => r as unknown as RecordsRec

const records = openRecords({
  claudeDir: () => CLAUDE_DIR,
  home: () => process.env.HOME ?? '/',
  projectSlug: (cwd) => workspaceSlug(cwd),
  projectNameOf: (cwd) => workspaceNameOf(cwd),
  managed: (id) => managedFor(id) as never,
  isSdk: (id) => runsInSdk(id),
  isSubscription: (providerId) => paysByPlan(providerId),
  bypassBlockedByRoot: () => bypassRefusedForRoot(),
  clearedFrom: (id) => clearedFrom(id),
  isDeleted: (id) => deletedOf(id) != null,
  isReplaced: (id) => replacedOf(id) != null,
  cutByRestart: (id) => endedByRestart(id),
  runsAgain: (id) => restartsOnBoot(id),
  folderView: (cwd) => {
    const f = folderAccess(cwd)
    return { browsable: f.canOpenFolder, outsideProjects: f.beyondWorkspaces }
  },
  switchLink: (id) => {
    // Only a session that switched agents carries the links.
    const { from, to } = hopOf(id)
    return { from: from ?? undefined, to: to ?? undefined }
  },
  blockedCount: (id) => blockedCount(id),
  heldView: (id) => heldView(id),
  agentJobOf: (id) => registry.agentJobOf(id),
  jobDied: (id) => registry.jobDied(id),
  pendingApprovalIds: (id) => approvals.pendingIdsOf(id),
  sessionEnded: (id) => approvals.sessionEnded(id),
  backgroundRunning: (id) => detachedRunning(id),
  launchedInBackground: (id, toolUseId) => startedDetached(id, toolUseId),
  isLauncher: (name) => startsWorkers(name),
  maskSecrets: (text) => hideSecrets(text),
  turnOutput: (parse) => turnOutput(parse as unknown as ReadState),
  todoNow: (events) => todoNow(events as unknown as Ev[]) as never,
  questionWords: (text) => questionWords(text),
  noteBlocker: (b, o) => noteObstacle(b as Blocker, o),
  noteHealthy: (providerId, at, model) => noteBackendFine(providerId, at, model),
  noteLogin: (at) => noteSignin(at),
  noteLimitNotice: (n, at) => noteCapAlert(n as never, at),
  stillBlocks: (b, providerId, at) => stillObstructs(blockOf(b)!, providerId, at),
  dbg: (_area, event, fields) => sessionDebug(event, fields),
  log: (...parts) => log(...parts),
})

// Isolated sessions (iso/sessions.ts) are read from the server's own copy of their transcript, never from a file the
// session can write: every change to one of their records keeps that path. Their views carry `isolation`.
const upsertRecord = records.upsertSession
records.upsertSession = ((id: string, patch: Record<string, unknown>) => {
  const e = stickyOf(id)
  return upsertRecord(id, (e ? { ...patch, transcriptPath: mirrorPathFor(e.cwd, id) } : patch) as never)
}) as typeof records.upsertSession
/**
 * [v] (a session's view) with its isolation, when it ran isolated, and the name a pending rename gives it once Claude
 * Code's prompt is free (`pendingHeading`, held.ts), when one waits.
 */
function withIsolation<T>(v: T): T {
  const ref = (v as { ref?: unknown } | null)?.ref
  const iso = typeof ref === 'string' ? isolationOf(ref) : null
  // The one that started it, under the id the apps know it by now (a rewind's copy; a /clear's: goesOnAs).
  if (iso?.startedBy) iso.startedBy = wentOn(iso.startedBy)
  if (iso) (v as Record<string, unknown>).isolation = iso
  const pending = typeof ref === 'string' ? pendingName(ref) : null
  if (pending !== null) (v as Record<string, unknown>).pendingHeading = pending
  return v
}
records.tapBroadcast((msg) => {
  const m = msg as { topic?: string; chat?: unknown }
  if (m.topic === 'chat.changed' && m.chat) withIsolation(m.chat)
})

const logReader = openTranscripts({
  getSession: (id) => records.getSession(id) as never,
  listSessionRecs: () => records.listSessionRecs() as never,
  upsertSession: (id, patch) => records.upsertSession(id, patch as never) as never,
  quietly: (f) => records.quietly(f),
  resyncClients: () => records.resyncClients(),
  broadcast: (msg) => records.broadcast(msg),
  refreshTurn: (r) => records.refreshTurn(r as never),
  refreshTodo: (r) => records.refreshTodo(r as never),
  noteToolStart: (id, toolUseId, at) => records.noteToolStart(id, toolUseId, at),
  modelFromTranscript: (r, model) => records.modelFromTranscript(r as never, model),
  // The reader keeps the server's own block for what stops Claude; the records read it as the session's heldUp
  // (Session.blocked rows), so it is given to them in those names for the moment they read it.
  applyAccount: (r) => {
    const parse = r.parse
    const tb = parse?.blocker
    if (!parse || !tb) return records.applyAccount(r as never)
    parse.blocker = { ...tb, blocked: heldUpOf(tb.blocked) } as never
    try {
      records.applyAccount(r as never)
    } finally {
      parse.blocker = tb
    }
  },
  newParseState: () => freshReadState(),
  feedLine: (st, line) => {
    readOneLine(st as ReadState, line)
    chartsAfterLine(st as ReadState, line)
  },
  flushAbsorbed: (st, before) => releaseAbsorbed(st as ReadState, before),
  queueNow: (st) => upcomingNow(st as ReadState),
  // A session's upcoming prompts are on the wire (Session.queue rows); the reader's queue keeps its own names.
  queueView: (entries) => upcomingView(entries).map((q) => {
    const { id, text, files, at, clientId, ...rest } = q as unknown as { id: string; text: string; files?: unknown[]; at: number; clientId: string | null }
    return { ...rest, ref: id, content: text, ...(files ? { documents: files.map(fileOut) } : {}), moment: at, sendRef: clientId } as never
  }),
  squash: (text) => squash(text),
  fallbackTitle: (st) => guessedTitle(st as ReadState),
  newToolEvent: (id, name, input, ts) => newToolPost(id, name, input, ts),
  isLauncher: (name) => startsWorkers(name),
  registryBusy: (pid) => registryBusy(pid),
  sawToolResult: (id, ev) => sawToolResult(id, ev),
  toolResultSeen: (toolUseId) => approvals.resolveByToolUse(toolUseId),
  applyLinks: (id, links, quiet) => linkWorkers(id, links, quiet),
  launchedInBackground: (id, toolUseId) => startedDetached(id, toolUseId),
  mainActive: (id, at) => registry.mainActive(id, at),
  isSdk: (id) => runsInSdk(id),
  isSubscription: (providerId) => paysByPlan(providerId),
  managed: (id) => managedFor(id),
  managedSessions: () => managedChats(),
  isReplaced: (id) => replacedOf(id) != null,
  isDeleted: (id) => deletedOf(id) != null,
  isHiddenCwd: (cwd) => concealedCwd(cwd),
  offeredByResume: (path) => offeredByResume(path),
  headlessTranscript: (id, path) => headless.fromTranscript(id, path),
  startAfterBoot: (lastActivity, termSessions) => void beginAfterBoot(lastActivity, termSessions),
  namingTitle: (title) => namingTitle(title),
  trimText: (s, max) => clipText(s, max),
  keepEnd: (s) => tail(s),
  isTodoTool: (name) => TODO_TOOLS.has(name),
  claudeDir: () => CLAUDE_DIR,
  // Where Claude Code writes a background command's output file.
  tasksDir: () => join('/private/tmp', `claude-${process.getuid?.() ?? 501}`),
  // The live feed's post.added carries the event under the wire's names (posts.ts); the reader keeps its own.
  postOut: (ev) => postOut(ev),
  log: (...parts) => log(...parts),
})

const approvals = openApprovals({
  getSession: (id) => records.getSession(id),
  eventOf: (sessionId, eventId) => getChat(sessionId)?.parse?.byId.get(eventId) as never,
  putEvent: (sessionId, ev) => logReader.putEvent(sessionId, ev as never),
  emitEvent: (sessionId, eventId) => logReader.emitEvent(sessionId, eventId),
  dropEvent: (sessionId, eventId) => logReader.dropEvent(sessionId, eventId),
  notice: (sessionId, text, tone) => notice(sessionId, text, tone),
  setState: (sessionId, state, activity) => records.setState(sessionId, state, activity),
  upsertSession: (sessionId, patch) => void records.upsertSession(sessionId, patch as never),
  broadcast: (msg) => records.broadcast(msg),
  takeRetryGrant: (sessionId, tool, input) => takeRetryGrant(sessionId, tool, input),
  noteBlocked: (sessionId, call) => noteBlocked(sessionId, call),
  ruleString: (v) => ruleString(v),
  mainIdle: (sessionId) => registry.mainIsIdle(sessionId),
  backgroundRunning: (sessionId) => detachedRunning(sessionId),
  deviceCount: () => listPhones().length,
  log: (line, ...rest) => log(line, ...rest),
})

const prStatuses = prCacheReader(join(CLAUDE_DIR, 'gh-pr-status-cache.json'))

const registry = openRegistry({
  getSession: (id) => records.getSession(id) as never,
  listSessionRecs: () => records.listSessionRecs() as never,
  upsertSession: (id, patch) => records.upsertSession(id, patch as never) as never,
  resend: (id) => records.resend(id),
  removeRecord: (id, replacedBy) => records.removeRecord(id, replacedBy),
  inForeignTerminal: (r) => records.inForeignTerminal(r as never),
  ensureParsed: (r) => void logReader.ensureParsed(r as never),
  hasTranscript: (r) => logReader.hasTranscript(r as never),
  carryClearedTitle: (from, to) => logReader.carryClearedTitle(from, to),
  hasPending: (id) => approvals.hasPending(id),
  resolveSession: (id, mainOnly, why) => approvals.resolveSession(id, mainOnly, why),
  forgetSessionAllowed: (id) => approvals.forgetSessionAllowed(id),
  carryAllowed: (from, to) => approvals.carryAllowed(from, to),
  backgroundRunning: (id) => detachedRunning(id),
  endSessionAgents: (id) => endChatWorkers(id),
  noteProcess: (id, startedAt) => noteProcess(id, startedAt as never),
  isSdk: (id) => notListed(id),
  headlessRun: (id, entrypoint) => headless.fromRegistry(id, entrypoint),
  managed: (id) => managedFor(id),
  claudeAgentsOn: () => settings.claudeAgents === true,
  removalOf: (id) => deletedOf(id),
  setRemoval: (id, pid, at, open) => setDeleted(id, pid, at, open),
  clearRemoval: (id) => undelete(id),
  replacedOf: (id) => replacedOf(id),
  setReplaced: (id, by, pid) => setReplaced(id, by, pid),
  bringBack: (id) => bringBack(id),
  stoppedProcess: (mark, pid, startedAt) => stoppedProcess(mark, pid, startedAt),
  fromBeforeBoot: (startedAt) => predatesBoot(startedAt),
  noteOpen: (ids) => rememberOpen(ids),
  runsAgain: (id) => restartsOnBoot(id),
  isHiddenCwd: (cwd) => concealedCwd(cwd),
  signedOut: () => accountNow().condition === 'signed_out',
  jobEnd: (job) => jobEnd(job),
  seeJobs: (jobs) => deaths.see(jobs),
  linkCleared: (from, to) => goesOnAs(from, to),
  moveHeld: (from, to) => moveHeld(from, to),
  forgetBlocked: (id) => forgetBlocked(id),
  // The session's engineOutdated, under the wire's names (Session.agentOutdated rows); util.ts keeps its own.
  outdatedClaude: (runs, installed) => {
    const o = outdatedClaude(runs, installed)
    return o ? ({ tally: o.runs, present: o.installed } as never) : undefined
  },
  installedClaudeVersion: () => installedClaudeVersion(),
  // Claude Code's "Ready for review" (pr-review.ts): its own pull request cache, read again only when it changes.
  reviewOf: (state, status) => reviewCount(state, prStatuses(), status),
  claudeDir: () => CLAUDE_DIR,
  transcriptPathFor: (cwd, id) => records.transcriptPathFor(cwd, id),
  trimText: (s, max) => clipText(s, max),
  processAlive: (pid) => {
    try {
      process.kill(pid, 0)
      return true
    } catch {
      return false
    }
  },
  broadcast: (msg) => records.broadcast(msg),
  dbg: (_area, event, fields) => sessionDebug(event, fields),
  log: (...parts) => log(...parts),
})

const usage = openUsage({
  stale: () => allowanceStale(),
  limitedAt: (window) => {
    const account = accountNow()
    return account.condition === 'capped' && account.cap?.bucket === BUCKET[window]
  },
  working: () => records.anythingWorking(),
  recordReading: (window, pct, resetsAt, observedAt, forced) => logSample(window, pct, resetsAt, observedAt, forced),
  rate: (working, fiveHour, sevenDay, now) => paceFor(working, fiveHour as never, sevenDay as never, now) as never,
  broadcast: (msg) => records.broadcast(msg),
})

// A session's Blocked tab changed: clients hear the session again (the count is read as it's sent).
onBlockedChange((id) => records.resend(id))

// Phones and other listeners (hub/records).
export function joinClient(c: Subscriber): () => void {
  return records.addClient(c)
}
export function tapFanOut(f: (msg: object) => void): void {
  records.tapBroadcast(f)
}
export function fanOut(msg: object): void {
  records.broadcast(msg)
}
export function audienceSize(): number {
  return records.clientCount()
}
export function handsetsLinked(): number {
  return records.phoneCount()
}

// Each session's record and what phones get of it (hub/records).
export function isCodexChat(r: { engine?: string }): boolean {
  return r.engine === 'codex'
}
export function transcriptFile(cwd: string, id: string): string {
  // An isolated session's transcript is the server's own copy (iso/sessions.ts), never one in Claude Code's folder.
  return stickyOf(id) ? mirrorPathFor(cwd, id) : records.transcriptPathFor(cwd, id)
}
export function view(r: ChatRecord): Chat {
  return withIsolation(records.view(raw(r)) as unknown as Chat)
}
export function getChat(id: string): ChatRecord | undefined {
  const r = records.getSession(id)
  return r && asRec(r)
}
export function listChatRecs(): ChatRecord[] {
  return records.listSessionRecs().map(asRec)
}
export function listChats(): Chat[] {
  return (records.listSessions() as unknown as Chat[]).map(withIsolation)
}
/** The terminal or job that ran [from] now runs [to]; true if that was /clear's doing (cleared.ts). What [from] started names [to] then. */
export function goesOnAs(from: string, to: string): boolean {
  if (!linkCleared(from, to)) return false
  for (const id of starterWentOn(from, to)) {
    const r = getChat(id)
    if (r) fanOut({ topic: 'chat.changed', chat: view(r) })
  }
  return true
}
export function upsertChat(id: string, patch: Partial<ChatRecord> & { workFolder?: string }): ChatRecord {
  return asRec(records.upsertSession(id, patch as never))
}
export function setCondition(id: string, state: RecordsSession['condition'], activity?: string | null): void {
  records.setState(id, state, activity)
}
export function isLiveTty(id: string): boolean {
  return records.isLiveTerminal(id)
}
/** Each folder sessions ran in: its latest activity (under the wire's name, as a project shows it) and how many. */
export function workspacesFromChats(): Map<string, { recentTime: number; count: number }> {
  return new Map([...records.projectsFromSessions()].map(([path, p]) => [path, { recentTime: p.lastActivityAt, count: p.count }]))
}
export function carryOnWith(h: CarryOnHooks): void {
  records.resumeWith(h as never)
}
export function noteScreenTokens(id: string, tokens: number, seconds: number | null = null): void {
  records.noteScreenTokens(id, tokens, seconds)
}
export function noteThreadOutput(id: string, total: number, last: number): void {
  records.noteThreadOutput(id, total, last)
}
export function sameLlm(a: string | null | undefined, b: string | null | undefined): boolean {
  return records.sameModel(a, b)
}
export function noteStatusLlm(id: string, model: unknown, at: number): void {
  records.noteStatusModel(id, model, at)
}
export function noteEffortSet(id: string, at = Date.now()): void {
  records.noteEffortSet(id, at)
}
export function noteStatusEffort(id: string, level: unknown, at: number): void {
  records.noteStatusEffort(id, level, at)
}
export function setHoldUp(id: string, b: Blocked | null, at = Date.now()): void {
  records.setBlocked(id, b, at)
}
export function reviewHoldUps(): void {
  records.reviewBlocked()
}
export function stallChat(id: string, b: Blocker, at = Date.now()): void {
  records.blockSession(id, b, at)
}
export function chatFine(id: string, at: number, model: string): void {
  records.sessionHealthy(id, at, model)
}
export function anyBusy(): boolean {
  return records.anythingWorking()
}

// Reading transcripts into the chat (hub/transcripts).
export function readerFor(r: ChatRecord): ReadState {
  return logReader.ensureParsed(r as never) as ReadState
}
export function postsFor(id: string, limit = 400): Ev[] {
  return logReader.eventsFor(id, limit) as Ev[]
}
export function putPost(sessionId: string, ev: Ev): void {
  logReader.putEvent(sessionId, ev)
}
export function emitPost(sessionId: string, id: string): void {
  logReader.emitEvent(sessionId, id)
}
/** A notice in the chat, in the reader's tone words (info, warn, error); the wire's are taken as well. */
export function notice(sessionId: string, text: string, tone: 'info' | 'warn' | 'error' | 'plain' | 'alert' = 'info'): void {
  logReader.notice(sessionId, text, TONE[tone])
}
export function dropEvent(sessionId: string, id: string): void {
  logReader.dropEvent(sessionId, id)
}
export function readQueueNow(id: string): void {
  logReader.readQueueNow(id)
}
export function lastRead(id: string): void {
  logReader.finalRead(id)
}
export function copyPostsFrom(id: string, parentId: string): void {
  logReader.seedFrom(id, parentId)
}
export function loadPast(id: string, events: Ev[]): void {
  logReader.loadHistory(id, events)
}
export function scanTranscripts(): void {
  logReader.pollTranscripts()
}
export function toolBusy(id: string): boolean {
  return logReader.toolRunning(id)
}
export function openTool(sessionId: string, toolUseId: string, name: string, input: Record<string, unknown>): ToolEv {
  const ev = logReader.startTool(sessionId, toolUseId, name, input) as ToolEv
  noteChartCall(getChat(sessionId)?.parse ?? null, ev, input)
  return ev
}
export function rememberPaste(termId: string, clientId: string, text: string): void {
  logReader.notePaste(termId, clientId, text)
}
export function dropPaste(termId: string, clientId: string, afterMs = 0): void {
  logReader.forgetPaste(termId, clientId, afterMs)
}
export function keepTyped(termId: string, clientId: string, ms: number): void {
  logReader.keepTyped(termId, clientId, ms)
}
export function matchPaste(termId: string | null | undefined, content: string | null, ts = Date.now()) {
  return logReader.claimPaste(termId, content, ts)
}
export function claimRewritten(termId: string | null | undefined, ts: number) {
  return logReader.claimRewritten(termId, ts)
}
export function discover(): void {
  logReader.discover()
}
export function discoverOlder(): Promise<number> {
  return logReader.discoverOlder()
}
export function carryClearedTitle(from: string, to: string): void {
  logReader.carryClearedTitle(from, to)
}

// Asks waiting on the owner (hub/approvals).
export function pendingPermits() {
  return approvals.pendingApprovals()
}
export function hasEnrolledPhone(): boolean {
  return approvals.hasPairedDevice()
}
export function requestPermit(...args: Parameters<typeof approvals.requestApproval>): Promise<Answer> {
  return approvals.requestApproval(...args)
}
export function settlePermit(id: string, ans: Answer, by: 'phone' | 'mac'): boolean {
  return approvals.answerApproval(id, ans, by)
}
export function allowSeveral(sessionId: string, ids: string[], by: 'phone' | 'mac'): { allowed: string[]; gone: string[] } | null {
  return approvals.allowSeveral(sessionId, ids, by)
}
export function settleChatPermits(sessionId: string, mainOnly = false, why = 'moved_on'): void {
  approvals.resolveSession(sessionId, mainOnly, why)
}
export function settleByToolUse(toolUseId: string): void {
  approvals.resolveByToolUse(toolUseId)
}
export function noteDialogOnScreen(sessionId: string, dialog: { command: string | null } | null): void {
  approvals.noteDialogOnScreen(sessionId, dialog)
}
export function noteTermDialog(sessionId: string, dialog: boolean, card: boolean): void {
  approvals.noteTermDialog(sessionId, dialog, card)
}
export function settleHandBack(sessionId: string, answered: (a: HandedBackAsk) => boolean): void {
  approvals.settleHandBack(sessionId, answered)
}
export function allowedForChat(sessionId: string, tool: string): boolean {
  return approvals.allowedForSession(sessionId, tool)
}
export function sessionAllowedTools(sessionId: string): string[] {
  return approvals.sessionAllowedTools(sessionId)
}
export function sessionAlwaysRules(sessionId: string): string[] {
  return approvals.sessionAlwaysRules(sessionId)
}
export function forgetChatAllowed(sessionId: string): void {
  approvals.forgetSessionAllowed(sessionId)
}
export function chatRule(tool: string) {
  return approvals.sessionRule(tool)
}

// Claude Code's process list, its background jobs, removing and restarting (hub/registry).
export function scanRegistry(): void {
  registry.pollRegistry()
}
export function applyAgentList(list: AgentJob[]): void {
  registry.applyAgentList(list)
}
export function agentJobOf(id: string): string | null {
  return registry.agentJobOf(id)
}
export function sessionOfAgentJob(job: string): string | null {
  return registry.sessionOfAgentJob(job)
}
export function agentJobState(job: string): { state: string | null; sessionId: string | null } | null {
  return registry.agentJobState(job)
}
export function noteAgentJob(id: string, job: string): void {
  registry.noteAgentJob(id, job)
}
export function agentStopped(id: string): boolean {
  return registry.agentStopped(id)
}
export function forgetSession(id: string): void {
  registry.forgetSession(id)
}
export function removeFromHome(id: string, pid: number | null, open = false): void {
  registry.removeFromHome(id, pid, open)
}
export function replaceSession(id: string, by: string, pid: number | null): void {
  registry.replaceSession(id, by, pid)
}
export function flagRestart(id: string, pid: number | null, ms: number): void {
  registry.markRestarting(id, pid, ms)
}
export function unflagRestart(id: string): void {
  registry.clearRestarting(id)
}
export function comingBack(id: string, now = Date.now()): boolean {
  return registry.isRestarting(id, now)
}
export function topStopped(id: string): void {
  registry.mainStopped(id)
}
export function topActive(id: string, at = Date.now()): void {
  registry.mainActive(id, at)
}
export function topEnded(id: string): void {
  registry.mainEnded(id)
}

// The usage meter (hub/usage).
export function getAllowance(): Allowance {
  return usage.getUsage() as Allowance
}
export function offerAllowance(five: Reading | null, seven: Reading | null, observedAt: number, forced = false, noFive = false): void {
  usage.offerUsage(five, seven, observedAt, forced, noFive)
}
export function offerScreenAllowance(five: PlanWindow | null, seven: PlanWindow | null, observedAt: number, noFive = false): void {
  usage.offerScreenUsage(five, seven, observedAt, noFive)
}
export function forceAllowance(window: 'five_hour' | 'seven_day', resetsAt: number, observedAt: number): void {
  usage.forceUsage(window, resetsAt, observedAt)
}
export function offerLlmAllowance(models: ModelWindow[], now = Date.now()): void {
  usage.offerModelUsage(models, now)
}
export function markLlmAllowanceStale(): void {
  usage.markModelUsageStale()
}
export function setProbeOk(ok: boolean, since: number | null): void {
  usage.setProbeHealth(ok, since)
}
export function announceAllowance(): void {
  usage.sendUsage()
}
export function tickAllowance(): void {
  usage.tickUsage()
}
