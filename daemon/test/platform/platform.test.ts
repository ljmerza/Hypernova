import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import type { NetworkInterfaceInfo } from 'node:os'
import * as P from '../../src/platform.ts'

const iface = (address: string, family: 'IPv4' | 'IPv6' = 'IPv4', internal = false): NetworkInterfaceInfo =>
  ({ address, family, internal, netmask: family === 'IPv4' ? '255.255.255.0' : 'ffff:ffff:ffff:ffff::', mac: '00:00:00:00:00:00', cidr: null }) as NetworkInterfaceInfo

test('1. platformOf, machineWord, MACHINE', () => {
  assert.equal(P.osKindOf('darwin'), 'darwin')
  for (const os of ['linux', 'freebsd', 'win32', 'anything', '']) assert.equal(P.osKindOf(os), 'linux')
  assert.equal(P.machineWord('darwin'), 'Mac')
  assert.equal(P.machineWord('linux'), 'server')
  assert.equal(P.THIS_OS, P.osKindOf(process.platform))
  assert.equal(P.ON_COMPUTER, P.THIS_OS === 'darwin')
  assert.equal(P.MACHINE, P.machineWord(P.THIS_OS))
  assert.equal(P.DOWNLOAD_PAGE, 'https://github.com/ljmerza/Hypernova/releases/latest')
  assert.equal(P.LAUNCH_LABEL, 'com.prudnikweb.hypernova.daemon')
})

test('2. places, systemdUserDir, userBinDir, launchAgentsDir', () => {
  const xdg = { XDG_DATA_HOME: '/x/data', XDG_STATE_HOME: '/x/state', XDG_CONFIG_HOME: '/x/config' }
  // darwin ignores XDG
  const mac = { support: '/Users/ada/Library/Application Support/Hypernova', logs: '/Users/ada/Library/Logs/Hypernova' }
  assert.deepEqual(P.places('darwin', {}, '/Users/ada'), mac)
  assert.deepEqual(P.places('darwin', xdg, '/Users/ada'), mac)
  // linux defaults
  assert.deepEqual(P.places('linux', {}, '/home/ada'), { support: '/home/ada/.local/share/hypernova', logs: '/home/ada/.local/state/hypernova/logs' })
  // absolute XDG values
  assert.deepEqual(P.places('linux', xdg, '/home/ada'), { support: '/x/data/hypernova', logs: '/x/state/hypernova/logs' })
  // relative and empty values ignored
  const defaults = { support: '/home/ada/.local/share/hypernova', logs: '/home/ada/.local/state/hypernova/logs' }
  assert.deepEqual(P.places('linux', { XDG_DATA_HOME: 'rel/data', XDG_STATE_HOME: './state' }, '/home/ada'), defaults)
  assert.deepEqual(P.places('linux', { XDG_DATA_HOME: '', XDG_STATE_HOME: '' }, '/home/ada'), defaults)
  // HYPERNOVA_* win on both
  const over = { HYPERNOVA_SUPPORT: '/s', HYPERNOVA_LOGS: '/l', ...xdg }
  assert.deepEqual(P.places('linux', over, '/home/ada'), { support: '/s', logs: '/l' })
  assert.deepEqual(P.places('darwin', over, '/Users/ada'), { support: '/s', logs: '/l' })
  assert.deepEqual(P.places('linux', { HYPERNOVA_LOGS: '/only-logs' }, '/home/ada'), { support: '/home/ada/.local/share/hypernova', logs: '/only-logs' })
  // home joined like path.join
  assert.equal(P.places('linux', {}, '/home/ada/').support, '/home/ada/.local/share/hypernova')

  assert.equal(P.userUnitHome({}, '/home/ada'), '/home/ada/.config/systemd/user')
  assert.equal(P.userUnitHome({ XDG_CONFIG_HOME: '/cfg' }, '/home/ada'), '/cfg/systemd/user')
  assert.equal(P.userUnitHome({ XDG_CONFIG_HOME: 'cfg' }, '/home/ada'), '/home/ada/.config/systemd/user')
  assert.equal(P.userUnitHome({ XDG_CONFIG_HOME: '' }, '/home/ada'), '/home/ada/.config/systemd/user')
  assert.equal(P.localBinDir('/home/ada'), '/home/ada/.local/bin')
  assert.equal(P.launchAgentsDir('/Users/ada'), '/Users/ada/Library/LaunchAgents')
})

