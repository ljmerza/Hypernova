// Modified by Leonardo Merza, 2026. See NOTICE.
// Sessions the daemon runs itself through Claude Code's Agent SDK (runner/core.ts) connected to the
// rest of the daemon, under the names its callers use. The piece was written from a description and
// is kept as it came; this file only hands it what it needs.
import { existsSync } from 'node:fs'
import type { Query } from '@anthropic-ai/claude-agent-sdk'
import { dbgProc } from './debug-log.ts'
import { findClaude, log, trimText } from './util.ts'
import { REMOVED_TEXT, getManaged, getProvider, providerEnv, saveManaged, useProvider, type ManagedSession, type ProviderRecord } from './store.ts'
import {
  AWAY_MESSAGE,
  blockSession,
  emitEvent,
  ensureParsed,
  getSession,
  notice,
  offerUsage,
  putEvent,
  requestApproval,
  seedFrom,
  sessionAllowedTools,
  sessionAlwaysRules,
  sessionHealthy,
  sessionRule,
  setBlocked,
  setState,
  startTool,
  upsertSession,
  type AwayRule,
} from './hub.ts'
import { applyToolResult, feedAssistantBlock, isLauncher, promptTitle, queueView, resultLinks, toolSummary, typedCommand, unsentPrompts, userEvent } from './normalize.ts'
import { classifyApiError, cleanText } from './blockers.ts'
import { fillChart } from './charts.ts'
import { MACHINE, bypassBlockedByRoot } from './platform.ts'
import { agentLabel, applyLinks, sdkTask } from './agents.ts'
import { attachmentReadInput, readsAttachment } from './attachments.ts'
import { approvedMcp } from './mcp-view.ts'
import { isBuiltinCommand } from './commands.ts'
import { claudeSdk } from './sdk.ts'
import { alwaysUpdates, suggestedRules, suggestedScope } from './always.ts'
import { rulesInEffect } from './permission-rules.ts'
import { whyFromRules, whyFromSdk, whyFromSuggestions } from './why.ts'
import { openRunner, type QueryFn, type RunnerHost } from './runner/core.ts'
import type { Window } from './runner/contract.ts'
import { answerOut, askIn, conditionOf, heldUpOf, ownView, patchIn, recordOf } from './own-names.ts'
import { sdkContextPct } from './session-usage.ts'

// The piece's shapes are its own; these are the daemon's same records under the daemon's types.
const as = <T>(v: unknown) => v as T
/** A usage window as the piece reads it from the stream, as the meter takes it (the Usage window rows). */
const meterReading = (w: Window | null) => (w ? { percentUsed: w.pct, refillTime: w.resetsAt } : null)

