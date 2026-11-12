import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { openStore, type Device } from '../../src/store/core.ts'
import { setup, notInside, sameSecret } from './helpers.ts'

const TOKEN = 'phone-token-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'
const OTHER = 'phone-token-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb'
const hash = (t: string) => createHash('sha256').update(t, 'utf8').digest('hex')

function phone(id: string, at: number): Omit<Device, 'tokenHash'> {
  return { id, name: `Phone ${id}`, model: 'iPhone', createdAt: at, lastSeenAt: at, appVersion: '1.2' }
}

test('add and list devices', t => {
  const h = setup(t)
  const s = openStore(h.host)
  const rec = s.addDevice(phone('a', h.clock.t), TOKEN)
  sameSecret(rec.tokenHash, hash(TOKEN), 'tokenHash is the hex sha256')
  assert.match(rec.tokenHash, /^[0-9a-f]{64}$/)
  s.addDevice({ ...phone('b', h.clock.t), client: 'desktop' }, OTHER)

  const list = s.listDevices()
  assert.deepEqual(list.map(d => d.id), ['a', 'b'])
  for (const d of list) assert.ok(!('tokenHash' in d))
  assert.equal(list[1]!.client, 'desktop')

  // a copy: changing it changes nothing stored
  list[0]!.name = 'changed'
  list.pop()
  assert.equal(s.listDevices()[0]!.name, 'Phone a')
  assert.equal(s.listDevices().length, 2)

  const file = h.readJsonFile('devices.json') as Device[]
  assert.deepEqual(file.map(d => d.id), ['a', 'b'])
  assert.equal(h.mode('devices.json'), 0o600)
  notInside(h.read('devices.json'), TOKEN, 'device token in devices.json')
})

test('deviceForToken finds by hash; wrong token or length gives null', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.addDevice(phone('a', h.clock.t), TOKEN)
  assert.equal(s.deviceForToken(TOKEN)?.id, 'a')
  assert.equal(s.deviceForToken(OTHER), null)
  assert.equal(s.deviceForToken(''), null)
  assert.equal(s.deviceForToken(TOKEN + 'x'), null)
  // the stored record is returned
  assert.equal(s.deviceForToken(TOKEN), s.getDevice('a'))
})

test('deviceForToken: records with a hash of another length or no string hash never match', t => {
  const h = setup(t)
  h.put('devices.json', JSON.stringify([
    { id: 'short', name: 'x', model: 'm', createdAt: 0, lastSeenAt: 0, tokenHash: hash(TOKEN).slice(0, 10) },
    { id: 'none', name: 'x', model: 'm', createdAt: 0, lastSeenAt: 0 },
    { id: 'num', name: 'x', model: 'm', createdAt: 0, lastSeenAt: 0, tokenHash: 5 },
    { id: 'upper', name: 'x', model: 'm', createdAt: 0, lastSeenAt: 0, tokenHash: hash(OTHER).toUpperCase() },
  ]))
  const s = openStore(h.host)
  assert.equal(s.deviceForToken(TOKEN), null)
  assert.equal(s.deviceForToken(OTHER), null)
  assert.equal(s.deviceForToken(undefined as unknown as string), null)
})

test('deviceForToken uses timingSafeEqual', async () => {
  const { readFileSync } = await import('node:fs')
  const src = readFileSync(new URL('../../src/store/core.ts', import.meta.url), 'utf8')
  assert.match(src, /timingSafeEqual\(/)
})

test('lastSeenAt is written only after 60 s', t => {
  const h = setup(t)
  const s = openStore(h.host)
  const t0 = h.clock.t
  s.addDevice(phone('a', t0), TOKEN)
  const writes = () => h.writes.filter(w => w === h.file('devices.json')).length
  const before = writes()

  h.clock.t = t0 + 30_000
  assert.equal(s.deviceForToken(TOKEN)?.lastSeenAt, t0)
  h.clock.t = t0 + 60_000
  assert.equal(s.deviceForToken(TOKEN)?.lastSeenAt, t0)
  assert.equal(writes(), before, 'nothing written within 60 s')

  h.clock.t = t0 + 60_001
  assert.equal(s.deviceForToken(TOKEN)?.lastSeenAt, t0 + 60_001)
  assert.equal(writes(), before + 1)
  assert.equal((h.readJsonFile('devices.json') as Device[])[0]!.lastSeenAt, t0 + 60_001)

  h.clock.t = t0 + 90_000
  s.deviceForToken(TOKEN)
  assert.equal(writes(), before + 1)
})

test('adding the same id again replaces it and moves it to the end', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.addDevice(phone('a', 1), TOKEN)
  s.addDevice(phone('b', 2), OTHER)
  s.addDevice({ ...phone('a', 3), name: 'New A' }, 'third-token')
  assert.deepEqual(s.listDevices().map(d => [d.id, d.name]), [['b', 'Phone b'], ['a', 'New A']])
  assert.equal(s.deviceForToken(TOKEN), null, 'old token no longer works')
  assert.equal(s.deviceForToken('third-token')?.id, 'a')
})

