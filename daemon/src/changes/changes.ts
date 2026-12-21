// "What changed": the files a session's folder changed since the last commit, one file's diff,
// and the branch line. Read-only: everything goes through `git` (see git.ts) and plain reads.
import { promises as fs, constants as fsc } from 'node:fs'
import path from 'node:path'
import type { ChangedDocument, Edits, ChangesHost, DocumentDiff, GitPlace } from './contract.ts'
import { runGit, type GitResult } from './git.ts'

export type { ChangedDocument as ChangedFile, Edits as Changes, ChangesHost, DocumentDiff as FileDiff, GitPlace } from './contract.ts'

export const PATCH_CAP = 256 * 1024
export const gitLineTimeout = { ms: 3000 }

export class EditsError extends Error {
  status: number
  code: string
  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'ChangeError'
    this.status = status
    this.code = code
  }
}

const BLANK_TREE = '4b825dc642cb6eb9a060e54bf8d69288fbee4904'
const GIT_TIMEOUT_MS = 15_000
const GIT_MAX_OUT = 8 * 1024 * 1024
const LINE_MAX_OUT = 16 * 1024
const LINE_KEEP_MS = 5_000
const MAX_DOCUMENTS = 300
const UNTRACKED_MAX = 1024 * 1024
const BINARY_SNIFF = 8 * 1024

const STATUS_ARGS = ['status', '--porcelain=v1', '-z', '-uall', '--no-renames', '--', '.']
const DIFF_FLAGS = ['--no-color', '--no-ext-diff', '--no-textconv']
/** A user's `diff.relative` would make diff paths relative to the folder instead of the top. */
const DIFF_GLOBALS = ['-c', 'diff.relative=false']

/** Change 5: the names of every configuration key that may name a filter, diff or merge driver. */
const DRIVER_LOOKUP = ['config', '--includes', '-z', '--name-only', '--get-regexp', '^(filter|diff|merge)\\.']
const DRIVER_LOOKUP_MAX_OUT = 64 * 1024
const MAX_DRIVERS = 64
/** What each kind of driver has that could run a command, and the value that stops it. */
const DRIVER_KEYS: Record<string, [string, string][]> = {
  filter: [['clean', ''], ['smudge', ''], ['process', ''], ['required', 'false']],
  diff: [['command', ''], ['textconv', '']],
  merge: [['driver', '']],
}

/**
 * Change 5: how every git of one listing or diff runs: where (a place, or this machine), and the settings that
 * empty the drivers the configuration names. `broken`: the host's place couldn't be told; git can't start.
 */
type Run = { place: GitPlace | null; drivers: readonly string[]; broken: boolean }

type Line = { upstream: string | null; ahead: number | null; behind: number | null; worktree: string | null }
const NO_LINE: Line = { upstream: null, ahead: null, behind: null, worktree: null }

type GitPath = { xy: string; top: string /* path from the repository's top */ }
type Listed = { rel: string; abs: string; top: string; xy: string }

function emptyChanges(): Edits {
  return {
    isRepo: false, headName: null, reach: 'whole_folder', documents: [], elsewhereCount: 0, notShown: 0, beyondShown: false,
    plusTotal: 0, minusTotal: 0, upstream: null, ahead: null, trailing: null, worktree: null, uncommitted: 0,
  }
}

const NOT_STARTED: GitResult = { started: false, code: null, out: Buffer.alloc(0), limited: false, timedOut: false }

/** Every git of a listing or diff: through its place, with its drivers emptied before the subcommand. */
function runIn(run: Run, cwd: string, args: readonly string[], opts: { timeoutMs: number; maxBytes: number; globals?: readonly string[]; env?: Record<string, string> }): Promise<GitResult> {
  if (run.broken) return Promise.resolve(NOT_STARTED)
  return runGit(cwd, args, { ...opts, globals: [...run.drivers, ...(opts.globals ?? [])], place: run.place })
}

function git(run: Run, cwd: string, args: readonly string[], extra?: { maxBytes?: number; globals?: readonly string[]; env?: Record<string, string> }): Promise<GitResult> {
  return runIn(run, cwd, args, {
    timeoutMs: GIT_TIMEOUT_MS,
    maxBytes: extra?.maxBytes ?? GIT_MAX_OUT,
    globals: extra?.globals,
    env: extra?.env,
  })
}

