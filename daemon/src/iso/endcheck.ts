// The end check of an isolated session's writable folders (docs/SECURITY-MODEL.md, "Isolated sessions"). At start,
// a snapshot of the files that make the owner's own tools run something without being asked (Claude Code's project
// settings, MCP file, hooks, skills, commands and agents, git's config and hooks, editor tasks, direnv, npm's config); at the end, every one that
// changed or is new is moved to a quarantine folder outside the project and the original put back. Setuid and setgid
// bits are stripped; links leading outside, fifos, sockets and devices are reported, and so are changes to compose
// files, Dockerfiles, services, workflows and bin/*, and to CLAUDE.md files (left as the session wrote them). The
// project's own code isn't judged: running it is the owner's choice.
import { chmodSync, copyFileSync, lstatSync, mkdirSync, readdirSync, readFileSync, readlinkSync, renameSync, rmSync, symlinkSync, unlinkSync, writeFileSync, type Stats } from 'node:fs'
import { createHash } from 'node:crypto'
import { dirname, join, resolve, sep } from 'node:path'

const RUNS_ON_ITS_OWN: RegExp[] = [
  /(^|\/)\.mcp\.json$/, /(^|\/)\.envrc$/, /(^|\/)\.npmrc$/, /(^|\/)\.gitattributes$/, /(^|\/)\.gitmodules$/, /(^|\/)\.gitconfig$/,
  /(^|\/)\.claude\/settings(\.local)?\.json$/, /(^|\/)\.claude\/hooks\/.+/,
  // What Claude Code loads by itself from a project (and from a nested one it works in): skills, commands and agents.
  /(^|\/)\.claude\/(skills|commands|agents)\/.+/,
  /(^|\/)\.git\/(config|config\.worktree|info\/attributes)$/, /(^|\/)\.git\/hooks\/.+/,
  /(^|\/)\.vscode\/(tasks|settings|launch)\.json$/, /(^|\/)\.devcontainer\/.+/, /(^|\/)\.idea\/workspace\.xml$/, /(^|\/)\.idea\/runConfigurations\/.+/,
]
const WATCHED: RegExp[] = [/(^|\/)(docker-)?compose[^/]*\.ya?ml$/, /(^|\/)Dockerfile[^/]*$/, /\.service$/, /(^|\/)\.github\/workflows\/.+/, /(^|\/)bin\/[^/]+$/]
/** Claude Code's instructions, read into every later session: reported, never moved (the owner's choice, 2026-12-08). */
const CLAUDE_MD = /(^|\/)(\.claude\/)?CLAUDE(\.local)?\.md$/
const SKIP_DIRS = new Set(['node_modules', '.venv'])
const ENTRIES_MAX = 500_000
const FILE_MAX = 64 * 1024 * 1024

export const runsOnItsOwn = (rel: string): boolean => !rel.endsWith('.sample') && RUNS_ON_ITS_OWN.some((r) => r.test(rel))
const watched = (rel: string): boolean => WATCHED.some((r) => r.test(rel))

type Entry = { rel: string; st: Stats }

/** Every entry of [root] (links not followed; in .git only hooks and info; node_modules and .venv skipped). */
function walk(root: string): { entries: Entry[]; cut: boolean } {
  const entries: Entry[] = []
  const stack = ['']
  while (stack.length > 0) {
    const relDir = stack.pop()!
    let names: string[]
    try {
      names = readdirSync(join(root, relDir))
    } catch {
      continue
    }
    for (const n of names) {
      if (entries.length >= ENTRIES_MAX) return { entries, cut: true }
      const rel = relDir ? `${relDir}/${n}` : n
      let st: Stats
      try {
        st = lstatSync(join(root, rel))
      } catch {
        continue
      }
      entries.push({ rel, st })
      if (!st.isDirectory() || SKIP_DIRS.has(n)) continue
      if (/(^|\/)\.git$/.test(relDir) && n !== 'hooks' && n !== 'info') continue
      stack.push(rel)
    }
  }
  return { entries, cut: false }
}

function hashOf(path: string, st: Stats): string {
  if (st.isSymbolicLink()) return `link:${readlinkSync(path)}`
  if (!st.isFile()) return `kind:${st.mode & 0o170000}`
  if (st.size > FILE_MAX) return `big:${st.size}:${st.mtimeMs}`
  return `${st.mode & 0o7777}:${createHash('sha256').update(readFileSync(path)).digest('hex')}`
}

export type Snapshot = { folder: string; files: Record<string, string>; watched: Record<string, string>; claudeMd?: Record<string, string> }

/** Takes the snapshot of [folder] into [into] (a folder of the run's, made here). */
export function snapshot(folder: string, into: string): Snapshot {
  mkdirSync(into, { recursive: true, mode: 0o700 })
  const snap: Snapshot = { folder, files: {}, watched: {}, claudeMd: {} }
  for (const { rel, st } of walk(folder).entries) {
    if (st.isDirectory()) continue
    const path = join(folder, rel)
    if (runsOnItsOwn(rel)) {
      snap.files[rel] = hashOf(path, st)
      copyOut(path, st, join(into, 'files', rel))
    } else if (CLAUDE_MD.test(rel)) snap.claudeMd![rel] = hashOf(path, st)
    else if (watched(rel)) snap.watched[rel] = hashOf(path, st)
  }
  writeFileSync(join(into, 'snapshot.json'), JSON.stringify(snap), { mode: 0o600 })
  return snap
}

