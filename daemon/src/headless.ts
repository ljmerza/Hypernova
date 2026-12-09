// `claude -p` and Agent SDK runs the server didn't start (docs/PROTOCOL.md, "Session menu"). Claude Code says how a
// session was started in its process registry entry and in its transcript's lines, as `entrypoint`: `cli` for a
// person's terminal, `sdk-cli` for `claude -p`, `sdk-ts` and `sdk-py` for the Agent SDK (measured on 2.1.340; older
// versions write none). Claude Code's own /resume passes the SDK ones over (resume-offer.ts), and so does every list
// here, unless the server started the session itself: its own saved record says so, never a guess from a name. An
// entry or a transcript that names no entrypoint is listed as before. The one rule, and how each place reads it:
// the registry poll hands over the entry's value, History's reading at start a transcript's path, and a hook only
// the session's id, which is looked up here (remembered, since `claude -p`'s SessionEnd comes after its entry is gone).
import { closeSync, existsSync, fstatSync, openSync, readdirSync, readFileSync, readSync } from 'node:fs'
import { join } from 'node:path'

/** `claude -p`'s entrypoint and the Agent SDK's. */
export const SDK_ENTRYPOINTS: ReadonlySet<string> = new Set(['sdk-cli', 'sdk-ts', 'sdk-py'])

/** Whether [entrypoint] is `claude -p`'s or the Agent SDK's. Anything else, or none (an older Claude Code): no. */
export function isSdkEntrypoint(entrypoint: unknown): boolean {
  return typeof entrypoint === 'string' && SDK_ENTRYPOINTS.has(entrypoint)
}

const ENTRYPOINT = /"entrypoint"\s*:\s*"((?:[^"\\]|\\.)*)"/g

/** A transcript's entrypoint as /resume reads it: the first in its head, else the last in its tail; null when neither says. */
export function entrypointIn(head: string, tail: string): string | null {
  const first = new RegExp(ENTRYPOINT.source).exec(head)
  if (first) return first[1]!
  let last: string | null = null
  for (const m of tail.matchAll(ENTRYPOINT)) last = m[1]!
  return last
}

/** How much of each end of a transcript /resume reads. */
const ENDS = 64 * 1024

/** The entrypoint the transcript at [path] says, from its first and last 64 KB; null when it says none or can't be read. */
export function transcriptEntrypoint(path: string): string | null {
  let fd: number | null = null
  try {
    fd = openSync(path, 'r')
    const opened = fd
    const { size } = fstatSync(opened)
    const read = (at: number): string => {
      const buf = Buffer.alloc(Math.max(0, Math.min(ENDS, size - at)))
      const n = readSync(opened, buf, 0, buf.length, at)
      return buf.subarray(0, n).toString('utf8')
    }
    return entrypointIn(read(0), read(Math.max(0, size - ENDS)))
  } catch {
    return null
  } finally {
    if (fd !== null) closeSync(fd)
  }
}

export type HeadlessHost = {
  /** Claude Code's folder: `sessions/` (the registry) and `projects/` (the transcripts). */
  claudeDir(): string
  /** The server started it: its own saved record, or one of its quiet one-off runs. */
  own(id: string): boolean
  /** It has a record already, so its hooks go on as they did. */
  listed(id: string): boolean
}

export type Headless = {
  /** The registry poll: the entry for [id] names [entrypoint] (as read, maybe absent). */
  fromRegistry(id: string, entrypoint: unknown): boolean
  /** History's reading at start: the transcript at [path] is [id]'s. */
  fromTranscript(id: string, path: string): boolean
  /** A hook for [id]: its registry entry, else its transcript, else what was seen of it before. */
  fromHook(id: string): boolean
}

/** How many headless runs are remembered for their late hooks; the oldest go first. */
export const REMEMBERED = 1000

export function openHeadless(host: HeadlessHost): Headless {
  // Session ids seen as headless runs the server didn't start, oldest first.
  const seen = new Set<string>()

  function remember(id: string): void {
    seen.delete(id)
    seen.add(id)
    if (seen.size > REMEMBERED) {
      const oldest = seen.values().next().value
      if (oldest !== undefined) seen.delete(oldest)
    }
  }

  function fromRegistry(id: string, entrypoint: unknown): boolean {
    // A person's claude, or an older one's entry, with this id: whatever ran under it before, it's a session now.
    if (!isSdkEntrypoint(entrypoint)) {
      seen.delete(id)
      return false
    }
    if (host.own(id)) return false
    remember(id)
    return true
  }

  function fromTranscript(id: string, path: string): boolean {
    if (host.own(id) || !isSdkEntrypoint(transcriptEntrypoint(path))) return false
    remember(id)
    return true
  }

  /** [id]'s registry entry (the first file naming it): its entrypoint as read; undefined when there's none. */
  function registryEntry(id: string): { entrypoint: unknown } | undefined {
    const dir = join(host.claudeDir(), 'sessions')
    let names: string[]
    try {
      names = readdirSync(dir)
    } catch {
      return undefined
    }
    for (const name of names.sort()) {
      if (!name.endsWith('.json')) continue
      try {
        const e: unknown = JSON.parse(readFileSync(join(dir, name), 'utf8'))
        if (e && typeof e === 'object' && (e as Record<string, unknown>).sessionId === id) return { entrypoint: (e as Record<string, unknown>).entrypoint }
      } catch {
        // Being rewritten, or not JSON: not this one.
      }
    }
    return undefined
  }

  /** [id]'s transcript under `projects/`, when there is one. */
  function transcriptOf(id: string): string | null {
    if (!/^[\w-]{1,128}$/.test(id)) return null
    const projects = join(host.claudeDir(), 'projects')
    let folders: string[]
    try {
      folders = readdirSync(projects)
    } catch {
      return null
    }
    for (const folder of folders) {
      const path = join(projects, folder, `${id}.jsonl`)
      if (existsSync(path)) return path
    }
    return null
  }

  function fromHook(id: string): boolean {
    if (host.own(id) || host.listed(id)) return false
    if (seen.has(id)) return true
    const entry = registryEntry(id)
    if (entry) return fromRegistry(id, entry.entrypoint)
    const path = transcriptOf(id)
    return path !== null && fromTranscript(id, path)
  }

  return { fromRegistry, fromTranscript, fromHook }
}
