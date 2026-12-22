// Isolated sessions from this computer (docs/PROTOCOL.md, "From the server's command"; docs/SECURITY-MODEL.md, risk 28): the
// local API behind `hypernova isolated run`, `watch`, `tell` and `stop` (src/cli/isolated-command.ts), for the admin token
// only. A start is the apps' own: the same request through the same route (iso/route.ts), with the internet only, the
// folders to read read-only, and a time limit the server keeps (iso/sessions.ts, checkTimeLimits). As many at a time as the
// limit the owner set says, 1 unless they did (iso/setup.ts, `commandLimit`), each its own container, copy and time limit; only
// while a paired device has allowed it (`isolatedCommand`), and only a session started here can be followed,
// told something or stopped here: the book of them is command-book.ts. Their words are never logged.
import type { ServerResponse } from 'node:http'
import { existsSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { Refusal, answer, type Exchange, type Route } from '../http/kit.ts'
import { commandRunOf, endedCommandRuns, noteCommandEnd, openCommandRuns, type CommandEnd, type CommandRun } from './command-book.ts'
import { keptSummary, keptWire } from './keep.ts'
import { StepReader, plainWords, type Step } from './command-steps.ts'
import { endChecks, wireCheck } from './checks.ts'
import { refuseIsolatedHere } from './here.ts'
import { startRefusal } from './limit.ts'
import { RUNS_DIR } from './paths.ts'
import { enqueue, pumpQueue, placeOf, queueDropped, queueEnd, queueWire, queued, unqueue, type Queued } from './queue.ts'
import { isolatedStartRoute } from './route.ts'
import { MIRROR_DIR, TIME_LIMIT, clockOf, endRun, liveRuns, noticeSaid, runOf } from './sessions.ts'
import { NOTICE_WAIT_MS } from './notice.ts'
import { COMMAND_NEEDS_DEVICE, commandLimit, commandObstacles, commandOn, isolatedOn, noteMode, obstacle, setCommandLimit, turnCommandOff } from './setup.ts'
import { readToken } from './token.ts'
import { listRealDir } from './guard.ts'
import { freshToken, workspaceSlug } from '../util.ts'

export const MINUTES_DEFAULT = 30
export const MINUTES_MAX = 240
/** The most steps in one answer. */
const PAGE = 500
/** How long a session has to rest, with nothing new of it read, before its turn counts as done without the turn's end in its transcript. */
const QUIET_MS = 5000
/** How long what was read of a session is kept once nobody asks. */
const FORGET_MS = 10 * 60_000

/** A menu as the screen reader gives it (terms.ts), as far as this needs it. */
export type ShownMenu = {
  ref: string
  heading: string | null
  mainText: string[]
  alternatives: { caption: string; subline: string | null; ticked?: boolean }[]
  permission: { invocation: string | null; inquiry: string } | null
  /** What the screen reader gives that tells a form from a plain menu (iso/notice.ts reads them). */
  pages?: unknown
  submit?: number | null
  alternate?: unknown
  beyondShown?: boolean
}

export type CommandHost = {
  /** The sending piece's routes, which start a session (http/send.ts). */
  next: Route
  /** Types [text] into session [id]'s own terminal, and nowhere else: never a resume or a fork. */
  send: (id: string, text: string) => Promise<{ queued: boolean }>
  condition: (id: string) => string | null
  /** Whether the server knows [id] as a session. */
  isSession: (id: string) => boolean
  /** The menu or dialog up in session [id]'s own terminal now, or null. */
  menu: (id: string) => Promise<ShownMenu | null>
  /** Picks [choice] (from 0) in that terminal if [menu] is still the one up; false, and nothing pressed, when it isn't. */
  pick: (id: string, menu: string, choice: number) => Promise<boolean>
  log: (...parts: unknown[]) => void
}

const unknown = (): Refusal => new Refusal(404, 'isolated_run_unknown', 'That isn’t a session hypernova isolated run started. hypernova isolated status lists those running.')
const wrong = (why: string): Refusal => new Refusal(400, 'isolated_run_wrong', why)
const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)
const id8 = (id: string): string => id.slice(0, 8)

