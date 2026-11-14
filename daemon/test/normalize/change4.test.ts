// Change 4: the model's name when Claude Code quotes it and says more after it.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { newReader } from './fakes.ts'

const { r } = newReader()

test('a quoted name followed by an "and saved" clause', () => {
  assert.equal(r.modelNamedIn('Set model to `Fable 5.2` and saved as your default for new sessions'), 'Fable 5.2')
})

test('an id in brackets inside the quotes wins', () => {
  assert.equal(r.modelNamedIn('Set model to `Opus 5.5 (claude-opus-5-5)` and saved as your default for new sessions'), 'claude-opus-5-5')
})

test('a name in bold marks', () => {
  assert.equal(r.modelNamedIn('Set model to **Fable 5.2** and saved as your default for new sessions'), 'Fable 5.2')
})

test('an unquoted name with the "and saved" clause', () => {
  assert.equal(r.modelNamedIn('Set model to Fable 5.2 and saved as your default for new sessions'), 'Fable 5.2')
  assert.equal(r.modelNamedIn('Set model to Fable 5.2 AND SAVED AS YOUR DEFAULT'), 'Fable 5.2')
})

test('a quote that never closes is read as before', () => {
  assert.equal(r.modelNamedIn('Set model to `Fable 5.2'), '`Fable 5.2')
  assert.equal(r.modelNamedIn('Set model to `Opus 4.1 (claude-opus-4-1)'), 'claude-opus-4-1')
})

test('empty quotes give no name', () => {
  assert.equal(r.modelNamedIn('Set model to `` and saved as your default for new sessions'), null)
  assert.equal(r.modelNamedIn('Set model to `  `'), null)
  assert.equal(r.modelNamedIn('Set model to **** and more'), null)
})

test('the older lines still read as before', () => {
  assert.equal(r.modelNamedIn('Set model to Opus 4.1 (claude-opus-4-1)'), 'claude-opus-4-1')
  assert.equal(r.modelNamedIn('Set model to Default (recommended)'), 'Default')
  assert.equal(r.modelNamedIn('Set model to \x1b[1mx\x1b[0m (a-b) and (c/d) (e f-g)'), 'c/d')
  assert.equal(r.modelNamedIn(`Set model to \`${'m'.repeat(81)}\` and saved`), null)
})
