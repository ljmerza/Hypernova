// Stand-in hosts and the safety guard every test file runs under.
import assert from 'node:assert/strict'
import { after } from 'node:test'
import type { HttpGet } from '../../src/providers/contract.ts'

/** Anything that must never be logged, kept or returned: keys, labels, body markers. */
export const SECRETS = new Set<string>()
export function secret<T extends string>(s: T): T {
  SECRETS.add(s)
  return s
}
/** Put in every answer body a stand-in gives, so a body that leaks is caught. */
export const BODY_MARKER = secret('BODY-MARKER-7f3a9c')

/** Each key, and the only addresses (href) it may ever go to. */
export const KEY_HOMES = new Map<string, Set<string>>()
export function keyFor(key: string, ...homes: string[]): string {
  secret(key)
  const set = KEY_HOMES.get(key) ?? new Set<string>()
  for (const h of homes) set.add(h)
  KEY_HOMES.set(key, set)
  return key
}

export const violations: string[] = []

function containsSecret(text: string): string | null {
  for (const s of SECRETS) if (text.includes(s)) return s
  return null
}

/** What's wrong with one request, by the job's rules ([] when nothing). */
export function requestProblems(url: unknown, init: RequestInit | undefined): string[] {
  const out: string[] = []
  if (!(url instanceof URL)) out.push('url is not a URL')
  const href = url instanceof URL ? url.href : String(url)
  if (url instanceof URL) {
    if (url.protocol !== 'http:' && url.protocol !== 'https:') out.push(`not http(s): ${url.protocol}`)
    if (url.username !== '' || url.password !== '') out.push('address carries a user name or password')
  }
  if (!init) return [...out, 'no init']
  if (init.redirect !== 'error') out.push(`redirect is ${String(init.redirect)}`)
  if ((init.method ?? 'GET') !== 'GET') out.push(`method ${init.method}`)
  if (!(init.signal instanceof AbortSignal)) out.push('no time limit signal')
  if (init.body !== undefined && init.body !== null) out.push('a body was sent')
  const h = init.headers
  if (typeof h !== 'object' || h === null || Object.getPrototypeOf(h) !== Object.prototype) {
    out.push('headers are not a plain object')
    return out
  }
  const headers = h as Record<string, string>
  for (const k of Object.keys(headers)) if (k !== k.toLowerCase()) out.push(`header name not lower-case: ${k}`)
  // Every header value: a registered key may appear only when this address is that key's home.
  for (const [name, value] of Object.entries(headers)) {
    for (const [key, homes] of KEY_HOMES) {
      if (String(value).includes(key) && !homes.has(href)) out.push(`key sent to ${href} in ${name}`)
    }
    if (!/^(accept|authorization|x-api-key|anthropic-version)$/.test(name)) out.push(`unexpected header ${name}`)
  }
  for (const key of KEY_HOMES.keys()) if (href.includes(key)) out.push('key in the address')
  return out
}

export type Recorded = { url: URL; init: RequestInit; headers: Record<string, string> }
export type Canned = Response | Error | (() => Response | Error | Promise<Response | Error>)

/** A stand-in fetch: answers by `answer(call)`, records every call, and rejects any request breaking a rule. */
export function standInFetch(answer: (call: Recorded) => Canned | Promise<Canned>): HttpGet & { calls: Recorded[] } {
  const calls: Recorded[] = []
  const f = (async (url: URL, init: RequestInit) => {
    const problems = requestProblems(url, init)
    if (problems.length) {
      violations.push(...problems)
      throw new assert.AssertionError({ message: problems.join('; ') })
    }
    const call: Recorded = { url, init, headers: init.headers as Record<string, string> }
    calls.push(call)
    let a = await answer(call)
    if (typeof a === 'function') a = await a()
    if (a instanceof Error) throw a
    return a
  }) as HttpGet & { calls: Recorded[] }
  f.calls = calls
  return f
}

export function json(status: number, body: unknown): Response {
  const withMarker = typeof body === 'object' && body !== null && !Array.isArray(body)
    ? { ...(body as object), note: BODY_MARKER }
    : body
  return new Response(JSON.stringify(withMarker), { status, headers: { 'content-type': 'application/json' } })
}

export function text(status: number, s: string = `not json ${BODY_MARKER}`): Response {
  return new Response(s, { status })
}

export function namedError(name: string): Error {
  const e = new Error(`failure while talking ${BODY_MARKER}`)
  e.name = name
  return e
}

/** A stand-in log: keeps lines as strings, and flags any line carrying a secret. */
export function logSink(): { log: (...parts: unknown[]) => void; lines: string[] } {
  const lines: string[] = []
  return {
    lines,
    log: (...parts: unknown[]) => {
      const line = parts.map(p => (typeof p === 'string' ? p : safeStringify(p))).join(' ')
      const s = containsSecret(line)
      if (s !== null) violations.push(`a secret was logged: ${line.replace(s, '<secret>')}`)
      lines.push(line)
    },
  }
}

function safeStringify(v: unknown): string {
  try {
    if (v instanceof Error) return `${v.name}: ${v.message} ${v.stack ?? ''}`
    return JSON.stringify(v) ?? String(v)
  } catch {
    return String(v)
  }
}

/** Fails when anything returned or kept carries a secret. */
export function assertClean(value: unknown, what = 'value'): void {
  const s = containsSecret(safeStringify(value))
  assert.equal(s, null, `${what} carries a secret`)
}

/** The host's providerUrl: `{baseUrl}/v1/<path>` for a valid http(s) address with no user name or password, else null. */
export function backendUrl(baseUrl: string, path: 'key' | 'models'): URL | null {
  let u: URL
  try { u = new URL(baseUrl) } catch { return null }
  if (u.protocol !== 'http:' && u.protocol !== 'https:') return null
  if (u.username || u.password) return null
  u.search = ''
  u.hash = ''
  u.pathname = u.pathname.replace(/\/+$/, '') + '/v1/' + path
  return u
}

/** Lets every pending promise, stream read and immediate run. */
export async function flush(rounds = 10): Promise<void> {
  for (let i = 0; i < rounds; i++) await new Promise<void>(r => setImmediate(r))
}

/** A promise with its resolve outside. */
export function deferred<T>(): { promise: Promise<T>; resolve: (v: T) => void; reject: (e: unknown) => void } {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((a, b) => { resolve = a; reject = b })
  return { promise, resolve, reject }
}

/** Every test file calls this: at its end, no rule was broken by any request or log line in it. */
export function guard(): void {
  after(() => {
    assert.deepEqual(violations, [], 'safety rules broken')
  })
}