/** Whether [r]'s own container runs now and isn't being ended. */
const isLive = (r: CommandRun): boolean => !r.ended && liveRuns().some((x) => x.ref === r.run && !x.ending)
/** Whether [r] still holds one of the places there are: until its end is on record and its container's things are gone. */
const holdsPlace = (r: CommandRun): boolean => (!r.ended && existsSync(join(RUNS_DIR, r.run))) || liveRuns().some((x) => x.ref === r.run)

const wireRun = (r: CommandRun): Record<string, unknown> => ({ ref: r.ids[0], folder: r.cwd, reads: r.reads, network: 'internet', startedTime: r.startedTime, endBy: r.endBy })

/** How many ended runs `status` lists that left work uncommitted. */
const KEPT_LISTED = 5

/** The newest runs that ended with work uncommitted in their folder, which the server kept as a patch: each with what it says of the end, as `watch` does. */
const keptRuns = (): Record<string, unknown>[] => endedCommandRuns().reverse()
  .filter((r) => r.ended?.kept?.some((k) => k.uncommitted > 0)).slice(0, KEPT_LISTED)
  .map((r) => ({ ref: r.ids[0], endedTime: r.ended!.time, why: endWords(r.ended!) }))

/**
 * What `hypernova isolated status` says of the command: whether it's allowed, how many may run at once, what keeps a start from going now, and each
 * session that runs. Never the apps' own. [queue]: the starts that wait for a place, in order (iso/queue.ts), [queueDropped] the latest that were
 * dropped, each with why; [kept]: the latest runs that ended with work uncommitted. Each only when there are any.
 */
export const commandStatus = (): Record<string, unknown> => {
  const kept = keptRuns()
  const waiting = queueWire(token())
  const dropped = queueDropped()
  return {
    isCommandOn: commandOn(), noteMode: noteMode(), commandLimit: commandLimit(), obstacles: commandObstacles(), running: openCommandRuns().filter(holdsPlace).map(wireRun),
    ...(waiting.length > 0 ? { queue: waiting } : {}), ...(dropped.length > 0 ? { queueDropped: dropped } : {}), ...(kept.length > 0 ? { kept } : {}),
  }
}

/** The places taken now: each container the command started that still holds one, with its session's id (null while it's only just starting, or not yet in the book). */
function placesTaken(): { run: string; id: string | null }[] {
  const taken = openCommandRuns().filter(holdsPlace).map((r) => ({ run: r.run, id: r.ids[0] as string | null }))
  for (const x of liveRuns()) if (x.endBy !== null && !taken.some((t) => t.run === x.ref)) taken.push({ run: x.ref, id: x.ids[0] ?? null })
  return taken
}

// ── Starting ───────────────────────────────────────────────────────────────────────────────────

const START_KEYS = new Set(['folder', 'reads', 'minutes', 'task', 'startedBy', 'queue'])
const SESSION_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
let starting = false

/** A response nobody is sent: what the start's route answered. */
function kept(): { res: ServerResponse; body: () => any } {
  let text = ''
  const res = { statusCode: 200, setHeader: () => res, end: (t?: string) => { text = t ?? ''; return res } }
  return { res: res as unknown as ServerResponse, body: () => JSON.parse(text) }
}

/** What a start was asked with, checked. [startedBy] is only what was given: it is taken, or not, when the session begins. */
type Spec = { folder: string; reads: string[]; minutes: number; task: string; startedBy?: string }

/** Whether the server's own command may start isolated sessions now: the refusal if it may not. */
function commandRefusal(): Refusal | null {
  if (!isolatedOn()) return new Refusal(403, 'isolated_off', 'Isolated sessions are off on this server. Turn them on with hypernova isolated on.')
  if (!commandOn()) return new Refusal(403, 'isolated_command_off', `Starting isolated sessions from the server’s own command is off. ${COMMAND_NEEDS_DEVICE}`)
  return null
}

