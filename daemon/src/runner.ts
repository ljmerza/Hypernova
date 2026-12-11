// Sessions the daemon runs itself through Claude Code's Agent SDK (runner/core.ts) connected to the
// rest of the daemon, under the names its callers use. The piece was written from a description and
// is kept as it came; this file only hands it what it needs.
import { existsSync } from 'node:fs'
import type { Query } from '@anthropic-ai/claude-agent-sdk'
import { dbgProc } from './debug-log.ts'
import { locateClaude, log, clipText } from './util.ts'
import { REMOVED_TEXT, managedFor, getBackend, providerEnv, storeManaged, useBackend, type ManagedSession, type ProviderRecord } from './store.ts'
import {
  AWAY_MESSAGE,
  stallChat,
  emitPost,
  dropEvent,
  readerFor,
  getChat,
  notice,
  offerAllowance,
  putPost,
  requestPermit,
  copyPostsFrom,
  sessionAllowedTools,
  sessionAlwaysRules,
  chatFine,
  chatRule,
  setHoldUp,
  setCondition,
  openTool,
  upsertChat,
  type AwayRule,
} from './hub.ts'
import { takeToolOutput, readReplyPiece, startsWorkers, titleFromPrompt, upcomingView, linksInResult, toolLine, typedShortcut, droppedPrompts, userPost } from './normalize.ts'
import { classifyApiError, cleanText } from './blockers.ts'
import { fillChart } from './charts.ts'
import { MACHINE, bypassRefusedForRoot } from './platform.ts'
import { workerLabel, linkWorkers, sdkJob } from './agents.ts'
import { enclosureReadInput, readsEnclosure } from './attachments.ts'
import { approvedMcp } from './mcp-view.ts'
import { isBuiltinCommand } from './commands.ts'
import { loadSdk } from './sdk.ts'
import { alwaysUpdates, suggestedRules, suggestedScope } from './always.ts'
import { rulesInEffect } from './permission-rules.ts'
import { whyFromRules, whyFromSdk, whyFromSuggestions } from './why.ts'
import { openRunner, type QueryFn, type RunnerHost } from './runner/core.ts'
import type { Bucket } from './runner/contract.ts'
import { answerOut, askIn, conditionOf, heldUpOf, ownView, patchIn, recordOf } from './own-names.ts'
import { sdkContextPct } from './session-usage.ts'

// The piece's shapes are its own; these are the daemon's same records under the daemon's types.
const as = <T>(v: unknown) => v as T
/** A usage window as the piece reads it from the stream, as the meter takes it (the Usage window rows). */
const meterReading = (w: Bucket | null) => (w ? { percentUsed: w.pct, refillTime: w.resetsAt } : null)

