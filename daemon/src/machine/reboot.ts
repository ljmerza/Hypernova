// Restarts of the computer: the conversations they cut short stay on the phone's Home screen.

import { readFileSync } from 'node:fs'
import type { OpenDocument, RestartHost, Restarts } from './contract.ts'

export type { OpenDocument, RestartHost, Restarts } from './contract.ts'

/** A conversation cut short stays marked this long after the computer came back, unless it runs again first. */
export const HALTED_RETAIN_MS = 48 * 3600_000
/** Only conversations active in the 48 hours before the restart count. */
export const HALTED_RECENT_MS = 48 * 3600_000
/** Cap on how many interrupted conversations a restart marks; beyond it, those last used latest win the spots. */
export const HALTED_CAP = 10
/** A session that ended stays on the open list for a minute. */
export const OPEN_SLACK_MS = 60_000

/** A process started more than this long before the boot is from before it. */
const BEFORE_BOOT_SLACK_MS = 10_000
/** /proc/<pid>/stat counts clock ticks at this rate. */
const TICKS_PER_SECOND = 100

export function containerBootTime(
  hostBootMs: number,
  read: (f: string) => string = f => readFileSync(f, 'utf8'),
): number | null {
  let text: string
  try {
    text = read('/proc/1/stat')
  } catch {
    return null
  }
  if (typeof text !== 'string') return null
  const close = text.lastIndexOf(')')
  if (close < 0) return null
  // Fields after the command (the 2nd) start with the 3rd; the 22nd is the start time.
  const fields = text.slice(close + 1).trim().split(/\s+/)
  const raw = fields[22 - 3]
  if (raw === undefined || !/^\d+$/.test(raw)) return null
  const ticks = Number(raw)
  if (!Number.isFinite(ticks) || ticks <= 0) return null
  return Math.round(hostBootMs + (ticks * 1000) / TICKS_PER_SECOND)
}

export function stoppedEarly(
  file: OpenDocument,
  boot: number,
  lastActivity: (id: string) => number | undefined,
): Record<string, number> {
  if (file.at >= boot) return {}
  const recent: { id: string; at: number }[] = []
  for (const id of new Set(file.open)) {
    const at = lastActivity(id)
    if (typeof at !== 'number' || !Number.isFinite(at)) continue
    if (at >= boot - HALTED_RECENT_MS && at < boot) recent.push({ id, at })
  }
  recent.sort((a, b) => b.at - a.at)
  return Object.fromEntries(recent.slice(0, HALTED_CAP).map(({ id }) => [id, boot]))
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

/** The file as read: anything missing or of the wrong type reads as empty. */
function readOpenFile(path: string): { file: OpenDocument; existed: boolean } {
  const empty: OpenDocument = { at: 0, open: [], cut: {} }
  let text: string
  try {
    text = readFileSync(path, 'utf8')
  } catch (e) {
    const code = isRecord(e) ? e.code : undefined
    return { file: empty, existed: code !== 'ENOENT' && code !== 'ENOTDIR' }
  }
  let v: unknown
  try {
    v = JSON.parse(text)
  } catch {
    return { file: empty, existed: true }
  }
  if (!isRecord(v)) return { file: empty, existed: true }
  const at = typeof v.at === 'number' && Number.isFinite(v.at) ? v.at : 0
  const open = Array.isArray(v.open) ? v.open.filter((x): x is string => typeof x === 'string') : []
  const cut = isRecord(v.cut)
    ? Object.fromEntries(
        Object.entries(v.cut).filter((e): e is [string, number] => typeof e[1] === 'number' && Number.isFinite(e[1])),
      )
    : {}
  return { file: { at, open, cut }, existed: true }
}

function sameList(a: string[], b: string[]): boolean {
  return a.length === b.length && a.every((x, i) => x === b[i])
}

export function openRestarts(host: RestartHost): Restarts {
  const read = readOpenFile(host.file)
  const atOpen = read.file
  const existed = read.existed

  /** Each open session, by when it was last seen open. */
  const seen = new Map<string, number>()
  /** The marks: each session cut short, by when the computer came back. */
  let cut = new Map<string, number>(Object.entries(atOpen.cut))
  let writtenOpen: string[] = [...new Set(atOpen.open)].sort()
  let boot: number | null = null

  function bootedAt(): number {
    if (boot !== null) return boot
    const o = host.bootedAtOverride
    const n = o === undefined || o.trim() === '' ? NaN : Number(o)
    if (Number.isFinite(n) && n !== 0) boot = n
    else {
      const hostBoot = host.hostBootedAt()
      const inside = host.inContainer() ? containerBootTime(hostBoot, host.readText) : null
      boot = inside ?? hostBoot
    }
    return boot
  }

  function fromBeforeBoot(startedAt: unknown): boolean {
    return (
      typeof startedAt === 'number' &&
      Number.isFinite(startedAt) &&
      startedAt > 0 &&
      bootedAt() - startedAt > BEFORE_BOOT_SLACK_MS
    )
  }

  function openList(): string[] {
    return [...seen.keys()].sort()
  }

  function write(now: number): void {
    const open = openList()
    writtenOpen = open
    const value: OpenDocument = { at: now, open, cut: Object.fromEntries(cut) }
    try {
      host.writeJson(host.file, value)
    } catch (e) {
      host.log('open sessions not saved', e)
    }
  }

  function startAfterBoot(
    lastActivity: (id: string) => number | undefined,
    phoneSessions: () => string[] = () => [],
    now: number = Date.now(),
  ): string[] {
    const b = bootedAt()
    const file: OpenDocument = existed ? atOpen : { at: 0, open: phoneSessions(), cut: {} }
    const fresh = stoppedEarly(file, b, lastActivity)

    const merged = new Map<string, number>([...Object.entries(atOpen.cut), ...Object.entries(fresh)])
    cut = new Map()
    for (const [id, t] of merged) {
      if (now - t < HALTED_RETAIN_MS && lastActivity(id) !== undefined) cut.set(id, t)
    }

    seen.clear()
    if (existed && atOpen.at >= b) for (const id of atOpen.open) seen.set(id, now)

    write(now)

    const ids = Object.keys(fresh)
    if (ids.length > 0) {
      host.log(
        `the Mac restarted: ${ids.length} conversation(s) it cut short stay on Home`,
        ids.map(id => id.slice(0, 8)).join(' '),
      )
    }
    return ids
  }

  function noteOpen(ids: Iterable<string>, now: number = Date.now()): string[] {
    let markWent = false
    for (const id of ids) {
      seen.set(id, now)
      if (cut.delete(id)) markWent = true
    }
    for (const [id, t] of seen) if (now - t > OPEN_SLACK_MS) seen.delete(id)
    const ranOut: string[] = []
    for (const [id, t] of cut) {
      if (now - t >= HALTED_RETAIN_MS) {
        cut.delete(id)
        ranOut.push(id)
      }
    }
    if (markWent || ranOut.length > 0 || !sameList(openList(), writtenOpen)) write(now)
    return ranOut
  }

  function runsAgain(id: string): void {
    if (!cut.delete(id)) return
    write(Date.now())
  }

  function cutByRestart(id: string, now: number = Date.now()): boolean {
    const t = cut.get(id)
    return t !== undefined && now - t < HALTED_RETAIN_MS
  }

  return { bootedAt, fromBeforeBoot, startAfterBoot, noteOpen, runsAgain, cutByRestart }
}
