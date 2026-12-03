import { test } from 'node:test'
import assert from 'node:assert/strict'
import { stat, readFile, writeFile, mkdir, readdir } from 'node:fs/promises'
import { join } from 'node:path'
import net from 'node:net'
import { launchStub, CANNED } from '../fake-provider/server.ts'
import { start, tempDir, ctl } from './helpers.ts'

test('startFake refuses a non-loopback host and listens on none', async () => {
  const t = await tempDir()
  try {
    // Find a free port, then make sure nothing is listening on it after the refusal.
    const probe = net.createServer()
    await new Promise<void>((r) => probe.listen(0, '127.0.0.1', () => r()))
    const port = (probe.address() as net.AddressInfo).port
    await new Promise<void>((r) => probe.close(() => r()))
    for (const host of ['0.0.0.0', '::', '192.168.1.10', 'example.com', '']) {
      await assert.rejects(launchStub({ dir: join(t.root, 'x'), host, port }), (e: unknown) => {
        assert.ok(e instanceof Error)
        assert.match(e.message, /loopback/)
        return true
      })
    }
    const refused = await new Promise<boolean>((resolve) => {
      const s = net.connect(port, '127.0.0.1')
      s.on('connect', () => {
        s.destroy()
        resolve(false)
      })
      s.on('error', () => resolve(true))
    })
    assert.equal(refused, true, 'nothing listens after a refusal')
    // Refused before anything happened: not even the folder was made.
    assert.deepEqual(await readdir(t.root), [])
  } finally {
    await t.done()
  }
})

test('token file is 0600 and holds the token; a given token is used; url has the port', async () => {
  const f = await start({ token: 'given-token_123', dir: (root) => join(root, 'a', 'b', 'fp') })
  try {
    assert.equal(f.token, 'given-token_123')
    const st = await stat(join(f.dir, 'token'))
    assert.equal(st.mode & 0o777, 0o600)
    assert.equal(await readFile(join(f.dir, 'token'), 'utf8'), 'given-token_123\n')
    assert.equal((await stat(f.dir)).mode & 0o777, 0o700)
    assert.ok(f.port > 0)
    assert.equal(f.url, `http://127.0.0.1:${f.port}`)
    assert.equal((f.server.address() as net.AddressInfo).address, '127.0.0.1')
    const r = await fetch(f.url + '/api/hello')
    assert.deepEqual(await r.json(), { ok: true })
    assert.equal((await ctl(f, 'GET', '/_fake/faults')).status, 200)
  } finally {
    await f.stop()
  }
})

test('a fresh token is random, long and URL-safe; an existing token file is reset to 0600', async () => {
  const t = await tempDir()
  try {
    const dir = join(t.root, 'fp')
    await mkdir(dir, { recursive: true })
    await writeFile(join(dir, 'token'), 'old\n', { mode: 0o644 })
    const a = await launchStub({ dir })
    const b = await launchStub({ dir: join(t.root, 'fp2') })
    try {
      assert.match(a.token, /^[A-Za-z0-9_-]+$/)
      assert.ok(a.token.length >= 22, 'at least 128 bits')
      assert.notEqual(a.token, b.token)
      assert.equal((await stat(join(dir, 'token'))).mode & 0o777, 0o600)
      assert.equal(await readFile(join(dir, 'token'), 'utf8'), a.token + '\n')
    } finally {
      await a.close()
      await b.close()
    }
  } finally {
    await t.done()
  }
})

test('CANNED is plain: says it is a stand-in, no regex specials, no quote or backslash', () => {
  assert.ok(CANNED.length > 10)
  assert.doesNotMatch(CANNED, /[.*+?^${}()|[\]\\"]/)
  assert.match(CANNED, /stand-in/)
  assert.match(CANNED, /no model/)
  assert.ok(new RegExp(CANNED).test(`x ${CANNED} y`))
})
