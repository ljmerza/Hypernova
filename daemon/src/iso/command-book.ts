// The isolated sessions the server's own command started (`hypernova isolated run`; docs/PROTOCOL.md, "From the server's
// command"): which container each ran in, until when, and how it ended. It's what says whose a session is: `watch`, `tell`
// and `stop` take only an id in this book, and steer it only while its own container runs (iso/command.ts). Written by
// iso/sessions.ts as a container with a time limit is bound and ends, so nothing else puts a session in it.
import { join } from 'node:path'
import { loadJson, storeJson } from '../util.ts'
import { ISO_DIR } from './paths.ts'

export const COMMAND_FILE: string = join(ISO_DIR, 'command.json')
/** How many runs are kept. */
const KEPT = 50

/** The end of a container: when, why, and how much of the server's copy of each transcript was its (file → bytes). [left]: the container's name when Docker couldn't be seen to have removed it. */
export type CommandEnd = { time: number; cause: string; copied: Record<string, number>; left?: string }
/** One container the command started. [ids]: its session first, then any its own Claude Code went on to (a /clear). */
export type CommandRun = { run: string; ids: string[]; cwd: string; reads: string[]; startedTime: number; endBy: number; ended: CommandEnd | null }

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
  return all.filter((r) => !(r.ended && drop > 0 && drop--))
}
const save = (): void => storeJson(COMMAND_FILE, runs(), 0o600)

/** The run the command started that [id] is a session of, if it is one. */
export const commandRunOf = (id: string): CommandRun | null => runs().find((r) => r.ids.includes(id)) ?? null
/** The runs with no end on record, oldest first. */
export const openCommandRuns = (): CommandRun[] => runs().filter((r) => !r.ended)

/** Session [id] runs in the command's container [o.run]. */
export function noteCommandSession(id: string, o: Omit<CommandRun, 'ids' | 'ended'>): void {
  const known = runs().find((r) => r.run === o.run)
  if (known?.ids.includes(id)) return
  if (known) known.ids.push(id)
  else book = keep([...runs(), { ...o, ids: [id], ended: null }])
  save()
}

/** Container [run] has ended; the first end stands. */
export function noteCommandEnd(run: string, end: CommandEnd): void {
  const r = runs().find((x) => x.run === run)
  if (!r || r.ended) return
  r.ended = end
  save()
}
