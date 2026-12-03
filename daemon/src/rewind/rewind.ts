// "Rewind to here": the conversation goes on from just before a person's message in a copy made by
// the SDK's forkSession; the copy takes the original's place, and the original is stopped and hidden
// only when it really stopped. Rewind never writes, moves or deletes a transcript.

import { existsSync } from 'node:fs'
import { readFile } from 'node:fs/promises'
import { dirname, join } from 'node:path'
import type {
  ForkSession,
  ManagedRecord,
  NewSessionFields,
  RewindDocument,
  RewindEvent,
  RewindFile,
  RewindHost,
  RewindResult,
  RewindSession,
  Rewinder,
} from './contract.ts'

export type {
  ForkSession,
  ManagedRecord,
  NewSessionFields,
  RewindDocument,
  RewindEvent,
  RewindFile,
  RewindHost,
  RewindResult,
  RewindSession,
  Rewinder,
} from './contract.ts'

export class BacktrackError extends Error {
  status: number
  code: string
  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'RewindError'
    this.status = status
    this.code = code
  }
}

export const DEFAULT_STOP_LIMIT_MS = 20_000

/** The codes of rewind's own refusals, in the protocol's names (Change 1; Change 2 for noTranscript
 *  and forkFailed). A refusal passed on from the host's loadFork keeps the host's code. */
const REFUSAL_CODES = {
  noMessage: 'sentence_missing',
  noTranscript: 'history_unsaved',
  notFound: 'nothing_there',
  firstMessage: 'needs_opening_words',
  forkFailed: 'branch_off_failed',
} as const

const MSG_NO_MESSAGE = 'That message isn’t in this session any more.'
const MSG_NO_TRANSCRIPT = 'Claude Code hasn’t saved this conversation yet. Try again in a moment.'
const MSG_NOT_FOUND = 'Couldn’t find that message in Claude Code’s copy of the conversation.'
const MSG_FIRST = 'That’s where the conversation starts. Start a new session instead.'
const MSG_FORK_FAILED = 'Claude Code couldn’t go back to that point in this conversation.'

export const STOP_REASONS = {
  terminal: 'The earlier session’s terminal didn’t close',
  job: 'claude agents didn’t stop the earlier session',
  elsewhere: 'The earlier session is open in a terminal Hypernova doesn’t hold',
  threw: 'The earlier session couldn’t be stopped',
  timeout: 'The earlier session didn’t stop in time',
} as const

const LIVE_STATES: ReadonlySet<string> = new Set(['starting', 'working', 'needs_you'])

export function originalStaysText(reason: string): string {
  return `Rewound. ${reason}, so it stays on Home too. Your message is back in the box.`
}

// ── reading the transcript ────────────────────────────────────────────────────────────────────

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

/** The parent of message [entryId]: a string, null (it is the first), or undefined (no such line). */
export function parentEntry(transcript: string, entryId: string): string | null | undefined {
  for (const line of transcript.split(/\r?\n/)) {
    if (line.trim() === '') continue
    let e: unknown
    try {
      e = JSON.parse(line)
    } catch {
      continue
    }
    if (!isObject(e)) continue
    const isEntry = e.type === 'user' && e.uuid === entryId
    const att = e.attachment
    const isQueued =
      e.type === 'attachment' && isObject(att) && att.type === 'queued_command' && att.source_uuid === entryId
    if (isEntry || isQueued) return typeof e.parentUuid === 'string' ? e.parentUuid : null
  }
  return undefined
}

/** Rule 3: the transcript entry of the person's message [msg]. */
function lineFor(
  host: RewindHost,
  transcript: string,
  events: readonly RewindEvent[],
  msg: RewindEvent,
): string | null {
  const messages = host.messagesIn(transcript)
  if (messages.some((m) => m.id === msg.id)) return msg.id
  const words = msg.text ?? ''
  const users = events.filter((e) => e.kind === 'user')
  const at = users.indexOf(msg)
  let n = 0
  for (let i = 0; i < at; i++) if (host.sameWords(users[i].text ?? '', words)) n++
  const same = messages.filter((m) => host.sameWords(words, m.text))
  return same[n]?.id ?? null
}

/** An attached file in the protocol's names (Change 1), in that order. */
function documentOf(f: RewindFile): RewindDocument {
  return { location: f.path, handle: f.name, mediaType: f.mime, byteCount: f.size }
}

function hasStatusAndCode(err: unknown): err is { status: number; code: string; message?: unknown } {
  return isObject(err) && typeof err.status === 'number' && typeof err.code === 'string'
}

// ── the rewinder ──────────────────────────────────────────────────────────────────────────────

