// Test helpers: a throwaway folder with a stand-in git first on PATH, and the recorded scenario.
import { mkdtempSync, mkdirSync, realpathSync, rmSync, writeFileSync, chmodSync, readFileSync, existsSync } from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import type { ChangesHost } from '../../src/changes/contract.ts'

const here = path.dirname(fileURLToPath(import.meta.url))
const STAND_IN = path.join(here, 'stand-in-git.mjs')

export const HEAD = '342730f9f70dee2e144bfdd5b7d573aedd5a8ee8'

export type Scenario = {
  top?: string
  head?: string | null
  branch?: string | null
  gitDir?: string
  commonDir?: string
  status?: [string, string][]
  numstat?: [string, string, string][]
  diffs?: Record<string, string | { head: string; line: string; repeat: number }>
  refs?: Record<string, string>
  hang?: string[]
  flood?: string
  /** Change 5: the configuration keys `config --get-regexp` answers with (names only). */
  config?: string[]
}

export type LogEntry = {
  argv: string[]
  cwd: string
  env: Record<string, string | null>
  stdin: string
  pid: number
}

export const host: ChangesHost = {
  isSecretFile: (p: string) => path.basename(p) === '.env',
  machine: 'server',
}

export class Sandbox {
  root: string
  bin: string
  private savedPath: string | undefined
  constructor() {
    this.root = realpathSync(mkdtempSync(path.join(os.tmpdir(), 'changes-test-')))
    this.bin = this.makeBin('bin')
    this.savedPath = process.env.PATH
    this.usePath(this.bin)
  }
  /** A folder holding a stand-in git launcher (and its scenario and log). */
  makeBin(name: string): string {
    const bin = path.join(this.root, name)
    mkdirSync(bin, { recursive: true })
    const launcher = path.join(bin, 'git')
    writeFileSync(launcher, `#!${process.execPath}\nimport(${JSON.stringify(pathToFileURL(STAND_IN).href)})\n`)
    chmodSync(launcher, 0o755)
    writeFileSync(path.join(bin, 'scenario.json'), '{}')
    return bin
  }
  /**
   * PATH becomes exactly these folders: the PATH the test started with is never appended, so a git on
   * the machine (working or not) can never be reached and no test depends on what it does.
   */
  usePath(...dirs: string[]) {
    process.env.PATH = dirs.join(path.delimiter)
  }
  /** "Git can't be started at all": PATH is one empty mkdtemp folder of this sandbox, nothing else. */
  noGit(): string {
    const empty = mkdtempSync(path.join(this.root, 'no-git-'))
    this.usePath(empty)
    return empty
  }
  scenario(s: Scenario, bin = this.bin) {
    writeFileSync(path.join(bin, 'scenario.json'), JSON.stringify(s))
  }
  log(bin = this.bin): LogEntry[] {
    const f = path.join(bin, 'log.jsonl')
    if (!existsSync(f)) return []
    return readFileSync(f, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l) as LogEntry)
  }
  pidFile(name: 'hang.pid' | 'flood.pid', bin = this.bin): number | null {
    const f = path.join(bin, name)
    return existsSync(f) ? Number(readFileSync(f, 'utf8')) : null
  }
  write(rel: string, data: string | Buffer) {
    const f = path.join(this.root, rel)
    mkdirSync(path.dirname(f), { recursive: true })
    writeFileSync(f, data)
  }
  path(rel: string) { return path.join(this.root, rel) }
  dispose() {
    if (this.savedPath === undefined) delete process.env.PATH
    else process.env.PATH = this.savedPath
    rmSync(this.root, { recursive: true, force: true })
  }
}

/** Is the process still there? Asked only of a stand-in git our code started. */
export function alive(pid: number): boolean {
  try { process.kill(pid, 0); return true } catch { return false }
}

export async function waitFor(cond: () => boolean, ms = 2000): Promise<boolean> {
  const end = Date.now() + ms
  while (Date.now() < end) {
    if (cond()) return true
    await new Promise((r) => setTimeout(r, 20))
  }
  return cond()
}

export const A_DIFF = 'diff --git a/a.txt b/a.txt\nindex 4cb29ea..6addb9b 100644\n--- a/a.txt\n+++ b/a.txt\n@@ -1,3 +1,4 @@\n one\n-two\n+TWO\n three\n+four\n'
export const GONE_DIFF = 'diff --git a/gone.txt b/gone.txt\ndeleted file mode 100644\nindex b023018..0000000\n--- a/gone.txt\n+++ /dev/null\n@@ -1 +0,0 @@\n-bye\n'
export const STAGED_DIFF = 'diff --git a/staged.txt b/staged.txt\nnew file mode 100644\nindex 0000000..19d9cc8\n--- /dev/null\n+++ b/staged.txt\n@@ -0,0 +1 @@\n+staged\n'
export const SECRET_TEXT = 'API_KEY=hunter2-do-not-show'
export const OUTSIDE_TEXT = 'OUTSIDE-CONTENTS-do-not-show'

/**
 * The scenario at the top of data/git-outputs.md, as real files under sandbox/repo, with
 * sandbox/outside.txt beside it. Returns the repository's folder.
 */
export function recordedRepo(sb: Sandbox, extra: Partial<Scenario> = {}): string {
  const repo = sb.path('repo')
  sb.write('repo/.git/HEAD', 'ref: refs/heads/main\n')
  sb.write('repo/a.txt', 'one\nTWO\nthree\nfour\n')
  sb.write('repo/sub/b.txt', 'b\nb2\n')
  sb.write('repo/sub/c.txt', 'committed and unchanged\n')
  sb.write('repo/staged.txt', 'staged\n')
  sb.write('repo/new.txt', 'n1\nn2\n')
  sb.write('repo/.env', SECRET_TEXT + '\n')
  sb.write('repo/pic.bin', Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x00, 0x01, 0x02, 0x0a]))
  sb.write('repo/sp ace.txt', 'space\n')
  sb.write('repo/café.txt', 'crème\nbrûlée') // last line without a newline
  sb.write('repo/nested/.git/HEAD', 'ref: refs/heads/main\n')
  sb.write('repo/nested/inner.txt', 'inner\n')
  sb.write('outside.txt', OUTSIDE_TEXT + '\n')
  sb.scenario({
    top: repo,
    head: HEAD,
    branch: 'main',
    status: [
      [' M', 'a.txt'], [' D', 'gone.txt'], ['A ', 'staged.txt'], [' M', 'sub/b.txt'],
      ['??', '.env'], ['??', 'café.txt'], ['??', 'nested/'], ['??', 'new.txt'], ['??', 'pic.bin'], ['??', 'sp ace.txt'],
    ],
    numstat: [['2', '1', 'a.txt'], ['0', '1', 'gone.txt'], ['1', '0', 'staged.txt'], ['1', '0', 'sub/b.txt']],
    diffs: { 'a.txt': A_DIFF, 'gone.txt': GONE_DIFF, 'staged.txt': STAGED_DIFF },
    refs: { main: 'origin/main\u0000\n' },
    ...extra,
  })
  return repo
}
