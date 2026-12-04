// U rows: until(), with times of tens of milliseconds.
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { throwaway, until } from '../helpers/kit.ts'

await throwaway('kit-until-', { clean: true })

test('U1: asks right away and resolves with the first truthy result', async () => {
  let asked = 0
  const started = Date.now()
  assert.equal(await until('a value', () => ++asked && 'there'), 'there')
  assert.equal(asked, 1)
  assert.ok(Date.now() - started < 40, 'no wait before the first ask')
})

test('U1: asks every `every` ms until truthy, and takes a promise', async () => {
  const times: number[] = []
  const started = Date.now()
  const got = await until(
    'the third ask',
    async () => {
      times.push(Date.now() - started)
      return times.length === 3 ? { found: 3 } : times.length === 2 ? 0 : null
    },
    { every: 30 },
  )
  assert.deepEqual(got, { found: 3 })
  assert.equal(times.length, 3)
  assert.ok(times[1] - times[0] >= 25 && times[2] - times[1] >= 25, times.join(','))
  assert.ok(times[2] < 200, times.join(','))
})

test('U1: every defaults to 50 ms', async () => {
  const times: number[] = []
  await until('the second ask', () => times.push(Date.now()) === 2)
  assert.ok(times[1] - times[0] >= 45 && times[1] - times[0] < 150, `${times[1] - times[0]}`)
})

test('U2: gives up after ms, saying what it waited for and the detail', async () => {
  const started = Date.now()
  await assert.rejects(
    until('the moon', () => false, { ms: 60, every: 10, detail: () => 'still dark' }),
    (error: Error) => error.message === 'gave up after 60 ms waiting for the moon: still dark',
  )
  const took = Date.now() - started
  assert.ok(took >= 60 && took < 300, `${took}`)
  await assert.rejects(until('nothing', () => '', { ms: 30, every: 10 }), (error: Error) => error.message === 'gave up after 30 ms waiting for nothing')
})

test('U2: ms defaults to 10000', async () => {
  // A clock moved forward makes the default visible without waiting ten seconds.
  const realNow = Date.now
  let shift = 0
  Date.now = () => realNow() + shift
  try {
    let asked = 0
    const waiting = until('the default', () => {
      asked++
      shift = asked === 1 ? 9_990 : 10_010
      return false
    }, { every: 5 })
    await assert.rejects(waiting, (error: Error) => error.message.startsWith('gave up after 10000 ms waiting for the default'))
    assert.equal(asked, 2, 'not given up at 9990 ms, given up past 10000 ms')
  } finally {
    Date.now = realNow
  }
})

test('U3: a check that throws or rejects fails the wait at once with that error', async () => {
  const thrown = new Error('thrown by check')
  let asked = 0
  await assert.rejects(until('a throw', () => {
    if (++asked === 2) throw thrown
    return false
  }, { every: 10 }), (error) => error === thrown)
  assert.equal(asked, 2)
  const rejected = new Error('rejected by check')
  const started = Date.now()
  await assert.rejects(until('a rejection', () => Promise.reject(rejected), { ms: 5000 }), (error) => error === rejected)
  assert.ok(Date.now() - started < 100)
})

test('U4: never more than one check in flight', async () => {
  let inFlight = 0
  let most = 0
  let asked = 0
  await until(
    'slow checks',
    async () => {
      inFlight++
      most = Math.max(most, inFlight)
      await new Promise((done) => setTimeout(done, 25))
      inFlight--
      return ++asked === 4
    },
    { every: 1 },
  )
  assert.equal(most, 1)
  assert.equal(asked, 4)
})
