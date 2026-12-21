// The isolated sessions the server's own command started (`hypernova isolated run`; docs/PROTOCOL.md, "From the server's
// command"): which container each ran in, until when, and how it ended. It's what says whose a session is: `watch`, `tell`
// and `stop` take only an id in this book, and steer it only while its own container runs (iso/command.ts). Written by
// iso/sessions.ts as a container with a time limit is bound and ends, so nothing else puts a session in it.
import { rmSync } from 'node:fs'
import { join } from 'node:path'
import { loadJson, storeJson } from '../util.ts'
import { ISO_DIR, KEPT_DIR } from './paths.ts'
import type { KeptFolder } from './keep.ts'
import type { Settled } from './notice.ts'

export const COMMAND_FILE: string = join(ISO_DIR, 'command.json')
/** How many runs are kept. */
const KEPT = 50

/**
 * The end of a container: when, why, and how much of the server's copy of each transcript was its (file → bytes). [left]: the container's
 * name when Docker couldn't be seen to have removed it. [kept]: what each writable folder had that its start didn't (iso/keep.ts).
 */
export type CommandEnd = { time: number; cause: string; copied: Record<string, number>; left?: string; kept?: KeptFolder[] }
/** One container the command started. [ids]: its session first, then any its own Claude Code went on to (a /clear). [warnedTime]: when it was told its time is nearly up. [settled]: the one-time questions of Claude Code's the server answered for it (iso/notice.ts). */
export type CommandRun = { run: string; ids: string[]; cwd: string; reads: string[]; startedTime: number; endBy: number; ended: CommandEnd | null; warnedTime?: number; settled?: Settled[] }

let book: CommandRun[] | null = null
function runs(): CommandRun[] {
  if (!book) {
    const v = loadJson<CommandRun[]>(COMMAND_FILE, [])
    book = Array.isArray(v) ? v : []
  }
  return book
}
/** The last [KEPT] runs, but never one without an end on record: with many at once, one that still runs must not be forgotten. The oldest ended ones go first. */
const keep = (all: CommandRun[]): CommandRun[] => {
  let drop = Math.max(0, all.length - Math.max(KEPT, all.filter((r) => !r.ended).length))
  // What the server kept of one that goes (its patch) goes with it.
  return all.filter((r) => {
    const goes = !!r.ended && drop > 0 && drop-- > 0
    if (goes && /^[a-z0-9]{10}$/.test(r.run)) rmSync(join(KEPT_DIR, r.run), { recursive: true, force: true })
    return !goes
  })
}
const save = (): void => storeJson(COMMAND_FILE, runs(), 0o600)

/** The run the command started that [id] is a session of, if it is one. */
export const commandRunOf = (id: string): CommandRun | null => runs().find((r) => r.ids.includes(id)) ?? null
/** The runs with no end on record, oldest first. */
export const openCommandRuns = (): CommandRun[] => runs().filter((r) => !r.ended)
/** The runs with an end on record, oldest first. */
export const endedCommandRuns = (): CommandRun[] => runs().filter((r) => r.ended)
/** When container [run] was told its time is nearly up, or null. */
export const commandWarnedTime = (run: string): number | null => runs().find((r) => r.run === run)?.warnedTime ?? null

/** Session [id] runs in the command's container [o.run]. */
export function noteCommandSession(id: string, o: Omit<CommandRun, 'ids' | 'ended'>): void {
  const known = runs().find((r) => r.run === o.run)
  if (known?.ids.includes(id)) return
  if (known) known.ids.push(id)
  else book = keep([...runs(), { ...o, ids: [id], ended: null }])
  save()
}

/** Container [run] was told, at [time], that its time is nearly up; the first time stands. */
export function noteCommandWarned(run: string, time: number): void {
  const r = runs().find((x) => x.run === run)
  if (!r || r.warnedTime !== undefined) return
  r.warnedTime = time
  save()
}

/** The most answers kept for one run: more than a run meets. */
const SETTLED_KEPT = 20

/** The server answered a one-time question of Claude Code's in container [run]. */
export function noteCommandSettled(run: string, settled: Settled): void {
  const r = runs().find((x) => x.run === run)
  if (!r) return
  r.settled = [...(r.settled ?? []), settled].slice(-SETTLED_KEPT)
  save()
}

/** Container [run] has ended; the first end stands. */
export function noteCommandEnd(run: string, end: CommandEnd): void {
  const r = runs().find((x) => x.run === run)
  if (!r || r.ended) return
  r.ended = end
  save()
}
