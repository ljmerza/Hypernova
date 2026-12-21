// The count behind `hypernova isolated run`'s limit (iso/limit.ts, docs/PROTOCOL.md, "How many at once"): when a start is refused
// for how many run, and what the refusal says. The same through the real routes, terminals and command is in
// command-limit.test.ts; this one needs neither Docker nor a terminal.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { throwaway } from '../helpers/kit.ts'

await throwaway('hn-iso-limit-unit-', { clean: true, quiet: true })
const { startRefusal } = await import('../../src/iso/limit.ts')
const { COMMAND_LIMITS, commandLimit, setCommandLimit } = await import('../../src/iso/setup.ts')
const { settings } = await import('../../src/store.ts')
const { Refusal } = await import('../../src/http/kit.ts')
const S = settings as Record<string, unknown>

const ids = (n: number) => Array.from({ length: n }, (_, i) => ({ run: `run${i}`, id: `id-${i}` }))

test('1, 3, 5, 10 and unlimited are the stops, and 1 is the default', () => {
  assert.deepEqual([...COMMAND_LIMITS], [1, 3, 5, 10, 'unlimited'])
  delete S.isolatedCommandLimit
  assert.equal(commandLimit(), 1)
})

test('the default 1 refuses a second, saying One and which runs, as it always has', () => {
  assert.equal(startRefusal(1, [], false), null)
  const r = startRefusal(1, ids(1), false)
  assert.ok(r instanceof Refusal)
  assert.equal(r.status, 409)
  assert.equal(r.code, 'isolated_run_busy')
  assert.equal(r.message, 'One isolated session at a time from this command: id-0 still runs. Stop it first, or wait for its end.')
  assert.deepEqual(r.extra, { running: ['id-0'], runningIn: 'id-0' })
})

test('3: two more may start, the fourth is refused with the three ids', () => {
  assert.equal(startRefusal(3, ids(2), false), null)
  const r = startRefusal(3, ids(3), false)!
  assert.equal(r.code, 'isolated_run_busy')
  assert.equal(r.message, 'Three isolated sessions at a time from this command: id-0, id-1, id-2 still run. Stop one first, or wait for one to end.')
  assert.deepEqual(r.extra?.running, ['id-0', 'id-1', 'id-2'])
})

test('5 and 10 say Five and Ten; only the count decides', () => {
  assert.equal(startRefusal(5, ids(4), false), null)
  assert.match(startRefusal(5, ids(5), false)!.message, /^Five isolated sessions at a time from this command: /)
  assert.equal(startRefusal(10, ids(9), false), null)
  assert.match(startRefusal(10, ids(10), false)!.message, /^Ten isolated sessions at a time from this command: /)
  assert.equal(startRefusal(10, ids(10), false)!.extra?.running instanceof Array, true)
})

test('unlimited never refuses for the count, however many run', () => {
  for (const n of [0, 1, 3, 10, 11, 200]) assert.equal(startRefusal('unlimited', ids(n), false), null, String(n))
})

test('lowered below how many run: refused until fewer run, and each count in between still says so', () => {
  for (const n of [3, 2, 1]) assert.equal(startRefusal(1, ids(n), false)!.code, 'isolated_run_busy', String(n))
  assert.equal(startRefusal(1, ids(0), false), null)
  assert.equal(startRefusal(3, ids(5), false)!.extra?.running instanceof Array, true)
})

test('one that is only just starting or ending holds a place but has no id yet, and the words say so', () => {
  const taken = [{ run: 'a', id: 'id-a' }, { run: 'b', id: null }]
  const r = startRefusal(1, [{ run: 'b', id: null }], false)!
  assert.match(r.message, /^One isolated session at a time from this command: another is just starting or ending\.$/)
  assert.deepEqual(r.extra, { running: [] })
  const two = startRefusal(3, [...taken, { run: 'c', id: 'id-c' }], false)!
  assert.match(two.message, /id-a, id-c still run, and one more is just starting or ending/)
  assert.deepEqual(two.extra?.running, ['id-a', 'id-c'])
})

test('a start that is going on is refused, though there is room, by saying so; at the limit by the count', () => {
  const r = startRefusal(3, ids(1), true)!
  assert.equal(r.code, 'isolated_run_busy')
  assert.match(r.message, /another is just starting at this moment/)
  assert.equal(startRefusal('unlimited', [], true)!.code, 'isolated_run_busy')
  assert.match(startRefusal(1, ids(1), true)!.message, /id-0 still runs/)
})

test('the limit is kept only as one of the five; anything else is refused and changes nothing', () => {
  setCommandLimit(3)
  assert.equal(commandLimit(), 3)
  for (const v of [0, 2, 4, 11, -1, 3.5, '3', 'Unlimited', '', null, undefined, true, [3], {}]) {
    assert.throws(() => setCommandLimit(v), (e: any) => e instanceof Refusal && e.status === 400 && e.code === 'setting_wrong', JSON.stringify(v))
    assert.equal(commandLimit(), 3)
  }
  setCommandLimit('unlimited')
  assert.equal(commandLimit(), 'unlimited')
  for (const v of [2, '3', 0, null, true, 'x']) {
    S.isolatedCommandLimit = v
    assert.equal(commandLimit(), 1, JSON.stringify(v))
  }
  delete S.isolatedCommandLimit
})