/**
 * Change 5: the `-c` settings that empty every driver the configuration names, asked of git in the folder once.
 * The lookup failing (no repository, no keys, a limit) means no names. Null: a name git couldn't take back in a
 * setting, or more than MAX_DRIVERS drivers; the listing or diff must fail rather than run git without them.
 */
async function driversOf(run: Run, folder: string): Promise<string[] | null> {
  const r = await runIn(run, folder, DRIVER_LOOKUP, { timeoutMs: gitLineTimeout.ms, maxBytes: DRIVER_LOOKUP_MAX_OUT })
  if (!ok(r) || r.limited || r.timedOut) return []
  const keys = r.out.toString('utf8').split('\0')
  keys.pop()
  const found = new Map<string, [string, string]>()
  for (const key of keys) {
    const first = key.indexOf('.')
    const last = key.lastIndexOf('.')
    if (first < 0 || first === last) continue // `diff.renames` and the like: no driver
    const kind = key.slice(0, first).toLowerCase()
    if (!(kind in DRIVER_KEYS)) continue
    const name = key.slice(first + 1, last)
    if (/[\n\r=]/.test(name)) return null
    found.set(`${kind}\0${name}`, [kind, name])
  }
  if (found.size > MAX_DRIVERS) return null
  const settings: string[] = []
  for (const [kind, name] of found.values()) {
    for (const [k, v] of DRIVER_KEYS[kind]!) settings.push('-c', `${kind}.${name}.${k}=${v}`)
  }
  return settings
}

/** The settings that empty every driver the folder's configuration names, for git run on this machine outside "What changed" (iso/keep.ts); null when they can't be emptied. */
export const emptiedDrivers = (folder: string): Promise<string[] | null> => driversOf({ place: null, drivers: [], broken: false }, folder)

const ok = (r: GitResult) => r.started && r.code === 0
const topLine = (r: GitResult) => r.out.toString('utf8').split('\n')[0]!.replace(/\r$/, '')
const toSlash = (p: string) => p.split(path.sep).join('/')

/** Strictly inside `root` (not `root` itself). Both absolute. */
function isInside(root: string, p: string): boolean {
  const r = path.relative(root, p)
  return r !== '' && r !== '..' && !r.startsWith('..' + path.sep) && !path.isAbsolute(r)
}

/**
 * The real path of `p`. When it doesn't exist: a dangling link is followed by its text, anything
 * else is its folder's real path plus its name. Null when it can't be told (a link loop).
 */
async function realOf(p: string, depth = 0): Promise<string | null> {
  if (depth > 40) return null
  try { return await fs.realpath(p) } catch { /* fall through */ }
  try {
    const st = await fs.lstat(p)
    if (st.isSymbolicLink()) {
      const target = await fs.readlink(p)
      return realOf(path.resolve(path.dirname(p), target), depth + 1)
    }
    // It exists but realpath failed (a loop further up, permissions): judge by its folder.
  } catch { /* gone */ }
  const dir = path.dirname(p)
  if (dir === p) return p
  const realDir = await realOf(dir, depth + 1)
  return realDir === null ? null : path.join(realDir, path.basename(p))
}

async function realFolder(cwd: string): Promise<string | null> {
  try {
    const real = await fs.realpath(cwd)
    if (!(await fs.stat(real)).isDirectory()) return null
    return real
  } catch {
    return null
  }
}

/** Entries of `git status --porcelain=v1 -z`. A cut-off last entry (output limit) is dropped. */
function readPorcelain(r: GitResult): GitPath[] {
  const text = r.out.toString('utf8')
  const tokens = text.split('\0')
  tokens.pop() // after the last NUL: empty, or a cut-off entry
  const entries: GitPath[] = []
  for (let i = 0; i < tokens.length; i++) {
    const t = tokens[i]!
    if (t.length < 4) continue
    const xy = t.slice(0, 2)
    entries.push({ xy, top: t.slice(3) })
    // With renames git adds the origin as its own entry; --no-renames means it shouldn't.
    if (xy[0] === 'R' || xy[0] === 'C' || xy[1] === 'R' || xy[1] === 'C') i++
  }
  return entries
}

