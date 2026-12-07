// AskUserQuestion's form in a terminal when it asks several questions (an ask handed back after 10
// minutes): its tab row ("←  ☐ Versioning  ☐ First version  ✔ Submit  →") is the menu's `pages`,
// not its title, so the phone can move between the questions (owner, 2026-10-31). The screens
// are laid out from Claude Code 2.1.314's code (the tab row, "Type something.", "Chat about
// this", "Review your answers"), not captured from a real one.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

const { dialogOf: menuOf } = await import('../src/term-link.ts')
const screen = (name: string) => readFileSync(join(import.meta.dirname, 'fixtures', 'question-screens', name), 'utf8').split('\n')

test('a question of two: the tabs are its steps, the question its title, the options as they are', () => {
  const m = menuOf(screen('two-questions.txt'))
  assert.ok(m, 'a menu')
  assert.deepEqual(m.pages, { captions: ['Versioning', 'First version'], repliedTo: [false, false] })
  assert.equal(m.heading, 'Which versioning scheme should releases use?')
  assert.deepEqual(m.alternatives.map((o) => o.caption), ['Semver', 'CalVer', 'Build number', 'Type something.', 'Chat about this'])
  assert.equal(m.alternatives[0]!.subline, 'MAJOR.MINOR.PATCH, bumped from the commit types')
  assert.equal(m.caret, 0)
  assert.equal(m.backOut, true)
  assert.equal(m.permission, null)
})

test('an answered question is ticked; the next question is another menu', () => {
  const lines = screen('two-questions.txt')
  const next = lines.map((l) =>
    l
      .replace('☐ Versioning', '☒ Versioning')
      .replace('Which versioning scheme should releases use?', 'What should the first version be?')
      .replace('1. Semver', '1. 0.1.0')
      .replace('2. CalVer', '2. 1.0.0')
      .replace('3. Build number', '3. Keep the current one'),
  )
  const a = menuOf(lines)!
  const b = menuOf(next)!
  assert.deepEqual(b.pages, { captions: ['Versioning', 'First version'], repliedTo: [true, false] })
  assert.notEqual(a.ref, b.ref)
})

test('the Submit tab: Review your answers, Submit answers and Cancel, with the steps still there', () => {
  const m = menuOf(screen('review.txt'))
  assert.ok(m, 'a menu')
  assert.equal(m.heading, 'Review your answers')
  assert.deepEqual(m.alternatives.map((o) => o.caption), ['Submit answers', 'Cancel'])
  assert.deepEqual(m.pages, { captions: ['Versioning', 'First version'], repliedTo: [true, false] })
  assert.ok(m.mainText.includes('Ready to submit your answers?'))
})

// Captured from Claude Code 2.1.337 in a named `claude agents` job's `claude attach` (test/ask-hook-e2e.test.ts):
// the review has no footer, and the session's name sits in a rule right under Cancel.
test('the review in a named session: the name’s rule under it is not the end of a screen with no menu', () => {
  const lines = screen('review-named.txt')
  assert.match(lines.filter((l) => l.trim() !== '').at(-1)!, /^─+ Hypernova test hbjob3 ─$/)
  const m = menuOf(lines)
  assert.ok(m, 'a menu')
  assert.equal(m.heading, 'Review your answers')
  assert.deepEqual(m.alternatives.map((o) => o.caption), ['Submit answers', 'Cancel'])
  assert.equal(m.caret, 0)
  assert.deepEqual(m.pages, { captions: ['Q1', 'Q2', 'Q3'], repliedTo: [true, true, true] })
  // A numbered list in what Claude wrote, with the name's rule over the prompt box below it, is still no menu.
  const typed = ['● Two ways:', '', '❯ 1. Keep it', '  2. Drop it', '', '──────────── Hypernova test hbjob3 ─', '❯ ', '────────────────────────────', '  ⏵⏵ auto mode on (shift+tab to cycle)']
  assert.equal(menuOf(typed), null)
})

test('headers cut short on a narrow screen still read as steps', () => {
  const lines = screen('two-questions.txt').map((l) => l.replace('☐ Versioning  ☐ First version', '☐ Versioning  ☐ First v…'))
  assert.deepEqual(menuOf(lines)!.pages, { captions: ['Versioning', 'First v…'], repliedTo: [false, false] })
})

test('a menu without the tab row has no steps; a line with arrows but no tabs is not one', () => {
  const lines = screen('two-questions.txt').filter((l) => !l.includes('✔ Submit'))
  const m = menuOf(lines)
  assert.ok(m)
  assert.equal(m.pages, null)
  const odd = screen('two-questions.txt').map((l) => (l.includes('✔ Submit') ? ' ←  something  ✔ Submit  →' : l))
  assert.equal(menuOf(odd)!.pages, null)
  assert.equal(menuOf(screen('../limit-screens/menu-arm.txt'))!.pages, null)
})