export function openRewind(host: RewindHost): Rewinder {
  const now = (): number => (host.now ? host.now() : Date.now())

  /** Stops the original. Resolves to null (stopped, or nothing ran it) or a reason; never rejects.
   *  Once [late()] is true the limit has passed: no further step is taken and nothing is logged. */
  async function stopOriginal(
    s: RewindSession,
    term: string | null,
    late: () => boolean,
  ): Promise<string | null> {
    try {
      if (term !== null) {
        const closed = await host.endTerm(term)
        if (late()) return null
        if (!closed) return STOP_REASONS.terminal
      }
      const job = host.jobOf(s.id)
      if (job !== null) {
        const hasProcess = s.pid !== null
        if (hasProcess || LIVE_STATES.has(s.state)) {
          const r = await host.stopJob(job)
          if (late()) return null
          if (!r.ok && hasProcess) {
            host.log('rewind: the job didn’t stop', job, r.said)
            return STOP_REASONS.job
          }
        }
        return null
      }
      if (host.runsItself(s.id)) {
        await host.interrupt(s.id)
        return null
      }
      if (term === null && host.openElsewhere(s.id)) return STOP_REASONS.elsewhere
      return null
    } catch (err) {
      if (late()) return null
      host.log('rewind: stopping the original failed', s.id, err)
      return STOP_REASONS.threw
    }
  }

  /** Rule 13: the stop, given at most the host's limit. */
  async function stopWithin(s: RewindSession, term: string | null): Promise<string | null> {
    const given = host.stopLimitMs
    const limit = typeof given === 'number' && Number.isFinite(given) && given >= 0 ? given : DEFAULT_STOP_LIMIT_MS
    let timedOut = false
    let timer: ReturnType<typeof setTimeout> | undefined
    const timeout = new Promise<string>((resolve) => {
      timer = setTimeout(() => {
        timedOut = true
        resolve(STOP_REASONS.timeout)
      }, limit)
      timer.unref?.()
    })
    const stop = stopOriginal(s, term, () => timedOut).catch(() => STOP_REASONS.threw)
    try {
      return await Promise.race([stop, timeout])
    } finally {
      clearTimeout(timer)
    }
  }

  async function rewindTo(s: RewindSession, eventId: string, shared: boolean): Promise<RewindResult> {
    // 1. The message.
    const events = host.eventsOf(s)
    const msg = events.find((e) => e.kind === 'user' && e.id === eventId)
    if (!msg) throw new BacktrackError(404, REFUSAL_CODES.noMessage, MSG_NO_MESSAGE)

    // 2. The transcript (read only).
    let transcript: string
    try {
      transcript = await readFile(s.transcriptPath, 'utf8')
    } catch {
      throw new BacktrackError(409, REFUSAL_CODES.noTranscript, MSG_NO_TRANSCRIPT)
    }

    // 3. The message's entry.
    const entry = lineFor(host, transcript, events, msg)
    if (entry === null) throw new BacktrackError(409, REFUSAL_CODES.notFound, MSG_NOT_FOUND)

    // 4. Its parent.
    const parent = parentEntry(transcript, entry)
    if (parent === undefined) throw new BacktrackError(409, REFUSAL_CODES.notFound, MSG_NOT_FOUND)
    if (parent === null) throw new BacktrackError(409, REFUSAL_CODES.firstMessage, MSG_FIRST)

    // 5. The SDK.
    let fork: ForkSession
    try {
      fork = await host.loadFork()
    } catch (err) {
      if (hasStatusAndCode(err)) {
        throw new BacktrackError(err.status, err.code, typeof err.message === 'string' ? err.message : '')
      }
      throw err
    }

    // 6. The copy.
    let newId: string
    try {
      const made = await fork(s.id, { dir: s.cwd, upToMessageId: parent, title: s.title })
      if (!isObject(made) || typeof made.sessionId !== 'string' || made.sessionId === '') {
        throw new Error('forkSession gave no session id')
      }
      newId = made.sessionId
    } catch (err) {
      host.log('rewind failed', s.id, err)
      throw new BacktrackError(409, REFUSAL_CODES.forkFailed, MSG_FORK_FAILED)
    }

    // ── From here on there is no refusal. ──

    // 7. The copy's transcript.
    const beside = join(dirname(s.transcriptPath), `${newId}.jsonl`)
    const transcriptPath = existsSync(beside) ? beside : host.transcriptPathFor(s.cwd, newId)

    // 8. The model it asks for next.
    const managed = host.managedOf(s.id)
    const model =
      managed && typeof managed.model === 'string' && managed.model !== ''
        ? managed.model
        : host.isBuiltInProvider(s.providerId)
          ? s.model
          : null

    // 9. The daemon's own record.
    const record: ManagedRecord = {
      id: newId,
      cwd: s.cwd,
      providerId: s.providerId,
      model,
      permissionMode: s.permissionMode,
      createdAt: s.createdAt,
      title: s.title,
    }
    if (shared) record.engine = 'term'
    if (managed && typeof managed.context === 'string' && managed.context !== '') record.context = managed.context
    if (typeof s.effort === 'string' && s.effort !== '') record.effort = s.effort
    host.saveManaged(record)

    // 10. The copy on the daemon's list.
    const fields: NewSessionFields = {
      cwd: s.cwd,
      transcriptPath,
      origin: 'hypernova',
      state: 'idle',
      title: s.title,
      providerId: s.providerId,
      model: s.model ?? model,
      effort: s.effort,
      permissionMode: s.permissionMode,
      createdAt: s.createdAt,
      lastActivityAt: now(),
      costUsd: s.costUsd,
    }
    host.addSession(newId, fields)

    // 11. The log line.
    host.log('rewound', s.id, 'to before', entry, 'as', newId, 'its transcript stays at', s.transcriptPath)

    // 12. The original's process id, before anything is stopped. 13. Stopping it.
    let term: string | null = null
    let pid: number | null = s.pid
    let reason: string | null
    try {
      term = host.termOf(s.id)
      if (pid === null && term !== null) pid = host.terminalPid(term)
      reason = await stopWithin(s, term)
    } catch (err) {
      host.log('rewind: stopping the original failed', s.id, err)
      reason = STOP_REASONS.threw
    }

    let originalStays: string | null = null
    if (reason === null) {
      // 14. Stopped: it is replaced.
      const from = host.linkedFrom(s.id)
      if (from !== null && from !== '') host.addLink(from, newId)
      host.answerAsks(s.id)
      host.endAgents(s.id)
      host.replace(s.id, newId, pid)
    } else {
      // 15. It stays.
      host.log('rewound, the original stays:', s.id.slice(0, 8), reason)
      originalStays = originalStaysText(reason)
    }

    // 16. The answer.
    const documents = (msg.files ?? []).map(documentOf)
    return { chat: host.viewOf(newId), content: msg.text ?? '', documents, originalStays }
  }

  return { rewindTo }
}
