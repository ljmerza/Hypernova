// SPEC §1 (which sources may connect) and §2 (the server's addresses): pure functions, no listener.
import { after, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync } from 'node:fs'
import type { NetworkInterfaceInfo } from 'node:os'
import { join } from 'node:path'
import { scratchDir } from '../helpers/e2e.ts'

// The environment first: the product reads it once, when first imported.
const scratch = scratchDir('hn-lan-addresses-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
process.env.HYPERNOVA_LAN_PORT = '0'
process.env.HYPERNOVA_WSL = '0'
delete process.env.HYPERNOVA_WSL_NETWORKING
delete process.env.HYPERNOVA_ADVERTISE // never set; an inherited one must not change lanInfo()

const lan = await import('../../src/lan.ts')
const { acceptDecision } = await import('../../src/lan-limits.ts')
const { settings } = await import('../../src/store.ts')
settings.lanAccess = true // never started here, but every file says so itself

after(() => rmSync(scratch, { recursive: true, force: true }))

const allow = (list: string[]): void => {
  for (const ip of list) assert.equal(lan.isPrivateIp(ip), true, `${ip} should be let in`)
}
const refuse = (list: (string | undefined)[]): void => {
  for (const ip of list) assert.equal(lan.isPrivateIp(ip), false, `${String(ip)} should be refused`)
}

describe('§1 privateAddress: which sources may connect', () => {
  test('IPv4 loopback 127.0.0.0/8 and IPv6 ::1 are let in', () => {
    allow(['127.0.0.0', '127.0.0.1', '127.1.2.3', '127.255.255.255', '::1', '0:0:0:0:0:0:0:1'])
    refuse(['126.255.255.255', '128.0.0.0', '::2', '::'])
  })

  test('10.0.0.0/8: first and last in, neighbours outside refused', () => {
    allow(['10.0.0.0', '10.255.255.255', '10.8.0.6'])
    refuse(['9.255.255.255', '11.0.0.0'])
  })

  test('172.16.0.0/12: first and last in, both neighbours outside refused', () => {
    allow(['172.16.0.0', '172.31.255.255', '172.20.1.1'])
    refuse(['172.15.255.255', '172.32.0.0'])
  })

  test('192.168.0.0/16: first and last in, neighbours outside refused', () => {
    allow(['192.168.0.0', '192.168.255.255', '192.168.1.20'])
    refuse(['192.167.255.255', '192.169.0.0'])
  })

  test('169.254.0.0/16 (IPv4 link-local) is let in, its neighbours are not', () => {
    allow(['169.254.0.0', '169.254.255.255', '169.254.10.20'])
    refuse(['169.253.255.255', '169.255.0.0'])
  })

  test('100.64.0.0/10 (shared carrier range): both edges in, both neighbours outside refused', () => {
    allow(['100.64.0.0', '100.127.255.255', '100.100.1.1'])
    refuse(['100.63.255.255', '100.128.0.0'])
  })

  test('fe80::/10 (IPv6 link-local) is let in, with and without a %zone', () => {
    allow(['fe80::1', 'fe80::1%eth0', 'fe80::abcd:1234%wlan0', 'FE80::ABCD', 'febf:ffff:ffff:ffff:ffff:ffff:ffff:ffff', 'febf::1%en0'])
    refuse(['fe7f:ffff:ffff:ffff:ffff:ffff:ffff:ffff', 'fec0::1'])
  })

  test('fc00::/7 (IPv6 unique local) is let in, fc… and fd…', () => {
    allow(['fc00::', 'fc00::1', 'fcab:1234::5', 'fd00::1', 'fd12:3456:789a:1::42', 'FD00::1', 'fdff:ffff:ffff:ffff:ffff:ffff:ffff:ffff'])
    refuse(['fbff:ffff:ffff:ffff:ffff:ffff:ffff:ffff', 'fe00::1'])
  })

  test('an IPv4-mapped IPv6 source counts as its IPv4 address; a mapped public one is refused', () => {
    allow([
      '::ffff:127.0.0.1',
      '::ffff:10.1.2.3',
      '::ffff:172.16.0.1',
      '::ffff:192.168.1.1',
      '::ffff:169.254.1.1',
      '::ffff:100.64.0.1',
      '::FFFF:10.0.0.1',
    ])
    refuse(['::ffff:8.8.8.8', '::ffff:203.0.113.5', '::ffff:172.32.0.1', '::ffff:100.128.0.0', '::ffff:11.0.0.0'])
  })

  test('public IPv4 and IPv6 addresses are refused', () => {
    refuse(['8.8.8.8', '1.1.1.1', '203.0.113.7', '198.51.100.1', '192.0.2.1', '0.0.0.0', '255.255.255.255', '224.0.0.1'])
    refuse(['2001:db8::1', '2606:4700:4700::1111', '2001:db8:0:0:0:0:0:1', 'ff02::1'])
  })

  test('the empty string, undefined, words and malformed IPv4 are refused', () => {
    refuse(['', undefined, 'localhost', 'not an address', 'lan', '10.0.0', '192.168.1', '10.1', '10.0.0.256', '192.168.1.300', '10.0.0.0.1', '1.2.3.-4', ' 10.0.0.1', '10.0.0.1 ', '10.0.0.1:80', '[::1]'])
  })

  test('a source on another private subnet than the server’s own is let in (the rule never looks at the server’s subnet)', () => {
    // a VPN's clients and other subnets that no interface of this computer is on
    allow(['10.8.0.6', '10.250.3.4', '172.30.9.9', '192.168.77.4', '100.96.0.12', 'fd99:1:2::3'])
  })
})

describe('§1 acceptDecision', () => {
  const limits = { connections: 10, perSource: 3 }

  test('a source privateAddress refuses is not-private, whatever the counts', () => {
    for (const ip of ['8.8.8.8', '::ffff:8.8.8.8', '2001:db8::1', '', 'nonsense']) {
      assert.equal(acceptDecision(ip, 0, 0, limits), 'not-private', ip)
      assert.equal(acceptDecision(ip, 2, 1, limits), 'not-private', ip)
      assert.equal(acceptDecision(ip, 10, 3, limits), 'not-private', ip)
      assert.equal(acceptDecision(ip, 99, 99, limits), 'not-private', ip)
    }
  })

  test('too-many once open reached limits.connections', () => {
    assert.equal(acceptDecision('192.168.1.5', 10, 0, limits), 'too-many')
    assert.equal(acceptDecision('192.168.1.5', 11, 0, limits), 'too-many')
    assert.equal(acceptDecision('::1', 10, 1, limits), 'too-many')
  })

  test('too-many once fromSource reached limits.perSource', () => {
    assert.equal(acceptDecision('127.0.0.1', 3, 3, limits), 'too-many')
    assert.equal(acceptDecision('127.0.0.1', 5, 4, limits), 'too-many')
    assert.equal(acceptDecision('fd00::1', 3, 3, limits), 'too-many')
  })

  test('null (let in) for a private source under both limits', () => {
    assert.equal(acceptDecision('127.0.0.1', 0, 0, limits), null)
    assert.equal(acceptDecision('10.0.0.9', 9, 2, limits), null)
    assert.equal(acceptDecision('::ffff:192.168.0.4', 9, 2, limits), null)
    assert.equal(acceptDecision('fe80::1%eth0', 1, 0, limits), null)
  })
})

// ---------------------------------------------------------------------------------------------------------------
// §2

type Ifaces = NodeJS.Dict<NetworkInterfaceInfo[]>

function entry(address: string, internal = false): NetworkInterfaceInfo {
  const v6 = address.includes(':')
  return v6
    ? { address, family: 'IPv6', internal, netmask: 'ffff:ffff:ffff:ffff::', mac: '02:00:00:00:00:01', cidr: `${address}/64`, scopeid: 0 }
    : { address, family: 'IPv4', internal, netmask: '255.255.255.0', mac: '02:00:00:00:00:01', cidr: `${address}/24` }
}

const VIRTUAL_NAMES = [
  'docker0', 'br-1a2b3c4d5e6f', 'virbr0', 'veth1234abc', 'cni0', 'flannel.1', 'cali12345', 'vboxnet0', 'vmnet8',
  'lxcbr0', 'lxdbr0', 'podman0', 'kube-bridge', 'tun0', 'tap0', 'wg0', 'zt7nnig26', 'tailscale0', 'utun3',
]

describe('§2 lanAddresses', () => {
  test('entries marked internal are left out, even with a private address', () => {
    const ifaces: Ifaces = {
      lo: [entry('127.0.0.1', true), entry('::1', true)],
      eth0: [entry('10.0.0.5', true), entry('fd00::5', true), entry('192.168.1.23')],
    }
    assert.deepEqual(lan.localnetAddresses(ifaces), ['192.168.1.23'])
  })

  test('container bridges and VM networks (docker0, br-<hex>, virbr0) are left out though private; the Wi-Fi beside them is kept', () => {
    const ifaces: Ifaces = {
      docker0: [entry('172.17.0.1'), entry('fd00:dead::1')],
      'br-1a2b3c4d5e6f': [entry('172.18.0.1')],
      virbr0: [entry('192.168.122.1')],
      wlan0: [entry('192.168.1.23')],
      eth0: [entry('10.0.0.7')],
    }
    assert.deepEqual(lan.localnetAddresses(ifaces), ['192.168.1.23', '10.0.0.7'])
  })

  test('every virtual interface name, in any case, is left out', () => {
    for (const name of VIRTUAL_NAMES) {
      for (const n of [name, name.toUpperCase(), name[0]!.toUpperCase() + name.slice(1)]) {
        const ifaces: Ifaces = { [n]: [entry('192.168.50.2'), entry('fd00:1::2')], en0: [entry('10.1.1.2')] }
        assert.deepEqual(lan.localnetAddresses(ifaces), ['10.1.1.2'], `interface ${n}`)
      }
    }
  })

  test('IPv4: only 10/8, 172.16/12 and 192.168/16; never loopback, link-local, 100.64/10 or public', () => {
    const ifaces: Ifaces = {
      eth0: [
        entry('127.0.0.1'), // loopback on a non-internal entry
        entry('169.254.3.4'),
        entry('100.64.1.2'),
        entry('100.127.0.9'),
        entry('8.8.8.8'),
        entry('172.32.0.1'),
        entry('172.15.0.1'),
        entry('10.1.2.3'),
        entry('172.16.5.4'),
        entry('172.31.0.2'),
        entry('192.168.0.9'),
      ],
    }
    assert.deepEqual(lan.localnetAddresses(ifaces), ['10.1.2.3', '172.16.5.4', '172.31.0.2', '192.168.0.9'])
  })

  test('IPv6: only unique local, with the %zone removed; never ::1, link-local or global', () => {
    const ifaces: Ifaces = {
      eth0: [entry('::1'), entry('fe80::1%eth0'), entry('fe80::2'), entry('2001:db8::1'), entry('2606:4700::1'), entry('fd12:3456::5%eth0'), entry('fc00::7')],
    }
    assert.deepEqual(lan.localnetAddresses(ifaces), ['fd12:3456::5', 'fc00::7'])
  })

  test('the Tailscale range fd7a:115c:a1e0::/48 is left out however written, even on an ordinary interface; just outside it is kept', () => {
    const ifaces: Ifaces = {
      eth0: [
        entry('fd7a:115c:a1e0::1234'),
        entry('FD7A:115C:A1E0:AB12::1'),
        entry('fd7a:115c:a1e0:0000:0000:0000:0000:0001'),
        entry('fd7a:115c:a1e0::5%eth0'),
        entry('fd7a:115c:a1e0:ffff:ffff:ffff:ffff:ffff'),
        entry('Fd7a:115c:A1e0::abcd%en0'),
        entry('fd7a:115c:a1df:ffff::1'),
        entry('fd7a:115c:a1e1::1'),
        entry('fd7a:115d:a1e0::1'),
      ],
    }
    assert.deepEqual(lan.localnetAddresses(ifaces), ['fd7a:115c:a1df:ffff::1', 'fd7a:115c:a1e1::1', 'fd7a:115d:a1e0::1'])
  })

  test('entries that are not addresses are left out without an error', () => {
    const junk = [
      entry('not-an-ip'),
      entry(''),
      entry('999.1.1.1'),
      entry('10.0.0'),
      { ...entry('fd00::1'), address: 'fd00::zz' },
      { ...entry('10.0.0.1'), family: 'IPv5' },
      { ...entry('10.0.0.2'), address: undefined },
      null,
    ] as unknown as NetworkInterfaceInfo[]
    const ifaces: Ifaces = { eth0: junk, eth1: undefined, wlan0: [entry('192.168.4.4')] }
    let got: string[] = []
    assert.doesNotThrow(() => (got = lan.localnetAddresses(ifaces)))
    assert.deepEqual(got, ['192.168.4.4'])
  })

  test('every IPv4 address first, then IPv6, each in the order met, a repeated address once', () => {
    const ifaces: Ifaces = {
      eth0: [entry('fd00::1'), entry('192.168.1.5')],
      wlan0: [entry('10.0.0.2'), entry('fd00::2'), entry('192.168.1.5'), entry('fd00::1%wlan0')],
      en5: [entry('172.20.0.3'), entry('fd00::2')],
    }
    assert.deepEqual(lan.localnetAddresses(ifaces), ['192.168.1.5', '10.0.0.2', '172.20.0.3', 'fd00::1', 'fd00::2'])
  })

  test('with no argument it reads this computer, and what it returns follows the same rules', () => {
    const got = lan.localnetAddresses()
    assert.ok(Array.isArray(got))
    assert.equal(new Set(got).size, got.length, 'no address twice')
    let seenV6 = false
    for (const a of got) {
      assert.equal(lan.isPrivateIp(a), true, `${a} is private`)
      assert.ok(!a.includes('%'), `${a} carries no zone`)
      if (a.includes(':')) {
        seenV6 = true
        assert.match(a, /^f[cd]/i, `${a} is unique local`)
        assert.doesNotMatch(a, /^fd7a:115c:a1e0:/i, `${a} is not Tailscale`)
        assert.notEqual(a, '::1')
      } else {
        assert.ok(!seenV6, 'IPv4 before IPv6')
        assert.match(a, /^(10\.|172\.(1[6-9]|2\d|3[01])\.|192\.168\.)/, `${a} is in 10/8, 172.16/12 or 192.168/16`)
      }
    }
  })
})

describe('§2 advertisedAddresses', () => {
  const ifaces: Ifaces = {
    eth0: [entry('172.24.80.5'), entry('fd00:abcd::5')],
    wlan0: [entry('192.168.1.40'), entry('10.0.0.40')],
  }

  test('behind WSL’s NAT: [] whatever the interfaces', () => {
    assert.deepEqual(lan.offeredAddresses(ifaces, true), [])
    assert.deepEqual(lan.offeredAddresses({ eth0: [entry('192.168.1.2')] }, true), [])
    assert.deepEqual(lan.offeredAddresses({ eth0: [entry('10.0.0.2')] }, true), [])
  })

  test('not behind WSL’s NAT: exactly lanAddresses(ifaces)', () => {
    assert.deepEqual(lan.offeredAddresses(ifaces, false), lan.localnetAddresses(ifaces))
    assert.deepEqual(lan.offeredAddresses(ifaces, false), ['172.24.80.5', '192.168.1.40', '10.0.0.40', 'fd00:abcd::5'])
    assert.deepEqual(lan.offeredAddresses({}, false), [])
  })
})

describe('§2 pairingAddresses', () => {
  test('the IPv4 entries alone, in order, when there is at least one', () => {
    assert.deepEqual(lan.pairingAddresses(['192.168.1.5', '10.0.0.2', 'fd00::1']), ['192.168.1.5', '10.0.0.2'])
    assert.deepEqual(lan.pairingAddresses(['fd00::1', '10.0.0.1', 'fd00::2', '192.168.0.4']), ['10.0.0.1', '192.168.0.4'])
  })

  test('only IPv6 unique-local addresses: the list as it is', () => {
    const list = ['fd00::1', 'fc00::2']
    assert.deepEqual(lan.pairingAddresses(list), ['fd00::1', 'fc00::2'])
    assert.deepEqual(list, ['fd00::1', 'fc00::2'], 'the argument is left alone')
  })

  test('[] for []', () => {
    assert.deepEqual(lan.pairingAddresses([]), [])
  })
})

describe('§2 pickLanAddress', () => {
  test('the first IPv4 entry that does not end in .1', () => {
    assert.equal(lan.pickLocalnetAddress(['192.168.1.1', '192.168.1.23', '10.0.0.5']), '192.168.1.23')
    assert.equal(lan.pickLocalnetAddress(['fd00::5', '10.0.0.1', '10.0.0.9']), '10.0.0.9')
    assert.equal(lan.pickLocalnetAddress(['10.0.0.1', '10.0.0.11']), '10.0.0.11', '.11 does not end in .1')
  })

  test('every IPv4 entry ends in .1: the first IPv4 entry', () => {
    assert.equal(lan.pickLocalnetAddress(['fd00::1', '10.0.0.1', '192.168.0.1']), '10.0.0.1')
  })

  test('no IPv4: the first entry', () => {
    assert.equal(lan.pickLocalnetAddress(['fd00::2', 'fd00::1']), 'fd00::2')
  })

  test('null for []', () => {
    assert.equal(lan.pickLocalnetAddress([]), null)
  })
})
