// A stand-in IntegrationHost on real files under a temp folder.

import * as fs from 'node:fs'
import * as path from 'node:path'
import type { IntegrationHost } from '../../src/hooks/contract.ts'
import { tempDir } from './home.ts'

export type FakeIntegration = {
  host: IntegrationHost
  dir: string
  home: string
  logs: unknown[][]
  settingsFile: string
  rcPath: string
  support: string
  writeSettings(v: unknown): string
  readSettingsText(): string
  readSettings(): Record<string, unknown>
  /** What the fake interruptKnown() answers; settable per test. Default null. */
  interrupt: { known: boolean | null; asked: number }
}

export const PREFIX = 'http://127.0.0.1:47322/hooks/'

export function pretty(v: unknown): string {
  return JSON.stringify(v, null, 2) + '\n'
}

function atomic(p: string, text: string, mode: number): void {
  const tmp = `${p}.tmp-${process.pid}-${Math.random().toString(36).slice(2)}`
  fs.writeFileSync(tmp, text, { mode })
  fs.chmodSync(tmp, mode)
  fs.renameSync(tmp, p)
}

export function fakeIntegration(
  over: Partial<IntegrationHost> & { codex?: boolean; claude?: boolean; interruptIs?: boolean | null } = {},
): FakeIntegration {
  const interrupt = { known: over.interruptIs ?? null, asked: 0 }
  const dir = tempDir('hn-int-')
  const home = path.join(dir, 'home')
  fs.mkdirSync(path.join(home, '.claude'), { recursive: true })
  const support = path.join(home, '.local', 'share', 'hypernova')
  const logs: unknown[][] = []
  const host: IntegrationHost = {
    settingsFile: path.join(home, '.claude', 'settings.json'),
    loopbackHookPrefix: PREFIX,
    hookSecret: 'current-secret-0123',
    supportDir: support,
    home,
    onMac: false,
    shellKind: 'zsh',
    rcPath: path.join(home, '.zshrc'),
    rcName: '~/.zshrc',
    hnPath: path.join(support, 'bin', 'hn'),
    macPathLine: 'export PATH="$HOME/.local/bin:$PATH"',
    codexOn: () => over.codex ?? false,
    claudeFound: () => over.claude ?? true,
    devCopy: false,
    interruptKnown: () => { interrupt.asked++; return interrupt.known },
    log: (...parts) => { logs.push(parts) },
    readJsonOr<T>(p: string, fallback: T): T {
      try {
        return JSON.parse(fs.readFileSync(p, 'utf8')) as T
      } catch {
        return fallback
      }
    },
    writeJsonAtomic: (p, v, mode) => atomic(p, pretty(v), mode),
    writeTextAtomic: (p, t, mode) => atomic(p, t, mode),
    ...over,
  }
  return {
    host, dir, home, logs, support, interrupt,
    settingsFile: host.settingsFile,
    rcPath: host.rcPath,
    writeSettings: (v) => {
      const t = typeof v === 'string' ? v : pretty(v)
      fs.writeFileSync(host.settingsFile, t, { mode: 0o600 })
      return t
    },
    readSettingsText: () => fs.readFileSync(host.settingsFile, 'utf8'),
    readSettings: () => JSON.parse(fs.readFileSync(host.settingsFile, 'utf8')) as Record<string, unknown>,
  }
}

/** A folder with small fake programs, for a PATH of a test's own. Never the real ones. */
export function fakeBin(programs: Record<string, string>): string {
  const bin = tempDir('hn-bin-')
  for (const [name, body] of Object.entries(programs)) {
    fs.writeFileSync(path.join(bin, name), `#!/bin/sh\n${body}\n`, { mode: 0o755 })
  }
  return bin
}