test('3. unavailableOn', () => {
  assert.deepEqual(P.missingOn('darwin'), {})
  assert.deepEqual(P.missingOn('darwin', true), {})
  assert.deepEqual(P.missingOn('darwin', false), {})
  const linux = P.missingOn('linux')
  assert.deepEqual(Object.keys(linux).sort(), ['power', 'showWindow'])
  assert.equal(linux.power, 'Battery level is shown only when the server is a Mac.')
  assert.equal(linux.showWindow, "There's no display on this server to open a window on. Use hn attach in a terminal instead, over SSH for example.")
  for (const s of Object.values(linux)) assert.match(s!, /^[A-Z].*\.$/)
  assert.deepEqual(P.WSL_WHY_NOT, { openWindow: 'Only a Mac server can open a window. On Windows, use hn attach in a WSL terminal instead.' })
  const wsl = P.missingOn('linux', true)
  assert.deepEqual(Object.keys(wsl).sort(), ['power', 'showWindow'])
  assert.equal(wsl.power, P.LINUX_WHY_NOT.battery)
  assert.equal(wsl.showWindow, P.WSL_WHY_NOT.openWindow)
  assert.match(wsl.showWindow!, /\.$/)
  // a caller changing an answer changes nothing else
  linux.power = 'changed'
  delete linux.showWindow
  wsl.power = 'changed too'
  assert.equal(P.LINUX_WHY_NOT.battery, 'Battery level is shown only when the server is a Mac.')
  assert.deepEqual(P.missingOn('linux'), { power: P.LINUX_WHY_NOT.battery, showWindow: P.LINUX_WHY_NOT.openWindow })
  assert.equal(P.missingOn('linux', true).power, P.LINUX_WHY_NOT.battery)
  assert.notEqual(P.missingOn('linux'), P.missingOn('linux'))
  const d = P.missingOn('darwin')
  ;(d as Record<string, string>).power = 'x'
  assert.deepEqual(P.missingOn('darwin'), {})
})

test('4. unavailable(f) and has', () => {
  for (const [f, wire] of [['battery', 'power'], ['openWindow', 'showWindow']] as const) {
    // the code's name and the apps' name give the same refusal
    for (const asked of [f, wire] as const) {
      const e = P.missingError(asked)
      assert.ok(e instanceof Error)
      assert.equal(e.message, P.MISSING_HERE[wire] ?? P.LINUX_WHY_NOT[f])
      assert.equal(e.status, 501)
      assert.equal(e.code, 'feature_missing')
      assert.deepEqual(e.extra, { capability: wire })
      assert.equal(P.has(asked), !(wire in P.MISSING_HERE))
    }
  }
  assert.deepEqual(P.MISSING_HERE, P.missingOn(P.THIS_OS, P.THIS_OS === 'linux' && P.underWindows()))
})

test('change 3: unavailable(\'openWindow\') on Linux has the code feature_missing, status 501 and its extra field', () => {
  const e = P.missingError('openWindow')
  assert.equal(e.code, 'feature_missing')
  assert.notEqual(e.code, 'unavailable')
  assert.equal(e.status, 501)
  assert.deepEqual(e.extra, { capability: 'showWindow' })
  if (P.THIS_OS === 'linux') {
    // as in wire/after/rest-session-open-unavailable.json
    assert.equal(e.message, P.MISSING_HERE.showWindow)
    assert.ok(e.message === P.LINUX_WHY_NOT.openWindow || e.message === P.WSL_WHY_NOT.openWindow)
  }
})

