// D rows against the server's own modules (here, the stand-ins with working bodies; later, the real server). The
// claims are the kit's side only: the listeners open and close, calls reach the port and come back parsed. What a
// path answers is the server's business, so no test here depends on it beyond GET /api/health answering 2xx.
import assert from 'node:assert/strict'
import { connect } from 'node:net'
import { test } from 'node:test'
import { pairedDaemon, rawCall, throwaway } from '../helpers/kit.ts'

const place = await throwaway('kit-daemon-', { ports: true, clean: true, quiet: true })
const daemon = await pairedDaemon()

const reachable = (port: number): Promise<boolean> =>
  new Promise((done) => {
    const socket = connect(port, '127.0.0.1')
    socket.once('connect', () => {
      socket.destroy()
      done(true)
    })
    socket.once('error', () => done(false))
  })
const isStatus = (status: number): boolean => Number.isInteger(status) && status >= 100 && status <= 599

test('D2, D5: the handle reads its ports from the variables and holds the paired token', () => {
  assert.equal(daemon.api, place.api)
  assert.equal(daemon.local, place.local)
  assert.match(daemon.token, /^[A-Za-z0-9]{40,}$/)
  assert.equal(daemon.ready, undefined)
})

test('D4, D5a: by the first test the before hook has opened both listeners, and health answers 2xx', async () => {
  const health = await rawCall(daemon.api, { method: 'GET', path: '/api/health' })
  assert.ok(health.status >= 200 && health.status < 300, `${health.status}`)
  assert.equal(await reachable(daemon.local), true)
})

test('D6: call() reaches the API port and comes back parsed', async () => {
  const got = await daemon.call('POST', '/api/kit-test-probe', { from: 'kit' })
  assert.ok(isStatus(got.status))
  assert.equal(typeof got.text, 'string')
  assert.equal(typeof got.headers, 'object')
  assert.deepEqual(got.json, got.text ? safeParse(got.text) : null)
})

test('D7: callAs() reaches the API port with another token or none', async () => {
  for (const token of ['not-a-paired-token', null]) {
    const got = await daemon.callAs(token, 'GET', '/api/kit-test-probe')
    assert.ok(isStatus(got.status))
    assert.deepEqual(got.json, got.text ? safeParse(got.text) : null)
  }
})

test('D8: pair() pairs another phone without failing', async () => {
  await daemon.pair('kit0second0phone0token0000000000000000000', { id: 'kit-second', name: 'Second', model: 'Tablet' })
})

test('D5: opening while open does nothing; close closes both listeners; closing twice is fine', async () => {
  await daemon.open()
  assert.equal(await reachable(daemon.api), true)
  const health = await rawCall(daemon.api, { method: 'GET', path: '/api/health' })
  assert.ok(health.status >= 200 && health.status < 300)
  await daemon.close()
  assert.equal(await reachable(daemon.api), false)
  assert.equal(await reachable(daemon.local), false)
  await daemon.close()
  // The kit's own after hook closes it once more, which does nothing.
})

function safeParse(text: string): unknown {
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}