/** What a start asks for, checked; [isQueue] when it asks to wait for a place rather than be refused. */
function specOf(given: unknown): { spec: Spec; isQueue: boolean } {
  const b = isObj(given) ? given : {}
  const other = Object.keys(b).find((k) => !START_KEYS.has(k))
  if (other !== undefined) throw wrong(`A start takes a folder, folders to read, minutes and a task, not ${plainWords(other, { max: 40 })}. Its network is always the internet only.`)
  const minutes = b.minutes === undefined ? MINUTES_DEFAULT : b.minutes
  if (typeof minutes !== 'number' || !Number.isInteger(minutes) || minutes < 1 || minutes > MINUTES_MAX) throw wrong(`The time limit is a whole number of minutes, from 1 to ${MINUTES_MAX}.`)
  const reads = b.reads === undefined ? [] : b.reads
  if (!Array.isArray(reads) || reads.some((r) => typeof r !== 'string')) throw wrong('The folders to read are a list of paths.')
  if (typeof b.folder !== 'string' || b.folder === '') throw wrong('An isolated session needs its folder.')
  if (typeof b.task !== 'string' || b.task.trim() === '') throw wrong('An isolated session needs a task.')
  if (b.queue !== undefined && typeof b.queue !== 'boolean') throw wrong('queue is true or false.')
  return { spec: { folder: b.folder, reads, minutes, task: b.task, ...(typeof b.startedBy === 'string' ? { startedBy: b.startedBy } : {}) }, isQueue: b.queue === true }
}

const isFolder = (path: string): boolean => {
  try {
    return statSync(path).isDirectory()
  } catch {
    return false
  }
}

/** The places there are, as a start sees them: why it can't go now, or null. Starts that wait for a place go before any that don't. */
function whyNot(): Refusal | null {
  const refused = startRefusal(commandLimit(), placesTaken(), starting)
  if (refused) return refused
  const n = queued().length
  return n === 0 ? null : new Refusal(409, 'isolated_run_busy', `${n === 1 ? 'One start waits' : `${n} starts wait`} in the queue, and goes first. Try again in a moment, or add this one to it with --queue.`, { running: [], queued: n })
}

/** Whether a start asked for at this moment would go: on, allowed from the command, ready, and with a place. */
export const startWouldGo = (): boolean => commandRefusal() === null && obstacle() === null && whyNot() === null

/** One start, now: through the same route the apps use. The places are counted again here, so two at the same moment never both go. */
async function begin(h: CommandHost, call: Exchange, spec: Spec): Promise<Record<string, unknown>> {
  // Lowering the limit below how many run stops none: it only refuses until fewer run.
  const refused = startRefusal(commandLimit(), placesTaken(), starting)
  if (refused) throw refused
  starting = true
  const before = new Set(liveRuns().map((x) => x.ref))
  try {
    const endBy = Date.now() + spec.minutes * 60_000
    const ask = {
      workspacePath: spec.folder, prompt: spec.task, isIsolated: true, confirmIsolated: true, isolatedNetwork: 'internet',
      isolatedFolders: spec.reads.map((location) => ({ location, isWritable: false })),
    }
    // A label, taken only when it names a session there is: never a reason to refuse, and no right to anything.
    const startedBy = spec.startedBy !== undefined && SESSION_ID.test(spec.startedBy) && h.isSession(spec.startedBy) ? spec.startedBy : undefined
    const got = kept()
    const route = isolatedStartRoute({ next: h.next, on: isolatedOn, localNetwork: () => false, endBy, startedBy })
    await route({ ...call, method: 'POST', path: '/api/chats', url: new URL('/api/chats', call.url), res: got.res, body: async () => ask })
    const id = got.body()?.chat?.ref
    const r = typeof id === 'string' ? commandRunOf(id) : null
    if (!r) {
      // The session isn't in the container made for it: neither is left as it is. Only what this start made: another's run goes on.
      for (const x of liveRuns()) if (x.endBy !== null && x.ids[0] && !before.has(x.ref)) void endRun(runOf(x.ids[0])!, 'failed_to_start')
      throw new Refusal(500, 'isolated_failed', 'The isolated session didn’t start as asked, so the server ended it.')
    }
    h.log('isolated command: started', r.run, id8(r.ids[0]), 'for', spec.minutes, 'min')
    return wireRun(r)
  } catch (e) {
    h.log('isolated command: a start was refused:', e instanceof Refusal ? e.code : 'failed')
    throw e
  } finally {
    starting = false
  }
}

