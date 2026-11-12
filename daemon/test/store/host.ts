// A stand-in host over a throwaway mkdtemp folder, with a controllable clock and
// a record of every write. Nothing here looks at HOME or the real home folder.

import { chmodSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, renameSync, rmSync, statSync, writeFileSync, existsSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { randomBytes } from 'node:crypto'
import type { StoreHost } from '../../src/store/core.ts'

export type TestHost = {
  host: StoreHost
  root: string
  dir: string
  home: string
  clock: { t: number }
  writes: string[]
  file(name: string): string
  read(name: string): string
  readJsonFile(name: string): unknown
  put(name: string, text: string): void
  mode(name: string): number
  failWrites: { on: boolean }
  cleanup(): void
}

function atomicWrite(path: string, text: string): void {
  mkdirSync(dirname(path), { recursive: true, mode: 0o700 })
  const tmp = `${path}.${randomBytes(6).toString('hex')}.tmp`
  writeFileSync(tmp, text, { mode: 0o600 })
  chmodSync(tmp, 0o600)
  renameSync(tmp, path)
}

export function makeHost(opts: { machine?: string; programming?: boolean } = {}): TestHost {
  const root = realpathSync(mkdtempSync(join(tmpdir(), 'store-test-')))
  const dir = join(root, 'support')
  const home = join(root, 'home')
  mkdirSync(home)
  if (opts.programming) mkdirSync(join(home, 'Programming'))
  const clock = { t: 1_700_000_000_000 }
  const writes: string[] = []
  const failWrites = { on: false }

  const host: StoreHost = {
    dir,
    home,
    machine: opts.machine ?? 'server',
    readJson<T>(path: string, fallback: T): T {
      try {
        return JSON.parse(readFileSync(path, 'utf8')) as T
      } catch {
        return fallback
      }
    },
    writeJson(path: string, value: unknown): void {
      if (failWrites.on) throw new Error('disk full')
      writes.push(path)
      atomicWrite(path, `${JSON.stringify(value, null, 2)}\n`)
    },
    readText(path: string): string | null {
      try {
        return readFileSync(path, 'utf8')
      } catch {
        return null
      }
    },
    writeText(path: string, text: string): void {
      if (failWrites.on) throw new Error('disk full')
      writes.push(path)
      atomicWrite(path, text)
    },
    exists(path: string): boolean {
      return existsSync(path)
    },
    now(): number {
      return clock.t
    },
  }

  const file = (name: string): string => join(dir, name)
  return {
    host, root, dir, home, clock, writes, failWrites,
    file,
    read: name => readFileSync(file(name), 'utf8'),
    readJsonFile: name => JSON.parse(readFileSync(file(name), 'utf8')),
    put: (name, text) => {
      mkdirSync(dir, { recursive: true })
      writeFileSync(file(name), text)
    },
    mode: name => statSync(file(name)).mode & 0o777,
    cleanup: () => rmSync(root, { recursive: true, force: true }),
  }
}

export function tempRoot(): string {
  return realpathSync(tmpdir())
}
