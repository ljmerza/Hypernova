// Modified by Leonardo Merza, 2026. See NOTICE.
// Claude Code transcript lines and Agent SDK messages → Hypernova events (docs/PROTOCOL.md, "Reading
// transcripts"), under the names the rest of the daemon uses. The reader and the masking are in
// normalize/, written from a description and kept as they came; this file only connects them to the
// daemon's helpers.
import { tail, trimText } from './util.ts'
import { splitAttachments } from './attachments.ts'
import { autoContinueOf, classifyApiError, classifyNotice, cleanText, type Blocked, type Blocker } from './blockers.ts'
import { openTranscriptReader } from './normalize/reader.ts'
import { maskForCommand, maskForTitle } from './normalize/masking.ts'
import type * as C from './normalize/contract.ts'

export type { Diff, Command, Unsent, Ev, ToolEv, WorkflowPhase, TaskStatus, TaskEnd, ShellStart, AgentLink, UserText, QueueEntry, QueuedPrompt, Claim } from './normalize/contract.ts'
/** What a transcript tells the account; a blocker is blockers.ts's whole classification. */
export type AccountNote = Exclude<C.AccountNote, { kind: 'blocker' }> | { kind: 'blocker'; at: number; blocker: Blocker }
export type ParseState = Omit<C.TranscriptState, 'account' | 'blocker'> & { account: AccountNote[]; blocker: { id: string; at: number; blocked: Blocked } | null }

const reader = openTranscriptReader({
  now: () => Date.now(),
  keepEnd: tail,
  shorten: trimText,
  // The reader keeps its own names for a prompt's files (path, name, mime, size); the wire's are given on the way out (posts.ts).
  splitFiles: (text) => {
    const { text: rest, files } = splitAttachments(text)
    return { text: rest, files: files.map((f) => ({ path: f.location, name: f.handle, mime: f.mediaType, size: f.byteCount })) }
  },
  continuationKind: autoContinueOf,
  classifyError: classifyApiError,
  classifyLimitLine: classifyNotice,
  cleanWords: cleanText,
})

export const maskSecrets = maskForTitle
export const maskCommandLine = maskForCommand

export const toolSummary = reader.callSummary
export const mcpArgument = reader.mcpHint
export const eventSummary = reader.rowSummary
export const workflowName = reader.nameOfWorkflow
export const workflowPhases = reader.phasesOfWorkflow
export const toolPath = reader.pathOfCall
export const trimInput = reader.shrinkInput
export const newToolEvent = reader.makeToolEvent
export const AGENT_TOOLS = reader.agentStarters
export const isLauncher = reader.startsAgents
export const applyToolResult = reader.recordResult
export const waitingWord = reader.readWaitingWords
export const parseTaskNotification = reader.readTaskEnd
export const resultLinks = reader.linksFromResult
export const shellStart = reader.backgroundStart
export const closeTool = reader.finishLauncher
export const unwrapPastes = reader.unwrapPasted
export const classifyUserText = reader.readUserContent
export const commandText = reader.commandAsTyped
export const typedCommand = reader.commandInPrompt
export const userEvent = reader.promptEvent
export const promptTitle = reader.titleOfPrompt
export const handbackText = reader.reportFromCall
export const structuredText = reader.structuredAsText
export const modelSet = reader.modelNamedIn
export const squash = reader.compareKey
export const queueView = reader.queueForClients
export const unsentPrompts = reader.unsentList
export const unsentText = reader.unsentWords
export const feedAssistantBlock = reader.readReplyBlock
export const newParseState = (sidechain = false): ParseState => reader.openState(sidechain) as ParseState
export const parseTranscript = (text: string, sidechain = false): ParseState => reader.readWhole(text, sidechain) as ParseState
export const feedLine = (st: ParseState, o: any): void => reader.readLine(st, o)
export const flushAbsorbed = (st: ParseState, before: number): string[] => reader.releaseHeld(st, before)
export const queueNow = (st: ParseState): C.QueueEntry[] => reader.visibleQueue(st)
export const turnOutput = (st: ParseState): number => reader.tokensThisTurn(st)
export const fallbackTitle = (st: ParseState): string | null => reader.derivedTitle(st)
