// Review and bring back for an isolated session's copy (docs/PROTOCOL.md, "Review and bring back"; docs/SECURITY-MODEL.md, risk 30):
// what the copy has that its start didn't (its commits since the start and its uncommitted changes, file by file, with counts), which of
// those files must not change (the project's `.nebrio/protected`, read as it was at the start, and the files that make the owner's tools
// run something), and the two ways of bringing the work back into the real folder: its commits cherry-picked onto the branch the real
// folder is on, or made a new branch there. The server does all the git; nothing is ever pushed.
// Git runs as in "What changed": for a copy a running session can write, inside that session's container (changes/ gets the place from
// iso/sessions.ts); else here, with no hook, no external diff or text conversion and every filter, diff and merge driver the folder's
// configuration names emptied. In the real folder it runs here, with the same.
import { existsSync, lstatSync, mkdirSync, readlinkSync, realpathSync } from 'node:fs'
import { join, sep } from 'node:path'
import { emptiedDrivers } from '../changes/changes.ts'
import { runGit, type GitResult } from '../changes/git.ts'
import { Refusal } from '../http/kit.ts'
import { isSecretFile } from '../secretfiles.ts'
import { runsOnItsOwn } from './endcheck.ts'
import { checkFolder, type FolderContext } from './folders.ts'
import { keepFolder, type GitStart } from './keep.ts'
import { KEPT_DIR } from './paths.ts'

/** The file of a project that lists what an isolated session's work must not change: one glob per line. */
export const PROTECTED_FILE = '.nebrio/protected'
/** The same file's name before the app was called Nebrio: one a project has still counts. */
export const OLD_PROTECTED_FILE = '.hypernova/protected'

const GIT_MS = 60_000
const LIST_MAX = 8 * 1024 * 1024
/** The most of one file's diff, as in "What changed". */
export const DIFF_MAX = 256 * 1024
const FILES_MAX = 500
const COMMITS_MAX = 100
const NEW_COUNTED = 200
const PROTECTED_MAX = 64 * 1024
const PATTERNS_MAX = 500
const EMPTY_TREE = '4b825dc642cb6eb9a060e54bf8d69288fbee4904'
const SHA = /^[0-9a-f]{40}([0-9a-f]{24})?$/
const FLAGS = ['--no-color', '--no-ext-diff', '--no-textconv', '--no-renames']

export type ReviewFile = { location: string; standing: 'M' | 'A' | 'D'; newFile: boolean; plusLines: number | null; minusLines: number | null; nonText: boolean }
export type Flag = { location: string; why: 'protected' | 'runs' }
export type Review = {
  /** False when the copy isn't a git repository of its own; [cannot] says why nothing else is there. */
  isRepo: boolean
  cannot?: string
  folder: string
  branch: string | null
  /** The copy's commit now, and the one it started from, each as its first 12 letters; [since] is null when the server has no record of the start. */
  head: string | null
  since: string | null
  commits: { id: string; subject: string }[]
  moreCommits: number
  hasMerges: boolean
  committed: ReviewFile[]
  uncommitted: ReviewFile[]
  flagged: Flag[]
  /** The list of protected paths the start had, as how many globs; null when it had none. */
  protectedGlobs: number | null
  /** Files of credentials: counted, never listed. */
  notShown: number
  beyondShown: boolean
  plusTotal: number
  minusTotal: number
  /** A folder the server suggests for bringing the work back to, when it knows one (the session that started this one ran in it). */
  real: string | null
}

type Where = { dir: string; place: { program: string; args: string[] } | null; drivers: string[] }
const ok = (r: GitResult): boolean => r.started && r.code === 0 && !r.limited && !r.timedOut
const text = (r: GitResult): string => r.out.toString('utf8')
const real = (p: string): string | null => {
  try {
    return realpathSync(p)
  } catch {
    return null
  }
}

