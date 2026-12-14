// Auto mode's page without its safety check, recorded on the real Claude Code 2.1.346 against a scripted model, at four
// window sizes (test/fixtures/auto-check-screens). It reached no phone before: no list of choices, and no hook.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { throwaway } from '../helpers/kit.ts'

await throwaway('hypernova-auto-check-', { clean: true, quiet: true })
const { dialogOf } = await import('../../src/term-link.ts')
const { AUTO_CHECK_REF, autoCheckPick } = await import('../../src/term/auto-check.ts')

const screen = (name: string) => readFileSync(join(import.meta.dirname, '..', 'fixtures', 'auto-check-screens', `v346-${name}.txt`), 'utf8').split('\n')
const SIZES = ['100x34', '60x40', '46x24', '80x14']

for (const size of SIZES) {
  test(`the page is a menu of two answers at ${size}, also where its keys aren't drawn`, () => {
    const menu = dialogOf(screen(`page-${size}`))
    assert.ok(menu)
    assert.equal(menu.ref, AUTO_CHECK_REF)
    assert.equal(menu.heading, "Auto mode can't check actions in this session")
    assert.deepEqual(menu.alternatives.map((o) => o.caption), ['Stay, ask me each time', 'Stop this turn'])
    assert.equal(menu.caret, 0)
    assert.equal(menu.backOut, false, 'Esc is the second answer, not a button of its own')
    assert.equal(menu.permission, null)
    // What it says of the check, whole; nothing of accept edits, which isn't offered.
    assert.match(menu.mainText.join(' '), /^Auto mode's safety check runs on the server\. Your requests go through 127\.0\.0\.1:8099, and the check isn't getting through\. You can stay in auto mode and approve each action that needs the check yourself\.$/)
  })
}

test('a named session\'s rule under the page changes nothing', () => {
  const lines = screen('page-100x34')
  while (lines.at(-1) === '') lines.pop()
  assert.equal(dialogOf([...lines, '─'.repeat(80) + ' little orchard ─'])?.ref, AUTO_CHECK_REF)
})

test('not the page: the approval after it, the words in a chat, the words alone', () => {
  for (const size of SIZES) assert.notEqual(dialogOf(screen(`ask-after-${size}`))?.ref, AUTO_CHECK_REF)
  const page = screen('page-100x34')
  // The same words above a prompt box are somebody's words.
  const box = ['─'.repeat(100), '❯\u00a0', '─'.repeat(100), '  ⏵⏵ auto mode on (shift+tab to cycle)']
  assert.equal(dialogOf([...page, ...box]), null)
  // The heading with something else under it.
  assert.equal(dialogOf(['─'.repeat(100), "  Auto mode can't check actions in this session", '', '  Something else.']), null)
  assert.equal(dialogOf(["  Auto mode can't check actions in this session"]), null)
})

test('stopping is Esc, staying is Enter, and another menu\'s pick is left alone', () => {
  assert.deepEqual(autoCheckPick(AUTO_CHECK_REF, { selection: 0 }), { selection: 0 })
  assert.deepEqual(autoCheckPick(AUTO_CHECK_REF, { selection: 1 }), { backOut: true })
  assert.deepEqual(autoCheckPick(AUTO_CHECK_REF, { backOut: true }), { backOut: true })
  assert.deepEqual(autoCheckPick('0123456789ab', { selection: 1 }), { selection: 1 })
})

// Staying leads to Claude Code's own approval, "No" first and no hook: read as an approval, not as a plain menu.
for (const size of SIZES) {
  test(`the approval after it is an approval, No first, at ${size}`, () => {
    const ask = dialogOf(screen(`ask-after-${size}`))
    assert.equal(ask?.permission?.function, 'Tool use')
    assert.equal(ask.permission.invocation, 'Agent(Count the trees)')
    assert.equal(ask.permission.inquiry, 'Do you want to proceed?')
    assert.deepEqual(ask.alternatives.map((o) => o.caption), ['No', 'Yes'])
    assert.equal(ask.caret, 0)
  })
}