const host: RunnerHost = {
  // Read when used, not now: the daemon's modules import each other in a circle.
  get machine() {
    return MACHINE
  },
  baseEnv: () => process.env,
  findClaude: () => locateClaude(),
  exists: (path) => existsSync(path),
  bypassBlockedByRoot: () => bypassRefusedForRoot(),
  log: (...parts) => log(...parts),
  traceTurn: (program, fields) => {
    const end = dbgProc(program, [], fields)
    return (code) => end(code)
  },
  loadQuery: async () => as<QueryFn>((await loadSdk()).query),
  getManaged: (id) => managedFor(id),
  saveManaged: (m) => storeManaged(as<ManagedSession>(m)),
  getProvider: (id) => getBackend(id),
  useProvider: (id) => useBackend(id),
  providerEnv: (p) => providerEnv(as<ProviderRecord>(p)),
  get removedText() {
    return REMOVED_TEXT
  },
  // The piece keeps the server's own names for a session's fields and states; the record has the wire's (own-names.ts).
  getSession: (id) => ownView(getChat(id)),
  upsertSession: (id, patch) => void upsertChat(id, patchIn(patch)),
  setState: (id, state, activity) => setCondition(id, conditionOf(state), activity),
  ensureParsed: (s) => as(readerFor(recordOf(as(s)))),
  putEvent: (id, ev) => putPost(id, as(ev)),
  emitEvent: (id, eventId) => emitPost(id, eventId),
  dropEvent: (id, eventId) => dropEvent(id, eventId),
  notice: (id, text, tone) => notice(id, text, tone),
  seedFrom: (id, parentId) => copyPostsFrom(id, parentId),
  blockSession: (id, b) => stallChat(id, as(b)),
  setBlocked: (id, b, at) => setHoldUp(id, heldUpOf(b), at),
  sessionHealthy: (id, at, model) => chatFine(id, at, model),
  offerUsage: (five, seven, at) => offerAllowance(meterReading(five), meterReading(seven), at),
  contextPct: (id, model, used) => sdkContextPct(id, model, used),
  startTool: (id, toolUseId, name, input) => openTool(id, toolUseId, name, input),
  sdkTask: (id, message) => sdkJob(id, message),
  agentLabel: (id, agentId) => workerLabel(id, agentId),
  applyLinks: (id, links) => linkWorkers(id, as(links)),
  trimText: (text, max) => clipText(text, max),
  promptTitle: (prompt) => titleFromPrompt(prompt),
  userEvent: (eventId, ts, prompt) => as(userPost(eventId, ts, prompt)),
  typedCommand: (text) => typedShortcut(text, isBuiltinCommand),
  queueView: (entries) => upcomingView(as(entries)),
  unsentPrompts: (entries) => droppedPrompts(as(entries)),
  toolSummary: (name, input) => toolLine(name, input),
  feedAssistantBlock: (p, messageId, block, ts) => readReplyPiece(as(p), messageId, block, ts, false),
  applyToolResult: (ev, block, result, ts) => {
    takeToolOutput(as(ev), block, result, ts)
    fillChart(as(ev))
  },
  resultLinks: (ev, toolUseId, result, ts, script, content) => linksInResult(as(ev), toolUseId, result, ts, script, content),
  isLauncher: (name) => startsWorkers(name),
  classifyApiError: (facts) => as(classifyApiError(facts)),
  cleanText: (text, max) => cleanText(text, max),
  get awayMessage() {
    return AWAY_MESSAGE
  },
  requestApproval: async (ask, toolUseId, signal, away) => answerOut(await requestPermit(askIn(ask), toolUseId, signal, away)),
  readsAttachment: (name, input) => readsEnclosure(name, input),
  attachmentReadInput: (id, input) => enclosureReadInput(id, input),
  suggestedRules: (s) => suggestedRules(s),
  suggestedScope: (s) => suggestedScope(s),
  alwaysUpdates: (s, choice) => alwaysUpdates(s, as(choice)),
  sessionRule: (name) => chatRule(name),
  sessionAllowedTools: (id) => sessionAllowedTools(id),
  sessionAlwaysRules: (id) => sessionAlwaysRules(id),
  whyFromSdk: (opts) => whyFromSdk(opts),
  whyFromSuggestions: (s) => whyFromSuggestions(s),
  whyFromRules: (name, input, mode, cwd, rules) => whyFromRules(name, input, mode, cwd, as(rules)),
  rulesInEffect: (cwd, own) => rulesInEffect(cwd, own),
  approvedMcp: (cwd) => approvedMcp(cwd),
}

const runner = openRunner(host)

export const { childEnv: spawnEnv, createSession: createChat, prepareFork: readyFork, sendPrompt: deliverPrompt, takeQueued: takeUpcoming, interrupt: halt, setMode: changeMode, setEffort, isRunning: busyNow } = runner
/** The query a session's turn is running on, whose process holds its MCP servers (mcp-session.ts); null between turns. */
export const runningQuery = (id: string) => runner.runningQuery(id) as Pick<Query, 'mcpServerStatus' | 'reconnectMcpServer' | 'toggleMcpServer'> | null
export const sdkAwayRule = (): AwayRule => runner.sdkAwayRule()
/** For tests: make session [id] look mid-turn on [q], or not (null), without Claude Code. */
export const probeTurn = (id: string, q: Pick<Query, 'setPermissionMode'> | null): void => runner.testTurn(id, q as never)
