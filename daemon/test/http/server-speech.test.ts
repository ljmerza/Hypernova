// The voice typing socket's way in: a paired device's own token (and certificate on the local network), nothing else; closed when the device is removed.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { WebSocket } from 'ws'
import type { Rig } from './server-standin.ts'
import { makeRig, waitFor } from './server-standin.ts'
import { openSpeech } from '../../src/speech.ts'

let rig: Rig
let opened = 0
const speech = openSpeech({ at: () => '127.0.0.1:1', setAt() {}, log() {}, files: { ready: () => true, state: () => ({ condition: 'absent' as const, got: 0, bytes: 0, cannot: null, trouble: null }), start() {}, remove: async () => {} }, engine: { warm() {}, read: async () => '', stop() {} } })
before(async () => { rig = await makeRig({ speech: (ws) => { opened++; speech.live(ws) } }) })
after(async () => { await rig.close() })

function dial(port: number, path: string, headers: Record<string, string> = {}): Promise<{ ws: WebSocket; said: any[]; status: number; code: () => number | null }> {
  return new Promise((resolve) => {
    const ws = new WebSocket(`ws://127.0.0.1:${port}${path}`, { headers: { protocol: '2', ...headers } })
    const said: any[] = []
    let code: number | null = null
    ws.on('error', () => {})
    ws.on('close', (c) => { code = c })
    ws.on('message', (d) => said.push(JSON.parse(String(d))))
    ws.on('open', () => resolve({ ws, said, status: 101, code: () => code }))
    ws.on('unexpected-response', (_q, res) => { resolve({ ws, said, status: res.statusCode ?? 0, code: () => code }); res.resume(); ws.terminate() })
  })
}

test('a paired device gets in, and its take is its own', async () => {
  const d = await dial(rig.api, '/api/speech/live', { authorization: 'Bearer tokA' })
  assert.equal(d.status, 101)
  await waitFor(() => d.said.length === 1)
  assert.deepEqual(d.said[0], { topic: 'speech.ready' })
  d.ws.send('{"topic":"speech.done"}')
  await waitFor(() => d.code() !== null)
  assert.deepEqual(d.said[1], { topic: 'speech.over', words: '' })
  assert.equal(d.code(), 1000)
})

test('no token, a wrong one, or no certificate on the local network: refused, and nothing is opened', async () => {
  const was = opened
  assert.equal((await dial(rig.api, '/api/speech/live')).status, 401)
  assert.equal((await dial(rig.api, '/api/speech/live', { authorization: 'Bearer nobody' })).status, 401)
  assert.equal((await dial(rig.lan, '/api/speech/live', { authorization: 'Bearer tokA' })).status, 401)
  assert.equal((await dial(rig.api, '/api/speech/live', { authorization: 'Bearer tokA', protocol: '1' })).status, 426)
  assert.equal((await dial(rig.api, '/api/speech/other', { authorization: 'Bearer tokA' })).status, 401)
  assert.equal(opened, was)
})

test('a device that is removed is cut off in the middle of a take', async () => {
  const d = await dial(rig.api, '/api/speech/live', { authorization: 'Bearer tokA' })
  await waitFor(() => d.said.length === 1)
  rig.servers.forgetDevice('devA')
  await waitFor(() => d.code() !== null)
  assert.notEqual(d.code(), 1000)
})