test('change 1: the overview\'s list of missing features has the new keys on Linux', () => {
  // the shape of wire/after/snapshot.json's mac.missingFeatures
  assert.deepEqual(P.missingOn('linux'), {
    power: 'Battery level is shown only when the server is a Mac.',
    showWindow: "There's no display on this server to open a window on. Use hn attach in a terminal instead, over SSH for example.",
  })
  assert.deepEqual(Object.keys(P.missingOn('linux', true)).sort(), ['power', 'showWindow'])
  for (const k of Object.keys(P.missingOn('linux', true))) assert.ok(!['battery', 'openWindow'].includes(k))
  if (P.THIS_OS === 'linux') {
    assert.deepEqual(Object.keys(P.MISSING_HERE).sort(), ['power', 'showWindow'])
    // the refusal's extra field, as in wire/after/rest-session-open-unavailable.json
    assert.deepEqual(P.missingError('openWindow').extra, { capability: 'showWindow' })
  }
})

test('5. findTool', () => {
  const there = new Set(['/usr/bin/tmux', '/bin/tmux', '/sbin/ip'])
  const exists = (p: string) => there.has(p)
  assert.equal(P.locateTool('tmux', undefined, exists), '/usr/bin/tmux')
  assert.equal(P.locateTool('ip', undefined, exists), '/sbin/ip')
  assert.equal(P.locateTool('nope', undefined, exists), null)
  assert.equal(P.locateTool('tmux', ['/bin', '/usr/bin'], exists), '/bin/tmux')
  assert.equal(P.locateTool('tmux', ['/opt/x'], exists), null)
  assert.deepEqual(P.LINUX_PATHS, ['/usr/local/bin', '/usr/bin', '/bin', '/usr/local/sbin', '/usr/sbin', '/sbin'])
  // the order is checked: every dir is asked until one says yes
  const asked: string[] = []
  P.locateTool('x', undefined, (p) => (asked.push(p), false))
  assert.deepEqual(asked, P.LINUX_PATHS.map((d) => `${d}/x`))
})

test('6. packageBinDirs and claudeCandidates', () => {
  const home = '/home/ada'
  const fixed = [
    '/home/ada/.volta/bin',
    '/home/ada/.npm-global/bin',
    '/home/ada/.bun/bin',
    '/home/ada/Library/pnpm',
    '/home/ada/.local/share/pnpm',
  ]
  const listing = (p: string) => {
    assert.equal(p, '/home/ada/.nvm/versions/node')
    return ['v22.1.0', 'v25.9.0', 'v24.22.0', '.cache']
  }
  assert.deepEqual(P.npmBinDirs(home, listing), [
    '/home/ada/.nvm/versions/node/v25.9.0/bin',
    '/home/ada/.nvm/versions/node/v24.22.0/bin',
    '/home/ada/.nvm/versions/node/v22.1.0/bin',
    ...fixed,
  ])
  const throws = () => {
    throw new Error('ENOENT')
  }
  assert.deepEqual(P.npmBinDirs(home, throws), fixed)
  // numbers compare as numbers; a part that isn't a number counts as 0
  assert.deepEqual(
    P.npmBinDirs(home, () => ['v9.0.0', 'v10.0.0', 'v10.x.1', 'v10.0.2', 'node']).slice(0, 4),
    ['v10.0.2', 'v10.x.1', 'v10.0.0', 'v9.0.0'].map((v) => `/home/ada/.nvm/versions/node/${v}/bin`),
  )

  const npm = (h: string) => P.npmBinDirs(h, throws).map((d) => `${d}/claude`)
  const mac = P.claudeSpots('darwin', '/Users/ada', throws)
  assert.deepEqual(mac, ['/Users/ada/.local/bin/claude', '/opt/homebrew/bin/claude', '/usr/local/bin/claude', ...npm('/Users/ada')])
  const lin = P.claudeSpots('linux', home, throws)
  assert.deepEqual(lin, ['/home/ada/.local/bin/claude', '/usr/local/bin/claude', '/usr/bin/claude', ...npm(home)])
  assert.ok(!lin.some((p) => p.includes('homebrew')))
  assert.equal(lin[0], '/home/ada/.local/bin/claude')
  const withNvm = P.claudeSpots('linux', home, listing)
  assert.equal(withNvm[3], '/home/ada/.nvm/versions/node/v25.9.0/bin/claude')
})

