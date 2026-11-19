// SPEC §9 rule 12: behind WSL 2's NAT. The listener still runs when the owner turns it on, but advertises no
// address; the pairing link says so with an empty lan= and still gives the port and fingerprint.
import { after, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { join } from 'node:path'
import type { Duplex } from 'node:stream'
import { clearAgentEnv, scratchDir, throwawayEnv, usePorts, waiter } from '../helpers/e2e.ts'

clearAgentEnv()
const scratch = scratchDir('hn-lan-wsl-')
for (const d of ['home', 'zdot', 'tmp', 'claude-config', 'bin']) mkdirSync(join(scratch, d), { recursive: true })
const agentBin = join(scratch, 'bin', 'agent-version.sh')
writeFileSync(agentBin, '#!/bin/sh\necho "2.0.0 (Claude Code)"\nexit 0\n')
chmodSync(agentBin, 0o755)
await usePorts()
throwawayEnv(scratch, {
  CLAUDE_CONFIG_DIR: join(scratch, 'claude-config'),
  CLAUDE_BIN: agentBin,
  HYPERNOVA_WSL: '1',
  HYPERNOVA_WSL_NETWORKING: 'nat',
})

const lan = await import('../../src/lan.ts')
const store = await import('../../src/store.ts')
const { startPairing } = await import('../../src/http.ts')
store.settings.lanAccess = true

const until = waiter({ ms: 8000, every: 25 })

after(async () => {
  await lan.stopLan()
  rmSync(scratch, { recursive: true, force: true })
})

describe('§9.12 behind WSL 2’s NAT', () => {
  test('9.12 no address advertised; the listener still runs; the pairing link has lan empty, lp and fp; off when lanAccess is false', async () => {
    assert.deepEqual(lan.advertisedAddresses(), [])
    store.settings.lanAccess = true
    assert.equal(lan.lanEnabled(), true)

    lan.startLan(
      (_req: IncomingMessage, res: ServerResponse) => res.end('ok'),
      (_req: IncomingMessage, socket: Duplex) => socket.destroy(),
    )
    await until('the listener to bind', () => lan.lanInfo() !== null)
    const info = lan.lanInfo()!
    assert.ok(info.port > 0)
    assert.deepEqual(info.addresses, [])

    const link = new URL((await startPairing(true)).appLink)
    assert.equal(link.searchParams.has('lan'), true, 'lan= present')
    assert.equal(link.searchParams.get('lan'), '', 'and empty')
    assert.equal(link.searchParams.get('lp'), String(info.port))
    assert.equal(link.searchParams.get('fp'), info.fingerprint)

    store.settings.lanAccess = false
    assert.equal(lan.lanEnabled(), false)
    await lan.stopLan()
    assert.equal(lan.lanInfo(), null)
  })
})
