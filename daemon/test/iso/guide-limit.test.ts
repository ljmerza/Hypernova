// What the guide and the command's words say about how many may run at once (cli/isolated-guide.ts, cli/isolated-command.ts,
// iso/setup.ts), and the book that keeps every run that still runs (iso/command-book.ts). No server, no Docker, no terminal.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { throwaway } from '../helpers/kit.ts'

await throwaway('hn-iso-guide-limit-', { clean: true, quiet: true })
const { GUIDE, guideTop } = await import('../../src/cli/isolated-guide.ts')
const { limitLines } = await import('../../src/cli/isolated-command.ts')
const { noteCommandSession, noteCommandEnd, openCommandRuns, commandRunOf } = await import('../../src/iso/command-book.ts')

const run = (n: number) => ({ ref: `id-${n}`, folder: `/work/p${n}` })
const status = (running: number, commandLimit?: number | 'unlimited') => ({ obstacles: [], running: Array.from({ length: running }, (_, i) => run(i)), ...(commandLimit === undefined ? {} : { commandLimit }) })

test('the guide’s top refuses a start only at the limit, and says the limit', () => {
  assert.equal(guideTop(status(0, 1)), 'A start would go now.')
  const one = guideTop(status(1, 1))
  assert.match(one, /^A start won’t go now\. One already runs, and the limit is 1 at a time: id-0, in \/work\/p0\./)
  const three = guideTop(status(3, 3))
  assert.match(three, /^A start won’t go now\. 3 already run, and the limit is 3 at a time: id-0, in \/work\/p0; id-1, in \/work\/p1; id-2, in \/work\/p2\./)
  assert.match(three, /only the owner changes the limit/)
})

test('below the limit it would go, and says how many run of how many', () => {
  const two = guideTop(status(2, 3))
  assert.match(two, /^A start would go now\. 2 run already, and the limit is 3 at a time: id-0/)
  assert.match(guideTop(status(1, 'unlimited')), /^A start would go now\. 1 runs already, and there is no limit: id-0/)
  assert.equal(guideTop(status(40, 'unlimited')).startsWith('A start would go now.'), true)
})

test('from a server that says no limit it is 1, as ever it was', () => {
  assert.match(guideTop(status(1)), /^A start won’t go now\. One already runs, and the limit is 1 at a time/)
  assert.equal(guideTop(status(0)), 'A start would go now.')
})

test('obstacles still come first, and a server that didn’t answer is said so', () => {
  assert.match(guideTop({ obstacles: ['Claude Code isn’t installed where the server looks for it.'], running: [], commandLimit: 3 }), /Only the owner can change that/)
  assert.match(guideTop(null), /The server didn’t answer/)
})

test('the guide’s start step no longer says one at a time', () => {
  assert.ok(!/One at a time/.test(GUIDE))
  assert.match(GUIDE, /The limit says how many may run at once/)
})

test('`limit` says the limit, and when more run than it allows, that none is stopped', () => {
  assert.deepEqual(limitLines(status(0, 3)), ['Isolated sessions at once from this command: 3'])
  assert.deepEqual(limitLines(status(0)), ['Isolated sessions at once from this command: 1'])
  assert.deepEqual(limitLines(status(9, 'unlimited')), ['Isolated sessions at once from this command: unlimited'])
  assert.deepEqual(limitLines(status(3, 3)), ['Isolated sessions at once from this command: 3'])
  const over = limitLines(status(3, 1))
  assert.equal(over[0], 'Isolated sessions at once from this command: 1')
  assert.match(over[1], /3 run now, more than that: none is stopped, and no new start goes until fewer than 1 run/)
})

test('the book never forgets a run that still runs, however many ended after it', () => {
  const at = (n: number) => ({ run: `run${n}`, cwd: `/work/p${n}`, reads: [], startedTime: n, endBy: n + 1 })
  // 60 runs running at once, more than the 50 it keeps of those that ended.
  for (let i = 0; i < 60; i++) noteCommandSession(`s${i}`, at(i))
  assert.equal(openCommandRuns().length, 60)
  for (let i = 60; i < 120; i++) {
    noteCommandSession(`s${i}`, at(i))
    noteCommandEnd(`run${i}`, { time: i, cause: 'ended', copied: {} })
  }
  assert.equal(openCommandRuns().length, 60, 'every one that runs is still in it')
  for (let i = 0; i < 60; i++) assert.ok(commandRunOf(`s${i}`), `s${i}`)
  assert.equal(commandRunOf('s119')?.ended?.cause, 'ended', 'the newest that ended')
  assert.equal(commandRunOf('s60'), null, 'the oldest that ended went first')
})
