// P4. Each model's own week: rolled over at its reset, replaced whole by every look, and left alone by
// status-line readings of the 5-hour window and the week.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import type { ModelWindow } from '../../src/hub.ts' // a type only: erased, it loads nothing
import { throwawayWorld } from './world.ts'

const world = throwawayWorld('hn-model-weeks-')

const hub = await import('../../src/hub.ts')

after(() => world.remove())

const HOUR = 3_600_000
const WEEK = 7 * 24 * HOUR
const weeks = (): ModelWindow[] => (hub.getAllowance().perLlm ?? []).map((m) => ({ caption: m.caption, percentUsed: m.percentUsed, refillTime: m.refillTime }))

test('model weeks roll at their reset, are replaced whole by each look, and a status-line reading leaves them alone', () => {
  const now = Date.now()

  hub.offerLlmAllowance([
    { caption: 'Opus', percentUsed: 38, refillTime: now - HOUR },
    { caption: 'Haiku', percentUsed: 21, refillTime: now + HOUR },
  ])
  const rolled: ModelWindow[] = [
    { caption: 'Opus', percentUsed: 0, refillTime: now - HOUR + WEEK },
    { caption: 'Haiku', percentUsed: 21, refillTime: now + HOUR },
  ]
  assert.deepEqual(weeks(), rolled, 'a week whose reset passed reads empty, its reset one week on; the other as given')

  hub.offerAllowance({ percentUsed: 52, refillTime: now + 2 * HOUR }, null, now + 5_000)
  assert.deepEqual(weeks(), rolled, 'a status-line reading keeps both model weeks')

  hub.offerLlmAllowance([{ caption: 'Haiku', percentUsed: 64, refillTime: now + WEEK }])
  assert.deepEqual(weeks(), [{ caption: 'Haiku', percentUsed: 64, refillTime: now + WEEK }], 'a look with one week replaces both')

  hub.offerLlmAllowance([{ caption: 'Opus', percentUsed: 9, refillTime: null }])
  assert.deepEqual(weeks(), [{ caption: 'Opus', percentUsed: 9, refillTime: null }], 'a week with no reset is kept as it is')
})