/** One git in [w]: bounded in time and output, no pager and no prompt, literal pathspecs. */
function git(w: Where, args: readonly string[], o: { maxBytes?: number; env?: Record<string, string>; globals?: readonly string[] } = {}): Promise<GitResult> {
  return runGit(w.dir, args, {
    timeoutMs: GIT_MS, maxBytes: o.maxBytes ?? LIST_MAX, place: w.place,
    globals: [...w.drivers, '-c', 'diff.relative=false', '-c', 'log.showSignature=false', '-c', 'commit.gpgsign=false', ...(o.globals ?? [])],
    env: { GIT_LITERAL_PATHSPECS: '1', ...o.env },
  })
}

/** Where git runs for [folder]: in its running session's container if one can write it, else here with its drivers emptied; null when they can't be emptied. */
async function whereFor(folder: string, place: Where['place']): Promise<Where | null> {
  if (place) return { dir: folder, place, drivers: [] }
  const drivers = await emptiedDrivers(folder)
  return drivers === null ? null : { dir: folder, place: null, drivers }
}

/** Whether git, run in [w], says its folder is the top of its own repository. */
async function isTop(w: Where): Promise<boolean | null> {
  const top = await git(w, ['rev-parse', '--show-toplevel'], { maxBytes: 4096 })
  if (!top.started || top.timedOut) return null
  if (top.code !== 0) return false
  const a = real(text(top).trim())
  return a !== null && a === real(w.dir)
}

const headOf = async (w: Where, rev = 'HEAD'): Promise<string | null> => {
  const r = await git(w, ['rev-parse', '--verify', '-q', `${rev}^{commit}`], { maxBytes: 256 })
  return ok(r) && SHA.test(text(r).trim()) ? text(r).trim() : null
}

// ── The protected paths ─────────────────────────────────────────────────────────────────────────

/** One line of the protected file as a matcher, or null for a blank line or a comment. A name with no slash matches at any depth; a leading `/` anchors it at the top; a trailing `/` is a folder and what's in it; `*` and `?` stay in one name, `**` crosses folders. */
export function globOf(line: string): RegExp | null {
  let g = line.trim()
  if (g === '' || g.startsWith('#') || g.length > 300) return null
  const isFolder = g.endsWith('/')
  if (isFolder) g = g.slice(0, -1)
  const anchored = g.startsWith('/')
  if (anchored) g = g.slice(1)
  if (g === '') return null
  let re = ''
  for (let i = 0; i < g.length; i++) {
    const c = g[i]
    if (c === '*') {
      if (g[i + 1] === '*') {
        i++
        if (g[i + 1] === '/') {
          i++
          re += '(?:.*/)?'
        } else re += '.*'
      } else re += '[^/]*'
    } else if (c === '?') re += '[^/]'
    else re += c.replace(/[.+^${}()|[\]\\]/g, '\\$&')
  }
  return new RegExp(`${anchored || g.includes('/') ? '^' : '(?:^|.*/)'}${re}${isFolder ? '/.*' : '(?:/.*)?'}$`)
}

/** The matchers of the protected file's text. */
export const globsOf = (body: string): RegExp[] => body.split('\n').slice(0, PATTERNS_MAX).map(globOf).filter((r): r is RegExp => r !== null)

/** The files of [locations] to flag: those the globs match, the protected file itself, and those that make the owner's tools run something. */
export function flagsOf(locations: readonly string[], globs: readonly RegExp[]): Flag[] {
  const out: Flag[] = []
  for (const location of locations) {
    if (location === PROTECTED_FILE || location === OLD_PROTECTED_FILE || globs.some((g) => g.test(location))) out.push({ location, why: 'protected' })
    else if (runsOnItsOwn(location)) out.push({ location, why: 'runs' })
  }
  return out
}

// ── Reading the copy ────────────────────────────────────────────────────────────────────────────

type Listed = { files: ReviewFile[]; secrets: number; beyond: boolean }

