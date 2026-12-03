import { randomBytes } from 'node:crypto'
import { existsSync, readdirSync, lstatSync, realpathSync, rmSync, statSync } from 'node:fs'
import { chmod, mkdir, open, rm } from 'node:fs/promises'
import type { FileHandle } from 'node:fs/promises'
import path from 'node:path'
import type { Enclosure, Attachments, AttachmentsHost } from './contract.ts'
import { tidyName } from './safe-name.ts'

export type { Enclosure as Attachment, Attachments, AttachmentsHost } from './contract.ts'
export { tidyName as safeName } from './safe-name.ts'

export const MAX_ENCLOSURE = 30 * 1024 * 1024

const DAY = 24 * 60 * 60 * 1000
const MAX_AGE = 30 * DAY
const PROGRAM_RECHECK = 60 * 1000
const MAX_SEEN_READS = 2000

type Refusal = Error & { status: number; code: string }

function httpError(status: number, code: string, message: string): Refusal {
  return Object.assign(new Error(message), { status, code })
}

const tooLarge = () => httpError(413, 'oversized', 'That file is too big to attach (30 MB at most).')
const aborted = () => httpError(400, 'called_off', 'The upload stopped.')
const emptyFile = () => httpError(400, 'file_blank', 'That file is empty.')

function hasStatus(e: unknown): e is Refusal {
  return typeof e === 'object' && e !== null && typeof (e as { status?: unknown }).status === 'number'
}

function isStreamDestroyed(e: unknown): boolean {
  return typeof e === 'object' && e !== null && (e as { code?: unknown }).code === 'ERR_STREAM_DESTROYED'
}

/** True when `child` (a resolved path) lies strictly below `root`. */
function strictlyInside(root: string, child: string): boolean {
  const rel = path.relative(root, child)
  return rel !== '' && !rel.startsWith('..' + path.sep) && rel !== '..' && !path.isAbsolute(rel)
}

function stripTrailingSep(p: string): string {
  const root = path.parse(p).root
  let out = p
  while (out.length > root.length && out.endsWith(path.sep)) out = out.slice(0, -1)
  return out
}

