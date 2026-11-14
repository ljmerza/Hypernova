// A small, strict DER reader and writer: just enough ASN.1 for PKCS#10 requests and X.509 certificates.
// Only definite, minimal lengths and single-byte tags are accepted: anything else is not DER and is refused.

export type DerNode = {
  tag: number
  /** the whole element: tag, length and content */
  raw: Buffer
  /** the content octets only */
  content: Buffer
}

export class DerError extends Error {}

function fail(what: string): never {
  throw new DerError(`not DER: ${what}`)
}

/** Reads one element at `pos`; returns it and the position after it. */
export function readElement(buf: Buffer, pos: number): { node: DerNode; next: number } {
  if (pos + 2 > buf.length) fail('truncated header')
  const tag = buf[pos]!
  if ((tag & 0x1f) === 0x1f) fail('multi-byte tag')
  let len = buf[pos + 1]!
  let at = pos + 2
  if (len & 0x80) {
    const count = len & 0x7f
    if (count === 0) fail('indefinite length')
    if (count > 4) fail('length too long')
    if (at + count > buf.length) fail('truncated length')
    if (buf[at] === 0) fail('length not minimal')
    len = 0
    for (let i = 0; i < count; i++) len = len * 256 + buf[at + i]!
    if (len < 0x80) fail('length not minimal')
    at += count
  }
  const end = at + len
  if (end > buf.length) fail('truncated content')
  return { node: { tag, raw: buf.subarray(pos, end), content: buf.subarray(at, end) }, next: end }
}

/** Exactly one element filling the whole buffer. */
export function parseDer(buf: Buffer): DerNode {
  const { node, next } = readElement(buf, 0)
  if (next !== buf.length) fail('trailing bytes')
  return node
}

/** The elements inside a constructed element. */
export function childrenOf(node: DerNode): DerNode[] {
  if ((node.tag & 0x20) === 0) fail('not constructed')
  const out: DerNode[] = []
  let pos = 0
  while (pos < node.content.length) {
    const { node: child, next } = readElement(node.content, pos)
    out.push(child)
    pos = next
  }
  return out
}

export function expectTag(node: DerNode | undefined, tag: number, what: string): DerNode {
  if (!node || node.tag !== tag) fail(`expected ${what}`)
  return node
}

export function decodeOid(node: DerNode): string {
  expectTag(node, 0x06, 'an object identifier')
  const c = node.content
  if (c.length === 0) fail('empty object identifier')
  const arcs: number[] = []
  let value = 0
  for (let i = 0; i < c.length; i++) {
    const b = c[i]!
    if (value === 0 && b === 0x80) fail('object identifier not minimal')
    value = value * 128 + (b & 0x7f)
    if (value > Number.MAX_SAFE_INTEGER / 128) fail('object identifier arc too big')
    if ((b & 0x80) === 0) {
      arcs.push(value)
      value = 0
    } else if (i === c.length - 1) {
      fail('truncated object identifier')
    }
  }
  const first = arcs[0]!
  const head = first < 40 ? [0, first] : first < 80 ? [1, first - 40] : [2, first - 80]
  return [...head, ...arcs.slice(1)].join('.')
}

/** The text of a directory string (the kinds a common name may be written in), or null for any other kind. */
export function decodeString(node: DerNode): string | null {
  const c = node.content
  switch (node.tag) {
    case 0x0c: {
      // UTF8String: must round-trip, so invalid UTF-8 is refused rather than replaced
      const s = c.toString('utf8')
      return Buffer.from(s, 'utf8').equals(c) ? s : null
    }
    case 0x13: // PrintableString
    case 0x16: // IA5String
      for (const b of c) if (b > 0x7f) return null
      return c.toString('latin1')
    case 0x14: // TeletexString, read as Latin-1 as most tools do
      return c.toString('latin1')
    case 0x1e: {
      // BMPString: UTF-16 big-endian
      if (c.length % 2 !== 0) return null
      const swapped = Buffer.from(c)
      swapped.swap16()
      return swapped.toString('utf16le')
    }
    default:
      return null
  }
}

export const OID = {
  commonName: '2.5.4.3',
  ecPublicKey: '1.2.840.10045.2.1',
  prime256v1: '1.2.840.10045.3.1.7',
  ecdsaSha256: '1.2.840.10045.4.3.2',
  basicConstraints: '2.5.29.19',
  keyUsage: '2.5.29.15',
  extKeyUsage: '2.5.29.37',
  subjectKeyIdentifier: '2.5.29.14',
  serverAuth: '1.3.6.1.5.5.7.3.1',
  clientAuth: '1.3.6.1.5.5.7.3.2',
} as const

/** The hash Node's crypto.verify takes for a signature algorithm, or undefined when the algorithm isn't one we check. */
export const SIGNATURE_HASH: Record<string, string | null> = {
  '1.2.840.10045.4.3.2': 'sha256', // ecdsa-with-SHA256
  '1.2.840.10045.4.3.3': 'sha384', // ecdsa-with-SHA384
  '1.2.840.10045.4.3.4': 'sha512', // ecdsa-with-SHA512
  '1.2.840.113549.1.1.11': 'sha256', // sha256WithRSAEncryption
  '1.2.840.113549.1.1.12': 'sha384', // sha384WithRSAEncryption
  '1.2.840.113549.1.1.13': 'sha512', // sha512WithRSAEncryption
  '1.3.101.112': null, // Ed25519
}