test('certificates: set, find, replace', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.addDevice(phone('a', 1), TOKEN)
  const fp1 = 'a'.repeat(64)
  const fp2 = 'b'.repeat(64)
  assert.equal(s.setDeviceCert('nobody', fp1, 5), false)
  const before = h.writes.length
  assert.equal(s.setDeviceCert('nobody', fp1, 5), false)
  assert.equal(h.writes.length, before, 'unknown id writes nothing')

  assert.equal(s.setDeviceCert('a', fp1, h.clock.t + 1000), true)
  assert.equal(s.deviceForCert(fp1)?.id, 'a')
  assert.equal(s.deviceForCert(fp1), s.getDevice('a'))
  assert.equal(s.setDeviceCert('a', fp2, h.clock.t + 2000), true)
  assert.equal(s.deviceForCert(fp1), null)
  assert.equal(s.deviceForCert(fp2)?.certExpiresAt, h.clock.t + 2000)
  assert.equal(s.deviceForCert(fp2.toUpperCase()), null, 'exact match only')
  const file = h.readJsonFile('devices.json') as Device[]
  assert.equal(file[0]!.certFingerprint, fp2)
  assert.equal(file[0]!.certExpiresAt, h.clock.t + 2000)
})

test('hasDeviceCert cases', t => {
  const h = setup(t)
  const s = openStore(h.host)
  const base = { ...phone('a', 1), tokenHash: hash(TOKEN) } as Device
  assert.equal(s.hasDeviceCert(null), false)
  assert.equal(s.hasDeviceCert(base), false, 'none')
  assert.equal(s.hasDeviceCert({ ...base, certFingerprint: 'ff' }), false, 'no expiry')
  assert.equal(s.hasDeviceCert({ ...base, certFingerprint: '', certExpiresAt: h.clock.t + 10 }), false, 'empty fingerprint')
  assert.equal(s.hasDeviceCert({ ...base, certFingerprint: 'ff', certExpiresAt: h.clock.t - 1 }), false, 'expired')
  assert.equal(s.hasDeviceCert({ ...base, certFingerprint: 'ff', certExpiresAt: h.clock.t }), false, 'expires now')
  assert.equal(s.hasDeviceCert({ ...base, certFingerprint: 'ff', certExpiresAt: h.clock.t + 1 }), true, 'valid')
})

test('removing devices', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.addDevice(phone('a', 1), TOKEN)
  s.addDevice(phone('b', 2), OTHER)
  assert.equal(s.removeDevice('zzz'), false)
  assert.equal(s.removeDevice('a'), true)
  assert.equal(s.removeDevice('a'), false)
  assert.equal(s.getDevice('a'), null)
  assert.equal(s.deviceForToken(TOKEN), null)
  assert.deepEqual((h.readJsonFile('devices.json') as Device[]).map(d => d.id), ['b'])
})

test('a second openStore reads devices back the same, unknown fields kept', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.addDevice({ ...phone('a', 1), installId: 'inst', futureField: { x: 1 } } as Omit<Device, 'tokenHash'>, TOKEN)
  s.addDevice(phone('b', 2), OTHER)
  s.setDeviceCert('b', 'c'.repeat(64), h.clock.t + 99)
  const again = openStore(h.host)
  assert.deepEqual(again.listDevices(), s.listDevices())
  assert.equal(again.deviceForToken(OTHER)?.id, 'b')
  assert.deepEqual((again.getDevice('a') as unknown as Record<string, unknown>).futureField, { x: 1 })
  assert.ok(again.hasDeviceCert(again.getDevice('b')))
})

test('a failed write leaves the device list as it was', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.addDevice(phone('a', 1), TOKEN)
  h.failWrites.on = true
  assert.throws(() => s.addDevice(phone('b', 1), OTHER), /disk full/)
  assert.throws(() => s.setDeviceCert('a', 'ff', 9), /disk full/)
  assert.throws(() => s.removeDevice('a'), /disk full/)
  assert.deepEqual(s.listDevices().map(d => d.id), ['a'])
  assert.equal(s.getDevice('a')?.certFingerprint, undefined)
})
