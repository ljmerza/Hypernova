// Discovery: finding transcripts and reading only their start and end.

import { closeSync, lstatSync, readdirSync, statSync } from 'node:fs'
import { join } from 'node:path'
import type { TranscriptsHost } from './contract.ts'
import { KB, MB, openRegular, parseLine, bytesAt, splitLines } from './files.ts'

export type Discovered = { id: string; path: string; mtime: number }

// Every transcript under <claudeDir>/projects/<folder>/<id>.jsonl, by session id; the same id in two
// folders: the one written last. Unreadable folders are skipped; only regular files count.
export function indexTranscripts(claudeDir: string): Map<string, Discovered> {
  const out = new Map<string, Discovered>()
  const projects = join(claudeDir, 'projects')
  let folders: string[]
  try {
    folders = readdirSync(projects)
  } catch {
    return out
  }
  for (const folder of folders) {
    const dir = join(projects, folder)
    let names: string[]
    try {
      if (!statSync(dir).isDirectory()) continue
      names = readdirSync(dir)
    } catch {
      continue
    }
    for (const name of names) {
      if (!name.endsWith('.jsonl') || name.length <= 6) continue
      const path = join(dir, name)
      let mtime: number
      try {
        const s = lstatSync(path)
        if (!s.isFile()) continue
        mtime = s.mtimeMs
      } catch {
        continue
      }
      const id = name.slice(0, -6)
      const had = out.get(id)
      if (!had || mtime > had.mtime) out.set(id, { id, path, mtime })
    }
  }
  return out
}

export type HeadAndEnd = { cwd: string | null; time: number | null; title: string | null; lastText: string | null }

const HEAD_FIRST = 64 * KB
const HEAD_STEP = 512 * KB
const PEEK_BYTES = 8 * MB
const HEAD_ENOUGH = 256 * KB
const END_SIZE = 64 * KB

function nonEmpty(v: unknown): string | null {
  return typeof v === 'string' && v ? v : null
}

function lastWords(line: any): string | null {
  if (!line || line.type !== 'assistant' || line.isSidechain || line.isApiErrorMessage) return null
  const m = line.message
  if (!m || m.model === '<synthetic>' || !Array.isArray(m.content)) return null
  let text: string | null = null
  for (const b of m.content) if (b?.type === 'text' && typeof b.text === 'string' && /\S/.test(b.text)) text = b.text
  return text
}

export function readHeadAndEnd(host: TranscriptsHost, path: string): HeadAndEnd {
  const found: HeadAndEnd = { cwd: null, time: null, title: null, lastText: null }
  const fresh = host.newParseState()
  let file: ReturnType<typeof openRegular> = null
  try {
    file = openRegular(path)
    if (!file) return found
    const { fd, size } = file

    // From the start, whole lines, in growing steps.
    let pos = 0
    let rest: Buffer = Buffer.alloc(0)
    let consumed = 0
    let want = HEAD_FIRST
    let done = false
    const take = (raw: Buffer): void => {
      consumed += raw.length + 1
      const line: any = parseLine(raw)
      if (!line || typeof line !== 'object') return
      if (found.cwd === null && nonEmpty(line.cwd)) found.cwd = line.cwd
      if (found.time === null && line.timestamp) {
        const t = Date.parse(line.timestamp)
        if (Number.isFinite(t)) found.time = t
      }
      try {
        host.feedLine(fresh, line)
      } catch {
        // a line the reader can't take is skipped
      }
    }
    const enough = (): boolean => found.cwd !== null && (!!fresh.firstPrompt || consumed >= HEAD_ENOUGH)
    while (!done && pos < size && pos < PEEK_BYTES) {
      const chunk = bytesAt(fd, pos, Math.min(want, PEEK_BYTES - pos))
      want = HEAD_STEP
      if (!chunk.length) break
      pos += chunk.length
      const { lines, rest: r } = splitLines(rest.length ? Buffer.concat([rest, chunk]) : chunk)
      rest = r
      for (const l of lines) {
        take(l)
        if (enough()) {
          done = true
          break
        }
      }
    }
    // The file's last line, when it has no newline yet and the whole file was read.
    if (!done && pos >= size && rest.length) take(rest)

    // From the end, newest line first.
    const start = Math.max(0, size - END_SIZE)
    const tail = bytesAt(fd, start, size - start)
    let lines = tail.toString('utf8').split('\n')
    if (start > 0) lines = lines.slice(1)
    let customTitle: string | null = null
    let aiTitle: string | null = null
    for (let i = lines.length - 1; i >= 0; i--) {
      const raw = lines[i]
      if (!raw.trim()) continue
      const wantCwd = found.cwd === null && raw.includes('"cwd"')
      const wantCustom = customTitle === null && raw.includes('custom-title')
      const wantAi = aiTitle === null && raw.includes('ai-title')
      const wantText = found.lastText === null && raw.includes('assistant')
      if (!wantCwd && !wantCustom && !wantAi && !wantText) continue
      const line: any = parseLine(raw)
      if (!line || typeof line !== 'object') continue
      if (wantCwd && nonEmpty(line.cwd)) found.cwd = line.cwd
      if (wantCustom && line.type === 'custom-title' && nonEmpty(line.customTitle)) customTitle = line.customTitle
      if (wantAi && line.type === 'ai-title' && nonEmpty(line.aiTitle)) aiTitle = line.aiTitle
      if (wantText) found.lastText = lastWords(line)
      if (found.cwd !== null && customTitle !== null && aiTitle !== null && found.lastText !== null) break
    }
    found.title = customTitle ?? (fresh.title || null) ?? aiTitle ?? host.namingTitle(host.fallbackTitle(fresh))
  } catch {
    // anything unreadable gives what was found so far
    if (found.title === null) {
      try {
        found.title = fresh.title || host.namingTitle(host.fallbackTitle(fresh))
      } catch {
        // nothing more
      }
    }
  } finally {
    if (file) closeSync(file.fd)
  }
  return found
}
