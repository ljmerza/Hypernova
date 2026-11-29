// Modified by Leonardo Merza, 2026. See NOTICE.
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
import { CLAUDE_DIR, installedClaudeVersion, log, outdatedClaude, projectNameOf, projectSlug, tail, trimText } from './util.ts'
import { fallbackTitle, feedLine, flushAbsorbed, isLauncher, maskSecrets, newParseState, newToolEvent, queueNow, queueView, squash, turnOutput, type Ev, type ParseState, type ToolEv } from './normalize.ts'
import { rateFor, recordReading, type Rate } from './usage-rate.ts'
import { chartsAfterLine, noteChartCall } from './charts.ts'
import { applyLinks, backgroundRunning, endSessionAgents, launchedInBackground, noteProcess } from './agents.ts'
import { getManaged, isSdk, isSubscription, listDevices, managedSessions, settings } from './store.ts'
import type { TermView } from './terms.ts'
import { registryBusy, type Menu } from './term-link.ts'
import { isHiddenCwd } from './term/hidden.ts'
import type { PlanWindow } from './usage-screen.ts'
import type { Blocker, LimitNotice } from './blockers.ts'
/** A session's heldUp (the Session.blocked rows); the server's pieces keep their own block (own-names.ts converts). */
import { blockOf, fileOut, heldUpOf, type HeldUp as Blocked } from './own-names.ts'
import { cutByRestart, fromBeforeBoot, noteOpen, runsAgain, startAfterBoot } from './reboot.ts'
import { bringBack, replacedOf, setReplaced, stoppedProcess } from './rewound.ts'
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
import { ruleString } from './always.ts'
import { deaths, jobEnd } from './job-deaths.ts'
import { prCacheReader, reviewCount } from './pr-review.ts'
import { openRecords, type Client, type Rec as RecordsRec, type Session as RecordsSession } from './hub/records/records.ts'
import { openTranscripts } from './hub/transcripts/transcripts.ts'
import type { TranscriptsHost } from './hub/transcripts/contract.ts'
import { AWAY_MESSAGE, AWAY_MS, HANDED_BACK as HANDED_BACK_WORDS, SESSION_TOOLS, openApprovals, type Answer, type HandedBackAsk } from './hub/approvals/approvals.ts'
import { openRegistry, type AgentJob } from './hub/registry/registry.ts'
import { openUsage, type ModelWindow, type Reading, type Usage as MeterUsage } from './hub/usage/usage.ts'

export type { SessionState, TurnStep, TurnNow } from './hub/records/records.ts'
export type { Approval, ApprovalAsk, AwayRule, Answer } from './hub/approvals/approvals.ts'
export type { Window, ModelWindow, ProbeHealth } from './hub/usage/usage.ts'
export type { AgentJob } from './hub/registry/registry.ts'
export { AWAY_MESSAGE, AWAY_MS, SESSION_TOOLS }
/** The notice's two wordings for asks handed back to Claude Code's own dialog. */
export const HANDED_BACK: { readonly terminal: string; readonly card: string } = HANDED_BACK_WORDS
/** The usage clients get, with the spend pace's own type. */
export type Usage = Omit<MeterUsage, 'rate'> & { rate?: Rate | null }
/** What carrying on after a limit (resume.ts) hears of each session, and what it adds to the block a session shows. */
type ResumeHooks = {
  blocked(sessionId: string, block: Blocked | null, at: number): void
  replied(sessionId: string, at: number): void
  noticed(sessionId: string, notice: LimitNotice, at: number): void
  view(session: Session): Blocked | null
}

/** A session as clients receive it, with the daemon's own types for what the records piece passes through. */
export type Session = Omit<RecordsSession, 'tty' | 'dialog' | 'heldUp' | 'parked' | 'todo'> & {
  tty: TermView | null
  dialog: Menu | null
  heldUp: Blocked | null
  parked?: HeldView[]
  todo: TodoNow | null
}
/** A session's record: what a client sees of it, its transcript as read so far, its process. */
type Rec = Omit<RecordsRec, 'tty' | 'dialog' | 'heldUp' | 'parked' | 'todo' | 'parse'> & Pick<Session, 'tty' | 'dialog' | 'heldUp'> & { todo?: TodoNow | null; parse: ParseState | null }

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
const accountNow = (): AccountSeen => getAccount() as unknown as AccountSeen

