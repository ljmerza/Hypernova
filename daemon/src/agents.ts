// Agents and workflows a session's main agent starts, its background commands, and one agent's transcript for a phone
// (docs/PROTOCOL.md, "Agents and workflows" and "Background commands"), under the names the rest of the daemon uses. The
// pieces in agents/ were written from descriptions and are kept as they came; this file only hands them what they need.
import { fanOut, emitPost, readerFor, getChat, listChatRecs, upsertChat } from './hub.ts'
import { finishTool, readOneLine, workerReport, hideSecrets, freshReadState, taskFinishOf, shellStart, jsonAsText, toolLine, waitingWord, type ToolEv } from './normalize.ts'
import { log, clipText } from './util.ts'
import { chartsAfterLine } from './charts.ts'
import { openShells } from './agents/shells/shells.ts'
import { openBoard, type Roster, type LiveSession } from './agents/board/board.ts'
import { openAgentView } from './agents/files/view.ts'
import type { TranscriptSlice } from './agents/files/contract.ts'
import { ownState, ownView, recordOf } from './own-names.ts'

export type { Worker as Agent, WorkerStatus as AgentStatus, Pipeline as Workflow } from './agents/board/board.ts'
export type { DetachedRun as Shell, ShellStatus } from './agents/shells/shells.ts'
export type { WorkerPosts as AgentEvents } from './agents/files/contract.ts'

// The pieces' shapes are their own; these are the daemon's same records under the daemon's types.
const as = <T>(v: unknown) => v as T
const later = (fn: () => void, ms: number) => void setTimeout(fn, ms).unref?.()

// The board is opened after the shells it's given; the shells ask it whether it's quiet only once both are open.
let board: Roster | null = null

const shells = openShells({
  sessionState: (id) => ownState(getChat(id)?.condition),
  setCounts: (id, counts) => void upsertChat(id, counts),
  send: (message) => fanOut(message),
  quiet: () => board?.quiet() ?? false,
  mask: (text) => hideSecrets(text),
  shorten: (text, max) => clipText(text, max),
  now: () => Date.now(),
  timer: later,
})

const opened = openBoard({
  // The board keeps the server's own names for a session's fields; the record has the wire's (own-names.ts).
  getSession: (id) => as<LiveSession | undefined>(ownView(getChat(id))),
  listSessions: () => as<LiveSession[]>(listChatRecs().map((r) => ownView(r))),
  ensureParsed: (s) => void readerFor(recordOf(as(s))),
  setAgentsRunning: (id, n) => void upsertChat(id, { busyWorkerCount: n }),
  send: (message) => fanOut(message),
  emitEvent: (sessionId, eventId) => emitPost(sessionId, eventId),
  finishLauncher: (ev, end, at) => finishTool(as<ToolEv>(ev), end, at),
  reportFromCall: (name, input) => workerReport(as<string>(name), input),
  structuredAsText: (v) => jsonAsText(v),
  readTaskEnd: (text) => taskFinishOf(text),
  readWaitingWords: (summary, note) => waitingWord(summary, note),
  backgroundStart: (name, input, toolUseId, structured, content, at) => shellStart(name, input, toolUseId, structured, content, at),
  callSummary: (name, input) => toolLine(name, input),
  mask: (text) => hideSecrets(text),
  shorten: (text, max) => clipText(text, max),
  log: (...parts) => log(...parts),
  now: () => Date.now(),
  timer: later,
  shells,
})
board = opened

const view = openAgentView({
  transcriptPath: (id) => getChat(id)?.transcriptPath ?? null,
  agentOnBoard: (sessionId, agentId) => opened.agentOnBoard(sessionId, agentId),
  openReader: () => as<TranscriptSlice>(freshReadState(true)),
  readLine: (reading, line) => {
    readOneLine(as(reading), line)
    chartsAfterLine(as(reading), line)
  },
  log: (...parts) => log(...parts),
  now: () => Date.now(),
})

export const {
  validAgentId: validWorkerId,
  applyLinks: linkWorkers,
  hookActivity: sawWorkerActivity,
  hookSubagentStop: sawSubagentEnd,
  hookToolDone: sawToolFinish,
  hookLaunched: sawWorkerStart,
  launchedInBackground: startedDetached,
  hookStop: sawTurnEnd,
  sdkTask: sdkJob,
  endSessionAgents: endChatWorkers,
  listAgents: listWorkers,
  agentsRunning: workersRunning,
  backgroundRunning: detachedRunning,
  agentLabel: workerLabel,
} = opened
export const { agentFile: workerTranscript, agentEvents: workerPosts } = view
export const noteProcess = shells.noteProcess
export const shellsRunning = (sessionId: string) => shells.running(sessionId)

/** Every 2 s (main.ts): the sessions' folders, then the agent transcripts phones haven't asked for in a while. */
export function pollWorkers(): void {
  opened.pollAgents()
  view.prune(Date.now())
}
