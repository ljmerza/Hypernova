// Where a session's agents keep their files. Pure functions over the file system;
// nothing here ever looks outside the subagents folder it is given.
import * as fs from 'node:fs'
import * as path from 'node:path'

const WORKER_ID = /^a[0-9a-f]{16}$/
const PIPELINE_REF = /^wf_[0-9a-f-]{1,40}$/
const PLAIN_REF = /^[A-Za-z0-9_-]{1,64}$/

/** `a` and exactly 16 lower-case hex digits. */
export function isAgentId(v: unknown): boolean {
  return typeof v === 'string' && WORKER_ID.test(v)
}

/** `wf_` and 1 to 40 characters of lower-case hex or `-`. */
export function isRunId(v: unknown): boolean {
  return typeof v === 'string' && PIPELINE_REF.test(v)
}

/** 1 to 64 ASCII letters, digits, `_` or `-`. */
export function isSafeId(v: unknown): boolean {
  return typeof v === 'string' && PLAIN_REF.test(v)
}

/** The session's subagents folder, beside its main transcript. */
export function subagentsFolder(transcriptPath: string, sessionId: string): string {
  const dir = path.dirname(transcriptPath)
  const base = path.basename(transcriptPath)
  let stem = sessionId
  if (base.endsWith('.jsonl')) {
    const s = base.slice(0, -'.jsonl'.length)
    if (s !== '') stem = s
  }
  return path.join(dir, stem, 'subagents')
}

/** The folder of run summaries: `workflows` beside the subagents folder. */
export function runSummariesFolder(transcriptPath: string, sessionId: string): string {
  return path.join(path.dirname(subagentsFolder(transcriptPath, sessionId)), 'workflows')
}

const DEEPEST = 5
const MAX_FOLDERS = 200

/** A name is only ever one plain path component: nothing that could lead elsewhere. */
function isPlainName(name: string): boolean {
  return typeof name === 'string' && name !== '' && name !== '.' && name !== '..' &&
    !name.includes('/') && !name.includes('\\') && !name.includes('\0')
}

/** Something exists at `p`, following links (a dangling link doesn't exist). */
function exists(p: string): boolean {
  try {
    return fs.statSync(p, { throwIfNoEntry: false }) !== undefined
  } catch {
    return false
  }
}

function list(dir: string): fs.Dirent[] | null {
  try {
    const entries = fs.readdirSync(dir, { withFileTypes: true })
    entries.sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0))
    return entries
  } catch {
    return null
  }
}

/**
 * A file named `name` in a subagents folder: directly in it, then in a run's folder
 * under `workflows/`, then breadth first through plain folders up to 5 levels down
 * (at most 200 folders entered, links never followed nor matched).
 */
export function findIn(folder: string, name: string): string | null {
  if (typeof folder !== 'string' || folder === '' || !isPlainName(name)) return null

  // 1. Directly in the folder.
  const direct = path.join(folder, name)
  if (exists(direct)) return direct

  // 2. In a run's folder.
  const runs = list(path.join(folder, 'workflows'))
  if (runs) {
    for (const e of runs) {
      if (!isRunId(e.name)) continue
      const p = path.join(folder, 'workflows', e.name, name)
      if (exists(p)) return p
    }
  }

  // 3. Breadth first, plain folders and plain files only.
  const queue: { dir: string; depth: number }[] = [{ dir: folder, depth: 0 }]
  let entered = 0
  for (let i = 0; i < queue.length; i++) {
    const { dir, depth } = queue[i]!
    const entries = list(dir)
    if (!entries) continue
    for (const e of entries) {
      if (e.name === name && e.isFile()) return path.join(dir, e.name)
    }
    if (depth >= DEEPEST) continue
    for (const e of entries) {
      if (!e.isDirectory()) continue // a Dirent is lstat-like: a link is never a directory here
      if (entered >= MAX_FOLDERS) break
      entered++
      queue.push({ dir: path.join(dir, e.name), depth: depth + 1 })
    }
  }
  return null
}

/** An agent's conversation file, or null; never a path from anything but an agent id. */
export function agentFileIn(folder: string, agentId: string, runId: string | null): string | null {
  if (!isAgentId(agentId)) return null
  const name = `agent-${agentId}.jsonl`
  if (isRunId(runId)) return path.join(folder, 'workflows', runId as string, name)
  return findIn(folder, name)
}

/** An agent's `.meta.json`, and the run whose folder it sits directly in. */
export function metaFileIn(folder: string, agentId: string): { path: string; runId: string | null } | null {
  if (!isAgentId(agentId)) return null
  const found = findIn(folder, `agent-${agentId}.meta.json`)
  if (found === null) return null
  const parent = path.dirname(found)
  const run = path.basename(parent)
  const runId = isRunId(run) && path.dirname(parent) === path.join(folder, 'workflows') ? run : null
  return { path: found, runId }
}