/** The pieces reach each other only through these, so none is needed before all are open. */
const asRec = (r: unknown): Rec => r as Rec
const raw = (r: Rec): RecordsRec => r as unknown as RecordsRec

const records = openRecords({
  claudeDir: () => CLAUDE_DIR,
  home: () => process.env.HOME ?? '/',
  projectSlug: (cwd) => projectSlug(cwd),
  projectNameOf: (cwd) => projectNameOf(cwd),
  managed: (id) => getManaged(id) as never,
  isSdk: (id) => isSdk(id),
  isSubscription: (providerId) => isSubscription(providerId),
  bypassBlockedByRoot: () => bypassBlockedByRoot(),
  clearedFrom: (id) => clearedFrom(id),
  isDeleted: (id) => deletedOf(id) != null,
  isReplaced: (id) => replacedOf(id) != null,
  cutByRestart: (id) => cutByRestart(id),
  runsAgain: (id) => runsAgain(id),
  folderView: (cwd) => {
    const f = folderView(cwd)
    return { browsable: f.canOpenFolder, outsideProjects: f.beyondWorkspaces }
  },
  switchLink: (id) => {
    // Only a session that switched agents carries the links.
    const { from, to } = linkOf(id)
    return { from: from ?? undefined, to: to ?? undefined }
  },
  blockedCount: (id) => blockedCount(id),
  heldView: (id) => heldView(id),
  agentJobOf: (id) => registry.agentJobOf(id),
  jobDied: (id) => registry.jobDied(id),
  pendingApprovalIds: (id) => approvals.pendingIdsOf(id),
  sessionEnded: (id) => approvals.sessionEnded(id),
  backgroundRunning: (id) => backgroundRunning(id),
  launchedInBackground: (id, toolUseId) => launchedInBackground(id, toolUseId),
  isLauncher: (name) => isLauncher(name),
  maskSecrets: (text) => maskSecrets(text),
  turnOutput: (parse) => turnOutput(parse as unknown as ParseState),
  todoNow: (events) => todoNow(events as unknown as Ev[]) as never,
  questionWords: (text) => questionWords(text),
  noteBlocker: (b, o) => noteBlocker(b as Blocker, o),
  noteHealthy: (providerId, at, model) => noteHealthy(providerId, at, model),
  noteLogin: (at) => noteLogin(at),
  noteLimitNotice: (n, at) => noteLimitNotice(n as never, at),
  stillBlocks: (b, providerId, at) => stillBlocks(blockOf(b)!, providerId, at),
  dbg: (_area, event, fields) => sessionDebug(event, fields),
  log: (...parts) => log(...parts),
})

