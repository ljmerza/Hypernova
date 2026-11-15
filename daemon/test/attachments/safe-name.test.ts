import { test } from 'node:test'
import assert from 'node:assert/strict'
import { safeName } from '../../src/attachments/safe-name.ts'

test('only the last part, with \\ as a separator too', () => {
  assert.equal(safeName('../../screen "shot".png'), 'screen -shot-.png')
  assert.equal(safeName('C:\\Users\\a\\b.txt'), 'b.txt')
  assert.equal(safeName('a/b/c.txt'), 'c.txt')
  assert.equal(safeName('dir/'), 'file')
  assert.equal(safeName('..'), 'file')
  assert.equal(safeName('../..'), 'file')
})

test('unicode NFC', () => {
  assert.equal(safeName('cafe\u0301.txt'), 'caf\u00e9.txt')
})

test('quotes, colons, controls and separators become -', () => {
  assert.equal(safeName('a:b.txt'), 'a-b.txt')
  assert.equal(safeName('a"b.txt'), 'a-b.txt')
  for (let c = 0; c <= 0x1f; c++) assert.equal(safeName(`a${String.fromCharCode(c)}b`), 'a-b', `U+${c.toString(16)}`)
  for (let c = 0x7f; c <= 0x9f; c++) assert.equal(safeName(`a${String.fromCharCode(c)}b`), 'a-b', `U+${c.toString(16)}`)
  assert.equal(safeName('a\u2028b\u2029c'), 'a-b-c')
  assert.equal(safeName('a\nb\r\tc'), 'a-b--c')
})

test('text-direction overrides become -', () => {
  for (const c of [0x202a, 0x202b, 0x202c, 0x202d, 0x202e, 0x2066, 0x2067, 0x2068, 0x2069]) {
    assert.equal(safeName(`a${String.fromCharCode(c)}b`), 'a-b', `U+${c.toString(16)}`)
  }
  const n = safeName('photo\u202egnp.exe')
  assert.equal(n, 'photo-gnp.exe')
  assert.ok(n.endsWith('.exe'))
})

test('leading dots and whitespace removed, then trimmed', () => {
  assert.equal(safeName('..hidden'), 'hidden')
  assert.equal(safeName(' .x '), 'x')
  assert.equal(safeName('.bashrc'), 'bashrc')
  assert.equal(safeName('  name.txt  '), 'name.txt')
})

test('nothing left gives file', () => {
  assert.equal(safeName(''), 'file')
  assert.equal(safeName('   '), 'file')
  assert.equal(safeName('...'), 'file')
  assert.equal(safeName('a/'), 'file')
})

test('longer than 120 characters: cut, keeping the extension', () => {
  const long = 'x'.repeat(200) + '.png'
  const n = safeName(long)
  assert.equal(n.length, 120)
  assert.equal(n, 'x'.repeat(116) + '.png')
  assert.equal(safeName('y'.repeat(120)), 'y'.repeat(120))
  assert.equal(safeName('y'.repeat(121)), 'y'.repeat(120))
  // a 12-character extension (dot included) is kept, a 13-character one is not
  const e12 = '.' + 'e'.repeat(11)
  assert.equal(safeName('z'.repeat(200) + e12), 'z'.repeat(108) + e12)
  const e13 = '.' + 'e'.repeat(12)
  assert.equal(safeName('z'.repeat(200) + e13), ('z'.repeat(200) + e13).slice(0, 120))
  // exactly 120 is left alone
  const exact = 'q'.repeat(116) + '.pdf'
  assert.equal(safeName(exact), exact)
})

test('long names of wide characters stay one name a file system takes', () => {
  const n = safeName('\u{1F600}'.repeat(150) + '.jpg')
  assert.ok(Array.from(n).length <= 120)
  assert.ok(Buffer.byteLength(n) <= 255)
  assert.ok(n.endsWith('.jpg'))
  assert.ok(!n.includes('\uFFFD'))
})

test('a safe name never holds a separator, quote or control', () => {
  const nasty = ['a/../../b', '\\\\server\\share\\x', '"; rm -rf /', '\u0000\u0001', 'x\u202e\u2066y', '/', '\\', ':']
  for (const s of nasty) {
    const n = safeName(s)
    assert.ok(n.length > 0)
    assert.doesNotMatch(n, /[\/\\":\u0000-\u001f\u007f-\u009f\u2028\u2029\u202a-\u202e\u2066-\u2069]/)
    assert.ok(n !== '.' && n !== '..')
  }
})
