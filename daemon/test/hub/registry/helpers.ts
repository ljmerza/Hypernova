// A stand-in host that records what it's asked, and a temporary Claude folder written as Claude Code writes it.

import { mkdtempSync, mkdirSync, rmSync, writeFileSync, utimesSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { spawn, type ChildProcess } from 'node:child_process'
import type { JobDeath, JobSeen, ChatRecord, RegistryHost, RemovalMark, ReplacedMark } from '../../../src/hub/registry/contract.ts'

export type Recorded = { fn: string; args: unknown[] }

export type FakeOptions = {
  sdk?: Set<string>
  hiddenCwds?: Set<string>
  managed?: Set<string>
  transcripts?: Set<string>
  pending?: Set<string>
  background?: Set<string>
  agentsOn?: boolean
  signedOut?: boolean
  installed?: string | null
  beforeBoot?: (startedAt: unknown) => boolean
  jobEnds?: Map<string, { state: string; reason: string | null; respawning: boolean }>
  cleared?: Set<string> // "from>to"
  noteOpenReturns?: string[]
  /** Change 3: what `reviewOf` answers, by the state file's `job` field (default 0); a function may throw. */
  reviews?: Map<string, unknown | (() => unknown)>
}

export type ReviewCall = { state: Record<string, unknown>; status: string | null }

/** Change 5: one `headlessRun` call's two arguments. */
export type HeadlessCall = { id: string; entrypoint: unknown }

export type Double = RegistryHost & {
  dir: string
  recs: Map<string, ChatRecord>
  calls: Recorded[]
  alive: Set<number>
  removals: Map<string, RemovalMark>
  replaced: Map<string, ReplacedMark & { by: string }>
  opts: Required<Omit<FakeOptions, 'beforeBoot' | 'reviews'>> & { beforeBoot: (s: unknown) => boolean }
  lastSeen: Map<string, string>
  reviewCalls: ReviewCall[]
  /** Change 5: every `headlessRun` call, kept apart from `calls`. */
  headlessCalls: HeadlessCall[]
  /** Change 5: what `headlessRun` answers (default false); a test may set it at any time. */
  headlessRule: (id: string, entrypoint: unknown) => boolean
  called(fn: string): Recorded[]
  upserts(id?: string): Record<string, unknown>[]
  clearCalls(): void
  cleanup(): void
  writeEntry(pid: number, entry: Record<string, unknown>): void
  writeRaw(name: string, text: string): void
  removeEntry(pid: number): void
  writeJobState(job: string, state: Record<string, unknown> | string): void
  writeTranscript(cwd: string, id: string, mtimeMs: number): void
  addRec(id: string, fields?: Partial<ChatRecord>): ChatRecord
}

export function makeFake(o: FakeOptions = {}): Double {
  const dir = mkdtempSync(join(tmpdir(), 'registry-test-'))
  mkdirSync(join(dir, 'sessions'), { recursive: true })
  mkdirSync(join(dir, 'jobs'), { recursive: true })
  const recs = new Map<string, ChatRecord>()
  const calls: Recorded[] = []
  const alive = new Set<number>([process.pid])
  const removals = new Map<string, RemovalMark>()
  const replaced = new Map<string, ReplacedMark & { by: string }>()
  const lastSeen = new Map<string, string>() // job → "alive" | "failed" | other
  const reviewCalls: ReviewCall[] = []
  const reviews = o.reviews ?? new Map<string, unknown>()
  const headlessCalls: HeadlessCall[] = []
  const opts = {
    sdk: o.sdk ?? new Set<string>(),
    hiddenCwds: o.hiddenCwds ?? new Set<string>(),
    managed: o.managed ?? new Set<string>(),
    transcripts: o.transcripts ?? new Set<string>(),
    pending: o.pending ?? new Set<string>(),
    background: o.background ?? new Set<string>(),
    agentsOn: o.agentsOn ?? true,
    signedOut: o.signedOut ?? false,
    installed: o.installed === undefined ? '2.0.0' : o.installed,
    beforeBoot: o.beforeBoot ?? ((_s: unknown) => false),
    jobEnds: o.jobEnds ?? new Map(),
    cleared: o.cleared ?? new Set<string>(),
    noteOpenReturns: o.noteOpenReturns ?? [],
  }
  const rec = (fn: string, ...args: unknown[]) => {
    calls.push({ fn, args })
  }

  const fake: Double = {
    dir,
    recs,
    calls,
    alive,
    removals,
    replaced,
    opts,
    lastSeen,
    reviewCalls,
    headlessCalls,
    headlessRule: () => false,
    called: (fn) => calls.filter((c) => c.fn === fn),
    upserts: (id) =>
      calls.filter((c) => c.fn === 'upsertSession' && (id === undefined || c.args[0] === id)).map((c) => c.args[1] as Record<string, unknown>),
    clearCalls: () => {
      calls.length = 0
    },
    cleanup: () => rmSync(dir, { recursive: true, force: true }),
    writeEntry(pid, entry) {
      writeFileSync(join(dir, 'sessions', `${pid}.json`), JSON.stringify({ pid, ...entry }))
    },
    writeRaw(name, text) {
      writeFileSync(join(dir, 'sessions', name), text)
    },
    removeEntry(pid) {
      rmSync(join(dir, 'sessions', `${pid}.json`), { force: true })
    },
    writeJobState(job, state) {
      mkdirSync(join(dir, 'jobs', job), { recursive: true })
      writeFileSync(join(dir, 'jobs', job, 'state.json'), typeof state === 'string' ? state : JSON.stringify(state))
    },
    writeTranscript(cwd, id, mtimeMs) {
      const p = fake.transcriptPathFor(cwd, id)
      mkdirSync(join(p, '..'), { recursive: true })
      writeFileSync(p, '{}\n')
      utimesSync(p, mtimeMs / 1000, mtimeMs / 1000)
    },
    addRec(id, fields = {}) {
      const r: ChatRecord = {
        ref: id,
        heading: 'New session',
        workFolder: '/w',
        startedIn: 'tty',
        condition: 'resting',
        busyWith: null,
        recentTime: 1000,
        tty: null,
        dialog: null,
        pid: null,
        ...fields,
      }
      recs.set(id, r)
      return r
    },

    // ── Records
    getSession: (id) => recs.get(id),
    listSessionRecs: () => [...recs.values()],
    upsertSession(id, patch) {
      rec('upsertSession', id, { ...patch })
      let r = recs.get(id)
      if (!r) r = fake.addRec(id, { recentTime: Date.now() })
      Object.assign(r, patch)
      return r
    },
    resend: (id) => rec('resend', id),
    removeRecord(id, by) {
      rec('removeRecord', id, by)
      return recs.delete(id)
    },
    inForeignTerminal: (r) => typeof r.pid === 'number' && !r.tty && r.foreignOk === true,
    // ── Transcripts
    ensureParsed: (r) => rec('ensureParsed', r.ref),
    hasTranscript: (r) => opts.transcripts.has(r.ref),
    carryClearedTitle: (from, to) => rec('carryClearedTitle', from, to),
    // ── Approvals
    hasPending: (id) => opts.pending.has(id),
    resolveSession: (id, mainOnly, why) => rec('resolveSession', id, mainOnly, why),
    forgetSessionAllowed: (id) => rec('forgetSessionAllowed', id),
    carryAllowed: (from, to) => rec('carryAllowed', from, to),
    // ── Agents
    backgroundRunning: (id) => opts.background.has(id),
    endSessionAgents: (id) => rec('endSessionAgents', id),
    noteProcess: (id, s) => rec('noteProcess', id, s),
    // ── The rest
    isSdk: (id) => opts.sdk.has(id),
    headlessRun(id, entrypoint) {
      headlessCalls.push({ id, entrypoint })
      return fake.headlessRule(id, entrypoint)
    },
    managed: (id) => (opts.managed.has(id) ? {} : undefined),
    claudeAgentsOn: () => opts.agentsOn,
    removalOf: (id) => removals.get(id) ?? null,
    setRemoval(id, pid, at, open) {
      rec('setRemoval', id, pid, at, open)
      removals.set(id, open ? { at, pid, open: true } : { at, pid })
    },
    clearRemoval(id) {
      rec('clearRemoval', id)
      removals.delete(id)
    },
    replacedOf: (id) => replaced.get(id) ?? null,
    setReplaced(id, by, pid) {
      rec('setReplaced', id, by, pid)
      replaced.set(id, { at: Date.now(), pid, by })
    },
    bringBack(id) {
      rec('bringBack', id)
      replaced.delete(id)
    },
    stoppedProcess(mark, pid, startedAt) {
      if (pid === mark.pid) return true
      return typeof startedAt === 'number' && startedAt > 0 && startedAt <= mark.at
    },
    fromBeforeBoot: (s) => opts.beforeBoot(s),
    noteOpen(ids) {
      rec('noteOpen', ids)
      return opts.noteOpenReturns
    },
    runsAgain: (id) => rec('runsAgain', id),
    isHiddenCwd: (cwd) => !!cwd && opts.hiddenCwds.has(cwd),
    signedOut: () => opts.signedOut,
    jobEnd: (job) => {
      rec('jobEnd', job)
      return opts.jobEnds.get(job) ?? null
    },
    seeJobs(jobs: JobSeen[]): JobDeath[] {
      rec('seeJobs', jobs)
      const deaths: JobDeath[] = []
      for (const j of jobs) {
        const before = lastSeen.get(j.job)
        if (j.state === 'failed' && before !== 'failed') deaths.push({ job: j.job, sessionId: j.sessionId, reason: j.reason, at: 4242 })
        lastSeen.set(j.job, j.state)
      }
      return deaths
    },
    linkCleared: (from, to) => opts.cleared.has(`${from}>${to}`),
    moveHeld: (from, to) => rec('moveHeld', from, to),
    forgetBlocked: (id) => rec('forgetBlocked', id),
    outdatedClaude(runs, installed) {
      rec('outdatedClaude', runs, installed)
      return typeof runs === 'string' && installed && runs !== installed ? { runs, installed } : undefined
    },
    installedClaudeVersion() {
      rec('installedClaudeVersion')
      return opts.installed
    },
    reviewOf(state, status) {
      reviewCalls.push({ state, status })
      const key = typeof state.job === 'string' ? state.job : ''
      const a = reviews.has(key) ? reviews.get(key) : 0
      return (typeof a === 'function' ? (a as () => unknown)() : a) as number
    },
    claudeDir: () => dir,
    transcriptPathFor: (cwd, id) => join(dir, 'projects', cwd.replace(/[^A-Za-z0-9]/g, '-'), `${id}.jsonl`),
    trimText(s, max) {
      if (s == null) return null
      const t = s.trim()
      if (!t) return null
      return t.length > max ? t.slice(0, max - 1) + '…' : t
    },
    processAlive: (pid) => alive.has(pid),
    broadcast: (msg) => rec('broadcast', msg),
    dbg: (area, event, fields) => rec('dbg', area, event, fields),
    log: (...parts) => rec('log', ...parts),
  }
  return fake
}

/** The pid of a child of ours that already exited: a dead process. */
export async function deadPid(): Promise<number> {
  const child = spawn(process.execPath, ['-e', ''], { stdio: 'ignore' })
  const pid = child.pid
  if (typeof pid !== 'number') throw new Error('no pid')
  await new Promise<void>((resolve) => child.once('exit', () => resolve()))
  return pid
}

/** A child of ours that stays alive until the test ends it: a second live process. */
export async function liveChild(): Promise<{ pid: number; child: ChildProcess; end: () => Promise<void> }> {
  const child = spawn(process.execPath, ['-e', 'setTimeout(() => {}, 60000)'], { stdio: 'ignore' })
  const pid = child.pid
  if (typeof pid !== 'number') throw new Error('no pid')
  const exited = new Promise<void>((resolve) => child.once('exit', () => resolve()))
  return {
    pid,
    child,
    end: async () => {
      if (child.exitCode === null && child.signalCode === null) child.kill()
      await exited
    },
  }
}

/** A registry entry as Claude Code writes it. */
export function entry(sessionId: string, fields: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    sessionId,
    cwd: '/w',
    kind: 'interactive',
    status: 'idle',
    statusUpdatedAt: 5000,
    updatedAt: 5100,
    startedAt: 4000,
    version: '2.0.0',
    ...fields,
  }
}
