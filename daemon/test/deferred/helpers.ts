import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { openDeferred } from '../../src/deferred/deferred.ts'
import type { NewSession, Deferred, DeferredOptions, DeferredStore, DeliverResult, SessionView } from '../../src/deferred/deferred.ts'

export const MIN = 60_000
export const HOUR = 60 * MIN
export const DAY = 24 * HOUR

export function tmpFile(): string {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'deferred-test-'))
  return path.join(dir, 'deferred.json')
}

/** Lets pending promise callbacks (deliver results) run. */
export async function settle(): Promise<void> {
  for (let i = 0; i < 5; i++) await new Promise(r => setImmediate(r))
}

type Awaiting = { id: string; sessionId: string | null; newSession: NewSession | null; text: string; resolve: (r: DeliverResult) => void }

export type Harness = {
  store: DeferredStore
  clock: { t: number }
  sessions: Map<string, SessionView>
  setSession(id: string, v: Partial<SessionView>): void
  delivered: { id: string; sessionId: string | null; newSession: NewSession | null; text: string; at: number }[]
  pending: Awaiting[]
  /** Results to return, in order; when empty, `defaultResult` is used. */
  results: (DeliverResult | 'pending' | Error)[]
  defaultResult: DeliverResult | 'pending'
  changes: Deferred[][]
  held: Deferred[]
  warnings: string[]
  timers: { at: number; ms: number; fn: () => void; cancelled: boolean }[]
  maxTimerMs(): number
  /** Moves the clock forward, firing due timers in order, and lets promises settle. */
  advance(ms: number): Promise<void>
  /** Sets the clock without firing anything (a jump). */
  jump(to: number): void
  /** The wall clock jumps by `by`; armed timers still fire after their delay (they are monotonic). */
  jumpWall(by: number): void
  fireDue(): Promise<void>
  storeFile: string
  options: DeferredOptions
  reopen(extra?: Partial<DeferredOptions>): Harness
  limitReset: { value: number | null }
  accountLimited: { value: number | null }
}

export function harness(opts: { start?: number; storeFile?: string; extra?: Partial<DeferredOptions>; clock?: { t: number }; sessions?: Map<string, SessionView> } = {}): Harness {
  const clock = opts.clock ?? { t: opts.start ?? Date.UTC(2026, 0, 5, 12, 0) }
  const sessions = opts.sessions ?? new Map<string, SessionView>()
  const storeFile = opts.storeFile ?? tmpFile()
  const limitReset = { value: null as number | null }
  const accountLimited = { value: null as number | null }
  const h = {
    clock, sessions, storeFile, limitReset, accountLimited,
    delivered: [], pending: [], results: [], defaultResult: { ok: true },
    changes: [], held: [], warnings: [], timers: [],
  } as unknown as Harness

  h.setSession = (id, v) => {
    const cur = sessions.get(id) ?? { exists: true, busy: false, needsPerson: false, limitedUntil: null }
    sessions.set(id, { ...cur, ...v })
  }
  h.maxTimerMs = () => Math.max(0, ...h.timers.map(t => t.ms))

  const options: DeferredOptions = {
    storeFile,
    now: () => clock.t,
    session: id => sessions.get(id) ?? { exists: true, busy: false, needsPerson: false, limitedUntil: null },
    nextLimitReset: () => limitReset.value,
    accountLimitedUntil: () => accountLimited.value,
    deliver: item => {
      const r = h.results.length ? h.results.shift()! : h.defaultResult
      if (r === 'pending') {
        return new Promise<DeliverResult>(resolve => h.pending.push({ ...item, resolve: res => { if (res.ok) h.delivered.push({ ...item, at: clock.t }); resolve(res) } }))
      }
      if (r instanceof Error) return Promise.reject(r)
      if (r.ok) h.delivered.push({ ...item, at: clock.t })
      return Promise.resolve(r)
    },
    onChange: list => { h.changes.push(list) },
    onHeld: item => { h.held.push(item) },
    warn: m => { h.warnings.push(m) },
    setTimer: (fn, ms) => {
      const t = { at: clock.t + ms, ms, fn, cancelled: false }
      h.timers.push(t)
      return { cancel: () => { t.cancelled = true } }
    },
    ...opts.extra,
  }
  h.options = options

  h.fireDue = async () => {
    let guard = 0
    for (;;) {
      if (++guard > 10_000) throw new Error('timers keep firing: a loop?')
      const due = h.timers.filter(t => !t.cancelled && t.at <= clock.t).sort((a, b) => a.at - b.at)[0]
      if (!due) break
      due.cancelled = true
      due.fn()
      await settle()
    }
  }
  h.advance = async (ms: number) => {
    const end = clock.t + ms
    await settle()
    let guard = 0
    for (;;) {
      if (++guard > 10_000) throw new Error('timers keep firing: a loop?')
      const next = h.timers.filter(t => !t.cancelled && t.at <= end).sort((a, b) => a.at - b.at)[0]
      if (!next) break
      clock.t = Math.max(clock.t, next.at)
      next.cancelled = true
      next.fn()
      await settle()
    }
    clock.t = end
    await settle()
  }
  h.jump = to => { clock.t = to }
  h.jumpWall = by => {
    clock.t += by
    for (const t of h.timers) t.at += by
  }
  h.reopen = extra => {
    const h2 = harness({ storeFile, clock, sessions, extra })
    h2.limitReset.value = limitReset.value
    h2.accountLimited.value = accountLimited.value
    return h2
  }
  h.store = openDeferred(options)
  return h
}

export function only(h: Harness, id: string): Deferred {
  const d = h.store.list().find(x => x.id === id)
  if (!d) throw new Error(`no item ${id}`)
  return d
}
