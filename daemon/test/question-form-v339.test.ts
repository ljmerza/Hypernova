// AskUserQuestion's form as Claude Code 2.1.339 draws it, read off real screens captured in a throwaway home
// (ask-hook-e2e.test.ts and checklist-menu-e2e.test.ts' setups, fixtures `v339-*`). Several questions: a tab row
// "Ask  Q1 ✔   Q2   Q3   Submit" (no arrows and no boxes; ✔ after a tab that has its answer), the question's own
// words under it, "Type something else" as the last option, and a review with no "Review your answers" heading,
// one "Q1:  Bravo 1" line a question. One question: an "Ask · Checks" line over its words, no tabs, and a
// multiSelect Submit that answers at once. The 2.1.314–2.1.337 screens stay read as before (question-form.test.ts,
// checklist-menu.test.ts).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

const { dialogOf: menuOf } = await import('../src/term-link.ts')
const screen = (dir: string, name: string) => readFileSync(join(import.meta.dirname, 'fixtures', dir, name), 'utf8').split('\n')
const ticks = (m: { alternatives: { caption: string; ticked?: boolean }[] }) => m.alternatives.map((o) => [o.caption, o.ticked ?? null])

test('2.1.339, three questions: the tab row is the pages, the question’s own words the title', () => {
  const m = menuOf(screen('question-screens', 'v339-q1.txt'))
  assert.ok(m, 'a menu')
  assert.equal(m.heading, 'Question number 1: which one?')
  assert.deepEqual(m.pages, { captions: ['Q1', 'Q2', 'Q3'], repliedTo: [false, false, false] })
  assert.deepEqual(m.mainText, [])
  assert.deepEqual(m.alternatives.map((o) => o.caption), ['Alpha 1', 'Bravo 1', 'Type something else'])
  assert.equal(m.alternatives[0]!.subline, 'The first')
  assert.equal(m.caret, 0)
  assert.equal(m.backOut, true)
  assert.equal(m.permission, null)
  assert.equal(m.submit, null)
})

test('2.1.339, the second question: ✔ marks the first as answered, and it is another menu', () => {
  const a = menuOf(screen('question-screens', 'v339-q1.txt'))!
  const b = menuOf(screen('question-screens', 'v339-q2.txt'))
  assert.ok(b, 'a menu')
  assert.equal(b.heading, 'Question number 2: which one?')
  assert.deepEqual(b.pages, { captions: ['Q1', 'Q2', 'Q3'], repliedTo: [true, false, false] })
  assert.notEqual(a.ref, b.ref)
})

test('2.1.339, headers of several words and a ✔ on the last question', () => {
  const lines = screen('question-screens', 'v339-q1.txt').map((l) =>
    /^\s*Ask {2,}Q1/.test(l) ? '  Ask  First version ✔   Release channel   Notes ✔   Submit' : l,
  )
  const m = menuOf(lines)
  assert.ok(m, 'a menu')
  assert.deepEqual(m.pages, { captions: ['First version', 'Release channel', 'Notes'], repliedTo: [true, false, true] })
  assert.equal(m.heading, 'Question number 1: which one?')
})

test('2.1.339, the review: no title, a line for each answer, Submit answers and Cancel, every page answered', () => {
  const lines = screen('question-screens', 'v339-review-named.txt')
  assert.match(lines.filter((l) => l.trim() !== '').at(-1)!, /^─+ Hypernova test probe3 ─$/)
  const m = menuOf(lines)
  assert.ok(m, 'a menu')
  assert.equal(m.heading, null)
  assert.deepEqual(m.mainText, ['Q1: Bravo 1', 'Q2: Bravo 2', 'Q3: Bravo 3'])
  assert.deepEqual(m.alternatives.map((o) => o.caption), ['Submit answers', 'Cancel'])
  assert.deepEqual(m.pages, { captions: ['Q1', 'Q2', 'Q3'], repliedTo: [true, true, true] })
  assert.equal(m.caret, 0)
})

test('2.1.339, one multiSelect question: the "Ask · Checks" line is neither title nor body, no pages, Submit is the checklist’s', () => {
  const m = menuOf(screen('checklist-screens', 'v339-ask-checks.txt'))
  assert.ok(m, 'a menu')
  assert.equal(m.heading, 'Which checks should run before release?')
  assert.deepEqual(m.mainText, [])
  assert.equal(m.pages, null)
  assert.deepEqual(ticks(m), [['Unit tests', false], ['Screenshots', false], ['Lint', false], ['Type something else', false], ['Submit', null]])
  assert.equal(m.submit, 4)
  assert.equal(m.caret, 0)

  const ticked = menuOf(screen('checklist-screens', 'v339-ask-ticked.txt'))
  assert.ok(ticked, 'a menu')
  assert.deepEqual(ticks(ticked).slice(0, 3), [['Unit tests', false], ['Screenshots', true], ['Lint', false]])
  assert.equal(ticked.caret, 1)
  assert.equal(ticked.ref, m.ref, 'a tick doesn’t make it another menu')
})

test('2.1.339, one single-pick question: the "Ask · Header" line is dropped the same way', () => {
  const lines = screen('question-screens', 'v339-q1.txt').map((l) => (/^\s*Ask {2,}Q1/.test(l) ? '  Ask · Q1' : l))
  const m = menuOf(lines)
  assert.ok(m, 'a menu')
  assert.equal(m.heading, 'Question number 1: which one?')
  assert.deepEqual(m.mainText, [])
  assert.equal(m.pages, null)
})
