// A QR code encoder (ISO/IEC 18004, model 2), byte mode only.
import type { QrCode, QrLevel } from './contract.ts'

const LEVEL_INDEX: Record<QrLevel, number> = { L: 0, M: 1, Q: 2, H: 3 }
const LEVEL_BITS: Record<QrLevel, number> = { L: 1, M: 0, Q: 3, H: 2 }

// Error correction codewords per block, by level (L, M, Q, H) and version (index 0 unused).
const ECC_PER_BLOCK: number[][] = [
  [-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
  [-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28],
  [-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
  [-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
]

// Number of error correction blocks, by level and version.
const BLOCKS: number[][] = [
  [-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25],
  [-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49],
  [-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68],
  [-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81],
]

/** Modules available for data and error correction in a version (everything but the function patterns). */
function rawDataModules(version: number): number {
  let result = (16 * version + 128) * version + 64
  if (version >= 2) {
    const numAlign = Math.floor(version / 7) + 2
    result -= (25 * numAlign - 10) * numAlign - 55
    if (version >= 7) result -= 36
  }
  return result
}

function totalCodewords(version: number): number {
  return Math.floor(rawDataModules(version) / 8)
}

export function qrDataCodewords(version: number, level: QrLevel): number {
  const l = LEVEL_INDEX[level]
  return totalCodewords(version) - ECC_PER_BLOCK[l][version] * BLOCKS[l][version]
}

function lengthBits(version: number): number {
  return version < 10 ? 8 : 16
}

export function qrVersionFor(byteCount: number, level: QrLevel): number | null {
  for (let v = 1; v <= 40; v++) {
    const capacityBits = qrDataCodewords(v, level) * 8
    const needed = 4 + lengthBits(v) + byteCount * 8
    if (byteCount < 2 ** lengthBits(v) && needed <= capacityBits) return v
  }
  return null
}

export function qrFormatBits(level: QrLevel, mask: number): number {
  const data = (LEVEL_BITS[level] << 3) | mask
  let rem = data
  for (let i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537)
  return ((data << 10) | (rem & 0x3ff)) ^ 0x5412
}

function versionBits(version: number): number {
  let rem = version
  for (let i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1f25)
  return (version << 12) | (rem & 0xfff)
}

// ---- GF(256) and Reed-Solomon ----

function gfMul(x: number, y: number): number {
  let z = 0
  for (let i = 7; i >= 0; i--) {
    z = (z << 1) ^ ((z >>> 7) * 0x11d)
    z ^= ((y >>> i) & 1) * x
  }
  return z & 0xff
}

function rsDivisor(degree: number): number[] {
  const result = new Array<number>(degree).fill(0)
  result[degree - 1] = 1
  let root = 1
  for (let i = 0; i < degree; i++) {
    for (let j = 0; j < degree; j++) {
      result[j] = gfMul(result[j], root)
      if (j + 1 < degree) result[j] ^= result[j + 1]
    }
    root = gfMul(root, 0x02)
  }
  return result
}

function rsRemainder(data: number[], divisor: number[]): number[] {
  const result = new Array<number>(divisor.length).fill(0)
  for (const b of data) {
    const factor = b ^ (result.shift() as number)
    result.push(0)
    for (let i = 0; i < divisor.length; i++) result[i] ^= gfMul(divisor[i], factor)
  }
  return result
}

// ---- Data ----

function encodeData(bytes: Uint8Array, version: number, level: QrLevel): number[] {
  const capacityBits = qrDataCodewords(version, level) * 8
  const bits: number[] = []
  const push = (value: number, len: number) => { for (let i = len - 1; i >= 0; i--) bits.push((value >>> i) & 1) }
  push(0b0100, 4)
  push(bytes.length, lengthBits(version))
  for (const b of bytes) push(b, 8)
  push(0, Math.min(4, capacityBits - bits.length))
  push(0, (8 - (bits.length % 8)) % 8)
  const codewords: number[] = []
  for (let i = 0; i < bits.length; i += 8) {
    let b = 0
    for (let j = 0; j < 8; j++) b = (b << 1) | bits[i + j]
    codewords.push(b)
  }
  for (let pad = 0xec; codewords.length < capacityBits / 8; pad ^= 0xec ^ 0x11) codewords.push(pad)
  return codewords
}

function addEccAndInterleave(data: number[], version: number, level: QrLevel): number[] {
  const l = LEVEL_INDEX[level]
  const numBlocks = BLOCKS[l][version]
  const eccLen = ECC_PER_BLOCK[l][version]
  const raw = totalCodewords(version)
  const numShort = numBlocks - (raw % numBlocks)
  const shortLen = Math.floor(raw / numBlocks)
  const divisor = rsDivisor(eccLen)
  const dataBlocks: number[][] = []
  const eccBlocks: number[][] = []
  let k = 0
  for (let i = 0; i < numBlocks; i++) {
    const len = shortLen - eccLen + (i < numShort ? 0 : 1)
    const block = data.slice(k, k + len)
    k += len
    dataBlocks.push(block)
    eccBlocks.push(rsRemainder(block, divisor))
  }
  const out: number[] = []
  const maxData = Math.max(...dataBlocks.map((b) => b.length))
  for (let i = 0; i < maxData; i++) for (const b of dataBlocks) if (i < b.length) out.push(b[i])
  for (let i = 0; i < eccLen; i++) for (const b of eccBlocks) out.push(b[i])
  return out
}

// ---- The symbol ----

function alignmentPositions(version: number): number[] {
  if (version === 1) return []
  const numAlign = Math.floor(version / 7) + 2
  const size = version * 4 + 17
  const step = version === 32 ? 26 : Math.ceil((version * 4 + 4) / (numAlign * 2 - 2)) * 2
  const result = [6]
  for (let pos = size - 7; result.length < numAlign; pos -= step) result.splice(1, 0, pos)
  return result
}

type Grid = { size: number; dark: boolean[][]; fn: boolean[][] }

function setFn(g: Grid, x: number, y: number, dark: boolean): void {
  g.dark[y][x] = dark
  g.fn[y][x] = true
}

function drawFunctionPatterns(g: Grid, version: number): void {
  const size = g.size
  for (let i = 0; i < size; i++) {
    setFn(g, 6, i, i % 2 === 0)
    setFn(g, i, 6, i % 2 === 0)
  }
  const finder = (cx: number, cy: number) => {
    for (let dy = -4; dy <= 4; dy++) {
      for (let dx = -4; dx <= 4; dx++) {
        const x = cx + dx
        const y = cy + dy
        if (x < 0 || y < 0 || x >= size || y >= size) continue
        const d = Math.max(Math.abs(dx), Math.abs(dy))
        setFn(g, x, y, d !== 2 && d !== 4)
      }
    }
  }
  finder(3, 3)
  finder(size - 4, 3)
  finder(3, size - 4)
  const pos = alignmentPositions(version)
  const n = pos.length
  for (let i = 0; i < n; i++) {
    for (let j = 0; j < n; j++) {
      if ((i === 0 && j === 0) || (i === 0 && j === n - 1) || (i === n - 1 && j === 0)) continue
      for (let dy = -2; dy <= 2; dy++) {
        for (let dx = -2; dx <= 2; dx++) {
          setFn(g, pos[i] + dx, pos[j] + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1)
        }
      }
    }
  }
  // Reserve the format areas (drawn for real per mask) and the dark module.
  drawFormat(g, 'M', 0)
  if (version >= 7) {
    const bits = versionBits(version)
    for (let i = 0; i < 18; i++) {
      const bit = ((bits >>> i) & 1) === 1
      const a = size - 11 + (i % 3)
      const b = Math.floor(i / 3)
      setFn(g, a, b, bit)
      setFn(g, b, a, bit)
    }
  }
}

function drawFormat(g: Grid, level: QrLevel, mask: number): void {
  const size = g.size
  const bits = qrFormatBits(level, mask)
  const bit = (i: number) => ((bits >>> i) & 1) === 1
  for (let i = 0; i <= 5; i++) setFn(g, 8, i, bit(i))
  setFn(g, 8, 7, bit(6))
  setFn(g, 8, 8, bit(7))
  setFn(g, 7, 8, bit(8))
  for (let i = 9; i < 15; i++) setFn(g, 14 - i, 8, bit(i))
  for (let i = 0; i < 8; i++) setFn(g, size - 1 - i, 8, bit(i))
  for (let i = 8; i < 15; i++) setFn(g, 8, size - 15 + i, bit(i))
  setFn(g, 8, size - 8, true)
}

function placeCodewords(g: Grid, codewords: number[]): void {
  const size = g.size
  let i = 0
  const totalBits = codewords.length * 8
  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5
    for (let vert = 0; vert < size; vert++) {
      for (let j = 0; j < 2; j++) {
        const x = right - j
        const upward = ((right + 1) & 2) === 0
        const y = upward ? size - 1 - vert : vert
        if (!g.fn[y][x] && i < totalBits) {
          g.dark[y][x] = ((codewords[i >>> 3] >>> (7 - (i & 7))) & 1) === 1
          i++
        }
      }
    }
  }
}

function maskHit(mask: number, x: number, y: number): boolean {
  switch (mask) {
    case 0: return (x + y) % 2 === 0
    case 1: return y % 2 === 0
    case 2: return x % 3 === 0
    case 3: return (x + y) % 3 === 0
    case 4: return (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0
    case 5: return ((x * y) % 2) + ((x * y) % 3) === 0
    case 6: return (((x * y) % 2) + ((x * y) % 3)) % 2 === 0
    default: return (((x + y) % 2) + ((x * y) % 3)) % 2 === 0
  }
}

function applyMask(g: Grid, mask: number): void {
  for (let y = 0; y < g.size; y++) {
    for (let x = 0; x < g.size; x++) {
      if (!g.fn[y][x] && maskHit(mask, x, y)) g.dark[y][x] = !g.dark[y][x]
    }
  }
}

function linePenalty(line: boolean[]): number {
  let score = 0
  // Runs of five or more.
  let run = 1
  for (let i = 1; i <= line.length; i++) {
    if (i < line.length && line[i] === line[i - 1]) {
      run++
    } else {
      if (run >= 5) score += 3 + (run - 5)
      run = 1
    }
  }
  // Finder-like patterns, with modules outside the symbol light.
  const at = (i: number) => (i >= 0 && i < line.length ? line[i] : false)
  const pattern = [true, false, true, true, true, false, true]
  for (let s = 0; s + 7 <= line.length; s++) {
    let match = true
    for (let k = 0; k < 7; k++) if (line[s + k] !== pattern[k]) { match = false; break }
    if (!match) continue
    const before = !at(s - 1) && !at(s - 2) && !at(s - 3) && !at(s - 4)
    const after = !at(s + 7) && !at(s + 8) && !at(s + 9) && !at(s + 10)
    if (before || after) score += 40
  }
  return score
}

export function qrPenalty(dark: boolean[][]): number {
  const size = dark.length
  let score = 0
  for (let y = 0; y < size; y++) score += linePenalty(dark[y])
  for (let x = 0; x < size; x++) score += linePenalty(dark.map((row) => row[x]))
  for (let y = 0; y + 1 < size; y++) {
    for (let x = 0; x + 1 < size; x++) {
      const c = dark[y][x]
      if (c === dark[y][x + 1] && c === dark[y + 1][x] && c === dark[y + 1][x + 1]) score += 3
    }
  }
  let darkCount = 0
  for (const row of dark) for (const c of row) if (c) darkCount++
  const total = size * size
  score += 10 * (Math.ceil(Math.abs(darkCount * 20 - total * 10) / total) - 1)
  return score
}

export function makeQrCode(text: string, level: QrLevel = 'M'): QrCode {
  const bytes = new TextEncoder().encode(text)
  const version = qrVersionFor(bytes.length, level)
  if (version === null) throw new Error(`The text is too long for a QR code (${bytes.length} bytes).`)
  const size = version * 4 + 17
  const codewords = addEccAndInterleave(encodeData(bytes, version, level), version, level)
  const base: Grid = {
    size,
    dark: Array.from({ length: size }, () => new Array<boolean>(size).fill(false)),
    fn: Array.from({ length: size }, () => new Array<boolean>(size).fill(false)),
  }
  drawFunctionPatterns(base, version)
  placeCodewords(base, codewords)
  let best: { mask: number; dark: boolean[][]; penalty: number } | null = null
  for (let mask = 0; mask < 8; mask++) {
    const g: Grid = { size, dark: base.dark.map((r) => r.slice()), fn: base.fn.map((r) => r.slice()) }
    applyMask(g, mask)
    drawFormat(g, level, mask)
    const penalty = qrPenalty(g.dark)
    if (!best || penalty < best.penalty) best = { mask, dark: g.dark, penalty }
  }
  return { version, size, level, mask: best!.mask, dark: best!.dark }
}

export function qrTextLines(code: QrCode, o: { quiet?: number; ansi?: boolean } = {}): string[] {
  const quiet = o.quiet ?? 2
  const full = code.size + quiet * 2
  const at = (x: number, y: number) => {
    const cx = x - quiet
    const cy = y - quiet
    return cx >= 0 && cy >= 0 && cx < code.size && cy < code.size && code.dark[cy][cx]
  }
  const lines: string[] = []
  for (let y = 0; y < full; y += 2) {
    let line = ''
    for (let x = 0; x < full; x++) {
      const top = at(x, y)
      const bottom = y + 1 < full && at(x, y + 1)
      line += top && bottom ? '█' : top ? '▀' : bottom ? '▄' : ' '
    }
    lines.push(o.ansi ? `\x1b[38;5;16;48;5;231m${line}\x1b[0m` : line)
  }
  return lines
}
