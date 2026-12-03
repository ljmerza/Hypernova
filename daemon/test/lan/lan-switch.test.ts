// SPEC §8: turning the listener off and on (setLanAccess, lanEnabled, stopLan) and what every client is told.
import { after, before, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir, sleep, waiter } from '../helpers/e2e.ts'
import { recordingHandlers } from './helpers/handlers.ts'
import { connectError, tlsCall, tlsOpen } from './helpers/net.ts'

const scratch = scratchDir('hn-lan-switch-')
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
const { joinClient: addClient } = await import('../../src/hub.ts')
// This file is about the switch: the listener is first started with access off (see the first test).
settings.lanAccess = false

const until = waiter({ ms: 5000, every: 10 })
const rec = recordingHandlers(lan.localnetPhone)
/** Two clients of the hub, each recording the text it is sent. */
const heard: [string[], string[]] = [[], []]
const removers = heard.map((list) => addClient({ send: (t: string) => list.push(t) }))
const lanMessages = (list: string[]): any[] => list.map((t) => JSON.parse(t)).filter((m) => m.topic === 'local_net.changed')

let firstPort = 0
let firstFp = ''

after(async () => {
  for (const r of removers) r()
  rec.close()
  await lan.stopLocalnet()
  rmSync(scratch, { recursive: true, force: true })
})

describe('§8 lanEnabled', () => {
  test('with settings.lanAccess false, startLan() does not start the listener; setLanAccess(true) starts it and tells every client', async () => {
    assert.equal(lan.localnetEnabled(), false)
    lan.startLocalnet(rec.handler, rec.upgrade)
    await sleep(300)
    assert.equal(lan.localnetInfo(), null, 'not running while access is off')
    lan.setLocalnetAccess(true)
    assert.equal(settings.lanAccess, true)
    await until('the listener to bind', () => lan.localnetInfo() !== null)
    firstPort = lan.localnetInfo()!.listenOn
    firstFp = lan.localnetInfo()!.certHash
    assert.ok(firstPort > 0)
    await until('every client to hear of it', () => heard.every((l) => lanMessages(l).some((m) => m.localNet?.listenOn === firstPort)))
  })

  test('lanEnabled() follows settings.lanAccess when it is true or false', () => {
    settings.lanAccess = false
    assert.equal(lan.localnetEnabled(), false)
    settings.lanAccess = true
    assert.equal(lan.localnetEnabled(), true)
    settings.lanAccess = false
    assert.equal(lan.localnetEnabled(), false)
    settings.lanAccess = true
  })
})

describe('§8 setLanAccess', () => {
  test('setLanAccess(false) while running: lanInfo null, port refuses, open connections closed, setting false, every client told localNet:null', async () => {
    assert.equal((await tlsCall({ port: firstPort, pin: firstFp })).status, 200, 'running first')
    const kept = await tlsOpen(firstPort)
    const before = heard.map((l) => l.length)

    lan.setLocalnetAccess(false)

    assert.equal(lan.localnetInfo(), null, 'lanInfo')
    assert.equal(settings.lanAccess, false, 'settings.lanAccess')
    assert.equal(lan.localnetEnabled(), false, 'lanEnabled')
    await Promise.race([kept.closed, sleep(3000).then(() => Promise.reject(new Error('the open connection was left open')))])
    assert.equal(await connectError(firstPort), 'ECONNREFUSED', 'the port refuses new connections (IPv4)')
    assert.equal(await connectError(firstPort, '::1'), 'ECONNREFUSED', 'the port refuses new connections (IPv6)')
    for (const [i, list] of heard.entries()) {
      const got = list.slice(before[i])
      assert.deepEqual(got, ['{"topic":"local_net.changed","localNet":null}'], `client ${i + 1}`)
    }
  })

  test('setLanAccess(true): runs on a new port, setting true, every client told the new port and the same fingerprint, nothing else', async () => {
    const before = heard.map((l) => l.length)
    lan.setLocalnetAccess(true)
    assert.equal(settings.lanAccess, true)
    assert.equal(lan.localnetEnabled(), true)
    await until('the listener to bind again', () => lan.localnetInfo() !== null)
    const info = lan.localnetInfo()!
    assert.ok(info.listenOn > 0)
    assert.equal(info.certHash, firstFp, 'the certificate is kept')
    await until('every client to hear of it', () => heard.every((l, i) => lanMessages(l.slice(before[i])).some((m) => m.localNet !== null)))
    for (const [i, list] of heard.entries()) {
      const msgs = lanMessages(list.slice(before[i]))
      assert.ok(msgs.length >= 1, `client ${i + 1}`)
      for (const m of msgs) {
        assert.deepEqual(Object.keys(m).sort(), ['localNet', 'topic'])
        assert.deepEqual(Object.keys(m.localNet).sort(), ['certHash', 'ips', 'listenOn'], 'no other field (nothing per device)')
        assert.equal(m.localNet.listenOn, info.listenOn, 'the new port')
        assert.equal(m.localNet.certHash, firstFp, 'the same fingerprint')
        assert.deepEqual(m.localNet.ips, info.ips)
        assert.deepEqual(m.localNet.ips, lan.offeredAddresses())
      }
    }
    const a = await tlsCall({ port: info.listenOn, pin: firstFp })
    assert.equal(a.status, 200, 'the new port answers with the same certificate')
  })

  test('setLanAccess(false) then (true) twice over keeps the same fingerprint and a working port', async () => {
    lan.setLocalnetAccess(false)
    assert.equal(lan.localnetInfo(), null)
    lan.setLocalnetAccess(true)
    await until('bound', () => lan.localnetInfo() !== null)
    assert.equal(lan.localnetInfo()!.certHash, firstFp)
    assert.equal((await tlsCall({ port: lan.localnetInfo()!.listenOn, pin: firstFp })).status, 200)
  })
})

describe('§8 stopLan', () => {
  test('stopLan() stops it: lanInfo() is null and the port refuses', async () => {
    const port = lan.localnetInfo()!.listenOn
    await lan.stopLocalnet()
    assert.equal(lan.localnetInfo(), null)
    assert.equal(await connectError(port), 'ECONNREFUSED')
  })
})