/** The files [diffArgs] lists (changed, added, removed; with counts), without those that hold credentials. */
async function listed(w: Where, diffArgs: readonly string[]): Promise<Listed | null> {
  const names = await git(w, ['diff', ...diffArgs, '--name-status', '-z', ...FLAGS, '--'])
  const numbers = await git(w, ['diff', ...diffArgs, '--numstat', '-z', ...FLAGS, '--'])
  if (!ok(names) || !ok(numbers)) return null
  const parts = text(names).split('\0')
  const counts = new Map<string, [number | null, number | null]>()
  for (const r of text(numbers).split('\0')) {
    const m = /^(-|\d+)\t(-|\d+)\t([\s\S]*)$/.exec(r)
    if (m) counts.set(m[3], [m[1] === '-' ? null : Number(m[1]), m[2] === '-' ? null : Number(m[2])])
  }
  const out: Listed = { files: [], secrets: 0, beyond: false }
  for (let i = 0; i + 1 < parts.length; i += 2) {
    const letter = parts[i]
    const location = parts[i + 1]
    if (isSecret(w.dir, location)) {
      out.secrets++
      continue
    }
    if (out.files.length >= FILES_MAX) {
      out.beyond = true
      continue
    }
    const [plus, minus] = counts.get(location) ?? [null, null]
    out.files.push({ location, standing: letter === 'A' ? 'A' : letter === 'D' ? 'D' : 'M', newFile: false, plusLines: plus, minusLines: minus, nonText: plus === null && minus === null })
  }
  return out
}

const isSecret = (folder: string, rel: string): boolean => {
  try {
    return isSecretFile(join(folder, rel))
  } catch {
    return true
  }
}

/** The files of the folder git doesn't know yet and doesn't ignore, with their counts (each only a few, as in the patch). */
async function freshFiles(w: Where): Promise<Listed | null> {
  const others = await git(w, ['ls-files', '--others', '--exclude-standard', '-z'])
  if (!ok(others)) return null
  const out: Listed = { files: [], secrets: 0, beyond: false }
  for (const name of text(others).split('\0').filter((n) => n !== '')) {
    if (isSecret(w.dir, name)) {
      out.secrets++
      continue
    }
    if (out.files.length >= FILES_MAX) {
      out.beyond = true
      continue
    }
    let plus: number | null = null
    let nonText = false
    let isFile = false
    try {
      isFile = lstatSync(join(w.dir, name)).isFile()
    } catch {}
    if (isFile && out.files.length < NEW_COUNTED) {
      const n = await git(w, ['diff', '--no-index', '--numstat', ...FLAGS, '--', '/dev/null', name], { maxBytes: 4096 })
      const m = /^(-|\d+)\t(-|\d+)\t/.exec(text(n))
      if (m) {
        plus = m[1] === '-' ? null : Number(m[1])
        nonText = m[1] === '-'
      }
    }
    out.files.push({ location: name, standing: 'A', newFile: true, plusLines: plus, minusLines: plus === null ? null : 0, nonText })
  }
  return out
}

/** What the start's own `.nebrio/protected` said: its globs, null when the start had none or none is known. */
async function protectedAt(w: Where, base: string | null): Promise<RegExp[] | null> {
  if (base === null || !SHA.test(base)) return null
  // Both names count, together: a project's list from before the app was called Nebrio goes on protecting what it names.
  let globs: RegExp[] | null = null
  for (const file of [PROTECTED_FILE, OLD_PROTECTED_FILE]) {
    const r = await git(w, ['show', `${base}:${file}`], { maxBytes: PROTECTED_MAX })
    if (ok(r)) globs = [...(globs ?? []), ...globsOf(text(r))]
  }
  return globs
}

const short = (id: string): string => id.slice(0, 12)

/** What a session's own copy can be asked for: its folder, where it started, and the git place of its folder. */
export type Copy = { folder: string; start: GitStart | undefined; place: Where['place']; suggest?: (start: GitStart | undefined) => Promise<string | null> }

