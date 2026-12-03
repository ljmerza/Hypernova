// Real Claude Code 2.1.322 screens with its prompt suggestion (fixtures/suggestion-screens, captured from holders in
// prompt-suggestion-e2e.test.ts): the box holding one reads as empty, so typing goes in and replaces it; a `claude agents`
// job drawn for another client's size shows no box at all, which is what refused the owner's rename (2026-11-10).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import xterm from '@xterm/headless'
import { boxLines, boxText, dialogOf, typedOf } from '../src/term-link.ts'

const dir = join(import.meta.dirname, 'fixtures', 'suggestion-screens')
const text = (f: string) => readFileSync(join(dir, f), 'utf8').split('\n')

/** A holder's snapshot drawn again at its size: the plain lines, and the box's first row as typed text. */
async function snapshot(f: string, cols: number, rows: number): Promise<{ lines: string[]; typed: string; row: string }> {
  const term = new xterm.Terminal({ cols, rows, allowProposedApi: true })
  await new Promise<void>((ok) => term.write(readFileSync(join(dir, f), 'utf8'), ok))
  const buf = term.buffer.active
  const lines: string[] = []
  for (let y = 0; y < rows; y++) lines.push(buf.getLine(buf.baseY + y)?.translateToString(true) ?? '')
  const at = boxLines(lines)
  assert.ok(at, `no box in ${f}`)
  const line = buf.getLine(buf.baseY + at.top + 1)!
  return { lines, typed: typedOf(line).replace(/^\s*[❯>!]\s?/, '').trim(), row: lines[at.top + 1]! }
}

test('a box holding only the suggestion is empty: its first letter inverse, the rest dim', async () => {
  const s = await snapshot('box-2.1.322.ansi', 100, 34)
  // Claude Code puts a no-break space after the ❯ here.
  assert.equal(s.row.trim(), '❯ check if the tests pass now')
  assert.equal(s.typed, '')
})

test('with a recap above it and a session name in its rule, at the phone’s 84 by 59: still an empty box', async () => {
  const s = await snapshot('recap-84x59-2.1.322.ansi', 84, 59)
  assert.ok(s.lines.some((l) => l.startsWith('※ recap:')))
  assert.ok(s.lines.some((l) => /^─{8}─* pax-floater-step14-qa ─$/.test(l)))
  assert.equal(s.typed, '')
})

test('a job drawn for another client’s size has no box and nothing to answer, until it’s drawn for this one', () => {
  // A holder 100 by 34, after a second `claude attach` at 84 by 59: the frame's box falls below its last row.
  const stale = text('job-drawn-for-another-size-2.1.322.txt')
  assert.equal(boxLines(stale), null)
  assert.equal(dialogOf(stale), null)
  // The same holder once Claude Code drew it for its own size: the box, with the suggestion in it.
  const again = text('job-drawn-again-2.1.322.txt')
  const at = boxLines(again)
  assert.ok(at)
  assert.equal(boxText(again, at), 'check if the tests pass now')
})
