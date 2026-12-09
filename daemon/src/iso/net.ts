// The addresses an isolated session's firewall treats apart from the fixed ranges: this server's own (refused on the
// internet only; with the local network, open like any machine on it but for Hypernova's own ports and file sharing),
// and the home's public addresses (a router's NAT
// hairpin would turn a connection to them into one from the LAN). The public one is looked up by the server itself
// (the owner's choice, 2026-12-08): one plain HTTPS GET to a well-known what's-my-IP service, ADDRESS_SERVICE, with a
// generic user agent and nothing else of ours. It's kept on disk, asked again when older than ten minutes, and the last
// one is kept when a lookup fails. The owner's setting `isolatedHomeAddresses` (addresses, or names such as a
// dynamic-DNS name, resolved here) overrides it: then nothing outside is asked.
import { networkInterfaces } from 'node:os'
import { lookup } from 'node:dns/promises'
import { isIPv4 } from 'node:net'
import { request as httpRequest } from 'node:http'
import { request as httpsRequest } from 'node:https'
import { loadJson, storeJson } from '../util.ts'

/** The what's-my-IP service: it answers a GET with the caller's IPv4 address as plain text. */
export const ADDRESS_SERVICE = 'https://api.ipify.org/'
/** How long a looked-up address is used before it's asked again. */
export const ADDRESS_FRESH_MS = 10 * 60_000
const ANSWER_MAX = 64

/** This machine's own IPv4 addresses, but loopback. */
export function hostAddresses(): string[] {
  const out = new Set<string>()
  for (const list of Object.values(networkInterfaces())) {
    for (const a of list ?? []) if (a.family === 'IPv4' && !a.internal) out.add(a.address)
  }
  return [...out].sort()
}

/** The home's public IPv4 addresses from the owner's setting; a name that doesn't resolve is skipped. */
export async function homePublicAddresses(setting: unknown): Promise<string[]> {
  if (!Array.isArray(setting)) return []
  const out = new Set<string>()
  for (const v of setting.slice(0, 16)) {
    if (typeof v !== 'string' || v.trim() === '') continue
    const s = v.trim()
    if (isIPv4(s)) {
      out.add(s)
      continue
    }
    if (!/^[A-Za-z0-9.-]{1,253}$/.test(s)) continue
    try {
      for (const r of await lookup(s, { all: true, family: 4 })) out.add(r.address)
    } catch {}
  }
  return [...out].sort()
}

/** Whether the owner's setting names any address (then it overrides the lookup). */
const settingGiven = (setting: unknown): boolean => Array.isArray(setting) && setting.some((v) => typeof v === 'string' && v.trim() !== '')

/**
 * Asks [url] for this home's public IPv4 address: one GET, a generic user agent, no cookies, nothing else; plain http only
 * to this machine's loopback (a test's stand-in). Null for anything but one IPv4 address in a 200 answer.
 */
export function lookupPublicAddress(url: string = ADDRESS_SERVICE, timeoutMs = 8000): Promise<string | null> {
  let u: URL
  try {
    u = new URL(url)
  } catch {
    return Promise.resolve(null)
  }
  const loopback = u.hostname === '127.0.0.1' || u.hostname === 'localhost'
  if (u.protocol !== 'https:' && !(u.protocol === 'http:' && loopback)) return Promise.resolve(null)
  const send = u.protocol === 'https:' ? httpsRequest : httpRequest
  return new Promise((resolve) => {
    let done = false
    const end = (v: string | null) => {
      if (done) return
      done = true
      resolve(v)
    }
    const req = send(u, { method: 'GET', headers: { 'user-agent': 'Mozilla/5.0', accept: 'text/plain' }, timeout: timeoutMs }, (res) => {
      let body = ''
      res.setEncoding('utf8')
      res.on('data', (d: string) => {
        body += d
        if (body.length > ANSWER_MAX) {
          req.destroy()
          end(null)
        }
      })
      res.on('end', () => {
        const a = body.trim()
        end(res.statusCode === 200 && isIPv4(a) ? a : null)
      })
      res.on('error', () => end(null))
    })
    req.on('timeout', () => {
      req.destroy()
      end(null)
    })
    req.on('error', () => end(null))
    req.end()
  })
}

type Kept = { addresses: string[]; checkedTime: number }

export type HomePublicOptions = {
  /** Where the last looked-up address is kept. */
  file: string
  url?: string
  now?: number
  /** Ask now, however fresh the kept one is (the ten-minute refresh). */
  fresh?: boolean
}

/**
 * The home's public addresses for the firewall, and whether they're known at all. The owner's setting, when it names
 * any; otherwise the kept lookup while fresh, else a new one; a failed lookup keeps the last.
 */
export async function homePublic(setting: unknown, o: HomePublicOptions): Promise<{ addresses: string[]; known: boolean }> {
  if (settingGiven(setting)) {
    const addresses = await homePublicAddresses(setting)
    return { addresses, known: addresses.length > 0 }
  }
  const now = o.now ?? Date.now()
  const kept = loadJson<Partial<Kept> | null>(o.file, null)
  const last = kept && Array.isArray(kept.addresses) ? kept.addresses.filter((a): a is string => typeof a === 'string' && isIPv4(a)) : []
  const age = now - (typeof kept?.checkedTime === 'number' ? kept.checkedTime : 0)
  if (!o.fresh && last.length > 0 && age >= 0 && age < ADDRESS_FRESH_MS) return { addresses: last, known: true }
  const found = await lookupPublicAddress(o.url ?? ADDRESS_SERVICE)
  if (found) {
    storeJson(o.file, { addresses: [found], checkedTime: now } satisfies Kept)
    return { addresses: [found], known: true }
  }
  return { addresses: last, known: last.length > 0 }
}
