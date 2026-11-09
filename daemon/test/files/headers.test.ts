import { test } from 'node:test'
import assert from 'node:assert/strict'
import { dispositionHeader, readRangeHeader } from '../../src/files/headers.ts'

test('dispositionHeader: the exact example', () => {
  assert.equal(dispositionHeader('a "b".txt'), `attachment; filename="a _b_.txt"; filename*=UTF-8''a%20%22b%22.txt`)
  assert.equal(dispositionHeader('a "b".txt', 'inline'), `inline; filename="a _b_.txt"; filename*=UTF-8''a%20%22b%22.txt`)
})

test('dispositionHeader: non-ASCII, backslash and the extra characters', () => {
  assert.equal(dispositionHeader('résumé.pdf'), `attachment; filename="r_sum_.pdf"; filename*=UTF-8''r%C3%A9sum%C3%A9.pdf`)
  assert.equal(dispositionHeader("it's (1)*\\.txt"), `attachment; filename="it's (1)*_.txt"; filename*=UTF-8''it%27s%20%281%29%2A%5C.txt`)
  assert.equal(dispositionHeader('a\nb~'), `attachment; filename="a_b~"; filename*=UTF-8''a%0Ab~`)
  assert.equal(dispositionHeader('日本.txt'), `attachment; filename="__.txt"; filename*=UTF-8''%E6%97%A5%E6%9C%AC.txt`)
  assert.equal(dispositionHeader('😀.png'), `attachment; filename="_.png"; filename*=UTF-8''%F0%9F%98%80.png`)
  // A lone surrogate does not throw.
  assert.match(dispositionHeader('a\ud800.txt'), /^attachment; filename="a_.txt"; filename\*=UTF-8''a%EF%BF%BD\.txt$/)
})

test('readRangeHeader: the whole table', () => {
  assert.equal(readRangeHeader(undefined, 100), null)
  assert.equal(readRangeHeader('', 100), null)
  assert.equal(readRangeHeader('bytes=0-1,5-6', 100), null)
  assert.equal(readRangeHeader('items=0-1', 100), null)
  assert.equal(readRangeHeader('bytes=a-1', 100), null)
  assert.equal(readRangeHeader('bytes = 0-1', 100), null)
  assert.equal(readRangeHeader('bytes=-', 100), 'bad')
  assert.equal(readRangeHeader('  bytes=-  ', 100), 'bad')
  assert.deepEqual(readRangeHeader('  bytes=0-9  ', 100), { start: 0, end: 9 })
  assert.deepEqual(readRangeHeader('bytes=0-9', 100), { start: 0, end: 9 })
  assert.deepEqual(readRangeHeader('bytes=10-', 100), { start: 10, end: 99 })
  assert.deepEqual(readRangeHeader('bytes=10-1000', 100), { start: 10, end: 99 })
  assert.deepEqual(readRangeHeader('bytes=99-99', 100), { start: 99, end: 99 })
  assert.equal(readRangeHeader('bytes=100-', 100), 'bad')
  assert.equal(readRangeHeader('bytes=100-200', 100), 'bad')
  assert.equal(readRangeHeader('bytes=5-4', 100), 'bad')
  // Suffixes.
  assert.deepEqual(readRangeHeader('bytes=-10', 100), { start: 90, end: 99 })
  assert.deepEqual(readRangeHeader('bytes=-1000', 100), { start: 0, end: 99 })
  assert.equal(readRangeHeader('bytes=-0', 100), 'bad')
  assert.equal(readRangeHeader('bytes=-00', 100), 'bad')
  // An empty file.
  assert.equal(readRangeHeader('bytes=0-', 0), 'bad')
  assert.equal(readRangeHeader('bytes=-5', 0), 'bad')
  assert.equal(readRangeHeader('bytes=0-0', 0), 'bad')
  assert.equal(readRangeHeader(undefined, 0), null)
})