const host: RunnerHost = {
  // Read when used, not now: the daemon's modules import each other in a circle.
  get machine() {
    return MACHINE
  },
  baseEnv: () => process.env,
  findClaude: () => findClaude(),
  exists: (path) => existsSync(path),
  bypassBlockedByRoot: () => bypassBlockedByRoot(),
  log: (...parts) => log(...parts),
  traceTurn: (program, fields) => {
    const end = dbgProc(program, [], fields)
    return (code) => end(code)
  },
  loadQuery: async () => as<QueryFn>((await claudeSdk()).query),
  getManaged: (id) => getManaged(id),
  saveManaged: (m) => saveManaged(as<ManagedSession>(m)),
  getProvider: (id) => getProvider(id),
  useProvider: (id) => useProvider(id),
  providerEnv: (p) => providerEnv(as<ProviderRecord>(p)),
  get removedText() {
    return REMOVED_TEXT
  },
  // The piece keeps the server's own names for a session's fields and states; the record has the wire's (own-names.ts).
  getSession: (id) => ownView(getSession(id)),
  upsertSession: (id, patch) => void upsertSession(id, patchIn(patch)),
  setState: (id, state, activity) => setState(id, conditionOf(state), activity),
  ensureParsed: (s) => as(ensureParsed(recordOf(as(s)))),
  putEvent: (id, ev) => putEvent(id, as(ev)),
  emitEvent: (id, eventId) => emitEvent(id, eventId),
  notice: (id, text, tone) => notice(id, text, tone),
  seedFrom: (id, parentId) => seedFrom(id, parentId),
  blockSession: (id, b) => blockSession(id, as(b)),
  setBlocked: (id, b, at) => setBlocked(id, heldUpOf(b), at),
  sessionHealthy: (id, at, model) => sessionHealthy(id, at, model),
  offerUsage: (five, seven, at) => offerUsage(meterReading(five), meterReading(seven), at),
  contextPct: (id, model, used) => sdkContextPct(id, model, used),
  startTool: (id, toolUseId, name, input) => startTool(id, toolUseId, name, input),
  sdkTask: (id, message) => sdkTask(id, message),
  agentLabel: (id, agentId) => agentLabel(id, agentId),
  applyLinks: (id, links) => applyLinks(id, as(links)),
  trimText: (text, max) => trimText(text, max),
  promptTitle: (prompt) => promptTitle(prompt),
  userEvent: (eventId, ts, prompt) => as(userEvent(eventId, ts, prompt)),
  typedCommand: (text) => typedCommand(text, isBuiltinCommand),
  queueView: (entries) => queueView(as(entries)),
  unsentPrompts: (entries) => unsentPrompts(as(entries)),
  toolSummary: (name, input) => toolSummary(name, input),
  feedAssistantBlock: (p, messageId, block, ts) => feedAssistantBlock(as(p), messageId, block, ts, false),
  applyToolResult: (ev, block, result, ts) => {
    applyToolResult(as(ev), block, result, ts)
    fillChart(as(ev))
  },
  resultLinks: (ev, toolUseId, result, ts, script, content) => resultLinks(as(ev), toolUseId, result, ts, script, content),
  isLauncher: (name) => isLauncher(name),
  classifyApiError: (facts) => as(classifyApiError(facts)),
  cleanText: (text, max) => cleanText(text, max),
  get awayMessage() {
    return AWAY_MESSAGE
  },
  requestApproval: async (ask, toolUseId, signal, away) => answerOut(await requestApproval(askIn(ask), toolUseId, signal, away)),
  readsAttachment: (name, input) => readsAttachment(name, input),
  attachmentReadInput: (id, input) => attachmentReadInput(id, input),
  suggestedRules: (s) => suggestedRules(s),
  suggestedScope: (s) => suggestedScope(s),
  alwaysUpdates: (s, choice) => alwaysUpdates(s, as(choice)),
  sessionRule: (name) => sessionRule(name),
  sessionAllowedTools: (id) => sessionAllowedTools(id),
  sessionAlwaysRules: (id) => sessionAlwaysRules(id),
  whyFromSdk: (opts) => whyFromSdk(opts),
  whyFromSuggestions: (s) => whyFromSuggestions(s),
  whyFromRules: (name, input, mode, cwd, rules) => whyFromRules(name, input, mode, cwd, as(rules)),
  rulesInEffect: (cwd, own) => rulesInEffect(cwd, own),
  approvedMcp: (cwd) => approvedMcp(cwd),
}

const runner = openRunner(host)

export const { childEnv, createSession, prepareFork, sendPrompt, takeQueued, interrupt, setMode, setEffort, isRunning } = runner
/** The query a session's turn is running on, whose process holds its MCP servers (mcp-session.ts); null between turns. */
export const runningQuery = (id: string) => runner.runningQuery(id) as Pick<Query, 'mcpServerStatus' | 'reconnectMcpServer' | 'toggleMcpServer'> | null
export const sdkAwayRule = (): AwayRule => runner.sdkAwayRule()
/** For tests: make session [id] look mid-turn on [q], or not (null), without Claude Code. */
export const testTurn = (id: string, q: Pick<Query, 'setPermissionMode'> | null): void => runner.testTurn(id, q as never)
