// The starts that wait for a place (`hypernova isolated run --queue`; docs/PROTOCOL.md, "From the server's command", "The queue"): when the
// limit of isolated sessions at once is full, a start that asked for it is kept here instead of being refused, and begins by itself,
// in the order they came, as each place frees. Kept in `<support>/iso/queue.json` (0600), so a restart finds it. What it holds is what
// a start was asked with: folder, folders to read, minutes and task. Its time limit counts from when it really starts (iso/command.ts).
// Their words are never logged.
import { join } from 'node:path'
import { Refusal } from '../http/kit.ts'
import { freshToken, loadJson, storeJson } from '../util.ts'
import { plainWords } from './command-steps.ts'
import { ISO_DIR } from './paths.ts'

export const QUEUE_FILE: string = join(ISO_DIR, 'queue.json')
/** The most that wait at once. */
export const QUEUE_MAX = 50
/** How many ended entries are kept, so `watch` of a queued one can still say what became of it. */
const ENDED_KEPT = 30
/** The most characters of a task's first line that `status` and the apps say. */
const FIRST_LINE_MAX = 120

/** One start that waits: what it was asked with, and when it was queued. */
export type Queued = { id: string; folder: string; reads: string[]; minutes: number; task: string; startedBy?: string; queuedTime: number }
/** What became of one: `started` (as session [ref]), `dropped` (why, in words) or `removed` (by its owner). */
export type QueueEnd = { id: string; folder: string; time: number; how: 'started' | 'dropped' | 'removed'; ref?: string; why?: string }
type Kept = { queue: Queued[]; ended: QueueEnd[] }

let book: Kept | null = null
function kept(): Kept {
  if (!book) {
    const v = loadJson<Partial<Kept> | null>(QUEUE_FILE, null)
    book = { queue: Array.isArray(v?.queue) ? v.queue : [], ended: Array.isArray(v?.ended) ? v.ended : [] }
  }
  return book
}
const save = (): void => storeJson(QUEUE_FILE, kept(), 0o600)

/** The waiting starts, the first to begin first. */
export const queued = (): Queued[] => kept().queue
/** [id]'s place in the queue, from 1, or null when it isn't waiting. */
export const placeOf = (id: string): number | null => {
  const i = kept().queue.findIndex((x) => x.id === id)
  return i < 0 ? null : i + 1
}
/** What became of [id], or null while it waits or when nothing is known of it. */
export const queueEnd = (id: string): QueueEnd | null => kept().ended.find((x) => x.id === id) ?? null

/** The newest [n] starts that were dropped, newest first: each with its id, folder, when and why. */
export const queueDropped = (n = 5): { id: string; folder: string; time: number; why: string }[] =>
  kept().ended.filter((x) => x.how === 'dropped').reverse().slice(0, n).map((x) => ({ id: x.id, folder: x.folder, time: x.time, why: x.why ?? '' }))

/** Puts a start at the end of the queue; refused when it is full. */
export function enqueue(o: { folder: string; reads: string[]; minutes: number; task: string; startedBy?: string }, now: number = Date.now()): Queued {
  const k = kept()
  if (k.queue.length >= QUEUE_MAX) throw new Refusal(409, 'isolated_queue_full', `${QUEUE_MAX} starts already wait in the queue. Wait for some to begin, or remove one with hypernova isolated unqueue.`)
  const x: Queued = { id: `q-${freshToken(5)}`, folder: o.folder, reads: o.reads, minutes: o.minutes, task: o.task, ...(o.startedBy ? { startedBy: o.startedBy } : {}), queuedTime: now }
  k.queue.push(x)
  save()
  return x
}

function end(x: Queued, how: QueueEnd['how'], more: { ref?: string; why?: string } = {}): void {
  const k = kept()
  k.queue = k.queue.filter((y) => y.id !== x.id)
  k.ended = [...k.ended, { id: x.id, folder: x.folder, time: Date.now(), how, ...more }].slice(-ENDED_KEPT)
  save()
}

/** The one being started now: it can't be removed any more. */
let beginning: string | null = null

/** Takes [id] out of the queue: `removed`; `starting` when it is being started this moment; `unknown` when it doesn't wait. */
export function unqueue(id: string): 'removed' | 'starting' | 'unknown' {
  const x = kept().queue.find((y) => y.id === id)
  if (!x) return 'unknown'
  if (beginning === id) return 'starting'
  end(x, 'removed')
  return 'removed'
}

/** What the queue says of itself to `status` and the apps: each start's id, folder, the first line of its task in plain words, when it was queued and its place. */
export function queueWire(known: readonly string[] = []): { id: string; folder: string; task: string; queuedTime: number; place: number }[] {
  return kept().queue.map((x, i) => ({
    id: x.id, folder: x.folder, queuedTime: x.queuedTime, place: i + 1,
    task: plainWords(x.task.split('\n').find((l) => l.trim() !== '') ?? '', { max: FIRST_LINE_MAX, known }),
  }))
}

/** What the queue needs of the rest of the server. */
export type Pump = {
  /** Why nothing may start from the command now (it was turned off), or null. */
  off: () => string | null
  /** Whether a place is free now. */
  isFree: () => boolean
  folderThere: (path: string) => boolean
  /** Starts it as `run` would, and answers its session's id; throws what a start throws. */
  begin: (x: Queued) => Promise<string>
  /** Whether [e] means the places were taken after all: the start stays queued and is tried at the next look. */
  isBusy: (e: unknown) => boolean
  log: (...parts: unknown[]) => void
}

let pumping = false
const said = (e: unknown): string => (e instanceof Refusal ? e.message : 'It could not start.')

/**
 * Begins the first waiting start while a place is free, again for each place, one at a time. One whose folder is gone, or that the
 * server refuses now, is dropped with the reason; when starting from the command is off, all of them are.
 */
export async function pumpQueue(p: Pump): Promise<void> {
  if (pumping) return
  pumping = true
  try {
    for (;;) {
      const head = kept().queue[0]
      if (!head) return
      const off = p.off()
      if (off) {
        for (const x of [...kept().queue]) end(x, 'dropped', { why: off })
        p.log('isolated queue: dropped every waiting start:', off)
        return
      }
      if (!p.isFree()) return
      if (!p.folderThere(head.folder)) {
        end(head, 'dropped', { why: `Its folder ${head.folder} is gone, so it didn’t start.` })
        p.log('isolated queue: dropped', head.id, 'its folder is gone')
        continue
      }
      beginning = head.id
      try {
        const ref = await p.begin(head)
        end(head, 'started', { ref })
        p.log('isolated queue: started', head.id, 'as', ref.slice(0, 8))
      } catch (e) {
        if (p.isBusy(e)) return
        end(head, 'dropped', { why: said(e) })
        p.log('isolated queue: dropped', head.id, e instanceof Refusal ? e.code : 'failed')
      } finally {
        beginning = null
      }
    }
  } finally {
    pumping = false
  }
}
