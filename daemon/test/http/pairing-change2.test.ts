import { test } from 'node:test'
import assert from 'node:assert/strict'
import { call } from './pairing-server.ts'
import { scene } from './pairing-setup.ts'

test('change 2: a body\'s appKind is kept on the device as its client, and a body sending only client keeps none', async () => {
  const s = await scene()
  try {
    // appKind is read, and stored under the devices file's own name, `client`.
    let { code } = await s.p.startPairing()
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, phoneName: 'N', llm: 'M', appKind: 'android', appCopyRef: 'install-0001' } })
    assert.equal(r.status, 200)
    const d = s.h.devices.at(-1)!
    assert.equal(d.id, r.json.phoneRef)
    assert.equal(d.client, 'android')
    assert.ok(!('appKind' in d))
    assert.deepEqual(s.h.logs.at(-1), ['paired', 'N', 'M', 'android', ''])
    assert.equal(s.h.dbgs.at(-1)!.fields.client, 'android')

    // A body with only the old `client` is read as one with no kind of app.
    ;({ code } = await s.p.startPairing())
    const old = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, phoneName: 'N', llm: 'M', client: 'android' } })
    assert.equal(old.status, 200)
    const o = s.h.devices.at(-1)!
    assert.equal(o.id, old.json.phoneRef)
    assert.ok(!('client' in o))
    assert.deepEqual(s.h.logs.at(-1), ['paired', 'N', 'M', '', ''])
    assert.equal(s.h.dbgs.at(-1)!.fields.client, undefined)

    // So with the same install, an old `client: 'android'` doesn't match the android device: it matches none (absent).
    ;({ code } = await s.p.startPairing())
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, client: 'android', appCopyRef: 'install-0001' } })
    assert.deepEqual(s.h.removed, [])
    // The same with appKind replaces it.
    ;({ code } = await s.p.startPairing())
    await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code, appKind: 'android', appCopyRef: 'install-0001' } })
    assert.deepEqual(s.h.removed, [d.id])
  } finally { await s.done() }
})
