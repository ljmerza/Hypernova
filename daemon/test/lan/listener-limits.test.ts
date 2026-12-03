// SPEC §7: what the listener holds (lanLimits): connections per source and in all, and its clocks.
// Each test sets lanLimits, restarts the listener (setLanAccess off and on), and puts the defaults back.
import { after, afterEach, before, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir, sleep, waiter } from '../helpers/e2e.ts'
import { recordingHandlers } from './helpers/handlers.ts'
import { tcpOpen, tlsCall, tlsOpen, wholeResponse } from './helpers/net.ts'
import type { Watched } from './helpers/net.ts'

const scratch = scratchDir('hn-lan-limits-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
process.env.HYPERNOVA_LAN_PORT = '0'
process.env.HYPERNOVA_WSL = '0'
delete process.env.HYPERNOVA_WSL_NETWORKING
delete process.env.HYPERNOVA_ADVERTISE // never set; an inherited one must not change lanInfo()

const lan = await import('../../src/lan.ts')
const { settings } = await import('../../src/store.ts')
settings.lanAccess = true

const until = waiter({ ms: 5000, every: 10 })
const rec = recordingHandlers(lan.localnetPhone)
const DEFAULTS = { ...lan.localnetLimits }
const open: Watched[] = []

/** Sets the limits, restarts the listener and returns its new port. */
async function restartWith(limits: Partial<typeof lan.localnetLimits>): Promise<number> {
  Object.assign(lan.localnetLimits, DEFAULTS, limits)
  lan.setLocalnetAccess(false)
  assert.equal(lan.localnetInfo(), null)
  lan.setLocalnetAccess(true)
  await until('the restarted listener to bind', () => lan.localnetInfo() !== null)
  return lan.localnetInfo()!.listenOn
}

/** Resolves with how long after [from] the connection closed, or fails after [ms]. */
async function closesWithin(c: Watched, ms: number, from = c.openedAt): Promise<number> {
  const t = await Promise.race([c.closed, sleep(ms).then(() => -1)])
  if (t === -1) throw new Error(`still open after ${ms} ms`)
  return t - from
}

const track = <W extends Watched>(w: W): W => {
  open.push(w)
  return w
}

before(async () => {
  lan.startLocalnet(rec.handler, rec.upgrade)
  await until('the listener to bind', () => lan.localnetInfo() !== null)
})

afterEach(async () => {
  for (const c of open.splice(0)) c.socket.destroy()
  Object.assign(lan.localnetLimits, DEFAULTS)
})

after(async () => {
  Object.assign(lan.localnetLimits, DEFAULTS)
  rec.close()
  await lan.stopLocalnet()
  rmSync(scratch, { recursive: true, force: true })
})

describe('§7 how many connections', () => {
  test('perSource: the first perSource from 127.0.0.1 stay open, one more is closed at accept; ::1 still gets in; a freed slot lets 127.0.0.1 in again', async () => {
    const port = await restartWith({ perSource: 3, connections: 50, handshakeMs: 8000 })
    const held = [track(await tcpOpen(port)), track(await tcpOpen(port)), track(await tcpOpen(port))]
    const extra = track(await tcpOpen(port))
    const took = await closesWithin(extra, 3000)
    assert.ok(took < 1000, `closed at accept, ${took} ms`)
    assert.equal(extra.text(), '', 'nothing said to it')
    await sleep(300)
    for (const [i, c] of held.entries()) assert.equal(c.isClosed(), false, `held connection ${i + 1} still open`)

    // a TLS request from 127.0.0.1 is dropped too, while one from ::1 is answered
    await assert.rejects(tlsCall({ port, path: '/v4' }), 'a request from 127.0.0.1 over the limit')
    const v6 = await tlsCall({ port, host: '::1', path: '/v6' })
    assert.equal(v6.status, 200)
    assert.equal(v6.json.path, '/v6')

    // one of the first closes: 127.0.0.1 gets in again
    held[0]!.socket.destroy()
    await held[0]!.closed
    let answered = false
    await until('127.0.0.1 to get in after a slot was freed', async () => {
      try {
        answered = (await tlsCall({ port, path: '/again' })).status === 200
      } catch {
        answered = false
      }
      return answered
    }, 2000)
    for (const c of held.slice(1)) assert.equal(c.isClosed(), false)
  })

  test('connections: at most that many open in all; one more, from any address, is closed at once', async () => {
    const port = await restartWith({ connections: 3, perSource: 50, handshakeMs: 8000 })
    const held = [track(await tcpOpen(port)), track(await tcpOpen(port, '::1')), track(await tcpOpen(port))]
    for (const host of ['::1', '127.0.0.1']) {
      const extra = track(await tcpOpen(port, host))
      const took = await closesWithin(extra, 3000)
      assert.ok(took < 1000, `one more from ${host} closed at once, ${took} ms`)
    }
    await assert.rejects(tlsCall({ port, host: '::1' }), 'a request over the limit')
    await sleep(200)
    for (const c of held) assert.equal(c.isClosed(), false, 'the first three still open')
    held[1]!.socket.destroy()
    await held[1]!.closed
    await until('a connection to get in after one closed', async () => {
      try {
        return (await tlsCall({ port, host: '::1' })).status === 200
      } catch {
        return false
      }
    }, 2000)
  })
})

describe('§7 the clocks', () => {
  test('a connection that never starts TLS is closed after about handshakeMs', async () => {
    const port = await restartWith({ handshakeMs: 1000, headersMs: 6000 })
    const c = track(await tcpOpen(port))
    const took = await closesWithin(c, 6000)
    assert.ok(took >= 850, `not before the handshake clock: ${took} ms`)
    assert.ok(took < 4000, `within a few seconds: ${took} ms`)
  })

  test('a connection that starts a TLS handshake and stalls is closed after about handshakeMs', async () => {
    const port = await restartWith({ handshakeMs: 1000, headersMs: 6000 })
    const c = track(await tcpOpen(port))
    c.socket.write(Buffer.from([0x16, 0x03, 0x01, 0x02, 0x00, 0x01])) // a ClientHello record's first bytes, then nothing
    const took = await closesWithin(c, 6000)
    assert.ok(took >= 850, `${took} ms`)
    assert.ok(took < 4000, `${took} ms`)
  })

  test('a TLS connection that says nothing after the handshake is closed after about headersMs', async () => {
    const port = await restartWith({ handshakeMs: 500, headersMs: 1500 })
    const c = track(await tlsOpen(port))
    const took = await closesWithin(c, 7000)
    assert.ok(took >= 1350, `the headers clock, not the handshake one: ${took} ms`)
    assert.ok(took < 4500, `within a few seconds: ${took} ms`)
    assert.equal(c.text(), '', 'no answer to silence')
  })

  test('headers that never end (a line more often than headersMs) are answered HTTP/1.1 408 and closed', async () => {
    const port = await restartWith({ headersMs: 1000 })
    const seen = rec.seen.length
    const c = track(await tlsOpen(port))
    c.socket.write('GET /slow HTTP/1.1\r\nHost: 127.0.0.1\r\n')
    let n = 0
    const drip = setInterval(() => {
      if (!c.isClosed()) c.socket.write(`X-Drip-${n++}: still going\r\n`)
    }, 250)
    try {
      const took = await closesWithin(c, 6000)
      assert.match(c.text(), /^HTTP\/1\.1 408/, 'answered 408')
      assert.ok(n >= 3, `kept sending lines (${n}), never quiet for headersMs`)
      assert.ok(took >= 850, `not before headersMs: ${took} ms`)
      assert.ok(took < 5000, `within a few seconds: ${took} ms`)
      assert.equal(rec.seen.length, seen, 'the handler never ran')
    } finally {
      clearInterval(drip)
    }
  })

  test('on a kept-alive connection, a second request whose headers never end is answered 408 and closed too', async () => {
    const port = await restartWith({ keepAliveMs: 1000, headersMs: 1000 })
    const c = track(await tlsOpen(port))
    c.socket.write('GET /first HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n')
    await c.waitText(wholeResponse, 3000)
    const firstAnswer = c.text().length
    const started = Date.now()
    c.socket.write('GET /second HTTP/1.1\r\nHost: 127.0.0.1\r\n')
    let n = 0
    const drip = setInterval(() => {
      if (!c.isClosed()) c.socket.write(`X-Drip-${n++}: still going\r\n`)
    }, 250)
    try {
      const took = await closesWithin(c, 8000, started)
      assert.match(c.text().slice(firstAnswer), /^HTTP\/1\.1 408/, 'the second request answered 408')
      assert.ok(took < 5000, `within a few seconds: ${took} ms`)
      assert.ok(!rec.seen.some((s) => s.path === '/second'), 'the handler never saw it')
    } finally {
      clearInterval(drip)
    }
  })

  test('a kept-alive connection quiet after a whole request and answer is closed after about keepAliveMs', async () => {
    const port = await restartWith({ keepAliveMs: 1000, headersMs: 8000, handshakeMs: 8000 })
    const c = track(await tlsOpen(port))
    c.socket.write('GET /once HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n')
    await c.waitText(wholeResponse, 3000)
    const answeredAt = Date.now()
    assert.match(c.text(), /^HTTP\/1\.1 200/)
    assert.doesNotMatch(c.text(), /\r\nconnection: close/i, 'the answer kept the connection alive')
    const took = await closesWithin(c, 8000, answeredAt)
    assert.ok(took >= 800, `the keep-alive clock: ${took} ms`)
    assert.ok(took < 4000, `about keepAliveMs, well before headersMs: ${took} ms`)
  })

  test('headers in time and a body later than headersMs still get the answer: only the headers are on that clock', async () => {
    const port = await restartWith({ headersMs: 1000 })
    const c = track(await tlsOpen(port))
    c.socket.write('POST /late-body HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: text/plain\r\nContent-Length: 11\r\n\r\n')
    await sleep(1800)
    assert.equal(c.isClosed(), false, 'still open with the body outstanding')
    c.socket.write('hello there')
    const text = await c.waitText(wholeResponse, 4000)
    assert.match(text, /^HTTP\/1\.1 200/)
    const body = JSON.parse(text.slice(text.indexOf('\r\n\r\n') + 4))
    assert.equal(body.body, 'hello there')
    assert.equal(body.path, '/late-body')
  })
})

describe('§7 the defaults come back', () => {
  test('lanLimits is back to its defaults after the tests above', async () => {
    assert.deepEqual({ ...lan.localnetLimits }, DEFAULTS)
    const port = await restartWith({})
    assert.equal((await tlsCall({ port })).status, 200)
  })
})