export function openAttachments(host: AttachmentsHost): Attachments {
  const dir = stripTrailingSep(host.dir)
  const prefix = dir.endsWith(path.sep) ? dir : dir + path.sep

  const logWriteFailure = (e: unknown) => {
    if (!isStreamDestroyed(e)) host.log('attachment write failed', e)
  }

  async function makeUploadFolder(): Promise<string> {
    await mkdir(dir, { recursive: true, mode: 0o700 })
    for (let i = 0; ; i++) {
      const folder = path.join(dir, randomBytes(6).toString('hex'))
      try {
        await mkdir(folder, { mode: 0o700 })
      } catch (e) {
        if ((e as NodeJS.ErrnoException).code === 'EEXIST' && i < 8) continue
        throw e
      }
      // The mode given to mkdir passes through the umask; make sure of it.
      await chmod(folder, 0o700)
      return folder
    }
  }

  async function writeAll(fh: FileHandle, chunk: Buffer): Promise<void> {
    let off = 0
    while (off < chunk.length) {
      const { bytesWritten } = await fh.write(chunk, off, chunk.length - off)
      off += bytesWritten
    }
  }

  async function saveAttachment(name: string, body: AsyncIterable<Buffer>): Promise<Enclosure> {
    const safe = tidyName(name)
    const folder = await makeUploadFolder()
    const file = path.join(folder, safe)
    let fh: FileHandle | undefined
    let size = 0
    let iterator: AsyncIterator<Buffer> | undefined
    let finished = false
    try {
      fh = await open(file, 'wx', 0o600)
      await fh.chmod(0o600)
      iterator = body[Symbol.asyncIterator]()
      for (;;) {
        let step: IteratorResult<Buffer>
        try {
          step = await iterator.next()
        } catch (e) {
          finished = true // a throwing iterator is done; don't ask it to return
          throw hasStatus(e) ? e : aborted()
        }
        if (step.done) {
          finished = true
          break
        }
        const raw: unknown = step.value
        const chunk = Buffer.isBuffer(raw)
          ? raw
          : raw instanceof Uint8Array
            ? Buffer.from(raw.buffer, raw.byteOffset, raw.byteLength)
            : Buffer.from(String(raw))
        if (size + chunk.length > MAX_ENCLOSURE) throw tooLarge()
        try {
          await writeAll(fh, chunk)
        } catch (e) {
          logWriteFailure(e)
          throw aborted()
        }
        size += chunk.length
      }
      if (size === 0) throw emptyFile()
      const handle = fh
      fh = undefined
      try {
        await handle.close()
      } catch (e) {
        logWriteFailure(e)
        throw aborted()
      }
      return { location: file, handle: safe, mediaType: host.mimeOf(file), byteCount: size }
    } catch (e) {
      if (iterator && !finished && typeof iterator.return === 'function') {
        // Let the source let go of the request; never wait on it, never let it throw.
        try {
          Promise.resolve(iterator.return()).catch(() => {})
        } catch {}
      }
      if (fh) await fh.close().catch(() => {})
      try {
        await rm(folder, { recursive: true, force: true })
      } catch (re) {
        host.log('attachment cleanup failed', re)
      }
      throw hasStatus(e) ? e : aborted()
    }
  }

  function realDir(): string | null {
    try {
      return realpathSync(dir)
    } catch {
      return null
    }
  }

  function attachmentFile(p: string): string | null {
    try {
      if (typeof p !== 'string' || p === '' || p.includes('\0')) return null
      const root = realDir()
      if (!root) return null
      const real = realpathSync(path.resolve(p))
      if (!strictlyInside(root, real)) return null
      if (!statSync(real).isFile()) return null
      return real
    } catch {
      return null
    }
  }

  function readsAttachment(tool: unknown, input: any): boolean {
    if (tool !== 'Read') return false
    if (typeof input !== 'object' || input === null) return false
    const fp = (input as { file_path?: unknown }).file_path
    return typeof fp === 'string' && attachmentFile(fp) !== null
  }

  let pdftoppmFound = false
  let pdftoppmCheckedAt = -Infinity
  function hasPdftoppm(): boolean {
    const now = Date.now()
    if (now - pdftoppmCheckedAt < PROGRAM_RECHECK) return pdftoppmFound
    pdftoppmCheckedAt = now
    const dirs = [...host.extraProgramDirs, ...(process.env.PATH ?? '').split(path.delimiter)]
    pdftoppmFound = dirs.some((d) => {
      if (!d) return false
      try {
        return existsSync(path.join(d, 'pdftoppm'))
      } catch {
        return false
      }
    })
    return pdftoppmFound
  }

  const seenReads = new Set<string>()
  function attachmentReadInput(session: string, input: any): Record<string, unknown> | null {
    if (typeof input !== 'object' || input === null) return null
    if (!input.pages) return null
    const fp = String(input.file_path)
    if (!fp.toLowerCase().endsWith('.pdf')) return null
    if (hasPdftoppm()) return null
    const key = JSON.stringify([String(session), fp])
    if (seenReads.has(key)) return null
    if (seenReads.size >= MAX_SEEN_READS) seenReads.clear()
    seenReads.add(key)
    const { pages: _pages, ...rest } = input as Record<string, unknown>
    return rest
  }

  function withAttachments(text: string, files: string[]): string {
    if (!files || files.length === 0) return text
    const mentions = files.map((f) => `@"${f}"`).join(' ')
    return /\S/.test(text ?? '') ? `${mentions}\n\n${text}` : `${mentions} `
  }

  function sizeOf(p: string): number {
    const real = attachmentFile(p)
    if (!real) return 0
    try {
      return statSync(real).size
    } catch {
      return 0
    }
  }

  function splitAttachments(text: string): { text: string; files: Enclosure[] } {
    const mention = /@"([^"\n]*)"[ \t]*\n?\n?/y
    const files: Enclosure[] = []
    let pos = 0
    for (;;) {
      mention.lastIndex = pos
      const m = mention.exec(text)
      if (!m) break
      const p = m[1]!
      // Ours only: under the folder as given, and still under it once `..` is resolved.
      if (!p.startsWith(prefix) || !strictlyInside(dir, path.resolve(p))) break
      files.push({ location: p, handle: path.basename(p), mediaType: host.mimeOf(p), byteCount: sizeOf(p) })
      pos = mention.lastIndex
    }
    if (files.length === 0) return { text, files: [] }
    return { text: text.slice(pos).trim(), files }
  }

  /** The upload folder name (directly under the attachments folder) holding `p`, if any. */
  function uploadFolderOf(p: string, roots: string[]): string | null {
    const abs = path.resolve(p)
    for (const root of roots) {
      const rel = path.relative(root, abs)
      if (rel === '' || rel === '..' || rel.startsWith('..' + path.sep) || path.isAbsolute(rel)) continue
      return rel.split(path.sep)[0]!
    }
    return null
  }

  function reapAttachments(keep: readonly string[] = []): void {
    let entries
    try {
      entries = readdirSync(dir, { withFileTypes: true })
    } catch {
      return
    }
    const roots = [dir]
    const real = realDir()
    if (real && real !== dir) roots.push(real)
    const kept = new Set<string>()
    for (const k of keep ?? []) {
      if (typeof k !== 'string') continue
      const f = uploadFolderOf(k, roots)
      if (f) kept.add(f)
    }
    const cutoff = Date.now() - MAX_AGE
    let removed = 0
    for (const entry of entries) {
      if (!entry.isDirectory() || kept.has(entry.name)) continue
      const folder = path.join(dir, entry.name)
      try {
        if (lstatSync(folder).mtimeMs >= cutoff) continue
        rmSync(folder, { recursive: true })
        removed++
      } catch {
        // can't read or remove it: skip
      }
    }
    if (removed > 0) host.log(`removed ${removed} old attachment${removed === 1 ? '' : 's'}`)
  }

  return {
    saveAttachment,
    attachmentFile,
    readsAttachment,
    attachmentReadInput,
    withAttachments,
    splitAttachments,
    reapAttachments,
  }
}
