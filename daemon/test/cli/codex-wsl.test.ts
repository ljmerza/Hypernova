import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { CodexFacts, WslFacts } from '../../src/cli/core/index.ts'
import { codexRows, readWslNetworking, wslMachineRows, wslNetworkRow, wslPairingHint } from '../../src/cli/core/index.ts'
import { standInHost, testMachine } from './helpers.ts'

const base: CodexFacts = { available: true, enabled: true, connected: true, version: '0.200.0', min: '0.150.0', path: '/x/codex', problem: null, account: null }

test('codexRows: not installed', () => {
  assert.deepEqual(codexRows(null, false), [{
    name: 'codex', mark: 'info', text: 'Codex isn’t installed (optional).',
    fix: "npm i -g @openai/codex   (needs Node.js and npm; or Codex's own build from its GitHub releases, in ~/.local/bin)\ncodex login --device-auth\nhypernova codex on",
  }])
  assert.deepEqual(codexRows(undefined, true), codexRows(null, false))
})

test('codexRows: too old', () => {
  assert.deepEqual(codexRows({ ...base, available: false, version: '0.1.0' }, false), [{ name: 'codex', mark: 'warn', text: 'Codex 0.1.0 is too old: Hypernova needs 0.150.0 or later (/x/codex).', fix: 'codex update' }])
  assert.deepEqual(codexRows({ ...base, available: false, version: null, path: null }, true), [{ name: 'codex', mark: 'fail', text: 'Codex is too old: Hypernova needs 0.150.0 or later.', fix: 'codex update' }])
})

test('codexRows: off', () => {
  assert.deepEqual(codexRows({ ...base, enabled: false }, false), [{ name: 'codex', mark: 'info', text: 'Codex 0.200.0 (/x/codex), off for Hypernova.', fix: 'hypernova codex on' }])
  assert.deepEqual(codexRows({ ...base, enabled: false, path: null }, true), [{ name: 'codex', mark: 'warn', text: 'Codex 0.200.0, off for Hypernova.', fix: 'hypernova codex on' }])
})

test('codexRows: on, connecting, a problem, and the sign-in rows', () => {
  assert.deepEqual(codexRows(base, false), [{ name: 'codex', mark: 'ok', text: 'Codex 0.200.0, on for Hypernova (/x/codex)' }])
  assert.deepEqual(codexRows({ ...base, connected: false, path: null }, false), [{ name: 'codex', mark: 'info', text: 'Codex 0.200.0, on for Hypernova (connecting)' }])
  assert.deepEqual(codexRows({ ...base, problem: 'app-server exited' }, false)[0], { name: 'codex', mark: 'warn', text: 'Codex: app-server exited', fix: 'hypernova logs' })
  const out = { signedIn: false, type: null, planType: null }
  assert.deepEqual(codexRows({ ...base, account: out }, false)[1], {
    name: 'codex-login', mark: 'warn', text: 'Codex isn’t signed in.', fix: 'codex login --device-auth   (or: printenv OPENAI_API_KEY | codex login --with-api-key)',
  })
  assert.equal(codexRows({ ...base, account: out }, true)[1].mark, 'fail')
  assert.deepEqual(codexRows({ ...base, account: { signedIn: true, type: 'apiKey', planType: null } }, false)[1],
    { name: 'codex-login', mark: 'ok', text: 'Codex signed in with an API key (every turn costs money)' })
  assert.equal(codexRows({ ...base, account: { signedIn: true, type: 'chatgpt', planType: 'plus' } }, false)[1].text, 'Codex signed in (ChatGPT Plus)')
  assert.equal(codexRows({ ...base, account: { signedIn: true, type: 'chatgpt', planType: 'prolite' } }, false)[1].text, 'Codex signed in (ChatGPT Pro Lite)')
  assert.equal(codexRows({ ...base, account: { signedIn: true, type: 'chatgpt', planType: null } }, false)[1].text, 'Codex signed in')
})

const wsl2: WslFacts = { version: 2, systemdRunning: true, container: false, distroName: 'Debian' }
const host = standInHost('/tmp/none')

test('wslMachineRows', () => {
  assert.deepEqual(wslMachineRows({ ...wsl2, container: true }), [{ name: 'wsl', mark: 'info', text: 'Docker Desktop on Windows (WSL 2’s kernel): experimental, not yet tried on a real Windows PC.' }])
  assert.deepEqual(wslMachineRows({ ...wsl2, version: 1, distroName: null }), [{
    name: 'wsl', mark: 'warn', text: 'WSL 1: Hypernova on Windows is meant for WSL 2 (systemd, a real Linux kernel).',
    fix: 'In PowerShell on Windows: wsl --set-version Ubuntu 2   (docs/INSTALL.md, “Windows (experimental)”)',
  }])
  const rows = wslMachineRows(wsl2)
  assert.deepEqual(rows.map((r) => [r.name, r.mark]), [['wsl', 'info'], ['wsl-systemd', 'ok'], ['wsl-awake', 'info']])
  assert.ok(rows[2].fix!.includes('open Debian once'))
  const off = wslMachineRows({ ...wsl2, systemdRunning: false })
  assert.equal(off[1].mark, 'warn')
  assert.equal(off[1].fix, 'Turn it on: add these two lines to /etc/wsl.conf (sudo nano /etc/wsl.conf)\n  [boot]\n  systemd=true\nthen in PowerShell on Windows: wsl --shutdown, open Debian again and run hypernova setup.\n(https://learn.microsoft.com/windows/wsl/systemd)')
})