const wireQueued = (x: Queued): Record<string, unknown> => ({ isQueued: true, id: x.id, place: placeOf(x.id), folder: x.folder, reads: x.reads, minutes: x.minutes, queuedTime: x.queuedTime })

async function start(h: CommandHost, call: Exchange): Promise<Record<string, unknown>> {
  const off = commandRefusal()
  if (off) throw off
  const { spec, isQueue } = specOf(await call.body())
  const refused = whyNot()
  if (!refused) return begin(h, call, spec)
  if (!isQueue) {
    h.log('isolated command: a start was refused:', refused.code)
    throw refused
  }
  // It waits for a place instead: its time limit counts from when it really starts.
  if (!isFolder(spec.folder)) throw wrong('That folder isn’t there.')
  const x = enqueue({ ...spec, startedBy: spec.startedBy !== undefined && SESSION_ID.test(spec.startedBy) ? spec.startedBy : undefined })
  h.log('isolated command: a start waits in the queue, place', placeOf(x.id))
  void pump()
  return wireQueued(x)
}

// ── The queue ──────────────────────────────────────────────────────────────────────────────────

/** How often the queue is looked at: a place frees when a container's things are gone, which nothing else says. */
const QUEUE_LOOK_MS = 1000
let queueHost: CommandHost | null = null
let queueTimer: NodeJS.Timeout | null = null

/** What a start from the queue goes through: the local API's exchange for it, as the admin token's. */
const queuedCall = (): Exchange => ({
  req: { headers: {} } as Exchange['req'], res: null as unknown as ServerResponse, url: new URL('/api/chats', 'http://localhost'), method: 'POST', path: '/api/chats',
  deviceId: null, admin: true, lan: false, body: async () => ({}),
})

/** Begins the waiting starts that have a place, in order (iso/queue.ts, pumpQueue). */
async function pump(): Promise<void> {
  const h = queueHost
  if (!h || queued().length === 0) return
  await pumpQueue({
    off: () => commandRefusal()?.message ?? null,
    isFree: () => startRefusal(commandLimit(), placesTaken(), starting) === null,
    folderThere: isFolder,
    begin: async (x) => {
      const started = await begin(h, queuedCall(), x)
      return String(started.ref)
    },
    isBusy: (e) => e instanceof Refusal && e.code === 'isolated_run_busy',
    log: (...parts) => h.log(...parts),
  }).catch((e) => h.log('isolated queue: a look failed:', e instanceof Error ? e.message : 'failed'))
}

/** The queue is looked at from now on, also after a restart: the waiting starts are in its file. */
function keepQueue(h: CommandHost): void {
  queueHost = h
  queueTimer ??= setInterval(() => void pump(), QUEUE_LOOK_MS)
  queueTimer.unref()
}

const isQueueId = (id: string): boolean => /^q-[A-Za-z0-9_-]+$/.test(id)
const queuedNow = (id: string): Refusal =>
  new Refusal(409, 'isolated_run_queued', `It still waits in the queue (place ${placeOf(id)}). It has no session yet: hypernova isolated unqueue ${id} takes it out.`)
const startedAs = (ref: string): Refusal => new Refusal(409, 'isolated_run_started', `It left the queue and started as ${ref}. Use that id.`)

/** What `watch`, `tell`, `stop` and `unqueue` get for an id that is, or was, in the queue; null for any other id. */
function aboutQueued(id: string, what: string): Record<string, unknown> | null {
  if (!isQueueId(id)) return null
  const place = placeOf(id)
  const end = queueEnd(id)
  if (what === 'unqueue') {
    const done = unqueue(id)
    if (done === 'removed') return { id, isRemoved: true }
    if (done === 'starting') throw soon()
    if (end?.how === 'started') throw startedAs(end.ref ?? '')
    throw unknown()
  }
  if (place !== null) {
    if (what !== 'steps') throw queuedNow(id)
    const x = queued()[place - 1]
    return { queued: { id, place, folder: x.folder, minutes: x.minutes, queuedTime: x.queuedTime }, steps: [], next: 0, isMore: false, waiting: null, menu: null, ended: null }
  }
  if (!end) return null
  if (what !== 'steps') throw end.how === 'started' ? startedAs(end.ref ?? '') : unknown()
  return end.how === 'started'
    ? { queued: null, startedAs: end.ref }
    : { queued: null, dropped: { time: end.time, why: end.how === 'removed' ? 'It was taken out of the queue.' : end.why ?? '' } }
}

