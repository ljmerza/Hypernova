// HYPERNOVA_ADVERTISE (lan.ts parseAdvertise; docs/LINUX.md, "The box"): a container's listener published on a port of
// its host. The phone is told the owner's address and port, in the snapshot, the pairing link and the pairing page,
// never the container's own; the listener itself stays on its own port. A bad value is ignored.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { request as httpRequest } from 'node:http'
import { request as httpsRequest } from 'node:https'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hypernova-advertise-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_WSL = '0'
mkdirSync(process.env.HOME, { recursive: true })
const fakeClaude = join(scratch, 'claude-bin')
writeFileSync(fakeClaude, '#!/bin/sh\necho "9.9.9 (Claude Code)"\n')
chmodSync(fakeClaude, 0o755)
process.env.CLAUDE_BIN = fakeClaude

const freePort = () =>
  new Promise<number>((resolve) => {
    const s = createServer()
    s.listen(0, '127.0.0.1', () => {
      const port = (s.address() as { port: number }).port
      s.close(() => resolve(port))
    })
  })
const API = await freePort()
const LAN = await freePort()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(await freePort())
process.env.HYPERNOVA_LAN_PORT = String(LAN)
process.env.HYPERNOVA_ADVERTISE = '192.168.1.76:47333'

const { parseAdvertise, lanInfo } = await import('../src/lan.ts')
const { startServers, startPairing } = await import('../src/http.ts')
const { addDevice, settings } = await import('../src/store.ts')
settings.lanAccess = true
const TOKEN = 'advertise-test-token-0123456789abcdef'
addDevice({ id: 'phone', name: 'Phone', model: 'Pixel', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

function get(port: number, path: string, tls: boolean, headers: Record<string, string> = {}): Promise<{ status: number; body: string }> {
  return new Promise((resolve, reject) => {
    const req = (tls ? httpsRequest : httpRequest)({ host: '127.0.0.1', port, path, headers: { host: `127.0.0.1:${port}`, ...headers }, rejectUnauthorized: false, agent: false }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, body: data }))
    })
    req.on('error', reject)
    req.end()
  })
}

let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 200 && !lanInfo(); i++) await new Promise((r) => setTimeout(r, 30))
  assert.ok(lanInfo(), 'the listener started')
})
after(async () => {
  await close?.()
  rmSync(scratch, { recursive: true, force: true })
})

test('parseAdvertise takes a private address with an optional port, and ignores anything else', () => {
  assert.deepEqual(parseAdvertise('192.168.1.76:47333'), { address: '192.168.1.76', port: 47333 })
  assert.deepEqual(parseAdvertise(' 10.0.0.5 '), { address: '10.0.0.5', port: null })
  assert.deepEqual(parseAdvertise('[fd12::5]:47333'), { address: 'fd12::5', port: 47333 })
  assert.deepEqual(parseAdvertise('fd12::5'), { address: 'fd12::5', port: null })
  for (const bad of [undefined, '', 'box.local:47333', '8.8.8.8:47333', '192.168.1.76:0', '192.168.1.76:70000', '192.168.1.300', '[2001:db8::1]:1', 'fd12::5:47333x']) {
    assert.equal(parseAdvertise(bad), null, String(bad))
  }
})

test('the snapshot and the pairing link name the advertised address and port, not this machine’s', async () => {
  assert.deepEqual({ ...lanInfo(), fingerprint: undefined }, { port: 47333, addresses: ['192.168.1.76'], fingerprint: undefined })
  const snap = await get(API, '/v1/snapshot', false, { authorization: `Bearer ${TOKEN}` })
  const lan = JSON.parse(snap.body).lan
  assert.equal(lan.port, 47333)
  assert.deepEqual(lan.addresses, ['192.168.1.76'])
  const p = await startPairing()
  assert.ok(p.link.startsWith(`https://192.168.1.76:47333/pair?c=${p.code}&n=`), p.link)
  const q = new URL(p.link).searchParams
  assert.equal(q.get('lan'), '192.168.1.76')
  assert.equal(q.get('lp'), '47333')
  assert.equal(new URL(p.appLink).searchParams.get('u'), 'https://192.168.1.76:47333')
})

test('the pairing page, reached on the listener’s own port, hands the app the advertised address', async () => {
  const p = await startPairing()
  const page = await get(LAN, `/pair?c=${p.code}&n=Box`, true, { host: 'evil.example' })
  assert.equal(page.status, 200, page.body)
  assert.ok(page.body.includes(`intent://pair?v=1&u=${encodeURIComponent('https://192.168.1.76:47333')}&c=${p.code}`), page.body)
  assert.ok(!page.body.includes('127.0.0.1') && !page.body.includes('evil.example'))
})
