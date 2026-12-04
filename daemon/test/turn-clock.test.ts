// Session.roundLaunchTime, the session sheet's "This turn" and Home's "for 12 min": set as a session
// goes into a turn (or from the time the patch brings: Claude Code's registry stamp), kept through
// a stop for the owner's answer, cleared when the turn is over.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { throwaway } from './helpers/kit.ts'

const place = await throwaway('hn-turn-', { make: ['proj'] })

const hub = await import('../src/hub.ts')
const cwd = place.at('proj')
const turn = (id: string) => hub.listChats().find((s) => s.ref === id)!.roundLaunchTime
const wait = (ms: number) => new Promise((r) => setTimeout(r, ms))

test('a turn starts, holds through needing you, and ends', async () => {
  hub.upsertChat('t1', { workFolder: cwd })
  assert.equal(turn('t1'), null)
  const t0 = Date.now()
  hub.setCondition('t1', 'busy')
  const started = turn('t1')!
  assert.ok(started >= t0 && started <= Date.now())
  await wait(5)
  hub.setCondition('t1', 'your_turn')
  hub.setCondition('t1', 'busy', 'Bash: npm test')
  assert.equal(turn('t1'), started)
  hub.setCondition('t1', 'resting')
  assert.equal(turn('t1'), null)
  // The next prompt is a new turn.
  await wait(5)
  hub.setCondition('t1', 'launching')
  assert.ok(turn('t1')! > started)
  hub.setCondition('t1', 'over')
  assert.equal(turn('t1'), null)
})

test('a session first seen working is in a turn from then; a patch without a state keeps it', () => {
  hub.upsertChat('t2', { workFolder: cwd, condition: 'busy' })
  const started = turn('t2')!
  assert.ok(started > 0)
  hub.upsertChat('t2', { busyWith: 'Reading App.kt', recentTime: Date.now() })
  assert.equal(turn('t2'), started)
  hub.upsertChat('t2', { condition: 'broke' })
  assert.equal(turn('t2'), null)
})

test("a time the patch brings (the registry's stamp, seen mid-turn after a restart) is the turn's start", () => {
  hub.upsertChat('t3', { workFolder: cwd, condition: 'busy', roundLaunchTime: 1_000 })
  assert.equal(turn('t3'), 1_000)
  hub.setCondition('t3', 'your_turn')
  hub.setCondition('t3', 'busy')
  assert.equal(turn('t3'), 1_000)
  hub.setCondition('t3', 'resting')
  assert.equal(turn('t3'), null)
})