type LineDelta = { add: number | null; del: number | null; binary: boolean }

/** `git diff --numstat -z`, by path from the top. */
function readNumstat(r: GitResult): Map<string, LineDelta> {
  const map = new Map<string, LineDelta>()
  const tokens = r.out.toString('utf8').split('\0')
  tokens.pop()
  for (let i = 0; i < tokens.length; i++) {
    const t = tokens[i]!.replace(/^\n/, '')
    const m = /^(-|\d+)\t(-|\d+)\t([\s\S]*)$/.exec(t)
    if (!m) continue
    let file = m[3]!
    if (file === '') { i += 2; file = tokens[i] ?? '' } // a rename: "a\td\t\0from\0to"
    if (file === '') continue
    const binary = m[1] === '-' && m[2] === '-'
    map.set(file, {
      add: m[1] === '-' ? null : Number(m[1]),
      del: m[2] === '-' ? null : Number(m[2]),
      binary,
    })
  }
  return map
}

function letterOf(xy: string): 'M' | 'A' | 'D' {
  if (xy === '??') return 'A'
  if (xy[0] === 'D' || xy[1] === 'D') return 'D'
  if (xy[0] === 'A' || xy[1] === 'A') return 'A'
  return 'M'
}

/** An untracked file's count, read without following a link and never past 1 MB. */
async function countUntracked(abs: string): Promise<LineDelta> {
  const none: LineDelta = { add: null, del: null, binary: false }
  let fh: fs.FileHandle | undefined
  try {
    const lst = await fs.lstat(abs)
    if (!lst.isFile() || lst.size > UNTRACKED_MAX) return none
    fh = await fs.open(abs, fsc.O_RDONLY | fsc.O_NOFOLLOW | fsc.O_NONBLOCK)
    const st = await fh.stat()
    if (!st.isFile() || st.size > UNTRACKED_MAX) return none
    const buf = Buffer.alloc(UNTRACKED_MAX + 1)
    let n = 0
    while (n < buf.length) {
      const { bytesRead } = await fh.read(buf, n, buf.length - n, n)
      if (bytesRead === 0) break
      n += bytesRead
    }
    if (n > UNTRACKED_MAX) return none
    const data = buf.subarray(0, n)
    if (data.subarray(0, BINARY_SNIFF).includes(0)) return { add: null, del: null, binary: true }
    let lines = 0
    for (let i = 0; i < n; i++) if (data[i] === 0x0a) lines++
    if (n > 0 && data[n - 1] !== 0x0a) lines++
    return { add: lines, del: 0, binary: false }
  } catch {
    return none
  } finally {
    await fh?.close().catch(() => {})
  }
}

function parseTrack(r: GitResult): Pick<Line, 'upstream' | 'ahead' | 'behind'> {
  const none = { upstream: null, ahead: null, behind: null }
  if (!ok(r) || r.limited || r.timedOut) return none
  const line = r.out.toString('utf8').split('\n')[0] ?? ''
  const nul = line.indexOf('\0')
  const upstream = (nul < 0 ? line : line.slice(0, nul)).trim()
  if (!upstream) return none
  const track = nul < 0 ? '' : line.slice(nul + 1).trim()
  if (/\bgone\b/.test(track)) return { upstream, ahead: null, behind: null }
  const ahead = /ahead (\d+)/.exec(track)
  const behind = /behind (\d+)/.exec(track)
  return { upstream, ahead: ahead ? Number(ahead[1]) : 0, behind: behind ? Number(behind[1]) : 0 }
}

async function worktreeOf(folder: string, r: GitResult): Promise<string | null> {
  if (!ok(r) || r.limited || r.timedOut) return null
  const [own, common] = r.out.toString('utf8').split('\n').map((s) => s.replace(/\r$/, ''))
  if (!own || !common) return null
  const ownAbs = path.resolve(folder, own)
  const commonAbs = path.resolve(folder, common)
  const ownReal = (await realOf(ownAbs)) ?? ownAbs
  const commonReal = (await realOf(commonAbs)) ?? commonAbs
  if (ownReal === commonReal) return null
  return path.basename(ownAbs) || null
}

