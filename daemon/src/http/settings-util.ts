// Small helpers for the settings piece: body shapes, waiting with a limit, comparing hosts.

/** The body as a plain object, or {} when it is anything else (null, an array, a number, …). */
export function obj(b: unknown): Record<string, any> {
  return b !== null && typeof b === 'object' && !Array.isArray(b) ? (b as Record<string, any>) : {}
}

/** Given: present and not null. */
export function given(v: unknown): boolean {
  return v !== undefined && v !== null
}

/**
 * `start()`'s answer, or null when it fails or doesn't answer within `ms`.
 * The timer is cleared as soon as it answers, so nothing lingers.
 */
export function within<T>(start: () => Promise<T> | T, ms: number): Promise<T | null> {
  return new Promise<T | null>((resolve) => {
    let done = false
    const finish = (v: T | null) => {
      if (done) return
      done = true
      clearTimeout(timer)
      resolve(v)
    }
    const timer = setTimeout(() => finish(null), ms)
    Promise.resolve()
      .then(start)
      .then(
        (v) => finish(v),
        () => finish(null),
      )
  })
}

const DEFAULT_PORTS: Record<string, string> = { 'http:': '80', 'https:': '443', 'ws:': '80', 'wss:': '443' }

/** `host:port` of an address, the host lower-cased and the port made explicit; null when it isn't an address. */
export function hostOnly(address: string): string | null {
  let u: URL
  try {
    u = new URL(address)
  } catch {
    return null
  }
  const name = u.hostname.toLowerCase()
  if (name === '') return null
  const port = u.port !== '' ? u.port : DEFAULT_PORTS[u.protocol]
  if (port === undefined) return null
  return `${name}:${port}`
}

/** The two addresses name the same host and port (case aside). Anything unreadable is never the same. */
export function sameHost(a: string, b: string): boolean {
  const ka = hostOnly(a)
  const kb = hostOnly(b)
  return ka !== null && kb !== null && ka === kb
}

/** A size in KB as the logs say it. */
export function kb(size: number): string {
  return `${Math.round(size / 1024)} KB`
}
