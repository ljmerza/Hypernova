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

/** The `t` word at the head of a JSON text, read without parsing it; `other` when there is none. */
export function messageType(head: string): string {
  const m = /^\{"t":"([A-Za-z0-9_-]{1,40})"/.exec(head.slice(0, 50))
  return m ? m[1]! : 'other'
}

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
