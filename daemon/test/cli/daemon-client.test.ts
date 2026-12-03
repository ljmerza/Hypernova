import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as path from 'node:path'
import { DaemonCallError, daemonCall, daemonHealth, waitUntilAnswering, timing } from '../../src/cli/core/index.ts'
import { closedPort, startDaemon, testMachine, writeFile } from './helpers.ts'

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
  const port = await closedPort()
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

test('change 2: a refusal in either shape becomes the same DaemonCallError', async (t) => {
  const d = await startDaemon(t)
  const { m } = testMachine(t, { apiPort: d.apiPort, localPort: d.localPort })
  d.fail.set('POST /local/settings', { status: 403, body: { error: { code: 'forbidden', message: 'The admin token doesn’t match.' } } })
  d.fail.set('POST /api/codex-engine/recheck', { status: 403, body: { refusal: { cause: 'forbidden', sentence: 'The admin token doesn’t match.' } } })
  const caught: DaemonCallError[] = []
  for (const p of ['/local/settings', '/api/codex-engine/recheck']) {
    await assert.rejects(daemonCall(m, 'POST', p, {}), (e: unknown) => {
      assert.ok(e instanceof DaemonCallError)
      caught.push(e)
      return true
    })
  }
  const [old, now] = caught
  assert.deepEqual([now.status, now.code, now.message, now.name], [old.status, old.code, old.message, old.name])
  assert.deepEqual([now.status, now.code, now.message], [403, 'forbidden', 'The admin token doesn’t match.'])
  // The code is the word the server sent: `cause` is read where `code` was.
  d.fail.set('POST /api/codex-engine/recheck', { status: 403, body: { refusal: { cause: 'off_limits', sentence: 'The admin token doesn’t match.' } } })
  await assert.rejects(daemonCall(m, 'POST', '/api/codex-engine/recheck'), { status: 403, code: 'off_limits', message: 'The admin token doesn’t match.' })
  // A refusal without a cause or sentence falls back the same way an error without them does.
  d.fail.set('POST /api/codex-engine/recheck', { status: 409, body: { refusal: {} } })
  await assert.rejects(daemonCall(m, 'POST', '/api/codex-engine/recheck'), { status: 409, code: 'error', message: 'The daemon answered 409.' })
  // An /api/… call carries Protocol: 2; a /local/… one need not.
  const api = d.requests.filter((r) => r.url.startsWith('/api/'))
  assert.ok(api.length > 0 && api.every((r) => r.headers.protocol === '2'))
})

test('change 2: the stand-in server refuses an /api/… call without Protocol: 2, and daemonCall reads that refusal', async (t) => {
  const d = await startDaemon(t)
  const res = await fetch(`http://127.0.0.1:${d.localPort}/api/codex-engine/recheck`, { method: 'POST' })
  assert.equal(res.status, 426)
  assert.deepEqual(await res.json(), { refusal: { cause: 'app_too_old', sentence: 'Update the app.' } })
  const { m } = testMachine(t, { apiPort: d.apiPort, localPort: d.localPort })
  await assert.rejects(daemonCall(m, 'GET', '/api/nothing-here'), { status: 404, code: 'nothing_there', message: 'No such route.' })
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
  assert.equal(await daemonHealth(await closedPort()), null)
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
  const half = testMachine(t, { apiPort: d.apiPort, localPort: await closedPort() })
  const started = Date.now()
  assert.equal(await waitUntilAnswering(half.m, 150), false)
  assert.ok(Date.now() - started >= 140)
})