// ── Following ──────────────────────────────────────────────────────────────────────────────────

/**
 * [shown]: the last menu whoever follows it was shown; a number answers that one only. [newTime]: when something new of it came.
 * [turnsBefore]: the ends of turns read while it last worked, or when it was last told something: none of them is this turn's.
 */
type Followed = { journal: string; reader: StepReader; askedTime: number; restingSince: number | null; newTime: number; turnsBefore: number; shown: string | null; hasWarned: boolean; settledKeys: Set<string> }
const followed = new Map<string, Followed>()

/** The server's copies of [r]'s transcripts: its sessions', then their helpers'. Once it ended, those it had then. */
function copiesOf(r: CommandRun): string[] {
  if (r.ended) return Object.keys(r.ended.copied).filter((f) => r.ids.some((id) => f.includes(`/${id}.jsonl`) || f.includes(`/${id}/`)))
  const slug = workspaceSlug(r.cwd)
  return r.ids.flatMap((id) => [
    `projects/${slug}/${id}.jsonl`,
    ...(listRealDir(MIRROR_DIR, ['projects', slug, id, 'subagents']) ?? []).filter((n) => n.endsWith('.jsonl')).sort().map((n) => `projects/${slug}/${id}/subagents/${n}`),
  ])
}

/** The sign-in's value, to be taken out of every word that leaves. */
const token = (): string[] => [readToken()?.value ?? ''].filter(Boolean)

function follow(r: CommandRun): Followed {
  const now = Date.now()
  for (const [k, f] of followed) if (now - f.askedTime > FORGET_MS) followed.delete(k)
  let f = followed.get(r.run)
  if (!f) {
    const reader = new StepReader({
      root: MIRROR_DIR, files: () => copiesOf(r), known: token(), since: r.startedTime,
      // What a person adds later, by going on with the session from an app, is theirs.
      upTo: (file) => (r.ended ? r.ended.copied[file] ?? 0 : null),
    })
    followed.set(r.run, (f = { journal: freshToken(6), reader, askedTime: now, restingSince: null, newTime: now, turnsBefore: 0, shown: null, hasWarned: false, settledKeys: new Set() }))
  }
  f.askedTime = now
  return f
}

const notRemoved = (name: string): string => `Docker didn’t remove its container, which may still run: docker rm -f ${name}`
const WHY: Record<string, string> = {
  closed: 'it was closed', [TIME_LIMIT]: 'stopped at its time limit', too_much_disk: 'stopped: it filled its disk',
  too_many_files: 'stopped: it made too many files', disk_nearly_full: 'stopped: the server’s disk is nearly full', inodes_nearly_gone: 'stopped: the server’s disk is nearly full',
  firewall_stale: 'stopped: its firewall couldn’t be kept current', server_restarted: 'ended with the server', server_stopped: 'ended with the server',
  failed_to_start: 'it couldn’t start',
}

/** How a container's end reads: why, and what its folder had at the end (`stopped at its time limit; 3 files uncommitted, kept as <path>`). */
function endWords(end: CommandEnd): string {
  const cause = end.cause === 'ended' ? 'closed' : end.cause
  const kept = keptSummary(end.kept)
  return `${WHY[cause] ?? `stopped by the server (${cause})`}${end.left ? `, but ${notRemoved(end.left)}` : ''}${kept ? `; ${kept}` : ''}`
}

