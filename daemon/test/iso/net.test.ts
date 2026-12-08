// The home's public address for isolated sessions' firewalls (docs/SECURITY-MODEL.md, "Isolated sessions", "Network"):
// looked up with one plain request, kept, the last one kept when a lookup fails, and the owner's setting as an override.
// Only a stand-in on this machine's loopback is asked here, never the real service.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createServer, type IncomingHttpHeaders } from 'node:http'
import { mkdtempSync, existsSync, readFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { homePublic, lookupPublicAddress, ADDRESS_SERVICE } from '../../src/iso/net.ts'

async function standIn(answer: () => { status: number; body: string }) {
  const seen: { url: string; headers: IncomingHttpHeaders; method: string }[] = []
  const server = createServer((req, res) => {
    seen.push({ url: req.url ?? '', headers: req.headers, method: req.method ?? '' })
    const a = answer()
    res.writeHead(a.status, { 'content-type': 'text/plain' })
    res.end(a.body)
  })
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r))
  const port = (server.address() as { port: number }).port
  return { url: `http://127.0.0.1:${port}/`, seen, close: () => new Promise<void>((r) => server.close(() => r())) }
}

test('the service named is a plain, well-known one, over HTTPS', () => {
  assert.equal(ADDRESS_SERVICE, 'https://api.ipify.org/')
})

test('one GET with a generic user agent and nothing else of ours; its address back', async () => {
  const s = await standIn(() => ({ status: 200, body: '203.0.113.7\n' }))
  assert.equal(await lookupPublicAddress(s.url), '203.0.113.7')
  assert.equal(s.seen.length, 1)
  const h = s.seen[0]
  assert.equal(h.method, 'GET')
  assert.equal(h.url, '/')
  assert.equal(h.headers['user-agent'], 'Mozilla/5.0')
  const names = Object.keys(h.headers).sort()
  assert.deepEqual(names.filter((n) => !['host', 'user-agent', 'accept', 'connection'].includes(n)), [], `no other header: ${names}`)
  assert.ok(!JSON.stringify(h.headers).toLowerCase().includes('hypernova'))
  await s.close()
})

test('an answer that isn’t one IPv4 address, an error or no answer: null', async () => {
  for (const body of ['<html>', '2001:db8::1', '203.0.113.7 203.0.113.8', '']) {
    const s = await standIn(() => ({ status: 200, body }))
    assert.equal(await lookupPublicAddress(s.url), null, body)
    await s.close()
  }
  const e = await standIn(() => ({ status: 500, body: '203.0.113.7' }))
  assert.equal(await lookupPublicAddress(e.url), null)
  await e.close()
  assert.equal(await lookupPublicAddress('http://127.0.0.1:1/'), null, 'nothing listening')
  assert.equal(await lookupPublicAddress('http://198.51.100.1/'), null, 'only https away from this machine')
})

test('kept, looked up again when old, and the last one kept when a lookup fails', async () => {
  const file = join(mkdtempSync(join(tmpdir(), 'iso-net-')), 'home-address.json')
  let body = '203.0.113.7'
  let status = 200
  const s = await standIn(() => ({ status, body }))
  const o = { file, url: s.url, now: 1_000_000 }
  assert.deepEqual(await homePublic(undefined, o), { addresses: ['203.0.113.7'], known: true })
  assert.ok(existsSync(file))
  assert.match(readFileSync(file, 'utf8'), /203\.0\.113\.7/)
  body = '203.0.113.9'
  assert.deepEqual(await homePublic(undefined, { ...o, now: o.now + 60_000 }), { addresses: ['203.0.113.7'], known: true }, 'fresh: not asked again')
  assert.equal(s.seen.length, 1)
  assert.deepEqual(await homePublic(undefined, { ...o, now: o.now + 11 * 60_000 }), { addresses: ['203.0.113.9'], known: true }, 'older than 10 minutes')
  status = 503
  assert.deepEqual(await homePublic(undefined, { ...o, now: o.now + 30 * 60_000 }), { addresses: ['203.0.113.9'], known: true }, 'a failure keeps the last')
  assert.deepEqual(await homePublic(undefined, { ...o, now: o.now + 31 * 60_000, fresh: true }), { addresses: ['203.0.113.9'], known: true })
  await s.close()
})

test('never learnt: not known, so a start fails closed', async () => {
  const file = join(mkdtempSync(join(tmpdir(), 'iso-net-')), 'home-address.json')
  assert.deepEqual(await homePublic(undefined, { file, url: 'http://127.0.0.1:1/', now: 1 }), { addresses: [], known: false })
})

test('the owner’s setting overrides: no lookup at all', async () => {
  const file = join(mkdtempSync(join(tmpdir(), 'iso-net-')), 'home-address.json')
  const s = await standIn(() => ({ status: 200, body: '203.0.113.7' }))
  assert.deepEqual(await homePublic(['198.51.100.4', ' '], { file, url: s.url, now: 1 }), { addresses: ['198.51.100.4'], known: true })
  assert.equal(s.seen.length, 0)
  await s.close()
})
