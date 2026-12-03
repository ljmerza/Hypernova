import { createHash } from 'node:crypto'
import { closeSync, openSync, readFileSync, readSync, readdirSync, statSync } from 'node:fs'
import { join } from 'node:path'

export type ApkFile = { full: string; size: number; mtime: number }

function fileAt(full: string): ApkFile | null {
  try {
    const st = statSync(full)
    if (!st.isFile()) return null
    return { full, size: st.size, mtime: st.mtimeMs }
  } catch {
    return null
  }
}

/** The APK: own, then bundled, then (unless skipped) the dev folder's `.apk` files, newest modified first. */
export function locateApk(places: { own: string; bundled: string; devDir: string }, skipDev: boolean): ApkFile | null {
  for (const p of [places.own, places.bundled]) {
    if (!p) continue
    const f = fileAt(p)
    if (f) return f
  }
  if (skipDev || !places.devDir) return null
  let names: string[]
  try {
    names = readdirSync(places.devDir)
  } catch {
    return null
  }
  const builds = names
    .filter(n => n.endsWith('.apk'))
    .map(n => fileAt(join(places.devDir, n)))
    .filter((f): f is ApkFile => f !== null)
    .sort((a, b) => b.mtime - a.mtime || (a.full < b.full ? -1 : a.full > b.full ? 1 : 0))
  return builds[0] ?? null
}

/** The `.json` beside an APK: same name, `.json` instead of `.apk`. */
export function sidecarPath(apk: string): string {
  return apk.endsWith('.apk') ? apk.slice(0, -4) + '.json' : apk + '.json'
}

export function readAppInfo(apk: string): { versionCode: number; versionName: string } | null {
  try {
    const j: unknown = JSON.parse(readFileSync(sidecarPath(apk), 'utf8'))
    if (j === null || typeof j !== 'object') return null
    const o = j as Record<string, unknown>
    if (typeof o.versionCode !== 'number' || !Number.isFinite(o.versionCode)) return null
    const vn = o.versionName
    return { versionCode: o.versionCode, versionName: vn === undefined || vn === null ? '' : String(vn) }
  } catch {
    return null
  }
}

/** SHA-256 hex of a file, read in pieces. */
export function hashFile(full: string): string {
  const h = createHash('sha256')
  const fd = openSync(full, 'r')
  try {
    const buf = Buffer.alloc(1 << 20)
    for (;;) {
      const n = readSync(fd, buf, 0, buf.length, null)
      if (n <= 0) break
      h.update(buf.subarray(0, n))
    }
  } finally {
    closeSync(fd)
  }
  return h.digest('hex')
}

/** Hashes a file once and keeps the answer while its path, size and modified time stay the same. */
export class HashCache {
  #key = ''
  #hash = ''
  /** How many times a file was actually hashed (tests read it). */
  computed = 0

  get(f: ApkFile): string {
    const key = JSON.stringify([f.full, f.size, f.mtime])
    if (key !== this.#key) {
      this.#hash = hashFile(f.full)
      this.#key = key
      this.computed++
    }
    return this.#hash
  }
}