const transcripts = openTranscripts({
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
  newParseState: () => newParseState(),
  feedLine: (st, line) => {
    feedLine(st as ParseState, line)
    chartsAfterLine(st as ParseState, line)
  },
  flushAbsorbed: (st, before) => flushAbsorbed(st as ParseState, before),
  queueNow: (st) => queueNow(st as ParseState),
  // A session's upcoming prompts are on the wire (Session.queue rows); the reader's queue keeps its own names.
  queueView: (entries) => queueView(entries).map((q) => {
    const { id, text, files, at, clientId, ...rest } = q as unknown as { id: string; text: string; files?: unknown[]; at: number; clientId: string | null }
    return { ...rest, ref: id, content: text, ...(files ? { documents: files.map(fileOut) } : {}), moment: at, sendRef: clientId } as never
  }),
  squash: (text) => squash(text),
  fallbackTitle: (st) => fallbackTitle(st as ParseState),
  newToolEvent: (id, name, input, ts) => newToolEvent(id, name, input, ts),
  isLauncher: (name) => isLauncher(name),
  registryBusy: (pid) => registryBusy(pid),
  sawToolResult: (id, ev) => sawToolResult(id, ev),
  toolResultSeen: (toolUseId) => approvals.resolveByToolUse(toolUseId),
  applyLinks: (id, links, quiet) => applyLinks(id, links, quiet),
  launchedInBackground: (id, toolUseId) => launchedInBackground(id, toolUseId),
  mainActive: (id, at) => registry.mainActive(id, at),
  isSdk: (id) => isSdk(id),
  isSubscription: (providerId) => isSubscription(providerId),
  managed: (id) => getManaged(id),
  managedSessions: () => managedSessions(),
  isReplaced: (id) => replacedOf(id) != null,
  isDeleted: (id) => deletedOf(id) != null,
  isHiddenCwd: (cwd) => isHiddenCwd(cwd),
  offeredByResume: (path) => offeredByResume(path),
  startAfterBoot: (lastActivity, termSessions) => void startAfterBoot(lastActivity, termSessions),
  namingTitle: (title) => namingTitle(title),
  trimText: (s, max) => trimText(s, max),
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
  eventOf: (sessionId, eventId) => getSession(sessionId)?.parse?.byId.get(eventId) as never,
  putEvent: (sessionId, ev) => transcripts.putEvent(sessionId, ev as never),
  emitEvent: (sessionId, eventId) => transcripts.emitEvent(sessionId, eventId),
  dropEvent: (sessionId, eventId) => transcripts.dropEvent(sessionId, eventId),
  notice: (sessionId, text, tone) => notice(sessionId, text, tone),
  setState: (sessionId, state, activity) => records.setState(sessionId, state, activity),
  upsertSession: (sessionId, patch) => void records.upsertSession(sessionId, patch as never),
  broadcast: (msg) => records.broadcast(msg),
  takeRetryGrant: (sessionId, tool, input) => takeRetryGrant(sessionId, tool, input),
  noteBlocked: (sessionId, call) => noteBlocked(sessionId, call),
  ruleString: (v) => ruleString(v),
  mainIdle: (sessionId) => registry.mainIsIdle(sessionId),
  backgroundRunning: (sessionId) => backgroundRunning(sessionId),
  deviceCount: () => listDevices().length,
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
  ensureParsed: (r) => void transcripts.ensureParsed(r as never),
  hasTranscript: (r) => transcripts.hasTranscript(r as never),
  carryClearedTitle: (from, to) => transcripts.carryClearedTitle(from, to),
  hasPending: (id) => approvals.hasPending(id),
  resolveSession: (id, mainOnly, why) => approvals.resolveSession(id, mainOnly, why),
  forgetSessionAllowed: (id) => approvals.forgetSessionAllowed(id),
  carryAllowed: (from, to) => approvals.carryAllowed(from, to),
  backgroundRunning: (id) => backgroundRunning(id),
  endSessionAgents: (id) => endSessionAgents(id),
  noteProcess: (id, startedAt) => noteProcess(id, startedAt as never),
  isSdk: (id) => isSdk(id),
  managed: (id) => getManaged(id),
  claudeAgentsOn: () => settings.claudeAgents === true,
  removalOf: (id) => deletedOf(id),
  setRemoval: (id, pid, at, open) => setDeleted(id, pid, at, open),
  clearRemoval: (id) => undelete(id),
  replacedOf: (id) => replacedOf(id),
  setReplaced: (id, by, pid) => setReplaced(id, by, pid),
  bringBack: (id) => bringBack(id),
  stoppedProcess: (mark, pid, startedAt) => stoppedProcess(mark, pid, startedAt),
  fromBeforeBoot: (startedAt) => fromBeforeBoot(startedAt),
  noteOpen: (ids) => noteOpen(ids),
  runsAgain: (id) => runsAgain(id),
  isHiddenCwd: (cwd) => isHiddenCwd(cwd),
  signedOut: () => accountNow().condition === 'signed_out',
  jobEnd: (job) => jobEnd(job),
  seeJobs: (jobs) => deaths.see(jobs),
  linkCleared: (from, to) => linkCleared(from, to),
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
  trimText: (s, max) => trimText(s, max),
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
  stale: () => usageStale(),
  limitedAt: (window) => {
    const account = accountNow()
    return account.condition === 'capped' && account.cap?.bucket === BUCKET[window]
  },
  working: () => records.anythingWorking(),
  recordReading: (window, pct, resetsAt, observedAt, forced) => recordReading(window, pct, resetsAt, observedAt, forced),
  rate: (working, fiveHour, sevenDay, now) => rateFor(working, fiveHour as never, sevenDay as never, now) as never,
  broadcast: (msg) => records.broadcast(msg),
})

// A session's Blocked tab changed: clients hear the session again (the count is read as it's sent).
onBlockedChange((id) => records.resend(id))

// Phones and other listeners (hub/records).
export function addClient(c: Client): () => void {
  return records.addClient(c)
}
export function tapBroadcast(f: (msg: object) => void): void {
  records.tapBroadcast(f)
}
export function broadcast(msg: object): void {
  records.broadcast(msg)
}
export function clientCount(): number {
  return records.clientCount()
}
export function phoneCount(): number {
  return records.phoneCount()
}