/** [m] in words for the one who follows: what it asks, and each choice in order, all the session's own words made plain. */
function wireMenu(m: ShownMenu): { ref: string; question: string; choices: { caption: string; detail?: string; isTicked?: boolean }[] } {
  const plain = (t: string, max: number): string => plainWords(t, { max, known: token() })
  const asked = [m.heading, ...m.mainText, m.permission?.invocation, m.permission?.inquiry].filter((t): t is string => typeof t === 'string' && t.trim() !== '')
  return {
    ref: m.ref,
    question: plain(asked.map((t, i) => (i < asked.length - 1 && !/[.?!:…]\s*$/.test(t) ? `${t}.` : t)).join(' '), 2000),
    choices: m.alternatives.map((a) => ({
      caption: plain(a.caption, 300), ...(a.subline ? { detail: plain(a.subline, 300) } : {}), ...(a.ticked === undefined ? {} : { isTicked: a.ticked }),
    })),
  }
}
/** Whether [menu] may be one of Claude Code's own one-time questions, and what the server does about it (iso/notice.ts): nothing, for a menu that never is one. */
const oneTimeOf = (r: CommandRun, menu: ShownMenu): Record<string, unknown> => {
  const said = noticeSaid(r.run, r.ids.at(-1)!, menu)
  // Its choice's words are the session's own screen's, like the question's.
  return said ? { ...said, ...(said.answer ? { answer: { number: said.answer.number, caption: plainWords(said.answer.caption, { max: 300, known: token() }) } } : {}) } : {}
}
/** The menu up in [r]'s own container now, or null. */
const menuUp = async (h: CommandHost, r: CommandRun): Promise<ShownMenu | null> => (isLive(r) ? h.menu(r.ids.at(-1)!) : null)

/**
 * What it waits for now: `message` (its turn is done), `answer` (a question or a dialog, [menu] when it could be read), or null.
 * Looking at rest isn't enough for `message`: its hook says so before its last words are in its transcript, and so does the start
 * after a compaction in the middle of a turn. The turn's end has to be read too, or nothing new come for a while.
 */
function waitingFor(h: CommandHost, r: CommandRun, f: Followed, menu: ShownMenu | null): 'message' | 'answer' | null {
  if (menu) return 'answer'
  const state = isLive(r) ? h.condition(r.ids.at(-1)!) : null
  if (state !== 'resting') {
    f.restingSince = null
    f.turnsBefore = f.reader.turnsRead
  }
  if (state === 'your_turn') return 'answer'
  if (state !== 'resting') return null
  f.restingSince ??= Date.now()
  if (f.reader.steps.length === 0 || f.reader.isBehind) return null
  if (f.reader.isAtTurnEnd && f.reader.turnsRead > f.turnsBefore) return 'message'
  if (Date.now() - Math.max(f.restingSince, f.newTime) <= QUIET_MS) return null
  f.reader.closeTurn()
  return 'message'
}

/** Every text in [v] made plain: names of files the session made are its words too. */
const plainDeep = (v: unknown): unknown =>
  typeof v === 'string' ? plainWords(v, { max: 300 }) : Array.isArray(v) ? v.map(plainDeep) : isObj(v) ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, plainDeep(x)])) : v

async function stepsOf(h: CommandHost, r: CommandRun, url: URL): Promise<Record<string, unknown>> {
  // Its folder is gone and no end is on record: nothing more of it is known.
  if (!r.ended && !holdsPlace(r)) noteCommandEnd(r.run, { time: Date.now(), cause: 'server_restarted', copied: {} })
  const menu = await menuUp(h, r)
  const f = follow(r)
  // Over once its container's things are gone too: the next can start then.
  const end = holdsPlace(r) ? null : r.ended
  // All of it once it ended.
  if (end) {
    f.reader.readAll()
    f.reader.closeTurn()
  } else if (f.reader.read().length > 0) f.newTime = Date.now()
  // The server's own step, once its warning was typed in: after those read from the files, with a key of its own.
  if (r.warnedTime !== undefined && !f.hasWarned) {
    f.hasWarned = true
    f.reader.note({ key: 'time-warning', step: 'warned', time: r.warnedTime, content: `of the time limit: its time ends at ${clockOf(r.endBy)}` })
    // Typed in like a message: the turn it begins isn't done until one of its own ends is read.
    if (!end && Date.now() - r.warnedTime < 60_000) {
      f.turnsBefore = f.reader.turnsRead
      f.newTime = Date.now()
    }
  }
  // What the server answered of Claude Code's one-time questions, as its own steps, each once.
  for (const x of r.settled ?? []) {
    const key = `settled-${x.time}`
    if (f.settledKeys.has(key)) continue
    f.settledKeys.add(key)
    const question = plainWords(x.heading, { max: 100, known: token() })
    f.reader.note({ key, step: 'settled', time: x.time, content: `the server answered a one-time question of Claude Code's${question === '' ? '' : `, "${question}"`}, that nobody answered in ${NOTICE_WAIT_MS / 60_000} minutes: ${x.number}. ${plainWords(x.caption, { max: 100, known: token() })}, which keeps things as they were` })
  }
  // Before the steps are taken: it may add the turn's report.
  const waiting = waitingFor(h, r, f, end ? null : menu)
  const after = Number(url.searchParams.get('after') ?? 0)
  const from = url.searchParams.get('journal') === f.journal && Number.isInteger(after) && after >= 0 ? after : 0
  const steps: Step[] = f.reader.steps.slice(from, from + PAGE)
  const next = from + steps.length
  const isMore = next < f.reader.steps.length
  const isShown = menu !== null && !end && !isMore
  if (isShown) f.shown = menu.ref
  const cause = end?.cause === 'ended' ? 'closed' : end?.cause
  return {
    session: wireRun(r), journal: f.journal, steps, next, isMore,
    waiting: isMore ? null : waiting, menu: isShown ? { ...wireMenu(menu), ...oneTimeOf(r, menu) } : null,
    ended: !end || isMore ? null : {
      time: end.time, cause, why: endWords(end),
      checks: endChecks().filter((c) => c.ref === r.run).map((c) => plainDeep(wireCheck(c))),
      kept: plainDeep(keptWire(end.kept)),
    },
  }
}

