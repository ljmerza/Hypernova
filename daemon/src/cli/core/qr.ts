// QR code model 2 encoder (byte mode only) and a terminal renderer.
// Written from the rules in SPEC.md (ISO/IEC 18004). Only the four exports are public.
import type { QrCode, QrLevel } from './contract.ts'

// ---------------------------------------------------------------------------
// Standard tables (index 0 = version 1). Level order in the records: L, M, Q, H.

type PerLevel = Record<QrLevel, readonly number[]>

/** Error-correction codewords in each block. */
const EC_PER_BLOCK: PerLevel = {
  L: [7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28,
    28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
  M: [10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26,
    26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28],
  Q: [13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30,
    28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
  H: [17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28,
    30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
}

/** Number of error-correction blocks. */
const BLOCK_COUNT: PerLevel = {
  L: [1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8,
    8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25],
  M: [1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16,
    17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49],
  Q: [1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20,
    23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68],
  H: [1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25,
    25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81],
}

/** Alignment pattern centre coordinates (rows and columns alike). */
const ALIGN_CENTRES: readonly (readonly number[])[] = [
  [], [6, 18], [6, 22], [6, 26], [6, 30], [6, 34],
  [6, 22, 38], [6, 24, 42], [6, 26, 46], [6, 28, 50], [6, 30, 54], [6, 32, 58], [6, 34, 62],
  [6, 26, 46, 66], [6, 26, 48, 70], [6, 26, 50, 74], [6, 30, 54, 78], [6, 30, 56, 82],
  [6, 30, 58, 86], [6, 34, 62, 90],
  [6, 28, 50, 72, 94], [6, 26, 50, 74, 98], [6, 30, 54, 78, 102], [6, 28, 54, 80, 106],
  [6, 32, 58, 84, 110], [6, 30, 58, 86, 114], [6, 34, 62, 90, 118],
  [6, 26, 50, 74, 98, 122], [6, 30, 54, 78, 102, 126], [6, 26, 52, 78, 104, 130],
  [6, 30, 56, 82, 108, 134], [6, 34, 60, 86, 112, 138], [6, 30, 58, 86, 114, 142],
  [6, 34, 62, 90, 118, 146],
  [6, 30, 54, 78, 102, 126, 150], [6, 24, 50, 76, 102, 128, 154], [6, 28, 54, 80, 106, 132, 158],
  [6, 32, 58, 84, 110, 136, 162], [6, 26, 54, 82, 110, 138, 166], [6, 30, 58, 86, 114, 142, 170],
]

const LEVEL_BITS: Record<QrLevel, number> = { L: 0b01, M: 0b00, Q: 0b11, H: 0b10 }

const MIN_VERSION = 1
const MAX_VERSION = 40

// ---------------------------------------------------------------------------
// GF(2^8) arithmetic, field polynomial x^8+x^4+x^3+x^2+1 (0x11D), alpha = 2.

const GF_EXP = new Uint8Array(512)
const GF_LOG = new Uint8Array(256)
{
  let v = 1
  for (let i = 0; i < 255; i++) {
    GF_EXP[i] = v
    GF_LOG[v] = i
    v <<= 1
    if (v & 0x100) v ^= 0x11d
  }
  for (let i = 255; i < 512; i++) GF_EXP[i] = GF_EXP[i - 255]
}

function fieldTimes(a: number, b: number): number {
  if (a === 0 || b === 0) return 0
  return GF_EXP[GF_LOG[a] + GF_LOG[b]]
}

/** Coefficients, highest degree first, of prod_{i<n} (x - alpha^i); leading 1 included. */
function rsGenerator(n: number): number[] {
  let poly = [1]
  for (let i = 0; i < n; i++) {
    const root = GF_EXP[i]
    const next = new Array<number>(poly.length + 1).fill(0)
    for (let j = 0; j < poly.length; j++) {
      next[j] ^= poly[j] // times x
      next[j + 1] ^= fieldTimes(poly[j], root) // times alpha^i (minus = plus in GF(2^k))
    }
    poly = next
  }
  return poly
}

const generatorCache = new Map<number, number[]>()

/** The n EC codewords for a block: remainder of data(x) * x^n divided by the generator. */
function eccBytes(data: readonly number[], n: number): number[] {
  let gen = generatorCache.get(n)
  if (!gen) {
    gen = rsGenerator(n)
    generatorCache.set(n, gen)
  }
  const rem = new Array<number>(n).fill(0)
  for (const byte of data) {
    const factor = byte ^ rem[0]
    rem.shift()
    rem.push(0)
    for (let k = 0; k < n; k++) rem[k] ^= fieldTimes(gen[k + 1], factor)
  }
  return rem
}

// ---------------------------------------------------------------------------
// Symbol skeleton: function patterns, laid out once per version.

type Grid = { size: number; dark: boolean[][]; reserved: boolean[][] }

function newGrid(size: number): Grid {
  const make = () => Array.from({ length: size }, () => new Array<boolean>(size).fill(false))
  return { size, dark: make(), reserved: make() }
}

function setFn(g: Grid, x: number, y: number, isDark: boolean): void {
  g.dark[y][x] = isDark
  g.reserved[y][x] = true
}

/** BCH remainder of `value` (already shifted) modulo `poly` of the given degree. */
function bchRemainder(value: number, poly: number, degree: number): number {
  let r = value
  for (let bit = 31 - Math.clz32(r); bit >= degree; bit = 31 - Math.clz32(r)) {
    r ^= poly << (bit - degree)
  }
  return r
}

function versionBits(version: number): number {
  return (version << 12) | bchRemainder(version << 12, 0b1111100100101, 12)
}

/** Format information cells: for bit i (0 = LSB), its [x, y] in each of the two copies. */
function formatCells(size: number): Array<[[number, number], [number, number]]> {
  const cells: Array<[[number, number], [number, number]]> = []
  for (let i = 0; i < 15; i++) {
    let a: [number, number]
    if (i < 6) a = [8, i]
    else if (i === 6) a = [8, 7]
    else if (i === 7) a = [8, 8]
    else if (i === 8) a = [7, 8]
    else a = [14 - i, 8]
    const b: [number, number] = i < 8 ? [size - 1 - i, 8] : [8, size - 15 + i]
    cells.push([a, b])
  }
  return cells
}

function drawFormat(g: Grid, bits: number): void {
  for (const [i, [a, b]] of formatCells(g.size).entries()) {
    const on = ((bits >>> i) & 1) === 1
    setFn(g, a[0], a[1], on)
    setFn(g, b[0], b[1], on)
  }
}

function drawFinder(g: Grid, cx: number, cy: number): void {
  // 9x9 area centred on the finder: the outer ring (distance 4) is the light separator.
  for (let dy = -4; dy <= 4; dy++) {
    for (let dx = -4; dx <= 4; dx++) {
      const x = cx + dx
      const y = cy + dy
      if (x < 0 || y < 0 || x >= g.size || y >= g.size) continue
      const d = Math.max(Math.abs(dx), Math.abs(dy))
      setFn(g, x, y, d !== 2 && d !== 4)
    }
  }
}

function drawAlignment(g: Grid, cx: number, cy: number): void {
  for (let dy = -2; dy <= 2; dy++) {
    for (let dx = -2; dx <= 2; dx++) {
      setFn(g, cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1)
    }
  }
}

function buildSkeleton(version: number): Grid {
  const size = version * 4 + 17
  const g = newGrid(size)
  for (let i = 0; i < size; i++) {
    setFn(g, 6, i, i % 2 === 0)
    setFn(g, i, 6, i % 2 === 0)
  }
  drawFinder(g, 3, 3)
  drawFinder(g, size - 4, 3)
  drawFinder(g, 3, size - 4)
  const centres = ALIGN_CENTRES[version - 1]
  const last = centres.length - 1
  for (let i = 0; i <= last; i++) {
    for (let j = 0; j <= last; j++) {
      // Skip the three corners occupied by finders.
      if ((i === 0 && j === 0) || (i === 0 && j === last) || (i === last && j === 0)) continue
      drawAlignment(g, centres[i], centres[j])
    }
  }
  drawFormat(g, 0) // reserve the cells; real bits are drawn per mask
  setFn(g, 8, size - 8, true)
  if (version >= 7) {
    const bits = versionBits(version)
    for (let i = 0; i < 18; i++) {
      const on = ((bits >>> i) & 1) === 1
      const a = Math.floor(i / 3)
      const b = size - 11 + (i % 3)
      setFn(g, b, a, on)
      setFn(g, a, b, on)
    }
  }
  return g
}

/** Data module positions in placement order (the two-column zigzag). */
function zigzagOrder(g: Grid): Array<[number, number]> {
  const order: Array<[number, number]> = []
  let upward = true
  for (let right = g.size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5
    for (let step = 0; step < g.size; step++) {
      const y = upward ? g.size - 1 - step : step
      for (const x of [right, right - 1]) {
        if (!g.reserved[y][x]) order.push([x, y])
      }
    }
    upward = !upward
  }
  return order
}

type VersionInfo = { totalCodewords: number; remainderBits: number }
const versionInfoCache = new Map<number, VersionInfo>()

function versionInfo(version: number): VersionInfo {
  let info = versionInfoCache.get(version)
  if (!info) {
    const g = buildSkeleton(version)
    let free = 0
    for (const row of g.reserved) for (const r of row) if (!r) free++
    info = { totalCodewords: Math.floor(free / 8), remainderBits: free % 8 }
    versionInfoCache.set(version, info)
  }
  return info
}

function payloadBytes(version: number, level: QrLevel): number {
  const ec = EC_PER_BLOCK[level][version - 1] * BLOCK_COUNT[level][version - 1]
  return versionInfo(version).totalCodewords - ec
}

function lengthBits(version: number): number {
  return version <= 9 ? 8 : 16
}

// ---------------------------------------------------------------------------
// Data stream and error correction.

function utf8(text: string): Uint8Array {
  return new TextEncoder().encode(text)
}

class BitWriter {
  readonly bytes: number[] = []
  length = 0
  put(value: number, count: number): void {
    for (let i = count - 1; i >= 0; i--) {
      if (this.length % 8 === 0) this.bytes.push(0)
      if ((value >>> i) & 1) this.bytes[this.bytes.length - 1] |= 0x80 >>> (this.length % 8)
      this.length++
    }
  }
}

function dataStream(bytes: Uint8Array, version: number, capacity: number): number[] {
  const w = new BitWriter()
  w.put(0b0100, 4)
  w.put(bytes.length, lengthBits(version))
  for (const b of bytes) w.put(b, 8)
  const capBits = capacity * 8
  w.put(0, Math.min(4, capBits - w.length))
  w.put(0, (8 - (w.length % 8)) % 8)
  for (let pad = 0xec; w.bytes.length < capacity; pad ^= 0xec ^ 0x11) w.put(pad, 8)
  return w.bytes
}

function interleave(data: number[], version: number, level: QrLevel): number[] {
  const blocks = BLOCK_COUNT[level][version - 1]
  const ecLen = EC_PER_BLOCK[level][version - 1]
  const shortLen = Math.floor(data.length / blocks)
  const longCount = data.length % blocks
  const dataBlocks: number[][] = []
  let at = 0
  for (let b = 0; b < blocks; b++) {
    const len = shortLen + (b >= blocks - longCount ? 1 : 0)
    dataBlocks.push(data.slice(at, at + len))
    at += len
  }
  const ecBlocks = dataBlocks.map((d) => eccBytes(d, ecLen))
  const out: number[] = []
  for (const group of [dataBlocks, ecBlocks]) {
    const width = Math.max(...group.map((b) => b.length))
    for (let col = 0; col < width; col++) {
      for (const block of group) if (col < block.length) out.push(block[col])
    }
  }
  return out
}

// ---------------------------------------------------------------------------
// Masks and penalty.

const QR_PATTERNS: ReadonlyArray<(y: number, x: number) => boolean> = [
  (y, x) => (y + x) % 2 === 0,
  (y) => y % 2 === 0,
  (_y, x) => x % 3 === 0,
  (y, x) => (y + x) % 3 === 0,
  (y, x) => (Math.floor(y / 2) + Math.floor(x / 3)) % 2 === 0,
  (y, x) => ((y * x) % 2) + ((y * x) % 3) === 0,
  (y, x) => (((y * x) % 2) + ((y * x) % 3)) % 2 === 0,
  (y, x) => (((y + x) % 2) + ((y * x) % 3)) % 2 === 0,
]

const FINDER_LIKE = [true, false, true, true, true, false, true]

/** Penalty rules 1 and 3 for one line of modules (a row or a column). */
function linePenalty(line: readonly boolean[]): number {
  let score = 0
  const n = line.length
  let runStart = 0
  for (let i = 1; i <= n; i++) {
    if (i === n || line[i] !== line[runStart]) {
      const len = i - runStart
      if (len >= 5) score += 3 + (len - 5)
      runStart = i
    }
  }
  const lightAt = (i: number) => i < 0 || i >= n || !line[i]
  for (let i = 0; i + 7 <= n; i++) {
    if (!FINDER_LIKE.every((v, k) => line[i + k] === v)) continue
    const before = [1, 2, 3, 4].every((k) => lightAt(i - k))
    const after = [0, 1, 2, 3].every((k) => lightAt(i + 7 + k))
    if (before || after) score += 40
  }
  return score
}

function penalty(dark: readonly boolean[][]): number {
  const size = dark.length
  let score = 0
  for (let y = 0; y < size; y++) score += linePenalty(dark[y])
  for (let x = 0; x < size; x++) score += linePenalty(dark.map((row) => row[x]))
  for (let y = 0; y + 1 < size; y++) {
    for (let x = 0; x + 1 < size; x++) {
      const c = dark[y][x]
      if (dark[y][x + 1] === c && dark[y + 1][x] === c && dark[y + 1][x + 1] === c) score += 3
    }
  }
  let darkCount = 0
  for (const row of dark) for (const d of row) if (d) darkCount++
  const total = size * size
  let k = 0
  while (!((45 - 5 * k) * total <= 100 * darkCount && 100 * darkCount <= (55 + 5 * k) * total)) k++
  return score + 10 * k
}

// ---------------------------------------------------------------------------
// Public API.

export function qrVersionFor(byteCount: number, level: QrLevel): number | null {
  for (let v = MIN_VERSION; v <= MAX_VERSION; v++) {
    const needed = 4 + lengthBits(v) + 8 * byteCount
    if (needed <= payloadBytes(v, level) * 8) return v
  }
  return null
}

export function qrFormatBits(level: QrLevel, mask: number): number {
  const data = (LEVEL_BITS[level] << 3) | (mask & 7)
  return ((data << 10) | bchRemainder(data << 10, 0b10100110111, 10)) ^ 0b101010000010010
}

export function makeQrCode(text: string, level: QrLevel = 'M'): QrCode {
  const bytes = utf8(text)
  const version = qrVersionFor(bytes.length, level)
  if (version === null) {
    throw new Error(`text too long for a QR code at level ${level}: ${bytes.length} bytes`)
  }
  const capacity = payloadBytes(version, level)
  const codewords = interleave(dataStream(bytes, version, capacity), version, level)

  const base = buildSkeleton(version)
  const cells = zigzagOrder(base)
  // Remainder bits are zeros: positions past the codewords stay light before masking.
  cells.forEach(([x, y], i) => {
    const byte = codewords[i >>> 3]
    base.dark[y][x] = byte !== undefined && ((byte >>> (7 - (i & 7))) & 1) === 1
  })

  let best: { mask: number; dark: boolean[][]; score: number } | null = null
  for (let mask = 0; mask < QR_PATTERNS.length; mask++) {
    const g: Grid = { size: base.size, dark: base.dark.map((r) => r.slice()), reserved: base.reserved }
    for (const [x, y] of cells) if (QR_PATTERNS[mask](y, x)) g.dark[y][x] = !g.dark[y][x]
    drawFormat(g, qrFormatBits(level, mask))
    const score = penalty(g.dark)
    if (best === null || score < best.score) best = { mask, dark: g.dark, score }
  }
  const chosen = best!
  return { version, size: base.size, level, mask: chosen.mask, dark: chosen.dark }
}

const ANSI_START = '\x1b[38;5;16;48;5;231m'
const ANSI_END = '\x1b[0m'

export function qrTextLines(code: QrCode, o: { quiet?: number; ansi?: boolean } = {}): string[] {
  const quiet = o.quiet ?? 2
  const ansi = o.ansi ?? false
  const full = code.size + 2 * quiet
  const at = (y: number, x: number): boolean => {
    const yy = y - quiet
    const xx = x - quiet
    if (yy < 0 || xx < 0 || yy >= code.size || xx >= code.size) return false
    return code.dark[yy]?.[xx] === true
  }
  const lines: string[] = []
  for (let y = 0; y < full; y += 2) {
    let line = ''
    for (let x = 0; x < full; x++) {
      const top = at(y, x)
      const bottom = y + 1 < full && at(y + 1, x)
      line += top ? (bottom ? '█' : '▀') : bottom ? '▄' : ' '
    }
    lines.push(ansi ? ANSI_START + line + ANSI_END : line)
  }
  return lines
}
