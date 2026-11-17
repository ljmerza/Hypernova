// Change 2: a later "Output is being written to".
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeReader } from './ports.ts'

const { r } = makeReader()

test('change 2: backgroundStart takes the first occurrence that has a path', () => {
  const out = (text: string) => r.backgroundStart('Bash', {}, null, { backgroundTaskId: 'b' }, text, 1)!.output
  assert.equal(out('Output is being written to: .output then Output is being written to: /s/c.output'), '/s/c.output')
  assert.equal(out('Output is being written to:  /x.output Output is being written to: /y.output'), '/y.output')
  assert.equal(out('Output is being written to: /a.output Output is being written to: /b.output'), '/a.output')
  assert.equal(out('Output is being written to: nothing here'), null)
})
