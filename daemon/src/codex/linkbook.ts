// The switches.json store: which session a conversation came from and went on in.

export type LinkBook = {
  linkOf(id: string): { from: string | null; to: string | null }
  addLink(from: string, to: string): void
  chainBefore(id: string, max?: number): string[]
}

const isObject = (v: unknown): v is Record<string, any> => !!v && typeof v === 'object' && !Array.isArray(v)

export function openLinkBook(
  path: string,
  read: <T>(p: string, fb: T) => T,
  write: (p: string, v: unknown) => void,
): LinkBook {
  let loaded: unknown
  try { loaded = read<unknown>(path, {}) } catch { loaded = {} }
  const links: Record<string, any> = isObject(loaded) ? loaded : {}

  function linkOf(id: string): { from: string | null; to: string | null } {
    const l = Object.hasOwn(links, id) ? links[id] : undefined
    if (!isObject(l)) return { from: null, to: null }
    return { from: typeof l.from === 'string' ? l.from : null, to: typeof l.to === 'string' ? l.to : null }
  }

  function addLink(from: string, to: string): void {
    links[from] = { ...(isObject(links[from]) ? links[from] : {}), to }
    links[to] = { ...(isObject(links[to]) ? links[to] : {}), from }
    write(path, links)
  }

  function chainBefore(id: string, max: number = 10): string[] {
    const out: string[] = []
    const seen = new Set([id])
    let cur = linkOf(id).from
    while (cur !== null && !seen.has(cur) && out.length < max) {
      out.push(cur)
      seen.add(cur)
      cur = linkOf(cur).from
    }
    return out
  }

  return { linkOf, addLink, chainBefore }
}