test('7. loginShell', () => {
  assert.equal(P.userShell('darwin', () => false), '/bin/zsh')
  assert.equal(P.userShell('linux', (p) => p === '/bin/bash'), '/bin/bash')
  assert.equal(P.userShell('linux', () => false), '/bin/sh')
})

test('8. shellRc', () => {
  const home = '/home/ada'
  for (const plat of ['darwin', 'linux'] as const) {
    assert.deepEqual(P.startupFile(plat, '/bin/zsh', {}, home), { kind: 'zsh', path: '/home/ada/.zshrc', name: '~/.zshrc' })
    assert.deepEqual(P.startupFile(plat, '/opt/homebrew/bin/zsh', { ZDOTDIR: '/home/ada/.config/zsh' }, home), {
      kind: 'zsh',
      path: '/home/ada/.config/zsh/.zshrc',
      name: '~/.zshrc',
    })
    assert.equal(P.startupFile(plat, '/usr/bin/fish', {}, home), null)
    assert.equal(P.startupFile(plat, '/bin/sh', {}, home), null)
    assert.equal(P.startupFile(plat, null, {}, home), null)
    assert.equal(P.startupFile(plat, undefined, {}, home), null)
  }
  assert.deepEqual(P.startupFile('linux', '/bin/bash', {}, home), { kind: 'bash', path: '/home/ada/.bashrc', name: '~/.bashrc' })
  assert.equal(P.startupFile('darwin', '/bin/bash', {}, home), null)
  assert.equal(P.MAC_PATH_LINE, '[[ ":$PATH:" == *":$HOME/.local/bin:"* ]] || export PATH="$HOME/.local/bin:$PATH"')
})

test('9. publicIPv4', () => {
  const notPublic = [
    '0.0.0.0', '0.255.255.255', '10.0.0.1', '10.255.255.255', '127.0.0.1', '127.255.255.254',
    '224.0.0.1', '239.255.255.250', '240.0.0.1', '255.255.255.255',
    '172.16.0.0', '172.31.255.255', '192.168.0.1', '192.168.255.255', '169.254.1.1',
    '100.64.0.0', '100.127.255.255', '198.18.0.0', '198.19.255.255', '198.18.0.1',
    '192.0.0.1', '192.0.2.1', '198.51.100.7', '203.0.113.9',
  ]
  for (const ip of notPublic) assert.equal(P.routableIp(ip), false, ip)
  const pub = [
    '1.1.1.1', '8.8.8.8', '9.255.255.255', '11.0.0.0', '126.255.255.255', '128.0.0.1', '223.255.255.255',
    '172.15.255.255', '172.32.0.0', '100.63.255.255', '100.128.0.0', '198.17.255.255', '198.20.0.0',
    '192.0.1.1', '192.0.3.1', '198.51.101.1', '203.0.114.1', '169.253.255.255', '192.167.255.255',
  ]
  for (const ip of pub) assert.equal(P.routableIp(ip), true, ip)
  const malformed = ['', '1.2.3', '1.2.3.4.5', 'a.b.c.d', '1.2.3.256', '1.2.3.-1', '2001:4860::8888', '::ffff:8.8.8.8', ' 8.8.8.8', '8.8.8.8 ', '8..8.8', '0x8.8.8.8', '8.8.8.8/32', '1e1.1.1.1']
  for (const ip of malformed) assert.equal(P.routableIp(ip), false, ip)
})

