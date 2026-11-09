// Every test file imports this first: HOME becomes a fresh throwaway folder from mkdtemp, and every
// folder made here is removed at the end. Nothing in the tests may look at the real home.

import { mkdtempSync, rmSync, realpathSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { after } from 'node:test'

const made: string[] = []

export function tempDir(prefix = 'hn-test-'): string {
  const d = realpathSync(mkdtempSync(join(tmpdir(), prefix)))
  made.push(d)
  return d
}

export const tempHome = tempDir('hn-home-')
process.env.HOME = tempHome
// Make sure nothing the tests start can find a real Claude Code through PATH lookups of ours.
process.env.HYPERNOVA_OFF = '1'

after(() => {
  for (const d of made) rmSync(d, { recursive: true, force: true })
})

export function homeIsThrowaway(): boolean {
  const home = process.env.HOME ?? ''
  const tmp = realpathSync(tmpdir())
  return home === tempHome && (home.startsWith(tmp + '/') || home.startsWith(tmpdir() + '/'))
}
