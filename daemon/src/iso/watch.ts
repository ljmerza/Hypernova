// The disk watch of an isolated session (docs/SECURITY-MODEL.md, "Isolated sessions"): every half second, the
// run's own folder (what Claude Code writes, the overlays' layers) in bytes and inodes, and the free space and
// free inodes of every file system it can write to. Past a limit, the container is stopped.
import { lstatSync, readdirSync, statfsSync } from 'node:fs'
import { join } from 'node:path'

export type WatchLimits = { bytes: number; inodes: number; floorBytes: number; floorInodes: number }

const MB = 1024 * 1024
/** The limits, from the server's environment when set (HYPERNOVA_ISO_DISK_MB, HYPERNOVA_ISO_INODES, HYPERNOVA_ISO_FLOOR_MB). */
export function limitsFromEnv(env: NodeJS.ProcessEnv = process.env): WatchLimits {
  const n = (v: string | undefined, d: number): number => (v !== undefined && /^\d+$/.test(v) ? Number(v) : d)
  return {
    bytes: n(env.HYPERNOVA_ISO_DISK_MB, 4096) * MB,
    inodes: n(env.HYPERNOVA_ISO_INODES, 200_000),
    floorBytes: n(env.HYPERNOVA_ISO_FLOOR_MB, 50 * 1024) * MB,
    floorInodes: 100_000,
  }
}

/** Bytes and inodes under [dir] (links not followed), stopping once past [cap] inodes. */
export function measure(dir: string, cap: number): { bytes: number; inodes: number } {
  let bytes = 0
  let inodes = 0
  const stack = [dir]
  while (stack.length > 0 && inodes <= cap) {
    const d = stack.pop()!
    let names: string[]
    try {
      names = readdirSync(d)
    } catch {
      continue
    }
    for (const n of names) {
      const p = join(d, n)
      try {
        const st = lstatSync(p)
        inodes++
        bytes += st.blocks * 512
        if (st.isDirectory()) stack.push(p)
      } catch {}
    }
  }
  return { bytes, inodes }
}

/** Why the session must stop now, or null. */
export function overLimit(runDir: string, writable: string[], l: WatchLimits): string | null {
  const m = measure(runDir, l.inodes)
  if (m.inodes > l.inodes) return 'too_many_files'
  if (m.bytes > l.bytes) return 'too_much_disk'
  for (const f of [runDir, ...writable]) {
    try {
      const s = statfsSync(f)
      if (s.bavail * s.bsize < l.floorBytes) return 'disk_nearly_full'
      if (s.files > 0 && s.ffree < l.floorInodes) return 'inodes_nearly_gone'
    } catch {}
  }
  return null
}

/** Watches until stopped; calls [stop] once with the reason. Returns the function that ends the watch. */
export function startWatch(o: { runDir: string; writable: string[]; limits: WatchLimits; every?: number; stop: (why: string) => void }): () => void {
  let done = false
  const t = setInterval(() => {
    if (done) return
    const why = overLimit(o.runDir, o.writable, o.limits)
    if (why) {
      done = true
      clearInterval(t)
      o.stop(why)
    }
  }, o.every ?? 500)
  t.unref()
  return () => {
    done = true
    clearInterval(t)
  }
}
