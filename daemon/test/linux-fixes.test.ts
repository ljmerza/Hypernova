// Modified by Leonardo Merza, 2026. See NOTICE.
// Small Linux fixes (docs/LINUX.md): log rolling, a container's own start time, and the local route
// skipping bridges. The program's place apart from the state is test/cli/machine.test.ts's.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-linuxfix-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
after(() => rmSync(scratch, { recursive: true, force: true }))

const { rollLog } = await import('../src/util.ts')
const { containerStartedAt } = await import('../src/reboot.ts')
const { lanAddresses } = await import('../src/lan.ts')

test('a log rolls to .1 at its limit and starts over; below it nothing happens', () => {
  const f = join(scratch, 'x.log')
  writeFileSync(f, 'a'.repeat(100))
  assert.equal(rollLog(f, 1000), false)
  assert.equal(rollLog(join(scratch, 'missing.log'), 10), false)
  writeFileSync(f, 'b'.repeat(2000))
  assert.equal(rollLog(f, 1000), true)
  assert.equal(readFileSync(f + '.1', 'utf8').length, 2000)
  assert.equal(statSync(f).size, 0)
  assert.equal(statSync(f).mode & 0o777, 0o600)
  writeFileSync(f, 'c'.repeat(1500))
  rollLog(f, 1000)
  assert.equal(readFileSync(f + '.1', 'utf8')[0], 'c')
  assert.equal(existsSync(f + '.2'), false)
})

test('a container is as old as its first process, not the host', () => {
  // /proc/1/stat: pid (comm) state ppid ... starttime is the 22nd field; 12345 ticks = 123.45 s after the host booted.
  const stat = '1 (tini) S 0 1 1 0 -1 4194560 100 0 0 0 1 2 0 0 20 0 1 0 12345 1000 100 18446744073709551615 0 0 0 0 0 0 0 0 0 0 0 0 17 0 0 0 0 0 0'
  assert.equal(containerStartedAt(1_000_000, () => stat), 1_000_000 + 123_450)
  // A command with spaces and parentheses in its name.
  assert.equal(containerStartedAt(0, () => stat.replace('(tini)', '(my (odd) cmd)')), 123_450)
  assert.equal(containerStartedAt(0, () => { throw new Error('no /proc') }), null)
  assert.equal(containerStartedAt(0, () => 'garbage'), null)
})

test('the local route skips bridges and keeps the Wi-Fi', () => {
  const nic = (address: string) => ({ address, internal: false, family: 'IPv4', netmask: '', mac: '', cidr: null }) as any
  assert.deepEqual(lanAddresses({ docker0: [nic('172.17.0.1')], 'br-1a2b': [nic('172.18.0.1')], virbr0: [nic('192.168.122.1')], wlan0: [nic('192.168.1.20')] }), ['192.168.1.20'])
})