test('wslNetworkRow', () => {
  assert.equal(wslNetworkRow(host, { ...wsl2, version: 1 }, null, 47323).text, 'WSL 1 shares Windows’ own network: a phone on the same Wi‑Fi can reach it if Windows Firewall lets port 47323 in.')
  const mirrored = wslNetworkRow(host, wsl2, 'mirrored', 5000)
  assert.equal(mirrored.mark, 'info')
  assert.ok(mirrored.fix!.includes('-LocalPorts 5000\n(https://learn.microsoft.com/windows/wsl/networking)'))
  const nat = wslNetworkRow(host, wsl2, 'nat', 47323)
  assert.deepEqual(nat, {
    name: 'wsl-network', mark: 'warn', text: 'WSL’s NAT networking: a phone can’t reach this Linux on the Wi‑Fi.',
    fix: 'On Windows 11 22H2 and later, mirrored networking: networkingMode=mirrored under [wsl2] in %UserProfile%\\.wslconfig, then wsl --shutdown (docs/INSTALL.md, “Windows (experimental)”).',
  })
  const unknown = wslNetworkRow(host, wsl2, null, 47323)
  assert.equal(unknown.text, 'WSL’s networking (wslinfo didn’t say: taken as NAT, the default): a phone can’t reach this Linux on the Wi‑Fi.')
  assert.ok(unknown.fix!.endsWith('\nwsl --update in PowerShell brings wslinfo, which says the mode.'))
  const docker = wslNetworkRow(host, { ...wsl2, container: true }, null, 47323)
  assert.deepEqual(docker, { name: 'wsl-network', mark: 'warn', text: 'Docker Desktop’s network: a phone can’t reach this Linux on the Wi‑Fi.' })
  const bridged = wslNetworkRow({ wslBehindRouter: () => false }, wsl2, 'bridged', 47323)
  assert.equal(bridged.text, 'WSL’s bridged networking: this Linux has an address on the Wi‑Fi of its own, so a phone there can reach it directly.')
})

test('wslPairingHint', () => {
  const m = { env: { HYPERNOVA_LAN_PORT: '6000' } }
  assert.deepEqual(wslPairingHint(m, host, wsl2, 'nat'), {
    mark: 'warn', text: 'WSL on Windows: WSL’s NAT network keeps this PC off the phone’s Wi‑Fi, so this code has no way in.',
    fix: 'Mirrored networking on Windows 11 (docs/INSTALL.md, “Windows (experimental)”)',
  })
  assert.deepEqual(wslPairingHint(m, host, { ...wsl2, container: true }, null), {
    mark: 'warn', text: 'Docker Desktop on Windows: the container’s network keeps this PC off the phone’s Wi‑Fi, so this code has no way in.',
  })
  assert.equal(wslPairingHint(m, host, wsl2, 'mirrored').text, 'WSL’s mirrored networking: a phone on the same Wi‑Fi can pair directly once Windows’ Hyper-V firewall lets port 6000 in (hypernova doctor has the command).')
  assert.equal(wslPairingHint({ env: {} }, host, { ...wsl2, version: 1 }, null).text, 'WSL 1 shares Windows’ network: a phone on the same Wi‑Fi can pair directly if Windows lets port 47323 in.')
})

test('readWslNetworking', async (t) => {
  const plain = testMachine(t)
  assert.equal(await readWslNetworking(plain.m), null)

  const given = testMachine(t, { env: { HYPERNOVA_WSL_NETWORKING: ' Mirrored ' }, given: { wsl: wsl2 } })
  assert.equal(await readWslNetworking(given.m), 'mirrored')
  given.m.env.HYPERNOVA_WSL_NETWORKING = 'nat-1'
  assert.equal(await readWslNetworking(given.m), null)
  assert.equal(given.tools.calls.length, 0)

  const asked = testMachine(t, { given: { wsl: wsl2 }, answer: (c) => (c.base === 'wslinfo' ? { stdout: 'NAT\n' } : undefined) })
  assert.equal(await readWslNetworking(asked.m), 'nat')
  assert.deepEqual(asked.tools.calls[0].args, ['--networking-mode'])
  assert.equal(asked.tools.calls[0].opts?.timeoutMs, 3000)

  const failing = testMachine(t, { given: { wsl: wsl2 }, answer: (c) => (c.base === 'wslinfo' ? { code: 1, notFound: true } : undefined) })
  assert.equal(await readWslNetworking(failing.m), null)

  const container = testMachine(t, { given: { wsl: { ...wsl2, container: true } } })
  assert.equal(await readWslNetworking(container.m), null)
  const one = testMachine(t, { given: { wsl: { ...wsl2, version: 1 } } })
  assert.equal(await readWslNetworking(one.m), null)
  assert.equal(container.tools.calls.length + one.tools.calls.length, 0)
})
