import { test } from 'node:test'
import assert from 'node:assert/strict'
import { call, LAN } from './pairing-server.ts'
import { scene } from './pairing-setup.ts'

test('pairing: a live code pairs, adds the device, says so and answers secret, phoneRef, computer', async () => {
  const s = await scene()
  try {
    const { code } = await s.p.startPairing()
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, phoneName: 'Pixel of Ana', llm: 'Pixel 9', appRelease: '1.2.3', appKind: 'android', appCopyRef: 'abcdEFGH_-12' } })
    assert.equal(r.status, 200)
    assert.deepEqual(Object.keys(r.json).sort(), ['computer', 'phoneRef', 'secret'])
    assert.match(r.json.secret, /^[A-Za-z0-9_-]{43}$/) // randomToken(32)
    assert.match(r.json.phoneRef, /^[A-Za-z0-9_-]{11}$/) // randomToken(8)
    assert.deepEqual(r.json.computer, { ref: 'srv-1', handle: 'Studio' })
    assert.equal(s.h.devices.length, 1)
    const d = s.h.devices[0]!
    assert.deepEqual(d, { id: r.json.phoneRef, name: 'Pixel of Ana', model: 'Pixel 9', createdAt: s.h.clock, lastSeenAt: s.h.clock, appVersion: '1.2.3', client: 'android', installId: 'abcdEFGH_-12' })
    assert.equal(s.h.tokens.get(d.id), r.json.secret)
    assert.deepEqual(s.h.logs.at(-1), ['paired', 'Pixel of Ana', 'Pixel 9', 'android', ''])
    assert.deepEqual(s.h.dbgs.at(-1), { area: 'pair', event: 'paired', fields: { device: d.id, client: 'android', replaced: 0, via: 'api' } })
    assert.deepEqual(s.h.broadcasts, [{ topic: 'phones.changed' }])
  } finally { await s.done() }
})

test('pairing: defaults and cuts (name Phone, model empty, 60/40 characters), no client/installId keys when absent', async () => {
  const s = await scene()
  try {
    const { code } = await s.p.startPairing()
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code } })
    assert.equal(r.status, 200)
    const d = s.h.devices[0]!
    assert.equal(d.name, 'Phone')
    assert.equal(d.model, '')
    assert.ok(!('client' in d) && !('installId' in d))
    assert.equal(d.appVersion, undefined)
    const { code: c2 } = await s.p.startPairing()
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: c2, phoneName: 'n'.repeat(100), llm: 'm'.repeat(100), appRelease: 'v'.repeat(100) } })
    const e = s.h.devices[1]!
    assert.equal(e.name, 'n'.repeat(60))
    assert.equal(e.model, 'm'.repeat(60))
    assert.equal(e.appVersion, 'v'.repeat(40))
  } finally { await s.done() }
})

test('pairing: a body that is not JSON is 400 unparsable_text and pairs nothing', async () => {
  const s = await scene()
  try {
    await s.p.startPairing()
    const r = await call(s.port, 'POST', '/api/link-phone', { raw: '{nope' })
    assert.equal(r.status, 400)
    assert.deepEqual(r.json, { refusal: { cause: 'unparsable_text', sentence: 'That request was not valid JSON.' } })
    assert.equal(s.h.devices.length, 0)
  } finally { await s.done() }
})

test('rule 3: the local network is closed with no code shown (403 linking_off, nothing paired)', async () => {
  const s = await scene()
  try {
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: 'whatever' }, headers: LAN })
    assert.equal(r.status, 403)
    assert.deepEqual(r.json, { refusal: { cause: 'linking_off', sentence: 'No pairing code is being shown on the Mac.' } })
    assert.equal(s.h.devices.length, 0)
    assert.deepEqual(s.h.failed, [])
    // an expired code is no code shown
    const { code } = await s.p.startPairing()
    s.h.clock += 11 * 60 * 1000
    const r2 = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code }, headers: LAN })
    assert.equal(r2.json.refusal.cause, 'linking_off')
    assert.equal(s.h.devices.length, 0)
  } finally { await s.done() }
})

test('rule 3: limited per source, checked before the code: a right code from a blocked source does not pair', async () => {
  const s = await scene()
  try {
    const { code } = await s.p.startPairing()
    s.h.blocked.set('127.0.0.1', 37)
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code }, headers: LAN })
    assert.equal(r.status, 429)
    assert.deepEqual(r.json, { refusal: { cause: 'attempts_used_up', sentence: 'Too many wrong codes from this device. Try again later.', waitSeconds: 37 } })
    assert.equal(s.h.devices.length, 0)
    assert.deepEqual(s.h.failed, [])
    s.h.blocked.clear()
    const ok = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code }, headers: LAN })
    assert.equal(ok.status, 200, 'the code was not spent by the blocked try')
    assert.equal(s.h.dbgs.at(-1)!.fields.via, 'lan')
  } finally { await s.done() }
})

test('rule 3: a wrong code on the local network calls pairFailed with the plain IP; on the loopback API neither check runs', async () => {
  const s = await scene()
  try {
    await s.p.startPairing()
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: 'wrong' }, headers: LAN })
    assert.equal(r.status, 403)
    assert.equal(r.json.refusal.cause, 'pairing_code_spent')
    assert.deepEqual(s.h.failed, ['127.0.0.1'])
    const empty = await call(s.port, 'POST', '/api/link-phone', { headers: LAN })
    assert.equal(empty.json.refusal.cause, 'pairing_code_spent')
    assert.deepEqual(s.h.failed, ['127.0.0.1', '127.0.0.1'])

    // loopback API: blocked source and no code shown don't matter, and pairFailed is never called
    s.h.blocked.set('127.0.0.1', 99)
    const w = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: 'wrong' } })
    assert.equal(w.status, 403)
    assert.equal(w.json.refusal.cause, 'pairing_code_spent')
    s.p.cancelPairing()
    const none = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: 'wrong' } })
    assert.equal(none.json.refusal.cause, 'pairing_code_spent')
    const { code } = await s.p.startPairing()
    const ok = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code } })
    assert.equal(ok.status, 200)
    assert.deepEqual(s.h.failed, ['127.0.0.1', '127.0.0.1'])
  } finally { await s.done() }
})

