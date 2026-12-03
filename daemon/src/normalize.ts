// Claude Code transcript lines and Agent SDK messages → Hypernova events (docs/PROTOCOL.md, "Reading
// transcripts"), under the names the rest of the daemon uses. The reader and the masking are in
// normalize/, written from a description and kept as they came; this file only connects them to the
// daemon's helpers.
import { tail, clipText } from './util.ts'
import { splitEnclosures } from './attachments.ts'
import { autoContinueOf, classifyApiError, classifyNotice, cleanText, type Blocked, type Blocker } from './blockers.ts'
import { openTranscriptReader } from './normalize/reader.ts'
import { maskForCommand, maskForTitle } from './normalize/masking.ts'
import type * as C from './normalize/contract.ts'

export type { Patch as Diff, Shortcut as Command, Returned as Unsent, Post as Ev, ToolPost as ToolEv, PipelineStage as WorkflowPhase, TaskOutcome as TaskStatus, TaskFinish as TaskEnd, ShellStart, WorkerLink as AgentLink, TypedByUser as UserText, UpcomingEntry as QueueEntry, UpcomingPrompt as QueuedPrompt, OwnedText as Claim } from './normalize/contract.ts'
/** What a transcript tells the account; a blocker is blockers.ts's whole classification. */
export type IdentityNote = Exclude<C.IdentityNote, { kind: 'blocker' }> | { kind: 'blocker'; at: number; blocker: Blocker }
export type ReadState = Omit<C.TranscriptState, 'account' | 'blocker'> & { account: IdentityNote[]; blocker: { id: string; at: number; blocked: Blocked } | null }

const reader = openTranscriptReader({
  now: () => Date.now(),
  keepEnd: tail,
  shorten: clipText,
  // The reader keeps its own names for a prompt's files (path, name, mime, size); the wire's are given on the way out (posts.ts).
  splitFiles: (text) => {
    const { text: rest, files } = splitEnclosures(text)
    return { text: rest, files: files.map((f) => ({ path: f.location, name: f.handle, mime: f.mediaType, size: f.byteCount })) }
  },
  continuationKind: autoContinueOf,
  classifyError: classifyApiError,
  classifyLimitLine: classifyNotice,
  cleanWords: cleanText,
})

export const hideSecrets = maskForTitle
export const maskCommandLine = maskForCommand

export const toolLine = reader.callSummary
export const mcpArgument = reader.mcpHint
export const eventSummary = reader.rowSummary
export const pipelineName = reader.nameOfWorkflow
export const pipelineStages = reader.phasesOfWorkflow
export const toolTarget = reader.pathOfCall
export const clipInput = reader.shrinkInput
export const newToolPost = reader.makeToolEvent
export const WORKER_STARTERS = reader.agentStarters
export const startsWorkers = reader.startsAgents
export const takeToolOutput = reader.recordResult
export const waitingWord = reader.readWaitingWords
export const taskFinishOf = reader.readTaskEnd
export const linksInResult = reader.linksFromResult
export const shellStart = reader.backgroundStart
export const finishTool = reader.finishLauncher
export const unfoldPastes = reader.unwrapPasted
export const userTextKind = reader.readUserContent
export const shortcutText = reader.commandAsTyped
export const typedShortcut = reader.commandInPrompt
export const userPost = reader.promptEvent
export const titleFromPrompt = reader.titleOfPrompt
export const workerReport = reader.reportFromCall
export const jsonAsText = reader.structuredAsText
export const llmNamed = reader.modelNamedIn
export const squash = reader.compareKey
export const upcomingView = reader.queueForClients
export const droppedPrompts = reader.unsentList
export const droppedText = reader.unsentWords
export const readReplyPiece = reader.readReplyBlock
export const freshReadState = (sidechain = false): ReadState => reader.openState(sidechain) as ReadState
export const wholeTranscript = (text: string, sidechain = false): ReadState => reader.readWhole(text, sidechain) as ReadState
export const readOneLine = (st: ReadState, o: any): void => reader.readLine(st, o)
export const releaseAbsorbed = (st: ReadState, before: number): string[] => reader.releaseHeld(st, before)
export const upcomingNow = (st: ReadState): C.UpcomingEntry[] => reader.visibleQueue(st)
export const turnOutput = (st: ReadState): number => reader.tokensThisTurn(st)
export const guessedTitle = (st: ReadState): string | null => reader.derivedTitle(st)