/** The commit the copy's work is counted from: its start, the empty tree for a start with no commit, null where there's no record. */
const baseOf = (start: GitStart | undefined): string | null => (start === undefined ? null : start.head ?? EMPTY_TREE)

function none(c: Copy, why: string): Review {
  return {
    isRepo: false, cannot: why, folder: c.folder, branch: null, head: null, since: null, commits: [], moreCommits: 0, hasMerges: false, committed: [], uncommitted: [],
    flagged: [], protectedGlobs: null, notShown: 0, beyondShown: false, plusTotal: 0, minusTotal: 0, real: null,
  }
}

/** The review of [c]: never throws; what couldn't be read says why in [Review.cannot]. */
export async function reviewCopy(c: Copy): Promise<Review> {
  try {
    const w = await whereFor(c.folder, c.place)
    if (!w) return none(c, 'its git settings can’t be made safe to read')
    const top = await isTop(w)
    if (top === null) return none(c, 'git couldn’t be run on it')
    if (!top) return none(c, 'it isn’t a git repository of its own')
    const head = await headOf(w)
    const base = baseOf(c.start)
    const branchR = await git(w, ['symbolic-ref', '-q', '--short', 'HEAD'], { maxBytes: 1024 })
    const r: Review = { ...none(c, ''), isRepo: true, branch: ok(branchR) ? text(branchR).trim() : null, head: head && short(head), since: c.start?.head ? short(c.start.head) : null }
    delete r.cannot

    // Its commits since the start.
    let committed: Listed | null = { files: [], secrets: 0, beyond: false }
    if (base !== null && head !== null) {
      const range = c.start!.head === null ? [head] : [`${c.start!.head}..${head}`]
      const log = await git(w, ['log', '--no-color', '--format=%H%x1f%s', '-n', `${COMMITS_MAX + 1}`, ...range, '--'])
      if (ok(log)) {
        const all = text(log).split('\n').filter((l) => l !== '').map((l) => ({ id: short(l.split('\x1f')[0]), subject: l.split('\x1f').slice(1).join('\x1f') }))
        r.commits = all.slice(0, COMMITS_MAX)
        if (all.length > COMMITS_MAX) {
          const n = await git(w, ['rev-list', '--count', ...range, '--'], { maxBytes: 64 })
          r.moreCommits = ok(n) ? Math.max(1, Number(text(n).trim()) - COMMITS_MAX) : 1
        }
        const merges = await git(w, ['rev-list', '--merges', '--count', ...range, '--'], { maxBytes: 64 })
        r.hasMerges = ok(merges) && Number(text(merges).trim()) > 0
      } else return none(c, 'git couldn’t list its commits')
      committed = await listed(w, [base, head])
      if (!committed) return none(c, 'git couldn’t list what it committed')
    }

    // What it hasn't committed: files git knows, then new ones.
    const tracked = await listed(w, [head ?? EMPTY_TREE])
    const fresh = await freshFiles(w)
    if (!tracked || !fresh) return none(c, 'git couldn’t list what it changed')
    r.committed = committed.files
    r.uncommitted = [...tracked.files, ...fresh.files]
    r.notShown = committed.secrets + tracked.secrets + fresh.secrets
    r.beyondShown = committed.beyond || tracked.beyond || fresh.beyond
    for (const f of [...r.committed, ...r.uncommitted]) {
      r.plusTotal += f.plusLines ?? 0
      r.minusTotal += f.minusLines ?? 0
    }
    const globs = await protectedAt(w, base)
    r.protectedGlobs = globs === null ? null : globs.length
    r.flagged = flagsOf([...new Set([...r.committed, ...r.uncommitted].map((f) => f.location))], globs ?? [])
    r.real = (await c.suggest?.(c.start)) ?? null
    return r
  } catch {
    return none(c, 'it couldn’t be read')
  }
}