test('rule 4: a refused pairing is logged at most once per 10 s, its debug line every time with spaces as _', async () => {
  const s = await scene()
  try {
    for (let i = 0; i < 3; i++) await call(s.port, 'POST', '/api/link-phone', { body: {}, headers: LAN })
    const refusedLogs = () => s.h.logs.filter(l => String(l[0]).startsWith('pairing from'))
    assert.deepEqual(refusedLogs(), [['pairing from 127.0.0.1 refused: no code is being shown']])
    const dbg = s.h.dbgs.filter(d => d.event === 'refused')
    assert.equal(dbg.length, 3)
    assert.deepEqual(dbg[0], { area: 'pair', event: 'refused', fields: { ip: '127.0.0.1', reason: 'no_code_is_being_shown' } })
    s.h.clock += 9_999
    await s.p.startPairing()
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: 'x' }, headers: LAN })
    assert.equal(refusedLogs().length, 1)
    assert.equal(s.h.dbgs.at(-1)!.fields.reason, 'a_wrong_or_used_code')
    s.h.clock += 1
    s.h.blocked.set('127.0.0.1', 5)
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: 'x' }, headers: LAN })
    assert.equal(refusedLogs().length, 2)
    assert.deepEqual(refusedLogs()[1], ['pairing from 127.0.0.1 refused: too many wrong codes'])
    assert.equal(s.h.dbgs.at(-1)!.fields.reason, 'too_many_wrong_codes')
  } finally { await s.done() }
})

test('rule 5: the same install replaces its old device (same installId and client) and closes its sockets', async () => {
  const s = await scene()
  try {
    const old = { id: 'old1', name: 'P', model: '', createdAt: 1, lastSeenAt: 1, client: 'android', installId: 'install-0001' }
    const otherClient = { id: 'old2', name: 'P', model: '', createdAt: 1, lastSeenAt: 1, client: 'desktop', installId: 'install-0001' }
    const otherInstall = { id: 'old3', name: 'P', model: '', createdAt: 1, lastSeenAt: 1, client: 'android', installId: 'install-0002' }
    const noInstall = { id: 'old4', name: 'P', model: '', createdAt: 1, lastSeenAt: 1, client: 'android' }
    s.h.devices.push(old, otherClient, otherInstall, noInstall)
    const { code } = await s.p.startPairing()
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appKind: 'android', appCopyRef: 'install-0001', phoneName: 'N', llm: 'M' } })
    assert.equal(r.status, 200)
    assert.deepEqual(s.h.removed, ['old1'])
    assert.deepEqual(s.h.forgotten, ['old1'])
    assert.deepEqual(s.h.devices.map(d => d.id), ['old2', 'old3', 'old4', r.json.phoneRef])
    assert.deepEqual(s.h.logs.at(-1), ['paired', 'N', 'M', 'android', '(in place of 1)'])
    assert.equal(s.h.dbgs.at(-1)!.fields.replaced, 1)
  } finally { await s.done() }
})

test('rule 5: absent client equals absent client; different client, installId or none adds a new device', async () => {
  const s = await scene()
  try {
    s.h.devices.push({ id: 'a', name: 'P', model: '', createdAt: 1, lastSeenAt: 1, installId: 'same-install' })
    s.h.devices.push({ id: 'b', name: 'P', model: '', createdAt: 1, lastSeenAt: 1, installId: 'same-install', client: 'android' })
    let { code } = await s.p.startPairing()
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appCopyRef: 'same-install' } })
    assert.deepEqual(s.h.removed, ['a'])
    assert.equal(s.h.devices.length, 2)

    ;({ code } = await s.p.startPairing())
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appKind: 'desktop', appCopyRef: 'same-install' } })
    ;({ code } = await s.p.startPairing())
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appKind: 'android', appCopyRef: 'another-install' } })
    ;({ code } = await s.p.startPairing())
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appKind: 'android' } })
    assert.deepEqual(s.h.removed, ['a'])
    assert.equal(s.h.devices.length, 5)
  } finally { await s.done() }
})

test('rule 5: an installId of a bad shape is ignored; a client of a bad shape is dropped', async () => {
  const s = await scene()
  try {
    s.h.devices.push({ id: 'x', name: 'P', model: '', createdAt: 1, lastSeenAt: 1, installId: 'short' })
    for (const installId of ['short', 'has space in it', 'x'.repeat(65), 12345678]) {
      const { code } = await s.p.startPairing()
      await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appCopyRef: installId } })
      assert.ok(!('installId' in s.h.devices.at(-1)!))
    }
    assert.deepEqual(s.h.removed, [])
    for (const client of ['Android', '1abc', 'a'.repeat(25), 'an_droid', 7]) {
      const { code } = await s.p.startPairing()
      await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appKind: client } })
      assert.ok(!('client' in s.h.devices.at(-1)!), String(client))
    }
    const { code } = await s.p.startPairing()
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appKind: 'a'.repeat(24), appCopyRef: 'y'.repeat(64) } })
    assert.equal(s.h.devices.at(-1)!.client, 'a'.repeat(24))
    assert.equal(s.h.devices.at(-1)!.installId, 'y'.repeat(64))
  } finally { await s.done() }
})
