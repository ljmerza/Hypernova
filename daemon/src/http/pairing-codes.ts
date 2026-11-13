import { createHash } from 'node:crypto'

/** How long a pairing code lives, from when it's made. */
export const CODE_LIFE_MS = 10 * 60 * 1000

export function sha256Hex(text: string): string {
  return createHash('sha256').update(text, 'utf8').digest('hex')
}

/**
 * The pairing codes being shown. Only the SHA-256 (hex) of each code is kept, never the code.
 * A code is live while now < expiresAt; expired ones are dropped whenever codes are looked at.
 */
export class CodeStore {
  #kept = new Map<string, number>() // sha256 hex -> expiresAt (ms)
  #now: () => number

  constructor(now: () => number) {
    this.#now = now
  }

  #sweep(): void {
    const now = this.#now()
    for (const [hash, expiresAt] of this.#kept) {
      if (now >= expiresAt) this.#kept.delete(hash)
    }
  }

  /** Keeps a new code (as its hash) and returns its expiry. */
  add(code: string): number {
    this.#sweep()
    const expiresAt = this.#now() + CODE_LIFE_MS
    this.#kept.set(sha256Hex(code), expiresAt)
    return expiresAt
  }

  isLive(code: string): boolean {
    this.#sweep()
    if (typeof code !== 'string' || code === '') return false
    return this.#kept.has(sha256Hex(code))
  }

  /** Ends the code if it's live; true when it was. */
  take(code: string): boolean {
    if (!this.isLive(code)) return false
    return this.#kept.delete(sha256Hex(code))
  }

  anyLive(): boolean {
    this.#sweep()
    return this.#kept.size > 0
  }

  /** With a code: ends that one (1 if it was kept, else 0). With none: ends all, returns how many. */
  cancel(code?: string | null): number {
    this.#sweep()
    if (code === undefined || code === null || code === '') {
      const n = this.#kept.size
      this.#kept.clear()
      return n
    }
    return this.#kept.delete(sha256Hex(code)) ? 1 : 0
  }

  /** For tests: exactly what is kept (hashes and expiries). */
  snapshot(): Array<{ hash: string; expiresAt: number }> {
    return [...this.#kept].map(([hash, expiresAt]) => ({ hash, expiresAt }))
  }
}

/** Test-only view: the code store behind a Pairing, so tests can prove only hashes are kept. */
export const codeStores = new WeakMap<object, CodeStore>()

export function keptCodesOf(pairing: object): Array<{ hash: string; expiresAt: number }> {
  const store = codeStores.get(pairing)
  if (!store) throw new Error('not a Pairing')
  return store.snapshot()
}