/** [folder], when it is the top of a git repository that has the commit the copy started from (so it can be the project the copy was made from); else null. */
export async function projectOf(folder: string, start: GitStart | undefined): Promise<string | null> {
  try {
    if (!real(folder)) return null
    const w = await whereFor(folder, null)
    if (!w || (await isTop(w)) !== true) return null
    if (start?.head && (await headOf(w, start.head)) === null) return null
    return real(folder)
  } catch {
    return null
  }
}

/** Which part of the copy a file's diff is of: what it committed since its start, or what it hasn't committed. */
export type Part = 'committed' | 'uncommitted'

/** One file of [c]'s review as a diff: only a file the review lists, never one that holds credentials. */
export async function diffCopy(c: Copy, part: Part, location: string): Promise<{ location: string; patch: string; cutShort: boolean; nonText: boolean }> {
  const review = await reviewCopy(c)
  const file = (part === 'committed' ? review.committed : review.uncommitted).find((f) => f.location === location)
  if (!review.isRepo || !file) throw new Refusal(404, 'nothing_changed', 'That file has no changes in the copy.')
  const w = (await whereFor(c.folder, c.place))!
  const flags = [...FLAGS, '-U3']
  let out: Buffer
  let limited = false
  if (part === 'committed') {
    const head = await headOf(w)
    const base = baseOf(c.start)!
    const r = await git(w, ['diff', base, head!, ...flags, '--', location], { maxBytes: DIFF_MAX + 1 })
    out = r.out
    limited = r.limited
    if (!r.started || (r.code !== 0 && !r.limited)) throw new Refusal(500, 'git_broke', 'Could not read the changes.')
  } else if (file.newFile) {
    let st
    try {
      st = lstatSync(join(c.folder, location))
    } catch {
      throw new Refusal(404, 'nothing_changed', 'That file has no changes in the copy.')
    }
    if (st.isSymbolicLink()) {
      // Never read through a link: what git would show, the link's own text.
      const target = readLinkText(join(c.folder, location))
      out = Buffer.from(`diff --git a/${location} b/${location}\nnew file mode 120000\n--- /dev/null\n+++ b/${location}\n@@ -0,0 +1 @@\n+${target}\n\\ No newline at end of file\n`, 'utf8')
    } else if (!st.isFile()) out = Buffer.alloc(0)
    else {
      const r = await git(w, ['diff', '--no-index', ...flags, '--', '/dev/null', location], { maxBytes: DIFF_MAX + 1 })
      if (!r.started || (r.code !== 0 && r.code !== 1 && !r.limited)) throw new Refusal(500, 'git_broke', 'Could not read the changes.')
      out = r.out
      limited = r.limited
    }
  } else {
    const head = await headOf(w)
    const r = await git(w, ['diff', head ?? EMPTY_TREE, ...flags, '--', location], { maxBytes: DIFF_MAX + 1 })
    if (!r.started || (r.code !== 0 && !r.limited)) throw new Refusal(500, 'git_broke', 'Could not read the changes.')
    out = r.out
    limited = r.limited
  }
  const cut = limited || out.length > DIFF_MAX
  const body = cut ? out.subarray(0, DIFF_MAX) : out
  // A file's own words are the session's: whatever of them isn't text stays out.
  return { location, patch: file.nonText ? '' : body.toString('utf8'), cutShort: cut, nonText: file.nonText }
}

function readLinkText(path: string): string {
  try {
    return readlinkSync(path)
  } catch {
    return ''
  }
}

