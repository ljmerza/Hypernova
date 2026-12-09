// Live sessions from Claude Code's process registry and its `claude agents` job list.
//
// This module reads files only under host.claudeDir() (plus the modification time of a
// transcript the host names), writes none, starts no process and sends no signal.

import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join } from 'node:path'
import type { AgentJob, JobSeen, ChatRecord, Registry, RegistryHost, ChatState } from './contract.ts'

export type * from './contract.ts'

/** How long a job the server just started survives job lists that don't name it. */
export const NOTED_GRACE_MS = 15_000
/** Most characters of what a job waits for. */
export const NEEDS_MAX = 300
/** Most characters of a title taken from a job's name. */
export const LONGEST_NAME = 80

const NEW_SESSION = 'New session'

type RunningClaude = {
  pid: number
  sessionId: string
  cwd: string
  kind: unknown
  jobId: unknown
  status: unknown
  statusUpdatedAt: unknown
  updatedAt: unknown
  startedAt: unknown
  name: unknown
  version: unknown
  entrypoint: unknown
}

type Restart = { pid: number | null; until: number }

const isObject = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v)

const nonEmpty = (v: unknown): string | null => (typeof v === 'string' && v.length > 0 ? v : null)

const finite = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)

/** A job id safe to use as one folder name under `jobs/` (the list is untrusted). */
const safeJobId = (job: unknown): job is string =>
  typeof job === 'string' && job.length > 0 && job !== '.' && job !== '..' && !/[\/\\\0]/.test(job)

/** Strips a leading `<Word> hook failed: … ·` (and the spaces after it): what is left is the ask itself. */
export function stripHookFailure(s: string): string {
  return s.replace(/^\S+ hook failed:[^·]*·\s*/, '')
}

/** A dialog's needs: Claude Code shows a menu for these; anything else is a question in words. */
export function isDialogNeeds(needs: string): boolean {
  return needs.startsWith('approve ') || needs.startsWith('answer: ') || needs.startsWith('awaiting input')
}

const LOGIN_REQUIRED = /^login required\b/i
const SEND_A_PROMPT = 'send a prompt to start'