// Each session's record and what phones get of it (hub/records).
export function isCodexRec(r: { engine?: string }): boolean {
  return r.engine === 'codex'
}
export function transcriptPathFor(cwd: string, id: string): string {
  return records.transcriptPathFor(cwd, id)
}
export function view(r: Rec): Session {
  return records.view(raw(r)) as unknown as Session
}
export function getSession(id: string): Rec | undefined {
  const r = records.getSession(id)
  return r && asRec(r)
}
export function listSessionRecs(): Rec[] {
  return records.listSessionRecs().map(asRec)
}
export function listSessions(): Session[] {
  return records.listSessions() as unknown as Session[]
}
export function upsertSession(id: string, patch: Partial<Rec> & { workFolder?: string }): Rec {
  return asRec(records.upsertSession(id, patch as never))
}
export function setState(id: string, state: RecordsSession['condition'], activity?: string | null): void {
  records.setState(id, state, activity)
}
export function isLiveTerminal(id: string): boolean {
  return records.isLiveTerminal(id)
}
/** Each folder sessions ran in: its latest activity (under the wire's name, as a project shows it) and how many. */
export function projectsFromSessions(): Map<string, { recentTime: number; count: number }> {
  return new Map([...records.projectsFromSessions()].map(([path, p]) => [path, { recentTime: p.lastActivityAt, count: p.count }]))
}
export function resumeWith(h: ResumeHooks): void {
  records.resumeWith(h as never)
}
export function noteScreenTokens(id: string, tokens: number, seconds: number | null = null): void {
  records.noteScreenTokens(id, tokens, seconds)
}
export function noteThreadOutput(id: string, total: number, last: number): void {
  records.noteThreadOutput(id, total, last)
}
export function sameModel(a: string | null | undefined, b: string | null | undefined): boolean {
  return records.sameModel(a, b)
}
export function noteStatusModel(id: string, model: unknown, at: number): void {
  records.noteStatusModel(id, model, at)
}
export function noteEffortSet(id: string, at = Date.now()): void {
  records.noteEffortSet(id, at)
}
export function noteStatusEffort(id: string, level: unknown, at: number): void {
  records.noteStatusEffort(id, level, at)
}
export function setBlocked(id: string, b: Blocked | null, at = Date.now()): void {
  records.setBlocked(id, b, at)
}
export function reviewBlocked(): void {
  records.reviewBlocked()
}
export function blockSession(id: string, b: Blocker, at = Date.now()): void {
  records.blockSession(id, b, at)
}
export function sessionHealthy(id: string, at: number, model: string): void {
  records.sessionHealthy(id, at, model)
}
export function anythingWorking(): boolean {
  return records.anythingWorking()
}

// Reading transcripts into the chat (hub/transcripts).
export function ensureParsed(r: Rec): ParseState {
  return transcripts.ensureParsed(r as never) as ParseState
}
export function eventsFor(id: string, limit = 400): Ev[] {
  return transcripts.eventsFor(id, limit) as Ev[]
}
export function putEvent(sessionId: string, ev: Ev): void {
  transcripts.putEvent(sessionId, ev)
}
export function emitEvent(sessionId: string, id: string): void {
  transcripts.emitEvent(sessionId, id)
}
/** A notice in the chat, in the reader's tone words (info, warn, error); the wire's are taken as well. */
export function notice(sessionId: string, text: string, tone: 'info' | 'warn' | 'error' | 'plain' | 'alert' = 'info'): void {
  transcripts.notice(sessionId, text, TONE[tone])
}
export function dropEvent(sessionId: string, id: string): void {
  transcripts.dropEvent(sessionId, id)
}
export function readQueueNow(id: string): void {
  transcripts.readQueueNow(id)
}
export function finalRead(id: string): void {
  transcripts.finalRead(id)
}
export function seedFrom(id: string, parentId: string): void {
  transcripts.seedFrom(id, parentId)
}
export function loadHistory(id: string, events: Ev[]): void {
  transcripts.loadHistory(id, events)
}
export function pollTranscripts(): void {
  transcripts.pollTranscripts()
}
export function toolRunning(id: string): boolean {
  return transcripts.toolRunning(id)
}
export function startTool(sessionId: string, toolUseId: string, name: string, input: Record<string, unknown>): ToolEv {
  const ev = transcripts.startTool(sessionId, toolUseId, name, input) as ToolEv
  noteChartCall(getSession(sessionId)?.parse ?? null, ev, input)
  return ev
}
export function notePaste(termId: string, clientId: string, text: string): void {
  transcripts.notePaste(termId, clientId, text)
}
export function forgetPaste(termId: string, clientId: string, afterMs = 0): void {
  transcripts.forgetPaste(termId, clientId, afterMs)
}
export function keepTyped(termId: string, clientId: string, ms: number): void {
  transcripts.keepTyped(termId, clientId, ms)
}
export function claimPaste(termId: string | null | undefined, content: string | null, ts = Date.now()) {
  return transcripts.claimPaste(termId, content, ts)
}
export function claimRewritten(termId: string | null | undefined, ts: number) {
  return transcripts.claimRewritten(termId, ts)
}
export function discover(): void {
  transcripts.discover()
}
export function discoverOlder(): Promise<number> {
  return transcripts.discoverOlder()
}
export function carryClearedTitle(from: string, to: string): void {
  transcripts.carryClearedTitle(from, to)
}

