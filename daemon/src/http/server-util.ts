import { createHash, createHmac, timingSafeEqual } from 'node:crypto'
import type { IncomingMessage } from 'node:http'

/** Constant-time string equality: both sides are hashed first, so neither length nor content leaks. */
export function sameSecret(a: string, b: string): boolean {
  const ha = createHash('sha256').update(a, 'utf8').digest()
  const hb = createHash('sha256').update(b, 'utf8').digest()
  return timingSafeEqual(ha, hb) && a.length === b.length
}

/** The bearer token of an `authorization` header: exactly `Bearer ` then the rest. Empty: none. */
export function bearerOf(header: string | string[] | undefined): string | null {
  if (typeof header !== 'string') return null
  if (!header.startsWith('Bearer ')) return null
  const token = header.slice(7)
  return token === '' ? null : token
}

/** True when `token` is a non-empty match for a non-empty admin token. */
export function isAdminToken(token: string | null, adminToken: string): boolean {
  if (token === null || token === '') return false
  if (typeof adminToken !== 'string' || adminToken === '') return false
  return sameSecret(token, adminToken)
}

/** Not through a proxy: no `x-forwarded-for` header at all. */
export function noProxy(req: IncomingMessage): boolean {
  return req.headers['x-forwarded-for'] === undefined
}

/** The checklist key: a one-way function (HMAC-SHA256 keyed by the admin token) cut to 32 hex characters. */
export function qaKeyFor(adminToken: string): string {
  return createHmac('sha256', adminToken).update('hypernova checklist key v1').digest('hex').slice(0, 32)
}

/** The request's URL parsed against a dummy origin. A leading `//` stays part of the path. */
export function parseUrl(raw: string | undefined): URL {
  const DUMMY = 'http://in.invalid'
  const s = raw ?? '/'
  try {
    if (s.startsWith('/')) return new URL(DUMMY + s)
    const abs = new URL(s)
    return new URL(DUMMY + abs.pathname + abs.search)
  } catch {
    return new URL(DUMMY + '/')
  }
}

export const NAME = /^[A-Za-z0-9_-]+$/

/** How many characters at the head of a feed message `messageType` looks at: `{"topic":"` plus a 40-character word and its quote. */
export const TYPE_HEAD = 51

/**
 * The `topic` word at the head of a JSON text, read without parsing it; `other` when there is none.
 * A word is 1 to 40 letters, digits, `_`, `-` or `.` (the wire's topics are dotted: `beat.sent`).
 */
export function messageType(head: string): string {
  const m = /^\{"topic":"([A-Za-z0-9_.-]{1,40})"/.exec(head.slice(0, TYPE_HEAD))
  return m ? m[1]! : 'other'
}

/** Error answers on an `/api/…` path take the wire's new shape; every other path keeps today's. */
export function isApiPath(path: string): boolean {
  return path === '/api' || path.startsWith('/api/')
}

/** This piece's own error codes (the kit's included) and their new names on the wire (kind `error` rows). */
const NEW_CODES: Record<string, string> = {
  not_found: 'nothing_there',
  unauthorized: 'not_signed',
  device_cert_required: 'certificate_needed',
  wrong_device: 'other_phone',
  error: 'failure_inside',
  too_large: 'oversized',
  bad_json: 'unparsable_text',
  aborted: 'called_off',
}

/** The error body for `path`: `{ refusal: { cause, sentence, ...extra } }` on `/api/…`, else `{ error: { code, message, ...extra } }`. */
export function errorBody(path: string, code: string, message: string, extra: Record<string, unknown>): unknown {
  if (isApiPath(path)) return { refusal: { cause: NEW_CODES[code] ?? code, sentence: message, ...extra } }
  return { error: { code, message, ...extra } }
}

/** The `Protocol` header's verdict against the host's number: null when it matches, else the refusal's code. */
export function protocolVerdict(header: string | string[] | undefined, ours: number): 'app_too_old' | 'server_too_old' | null {
  if (typeof header !== 'string' || !/^[0-9]+$/.test(header)) return 'app_too_old'
  const theirs = Number(header)
  if (!Number.isSafeInteger(theirs)) return 'server_too_old'
  if (theirs === ours) return null
  return theirs < ours ? 'app_too_old' : 'server_too_old'
}

export const PROTOCOL_SENTENCES = {
  app_too_old: 'This server speaks a newer protocol than this app. Update the app to use it.',
  server_too_old: 'This app speaks a newer protocol than this server. Update the server to use it.',
} as const

/** A close reason with each run of white space as `_`. */
export function scrubReason(reason: string): string {
  return reason.replace(/\s+/g, '_')
}

/** The `hn_preview` cookie's token, when the cookie header carries a well-formed one. */
export function previewCookie(header: string | string[] | undefined): string | null {
  const all = Array.isArray(header) ? header.join('; ') : header
  if (typeof all !== 'string') return null
  for (const part of all.split(';')) {
    const p = part.trim()
    if (!p.startsWith('hn_preview=')) continue
    const v = p.slice('hn_preview='.length)
    if (NAME.test(v)) return v
  }
  return null
}

/** Whether the request still has body bytes the server hasn't read. */
export function bodyUnread(req: IncomingMessage): boolean {
  if (req.complete) return false
  const len = req.headers['content-length']
  if (len !== undefined) return Number(len) > 0
  return req.headers['transfer-encoding'] !== undefined
}