// ── Telling and stopping ───────────────────────────────────────────────────────────────────────

/** Throws unless [r]'s own container runs now: it ended, or the server has only just started and takes it back in a moment. */
function mustRun(r: CommandRun): void {
  if (isLive(r)) return
  if (!r.ended && existsSync(join(RUNS_DIR, r.run)) && !liveRuns().some((x) => x.ref === r.run)) throw soon()
  throw over()
}
const soon = (): Refusal => new Refusal(409, 'isolated_run_starting', 'It, or the server, is still starting. Try again in a moment.')
const over = (): Refusal => new Refusal(409, 'isolated_run_ended', 'That isolated session has ended. hypernova isolated run starts a new one.')

/** The question up now, with its choices, as the refusal of anything that doesn't answer it. */
function asks(m: ShownMenu): Refusal {
  const { question, choices } = wireMenu(m)
  const list = choices.map((c, i) => `${i + 1}. ${c.caption}`).join('  ')
  return new Refusal(409, 'permit_open', `It’s waiting for an answer, not a message: ${plainWords(question, { max: 300 })}  ${list}  Tell it the number of a choice, or answer in an app.`)
}
const closed = (): Refusal => new Refusal(409, 'dialog_closed', 'That question isn’t up any more, so nothing was sent. hypernova isolated watch shows where it is now.')

/** [text] as the answer to the menu up in [r]'s terminal, if one is; null when none is, and it's a message. Never a menu the one who follows wasn't shown. */
async function answerMenu(h: CommandHost, r: CommandRun, id: string, text: string): Promise<Record<string, unknown> | null> {
  const f = follow(r)
  const menu = await menuUp(h, r)
  const number = /^\d{1,3}$/.test(text) ? Number(text) : null
  if (!menu) {
    // A number meant for a question that went away is no message.
    if (number === null || f.shown === null) return null
    f.shown = null
    throw closed()
  }
  const wasShown = f.shown === menu.ref
  f.shown = menu.ref
  if (number === null || number < 1 || number > menu.alternatives.length || !wasShown) throw asks(menu)
  if (!(await h.pick(id, menu.ref, number - 1))) throw closed()
  f.shown = null
  h.log('isolated command: answered a question in', r.run, id8(r.ids[0]))
  return { isQueued: false, isAnswer: true }
}