// Asks waiting on the owner (hub/approvals).
export function pendingApprovals() {
  return approvals.pendingApprovals()
}
export function hasPairedDevice(): boolean {
  return approvals.hasPairedDevice()
}
export function requestApproval(...args: Parameters<typeof approvals.requestApproval>): Promise<Answer> {
  return approvals.requestApproval(...args)
}
export function answerApproval(id: string, ans: Answer, by: 'phone' | 'mac'): boolean {
  return approvals.answerApproval(id, ans, by)
}
export function allowSeveral(sessionId: string, ids: string[], by: 'phone' | 'mac'): { allowed: string[]; gone: string[] } | null {
  return approvals.allowSeveral(sessionId, ids, by)
}
export function resolveSession(sessionId: string, mainOnly = false, why = 'moved_on'): void {
  approvals.resolveSession(sessionId, mainOnly, why)
}
export function resolveByToolUse(toolUseId: string): void {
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
export function allowedForSession(sessionId: string, tool: string): boolean {
  return approvals.allowedForSession(sessionId, tool)
}
export function sessionAllowedTools(sessionId: string): string[] {
  return approvals.sessionAllowedTools(sessionId)
}
export function sessionAlwaysRules(sessionId: string): string[] {
  return approvals.sessionAlwaysRules(sessionId)
}
export function forgetSessionAllowed(sessionId: string): void {
  approvals.forgetSessionAllowed(sessionId)
}
export function sessionRule(tool: string) {
  return approvals.sessionRule(tool)
}

// Claude Code's process list, its background jobs, removing and restarting (hub/registry).
export function pollRegistry(): void {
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
export function markRestarting(id: string, pid: number | null, ms: number): void {
  registry.markRestarting(id, pid, ms)
}
export function clearRestarting(id: string): void {
  registry.clearRestarting(id)
}
export function isRestarting(id: string, now = Date.now()): boolean {
  return registry.isRestarting(id, now)
}
export function mainStopped(id: string): void {
  registry.mainStopped(id)
}
export function mainActive(id: string, at = Date.now()): void {
  registry.mainActive(id, at)
}
export function mainEnded(id: string): void {
  registry.mainEnded(id)
}

// The usage meter (hub/usage).
export function getUsage(): Usage {
  return usage.getUsage() as Usage
}
export function offerUsage(five: Reading | null, seven: Reading | null, observedAt: number, forced = false, noFive = false): void {
  usage.offerUsage(five, seven, observedAt, forced, noFive)
}
export function offerScreenUsage(five: PlanWindow | null, seven: PlanWindow | null, observedAt: number, noFive = false): void {
  usage.offerScreenUsage(five, seven, observedAt, noFive)
}
export function forceUsage(window: 'five_hour' | 'seven_day', resetsAt: number, observedAt: number): void {
  usage.forceUsage(window, resetsAt, observedAt)
}
export function offerModelUsage(models: ModelWindow[], now = Date.now()): void {
  usage.offerModelUsage(models, now)
}
export function markModelUsageStale(): void {
  usage.markModelUsageStale()
}
export function setProbeHealth(ok: boolean, since: number | null): void {
  usage.setProbeHealth(ok, since)
}
export function sendUsage(): void {
  usage.sendUsage()
}
export function tickUsage(): void {
  usage.tickUsage()
}