/** The uncommitted work as a patch file of the server's (`git apply` takes it on the copy's last commit); never applied anywhere. */
export async function patchCopy(c: Copy, id: string): Promise<{ path: string | null; files: number; notInPatch: string[]; isCut: boolean }> {
  const dir = join(KEPT_DIR, `review-${id}`)
  mkdirSync(dir, { recursive: true, mode: 0o700 })
  const k = await keepFolder(c.folder, c.start, dir, 'uncommitted.patch')
  if (k.cannot) throw new Refusal(409, 'patch_refused', `The copy’s changes can’t be put in a patch: ${k.cannot}.`)
  return { path: k.patch, files: k.uncommitted, notInPatch: k.notInPatch, isCut: k.isCut === true }
}

// ── Bringing it back ────────────────────────────────────────────────────────────────────────────

export type Bring = { how: 'apply' | 'branch'; folder: string; branch: string; head: string; isSure: boolean }

function refuse(status: number, code: string, why: string, extra?: Record<string, unknown>): never {
  throw new Refusal(status, code, why, extra)
}

let bringing = false

/** The files [list] names, as a sentence part: at most five. */
const some = (list: readonly string[]): string => `${list.slice(0, 5).join(', ')}${list.length > 5 ? `, and ${list.length - 5} more` : ''}`

/** The git directory's own marks of an operation that is half done. */
const HALF_DONE = ['CHERRY_PICK_HEAD', 'MERGE_HEAD', 'REVERT_HEAD', 'REBASE_HEAD', 'rebase-merge', 'rebase-apply']

/**
 * Brings the copy's commits since its start into the real folder [b.folder]: onto the branch it is on (`apply`, each commit cherry-picked,
 * all or none) or as the new branch [b.branch] (`branch`, not checked out). Everything is checked first and refused with the reason; without
 * [Bring.isSure] the last answer is 403 `confirm_needed`, which names the folder, the branch and the number of commits. Never pushes. The real
 * folder's files are touched only by `apply`, and only the ones the commits change.
 */
export async function bringBack(c: Copy, ctx: FolderContext, b: Bring): Promise<{ how: string; folder: string; branch: string; head: string; count: number }> {
  if (bringing) refuse(409, 'bring_back_busy', 'Another bring back is going on. Try again in a moment.')
  bringing = true
  try {
    return await bringOnce(c, ctx, b)
  } finally {
    bringing = false
  }
}

