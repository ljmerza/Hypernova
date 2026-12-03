import type { IncomingMessage, ServerResponse } from 'node:http'

/** A refusal: the answer is `status` with `{ error: { code, message, ...extra } }`. */
export class Refusal extends Error {
  status: number
  code: string
  extra?: Record<string, unknown>
  constructor(status: number, code: string, message: string, extra?: Record<string, unknown>) {
    super(message)
    this.name = 'Refusal'
    this.status = status
    this.code = code
    if (extra !== undefined) this.extra = extra
  }
}

/** Writes `body` as JSON with `status`. Headers: exactly `content-type: application/json; charset=utf-8` and `cache-control: no-store` (plus what Node adds itself). */
export function answer(res: ServerResponse, status: number, body: unknown): void {
  const text = JSON.stringify(body) ?? 'null'
  res.statusCode = status
  res.setHeader('content-type', 'application/json; charset=utf-8')
  res.setHeader('cache-control', 'no-store')
  res.end(text)
}

const TWO_MIB = 2 * 1024 * 1024

function tooLarge(): Refusal {
  return new Refusal(413, 'too_large', 'That is too large.')
}

/** The whole body as bytes. Past `limit` bytes (default 2 MiB) it throws Refusal(413, 'too_large', …) as soon as the count passes the limit, without reading further. */
export function bodyBytes(req: IncomingMessage, limit: number = TWO_MIB): Promise<Buffer> {
  return new Promise<Buffer>((resolve, reject) => {
    // A declared length past the limit is refused before reading a byte.
    const declared = Number(req.headers['content-length'])
    if (Number.isFinite(declared) && declared > limit) {
      req.pause()
      reject(tooLarge())
      return
    }
    if (req.readableEnded) {
      resolve(Buffer.alloc(0))
      return
    }
    const chunks: Buffer[] = []
    let count = 0
    let settled = false
    const cleanup = () => {
      req.off('data', onData)
      req.off('end', onEnd)
      req.off('error', onError)
      req.off('aborted', onAborted)
      req.off('close', onClose)
    }
    const fail = (err: unknown) => {
      if (settled) return
      settled = true
      cleanup()
      reject(err)
    }
    const onData = (chunk: Buffer | string) => {
      if (settled) return
      const buf = typeof chunk === 'string' ? Buffer.from(chunk) : chunk
      count += buf.length
      if (count > limit) {
        req.pause()
        fail(tooLarge())
        return
      }
      chunks.push(buf)
    }
    const onEnd = () => {
      if (settled) return
      settled = true
      cleanup()
      resolve(Buffer.concat(chunks, count))
    }
    const onError = (err: Error) => fail(err)
    const onAborted = () => fail(new Refusal(400, 'aborted', 'The request was cut off.'))
    const onClose = () => {
      if (!req.complete) fail(new Refusal(400, 'aborted', 'The request was cut off.'))
    }
    req.on('data', onData)
    req.on('end', onEnd)
    req.on('error', onError)
    req.on('aborted', onAborted)
    req.on('close', onClose)
    req.resume()
  })
}

/** The body as JSON (limit 2 MiB). Empty body: `{}`. Not JSON: Refusal(400, 'bad_json', 'That request was not valid JSON.'). */
export async function bodyJson(req: IncomingMessage): Promise<any> {
  const bytes = await bodyBytes(req)
  const text = bytes.toString('utf8')
  if (text.trim() === '') return {}
  try {
    return JSON.parse(text)
  } catch {
    throw new Refusal(400, 'bad_json', 'That request was not valid JSON.')
  }
}

function firstHeader(v: string | string[] | undefined): string | undefined {
  const s = Array.isArray(v) ? v[0] : v
  if (s === undefined) return undefined
  const first = s.split(',')[0]!.trim()
  return first === '' ? undefined : first
}

/**
 * The address a client used to reach this server, as `<proto>://<host>`: host from the `x-forwarded-host`
 * header, else the `host` header, else `127.0.0.1:<fallbackPort>`; proto from `x-forwarded-proto`, else
 * `https` when the request's socket is TLS (its `encrypted` is true), else `http`.
 */
export function publicBase(req: IncomingMessage, fallbackPort: number): string {
  const host = firstHeader(req.headers['x-forwarded-host']) ?? firstHeader(req.headers.host) ?? `127.0.0.1:${fallbackPort}`
  const encrypted = (req.socket as { encrypted?: boolean } | undefined)?.encrypted === true
  const proto = firstHeader(req.headers['x-forwarded-proto']) ?? (encrypted ? 'https' : 'http')
  return `${proto}://${host}`
}

/** One request as a route sees it. */
export type Exchange = {
  req: IncomingMessage
  res: ServerResponse
  url: URL                 // the request's URL parsed against a dummy origin (only path and query matter)
  method: string           // the request's method, 'GET' when Node gives none
  path: string             // what routes match: the URL's path, after the replaced-session rule
  deviceId: string | null  // the paired device the bearer token names; null: none
  admin: boolean           // the owner's admin token counts for this request
  lan: boolean             // it came in on the local-network listener
  /** The JSON body as bodyJson reads it; read once, the same value on every call. */
  body(): Promise<any>
}

/** A route piece: answers the call and resolves true, or resolves false when the call isn't its own. Refusals are thrown. */
export type Route = (call: Exchange) => Promise<boolean>