/**
 * The single common name of a Name, or null unless the Name is exactly one attribute (one RDN holding one
 * AttributeTypeAndValue) and that attribute is the common name, written as a directory string.
 */
export function soleCommonName(name: DerNode): string | null {
  try {
    return commonNameOf(name)
  } catch {
    return null
  }
}

function commonNameOf(name: DerNode): string | null {
  if (name.tag !== 0x30) return null
  const rdns = childrenOf(name)
  if (rdns.length !== 1) return null
  const rdn = rdns[0]!
  if (rdn.tag !== 0x31) return null
  const atvs = childrenOf(rdn)
  if (atvs.length !== 1) return null
  const atv = atvs[0]!
  if (atv.tag !== 0x30) return null
  const parts = childrenOf(atv)
  if (parts.length !== 2) return null
  if (parts[0]!.tag !== 0x06 || decodeOid(parts[0]!) !== OID.commonName) return null
  return decodeString(parts[1]!)
}

/** The parts of a certificate this module needs. */
export function certificateParts(der: Buffer): { tbs: DerNode; issuer: DerNode; subject: DerNode; spki: DerNode } {
  const cert = expectTag(parseDer(der), 0x30, 'a certificate')
  const top = childrenOf(cert)
  if (top.length !== 3) fail('certificate shape')
  const tbs = expectTag(top[0], 0x30, 'a TBSCertificate')
  const f = childrenOf(tbs)
  const o = f[0]?.tag === 0xa0 ? 1 : 0 // the explicit version is optional (v1)
  return {
    tbs,
    issuer: expectTag(f[o + 2], 0x30, 'an issuer'),
    subject: expectTag(f[o + 4], 0x30, 'a subject'),
    spki: expectTag(f[o + 5], 0x30, 'a public key'),
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Writing

function lengthBytes(len: number): Buffer {
  if (len < 0x80) return Buffer.from([len])
  const bytes: number[] = []
  for (let n = len; n > 0; n = Math.floor(n / 256)) bytes.unshift(n & 0xff)
  return Buffer.from([0x80 | bytes.length, ...bytes])
}

export function tlv(tag: number, content: Buffer): Buffer {
  return Buffer.concat([Buffer.from([tag]), lengthBytes(content.length), content])
}

export const seq = (...parts: Buffer[]): Buffer => tlv(0x30, Buffer.concat(parts))
export const set = (...parts: Buffer[]): Buffer => tlv(0x31, Buffer.concat(parts))
export const explicit = (n: number, inner: Buffer): Buffer => tlv(0xa0 | n, inner)
export const octetString = (b: Buffer): Buffer => tlv(0x04, b)
export const bitString = (b: Buffer): Buffer => tlv(0x03, Buffer.concat([Buffer.from([0]), b]))
export const boolTrue = (): Buffer => Buffer.from([0x01, 0x01, 0xff])
export const utf8String = (s: string): Buffer => tlv(0x0c, Buffer.from(s, 'utf8'))

/** A non-negative INTEGER from unsigned big-endian bytes, minimally encoded. */
export function unsignedInteger(bytes: Buffer): Buffer {
  let i = 0
  while (i < bytes.length - 1 && bytes[i] === 0) i++
  let b = bytes.subarray(i)
  if (b.length === 0) b = Buffer.from([0])
  if (b[0]! & 0x80) b = Buffer.concat([Buffer.from([0]), b])
  return tlv(0x02, b)
}

export const smallInteger = (n: number): Buffer => unsignedInteger(Buffer.from([n]))

export function oid(dotted: string): Buffer {
  const arcs = dotted.split('.').map(Number)
  const out: number[] = []
  const push = (v: number): void => {
    const chunk: number[] = [v & 0x7f]
    for (v = Math.floor(v / 128); v > 0; v = Math.floor(v / 128)) chunk.unshift(0x80 | (v & 0x7f))
    out.push(...chunk)
  }
  push(arcs[0]! * 40 + arcs[1]!)
  for (const a of arcs.slice(2)) push(a)
  return tlv(0x06, Buffer.from(out))
}

/** UTCTime up to 2049, GeneralizedTime from 2050 (RFC 5280), to the second. */
export function time(d: Date): Buffer {
  const p = (n: number, w = 2): string => String(n).padStart(w, '0')
  const y = d.getUTCFullYear()
  const rest = `${p(d.getUTCMonth() + 1)}${p(d.getUTCDate())}${p(d.getUTCHours())}${p(d.getUTCMinutes())}${p(d.getUTCSeconds())}Z`
  if (y >= 1950 && y < 2050) return tlv(0x17, Buffer.from(`${p(y % 100)}${rest}`, 'latin1'))
  return tlv(0x18, Buffer.from(`${p(y, 4)}${rest}`, 'latin1'))
}

export const commonNameName = (cn: string): Buffer => seq(set(seq(oid(OID.commonName), utf8String(cn))))

export function extension(id: string, critical: boolean, value: Buffer): Buffer {
  return critical ? seq(oid(id), boolTrue(), octetString(value)) : seq(oid(id), octetString(value))
}