/** The bytes of a diff cut to at most MAX_DIFF and back to the end of its last whole line. */
function cutDiff(out: Buffer): Buffer {
  const head = out.subarray(0, PATCH_CAP)
  const nl = head.lastIndexOf(0x0a)
  return nl < 0 ? Buffer.alloc(0) : head.subarray(0, nl + 1)
}

export function openChanges(host: ChangesHost): {
  changesOf(cwd: string, touchedPaths: Iterable<string>, all?: boolean): Promise<Edits>
  diffOf(cwd: string, rel: string): Promise<DocumentDiff>
} {
  const lineKept = new Map<string, { at: number; line: Promise<Line> }>()

  const isSecret = (...paths: (string | null)[]) => {
    for (const p of paths) {
      if (p === null) continue
      try { if (host.isSecretFile(p)) return true } catch { return true }
    }
    return false
  }

  /** Change 5: where git runs for this folder, as the host says; a host that throws: git can't start. */
  function placeOf(cwd: string): Run {
    if (!host.gitPlace) return { place: null, drivers: [], broken: false }
    try {
      const p = host.gitPlace(cwd)
      if (p === null || p === undefined) return { place: null, drivers: [], broken: false }
      return { place: { program: p.program, args: [...p.args] }, drivers: [], broken: false }
    } catch {
      return { place: null, drivers: [], broken: true }
    }
  }

  /** The place, then the drivers looked up through it; null when they can't be emptied. */
  async function prepare(folder: string, cwd: string): Promise<Run | null> {
    const run = placeOf(cwd)
    const drivers = await driversOf(run, folder)
    return drivers === null ? null : { ...run, drivers }
  }

  /** The branch line, each part bounded by gitLineTimeout.ms, kept 5 s per folder and branch. */
  function branchLine(run: Run, folder: string, branch: string | null): Promise<Line> {
    const now = Date.now()
    for (const [k, v] of lineKept) if (now - v.at >= LINE_KEEP_MS) lineKept.delete(k)
    const where = run.place ? JSON.stringify([run.place.program, ...run.place.args]) : ''
    const key = `${folder}\0${branch ?? ''}\0${where}`
    const kept = lineKept.get(key)
    if (kept) return kept.line
    const ms = gitLineTimeout.ms
    const limits = { timeoutMs: ms, maxBytes: LINE_MAX_OUT }
    const line = (async (): Promise<Line> => {
      const [track, dirs] = await Promise.all([
        branch === null
          ? null
          : runIn(run, folder, ['for-each-ref', '--format=%(upstream:short)%00%(upstream:track)', `refs/heads/${branch}`], limits),
        runIn(run, folder, ['rev-parse', '--git-dir', '--git-common-dir'], limits),
      ])
      const up = track === null ? { upstream: null, ahead: null, behind: null } : parseTrack(track)
      return { ...up, worktree: await worktreeOf(folder, dirs) }
    })().catch(() => NO_LINE)
    lineKept.set(key, { at: now, line })
    return line
  }

  /** The repository's top (real path), or why there's none. */
  async function topOf(run: Run, folder: string): Promise<{ top: string } | { failed: 'start' | 'no_git' }> {
    const r = await git(run, folder, ['rev-parse', '--show-toplevel'], { maxBytes: 64 * 1024 })
    if (!r.started) return { failed: 'start' }
    if (r.code !== 0) return { failed: 'no_git' }
    const raw = topLine(r)
    if (!raw || !path.isAbsolute(raw)) return { failed: 'no_git' }
    return { top: (await realOf(raw)) ?? raw }
  }

  async function baseOf(run: Run, folder: string): Promise<string> {
    const r = await git(run, folder, ['rev-parse', '--verify', '-q', 'HEAD'], { maxBytes: 4096 })
    const hash = ok(r) ? topLine(r).trim() : ''
    return /^[0-9a-f]{40}([0-9a-f]{24})?$/.test(hash) ? hash : ok(r) ? 'HEAD' : BLANK_TREE
  }

  /**
   * Step 3's filter of one status entry: null when skipped, else where it is.
   * Inside the folder by its path and by its real path; credentials reported separately.
   */
  async function place(folder: string, given: string, top: string, e: GitPath): Promise<Listed | 'secret' | null> {
    if (e.top === '' || e.top.endsWith('/')) return null
    if (e.xy === '!!') return null
    const abs = path.join(top, e.top)
    if (!isInside(folder, abs)) return null
    const real = await realOf(abs)
    if (real === null || !isInside(folder, real)) return null
    const rel = toSlash(path.relative(folder, abs))
    if (isSecret(abs, real, path.join(path.resolve(given), rel))) return 'secret'
    return { rel, abs, top: e.top, xy: e.xy }
  }

  async function changesOf(cwd: string, touchedPaths: Iterable<string>, all = false): Promise<Edits> {
    const folder = await realFolder(cwd)
    if (folder === null) return emptyChanges()
    const run = await prepare(folder, cwd)
    if (run === null) throw new EditsError(500, 'git_broke', 'Could not read the changes.')
    const found = await topOf(run, folder)
    if (!('top' in found)) return emptyChanges()
    const { top } = found

    const statusP = git(run, folder, STATUS_ARGS)
    const baseP = baseOf(run, folder)
    const branchP = git(run, folder, ['symbolic-ref', '--short', '-q', 'HEAD'], { maxBytes: 64 * 1024 }).then((r) => {
      const b = ok(r) ? topLine(r).trim() : ''
      return b === '' ? null : b
    })
    const lineP = branchP.then((b) => branchLine(run, folder, b))
    const numstatP = baseP.then((base) =>
      git(run, folder, ['diff', base, '--numstat', '-z', '--no-renames', ...DIFF_FLAGS, '--', '.'], { globals: DIFF_GLOBALS }))

    // Touched paths, by real path (as given when there's none), relative to the folder.
    let anyTouched = false
    const touched = new Set<string>()
    for (const t of touchedPaths) {
      if (typeof t !== 'string' || t === '' || t.includes('\0')) continue
      anyTouched = true
      const given = path.resolve(folder, t)
      let real: string | null = null
      try { real = await fs.realpath(given) } catch { /* none */ }
      const candidates = real !== null ? [real] : [given, await realOf(given)]
      for (const c of candidates) if (c !== null && isInside(folder, c)) touched.add(toSlash(path.relative(folder, c)))
    }

    const status = await statusP
    if (!ok(status) && !status.limited) {
      // Git ran out of time or failed on status: nothing can be listed truthfully.
      throw new EditsError(500, 'git_broke', 'Could not read the changes.')
    }
    const entries = readPorcelain(status)

    let hidden = 0
    const listed: Listed[] = []
    const seen = new Set<string>()
    for (const e of entries) {
      const p = await place(folder, cwd, top, e)
      if (p === null) continue
      if (p === 'secret') { hidden++; continue }
      if (seen.has(p.rel)) continue
      seen.add(p.rel)
      listed.push(p)
    }

    const isTouched = (l: Listed) => touched.has(l.rel)
    const session = anyTouched && !all && listed.some(isTouched)
    const chosen = session ? listed.filter(isTouched) : listed
    chosen.sort((a, b) => {
      const ta = isTouched(a), tb = isTouched(b)
      if (ta !== tb) return ta ? -1 : 1
      return a.rel.localeCompare(b.rel)
    })
    const more = chosen.length > MAX_DOCUMENTS || status.limited
    const shown = chosen.slice(0, MAX_DOCUMENTS)

    const numstat = await numstatP
    const counts = ok(numstat) || numstat.limited ? readNumstat(numstat) : new Map<string, LineDelta>()

    const files: ChangedDocument[] = []
    let totalAdd = 0, totalDel = 0
    for (const l of shown) {
      const untracked = l.xy === '??'
      const c: LineDelta = untracked
        ? await countUntracked(l.abs)
        : counts.get(l.top) ?? { add: null, del: null, binary: false }
      files.push({ location: l.rel, standing: letterOf(l.xy), newFile: untracked, plusLines: c.add, minusLines: c.del, nonText: c.binary, editedHere: isTouched(l) })
      totalAdd += c.add ?? 0
      totalDel += c.del ?? 0
    }

    const [branch, line] = await Promise.all([branchP, lineP])
    return {
      isRepo: true,
      headName: branch,
      reach: session ? 'chat' : 'whole_folder',
      documents: files,
      elsewhereCount: session ? listed.length - chosen.length : 0,
      notShown: hidden,
      beyondShown: more,
      plusTotal: totalAdd,
      minusTotal: totalDel,
      upstream: line.upstream,
      ahead: line.ahead,
      trailing: line.behind,
      worktree: line.worktree,
      uncommitted: listed.length + hidden,
    }
  }

  async function diffOf(cwd: string, rel: string): Promise<DocumentDiff> {
    const folder = await realFolder(cwd)
    if (folder === null) throw new EditsError(404, 'folder_missing', 'That folder is gone.')
    if (typeof rel !== 'string' || rel === '' || rel.includes('\0') || path.isAbsolute(rel)) {
      throw new EditsError(400, 'location_wrong', 'That is not a file of this session.')
    }
    const outside = () => new EditsError(403, 'beyond_reach', 'That file is outside the session’s folder.')
    const abs = path.resolve(folder, rel)
    if (!isInside(folder, abs)) throw outside()
    const real = await realOf(abs)
    if (real === null || !isInside(folder, real)) throw outside()
    const givenAbs = path.resolve(cwd, rel)
    if (isSecret(abs, real, givenAbs)) {
      throw new EditsError(403, 'private_file', `That file holds credentials; it stays on the ${host.machine}.`)
    }

    const failed = () => new EditsError(500, 'git_broke', 'Could not read the changes.')
    const run = await prepare(folder, cwd)
    if (run === null) throw failed()
    const found = await topOf(run, folder)
    if (!('top' in found)) {
      if (found.failed === 'start') throw failed()
      throw new EditsError(404, 'not_a_repo', 'This folder is not a git repository.')
    }
    const { top } = found

    const [status, base] = await Promise.all([git(run, folder, STATUS_ARGS), baseOf(run, folder)])
    if (!status.started) throw failed()
    if (!ok(status) && !status.limited) throw failed()
    const wanted = toSlash(path.relative(top, abs))
    const entry = readPorcelain(status).find((e) => e.top === wanted && e.xy !== '!!' && !e.top.endsWith('/'))
    if (!entry) throw new EditsError(404, 'nothing_changed', 'That file has no changes.')

    const relPosix = toSlash(path.relative(folder, abs))
    let out: Buffer
    let truncated = false

    if (entry.xy === '??') {
      let st
      try { st = await fs.lstat(abs) } catch { throw new EditsError(404, 'nothing_changed', 'That file has no changes.') }
      if (st.isSymbolicLink()) {
        // Never read through a link: show what git would, the link's own text.
        let target = ''
        try { target = await fs.readlink(abs) } catch { throw failed() }
        out = Buffer.from(
          `diff --git a/${relPosix} b/${relPosix}\nnew file mode 120000\n--- /dev/null\n+++ b/${relPosix}\n` +
          `@@ -0,0 +1 @@\n+${target}\n\\ No newline at end of file\n`, 'utf8')
      } else if (!st.isFile()) {
        out = Buffer.alloc(0)
      } else {
        const r = await git(run, folder, ['diff', '--no-index', ...DIFF_FLAGS, '-U3', '--', '/dev/null', relPosix],
          { maxBytes: PATCH_CAP + 1 })
        if (!r.started) throw failed()
        if (!r.limited && !r.timedOut && r.code !== 0 && r.code !== 1) throw failed()
        out = r.out
        truncated = r.limited || r.timedOut
      }
    } else {
      const r = await git(run, folder, ['diff', base, ...DIFF_FLAGS, '--no-renames', '-U3', '--', relPosix],
        { maxBytes: PATCH_CAP + 1, globals: DIFF_GLOBALS, env: { GIT_LITERAL_PATHSPECS: '1' } })
      if (!r.started) throw failed()
      if (!r.limited && !r.timedOut && r.code !== 0 && r.code !== 1) throw failed()
      out = r.out
      truncated = r.limited || r.timedOut
    }

    const binary = /^(Binary files .* differ|GIT binary patch)$/m.test(out.toString('utf8'))
    if (out.length > PATCH_CAP) truncated = true
    if (truncated) out = cutDiff(out)
    return { location: rel, patch: out.toString('utf8'), cutShort: truncated, nonText: binary }
  }

  return { changesOf, diffOf }
}
