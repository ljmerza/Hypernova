// Claude Code's checklist menus, read off real screens of Claude Code 2.1.321 (captured in a throwaway home by
// checklist-menu-e2e.test.ts): "3 new MCP servers found in this project" ([✔] rows and "Enable selected"), and
// AskUserQuestion's question with multiSelect ([ ] rows, "Submit" or "Next", then "Chat about this"). Each row
// is an option with its tick (`ticked`), and the submit item is an option of its own (`submit`), so a tap
// ticks or unticks a row and the button submits (owner, 2026-11-09). Single picks keep no tick and no submit.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

const { dialogOf: menuOf } = await import('../src/term-link.ts')
const screen = (dir: string, name: string) => readFileSync(join(import.meta.dirname, 'fixtures', dir, name), 'utf8').split('\n')
const ticks = (m: { alternatives: { caption: string; ticked?: boolean }[] }) => m.alternatives.map((o) => [o.caption, o.ticked ?? null])

test('the MCP servers dialog: three ticked rows and Enable selected as its own option', () => {
  const m = menuOf(screen('checklist-screens', 'mcp-three.txt'))
  assert.ok(m, 'a menu')
  assert.equal(m.heading, '3 new MCP servers found in this project')
  assert.equal(m.mainText[0], 'Select any you wish to enable.')
  assert.deepEqual(ticks(m), [['alpha', true], ['bravo', true], ['charlie', true], ['Enable selected', null]])
  assert.equal(m.alternatives[2]!.subline, null, 'Enable selected isn’t the last row’s subtitle')
  assert.equal(m.submit, 3)
  assert.equal(m.caret, 0)
  assert.equal(m.beyondShown, false)
  assert.equal(m.permission, null)
  assert.equal(m.pages, null)
})

test('the cursor on Enable selected, one row unticked: still the same menu', () => {
  const m = menuOf(screen('checklist-screens', 'mcp-on-submit.txt'))
  assert.ok(m, 'a menu with its cursor on the submit item')
  assert.deepEqual(ticks(m), [['alpha', true], ['bravo', false], ['charlie', true], ['Enable selected', null]])
  assert.equal(m.submit, 3)
  assert.equal(m.caret, 3)
  // A tick changes no menu id: a tap answers the menu the phone saw, however many ticks came before.
  assert.equal(m.ref, menuOf(screen('checklist-screens', 'mcp-three.txt'))!.ref)
})

test('seven servers: the rows the screen shows, more below, and Enable selected after them', () => {
  const top = menuOf(screen('checklist-screens', 'mcp-seven-top.txt'))
  assert.ok(top)
  assert.deepEqual(ticks(top), [['alpha', true], ['bravo', true], ['charlie', true], ['delta', true], ['echo', true], ['Enable selected', null]])
  assert.equal(top.beyondShown, true)
  assert.equal(top.submit, 5)
  const scrolled = menuOf(screen('checklist-screens', 'mcp-seven-scrolled.txt'))
  assert.ok(scrolled)
  assert.deepEqual(scrolled.alternatives.map((o) => o.caption), ['charlie', 'delta', 'echo', 'foxtrot', 'golf', 'Enable selected'])
  assert.equal(scrolled.caret, 5)
  assert.equal(scrolled.submit, 5)
  assert.equal(scrolled.beyondShown, true)
})

test('AskUserQuestion with multiSelect: numbered rows with ticks, Submit, then Chat about this as a single pick', () => {
  const m = menuOf(screen('checklist-screens', 'ask-checks.txt'))
  assert.ok(m)
  assert.equal(m.heading, 'Which checks should run before release?')
  assert.deepEqual(m.pages, { captions: ['Checks'], repliedTo: [true] })
  assert.deepEqual(ticks(m), [['Unit tests', true], ['Screenshots', true], ['Lint', false], ['Type something', false], ['Submit', null], ['Chat about this', null]])
  assert.equal(m.alternatives[0]!.subline, 'The fast ones')
  assert.equal(m.alternatives[3]!.subline, null, 'Submit isn’t Type something’s subtitle')
  assert.equal(m.submit, 4)
  assert.equal(m.caret, 1)
  assert.equal(m.backOut, true)

  const on = menuOf(screen('checklist-screens', 'ask-on-submit.txt'))
  assert.ok(on, 'a menu with its cursor on Submit')
  assert.equal(on.caret, 4)
  assert.equal(on.submit, 4)
  assert.equal(on.ref, m.ref)
})

test('a checklist question in a form of two submits with Next', () => {
  const m = menuOf(screen('checklist-screens', 'ask-two-next.txt'))
  assert.ok(m)
  assert.deepEqual(ticks(m), [['Unit tests', true], ['Screenshots', false], ['Type something', false], ['Next', null], ['Chat about this', null]])
  assert.equal(m.submit, 3)
  assert.deepEqual(m.pages, { captions: ['Checks', 'Channel'], repliedTo: [true, false] })
})

test('single picks stay as they were: no ticks, no submit', () => {
  const review = menuOf(screen('checklist-screens', 'ask-review.txt'))
  assert.ok(review)
  assert.deepEqual(ticks(review), [['Submit answers', null], ['Cancel', null]])
  assert.equal(review.submit, null)
  for (const [dir, name] of [['question-screens', 'two-questions.txt'], ['question-screens', 'review.txt'], ['permission-screens', 'attach-ask-rule.txt']]) {
    const m = menuOf(screen(dir!, name!))
    assert.ok(m, name)
    assert.equal(m.submit, null, name)
    assert.ok(m.alternatives.every((o) => !('ticked' in o)), `${name} has no ticks`)
  }
})
