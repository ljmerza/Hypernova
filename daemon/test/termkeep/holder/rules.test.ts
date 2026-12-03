// The holder's pure rules, imported from keeper.ts (its main() only runs when it is the program).
import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { root } from './env.ts'

// keeper.ts is found through wire.ts's `keeperScript`, not by where it sits relative to this file. Only its types
// come from a path here (erased at run time).
const { keeperScript } = await import('../../../src/termkeep/wire.ts')
const {
  WAITS, takeCols, takeRows, cleanTitle, compared, endsInMention, textToType, isOwnLeftover, boxShows, idleDue, findProgram,
} = (await import(pathToFileURL(keeperScript).href)) as typeof import('../../../src/termkeep/keeper.ts')

after(() => fs.rmSync(root, { recursive: true, force: true }))

test('sizes: numbers, strings, clamping, fallbacks', () => {
  assert.equal(takeCols(80, 0), 80)
  assert.equal(takeCols(80.99, 0), 80)
  assert.equal(takeCols('132', 0), 132)
  assert.equal(takeCols(19, 0), 20)
  assert.equal(takeCols(0.2, 0), 20)
  assert.equal(takeCols(501, 0), 500)
  assert.equal(takeCols(0, 7), 7)
  assert.equal(takeCols(-1, 7), 7)
  assert.equal(takeCols('', 7), 7)
  assert.equal(takeCols('12px', 7), 7)
  assert.equal(takeCols(null, 7), 7)
  assert.equal(takeCols(undefined, 7), 7)
  assert.equal(takeCols(true, 7), 7)
  assert.equal(takeCols([80], 7), 7)
  assert.equal(takeCols(Infinity, 7), 7)
  assert.equal(takeCols(NaN, 7), 7)
  assert.equal(takeRows(5, 0), 6)
  assert.equal(takeRows(6, 0), 6)
  assert.equal(takeRows(300, 0), 300)
  assert.equal(takeRows(301, 0), 300)
  assert.equal(takeRows('24.9', 0), 24)
  assert.equal(takeRows({}, 30), 30)
})

test('the title rule', () => {
  assert.equal(cleanTitle('✳ Fix the login form'), 'Fix the login form')
  assert.equal(cleanTitle('~/src/app'), '~/src/app')
  assert.equal(cleanTitle('.config'), '.config')
  assert.equal(cleanTitle('_x'), '_x')
  assert.equal(cleanTitle('/tmp'), '/tmp')
  assert.equal(cleanTitle('⠐ ⠂  Working on it  '), 'Working on it')
  assert.equal(cleanTitle('  '), '')
  assert.equal(cleanTitle('9 lives'), '9 lives')
  assert.equal(cleanTitle('— Ärger'), 'Ärger')
})

test('compared forms and "shows"', () => {
  assert.equal(compared(' a b\n\tc '), 'abc')
  assert.equal(compared('!ls -la'), 'ls-la')
  assert.equal(compared('!!x'), '!x')
  assert.ok(boxShows('hello  world and more', 'helloworld'))
  assert.ok(boxShows('! git status', '!git status'))
  assert.ok(boxShows('[Pasted text #1 +20 lines]', 'whatever'))
  assert.ok(boxShows('abcdefghij klmnopqrst-and-the-box-is-cut', 'abcdefghijklmnopqrstuvwxyz'))
  assert.ok(!boxShows('abcdefghijklmnopqrs', 'abcdefghijklmnopqrstuvwxyz'))
  assert.ok(!boxShows('', 'x'))
})

