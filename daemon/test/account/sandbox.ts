// Imported first by every test file: a throwaway HOME and CLAUDE_CONFIG_DIR before anything can look at a home folder.
import { mkdtempSync, mkdirSync, realpathSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

export const TMP_ROOT = realpathSync(tmpdir())
export const SANDBOX = mkdtempSync(join(TMP_ROOT, 'account-test-'))
export const HOME = join(SANDBOX, 'home')
export const CONFIG_DIR = join(HOME, '.claude-config')
mkdirSync(CONFIG_DIR, { recursive: true })

process.env.HOME = HOME
process.env.USERPROFILE = HOME
process.env.CLAUDE_CONFIG_DIR = CONFIG_DIR

let counter = 0
/** A fresh folder inside the sandbox. */
export function freshDir(name: string): string {
  const d = join(SANDBOX, `${name}-${++counter}`)
  mkdirSync(d, { recursive: true })
  return d
}

const cleanups: (() => void)[] = []
export function onCleanup(f: () => void): void {
  cleanups.push(f)
}

process.on('exit', () => {
  for (const f of cleanups.splice(0)) {
    try {
      f()
    } catch {
      // best effort
    }
  }
  rmSync(SANDBOX, { recursive: true, force: true })
})
