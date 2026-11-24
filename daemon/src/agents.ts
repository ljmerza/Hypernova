// Modified by Leonardo Merza, 2026. See NOTICE.
// Agents and workflows a session's main agent starts, its background commands, and one agent's transcript for a phone
// (docs/PROTOCOL.md, "Agents and workflows" and "Background commands"), under the names the rest of the daemon uses. The
// pieces in agents/ were written from descriptions and are kept as they came; this file only hands them what they need.
import { broadcast, emitEvent, ensureParsed, getSession, listSessionRecs, upsertSession } from './hub.ts'
import { closeTool, feedLine, handbackText, maskSecrets, newParseState, parseTaskNotification, shellStart, structuredText, toolSummary, waitingWord, type ToolEv } from './normalize.ts'
import { log, trimText } from './util.ts'
import { chartsAfterLine } from './charts.ts'
import { openShells } from './agents/shells/shells.ts'
import { openBoard, type Board, type LiveSession } from './agents/board/board.ts'
import { openAgentView } from './agents/files/view.ts'
import type { Reading } from './agents/files/contract.ts'
import { ownState, ownView, recordOf } from './own-names.ts'

export type { Agent, AgentStatus, Workflow } from './agents/board/board.ts'
export type { Shell, ShellStatus } from './agents/shells/shells.ts'
export type { AgentEvents } from './agents/files/contract.ts'

// The pieces' shapes are their own; these are the daemon's same records under the daemon's types.
const as = <T>(v: unknown) => v as T
const later = (fn: () => void, ms: number) => void setTimeout(fn, ms).unref?.()

// The board is opened after the shells it's given; the shells ask it whether it's quiet only once both are open.
let board: Board | null = null

const shells = openShells({
  sessionState: (id) => ownState(getSession(id)?.condition),
  setCounts: (id, counts) => void upsertSession(id, counts),
  send: (message) => broadcast(message),
  quiet: () => board?.quiet() ?? false,
  mask: (text) => maskSecrets(text),
  shorten: (text, max) => trimText(text, max),
  now: () => Date.now(),
  timer: later,
})

const opened = openBoard({
  // The board keeps the server's own names for a session's fields; the record has the wire's (own-names.ts).
  getSession: (id) => as<LiveSession | undefined>(ownView(getSession(id))),
  listSessions: () => as<LiveSession[]>(listSessionRecs().map((r) => ownView(r))),
  ensureParsed: (s) => void ensureParsed(recordOf(as(s))),
  setAgentsRunning: (id, n) => void upsertSession(id, { busyWorkerCount: n }),
  send: (message) => broadcast(message),
  emitEvent: (sessionId, eventId) => emitEvent(sessionId, eventId),
  finishLauncher: (ev, end, at) => closeTool(as<ToolEv>(ev), end, at),
  reportFromCall: (name, input) => handbackText(as<string>(name), input),
  structuredAsText: (v) => structuredText(v),
  readTaskEnd: (text) => parseTaskNotification(text),
  readWaitingWords: (summary, note) => waitingWord(summary, note),
  backgroundStart: (name, input, toolUseId, structured, content, at) => shellStart(name, input, toolUseId, structured, content, at),
  callSummary: (name, input) => toolSummary(name, input),
  mask: (text) => maskSecrets(text),
  shorten: (text, max) => trimText(text, max),
  log: (...parts) => log(...parts),
  now: () => Date.now(),
  timer: later,
  shells,
})
board = opened

const view = openAgentView({
  transcriptPath: (id) => getSession(id)?.transcriptPath ?? null,
  agentOnBoard: (sessionId, agentId) => opened.agentOnBoard(sessionId, agentId),
  openReader: () => as<Reading>(newParseState(true)),
  readLine: (reading, line) => {
    feedLine(as(reading), line)
    chartsAfterLine(as(reading), line)
  },
  log: (...parts) => log(...parts),
  now: () => Date.now(),
})

export const {
  validAgentId,
  applyLinks,
  hookActivity,
  hookSubagentStop,
  hookToolDone,
  hookLaunched,
  launchedInBackground,
  hookStop,
  sdkTask,
  endSessionAgents,
  listAgents,
  agentsRunning,
  backgroundRunning,
  agentLabel,
} = opened
export const { agentFile, agentEvents } = view
export const noteProcess = shells.noteProcess
export const shellsRunning = (sessionId: string) => shells.running(sessionId)

/** Every 2 s (main.ts): the sessions' folders, then the agent transcripts phones haven't asked for in a while. */
export function pollAgents(): void {
  opened.pollAgents()
  view.prune(Date.now())
}
