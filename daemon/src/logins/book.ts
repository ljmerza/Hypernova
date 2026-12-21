// The saved sign-ins of one engine, on disk: `<dir>/<engine>/<id>.json` for each (0600, in folders only the owner can enter) and
// `main.json` for the one marked main. A slot holds the sign-in's files whole, so it holds secrets: it is read by this server's
// own code only, never sent to an app and never logged (docs/SECURITY-MODEL.md, risk 31).
import { readdirSync } from 'node:fs'
import { join } from 'node:path'
import { dropFile, privateFolder, readText, writeKeeping } from './files.ts'
import type { Engine, Payload } from './engines.ts'

export type Slot = {
  v: 1
  id: string
  /** The order they were added in. */
  n: number
  name: string
  /** Whose sign-in it is, as the engine's adapter tells it. */
  key: string
  email: string | null
  /** When its sign-in was last kept (saved, or saved back before a switch). */
  savedAt: number
  payload: Payload
}

const ID = /^[0-9a-f]{12}$/
const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

function readSlot(raw: string | null, id: string): Slot | null {
  if (raw === null) return null
  try {
    const v: unknown = JSON.parse(raw)
    if (!isObj(v) || v.id !== id || typeof v.name !== 'string' || typeof v.key !== 'string' || !isObj(v.payload)) return null
    const payload: Payload = {}
    for (const [k, t] of Object.entries(v.payload)) if (typeof t === 'string') payload[k] = t
    return {
      v: 1, id, n: typeof v.n === 'number' ? v.n : 0, name: v.name, key: v.key, email: typeof v.email === 'string' ? v.email : null,
      savedAt: typeof v.savedAt === 'number' ? v.savedAt : 0, payload,
    }
  } catch {
    return null
  }
}

export type Book = {
  list(): Slot[]
  put(slot: Slot): void
  drop(id: string): void
  main(): string | null
  setMain(id: string | null): void
  nextN(): number
}

export function openBook(dir: string, engine: Engine): Book {
  const folder = join(dir, engine)
  const file = (id: string) => join(folder, `${id}.json`)
  const ensure = () => {
    privateFolder(dir)
    privateFolder(folder)
  }
  const list = (): Slot[] => {
    let names: string[]
    try {
      names = readdirSync(folder)
    } catch {
      return []
    }
    const out: Slot[] = []
    for (const name of names) {
      const id = name.endsWith('.json') ? name.slice(0, -5) : ''
      if (!ID.test(id)) continue
      let slot: Slot | null = null
      try {
        slot = readSlot(readText(file(id)), id)
      } catch {
        slot = null
      }
      if (slot) out.push(slot)
    }
    return out.sort((a, b) => a.n - b.n || a.id.localeCompare(b.id))
  }
  return {
    list,
    put: (slot) => {
      ensure()
      writeKeeping(file(slot.id), JSON.stringify(slot) + '\n', 0o600)
    },
    drop: (id) => {
      if (ID.test(id)) dropFile(file(id))
    },
    main: () => {
      try {
        const v: unknown = JSON.parse(readText(join(folder, 'main.json')) ?? 'null')
        const id = isObj(v) && typeof v.id === 'string' ? v.id : null
        return id !== null && list().some((s) => s.id === id) ? id : null
      } catch {
        return null
      }
    },
    setMain: (id) => {
      ensure()
      if (id === null) dropFile(join(folder, 'main.json'))
      else writeKeeping(join(folder, 'main.json'), JSON.stringify({ id }) + '\n', 0o600)
    },
    nextN: () => list().reduce((m, s) => Math.max(m, s.n), 0) + 1,
  }
}

export const isSlotId = (v: string): boolean => ID.test(v)
