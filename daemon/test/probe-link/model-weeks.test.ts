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
const weeks = (): ModelWindow[] => (hub.getUsage().models ?? []).map((m) => ({ label: m.label, pct: m.pct, resetsAt: m.resetsAt }))

test('model weeks roll at their reset, are replaced whole by each look, and a status-line reading leaves them alone', () => {
  const now = Date.now()

  hub.offerModelUsage([
    { label: 'Opus', pct: 38, resetsAt: now - HOUR },
    { label: 'Haiku', pct: 21, resetsAt: now + HOUR },
  ])
  const rolled: ModelWindow[] = [
    { label: 'Opus', pct: 0, resetsAt: now - HOUR + WEEK },
    { label: 'Haiku', pct: 21, resetsAt: now + HOUR },
  ]
  assert.deepEqual(weeks(), rolled, 'a week whose reset passed reads empty, its reset one week on; the other as given')

  hub.offerUsage({ pct: 52, resetsAt: now + 2 * HOUR }, null, now + 5_000)
  assert.deepEqual(weeks(), rolled, 'a status-line reading keeps both model weeks')

  hub.offerModelUsage([{ label: 'Haiku', pct: 64, resetsAt: now + WEEK }])
  assert.deepEqual(weeks(), [{ label: 'Haiku', pct: 64, resetsAt: now + WEEK }], 'a look with one week replaces both')

  hub.offerModelUsage([{ label: 'Opus', pct: 9, resetsAt: null }])
  assert.deepEqual(weeks(), [{ label: 'Opus', pct: 9, resetsAt: null }], 'a week with no reset is kept as it is')
})
