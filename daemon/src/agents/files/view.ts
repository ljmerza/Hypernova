// One agent's transcript for a phone: find the file, follow it incrementally,
// keep a few readings, answer the recent window or what changed since a cursor.
import * as fs from 'node:fs'
import * as path from 'node:path'
import { randomBytes } from 'node:crypto'
import type { WorkerPosts, AgentView, Post, TranscriptSlice, ViewHost } from './contract.ts'
import { agentFileIn, isAgentId, subagentsFolder } from './where.ts'

const MB = 1024 * 1024
const STARTING_MS = 2 * 60 * 1000
const RETAIN_MS = 10 * 60 * 1000
const MAX_READINGS = 8
const DEFAULT_LIMIT = 200
const CURSOR = /^([0-9a-f]{8})\.([0-9]{1,15})$/

/** Knobs for tests only; the server calls `openAgentView(host)`. */
export type ViewOptions = {
  pieceBytes?: number    // bytes per read piece (8 MB)
  requestBytes?: number  // new bytes read per request at most (512 MB)
}

type Followed = {
  file: string              // the real path this reading follows
  reading: TranscriptSlice
  generation: string
  offset: number            // bytes of the file consumed (complete lines and the carried tail)
  carry: Buffer[]           // bytes of a last line still waiting for its newline
  stamp: number             // the latest stamp given
  stamps: Map<string, number>
  asked: number             // host.now() of the last request
}

type Resolved = { file: string; realFolder: string; dev: number; ino: number }

