// What an isolated session the server's command started leaves in its folder when it ends (docs/PROTOCOL.md, "From the server's
// command", "Nothing lost at the end"): the changes it hadn't committed, as a patch the server keeps, and the commits it made since
// its start. The folder is only read, never changed or removed. Taken once the container is gone, so nothing writes while it's read.
// Git runs on this machine over files the session wrote, so as in "What changed" for any folder: no hook, no external diff, no
// filter, diff or merge driver its configuration names (changes/git.ts, changes.ts), and no file is opened that isn't a plain one.
import { closeSync, lstatSync, mkdirSync, openSync, readSync, realpathSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { emptiedDrivers } from '../changes/changes.ts'
import { runGit, type GitResult } from '../changes/git.ts'

/** Where a folder's git stood at the start: the commit its HEAD was at, null when it had none (or wasn't a repository yet). */
export type GitStart = { head: string | null }

/** What one writable folder had at the end. [cannot]: why none of it could be read, in words. [commits]: newest first; null when not known. */
export type KeptFolder = {
  location: string
  cannot?: string
  commits: { id: string; subject: string }[] | null
  /** Commits since the start beyond those listed. */
  moreCommits: number
  /** Files not committed: changed or removed ones that git knows, and new ones. */
  uncommitted: number
  /** The patch, a file of the server's; null when there was nothing to put in it. */
  patch: string | null
  /** Files that aren't in the patch, by name: binaries, big ones, and anything that isn't an ordinary file. */
  notInPatch: string[]
  isCut?: true
}

const GIT_MS = 60_000
const LIST_MAX = 8 * 1024 * 1024
/** The most of a patch, tracked and new files together. */
export const PATCH_MAX = 20 * 1024 * 1024
/** New files that go into the patch whole: a few, small, and text. */
const NEW_FILES_MAX = 200
const NEW_FILE_MAX = 1024 * 1024
const NEW_FILE_MS = 10_000
const SNIFF = 8 * 1024
const COMMITS_MAX = 100
const NAMES_MAX = 100
/** git's name for the tree with nothing in it, when the repository's own can't be asked. */
const EMPTY_TREE = '4b825dc642cb6eb9a060e54bf8d69288fbee4904'

const ok = (r: GitResult): boolean => r.started && r.code === 0 && !r.limited && !r.timedOut
const text = (r: GitResult): string => r.out.toString('utf8')
const real = (p: string): string | null => {
  try {
    return realpathSync(p)
  } catch {
    return null
  }
}

/** One git of the folder; [drivers] are the settings that empty the folder's drivers. */
function git(folder: string, drivers: readonly string[], args: readonly string[], o: { maxBytes?: number; timeoutMs?: number } = {}): Promise<GitResult> {
  return runGit(folder, args, {
    timeoutMs: o.timeoutMs ?? GIT_MS, maxBytes: o.maxBytes ?? LIST_MAX,
    globals: [...drivers, '-c', 'diff.relative=false', '-c', 'log.showSignature=false'], env: { GIT_LITERAL_PATHSPECS: '1' },
  })
}

/** Whether git, run in [folder], says it is the top of its own repository: false for a plain folder and for one inside another repository. */
async function isTopOfRepo(folder: string): Promise<boolean | null> {
  const top = await git(folder, [], ['rev-parse', '--show-toplevel'], { maxBytes: 4096 })
  if (!top.started || top.timedOut) return null
  if (top.code !== 0) return false
  const a = real(text(top).trim())
  return a !== null && a === real(folder)
}

/** Where [folder]'s git is at, before the session runs in it; null when git couldn't say. */
export async function gitStart(folder: string): Promise<GitStart | null> {
  try {
    const top = await isTopOfRepo(folder)
    if (top === null) return null
    if (!top) return { head: null }
    const head = await git(folder, [], ['rev-parse', '--verify', '-q', 'HEAD^{commit}'], { maxBytes: 256 })
    if (!head.started || head.timedOut) return null
    return { head: head.code === 0 && /^[0-9a-f]{40,64}$/.test(text(head).trim()) ? text(head).trim() : null }
  } catch {
    return null
  }
}

const nothing = (location: string, cannot: string): KeptFolder => ({ location, cannot, commits: null, moreCommits: 0, uncommitted: 0, patch: null, notInPatch: [] })

/** [patch] without the files git only says "Binary files … differ" of: with one of those in it, `git apply` takes none of the patch. */
function withoutBinary(patch: Buffer): Buffer {
  const s = patch.toString('latin1')
  const starts: number[] = s.startsWith('diff --git ') ? [0] : []
  // A line of a file's own text always starts with a space, a plus, a minus or a backslash, so this is only ever a file's start.
  for (let i = s.indexOf('\ndiff --git '); i >= 0; i = s.indexOf('\ndiff --git ', i + 1)) starts.push(i + 1)
  const kept = starts.map((from, n) => s.slice(from, n + 1 < starts.length ? starts[n + 1] : s.length)).filter((section) => !/^Binary files .* differ$/m.test(section))
  return Buffer.from(kept.join(''), 'latin1')
}

/** [patch] cut after its last whole file's section: one that was cut short would make `git apply` refuse it all. */
function wholeFiles(patch: Buffer): Buffer {
  const at = patch.toString('latin1').lastIndexOf('\ndiff --git ')
  return at < 0 ? Buffer.alloc(0) : patch.subarray(0, at + 1)
}

/** Whether the first bytes of the plain file [path] hold a NUL: git's own sign of a binary. */
function looksBinary(path: string): boolean {
  const fd = openSync(path, 'r')
  try {
    const b = Buffer.alloc(SNIFF)
    return b.subarray(0, readSync(fd, b, 0, SNIFF, 0)).includes(0)
  } finally {
    closeSync(fd)
  }
}

/**
 * What [folder] has at the end that its start didn't: its uncommitted changes written as a patch to [dir]/[file] (changed and
 * removed files git knows, and new ones that aren't ignored; a binary, a big file, a folder that is a repository of its own
 * and anything that isn't an ordinary file are named instead) and its commits since [start]. Never throws: what couldn't be
 * read says why in [cannot]. A patch applies with `git apply` in a copy of the folder at its last commit.
 */
export async function keepFolder(folder: string, start: GitStart | undefined, dir: string, file: string): Promise<KeptFolder> {
  try {
    const top = await isTopOfRepo(folder)
    if (top === null) return nothing(folder, 'git couldn’t be run on it')
    if (!top) return nothing(folder, 'it isn’t a git repository of its own')
    const drivers = await emptiedDrivers(folder)
    if (drivers === null) return nothing(folder, 'its git settings can’t be made safe to read')
    const headNow = await git(folder, drivers, ['rev-parse', '--verify', '-q', 'HEAD^{commit}'], { maxBytes: 256 })
    const head = headNow.started && headNow.code === 0 ? text(headNow).trim() : null
    let base = head
    if (base === null) {
      const empty = await git(folder, drivers, ['hash-object', '-t', 'tree', '--stdin'], { maxBytes: 256 })
      base = ok(empty) && /^[0-9a-f]{40,64}$/.test(text(empty).trim()) ? text(empty).trim() : EMPTY_TREE
    }
    const out: KeptFolder = { location: folder, commits: null, moreCommits: 0, uncommitted: 0, patch: null, notInPatch: [] }
    const named = (name: string): void => void (out.notInPatch.length < NAMES_MAX && out.notInPatch.push(name))

    // Changed and removed files git knows (staged or not), then the new ones.
    const flags = ['--no-color', '--no-ext-diff', '--no-textconv']
    const numbers = await git(folder, drivers, ['diff', base, '--numstat', '-z', ...flags, '--no-renames', '--'])
    if (!ok(numbers)) return nothing(folder, 'git couldn’t list what it changed')
    const tracked = text(numbers).split('\0').filter((r) => r !== '').map((r) => /^(-|\d+)\t(-|\d+)\t([\s\S]*)$/.exec(r)).filter((m): m is RegExpExecArray => m !== null)
    for (const m of tracked) if (m[1] === '-') named(m[3])
    // A listing of the new files that fails costs only them: what git knows is kept, and the patch says it lacks them.
    const others = await git(folder, drivers, ['ls-files', '--others', '--exclude-standard', '-z'])
    const fresh = ok(others) ? text(others).split('\0').filter((n) => n !== '') : []
    if (!ok(others)) {
      if (tracked.length === 0) return nothing(folder, 'git couldn’t list its new files')
      out.isCut = true
      named('its new files (git couldn’t list them)')
    }
    out.uncommitted = tracked.length + fresh.length

    const parts: Buffer[] = []
    let size = 0
    if (tracked.length > 0) {
      const diff = await git(folder, drivers, ['diff', base, ...flags, '--no-renames', '--'], { maxBytes: PATCH_MAX + 1 })
      if (!diff.started || diff.timedOut || (diff.code !== 0 && !diff.limited)) return nothing(folder, 'git couldn’t write what it changed')
      let patch = diff.limited ? wholeFiles(diff.out) : diff.out
      if (diff.limited) out.isCut = true
      patch = withoutBinary(patch)
      parts.push(patch)
      size += patch.length
    }
    for (const [i, name] of fresh.entries()) {
      if (i >= NEW_FILES_MAX || size > PATCH_MAX) {
        out.isCut = true
        named(name)
        continue
      }
      // Only plain files and links are given to git (a fifo would be waited on for ever), and a link is never followed.
      let plain = false
      try {
        const st = lstatSync(join(folder, name))
        plain = st.isSymbolicLink() || (st.isFile() && st.size <= NEW_FILE_MAX && !looksBinary(join(folder, name)))
      } catch {}
      const one = plain ? await git(folder, drivers, ['diff', '--no-index', ...flags, '--', '/dev/null', name], { maxBytes: 2 * NEW_FILE_MAX, timeoutMs: NEW_FILE_MS }) : null
      if (!one || !one.started || one.timedOut || one.limited || (one.code !== 0 && one.code !== 1)) {
        named(name)
        continue
      }
      parts.push(one.out)
      size += one.out.length
    }
    const patch = Buffer.concat(parts)
    if (patch.length > 0) {
      mkdirSync(dir, { recursive: true, mode: 0o700 })
      writeFileSync(join(dir, file), patch, { mode: 0o600 })
      out.patch = join(dir, file)
    }

    // Its commits since the start: from the commit its HEAD was at then, or all of them when it had none.
    if (start !== undefined) {
      if (head === null) out.commits = []
      else {
        const range = start.head === null ? [head] : [`${start.head}..${head}`]
        const log = await git(folder, drivers, ['log', '--no-color', '--format=%H%x1f%s', '-n', `${COMMITS_MAX + 1}`, ...range, '--'], { maxBytes: LIST_MAX })
        if (ok(log)) {
          const all = text(log).split('\n').filter((l) => l !== '').map((l) => ({ id: l.split('\x1f')[0], subject: l.split('\x1f').slice(1).join('\x1f') }))
          out.commits = all.slice(0, COMMITS_MAX)
          if (all.length > COMMITS_MAX) {
            const count = await git(folder, drivers, ['rev-list', '--count', ...range, '--'], { maxBytes: 64 })
            out.moreCommits = ok(count) ? Math.max(0, Number(text(count).trim()) - COMMITS_MAX) || 1 : 1
          }
        }
      }
    }
    return out
  } catch {
    return nothing(folder, 'it couldn’t be read')
  }
}

// ── In words ───────────────────────────────────────────────────────────────────────────────────

const files = (n: number): string => `${n} file${n === 1 ? '' : 's'}`

/** What [k] left and where it's kept, as one short sentence: the end of the "ended" line of `watch` and of `status`. */
function summaryOf(k: KeptFolder): string {
  if (k.cannot) return `can’t tell what it left uncommitted: ${k.cannot}`
  const left = k.uncommitted === 0 ? 'nothing uncommitted'
    : `${files(k.uncommitted)} uncommitted, ${k.patch ? `kept as ${k.patch}` : 'none of it kept as a patch'}`
  const count = k.commits === null ? -1 : k.commits.length + k.moreCommits
  const made = count < 0 ? '' : count === 0 ? '; no commits since its start' : `; ${count} commit${count === 1 ? '' : 's'} since its start`
  return `${left}${made}${k.isCut ? ' (cut: the copy has the rest)' : ''}`
}

/** [kept] as one sentence ("3 files uncommitted, kept as <path>; 2 commits since its start"); empty when there's nothing on record. */
export function keptSummary(kept: readonly KeptFolder[] | undefined): string {
  if (!kept || kept.length === 0) return ''
  return kept.map((k) => `${kept.length > 1 ? `${k.location}: ` : ''}${summaryOf(k)}`).join('; ')
}

/** The lines `watch` adds below: each commit, and the names of what the patch lacks. */
export function keptDetails(k: KeptFolder): string[] {
  const lines = (k.commits ?? []).slice(0, 10).map((c) => `${c.id.slice(0, 7)} ${c.subject}`)
  const more = (k.commits?.length ?? 0) + k.moreCommits - lines.length
  if (more > 0) lines.push(`and ${more} more commit${more === 1 ? '' : 's'}`)
  if (k.notInPatch.length > 0) lines.push(`not in the patch: ${k.notInPatch.slice(0, 10).join(', ')}${k.notInPatch.length > 10 ? `, and ${k.notInPatch.length - 10} more` : ''}`)
  return lines
}

/**
 * [kept] as the wire has it: each folder with the lines `watch` adds for it. A commit's id is its first 12 letters: the whole 40 would
 * be taken for a secret by the masking every word of a session goes through (a long run of hex), and are in the record.
 */
export const keptWire = (kept: readonly KeptFolder[] | undefined): (KeptFolder & { details: string[] })[] =>
  (kept ?? []).map((k) => ({ ...k, commits: k.commits && k.commits.map((c) => ({ ...c, id: c.id.slice(0, 12) })), details: keptDetails(k) }))
