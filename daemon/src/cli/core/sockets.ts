import * as fs from 'node:fs'
import * as net from 'node:net'
import * as os from 'node:os'

function wordBytes(hex8: string): number[] | null {
  if (!/^[0-9a-fA-F]{8}$/.test(hex8)) return null
  // The kernel prints each 32-bit word in the machine's (little-endian) byte order.
  const b: number[] = []
  for (let i = 3; i >= 0; i--) b.push(parseInt(hex8.slice(i * 2, i * 2 + 2), 16))
  return b
}

function addressOf(hex: string): string | null {
  if (hex.length === 8) {
    const b = wordBytes(hex)
    return b ? b.join('.') : null
  }
  if (hex.length === 32) {
    const bytes: number[] = []
    for (let w = 0; w < 4; w++) {
      const b = wordBytes(hex.slice(w * 8, w * 8 + 8))
      if (!b) return null
      bytes.push(...b)
    }
    if (bytes.every((x) => x === 0)) return '::'
    if (bytes.slice(0, 15).every((x) => x === 0) && bytes[15] === 1) return '::1'
    if (bytes.slice(0, 10).every((x) => x === 0) && bytes[10] === 0xff && bytes[11] === 0xff) {
      return `::ffff:${bytes.slice(12).join('.')}`
    }
    const groups: string[] = []
    for (let i = 0; i < 16; i += 2) groups.push(((bytes[i] << 8) | bytes[i + 1]).toString(16))
    return groups.join(':')
  }
  return null
}

export function listeningSockets(tableText: string): { address: string; port: number }[] {
  const out: { address: string; port: number }[] = []
  const lines = tableText.split('\n')
  for (const line of lines.slice(1)) {
    const cols = line.trim().split(/\s+/)
    if (cols.length < 4) continue
    if (cols[3].toUpperCase() !== '0A') continue
    const local = /^([0-9a-fA-F]+):([0-9a-fA-F]{1,4})$/.exec(cols[1])
    if (!local) continue
    const address = addressOf(local[1])
    if (address === null) continue
    out.push({ address, port: parseInt(local[2], 16) })
  }
  return out
}

export function listenersOnPort(port: number, read: (file: string) => string = (f) => fs.readFileSync(f, 'utf8')): string[] | null {
  let anyRead = false
  const found: string[] = []
  for (const file of ['/proc/net/tcp', '/proc/net/tcp6']) {
    let text: string
    try { text = read(file) } catch { continue }
    anyRead = true
    for (const s of listeningSockets(text)) if (s.port === port) found.push(s.address)
  }
  return anyRead ? found : null
}

export function isLoopback(address: string): boolean {
  return address.startsWith('127.') || address === '::1' || address.startsWith('::ffff:127.')
}

/** This machine's own non-internal IPv4 addresses. */
export function ownIpv4Addresses(): string[] {
  const out: string[] = []
  for (const list of Object.values(os.networkInterfaces())) {
    for (const a of list ?? []) {
      if (a.family === 'IPv4' && !a.internal) out.push(a.address)
    }
  }
  return out
}

export function connects(host: string, port: number, timeoutMs = 800): Promise<boolean> {
  return new Promise((resolve) => {
    const s = net.connect({ host, port })
    const done = (ok: boolean) => { s.destroy(); resolve(ok) }
    s.setTimeout(timeoutMs, () => done(false))
    s.once('connect', () => done(true))
    s.once('error', () => done(false))
  })
}
