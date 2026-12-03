// Part 1: text in content, colour, entities and pasted text.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { allText, decodeEntities, stripColour, textPieces, unwrapPasted as unwrapDirect } from '../../../src/normalize/text.ts'
import { makeReader } from './ports.ts'

const { r } = makeReader()
const P = (x: string, h = 'abcd') => `<pasted_content id="${h}">\n${x}\n</pasted_content id="${h}">`

test('all the text: strings, text blocks, images, empty ones left out', () => {
  assert.equal(allText('plain'), 'plain')
  assert.equal(allText(['a', { type: 'text', text: 'b' }, { type: 'image', source: {} }, '', { type: 'text', text: '' }, { type: 'tool_use' }, 7, null]), 'a\nb\n[image]')
  assert.equal(allText({ text: 'x' }), '')
  assert.equal(allText(null), '')
  assert.equal(allText(42), '')
  assert.equal(allText([{ type: 'text', text: 5 }]), '')
})

test('the text blocks: strings only', () => {
  assert.deepEqual(textPieces('one'), ['one'])
  assert.deepEqual(textPieces(['a', { type: 'text', text: 'b' }, { type: 'text', text: 3 }, { type: 'image' }, '']), ['a', 'b', ''])
  assert.deepEqual(textPieces({ type: 'text', text: 'x' }), [])
  assert.deepEqual(textPieces(undefined), [])
})

test('colour taken out: CSI, OSC (BEL, ESC \\, unterminated) and single ESC sequences', () => {
  assert.equal(stripColour('\x1b[31mred\x1b[0m'), 'red')
  assert.equal(stripColour('a\x1b[1;2 qb'), 'ab') // parameter, intermediate and final bytes
  assert.equal(stripColour('\x1b]0;title\x07after'), 'after')
  assert.equal(stripColour('\x1b]8;;http://x\x1b\\link\x1b]8;;\x1b\\'), 'link')
  assert.equal(stripColour('\x1b]0;open\x1b[1mbold'), 'bold') // unterminated: up to the next ESC
  assert.equal(stripColour('x\x1b]0;to the end'), 'x')
  assert.equal(stripColour('a\x1bMb\x1b\\c\x1b^d\x1b_e\x1b@f'), 'abcdef')
  assert.equal(stripColour('keep\x1bz'), 'keep\x1bz') // ESC + lowercase isn't one
})

test('entities: the five read, nothing else', () => {
  assert.equal(decodeEntities('&amp;&lt;&gt;&quot;&#39;'), `&<>"'`)
  assert.equal(decodeEntities('&nbsp; &#40; &amp;lt;'), '&nbsp; &#40; &lt;')
})

test('unwrapPasted: the examples', () => {
  assert.equal(r.unwrapPasted(`fix ${P('a\nb')} please`), 'fix\na\nb\nplease')
  assert.equal(r.unwrapPasted(`see ${P('abc')}, thanks`), 'see abc, thanks')
  assert.equal(r.unwrapPasted(`(${P('abc')})`), '(abc)')
  assert.equal(r.unwrapPasted(`x${P('abc')}y`), 'x\nabc\ny')
  assert.equal(r.unwrapPasted(`${P('one', 'aaaa')}${P('two', 'bbbb')}`), 'one\ntwo')
  assert.equal(r.unwrapPasted(`look:\n\n${P('a\nb')}\n\ndone`), 'look:\na\nb\ndone')
  assert.equal(unwrapDirect(`see ${P('abc')}, thanks`), 'see abc, thanks')
})

test('unwrapPasted: non-strings and texts without wrappers unchanged', () => {
  assert.equal(r.unwrapPasted(null as any), null)
  assert.equal(r.unwrapPasted(5 as any), 5)
  const o = { a: 1 }
  assert.equal(r.unwrapPasted(o as any), o)
  assert.equal(r.unwrapPasted('no wrapper here'), 'no wrapper here')
  assert.equal(r.unwrapPasted('<pasted_content id="zz">\nx\n</pasted_content id="zz">'), '<pasted_content id="zz">\nx\n</pasted_content id="zz">')
})

test('unwrapPasted: unclosed wrapper ends the search; later text is plain', () => {
  const t = `a <pasted_content id="abcd">\nnever closed`
  assert.equal(r.unwrapPasted(t), t)
  const u = `${P('one')} then <pasted_content id="beef">\nopen ${P('two', 'cafe')}`
  assert.equal(r.unwrapPasted(u), `one then <pasted_content id="beef">\nopen ${P('two', 'cafe')}`)
  // the closing tag must repeat the id exactly
  const w = `<pasted_content id="abcd">\nx\n</pasted_content id="abce">`
  assert.equal(r.unwrapPasted(w), w)
  // ids of 4 to 16 lowercase hex digits only
  const tooShort = '<pasted_content id="abc">\nx\n</pasted_content id="abc">'
  assert.equal(r.unwrapPasted(tooShort), tooShort)
  assert.equal(r.unwrapPasted(P('x', '0123456789abcdef')), 'x')
  const tooLong = P('x', '0123456789abcdef0')
  assert.equal(r.unwrapPasted(tooLong), tooLong)
})

test('unwrapPasted: an empty paste', () => {
  assert.equal(r.unwrapPasted('<pasted_content id="abcd">\n</pasted_content id="abcd">'), '')
  assert.equal(r.unwrapPasted('a <pasted_content id="abcd">\n</pasted_content id="abcd"> b'), 'a  b')
})

test('unwrapPasted: line breaks around wrappers go with them, at most two', () => {
  assert.equal(r.unwrapPasted(`top\n\n\n${P('a\nb')}\n\n\nend`), 'top\na\nb\nend')
  // single-line paste on its own line: breaks absorbed, stretch after starts a new line
  assert.equal(r.unwrapPasted(`intro\n${P('one line')}\nnext`), 'intro\none line\nnext')
  // breaks before a second wrapper don't reach back into the first
  assert.equal(r.unwrapPasted(`${P('a', 'aaaa')}\n\n${P('b', 'bbbb')}`), 'a\nb')
})

test('unwrapPasted: plain stretch and paste joining rules', () => {
  // the stretch after starts with two whitespace characters: the paste stands alone
  assert.equal(r.unwrapPasted(`go ${P('abc')}  next`), 'go abc\nnext')
  // closing marks then end: stays inline
  assert.equal(r.unwrapPasted(`say "${P('hi')}".`), 'say "hi".')
  // what came before doesn't end where a word can start: a line break
  assert.equal(r.unwrapPasted(`name:${P('abc')} ok`), 'name:\nabc ok')
  // a stretch that is only whitespace after a lone paste is dropped
  assert.equal(r.unwrapPasted(`${P('a\nb')}   `), 'a\nb')
  // trailing whitespace before a multi-line paste dropped
  assert.equal(r.unwrapPasted(`do this:   ${P('l1\nl2')}`), 'do this:\nl1\nl2')
  // nothing before: no leading line break
  assert.equal(r.unwrapPasted(`${P('a\nb')} after`), 'a\nb\nafter')
})
