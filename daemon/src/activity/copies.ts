// Recognising lines copied between transcript files (forks, resumes), with or without `forkedFrom`.
// A line (by `uuid`) or an assistant message (by `message.id`) belongs to the oldest file holding it.
// Only 53-bit hashes of the ids are kept, never the text.

/** Who holds an id. One per file path (kept across re-reads), or a ghost for a file that vanished. */
export type Claimant = {
  path: string
  name: string // file name, the tie-breaker
  headTs: number // timestamp of the file's first timestamped line; Infinity until known
  headMarked: boolean // that first line carried `forkedFrom`: the file is a fork, so it is the newer of a tie
  ghost: boolean
}

/** cyrb53: a fast 53-bit string hash. */
export function hashId(text: string, seed = 0): number {
  let h1 = 0xdeadbeef ^ seed
  let h2 = 0x41c6ce57 ^ seed
  for (let i = 0; i < text.length; i++) {
    const ch = text.charCodeAt(i)
    h1 = Math.imul(h1 ^ ch, 2654435761)
    h2 = Math.imul(h2 ^ ch, 1597334677)
  }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909)
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909)
  return 4294967296 * (2097151 & h2) + (h1 >>> 0)
}

export const lineKey = (uuid: string): number => hashId(`u:${uuid}`)
export const messageKey = (id: string): number => hashId(`m:${id}`)

/** Is `a` older than `b`? First line's timestamp, then a fork's marked first line is newer, then file name. */
export function isOlder(a: Claimant, b: Claimant): boolean {
  if (a === b) return false
  if (a.headTs !== b.headTs) return a.headTs < b.headTs
  if (a.headMarked !== b.headMarked) return !a.headMarked
  if (a.name !== b.name) return a.name < b.name
  if (a.ghost || b.ghost) return false // the same file seen again: neither is older
  return a.path < b.path
}

/**
 * A persisted record of ids a file judged copied, grouped by the age of the file holding them. It lets the copies
 * stay copies after a restart even when the older file has vanished meanwhile. Ids are 32-bit hashes, base64-packed:
 * they are only ever tested against the lines of that one file, so collisions are negligible.
 */
export type GhostEntry = { at: number; name: string; marked: boolean; ids: string }

const low32 = (key: number): number => key >>> 0

function packIds(keys: number[]): string {
  const arr = new Uint32Array([...new Set(keys.map(low32))].sort((a, b) => a - b))
  return Buffer.from(arr.buffer, arr.byteOffset, arr.byteLength).toString('base64')
}
function unpackIds(text: string): Set<number> {
  const buf = Buffer.from(text, 'base64')
  const out = new Set<number>()
  for (let i = 0; i + 4 <= buf.length; i += 4) out.add(buf.readUInt32LE(i))
  return out
}

export class Ownership {
  private owners = new Map<number, Claimant>()
  private claimants = new Map<string, Claimant>()
  private ghosts = new Map<string, { c: Claimant; ids: Set<number> }[]>()
  /** Paths whose counts were made with an ownership that has since changed: read them again. */
  stale = new Set<string>()
  allStale = false

  claimant(path: string, name: string): Claimant {
    let c = this.claimants.get(path)
    if (!c) this.claimants.set(path, (c = { path, name, headTs: Infinity, headMarked: false, ghost: false }))
    return c
  }

  /** Sets a file's age. 'changed' (a replaced file with another first line) makes every file be read again. */
  setHead(c: Claimant, ts: number, marked: boolean): 'same' | 'first' | 'changed' {
    if (c.headTs === ts && c.headMarked === marked) return 'same'
    const had = c.headTs !== Infinity
    c.headTs = ts
    c.headMarked = marked
    if (had) this.allStale = true
    return had ? 'changed' : 'first'
  }

  /** The older file holding this id, if any: one present, one seen earlier that vanished, or one remembered. */
  olderHolder(c: Claimant, key: number): Claimant | undefined {
    const o = this.owners.get(key)
    if (o !== undefined && isOlder(o, c)) return o
    const remembered = this.ghosts.get(c.path)
    if (remembered) {
      const k = low32(key)
      for (const g of remembered) if (g.ids.has(k) && isOlder(g.c, c)) return g.c
    }
    return undefined
  }

  /** Records that `c` holds this id. If a newer file had counted it as its own, that file must be read again. */
  claim(c: Claimant, key: number): void {
    const o = this.owners.get(key)
    if (o === c) return
    if (o === undefined) { this.owners.set(key, c); return }
    if (!isOlder(c, o)) return
    if (!o.ghost) this.stale.add(o.path)
    this.owners.set(key, c)
  }

  /** Restores, for one file, the ids it judged copied before a restart. */
  loadGhosts(path: string, entries: GhostEntry[]): void {
    const list = entries.map((e) => ({
      c: { path: '', name: e.name, headTs: e.at, headMarked: e.marked, ghost: true },
      ids: unpackIds(e.ids),
    }))
    if (list.length > 0) this.ghosts.set(path, list)
  }

  /** Drops what was remembered for a file that is gone. */
  forget(path: string): void {
    this.ghosts.delete(path)
  }

  /** What to persist for one file: the ids it judged copied, grouped by the holder's age. */
  ghostEntries(foreign: Map<number, Claimant>): GhostEntry[] {
    const groups = new Map<string, { c: Claimant; keys: number[] }>()
    for (const [key, o] of foreign) {
      if (!Number.isFinite(o.headTs)) continue
      const gk = `${o.headTs}\u0000${o.headMarked ? 1 : 0}\u0000${o.name}`
      let g = groups.get(gk)
      if (!g) groups.set(gk, (g = { c: o, keys: [] }))
      g.keys.push(key)
    }
    const out: GhostEntry[] = []
    for (const { c, keys } of groups.values()) out.push({ at: c.headTs, name: c.name, marked: c.headMarked, ids: packIds(keys) })
    out.sort((a, b) => a.at - b.at || (a.name < b.name ? -1 : a.name > b.name ? 1 : 0) || Number(a.marked) - Number(b.marked))
    return out
  }
}
