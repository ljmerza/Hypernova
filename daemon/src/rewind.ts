// "Rewind to here" (docs/PROTOCOL.md, "Rewind"). The piece is in rewind/; this file hands it the
// daemon's parts. `stops`, when given, stands in for the three ways of stopping a session (tests).
import { agentJobOf, readerFor, getChat, isLiveTty, replaceSession, settleChatPermits, transcriptFile, upsertChat, view, type Chat } from './hub.ts'
import { endChatWorkers } from './agents.ts'
import { agentJobCommand } from './claude-agents.ts'
import { wholeTranscript, squash } from './normalize.ts'
import { halt } from './runner.ts'
import { addHop, hopOf } from './switch-book.ts'
import { managedFor, getBackend, runsInSdk, storeManaged, settings } from './store.ts'
import { endTtyAndWait, ttyChildPid, ttyOf } from './terms.ts'
import { log } from './util.ts'
import { loadSdk } from './sdk.ts'
import { forkIsolated, isIsolated } from './iso/sessions.ts'
import { openRewind, type RewindHost, type RewindSession } from './rewind/rewind.ts'
import type { RewindResult } from './rewind/contract.ts'
import { ownView, patchIn, recordOf } from './own-names.ts'

export { BacktrackError as RewindError } from './rewind/rewind.ts'

/** A session record of the hub's. */
type HubRecord = Parameters<typeof readerFor>[0]

/** The three ways the original is stopped. */
export type Stops = {
  endTerm: (termId: string) => Promise<boolean>
  stopJob: (job: string) => Promise<{ ok: boolean; said: string }>
  interrupt: (sessionId: string) => Promise<void>
}

const daemonStops: Stops = {
  endTerm: (termId) => endTtyAndWait(termId),
  stopJob: (job) => agentJobCommand('stop', job),
  interrupt: (id) => halt(id),
}

function hostWith(stops: Stops): RewindHost {
  return {
    eventsOf: (s) => readerFor(recordOf(s) as unknown as HubRecord).events as never,
    messagesIn: (transcript) =>
      wholeTranscript(transcript).events.flatMap((e) => (e.kind === 'user' ? [{ id: e.id, text: e.text }] : [])),
    sameWords: (a, b) => squash(a) === squash(b),
    transcriptPathFor: (cwd, id) => transcriptFile(cwd, id),
    // An isolated session is copied by the isolated part, from the server's own copy of it, and stays isolated.
    loadFork: async () => {
      const sdkFork = (await loadSdk()).forkSession
      return ((id: string, o: Record<string, unknown>) => (isIsolated(id) ? forkIsolated(id, o ?? {}) : sdkFork(id, o as never))) as typeof sdkFork
    },
    managedOf: (id) => managedFor(id) ?? null,
    isBuiltInProvider: (id) => getBackend(id).builtIn === true,
    saveManaged: (record) => storeManaged(record),
    addSession: (id, fields) => void readerFor(upsertChat(id, patchIn(fields as Record<string, unknown>))),
    viewOf: (id) => view(getChat(id)!),
    termOf: (id) => ttyOf(id) ?? null,
    terminalPid: (termId) => ttyChildPid(termId) ?? null,
    jobOf: (id) => (settings.claudeAgents === true ? agentJobOf(id) : null),
    runsItself: (id) => runsInSdk(id),
    openElsewhere: (id) => isLiveTty(id),
    endTerm: stops.endTerm,
    stopJob: stops.stopJob,
    interrupt: stops.interrupt,
    linkedFrom: (id) => hopOf(id).from ?? null,
    addLink: (from, to) => addHop(from, to),
    answerAsks: (id) => settleChatPermits(id),
    endAgents: (id) => endChatWorkers(id),
    replace: (id, to, pid) => replaceSession(id, to, pid),
    log: (...parts) => log(...parts),
  }
}

const daemonRewind = openRewind(hostWith(daemonStops))

/**
 * Rewinds session [rec] to just before its message [eventId]; [shared]: the copy goes on in a shared
 * terminal. Refusals are a RewindError (status, code, message).
 */
export async function backtrackTo(rec: HubRecord, eventId: string, shared: boolean, stops?: Stops): Promise<RewindResult & { chat: Chat }> {
  const rewinder = stops ? openRewind(hostWith(stops)) : daemonRewind
  // The piece reads a session in the server's own names (own-names.ts); the record has the wire's.
  const r = await rewinder.rewindTo(ownView(rec) as unknown as RewindSession, eventId, shared)
  return { chat: r.chat as Chat, content: r.content, documents: r.documents, originalStays: r.originalStays }
}