async function bringOnce(c: Copy, ctx: FolderContext, b: Bring): Promise<{ how: string; folder: string; branch: string; head: string; count: number }> {
  if (b.how !== 'apply' && b.how !== 'branch') refuse(400, 'bring_back_wrong', 'Bring back is either apply or branch.')
  // The copy: the commits it made since its start, as it is now.
  const cw = await whereFor(c.folder, c.place)
  if (!cw) return refuse(409, 'bring_back_unreadable', 'The copy’s git settings can’t be made safe to read.')
  if ((await isTop(cw)) !== true) refuse(409, 'bring_back_unreadable', 'The copy isn’t a git repository of its own.')
  if (c.start === undefined) refuse(409, 'bring_back_unknown_start', 'The server has no record of where this copy started, so it can’t tell which commits are its work.')
  const start = c.start
  const head = await headOf(cw)
  if (head === null) refuse(409, 'bring_back_nothing', 'The copy has no commits.')
  if (typeof b.head !== 'string' || !/^[0-9a-f]{12,64}$/.test(b.head) || !head!.startsWith(b.head)) refuse(409, 'bring_back_moved', 'The copy has changed since it was reviewed. Review it again.')
  const range = start.head === null ? [head!] : [`${start.head}..${head}`]
  const listed_ = await git(cw, ['rev-list', '--reverse', ...range, '--'])
  const shas = ok(listed_) ? text(listed_).split('\n').filter((s) => SHA.test(s)) : []
  if (shas.length === 0) refuse(409, 'bring_back_nothing', 'The copy has no commits since its start. Its uncommitted changes can be saved as a patch.')
  const merges = await git(cw, ['rev-list', '--merges', '--count', ...range, '--'], { maxBytes: 64 })
  if (b.how === 'apply' && ok(merges) && Number(text(merges).trim()) > 0) refuse(409, 'bring_back_merges', 'The copy’s work has merge commits, which can’t be applied one by one. Bring it back as a new branch.')

  // The real folder.
  if (typeof b.folder !== 'string') refuse(400, 'bring_back_wrong', 'Bring back needs the real folder.')
  const verdict = checkFolder(b.folder, true, ctx)
  if (!verdict.ok) return refuse(400, 'bring_back_folder_refused', `${b.folder} can’t be written by bring back: ${verdict.reason.replace(/_/g, ' ')}.`, { location: b.folder, obstacle: verdict.reason })
  const folder = verdict.real
  if (folder === real(c.folder) || folder.startsWith(real(c.folder) + sep)) refuse(400, 'bring_back_folder_refused', 'That is the copy itself. Name the real folder.')
  const rw = await whereFor(folder, null)
  if (!rw) return refuse(409, 'bring_back_unreadable', `${folder}’s git settings can’t be made safe to run git in.`)
  if ((await isTop(rw)) !== true) refuse(409, 'bring_back_not_its_project', `${folder} isn’t the top of a git repository.`)
  if (start.head !== null && (await headOf(rw, start.head)) === null) {
    refuse(409, 'bring_back_not_its_project', `${folder} doesn’t have the commit the copy started from, so it isn’t the project the copy was made from.`)
  }
  const gitDir = await git(rw, ['rev-parse', '--absolute-git-dir'], { maxBytes: 4096 })
  const gd = ok(gitDir) ? text(gitDir).trim() : ''
  if (gd === '' || HALF_DONE.some((n) => existsSync(join(gd, n)))) refuse(409, 'bring_back_busy_folder', `${folder} is in the middle of a merge, rebase or cherry-pick. Finish or abort it first.`)
  const current = await git(rw, ['symbolic-ref', '-q', '--short', 'HEAD'], { maxBytes: 1024 })
  let branch = b.branch
  if (b.how === 'apply') {
    if (!ok(current)) refuse(409, 'bring_back_detached', `${folder} isn’t on a branch (its HEAD is detached), so there is no branch to apply the commits onto.`)
    branch = text(current).trim()
    const staged = await git(rw, ['diff', '--cached', '--name-only', '-z', '--no-renames'])
    const stagedNames = ok(staged) ? text(staged).split('\0').filter((n) => n !== '') : null
    if (stagedNames === null) refuse(409, 'bring_back_unreadable', `Git couldn’t say what is staged in ${folder}.`)
    if (stagedNames!.length > 0) refuse(409, 'bring_back_dirty', `${folder} has staged changes (${some(stagedNames!)}). Commit or unstage them first.`, { files: stagedNames!.slice(0, 50) })
    // Uncommitted changes in the files the commits change.
    const touched = await git(cw, ['diff', '--name-only', '-z', ...FLAGS, start.head ?? EMPTY_TREE, head!, '--'])
    const status = await git(rw, ['status', '--porcelain=v1', '-z', '--untracked-files=all', '--no-renames'])
    if (!ok(touched) || !ok(status)) refuse(409, 'bring_back_unreadable', `Git couldn’t say what has changed in ${folder}.`)
    const mine = new Set(text(touched).split('\0').filter((n) => n !== ''))
    const dirty = text(status).split('\0').filter((r) => r.length > 3).map((r) => r.slice(3)).filter((p) => mine.has(p))
    if (dirty.length > 0) refuse(409, 'bring_back_dirty', `${folder} has uncommitted changes in files the copy’s work changes (${some(dirty)}). Commit or put them away first.`, { files: dirty.slice(0, 50) })
  } else {
    if (typeof b.branch !== 'string' || b.branch === '' || b.branch.length > 200 || b.branch.startsWith('-')) refuse(400, 'bring_back_wrong', 'Bring back as a branch needs a name for it.')
    const valid = await git(rw, ['check-ref-format', '--branch', b.branch], { maxBytes: 256 })
    if (!ok(valid) || /^(HEAD|@)$/.test(b.branch)) refuse(400, 'bring_back_wrong', `${b.branch} isn’t a name a branch can have.`)
    const have = await git(rw, ['rev-parse', '--verify', '-q', `refs/heads/${b.branch}`], { maxBytes: 256 })
    if (ok(have)) refuse(409, 'bring_back_branch_exists', `${folder} already has a branch called ${b.branch}. Choose another name.`)
  }

  const count = shas.length
  if (!b.isSure) {
    const commits = `${count} commit${count === 1 ? '' : 's'}`
    const words = b.how === 'apply'
      ? `Applies the copy’s ${commits} onto ${branch} in ${folder}, as new commits there. Nothing is pushed.`
      : `Makes the branch ${branch} in ${folder} from the copy’s ${commits}. It isn’t checked out, and nothing is pushed.`
    throw new Refusal(403, 'confirm_needed', words, { how: b.how, folder, branch, commits: count })
  }

  // Doing it. The copy's commits come into the real folder's own store first, under a name of ours that goes again.
  const ref = `refs/nebrio/incoming-${process.pid}`
  const fetched = await git(rw, ['fetch', '--no-tags', '--no-write-fetch-head', '--quiet', c.folder, `+HEAD:${b.how === 'branch' ? `refs/heads/${branch}` : ref}`], { globals: ['-c', 'transfer.fsckObjects=true'] })
  if (!ok(fetched)) refuse(500, 'bring_back_failed', 'Git couldn’t fetch the copy’s commits into the real folder. Nothing was changed.')
  const got = await headOf(rw, b.how === 'branch' ? `refs/heads/${branch}` : ref)
  if (got !== head) {
    await git(rw, b.how === 'branch' ? ['branch', '-D', branch] : ['update-ref', '-d', ref], { maxBytes: 256 })
    refuse(409, 'bring_back_moved', 'The copy changed while it was being fetched. Review it again.')
  }
  if (b.how === 'branch') return { how: 'branch', folder, branch, head: short(head!), count }

  const before = await headOf(rw)
  const picked = await git(rw, ['cherry-pick', ...shas], { maxBytes: 64 * 1024 })
  if (!ok(picked)) {
    const conflicts = await git(rw, ['diff', '--name-only', '--diff-filter=U', '-z'], { maxBytes: 64 * 1024 })
    const files = ok(conflicts) ? text(conflicts).split('\0').filter((n) => n !== '') : []
    await git(rw, ['cherry-pick', '--abort'], { maxBytes: 4096 })
    await git(rw, ['update-ref', '-d', ref], { maxBytes: 256 })
    if ((await headOf(rw)) !== before) refuse(500, 'bring_back_failed', `Applying the copy’s commits failed and ${folder} couldn’t be put back as it was. Look at it with git status.`)
    if (files.length > 0) refuse(409, 'bring_back_conflicts', `The copy’s work doesn’t apply cleanly to ${branch} in ${folder}: ${some(files)} conflict${files.length === 1 ? 's' : ''}. Nothing was changed.`, { files: files.slice(0, 50) })
    refuse(409, 'bring_back_failed', `Git stopped applying the copy’s commits without a conflict (perhaps ${folder} already has one of them, or has no name and email set for commits). Nothing was changed.`)
  }
  await git(rw, ['update-ref', '-d', ref], { maxBytes: 256 })
  const after = await headOf(rw)
  const made = await git(rw, ['rev-list', '--count', `${before}..${after}`], { maxBytes: 64 })
  if (after === null || after === before || !ok(made) || Number(text(made).trim()) !== count) {
    refuse(500, 'bring_back_failed', `Git said it applied the commits, but ${folder} doesn’t show ${count} new commit${count === 1 ? '' : 's'}. Look at it with git log.`)
  }
  return { how: 'apply', folder, branch, head: short(after!), count }
}
