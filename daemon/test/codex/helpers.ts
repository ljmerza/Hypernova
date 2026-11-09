// Shared bits for the tests: a fake codex program and a ready-made Codex wired to the fake app-server.
import fs from 'node:fs'
import path from 'node:path'
import { FakeAppServer } from './fake-appserver.ts'
import { makeHost, tempDir, type StubHost } from './host-stub.ts'
import { openCodex } from '../../src/codex/core.ts'

/** Writes a fake `codex` program: prints its version, logs every other command line. */
export function fakeCodexProgram(dir: string, version: string | null = '0.164.0', extra = ''): string {
  const bin = path.join(dir, 'codex')
  const say = version === null ? 'echo "codex-cli (no version here)"' : `echo "codex-cli ${version}"`
  fs.writeFileSync(bin, `#!/bin/sh
here="$(dirname "$0")"
if [ "$1" = "--version" ]; then echo x >> "$here/version-count"; ${say}; exit 0; fi
echo "$*" >> "$here/calls.log"
${extra}
exit 0
`, { mode: 0o755 })
  return bin
}

export function linesOf(file: string): string[] {
  try { return fs.readFileSync(file, 'utf8').split('\n').filter(Boolean) } catch { return [] }
}

export async function until(cond: () => boolean, ms = 3000, what = 'condition'): Promise<void> {
  const end = Date.now() + ms
  while (!cond()) {
    if (Date.now() > end) throw new Error(`timed out waiting for ${what}`)
    await new Promise((r) => setTimeout(r, 5))
  }
}

export const pause = (ms: number) => new Promise((r) => setTimeout(r, ms))

export type Rig = {
  fake: FakeAppServer
  host: StubHost
  codex: ReturnType<typeof openCodex>
  bin: string
  binDir: string
  done(): Promise<void>
}

/** A Codex (through openCodex) with the stub host and a fake app-server, env pointed at both. */
export async function rig(o: { codexOn?: boolean; stateDir?: string; version?: string | null; before?: (h: StubHost) => void; timing?: { retryBaseMs?: number; retryMaxMs?: number } } = {}): Promise<Rig> {
  const fake = await FakeAppServer.start()
  const binDir = tempDir('codex-bin-')
  const bin = fakeCodexProgram(binDir, o.version === undefined ? '0.164.0' : o.version)
  process.env.HYPERNOVA_CODEX = bin
  process.env.HYPERNOVA_CODEX_SOCKET = fake.socketPath
  const host = makeHost({ codexOn: o.codexOn ?? true, stateDir: o.stateDir })
  o.before?.(host)
  const codex = openCodex(host, o.timing)
  return {
    fake, host, codex, bin, binDir,
    async done() {
      codex.setEnabled(false)
      await fake.close()
      host.cleanup()
      fs.rmSync(binDir, { recursive: true, force: true })
      delete process.env.HYPERNOVA_CODEX
      delete process.env.HYPERNOVA_CODEX_SOCKET
    },
  }
}
