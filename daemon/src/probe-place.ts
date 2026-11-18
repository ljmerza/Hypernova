// Where the daemon's hidden probes run Claude Code (`/status` in claude-status.ts, `/usage` in usage-probe.ts):
// a folder of their own under the system's temporary folder, outside the home and outside any git work tree.
// docs/DECISIONS.md, "The probes run Claude Code outside the home".
//
// Claude Code takes the top of the git work tree it starts in as its project, and loads that folder's
// `.claude/settings.json` and `settings.local.json` as the project's (measured on 2.1.327; not when that top
// is the home itself). Under the support folder, a probe could so read a person's project settings and list
// them in `/status`'s "Setting sources". Here, nothing of the kind sits above the folder.
import { createHash } from 'node:crypto'
import { chmodSync, existsSync, lstatSync, mkdirSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve, sep } from 'node:path'
import { HOME, SUPPORT, log } from './util.ts'
import { hiddenDir } from './term/hidden.ts'

/** What, in [dir] or a folder above it, would give Claude Code a project there: a git work tree or a `.claude` folder. Null: nothing. */
export function projectAbove(dir: string): string | null {
  for (let d = resolve(dir); ; d = dirname(d)) {
    for (const name of ['.git', '.claude']) {
      const p = join(d, name)
      if (existsSync(p)) return p
    }
    if (dirname(d) === d) return null
  }
}

const within = (dir: string, root: string): boolean => {
  const r = resolve(root)
  const d = resolve(dir)
  return d === r || d.startsWith(r.endsWith(sep) ? r : r + sep)
}

/**
 * The folder the probes' folders go in: the first of [candidates] that exists, is outside [home] and has nothing
 * above it that makes a project; when none does, the first that exists (said in the log). Its own name carries
 * the user and a short hash of the support folder, so two servers of the same user (a test one) never share it.
 */
export function probeRoot(o: { candidates?: string[]; home?: string; support?: string; uid?: number } = {}): string {
  const candidates = o.candidates ?? [tmpdir(), '/var/tmp', '/tmp']
  const home = o.home ?? HOME
  const support = o.support ?? SUPPORT
  const uid = o.uid ?? (process.getuid ? process.getuid() : 0)
  const there = candidates.filter((c) => existsSync(c))
  const clean = there.find((c) => !within(c, home) && projectAbove(c) === null)
  const base = clean ?? there[0] ?? tmpdir()
  if (!clean) log(`probe folders: no temporary folder outside the home with no project above it; using ${base}`)
  const tag = createHash('sha256').update(resolve(support)).digest('hex').slice(0, 12)
  return join(base, `hypernova-probes-${uid}-${tag}`)
}

/**
 * Makes [dir] (one folder inside a probe root) ready for a hidden terminal and returns it. The root is made
 * private (0700); one that is a link, not a folder, or someone else's is refused (thrown), never used.
 */
export function readyProbeFolder(dir: string): string {
  const root = dirname(dir)
  mkdirSync(dirname(root), { recursive: true })
  try {
    mkdirSync(root, { mode: 0o700 })
  } catch (e) {
    if ((e as NodeJS.ErrnoException).code !== 'EEXIST') throw e
  }
  const mine = (p: string) => {
    const st = lstatSync(p)
    if (st.isSymbolicLink() || !st.isDirectory()) throw new Error(`${p} isn't a folder`)
    if (process.getuid && st.uid !== process.getuid()) throw new Error(`${p} belongs to someone else`)
    if ((st.mode & 0o077) !== 0) chmodSync(p, 0o700)
  }
  mine(root)
  hiddenDir(dir)
  mine(dir)
  return dir
}

/** The probes' root for this server. */
export const PROBES_ROOT: string = probeRoot()
