// The addresses an isolated session's firewall refuses beyond the fixed ranges: this server's own (refused in both
// modes, but for the ports the owner opens in "Allow my network"), and the home's public addresses (a router's NAT
// hairpin would turn a connection to them into one from the LAN). The public ones come from the owner's setting
// `isolatedHomeAddresses` (addresses, or names such as a dynamic-DNS name), looked up here: no outside service is
// asked what this home's address is. They're looked up again every ten minutes and pushed into running sessions.
import { networkInterfaces } from 'node:os'
import { lookup } from 'node:dns/promises'
import { isIPv4 } from 'node:net'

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
