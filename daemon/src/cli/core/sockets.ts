import * as fs from 'node:fs'
import * as net from 'node:net'
import * as os from 'node:os'

/**
 * The bytes of one address field, in network order. The kernel prints the address as 32-bit words,
 * each in the machine's own byte order (little-endian on x86_64 and arm64), so each group of
 * 8 hex digits is read back to front, two digits at a time.
 */
function wordBytes(hex: string): number[] | null {
  if (hex.length % 8 !== 0 || !/^[0-9a-f]*$/i.test(hex)) return null
  const bytes: number[] = []
  for (let word = 0; word < hex.length; word += 8) {
    for (let at = word + 6; at >= word; at -= 2) bytes.push(Number.parseInt(hex.substring(at, at + 2), 16))
  }
  return bytes
}

const allZero = (bytes: number[]): boolean => bytes.every((b) => b === 0)

function ipv6Text(bytes: number[]): string {
  if (allZero(bytes)) return '::'
  if (allZero(bytes.slice(0, 15)) && bytes[15] === 1) return '::1'
  if (allZero(bytes.slice(0, 10)) && bytes[10] === 0xff && bytes[11] === 0xff) return `::ffff:${bytes.slice(12).join('.')}`
  const groups: string[] = []
  for (let i = 0; i < 16; i += 2) groups.push((bytes[i] * 256 + bytes[i + 1]).toString(16))
  return groups.join(':')
}

/** The text of a local-address field's address part: 8 hex digits are IPv4, 32 are IPv6, anything else null. */
function addressOf(hex: string): string | null {
  if (hex.length !== 8 && hex.length !== 32) return null
  const bytes = wordBytes(hex)
  if (bytes === null) return null
  return bytes.length === 4 ? bytes.join('.') : ipv6Text(bytes)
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

/** This machine's own IPv4 addresses, every interface's, leaving out internal (loopback) ones, in Node's order. */
export function ownIpv4Addresses(): string[] {
  return Object.values(os.networkInterfaces())
    .flatMap((entries) => entries ?? [])
    .filter((entry) => entry.family === 'IPv4' && !entry.internal)
    .map((entry) => entry.address)
}

/** True when a TCP connection to host:port opens within the time; false on any error or timeout. Never rejects. */
export function connects(host: string, port: number, timeoutMs = 800): Promise<boolean> {
  return new Promise((resolve) => {
    let socket: net.Socket | undefined
    let timer: NodeJS.Timeout | undefined
    let answered = false
    const answer = (opened: boolean): void => {
      if (answered) return
      answered = true
      if (timer !== undefined) clearTimeout(timer)
      socket?.destroy()
      resolve(opened)
    }
    try {
      socket = net.createConnection({ host, port })
    } catch {
      answer(false)
      return
    }
    timer = setTimeout(() => answer(false), timeoutMs)
    socket.once('connect', () => answer(true))
    socket.once('error', () => answer(false))
  })
}
