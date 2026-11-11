// What /clear leaves behind (cleared.ts; docs/PROTOCOL.md, "After /clear"): which session the emptied one
// came from, a /clear noted before it's typed, and the /clear that isn't a name. The real Claude Code's side
// is clear-e2e.test.ts.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { clearedFrom, clearedTo, linkCleared, namingTitle, noteCleared, unnoteCleared } from '../src/cleared.ts'

test('the emptied session knows the one it came from, for the window prompts follow in', () => {
  const t0 = 1_000_000
  noteCleared('old-a', t0)
  assert.equal(linkCleared('old-a', 'new-a', t0 + 500), true)
  assert.equal(clearedFrom('new-a', t0 + 1000), 'old-a')
  assert.equal(clearedTo('old-a', t0 + 1000), 'new-a')
  // Past the ten minutes, neither way.
  assert.equal(clearedFrom('new-a', t0 + 11 * 60_000), null)
  assert.equal(clearedFrom('never-cleared', t0), null)
})

test('a /clear noted before it was typed, then refused, takes no later move for its own', () => {
  noteCleared('old-b')
  unnoteCleared('old-b')
  assert.equal(linkCleared('old-b', 'new-b'), false, 'a /resume typed there later is not a clear')
  assert.equal(clearedTo('old-b'), 'old-b')
})

test('a /clear alone names nothing; anything else read as a title does', () => {
  for (const t of ['/clear', '/reset', '/new', ' /clear ']) assert.equal(namingTitle(t), null, t)
  for (const t of ['/clear the cache please', '/review', 'fix the build', '/newsletter']) assert.equal(namingTitle(t), t)
  assert.equal(namingTitle(null), null)
})
