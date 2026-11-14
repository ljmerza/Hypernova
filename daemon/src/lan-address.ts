// Addresses: what a connection's source is, which of this computer's addresses a phone can reach, and how
// they are written. Pure functions, re-exported by lan.ts.
import { isIPv4, isIPv6 } from 'node:net'
import type { NetworkInterfaceInfo } from 'node:os'
import { virtualInterface } from './platform.ts'

const MAPPED = /^::ffff:(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})$/i

/** `::ffff:192.168.1.2` (as a dual-stack socket reports an IPv4 peer) → `192.168.1.2`; anything else as given. */
export function plainIp(ip: string | undefined): string {
  if (typeof ip !== 'string') return ''
  const m = MAPPED.exec(ip)
  return m && isIPv4(m[1]!) ? m[1]! : ip
}

/** The address as a 32-bit number, or null unless it is four decimal parts 0–255. */
export function ipv4Number(ip: string): number | null {
  if (typeof ip !== 'string' || !isIPv4(ip)) return null
  const parts = ip.split('.')
  if (parts.length !== 4) return null
  let n = 0
  for (const p of parts) {
    if (!/^\d{1,3}$/.test(p)) return null
    const v = Number(p)
    if (v > 255) return null
    n = n * 256 + v
  }
  return n
}

const inV4 = (n: number, base: string, bits: number): boolean => {
  const b = ipv4Number(base)!
  const mask = bits === 0 ? 0 : (0xffffffff << (32 - bits)) >>> 0
  return ((n & mask) >>> 0) === ((b & mask) >>> 0)
}

/** The zone (`%en0`) cut off. */
export const withoutZone = (ip: string): string => {
  const i = ip.indexOf('%')
  return i === -1 ? ip : ip.slice(0, i)
}

/** The eight 16-bit groups of an IPv6 address (no zone), or null when it doesn't parse. */
export function ipv6Groups(ip: string): number[] | null {
  if (typeof ip !== 'string' || ip.includes('%') || !isIPv6(ip)) return null
  let text = ip.toLowerCase()
  // an embedded IPv4 tail becomes two groups
  const tail = /(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})$/.exec(text)
  if (tail) {
    const n = ipv4Number(tail[1]!)
    if (n === null) return null
    text = text.slice(0, -tail[1]!.length) + `${(n >>> 16).toString(16)}:${(n & 0xffff).toString(16)}`
  }
  const halves = text.split('::')
  if (halves.length > 2) return null
  const parse = (s: string): number[] | null => {
    if (s === '') return []
    const out: number[] = []
    for (const g of s.split(':')) {
      if (!/^[0-9a-f]{1,4}$/.test(g)) return null
      out.push(parseInt(g, 16))
    }
    return out
  }
  const head = parse(halves[0]!)
  const rest = halves.length === 2 ? parse(halves[1]!) : []
  if (!head || !rest) return null
  if (halves.length === 1) return head.length === 8 ? head : null
  const missing = 8 - head.length - rest.length
  if (missing < 1) return null
  return [...head, ...new Array<number>(missing).fill(0), ...rest]
}

const isLoopback6 = (g: number[]): boolean => g.slice(0, 7).every((x) => x === 0) && g[7] === 1
const isLinkLocal6 = (g: number[]): boolean => (g[0]! & 0xffc0) === 0xfe80
const isUniqueLocal6 = (g: number[]): boolean => (g[0]! & 0xfe00) === 0xfc00
const isTailscale6 = (g: number[]): boolean => g[0] === 0xfd7a && g[1] === 0x115c && g[2] === 0xa1e0

/**
 * Whether a connection's source is one a phone on the same network, the computer's hotspot, or a VPN into
 * the network comes from. Never "this computer's own subnet".
 */
export function privateAddress(ip: string | undefined): boolean {
  const a = plainIp(ip)
  if (a === '') return false
  const n = ipv4Number(a)
  if (n !== null) {
    return (
      inV4(n, '127.0.0.0', 8) ||
      inV4(n, '10.0.0.0', 8) ||
      inV4(n, '172.16.0.0', 12) ||
      inV4(n, '192.168.0.0', 16) ||
      inV4(n, '169.254.0.0', 16) ||
      inV4(n, '100.64.0.0', 10)
    )
  }
  const g = ipv6Groups(withoutZone(a))
  if (!g) return false
  return isLoopback6(g) || isLinkLocal6(g) || isUniqueLocal6(g)
}

const familyIs = (info: NetworkInterfaceInfo, v: 4 | 6): boolean => {
  const f = info.family as unknown
  return f === `IPv${v}` || f === v
}

/** This computer's addresses a phone on its network can reach: private IPv4 first, then unique local IPv6. */
export function lanAddressesOf(ifaces: NodeJS.Dict<NetworkInterfaceInfo[]>): string[] {
  const v4: string[] = []
  const v6: string[] = []
  for (const [name, list] of Object.entries(ifaces)) {
    if (virtualInterface(name)) continue
    for (const info of list ?? []) {
      if (!info || info.internal) continue
      const address = String(info.address ?? '')
      if (familyIs(info, 4)) {
        const n = ipv4Number(address)
        if (n === null) continue
        if (inV4(n, '10.0.0.0', 8) || inV4(n, '172.16.0.0', 12) || inV4(n, '192.168.0.0', 16)) v4.push(address)
      } else if (familyIs(info, 6)) {
        const bare = withoutZone(address)
        const g = ipv6Groups(bare)
        if (!g) continue
        if (isUniqueLocal6(g) && !isTailscale6(g)) v6.push(bare)
      }
    }
  }
  return [...new Set([...v4, ...v6])]
}

/** The one address a phone's browser is sent to. */
export function pickLanAddress(addresses: string[]): string | null {
  const v4 = addresses.filter((a) => a.includes('.'))
  return v4.find((a) => !a.endsWith('.1')) ?? v4[0] ?? addresses[0] ?? null
}

/** The IPv4 ones when there is any, else all. */
export function pairingAddresses(addresses: string[]): string[] {
  const v4 = addresses.filter((a) => a.includes('.'))
  return v4.length > 0 ? v4 : [...addresses]
}

const validPort = (s: string | undefined): number | null | false => {
  if (s === undefined) return null
  if (!/^\d{1,5}$/.test(s)) return false
  const n = Number(s)
  return n >= 1 && n <= 65535 ? n : false
}

/** HYPERNOVA_ADVERTISE: one private address, optionally with a port. */
export function parseAdvertise(raw: string | undefined): { address: string; port: number | null } | null {
  if (typeof raw !== 'string') return null
  const text = raw.trim()
  if (text === '') return null
  let address: string
  let portText: string | undefined
  let m: RegExpExecArray | null
  if ((m = /^\[([^\[\]]+)\](?::([^:]*))?$/.exec(text))) {
    address = m[1]!
    portText = m[2]
    if (!isIPv6(address)) return null
  } else if ((m = /^(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})(?::([^:]*))?$/.exec(text))) {
    address = m[1]!
    portText = m[2]
    if (ipv4Number(address) === null) return null
  } else if (isIPv6(text)) {
    address = text
  } else {
    return null
  }
  const port = validPort(portText)
  if (port === false) return null
  if (!privateAddress(address)) return null
  return { address, port }
}

/** `https://<address>:<port>`, IPv6 in brackets, no zone. */
export function lanOrigin(address: string, port: number): string {
  const a = withoutZone(plainIp(address))
  return `https://${a.includes(':') ? `[${a}]` : a}:${port}`
}
