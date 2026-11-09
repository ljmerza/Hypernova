import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as path from 'node:path'
import { DaemonCallError, daemonCall, daemonHealth, waitUntilAnswering, timing } from '../../src/cli/core/index.ts'
import { deadPort, startDaemon, testMachine, writeFile } from './helpers.ts'

test('daemonCall sends the admin token and a JSON body', async (t) => {
  const d = await startDaemon(t, { status: { ok: 1 } })
  const { m } = testMachine(t, { apiPort: d.apiPort, localPort: d.localPort })
  writeFile(path.join(m.stateDir, 'admin-token'), '  tok-test-123  \n')
  assert.deepEqual(await daemonCall(m, 'GET', '/local/status'), { ok: 1 })
  await daemonCall(m, 'POST', '/local/settings', { lanAccess: true })
  const [get, post] = d.requests
  assert.equal(get.headers.authorization, 'Bearer tok-test-123')
  assert.equal(get.headers['content-type'], undefined)
  assert.equal(get.port, 'local')
  assert.equal(post.headers['content-type'], 'application/json')
  assert.deepEqual(post.body, { lanAccess: true })
})

test('daemonCall without a token sends no authorization header', async (t) => {
  const d = await startDaemon(t)
  const { m } = testMachine(t, { apiPort: d.apiPort, localPort: d.localPort })
  await daemonCall(m, 'GET', '/local/devices')
  writeFile(path.join(m.stateDir, 'admin-token'), '\n')
  await daemonCall(m, 'GET', '/local/devices')
  assert.equal(d.requests[0].headers.authorization, undefined)
  assert.equal(d.requests[1].headers.authorization, undefined)
})

test('daemonCall errors: not running, an error answer, a bare status', async (t) => {
  const port = await deadPort()
  const down = testMachine(t, { localPort: port })
  await assert.rejects(daemonCall(down.m, 'GET', '/local/status'), (e: unknown) => {
    assert.ok(e instanceof DaemonCallError)
    assert.equal(e.status, 0)
    assert.equal(e.code, 'not_running')
    assert.equal(e.message, `The daemon isn’t answering on 127.0.0.1:${port}.`)
    return true
  })

  const d = await startDaemon(t)
  const { m } = testMachine(t, { apiPort: d.apiPort, localPort: d.localPort })
  d.fail.set('POST /local/settings', { status: 400, body: { error: { code: 'bad_setting', message: 'No such setting.' } } })
  await assert.rejects(daemonCall(m, 'POST', '/local/settings', {}), { status: 400, code: 'bad_setting', message: 'No such setting.' })
  d.fail.set('GET /local/status', { status: 500 })
  await assert.rejects(daemonCall(m, 'GET', '/local/status'), { status: 500, code: 'error', message: 'The daemon answered 500.' })
})

test('daemonCall resolves null for an empty answer', async (t) => {
  const d = await startDaemon(t)
  d.status = undefined
  const { m } = testMachine(t, { apiPort: d.apiPort, localPort: d.localPort })
  assert.equal(await daemonCall(m, 'GET', '/local/status'), null)
})

test('daemonHealth', async (t) => {
  const d = await startDaemon(t)
  assert.deepEqual(await daemonHealth(d.apiPort), { ok: true, protocol: 1, name: 'box' })
  assert.equal(await daemonHealth(await deadPort()), null)
  d.health = false
  assert.equal(await daemonHealth(d.localPort), null)
})

test('waitUntilAnswering', async (t) => {
  const saved = timing.answerPollMs
  timing.answerPollMs = 20
  t.after(() => { timing.answerPollMs = saved })
  const d = await startDaemon(t)
  const { m } = testMachine(t, { apiPort: d.apiPort, localPort: d.localPort })
  assert.equal(await waitUntilAnswering(m, 1000), true)
  const half = testMachine(t, { apiPort: d.apiPort, localPort: await deadPort() })
  const started = Date.now()
  assert.equal(await waitUntilAnswering(half.m, 150), false)
  assert.ok(Date.now() - started >= 140)
})