test('the mention table', () => {
  const rows: [string, string][] = [
    ['look at @src/main.rs', 'look at @src/main.rs '],
    ['@"/data/Q3 plan.md"', '@"/data/Q3 plan.md" '],
    ['@"/data/a.md" @"/data/b c.md"', '@"/data/a.md" @"/data/b c.md" '],
    ['compare @"/x y/1.txt"', 'compare @"/x y/1.txt" '],
    ['@"/data/z w.md"\n\nexplain', '@"/data/z w.md"\n\nexplain'],
    ['mail me@example', 'mail me@example'],
    ['see @"a b" again', 'see @"a b" again'],
    ['open @"never closed', 'open @"never closed'],
    ['x@"/data/q r.md"', 'x@"/data/q r.md"'],
    ['@a', '@a '],
    ['line\n@b', 'line\n@b '],
    ['@', '@'],
    ['@""', '@"" '], // the plain form: non-space characters to the end
    ['@"a\nb"', '@"a\nb"'],
  ]
  for (const [text, typed] of rows) assert.equal(textToType(text), typed, JSON.stringify(text))
  assert.ok(endsInMention('@x'))
  assert.equal(textToType('a\x1b[200~b\x1b[201~c\r\nd\re\r'), 'abc\nd\ne\n')
  assert.equal(textToType('\x1b[200~@x\x1b[201~'), '@x ')
})

test('own leftovers', () => {
  assert.ok(isOwnLeftover('hello world', 'hello  world'))
  assert.ok(isOwnLeftover('! ls', '!ls'))
  assert.ok(!isOwnLeftover('hello', null), 'nothing typed yet')
  assert.ok(!isOwnLeftover('hello', 'other'))
  assert.ok(isOwnLeftover('/review [Pasted text #3 +12 lines]', '/review ' + 'x'.repeat(50)))
  assert.ok(!isOwnLeftover('/review [Pasted text #3 +12 lines]', '/plan ' + 'x'.repeat(500)))
  assert.ok(isOwnLeftover('[Pasted text #1 +0 lines]', 'y'.repeat(201)))
  assert.ok(!isOwnLeftover('[Pasted text #1 +0 lines]', 'y'.repeat(200)))
  assert.ok(!isOwnLeftover('[Pasted text #1 +0 lines] and more', 'y'.repeat(300)))
  assert.ok(!isOwnLeftover('[Pasted text #x]', 'y'.repeat(300)))
  assert.ok(isOwnLeftover('[Pasted text #12]', 'y'.repeat(300)))
})

test('idle: only with nobody watching for 12 hours, the agent running and quiet for 2 hours', () => {
  assert.equal(WAITS.idleTick, 60_000)
  const now = 100 * 3600_000
  const h = 3600_000
  assert.equal(idleDue(now, now - 12 * h, now - 2 * h, 0, true), true)
  assert.equal(idleDue(now, now - 12 * h + 1, now - 2 * h, 0, true), false)
  assert.equal(idleDue(now, now - 12 * h, now - 2 * h + 1, 0, true), false)
  assert.equal(idleDue(now, now - 20 * h, now - 20 * h, 1, true), false, 'someone viewing')
  assert.equal(idleDue(now, now - 20 * h, now - 20 * h, 0, false), false, 'no agent running')
})

test('finding the program', () => {
  const dir = fs.mkdtempSync(path.join(root, 'prog-'))
  const exe = path.join(dir, 'tool')
  fs.writeFileSync(exe, '#!/bin/sh\n', { mode: 0o755 })
  fs.writeFileSync(path.join(dir, 'plain'), 'x', { mode: 0o644 })
  fs.mkdirSync(path.join(dir, 'adir'))
  assert.deepEqual(findProgram(exe, '/', undefined), { path: exe })
  assert.deepEqual(findProgram('./tool', dir, undefined), { path: exe })
  assert.deepEqual(findProgram('./plain', dir, undefined), { reason: './plain: no such program' })
  assert.deepEqual(findProgram('./adir', dir, undefined), { reason: './adir: no such program' })
  assert.deepEqual(findProgram('tool', '/', `/nonexistent:${dir}`), { path: exe })
  assert.deepEqual(findProgram('plain', '/', dir), { reason: 'plain: not found' })
  assert.deepEqual(findProgram('tool', '/', ''), { reason: 'tool: not found' })
  assert.deepEqual(findProgram('', '/', dir), { reason: ': not found' })
})