test('10. lanByDefault', () => {
  const none = {}
  assert.equal(P.localnetByDefault('darwin', { en0: [iface('8.8.4.4')] }, { cloud: true, container: true, wslNat: true }), true)
  assert.equal(P.localnetByDefault('darwin', {}), true)
  const home = { lo: [iface('127.0.0.1', 'IPv4', true)], eth0: [iface('192.168.1.20'), iface('fe80::1', 'IPv6')] }
  assert.equal(P.localnetByDefault('linux', home, none), true)
  const vps = { lo: [iface('127.0.0.1', 'IPv4', true)], eth0: [iface('203.0.114.10'), iface('2a01:4f8::1', 'IPv6')] }
  assert.equal(P.localnetByDefault('linux', vps, none), false)
  assert.equal(P.localnetByDefault('linux', home, { container: true }), false)
  assert.equal(P.localnetByDefault('linux', home, { cloud: true }), false)
  assert.equal(P.localnetByDefault('linux', home, { wslNat: true }), false)
  assert.equal(P.localnetByDefault('linux', home, { container: false, cloud: false, wslNat: false }), true)
  // a public IPv6 alone doesn't count
  assert.equal(P.localnetByDefault('linux', { eth0: [iface('192.168.1.2'), iface('2001:4860:4860::8888', 'IPv6')] }, none), true)
  // internal addresses don't count
  assert.equal(P.localnetByDefault('linux', { weird: [iface('8.8.8.8', 'IPv4', true)] }, none), true)
  // a proxy tool's fake-IP address doesn't count
  assert.equal(P.localnetByDefault('linux', { utun9: [iface('198.18.0.1')], eth0: [iface('10.0.0.5')] }, none), true)
  assert.equal(P.localnetByDefault('linux', { eth0: undefined }, none), true)
})

test('11. virtualInterface', () => {
  const prefixes = ['docker', 'br-', 'virbr', 'veth', 'cni', 'flannel', 'cali', 'vboxnet', 'vmnet', 'lxc', 'lxd', 'podman', 'kube', 'tun', 'tap', 'wg', 'zt', 'tailscale', 'utun']
  for (const p of prefixes) assert.equal(P.virtualNic(`${p}0`), true, p)
  assert.equal(P.virtualNic('Docker0'), true)
  assert.equal(P.virtualNic('TailScale0'), true)
  assert.equal(P.virtualNic('br-1a2b3c'), true)
  for (const n of ['eth0', 'enp3s0', 'wlan0', 'wlp2s0', 'en0', 'lo', 'bridge0']) assert.equal(P.virtualNic(n), false, n)
})

test('12. inContainer and onCloudVm', () => {
  assert.equal(P.containerized({ HYPERNOVA_CONTAINER: '1' }, () => false), true)
  assert.equal(P.containerized({ HYPERNOVA_CONTAINER: '0' }, () => true), false)
  assert.equal(P.containerized({}, (p) => p === '/.dockerenv'), true)
  assert.equal(P.containerized({}, (p) => p === '/run/.containerenv'), true)
  assert.equal(P.containerized({}, () => false), false)
  assert.equal(P.containerized({ HYPERNOVA_CONTAINER: 'yes' }, () => false), false)

  const saved = process.env.HYPERNOVA_CLOUD
  delete process.env.HYPERNOVA_CLOUD
  try {
    const reader = (files: Record<string, string>) => (f: string) => files[f] ?? ''
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'Amazon EC2', product_name: 't3.micro' })), true)
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'Google', product_name: 'Google Compute Engine' })), true)
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'DigitalOcean', product_name: 'Droplet' })), true)
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'Hetzner', product_name: 'vServer' })), true)
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'QEMU', product_name: 'Standard PC', bios_vendor: 'SeaBIOS (OpenStack Foundation)' })), true)
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'Huawei Cloud', product_name: 'x' })), true)
    // Azure: every VM has the same asset tag
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'Microsoft Corporation', product_name: 'Virtual Machine', chassis_asset_tag: '7783-7084-3265-9085-8269-3286-77' })), true)
    // A Surface laptop from the same vendor isn't
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'Microsoft Corporation', product_name: 'Surface Laptop 5', chassis_asset_tag: '0123-4567-8901' })), false)
    // An ordinary PC
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'Dell Inc.', product_name: 'OptiPlex 7090', bios_vendor: 'Dell Inc.', chassis_asset_tag: '' })), false)
    assert.equal(P.cloudHosted(() => ''), false)
    process.env.HYPERNOVA_CLOUD = '1'
    assert.equal(P.cloudHosted(() => ''), true)
    process.env.HYPERNOVA_CLOUD = '0'
    assert.equal(P.cloudHosted(reader({ sys_vendor: 'Amazon EC2' })), false)
  } finally {
    if (saved === undefined) delete process.env.HYPERNOVA_CLOUD
    else process.env.HYPERNOVA_CLOUD = saved
  }
})

