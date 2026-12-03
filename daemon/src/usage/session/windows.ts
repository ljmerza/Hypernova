/**
 * Learned context windows: per model id, the window Claude Code's status line reports.
 * Kept in memory and in one file (the host's `windowsFile`), the only file this module writes.
 * Nothing here throws to the caller: a failed read is an empty file, a failed write is retried
 * on the next change, and what was learned keeps serving from memory either way.
 */
import * as fs from 'node:fs'
import * as path from 'node:path'

/** Model ids kept. Past that, the one learned from the oldest file is dropped. */
export const MAX_LEARNED = 64
/** A windows file larger than this is treated as empty. */
export const MAX_WINDOWS_FILE = 64 * 1024
/** A status line file larger than this isn't read. */
export const MAX_STATUS_FILE = 1024 * 1024
/** A folder pass happens on the first call, then at most this often. */
export const PASS_EVERY_MS = 60_000
/** Status line files read by one folder pass at most. */
export const MAX_PASS_READS = 2000

const ID_RE = /^[a-z0-9.\-_:/@[\]]{1,128}$/

/** A model id that may be learned and saved: 1 to 128 of lower-case letters, digits and `. - _ : / @ [ ]`. */
export function validModelId(v: unknown): v is string {
  return typeof v === 'string' && ID_RE.test(v)
}

/** A window that may be learned: a whole number from 1,000 to 100,000,000. */
export function validWindow(v: unknown): v is number {
  return typeof v === 'number' && Number.isInteger(v) && v >= 1000 && v <= 100_000_000
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

/** What a status line file teaches, if anything: its model id (lower case) and window. */
export function lessonOf(parsed: unknown): { model: string; window: number } | null {
  if (!isObject(parsed) || !isObject(parsed.model) || !isObject(parsed.context_window)) return null
  const id = parsed.model.id
  const window = parsed.context_window.context_window_size
  if (typeof id !== 'string' || !validWindow(window)) return null
  const model = id.toLowerCase()
  return validModelId(model) ? { model, window } : null
}

/** One learned window, and the modification time of the file it was learned from. */
type SizeMark = { window: number; from: number }

/** The file's shape: `{ "version": 1, "windows": { "<model id>": { "window": n, "from": ms } } }`. */
type FileShape = { version: 1; windows: Record<string, SizeMark> }

export class LearnedWindows {
  readonly file: string
  private entries = new Map<string, SizeMark>()
  private loaded = false
  /** Memory holds something the file doesn't (a change not yet written, or a failed write). */
  private dirty = false

  constructor(file: string) {
    this.file = file
  }

  /** Read the file, once. Anything wrong with it is an empty file; wrong entries are skipped. */
  load(): void {
    if (this.loaded) return
    this.loaded = true
    let parsed: unknown
    try {
      const st = fs.statSync(this.file)
      if (!st.isFile() || st.size > MAX_WINDOWS_FILE) return
      const text = fs.readFileSync(this.file, 'utf8')
      if (Buffer.byteLength(text) > MAX_WINDOWS_FILE) return
      parsed = JSON.parse(text)
    } catch {
      return
    }
    if (!isObject(parsed) || !isObject(parsed.windows)) return
    for (const [model, e] of Object.entries(parsed.windows)) {
      if (this.entries.size >= MAX_LEARNED) break
      if (!validModelId(model) || !isObject(e) || !validWindow(e.window)) continue
      const from = typeof e.from === 'number' && Number.isFinite(e.from) && e.from >= 0 ? e.from : 0
      this.entries.set(model, { window: e.window, from })
    }
  }

  /** The learned window of a (lower-case) model id, if any. */
  get(model: string): number | null {
    return this.entries.get(model)?.window ?? null
  }

  get size(): number {
    return this.entries.size
  }

  /**
   * Learn that `model` (lower case) has `window`, from a file modified at `from`. True when what's
   * learned changed: a new model id kept, or another window for one. A model's window changes only
   * when a file modified later than the one it was learned from says otherwise.
   */
  learn(model: string, window: number, from: number): boolean {
    if (!validModelId(model) || !validWindow(window)) return false
    const e = this.entries.get(model)
    if (e) {
      if (from <= e.from) return false
      e.from = from
      if (e.window === window) return false // the same window, from a newer file: nothing to write
      e.window = window
      this.dirty = true
      return true
    }
    this.entries.set(model, { window, from })
    if (this.entries.size > MAX_LEARNED) {
      let oldest: string | null = null
      let oldestFrom = Infinity
      for (const [k, v] of this.entries) if (v.from < oldestFrom) { oldest = k; oldestFrom = v.from }
      this.entries.delete(oldest!)
      if (oldest === model) return false // it was itself learned from the oldest file
    }
    this.dirty = true
    return true
  }

  /** Write the file when memory holds something it doesn't. Atomic: a temporary file, renamed over it. */
  save(): void {
    if (!this.dirty) return
    const windows: Record<string, SizeMark> = {}
    for (const [k, v] of this.entries) windows[k] = { window: v.window, from: v.from }
    const body: FileShape = { version: 1, windows }
    const dir = path.dirname(this.file)
    const tmp = path.join(dir, `.${path.basename(this.file)}.${process.pid}.${Math.random().toString(36).slice(2)}.tmp`)
    try {
      fs.mkdirSync(dir, { recursive: true, mode: 0o700 })
      fs.writeFileSync(tmp, JSON.stringify(body) + '\n', { mode: 0o600, flag: 'wx' })
      fs.renameSync(tmp, this.file)
      this.dirty = false
    } catch {
      try { fs.unlinkSync(tmp) } catch { /* it wasn't made */ }
    }
  }
}
