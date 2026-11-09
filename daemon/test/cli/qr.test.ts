import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { makeQrCode, qrFormatBits, qrTextLines, qrVersionFor } from '../../src/cli/core/index.ts'

const fixture = JSON.parse(fs.readFileSync(path.join(import.meta.dirname, '..', '..', '..', 'protocol', 'pair-qr.json'), 'utf8')) as {
  codes: { link: string; version: number; lines: string[] }[]
}

test('the given vectors: version and lines exactly', () => {
  assert.ok(fixture.codes.length > 0)
  for (const c of fixture.codes) {
    const code = makeQrCode(c.link, 'M')
    assert.equal(code.version, c.version)
    assert.deepEqual(qrTextLines(code, { quiet: 2 }), c.lines)
  }
})

test('qrVersionFor: the edges the specification names', () => {
  assert.equal(qrVersionFor(14, 'M'), 1)
  assert.equal(qrVersionFor(15, 'M'), 2)
  assert.equal(qrVersionFor(2953, 'L'), 40)
  assert.equal(qrVersionFor(2954, 'L'), null)
})

test('qrVersionFor: byte-mode capacities from the standard', () => {
  // [version, L, M, Q, H] byte capacities.
  const table: [number, number, number, number, number][] = [
    [1, 17, 14, 11, 7], [2, 32, 26, 20, 14], [5, 106, 84, 60, 44], [7, 154, 122, 86, 64], [9, 230, 180, 130, 98],
    [10, 271, 213, 151, 119], [15, 520, 412, 292, 220], [20, 858, 666, 482, 382], [40, 2953, 2331, 1663, 1273],
  ]
  const levels = ['L', 'M', 'Q', 'H'] as const
  for (const [v, ...caps] of table) {
    caps.forEach((cap, i) => {
      assert.equal(qrVersionFor(cap, levels[i]), v, `${v}-${levels[i]} holds ${cap}`)
      assert.notEqual(qrVersionFor(cap + 1, levels[i]), v, `${v}-${levels[i]} doesn’t hold ${cap + 1}`)
    })
  }
})

test('qrFormatBits matches the standard’s table', () => {
  assert.equal(qrFormatBits('M', 0), 0b101010000010010)
  assert.equal(qrFormatBits('L', 0), 0b111011111000100)
  assert.equal(qrFormatBits('L', 4), 0b110011000101111)
  assert.equal(qrFormatBits('Q', 0), 0b011010101011111)
  assert.equal(qrFormatBits('H', 7), 0b000100000111011)
  assert.equal(qrFormatBits('M', 5), 0b100000011001110)
})

function finderAt(dark: boolean[][], x0: number, y0: number): boolean {
  for (let y = 0; y < 7; y++) {
    for (let x = 0; x < 7; x++) {
      const d = Math.max(Math.abs(x - 3), Math.abs(y - 3))
      if (dark[y0 + y][x0 + x] !== (d !== 2)) return false
    }
  }
  return true
}

test('finder patterns, separators, timing patterns and the always-dark module', () => {
  for (const text of ['hello', 'x'.repeat(100), 'y'.repeat(400)]) {
    for (const level of ['L', 'M', 'Q', 'H'] as const) {
      const code = makeQrCode(text, level)
      const { size, dark } = code
      assert.equal(size, code.version * 4 + 17)
      assert.equal(dark.length, size)
      assert.ok(dark.every((row) => row.length === size))
      assert.ok(finderAt(dark, 0, 0) && finderAt(dark, size - 7, 0) && finderAt(dark, 0, size - 7))
      for (let i = 0; i < 8; i++) {
        assert.equal(dark[7][i], false)
        assert.equal(dark[i][7], false)
        assert.equal(dark[7][size - 1 - i], false)
        assert.equal(dark[size - 8][i], false)
      }
      for (let i = 8; i < size - 8; i++) {
        assert.equal(dark[6][i], i % 2 === 0)
        assert.equal(dark[i][6], i % 2 === 0)
      }
      assert.equal(dark[size - 8][8], true)
      assert.ok(code.mask >= 0 && code.mask <= 7)
      assert.equal(code.level, level)
      // The format bits, read back around the top-left finder.
      const bits = qrFormatBits(level, code.mask)
      const read = [0, 1, 2, 3, 4, 5].map((i) => dark[i][8])
      assert.deepEqual(read, [0, 1, 2, 3, 4, 5].map((i) => ((bits >>> i) & 1) === 1))
    }
  }
})

test('makeQrCode: UTF-8 bytes count, and too long text throws', () => {
  assert.equal(makeQrCode('é'.repeat(7), 'M').version, 1)
  assert.equal(makeQrCode('é'.repeat(8), 'M').version, 2)
  assert.throws(() => makeQrCode('x'.repeat(2954), 'L'), /too long/)
  assert.equal(makeQrCode('x'.repeat(2953), 'L').version, 40)
})

test('qrTextLines: half blocks, quiet zone, odd rows and colours', () => {
  const code = { version: 1, size: 3, level: 'M' as const, mask: 0, dark: [[true, false, true], [true, true, false], [false, true, false]] }
  assert.deepEqual(qrTextLines(code, { quiet: 0 }), ['█▄▀', ' ▀ '])
  assert.deepEqual(qrTextLines(code, { quiet: 1 }), [' ▄ ▄ ', ' ▀█  ', '     '])
  const ansi = qrTextLines(code, { quiet: 0, ansi: true })
  assert.deepEqual(ansi, ['\x1b[38;5;16;48;5;231m█▄▀\x1b[0m', '\x1b[38;5;16;48;5;231m ▀ \x1b[0m'])
  const real = makeQrCode('hypernova://pair?x=1', 'M')
  const lines = qrTextLines(real)
  assert.equal(lines.length, Math.ceil((real.size + 4) / 2))
  assert.ok(lines.every((l) => [...l].length === real.size + 4))
  assert.equal(lines[0].trim(), '')
})
