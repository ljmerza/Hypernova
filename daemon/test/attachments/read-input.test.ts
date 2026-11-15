import { test, afterEach, beforeEach } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { setup, tempRoot } from './helpers.ts'

let savedPath: string | undefined
beforeEach(() => {
  savedPath = process.env.PATH
  // a PATH with no pdftoppm on it (only empty mkdtemp folders)
  process.env.PATH = [tempRoot(), tempRoot()].join(path.delimiter)
})
afterEach(() => {
  process.env.PATH = savedPath
})

function standIn(): string {
  const bin = path.join(tempRoot(), 'bin')
  mkdirSync(bin)
  writeFileSync(path.join(bin, 'pdftoppm'), '', { mode: 0o600 }) // never run; only its being there counts
  return bin
}

test('with pdftoppm on PATH: no change', () => {
  process.env.PATH = [tempRoot(), standIn()].join(path.delimiter)
  const { attachmentReadInput } = setup().a
  assert.equal(attachmentReadInput('s1', { file_path: '/x/a.pdf', pages: '1-3' }), null)
})

test('with pdftoppm in extraProgramDirs: no change', () => {
  const { attachmentReadInput } = setup({ extraProgramDirs: [path.join(tempRoot(), 'missing'), standIn()] }).a
  assert.equal(attachmentReadInput('s1', { file_path: '/x/a.pdf', pages: '1-3' }), null)
})

test('without pdftoppm: the first read drops pages, the second goes through, per session', () => {
  const { attachmentReadInput } = setup({ extraProgramDirs: [tempRoot()] }).a
  const input = { file_path: '/x/Report.PDF', pages: '1-5', limit: 10 }
  assert.deepEqual(attachmentReadInput('s1', input), { file_path: '/x/Report.PDF', limit: 10 })
  assert.deepEqual(input, { file_path: '/x/Report.PDF', pages: '1-5', limit: 10 }, 'the input is not changed')
  assert.equal(attachmentReadInput('s1', input), null)
  assert.equal(attachmentReadInput('s1', { ...input, pages: '6-9' }), null)
  assert.deepEqual(attachmentReadInput('s2', input), { file_path: '/x/Report.PDF', limit: 10 })
  assert.deepEqual(attachmentReadInput('s1', { file_path: '/x/other.pdf', pages: 2 }), { file_path: '/x/other.pdf' })
})

test('not a PDF, or no pages: no change', () => {
  const { attachmentReadInput } = setup().a
  assert.equal(attachmentReadInput('s', { file_path: '/x/a.png', pages: '1' }), null)
  assert.equal(attachmentReadInput('s', { file_path: '/x/a.pdf.txt', pages: '1' }), null)
  assert.equal(attachmentReadInput('s', { file_path: '/x/a.pdf' }), null)
  assert.equal(attachmentReadInput('s', { file_path: '/x/a.pdf', pages: '' }), null)
  assert.equal(attachmentReadInput('s', { file_path: '/x/a.pdf', pages: 0 }), null)
  assert.equal(attachmentReadInput('s', { pages: '1' }), null)
  assert.equal(attachmentReadInput('s', null), null)
  // and none of those used up the first read
  assert.deepEqual(attachmentReadInput('s', { file_path: '/x/a.pdf', pages: '1' }), { file_path: '/x/a.pdf' })
})

test('whether pdftoppm is there is looked up again at most once a minute', (t) => {
  t.mock.timers.enable({ apis: ['Date'], now: 1_000_000 })
  const extra = path.join(tempRoot(), 'bin')
  mkdirSync(extra)
  const { attachmentReadInput } = setup({ extraProgramDirs: [extra] }).a
  assert.deepEqual(attachmentReadInput('s', { file_path: '/x/1.pdf', pages: '1' }), { file_path: '/x/1.pdf' })
  writeFileSync(path.join(extra, 'pdftoppm'), '')
  t.mock.timers.tick(30_000)
  assert.deepEqual(attachmentReadInput('s', { file_path: '/x/2.pdf', pages: '1' }), { file_path: '/x/2.pdf' }, 'still the old answer')
  t.mock.timers.tick(31_000)
  assert.equal(attachmentReadInput('s', { file_path: '/x/3.pdf', pages: '1' }), null, 'found now')
})

test('the pairs remembered are bounded: past 2000 they are all forgotten', () => {
  const { attachmentReadInput } = setup().a
  const read = (i: number) => attachmentReadInput('s', { file_path: `/x/${i}.pdf`, pages: '1' })
  for (let i = 0; i < 2000; i++) assert.notEqual(read(i), null)
  assert.equal(read(0), null, 'still remembered at 2000')
  assert.notEqual(read(2000), null) // the 2001st: forget all and start over
  assert.notEqual(read(0), null, 'forgotten')
  assert.equal(read(2000), null, 'the new one is remembered')
})
