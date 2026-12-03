import { test } from 'node:test'
import assert from 'node:assert/strict'
import { call } from './pairing-server.ts'
import { scene } from './pairing-setup.ts'
import { CertFault } from './pairing-host.ts'

const DEV = (id: string) => ({ 'x-test-device': id })
const ADMIN = { 'x-test-admin': '1' }

test('rule 8: only a paired device gets a certificate (admin alone: 401)', async () => {
  const s = await scene()
  try {
    let asked = 0
    s.h.issue = () => { asked++; throw new Error('should not be asked') }
    const r = await call(s.port, 'POST', '/api/phones/certificate', { body: { certRequest: 'AAAA' }, headers: ADMIN })
    assert.equal(r.status, 401)
    assert.deepEqual(r.json, { refusal: { cause: 'not_signed', sentence: 'Only a paired phone can ask for a device certificate.' } })
    assert.equal(asked, 0)
    assert.deepEqual(s.h.certs, [])
  } finally { await s.done() }
})

test('rule 8: an issued certificate is recorded, other-certificate sockets told, and answered in base64', async () => {
  const s = await scene()
  try {
    const seen: Array<[string, string]> = []
    s.h.issue = (id, csr) => { seen.push([id, csr]); return { cert: Buffer.from([1, 2, 3]), ca: Buffer.from('ca-der'), fingerprint: 'SRVFP', certFingerprint: 'DEVFP1', expiresAt: 123456 } }
    const r = await call(s.port, 'POST', '/api/phones/certificate', { body: { certRequest: 'MIIcsr' }, headers: DEV('dev-1') })
    assert.equal(r.status, 200)
    assert.deepEqual(r.json, { certificate: Buffer.from([1, 2, 3]).toString('base64'), authority: Buffer.from('ca-der').toString('base64'), certHash: 'SRVFP' })
    assert.deepEqual(seen, [['dev-1', 'MIIcsr']])
    assert.deepEqual(s.h.certs, [{ id: 'dev-1', fp: 'DEVFP1', expiresAt: 123456 }])
    assert.deepEqual(s.h.replacedCerts, [{ id: 'dev-1', fp: 'DEVFP1' }])
    assert.deepEqual(s.h.logs.at(-1), ['device certificate issued', 'dev-1'])
    assert.deepEqual(s.h.dbgs.at(-1), { area: 'pair', event: 'cert-issued', fields: { device: 'dev-1', fp: 'DEVFP1' } })
    await call(s.port, 'POST', '/api/phones/certificate', { headers: DEV('dev-1') })
    assert.deepEqual(seen[1], ['dev-1', ''], 'a missing certRequest is empty text')
  } finally { await s.done() }
})

test('rule 8: no_tls is 503 needs_https, bad_csr is 400 cert_request_wrong, other errors are not turned into refusals', async () => {
  const s = await scene()
  try {
    s.h.issue = () => { throw new CertFault('no_tls', 'The local network listener has no certificate.') }
    const a = await call(s.port, 'POST', '/api/phones/certificate', { body: { certRequest: 'x' }, headers: DEV('d') })
    assert.equal(a.status, 503)
    assert.deepEqual(a.json, { refusal: { cause: 'needs_https', sentence: 'The local network listener has no certificate.' } })
    s.h.issue = () => { throw new CertFault('bad_csr', 'That certificate request could not be read.') }
    const b = await call(s.port, 'POST', '/api/phones/certificate', { body: { certRequest: 'x' }, headers: DEV('d') })
    assert.equal(b.status, 400)
    assert.deepEqual(b.json, { refusal: { cause: 'cert_request_wrong', sentence: 'That certificate request could not be read.' } })
    const boom = new Error('disk on fire')
    s.h.issue = () => { throw boom }
    const c = await call(s.port, 'POST', '/api/phones/certificate', { body: { certRequest: 'x' }, headers: DEV('d') })
    assert.equal(c.status, 500)
    assert.equal(s.srv.errors.length, 1)
    assert.equal(s.srv.errors[0], boom, 'rethrown as is')
    s.srv.errors.length = 0
    assert.deepEqual(s.h.certs, [])
    assert.deepEqual(s.h.replacedCerts, [])
  } finally { await s.done() }
})

test("rule 9: DELETE /api/phones/self removes only the caller's own device and closes its sockets; admin alone removes nothing", async () => {
  const s = await scene()
  try {
    s.h.devices.push({ id: 'mine', name: 'A', model: '', createdAt: 1, lastSeenAt: 1 }, { id: 'other', name: 'B', model: '', createdAt: 1, lastSeenAt: 1 })
    const a = await call(s.port, 'DELETE', '/api/phones/self', { headers: ADMIN })
    assert.equal(a.status, 200)
    assert.deepEqual(a.json, { success: true })
    assert.deepEqual(s.h.removed, [])
    assert.deepEqual(s.h.forgotten, [])
    const r = await call(s.port, 'DELETE', '/api/phones/self', { headers: DEV('mine') })
    assert.deepEqual(r.json, { success: true })
    assert.deepEqual(s.h.removed, ['mine'])
    assert.deepEqual(s.h.forgotten, ['mine'])
    assert.deepEqual(s.h.devices.map(d => d.id), ['other'])
  } finally { await s.done() }
})

test('rule 9: DELETE /local/devices/<id> removes that one and closes its sockets, whatever removeDevice says', async () => {
  const s = await scene()
  try {
    s.h.devices.push({ id: 'a_b-1', name: 'A', model: '', createdAt: 1, lastSeenAt: 1 }, { id: 'keep', name: 'B', model: '', createdAt: 1, lastSeenAt: 1 })
    const r = await call(s.port, 'DELETE', '/local/devices/a_b-1')
    assert.deepEqual(r.json, { ok: true })
    assert.deepEqual(s.h.forgotten, ['a_b-1'])
    const again = await call(s.port, 'DELETE', '/local/devices/a_b-1')
    assert.deepEqual(again.json, { ok: false })
    assert.deepEqual(s.h.forgotten, ['a_b-1', 'a_b-1'])
    const bad = await call(s.port, 'DELETE', '/local/devices/a.b')
    assert.equal(bad.status, 404)
    const get = await call(s.port, 'GET', '/local/devices/keep')
    assert.equal(get.status, 404)
    assert.deepEqual(s.h.devices.map(d => d.id), ['keep'])
  } finally { await s.done() }
})