function newGeneration(old?: string): string {
  for (;;) {
    const g = randomBytes(4).toString('hex')
    if (g !== old) return g
  }
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

/** Ids a line's content can change in place, by the rules of the stamps. */
function contentIds(line: unknown): string[] {
  if (!isObject(line)) return []
  const message = line.message
  if (!isObject(message) || !Array.isArray(message.content)) return []
  const mid = typeof message.id === 'string' ? message.id : typeof line.uuid === 'string' ? line.uuid : null
  const ids: string[] = []
  for (const block of message.content) {
    if (!isObject(block)) continue
    if (block.type === 'tool_result') {
      if (typeof block.tool_use_id === 'string') ids.push(block.tool_use_id)
    } else if (block.type === 'text') {
      if (mid !== null) ids.push(`t:${mid}`)
    } else if (block.type === 'thinking') {
      if (mid !== null) ids.push(`th:${mid}`)
    }
  }
  return ids
}

function isInside(child: string, folder: string): boolean {
  const prefix = folder.endsWith(path.sep) ? folder : folder + path.sep
  return child.length > prefix.length && child.startsWith(prefix)
}

export function openAgentView(host: ViewHost, options: ViewOptions = {}): AgentView {
  const pieceBytes = Math.max(1, Math.floor(options.pieceBytes ?? 8 * MB))
  const requestBytes = Math.max(1, Math.floor(options.requestBytes ?? 512 * MB))
  const kept = new Map<string, Followed>() // in order of last request, oldest first

  /** The checked real path of an agent's file, with what it was when checked. */
  function resolve(sessionId: string, agentId: string): Resolved | null {
    if (!isAgentId(agentId)) return null
    try {
      const transcript = host.transcriptPath(sessionId)
      if (typeof transcript !== 'string' || transcript === '') return null
      const folder = subagentsFolder(transcript, sessionId)
      const board = host.agentOnBoard(sessionId, agentId)
      const runId = board && typeof board.workflowId === 'string' ? board.workflowId : null
      const found = agentFileIn(folder, agentId, runId)
      if (found === null) return null
      const realFolder = fs.realpathSync(folder)
      const file = fs.realpathSync(found)
      if (!isInside(file, realFolder)) return null
      const st = fs.statSync(file)
      if (!st.isFile()) return null
      return { file, realFolder, dev: st.dev, ino: st.ino }
    } catch {
      return null
    }
  }

  function agentFile(sessionId: string, agentId: string): string | null {
    return resolve(sessionId, agentId)?.file ?? null
  }

  /**
   * Opens the checked file again for reading and makes sure it is still the file that was
   * checked: no link at its last step, a regular file, the same inode, and (where /proc
   * tells) still inside the subagents folder.
   */
  function openChecked(r: Resolved): number {
    const flags = fs.constants.O_RDONLY | (fs.constants.O_NOFOLLOW ?? 0) | (fs.constants.O_NONBLOCK ?? 0)
    const fd = fs.openSync(r.file, flags)
    try {
      const st = fs.fstatSync(fd)
      if (!st.isFile() || st.dev !== r.dev || st.ino !== r.ino) throw new Error('file changed while opening')
      let actual: string | null = null
      try {
        actual = fs.readlinkSync(`/proc/self/fd/${fd}`)
      } catch {
        actual = null // no /proc here: the inode check above stands
      }
      if (actual !== null && !isInside(actual, r.realFolder)) throw new Error('file left the subagents folder')
      return fd
    } catch (err) {
      fs.closeSync(fd)
      throw err
    }
  }

  function fresh(file: string, now: number, oldGeneration?: string): Followed {
    return {
      file,
      reading: host.openReader(),
      generation: newGeneration(oldGeneration),
      offset: 0,
      carry: [],
      stamp: 0,
      stamps: new Map(),
      asked: now,
    }
  }

  function restart(k: Followed): void {
    k.reading = host.openReader()
    k.generation = newGeneration(k.generation)
    k.offset = 0
    k.carry = []
    k.stamp = 0
    k.stamps = new Map()
  }

  function stampId(k: Followed, id: string): void {
    if (k.reading.byId.has(id)) k.stamps.set(id, ++k.stamp)
  }

  function readOne(k: Followed, text: string): void {
    if (text.trim() === '') return
    let value: unknown
    try {
      value = JSON.parse(text)
    } catch {
      return
    }
    const reading = k.reading
    const before = reading.events.length
    reading.changed.clear()
    try {
      host.readLine(reading, value)
    } catch (err) {
      host.log('agent transcript line skipped', k.file, err)
    }
    const ids = new Set<string>()
    for (let i = before; i < reading.events.length; i++) {
      const ev = reading.events[i]
      if (ev && typeof ev.id === 'string') ids.add(ev.id)
    }
    for (const id of contentIds(value)) ids.add(id)
    for (const id of reading.changed) ids.add(id)
    reading.changed.clear()
    for (const id of ids) stampId(k, id)
  }

  /** Feeds the complete lines in `chunk` (with what was carried); keeps the unfinished tail. */
  function feed(k: Followed, chunk: Buffer): void {
    let start = 0
    for (;;) {
      const nl = chunk.indexOf(0x0a, start)
      if (nl < 0) break
      let line = chunk.subarray(start, nl)
      if (k.carry.length > 0) {
        line = Buffer.concat([...k.carry, line])
        k.carry = []
      }
      readOne(k, line.toString('utf8'))
      start = nl + 1
    }
    if (start < chunk.length) k.carry.push(Buffer.from(chunk.subarray(start)))
  }

  /** Reads what the file gained since the last request (complete lines only). */
  function follow(k: Followed, r: Resolved): void {
    let fd: number | null = null
    try {
      fd = openChecked(r)
      const size = fs.fstatSync(fd).size
      if (size < k.offset) restart(k)
      let budget = Math.min(size - k.offset, requestBytes)
      const buf = Buffer.allocUnsafe(Math.min(pieceBytes, Math.max(budget, 1)))
      while (budget > 0) {
        const want = Math.min(budget, buf.length)
        const got = fs.readSync(fd, buf, 0, want, k.offset)
        if (got <= 0) break
        k.offset += got
        budget -= got
        feed(k, buf.subarray(0, got))
      }
    } catch (err) {
      host.log('agent transcript read failed', r.file, err)
    } finally {
      if (fd !== null) {
        try { fs.closeSync(fd) } catch { /* nothing to do */ }
      }
      k.reading.links.length = 0
      k.reading.changed.clear()
    }
  }

  function prune(now: number): void {
    for (const [key, k] of kept) {
      if (now - k.asked > RETAIN_MS) kept.delete(key)
    }
  }

  function answer(k: Followed, limit: number | undefined, after: string | null | undefined): WorkerPosts {
    const n = Math.max(1, typeof limit === 'number' && Number.isFinite(limit) ? Math.floor(limit) : DEFAULT_LIMIT)
    const events = k.reading.events
    const cursor = `${k.generation}.${k.stamp}`
    const m = typeof after === 'string' ? CURSOR.exec(after) : null
    if (m && m[1] === k.generation) {
      const since = Number(m[2])
      if (since <= k.stamp) {
        const newer: Post[] = []
        let fits = true
        for (const ev of events) {
          if ((k.stamps.get(ev.id) ?? 0) > since) {
            if (newer.length >= n) { fits = false; break }
            newer.push(ev)
          }
        }
        if (fits) return { posts: newer, pageMark: cursor, whole: false }
      }
    }
    const window = events.slice(Math.max(0, events.length - n))
    const task = events.find((ev) => ev.kind === 'user')
    if (task !== undefined && !window.includes(task)) window.unshift(task)
    return { posts: window, pageMark: cursor, whole: true }
  }

  function agentEvents(sessionId: string, agentId: string, limit: number = DEFAULT_LIMIT, after: string | null = null): WorkerPosts | null {
    if (!isAgentId(agentId)) return null
    const now = host.now()
    prune(now)
    const r = resolve(sessionId, agentId)
    if (r === null) {
      let board: ReturnType<ViewHost['agentOnBoard']> = null
      try {
        board = host.agentOnBoard(sessionId, agentId)
      } catch {
        board = null
      }
      if (board && board.status === 'running' && now - board.startedAt < STARTING_MS) {
        return { posts: [], pageMark: '', whole: true, launching: true }
      }
      return null
    }
    const key = `${sessionId}\u0000${agentId}`
    let k = kept.get(key)
    if (k === undefined || k.file !== r.file) k = fresh(r.file, now, k?.generation)
    k.asked = now
    kept.delete(key)
    kept.set(key, k)
    while (kept.size > MAX_READINGS) {
      const oldest = kept.keys().next().value as string
      kept.delete(oldest)
    }
    follow(k, r)
    return answer(k, limit, after)
  }

  return { agentFile, agentEvents, prune }
}