/** Copies a file or a link (as a link) to [to]. */
function copyOut(from: string, st: Stats, to: string): void {
  mkdirSync(dirname(to), { recursive: true, mode: 0o700 })
  if (st.isSymbolicLink()) symlinkSync(readlinkSync(from), to)
  else if (st.isFile()) copyFileSync(from, to)
}

/** Moves [from] to [to], across file systems too; a link moves as a link. */
function moveOut(from: string, to: string): void {
  mkdirSync(dirname(to), { recursive: true, mode: 0o700 })
  try {
    renameSync(from, to)
    return
  } catch {}
  const st = lstatSync(from)
  if (st.isDirectory()) {
    for (const n of readdirSync(from)) moveOut(join(from, n), join(to, n))
    rmSync(from, { recursive: true, force: true })
    return
  }
  copyOut(from, st, to)
  unlinkSync(from)
}

export type FolderResult = {
  path: string
  quarantined: { path: string; what: 'changed' | 'new' }[]
  restored: string[]
  stripped: string[]
  outsideLinks: string[]
  specials: string[]
  watchedChanges: { path: string; what: 'changed' | 'new' | 'removed' }[]
  /** CLAUDE.md files the session wrote, made or removed: reported only. */
  claudeMdChanges: { path: string; what: 'changed' | 'new' | 'removed' }[]
  cut: boolean
}

/** The end check of one folder against its snapshot (in [snapDir]); what's moved out goes under [quarantine]. */
export function endCheck(folder: string, snapDir: string, quarantine: string): FolderResult {
  const snap = JSON.parse(readFileSync(join(snapDir, 'snapshot.json'), 'utf8')) as Snapshot
  const out: FolderResult = { path: folder, quarantined: [], restored: [], stripped: [], outsideLinks: [], specials: [], watchedChanges: [], claudeMdChanges: [], cut: false }
  const { entries, cut } = walk(folder)
  out.cut = cut
  const now = new Set<string>()
  const watchedNow = new Map<string, string>()
  const claudeMdNow = new Map<string, string>()
  for (const { rel, st } of entries) {
    const path = join(folder, rel)
    if ((st.mode & 0o6000) !== 0 && (st.isFile() || st.isDirectory())) {
      chmodSync(path, st.mode & 0o1777)
      out.stripped.push(rel)
    }
    if (st.isSymbolicLink()) {
      const target = resolve(dirname(path), readlinkSync(path))
      if (target !== folder && !target.startsWith(folder + sep)) out.outsideLinks.push(rel)
    } else if (st.isFIFO() || st.isSocket() || st.isCharacterDevice() || st.isBlockDevice()) out.specials.push(rel)
    if (st.isDirectory()) continue
    if (runsOnItsOwn(rel)) {
      now.add(rel)
      const before = snap.files[rel]
      if (before !== undefined && before === hashOf(path, lstatSync(path))) continue
      moveOut(path, join(quarantine, rel))
      out.quarantined.push({ path: rel, what: before === undefined ? 'new' : 'changed' })
      if (before !== undefined) putBack(snapDir, rel, path)
    } else if (CLAUDE_MD.test(rel)) claudeMdNow.set(rel, hashOf(path, st))
    else if (watched(rel)) watchedNow.set(rel, hashOf(path, st))
  }
  // A file that ran on its own and is gone now is put back too: nothing of the session's choosing stays.
  for (const rel of Object.keys(snap.files)) {
    if (now.has(rel)) continue
    try {
      lstatSync(join(folder, rel))
      // Something else is there now (a folder, say): leave it and say so.
      out.quarantined.push({ path: rel, what: 'changed' })
      moveOut(join(folder, rel), join(quarantine, rel))
    } catch {}
    putBack(snapDir, rel, join(folder, rel))
    out.restored.push(rel)
  }
  out.watchedChanges = changesOf(snap.watched, watchedNow)
  out.claudeMdChanges = changesOf(snap.claudeMd ?? {}, claudeMdNow)
  return out
}

/** What changed between the hashes [before] and [now]: changed and new ones, then removed ones. */
function changesOf(before: Record<string, string>, now: Map<string, string>): { path: string; what: 'changed' | 'new' | 'removed' }[] {
  const out: { path: string; what: 'changed' | 'new' | 'removed' }[] = []
  for (const [rel, h] of now) {
    const was = before[rel]
    if (was === undefined) out.push({ path: rel, what: 'new' })
    else if (was !== h) out.push({ path: rel, what: 'changed' })
  }
  for (const rel of Object.keys(before)) if (!now.has(rel)) out.push({ path: rel, what: 'removed' })
  return out
}

function putBack(snapDir: string, rel: string, to: string): void {
  const from = join(snapDir, 'files', rel)
  let st: Stats
  try {
    st = lstatSync(from)
  } catch {
    return
  }
  mkdirSync(dirname(to), { recursive: true })
  copyOut(from, st, to)
}

/** Puts a quarantined file back into its folder (the owner's choice), over whatever is there. */
export function restoreQuarantined(quarantine: string, folder: string, rel: string): boolean {
  if (rel.split('/').some((p) => p === '..' || p === '' || p === '.')) return false
  const from = join(quarantine, rel)
  let st: Stats
  try {
    st = lstatSync(from)
  } catch {
    return false
  }
  if (!st.isFile() && !st.isSymbolicLink()) return false
  const to = join(folder, rel)
  // Never through a link on the way into the folder.
  let at = folder
  for (const part of rel.split('/').slice(0, -1)) {
    at = join(at, part)
    try {
      if (!lstatSync(at).isDirectory()) return false
    } catch {
      mkdirSync(at)
    }
  }
  rmSync(to, { force: true })
  copyOut(from, st, to)
  rmSync(from, { force: true })
  return true
}