export function openRegistry(host: RegistryHost): Registry {
  // session id → job id
  const jobOf = new Map<string, string>()
  // session id → its state in the job list (or "idle" when it waits for nothing)
  const listState = new Map<string, string>()
  // session id → why its job died
  const died = new Map<string, { reason: string | null }>()
  // session id → when the server's own start of its job was noted
  const noted = new Map<string, number>()
  // session id → the restart replacing its process
  const restarts = new Map<string, Restart>()
  // session id → when the main agent's Stop came
  const mainStop = new Map<string, number>()
  // session id → whether it was last seen open in a foreign terminal
  const foreign = new Map<string, boolean>()
  // session id → the entry's status (a string, else null) of its job process that counted in the most recent poll
  const jobProcStatus = new Map<string, string | null>()

  // ── Files ──────────────────────────────────────────────────────────────

  function readJson(path: string): Record<string, unknown> | null {
    try {
      const v: unknown = JSON.parse(readFileSync(path, 'utf8'))
      return isObject(v) ? v : null
    } catch {
      return null
    }
  }

  function readEntries(): RunningClaude[] {
    const dir = join(host.claudeDir(), 'sessions')
    let names: string[]
    try {
      names = readdirSync(dir)
    } catch {
      return []
    }
    const out: RunningClaude[] = []
    for (const name of names.sort()) {
      if (!name.endsWith('.json')) continue
      const j = readJson(join(dir, name))
      if (!j) continue
      const sessionId = nonEmpty(j.sessionId)
      const pid = j.pid
      if (!sessionId || typeof pid !== 'number' || !Number.isInteger(pid) || pid <= 0) continue
      out.push({
        pid,
        sessionId,
        cwd: typeof j.cwd === 'string' ? j.cwd : '',
        kind: j.kind,
        jobId: j.jobId,
        status: j.status,
        statusUpdatedAt: j.statusUpdatedAt,
        updatedAt: j.updatedAt,
        startedAt: j.startedAt,
        name: j.name,
        version: j.version,
        entrypoint: j.entrypoint,
      })
    }
    return out
  }

  function stateFile(job: string): Record<string, unknown> | null {
    if (!safeJobId(job)) return null
    return readJson(join(host.claudeDir(), 'jobs', job, 'state.json'))
  }

  /** What a job waits for, in Claude Code's words: the ask itself, cut to 300; null when empty or unreadable. */
  function needsOf(job: string): string | null {
    const f = stateFile(job)
    if (!f || typeof f.needs !== 'string') return null
    const ask = stripHookFailure(f.needs.trim()).trim()
    if (!ask) return null
    const cut = host.trimText(ask, NEEDS_MAX)
    return cut ? cut : null
  }

  /** The question of a blocked job: what it waits for when that's a question in words; else null. */
  function questionOf(id: string): string | null {
    if (listState.get(id) !== 'blocked') return null
    const job = jobOf.get(id)
    if (!job) return null
    const needs = needsOf(job)
    return needs && !isDialogNeeds(needs) ? needs : null
  }

  // ── Small pieces ───────────────────────────────────────────────────────

  function forgetJob(id: string): void {
    jobOf.delete(id)
    listState.delete(id)
    died.delete(id)
    noted.delete(id)
  }

  function isRestarting(id: string, now: number = Date.now()): boolean {
    const m = restarts.get(id)
    if (!m) return false
    if (m.until > now) return true
    restarts.delete(id)
    return false
  }

  /** The old process of a restart: only when the old pid is known and is this one. */
  function oldProcess(id: string, pid: unknown): boolean {
    if (!isRestarting(id)) return false
    const m = restarts.get(id)
    return !!m && m.pid !== null && m.pid === pid
  }

  function mainIsIdle(id: string): boolean {
    return mainStop.has(id)
  }

  /** `/clear` in a job: other sessions on the same job that moved on to [sessionId]. */
  function handleClear(job: string, sessionId: string): void {
    for (const [other, j] of [...jobOf]) {
      if (other === sessionId || j !== job) continue
      if (host.linkCleared(other, sessionId)) {
        host.moveHeld(other, sessionId)
        host.carryClearedTitle(other, sessionId)
      }
    }
  }

  function forgetSession(id: string): void {
    forgetJob(id)
    foreign.delete(id)
    host.forgetBlocked(id)
    host.removeRecord(id)
  }

  // ── Pull requests waiting for review ───────────────────────────────────

  /** How many of [job]'s pull requests wait for review: a whole number of 1 or more, else 0. Never throws. */
  function reviewCount(id: string, job: string, rec: ChatRecord): number {
    const state = stateFile(job)
    if (!state) return 0
    let status: string | null = null
    if (jobProcStatus.has(id)) {
      status = host.hasPending(id) || rec.dialog?.permission != null ? 'waiting' : (jobProcStatus.get(id) ?? null)
    }
    try {
      const n: unknown = host.reviewOf(state, status)
      return typeof n === 'number' && Number.isInteger(n) && n >= 1 ? n : 0
    } catch {
      return 0
    }
  }

  /** Puts each known job's review count on its session; returns the sessions it covered. */
  function updateReviews(): Set<string> {
    const covered = new Set<string>()
    if (!host.claudeAgentsOn()) return covered
    for (const [id, job] of [...jobOf]) {
      const rec = host.getSession(id)
      if (!rec || rec.condition === 'over' || host.isSdk(id)) continue
      covered.add(id)
      const n = reviewCount(id, job, rec)
      const value = n >= 1 ? n : undefined
      if (host.getSession(id)?.reviewPrCount !== value) host.upsertSession(id, { reviewPrCount: value })
    }
    return covered
  }

  // ── The job list ───────────────────────────────────────────────────────

  function applyAgentList(list: AgentJob[]): void {
    const seen: JobSeen[] = []
    const named = new Set<string>()

    for (const job of Array.isArray(list) ? list : []) {
      if (!isObject(job)) continue
      const jobId = nonEmpty(job.id)
      const sessionId = nonEmpty(job.sessionId)
      const cwd = nonEmpty(job.cwd)
      // 1. Passed over.
      if (!jobId || !sessionId || !cwd) continue
      if (host.isSdk(sessionId)) continue
      if (host.isHiddenCwd(cwd)) continue
      if (host.replacedOf(sessionId)) continue
      // 2. Taken off Home, unless started again since.
      const removal = host.removalOf(sessionId)
      if (removal) {
        const startedAt = finite(job.startedAt)
        if (startedAt === null || host.stoppedProcess(removal, job.pid, startedAt)) continue
        host.clearRemoval(sessionId)
      }
      // 3. Seen.
      named.add(sessionId)
      handleClear(jobId, sessionId)
      jobOf.set(sessionId, jobId)

      // 4. Its state in the list.
      const listed = typeof job.state === 'string' ? job.state : ''
      let needs: string | null = null
      let waitsForNothing = false
      if (listed === 'blocked') {
        needs = needsOf(jobId)
        if (needs !== null) {
          if (needs === SEND_A_PROMPT) waitsForNothing = true
          else if (LOGIN_REQUIRED.test(needs) && !host.signedOut()) waitsForNothing = true
        }
      }
      listState.set(sessionId, waitsForNothing ? 'idle' : listed)

      // 5. Its record.
      let rec = host.getSession(sessionId)
      if (!rec) {
        const startedAt = finite(job.startedAt)
        let lastActivityAt: number | null = null
        try {
          const st = statSync(host.transcriptPathFor(cwd, sessionId))
          if (st.isFile()) lastActivityAt = st.mtimeMs
        } catch {
          lastActivityAt = null
        }
        rec = host.upsertSession(sessionId, {
          workFolder: cwd,
          startedIn: 'tty',
          condition: 'over',
          recentTime: lastActivityAt ?? startedAt ?? Date.now(),
          madeTime: startedAt ?? Date.now(),
        })
      }
      const name = nonEmpty(job.name)
      if (name && rec.heading === NEW_SESSION) {
        const heading = host.trimText(name, LONGEST_NAME)
        if (heading) rec = host.upsertSession(sessionId, { heading })
      }

      // 6. Died.
      const end = listed === 'working' || listed === 'blocked' ? null : host.jobEnd(jobId)
      const dead = listed === 'failed' || end?.state === 'failed'
      const reason = dead ? (end?.reason ?? null) : null
      seen.push({ job: jobId, sessionId, state: dead ? 'failed' : listed, reason, respawning: end?.respawning ?? false })
      const was = died.get(sessionId)
      if (dead !== !!was || (dead && was && was.reason !== reason)) {
        if (dead) died.set(sessionId, { reason })
        else died.delete(sessionId)
        host.resend(sessionId)
      }

      // 7. With a process: the registry's poll decides.
      rec = host.getSession(sessionId) ?? rec
      if (typeof rec.pid === 'number') continue

      // 8. Without.
      let state: ChatState
      if (waitsForNothing) state = 'resting'
      else if (listed === 'blocked') state = 'your_turn'
      else if (listed === 'working') state = 'launching'
      else state = 'resting'
      let question: string | null = null
      if (state === 'your_turn' && needs !== null && !(isDialogNeeds(needs) && rec.tty)) question = needs
      if (rec.condition !== state || (rec.inquiry ?? null) !== question) {
        host.upsertSession(sessionId, { condition: state, busyWith: question, inquiry: question })
      }
    }

    // Jobs the list didn't name.
    for (const id of [...jobOf.keys()]) {
      if (named.has(id)) continue
      const at = noted.get(id)
      if (at !== undefined && Date.now() - at < NOTED_GRACE_MS) continue
      forgetJob(id)
      const rec = host.getSession(id)
      if (!rec || typeof rec.pid === 'number' || rec.condition === 'over') continue
      if (host.hasTranscript(rec) || host.managed(id)) host.upsertSession(id, { condition: 'over', busyWith: null })
      else forgetSession(id)
    }

    // The deaths, said once.
    for (const d of host.seeJobs(seen)) {
      host.log('claude agents job died:', d.job, d.reason ?? '(no reason given)')
      host.broadcast({ topic: 'job.died', chatRef: d.sessionId, chore: d.job, cause: d.reason, moment: d.at })
    }

    // Its pull requests waiting for review.
    updateReviews()
  }

  // ── The process registry ───────────────────────────────────────────────

  function pollRegistry(): void {
    const agentsOn = host.claudeAgentsOn()
    const live = new Set<string>()
    let installed: { v: string | null } | null = null
    const installedVersion = (): string | null => {
      if (!installed) installed = { v: host.installedClaudeVersion() }
      return installed.v
    }
    jobProcStatus.clear()

    for (const e of readEntries()) {
      const id = e.sessionId
      // 1. A job's process counts only when the list named its session.
      const jobProc = agentsOn && e.kind === 'bg' && typeof e.jobId === 'string' && e.jobId.length > 0 && listState.has(id)
      // 2. Passed over.
      if (e.kind !== 'interactive' && !jobProc) continue
      if (host.isSdk(id)) continue
      if (host.headlessRun(id, e.entrypoint)) continue
      if (host.isHiddenCwd(e.cwd)) continue
      if (host.fromBeforeBoot(e.startedAt)) continue
      if (!host.processAlive(e.pid)) continue
      if (oldProcess(id, e.pid)) continue
      const replaced = host.replacedOf(id)
      if (replaced) {
        if (host.stoppedProcess(replaced, e.pid, e.startedAt)) continue
        host.bringBack(id)
      }
      const removal = host.removalOf(id)
      if (removal) {
        const working = e.status === 'busy' || e.status === 'waiting'
        if (host.stoppedProcess(removal, e.pid, e.startedAt) && !(removal.open && working)) continue
        host.clearRemoval(id)
      }

      // 3. Live.
      live.add(id)
      if (jobProc) {
        const job = e.jobId as string
        handleClear(job, id)
        jobOf.set(id, job)
        jobProcStatus.set(id, typeof e.status === 'string' ? e.status : null)
      }

      // 4. Its record.
      const stamp = finite(e.statusUpdatedAt) ?? finite(e.updatedAt)
      let rec: ChatRecord =
        host.getSession(id) ?? host.upsertSession(id, { workFolder: e.cwd, startedIn: 'tty', recentTime: stamp ?? Date.now() })

      // 5. Its pid, directly; foreign terminal noted.
      rec.pid = e.pid
      const wasForeign = foreign.get(id) ?? false
      const isForeign = host.inForeignTerminal(rec)
      foreign.set(id, isForeign)
      host.noteProcess(id, e.startedAt)
      host.ensureParsed(rec)
      rec = host.getSession(id) ?? rec

      // 6. Its state.
      const pending = host.hasPending(id)
      const dialog = rec.dialog?.permission != null
      let state: ChatState
      if (pending || dialog) state = 'your_turn'
      else if (e.status === 'busy' && !(mainIsIdle(id) && host.backgroundRunning(id))) state = 'busy'
      else if (e.status === 'waiting' || (jobProc && listState.get(id) === 'blocked')) state = 'your_turn'
      else state = 'resting'

      // 7. Its question.
      const question =
        jobProc && state === 'your_turn' && !pending && !dialog && e.status !== 'waiting' ? questionOf(id) : null

      // 8. The patch.
      const patch: Record<string, unknown> = { pid: e.pid, inquiry: question }
      if (question) patch.busyWith = question
      if (jobProc) {
        patch.engineOutdated = typeof e.version === 'string' ? host.outdatedClaude(e.version, installedVersion()) : undefined
      }
      if (state !== rec.condition) {
        patch.condition = state
        const own = finite(rec.recentTime)
        const at = stamp ?? own
        if (at !== null) patch.recentTime = own === null ? at : Math.max(own, at)
      }
      if (state === 'busy' && !rec.roundLaunchTime) {
        const s = finite(e.statusUpdatedAt)
        if (s !== null && s > 0 && s <= Date.now()) patch.roundLaunchTime = s
      }
      if (state === 'resting') patch.busyWith = null
      const name = nonEmpty(e.name)
      if (name && rec.heading === NEW_SESSION) patch.heading = name
      host.upsertSession(id, patch)

      // 9. The foreign terminal changed: the pid alone doesn't show.
      if (isForeign !== wasForeign) host.resend(id)
    }

    // Records whose process went away.
    for (const rec of host.listSessionRecs()) {
      const id = rec.ref
      if (live.has(id)) continue
      const pid = rec.pid
      if (typeof pid !== 'number') continue
      if (host.isSdk(id)) continue
      if (oldProcess(id, pid)) continue
      if (rec.condition === 'over') {
        if (!host.processAlive(pid)) rec.pid = null
        continue
      }
      host.upsertSession(id, { condition: 'over', busyWith: null, pid: null, engineOutdated: undefined })
      foreign.delete(id)
      if (!host.processAlive(pid)) {
        mainStop.delete(id)
        host.endSessionAgents(id)
      }
    }

    // The sessions open now.
    const open = host
      .listSessionRecs()
      .filter((r) => r.condition !== 'over' && !host.isSdk(r.ref) && r.engine !== 'codex')
      .map((r) => r.ref)
    for (const id of host.noteOpen(open)) {
      if (host.getSession(id)) host.upsertSession(id, {})
    }

    // Pull requests waiting for review: put on the jobs' sessions, taken off every other record.
    const reviewed = updateReviews()
    for (const rec of host.listSessionRecs()) {
      if (rec.reviewPrCount !== undefined && !reviewed.has(rec.ref)) host.upsertSession(rec.ref, { reviewPrCount: undefined })
    }
  }

  // ── The Registry ───────────────────────────────────────────────────────

  return {
    pollRegistry,
    applyAgentList,

    agentJobOf(id) {
      return jobOf.get(id) ?? null
    },

    sessionOfAgentJob(job) {
      for (const e of readEntries()) {
        if (e.kind === 'bg' && e.jobId === job) return e.sessionId
      }
      return null
    },

    agentJobState(job) {
      const f = stateFile(job)
      if (!f) return null
      return { state: nonEmpty(f.state), sessionId: nonEmpty(f.sessionId) }
    },

    noteAgentJob(id, job) {
      jobOf.set(id, job)
      listState.set(id, 'working')
      noted.set(id, Date.now())
    },

    agentStopped(id) {
      const s = listState.get(id)
      return s === 'stopped' || s === 'done' || s === 'failed'
    },

    jobDied(id) {
      const d = died.get(id)
      return d ? { reason: d.reason } : null
    },

    forgetSession,

    removeFromHome(id, pid, open = false) {
      host.dbg('session', 'removed', { session: id })
      host.setRemoval(id, pid, Date.now(), open)
      host.resolveSession(id, false, 'removed')
      host.forgetSessionAllowed(id)
      mainStop.delete(id)
      host.endSessionAgents(id)
      forgetJob(id)
      host.forgetBlocked(id)
      host.runsAgain(id)
      host.upsertSession(id, {
        condition: 'over',
        busyWith: null,
        inquiry: null,
        pid: null,
        pausedAway: false,
        engineOutdated: undefined,
        heldUp: null,
        reviewPrCount: undefined,
      })
    },

    replaceSession(id, by, pid) {
      host.carryAllowed(id, by)
      jobOf.delete(id)
      listState.delete(id)
      died.delete(id)
      noted.delete(id)
      host.forgetBlocked(id)
      mainStop.delete(id)
      foreign.delete(id)
      host.setReplaced(id, by, pid)
      host.removeRecord(id, by)
    },

    markRestarting(id, pid, ms) {
      restarts.set(id, { pid: typeof pid === 'number' ? pid : null, until: Date.now() + ms })
    },

    clearRestarting(id) {
      restarts.delete(id)
    },

    isRestarting,

    mainStopped(id) {
      mainStop.set(id, Date.now())
    },

    mainActive(id, at = Date.now()) {
      const stop = mainStop.get(id)
      if (stop !== undefined && at > stop) mainStop.delete(id)
    },

    mainEnded(id) {
      mainStop.delete(id)
    },

    mainIsIdle,
  }
}
