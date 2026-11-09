// The codex-threads.json store. Records are kept as loaded so unknown fields survive a save.
import type { ThreadRecord } from './contract.ts'

export const OFFERED_MODES: readonly string[] = Object.freeze(['read-only', 'workspace-write'])

export type ThreadBook = {
  list(): ThreadRecord[]
  get(id: string): ThreadRecord | undefined
  has(id: string): boolean
  save(t: ThreadRecord): ThreadRecord
  drop(id: string): void
  patch(id: string, changes: Partial<ThreadRecord>): ThreadRecord | null
}

export function openThreadBook(
  path: string,
  read: <T>(p: string, fb: T) => T,
  write: (p: string, v: unknown) => void,
): ThreadBook {
  let loaded: unknown
  try { loaded = read<unknown>(path, []) } catch { loaded = [] }
  const records: ThreadRecord[] = Array.isArray(loaded)
    ? loaded.filter((r): r is ThreadRecord => !!r && typeof r === 'object' && !Array.isArray(r) && typeof (r as any).id === 'string')
    : []

  const store = () => write(path, records)
  const indexOf = (id: string) => records.findIndex((r) => r.id === id)

  return {
    list: () => [...records],
    get: (id) => records.find((r) => r.id === id),
    has: (id) => indexOf(id) >= 0,
    save(t) {
      const i = indexOf(t.id)
      if (i >= 0) records.splice(i, 1)
      records.push(t)
      store()
      return t
    },
    drop(id) {
      const i = indexOf(id)
      if (i < 0) return
      records.splice(i, 1)
      store()
    },
    patch(id, changes) {
      const r = records.find((x) => x.id === id)
      if (!r) return null
      Object.assign(r, changes)
      store()
      return r
    },
  }
}
