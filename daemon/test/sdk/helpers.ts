// Shared bits of the tests. Every test writes only under its own mkdtemp folder, removed at the end.

import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import type { TestContext } from 'node:test'

/** A fresh folder under the temporary folder, removed when the test ends. */
export function scratch(t: TestContext, prefix = 'hn-sdk-test-'): string {
  const dir = mkdtempSync(join(tmpdir(), prefix))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  return dir
}

/** Writes `files` (relative path → contents; objects become JSON) under `root`. */
export function writeFiles(root: string, files: Record<string, string | object>): void {
  for (const [path, contents] of Object.entries(files)) {
    const full = join(root, path)
    mkdirSync(dirname(full), { recursive: true })
    writeFileSync(full, typeof contents === 'string' ? contents : JSON.stringify(contents, null, 2))
  }
}

/** Lets every pending promise reaction and I/O callback of this turn run. */
export function settle(): Promise<void> {
  return new Promise((resolve) => setImmediate(resolve))
}

/** Tracks whether a promise has settled, without handling its outcome for anyone else. */
export function track<T>(promise: Promise<T>): { readonly settled: boolean } {
  const state = { settled: false }
  promise.then(
    () => (state.settled = true),
    () => (state.settled = true),
  )
  return state
}