async function tell(h: CommandHost, r: CommandRun, call: Exchange): Promise<Record<string, unknown>> {
  const b = await call.body()
  const text = isObj(b) && typeof b.content === 'string' ? b.content.trim() : ''
  if (text === '') throw wrong('There’s no message to send.')
  mustRun(r)
  if (!isolatedOn() || !commandOn()) throw new Refusal(403, 'isolated_command_off', `Steering isolated sessions from the server’s own command is off; stop still works. ${COMMAND_NEEDS_DEVICE}`)
  const id = r.ids.at(-1)!
  if (runOf(id)?.ref !== r.run) throw soon()
  const answered = await answerMenu(h, r, id, text)
  if (answered) return answered
  if (h.condition(id) === 'launching') throw soon()
  // The turn this begins isn't done until an end of its own is read.
  const f = follow(r)
  f.turnsBefore = f.reader.turnsRead
  f.newTime = Date.now()
  try {
    const sent = await h.send(id, text)
    h.log('isolated command: message to', r.run, id8(r.ids[0]))
    return { isQueued: sent.queued }
  } catch (e) {
    mustRun(r)
    if (e instanceof Refusal && ['tty_missing', 'still_launching'].includes(e.code)) throw soon()
    if (e instanceof Refusal && e.code === 'permit_open') throw new Refusal(409, 'permit_open', 'It’s waiting on a question that only an app can answer. Answer it there first.')
    throw e
  }
}

async function stop(h: CommandHost, r: CommandRun): Promise<Record<string, unknown>> {
  mustRun(r)
  const run = r.ids.map(runOf).find((x) => x?.ref === r.run)
  if (!run) throw over()
  h.log('isolated command: stopped', r.run, id8(r.ids[0]))
  await endRun(run, 'ended')
  if (run.isLeft) throw new Refusal(500, 'isolated_failed', `It was ended, but ${notRemoved(run.name)}.`)
  return { ref: r.ids[0], isStopped: true }
}

// ── The routes ─────────────────────────────────────────────────────────────────────────────────

const ONE = /^\/api\/isolated\/runs\/([^/]+)\/(steps|tell|stop|unqueue)$/

/** The local API's routes for the command: the admin token only, never on the apps' route. */
export function isolatedCommandRoute(h: CommandHost): Route {
  keepQueue(h)
  return async (call: Exchange) => {
    const isMine = call.path === '/api/isolated/command' || call.path === '/api/isolated/limit' || call.path === '/api/isolated/runs' || call.path.startsWith('/api/isolated/runs/')
    if (!isMine) return false
    if (!call.admin) throw new Refusal(401, 'admin_only', 'Only the server’s own command can do this.')
    refuseIsolatedHere()
    if (call.path === '/api/isolated/command' && call.method === 'POST') {
      const b = await call.body()
      if (b?.isOn === true) throw new Refusal(403, 'paired_device_only', COMMAND_NEEDS_DEVICE)
      if (b?.isOn !== false) throw wrong('isOn is false: the command can only be turned off from here.')
      turnCommandOff()
      answer(call.res, 200, commandStatus())
      return true
    }
    // How many may run at once: the admin token may set it as an app does (docs/SECURITY-MODEL.md, risk 28 says what that allows).
    if (call.path === '/api/isolated/limit') {
      if (call.method !== 'POST') return false
      const b = await call.body()
      setCommandLimit(isObj(b) ? b.limit : undefined)
      h.log('isolated command: the limit is now', String(commandLimit()))
      answer(call.res, 200, commandStatus())
      return true
    }
    if (call.path === '/api/isolated/runs' && call.method === 'POST') {
      answer(call.res, 200, await start(h, call))
      return true
    }
    const m = ONE.exec(call.path)
    if (!m) {
      if (call.path.startsWith('/api/isolated/runs/')) throw unknown()
      return false
    }
    if (call.method !== (m[2] === 'steps' ? 'GET' : 'POST')) return false
    const r = commandRunOf(m[1])
    if (!r) {
      const queuedAnswer = aboutQueued(m[1], m[2])
      if (!queuedAnswer) throw unknown()
      answer(call.res, 200, queuedAnswer)
      return true
    }
    if (m[2] === 'unqueue') throw new Refusal(409, 'isolated_run_started', 'That one is no longer in the queue: it runs. hypernova isolated stop ends it.')
    answer(call.res, 200, m[2] === 'steps' ? await stepsOf(h, r, call.url) : m[2] === 'tell' ? await tell(h, r, call) : await stop(h, r))
    return true
  }
}
