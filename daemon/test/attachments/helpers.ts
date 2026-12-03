import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { after } from 'node:test'
import { openAttachments } from '../../src/attachments/attachments.ts'
import type { Attachments, AttachmentsHost } from '../../src/attachments/attachments.ts'

const roots: string[] = []
after(() => {
  for (const r of roots) rmSync(r, { recursive: true, force: true })
})

/** A fresh mkdtemp folder under the temporary folder, removed when the file's tests end. */
export function tempRoot(): string {
  const r = mkdtempSync(path.join(tmpdir(), 'attachments-test-'))
  roots.push(r)
  return r
}

export const MIMES: Record<string, string> = { '.png': 'image/png', '.pdf': 'application/pdf', '.txt': 'text/plain', '.jpg': 'image/jpeg' }

export function guessType(p: string): string | null {
  return MIMES[path.extname(p).toLowerCase()] ?? null
}

export type Setup = { root: string; dir: string; logs: unknown[][]; host: AttachmentsHost; a: Attachments }

export function setup(extra: Partial<AttachmentsHost> = {}): Setup {
  const root = tempRoot()
  const dir = path.join(root, 'state', 'attachments')
  const logs: unknown[][] = []
  const host: AttachmentsHost = { dir, mimeOf: guessType, extraProgramDirs: [], log: (...parts) => logs.push(parts), ...extra }
  return { root, dir, logs, host, a: openAttachments(host) }
}

export async function* chunks(...parts: (Buffer | string)[]): AsyncGenerator<Buffer> {
  for (const p of parts) yield Buffer.isBuffer(p) ? p : Buffer.from(p)
}

export async function rejection(p: Promise<unknown>): Promise<any> {
  try {
    await p
  } catch (e) {
    return e
  }
  throw new Error('expected a rejection')
}