test('13. wslOf and isWsl', () => {
  const line = (release: string) => () => `Linux version ${release} (root@build) (gcc 13.2.0) #1 SMP PREEMPT_DYNAMIC Thu Jan 1 00:00:00 UTC 2025\n`
  const two = ['6.6.87.2-microsoft-standard-WSL2', '5.15.167.4-microsoft-standard-WSL2+', '4.19.104-microsoft-standard']
  for (const r of two) {
    assert.deepEqual(P.linuxOnWindows({}, line(r)), { version: 2 }, r)
    assert.equal(P.underWindows({}, line(r)), true)
  }
  assert.deepEqual(P.linuxOnWindows({}, line('4.4.0-19041-Microsoft')), { version: 1 })
  assert.equal(P.underWindows({}, line('4.4.0-19041-Microsoft')), true)
  for (const r of ['6.8.0-45-generic', '6.8.0-1021-azure', '6.1.0-26-amd64', '6.6.51+rpt-rpi-v8']) {
    assert.equal(P.linuxOnWindows({}, line(r)), null, r)
    assert.equal(P.underWindows({}, line(r)), false)
  }
  assert.equal(P.linuxOnWindows({}, () => ''), null)
  // only the release counts
  assert.equal(P.linuxOnWindows({}, () => 'Linux version 6.8.0-45-generic (buildd@microsoft-builder) (gcc 13) #1 SMP'), null)
  // a text not starting with "Linux version " stands for the release itself
  assert.deepEqual(P.linuxOnWindows({}, () => '6.6.87.2-microsoft-standard-WSL2'), { version: 2 })
  assert.deepEqual(P.linuxOnWindows({}, () => 'something MICROSOFT'), { version: 1 })
  // the variables
  assert.deepEqual(P.linuxOnWindows({ WSL_DISTRO_NAME: 'Ubuntu' }, line('6.8.0-45-generic')), { version: 2 })
  assert.deepEqual(P.linuxOnWindows({ WSL_INTEROP: '/run/WSL/1_interop' }, () => ''), { version: 2 })
  assert.equal(P.linuxOnWindows({ WSL_DISTRO_NAME: '', WSL_INTEROP: '' }, () => ''), null)
  assert.deepEqual(P.linuxOnWindows({ HYPERNOVA_WSL: '1' }, () => ''), { version: 2 })
  assert.deepEqual(P.linuxOnWindows({ HYPERNOVA_WSL: '1' }, line('4.4.0-19041-Microsoft')), { version: 1 })
  assert.equal(P.linuxOnWindows({ HYPERNOVA_WSL: '0' }, line('6.6.87.2-microsoft-standard-WSL2')), null)
  assert.equal(P.linuxOnWindows({ HYPERNOVA_WSL: '0', WSL_DISTRO_NAME: 'Ubuntu' }, () => ''), null)
  assert.equal(P.underWindows({ HYPERNOVA_WSL: '0', WSL_DISTRO_NAME: 'Ubuntu' }, () => ''), false)
  assert.equal(P.underWindows({ HYPERNOVA_WSL: '1' }, () => ''), true)
  // a reader that throws counts as ''
  assert.equal(P.linuxOnWindows({}, () => { throw new Error('EACCES') }), null)
})

