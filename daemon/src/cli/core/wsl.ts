import type { CheckRow, CliHost, Machine, WslFacts } from './contract.ts'

export const GUIDE = 'docs/INSTALL.md, “Windows (experimental)”'
const MS_SYSTEMD = 'https://learn.microsoft.com/windows/wsl/systemd'
const MS_CONFIG = 'https://learn.microsoft.com/windows/wsl/wsl-config'
const MS_NETWORKING = 'https://learn.microsoft.com/windows/wsl/networking'

/** A networking mode word: trimmed, lowercased, and kept only when it is letters only. */
function modeWord(text: string): string | null {
  const word = text.trim().toLowerCase()
  return /^[a-z]+$/.test(word) ? word : null
}

export async function readWslNetworking(m: Machine): Promise<string | null> {
  const wsl = m.wsl
  if (!wsl) return null
  const fromEnv = m.env.HYPERNOVA_WSL_NETWORKING
  if (fromEnv !== undefined) return modeWord(fromEnv)
  // A container or WSL 1 has no networking mode to ask about.
  if (wsl.container || wsl.version === 1) return null
  const answer = await m.tools.exec('wslinfo', ['--networking-mode'], { timeoutMs: 3000 })
  return answer.code === 0 ? modeWord(answer.stdout) : null
}

export function wslBehindNatFor(host: Pick<CliHost, 'wslBehindRouter'>, wsl: WslFacts, networking: string | null): boolean {
  return wsl.container || host.wslBehindRouter(wsl.version, networking)
}

export function lanPortFor(m: Pick<Machine, 'env'>): number {
  return Number(m.env.HYPERNOVA_LAN_PORT) || 47323
}

export function distroOf(wsl: WslFacts): string {
  return wsl.distroName || 'Ubuntu'
}

export function wslSystemdFix(wsl: WslFacts): string {
  return `Turn it on: add these two lines to /etc/wsl.conf (sudo nano /etc/wsl.conf)\n  [boot]\n  systemd=true\nthen in PowerShell on Windows: wsl --shutdown, open ${distroOf(wsl)} again and run hypernova setup.\n(${MS_SYSTEMD})`
}

export function wslMachineRows(wsl: WslFacts): CheckRow[] {
  if (wsl.container) {
    return [{ name: 'wsl', mark: 'info', text: 'Docker Desktop on Windows (WSL 2’s kernel): experimental, not yet tried on a real Windows PC.' }]
  }
  if (wsl.version === 1) {
    return [{
      name: 'wsl', mark: 'warn', text: 'WSL 1: Hypernova on Windows is meant for WSL 2 (systemd, a real Linux kernel).',
      fix: `In PowerShell on Windows: wsl --set-version ${distroOf(wsl)} 2   (${GUIDE})`,
    }]
  }
  const rows: CheckRow[] = [{ name: 'wsl', mark: 'info', text: `WSL 2 on Windows: experimental, not yet tried on a real Windows PC (${GUIDE}).` }]
  if (wsl.systemdRunning) {
    rows.push({ name: 'wsl-systemd', mark: 'ok', text: 'systemd runs this distribution: the service starts with it' })
  } else {
    rows.push({ name: 'wsl-systemd', mark: 'warn', text: 'WSL doesn’t run systemd here, so there’s no service: Hypernova stops with the terminal it runs in.', fix: wslSystemdFix(wsl) })
  }
  rows.push({
    name: 'wsl-awake', mark: 'info',
    text: 'WSL stops this Linux soon after its last Windows terminal closes (a systemd service doesn’t keep it running), and starts it again only when something opens it.',
    fix: `To keep it running, in %UserProfile%\\.wslconfig on Windows:\n  [general]\n  instanceIdleTimeout=-1\nthen wsl --shutdown in PowerShell. After Windows restarts, open ${distroOf(wsl)} once (${GUIDE}).\n(${MS_CONFIG})`,
  })
  return rows
}

export function wslNetworkRow(host: Pick<CliHost, 'wslBehindRouter'>, wsl: WslFacts, networking: string | null, port: number): CheckRow {
  if (!wslBehindNatFor(host, wsl, networking)) {
    if (wsl.version === 1) {
      return { name: 'wsl-network', mark: 'info', text: `WSL 1 shares Windows’ own network: a phone on the same Wi‑Fi can reach it if Windows Firewall lets port ${port} in.` }
    }
    if (networking !== 'mirrored') {
      const mode = networking ? `WSL’s ${networking} networking` : 'WSL’s networking'
      return { name: 'wsl-network', mark: 'info', text: `${mode}: this Linux has an address on the Wi‑Fi of its own, so a phone there can reach it directly.` }
    }
    return {
      name: 'wsl-network', mark: 'info',
      text: `WSL’s mirrored networking: this Linux has Windows’ own addresses, so a phone on the same Wi‑Fi can reach it directly once Windows’ Hyper-V firewall lets port ${port} in.`,
      fix: `In PowerShell as administrator, once:\n  New-NetFirewallHyperVRule -Name Hypernova -DisplayName "Hypernova local route" -Direction Inbound -VMCreatorId '{40E0AC32-46A5-438A-A0B2-2B479E8F2E90}' -Protocol TCP -LocalPorts ${port}\n(${MS_NETWORKING})`,
    }
  }
  let mode: string
  if (wsl.container) mode = 'Docker Desktop’s network'
  else if (networking) mode = `WSL’s ${networking === 'nat' ? 'NAT' : networking} networking`
  else mode = 'WSL’s networking (wslinfo didn’t say: taken as NAT, the default)'
  const fix: string[] = []
  if (!wsl.container) {
    fix.push(`On Windows 11 22H2 and later, mirrored networking: networkingMode=mirrored under [wsl2] in %UserProfile%\\.wslconfig, then wsl --shutdown (${GUIDE}).`)
    if (!networking) fix.push('wsl --update in PowerShell brings wslinfo, which says the mode.')
  }
  const row: CheckRow = { name: 'wsl-network', mark: 'warn', text: `${mode}: a phone can’t reach this Linux on the Wi‑Fi.` }
  if (fix.length) row.fix = fix.join('\n')
  return row
}

export function wslPairingHint(m: Pick<Machine, 'env'>, host: Pick<CliHost, 'wslBehindRouter'>, wsl: WslFacts, networking: string | null): { mark: 'info' | 'warn'; text: string; fix?: string } {
  const port = lanPortFor(m)
  if (!wslBehindNatFor(host, wsl, networking)) {
    if (networking === 'mirrored' && wsl.version !== 1) {
      return { mark: 'info', text: `WSL’s mirrored networking: a phone on the same Wi‑Fi can pair directly once Windows’ Hyper-V firewall lets port ${port} in (hypernova doctor has the command).` }
    }
    const who = wsl.version === 1 ? 'WSL 1 shares Windows’ network' : (networking ? `WSL’s ${networking} networking` : 'WSL’s networking')
    return { mark: 'info', text: `${who}: a phone on the same Wi‑Fi can pair directly if Windows lets port ${port} in.` }
  }
  const hint: { mark: 'warn'; text: string; fix?: string } = {
    mark: 'warn',
    text: `${wsl.container ? 'Docker Desktop on Windows' : 'WSL on Windows'}: ${wsl.container ? 'the container’s network' : 'WSL’s NAT network'} keeps this PC off the phone’s Wi‑Fi, so this code has no way in.`,
  }
  if (!wsl.container) hint.fix = `Mirrored networking on Windows 11 (${GUIDE})`
  return hint
}