test('14. onWindowsDrive, wslNetworking, wslBehindNat, wslFacts', () => {
  for (const p of ['/mnt/c/Users/x', '/mnt/D/tools/x', '/mnt/z/']) assert.equal(P.onDriveMount(p), true, p)
  for (const p of ['/usr/local/bin/claude', '/mnt/data/x', '/mnt/cc/x', 'mnt/c/x', '/mnt/c', '/mnt//x', '/mnt/1/x']) assert.equal(P.onDriveMount(p), false, p)

  assert.equal(P.windowsNetMode({}, () => 'nat\n'), 'nat')
  assert.equal(P.windowsNetMode({}, () => 'Mirrored\r\n'), 'mirrored')
  assert.equal(P.windowsNetMode({}, () => null), null)
  assert.equal(P.windowsNetMode({}, () => ''), null)
  assert.equal(P.windowsNetMode({}, () => 'wslinfo: unknown option --networking-mode'), null)
  assert.equal(P.windowsNetMode({ HYPERNOVA_WSL_NETWORKING: 'mirrored' }, () => 'nat'), 'mirrored')
  assert.equal(P.windowsNetMode({ HYPERNOVA_WSL_NETWORKING: '' }, () => 'nat'), 'nat')
  assert.equal(P.windowsNetMode({ HYPERNOVA_WSL_NETWORKING: ' Bridged ' }, () => null), 'bridged')

  const v2 = { version: 2 } as const
  const v1 = { version: 1 } as const
  assert.equal(P.natBehindWindows(v2, 'nat'), true)
  assert.equal(P.natBehindWindows(v2, null), true)
  assert.equal(P.natBehindWindows(v2, 'virtioproxy'), true)
  assert.equal(P.natBehindWindows(v2, 'mirrored'), false)
  assert.equal(P.natBehindWindows(v2, 'bridged'), false)
  assert.equal(P.natBehindWindows(v1, 'nat'), false)
  assert.equal(P.natBehindWindows(v1, null), false)
  assert.equal(P.natBehindWindows(null, 'nat'), false)
  assert.equal(P.natBehindWindows(null, null), false)

  const a = P.windowsFacts()
  const b = P.windowsFacts()
  assert.equal(a, b)
  assert.equal(P.windowsNatNow(), P.natBehindWindows(a.wsl, a.networking))
  if (a.wsl === null) assert.equal(a.networking, null)
})

test('15. bypassBlockedByRoot', () => {
  assert.equal(P.bypassRefusedForRoot(0, {}), true)
  assert.equal(P.bypassRefusedForRoot(0, { IS_SANDBOX: '1' }), false)
  assert.equal(P.bypassRefusedForRoot(0, { IS_SANDBOX: '0' }), true)
  assert.equal(P.bypassRefusedForRoot(1000, {}), false)
  assert.equal(P.bypassRefusedForRoot(undefined, {}), false)
})

test('16. no error built with a quoted "Mac" in either source', () => {
  for (const f of ['../../src/platform.ts', '../../src/services.ts']) {
    const src = readFileSync(fileURLToPath(new URL(f, import.meta.url)), 'utf8')
    const lines = src.split('\n')
    const builders = lines.filter((l) => l.includes('new Error(') || l.includes('FileError('))
    assert.ok(builders.length > 0, f)
    for (const l of builders) {
      const quoted = l.match(/(['"`])(?:\\.|(?!\1).)*\1/g) ?? []
      assert.ok(!quoted.some((q) => /\bMac\b/.test(q)), `${f}: ${l.trim()}`)
    }
  }
})
