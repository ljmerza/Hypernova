// Everything that depends on which machine this is. Almost all of it is a pure function of its arguments,
// so both systems can be tested from either one. Importing this works out the constants below and nothing else.
import type { NetworkInterfaceInfo } from 'node:os'
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { join, isAbsolute } from 'node:path'

export type OsKind = 'darwin' | 'linux'

export const DOWNLOAD_PAGE = 'https://github.com/ljmerza/Hypernova/releases/latest'

export const osKindOf = (os: NodeJS.Platform | string): OsKind => (os === 'darwin' ? 'darwin' : 'linux')

// ---------------------------------------------------------------------------------------------------------------
// Where things live

export type StateDirs = { support: string; logs: string }

/** An XDG variable counts only when it's a non-empty absolute path. */
const xdg = (env: NodeJS.ProcessEnv, name: string, fallback: string): string => {
  const v = env[name]
  return typeof v === 'string' && v !== '' && isAbsolute(v) ? v : fallback
}

export function places(platform: OsKind, env: NodeJS.ProcessEnv, home: string): StateDirs {
  let support: string
  let logs: string
  if (platform === 'darwin') {
    support = join(home, 'Library', 'Application Support', 'Hypernova')
    logs = join(home, 'Library', 'Logs', 'Hypernova')
  } else {
    support = join(xdg(env, 'XDG_DATA_HOME', join(home, '.local', 'share')), 'hypernova')
    logs = join(xdg(env, 'XDG_STATE_HOME', join(home, '.local', 'state')), 'hypernova', 'logs')
  }
  if (env.HYPERNOVA_SUPPORT !== undefined) support = env.HYPERNOVA_SUPPORT
  if (env.HYPERNOVA_LOGS !== undefined) logs = env.HYPERNOVA_LOGS
  return { support, logs }
}

export const userUnitHome = (env: NodeJS.ProcessEnv, home: string): string =>
  join(xdg(env, 'XDG_CONFIG_HOME', join(home, '.config')), 'systemd', 'user')

export const LAUNCH_LABEL = 'com.prudnikweb.hypernova.daemon'
export const launchAgentsDir = (home: string): string => join(home, 'Library', 'LaunchAgents')
export const localBinDir = (home: string): string => join(home, '.local', 'bin')

// ---------------------------------------------------------------------------------------------------------------
// What a Linux machine lacks

export type Capability = 'battery' | 'openWindow'

export const LINUX_WHY_NOT: Record<Capability, string> = Object.freeze({
  battery: 'Hypernova shows the battery of a Mac only.',
  openWindow: 'This server has no screen to open a window on. Attach from a terminal instead: hn attach, over SSH.',
})

export const WSL_WHY_NOT: Partial<Record<Capability, string>> = Object.freeze({
  openWindow: 'Opening a window is for a Mac. On Windows, attach from a WSL terminal instead: hn attach.',
})

/** A feature's name as the apps see it (the overview's `missingFeatures` keys, a refusal's `capability`). */
export type FeatureName = 'power' | 'showWindow'

/** The code's feature names (what callers pass in) to the apps' names (what goes on the wire). */
export const FEATURE_NAMES: Readonly<Record<Capability, FeatureName>> = Object.freeze({
  battery: 'power',
  openWindow: 'showWindow',
})

const CAPABILITIES = Object.keys(FEATURE_NAMES) as Capability[]

/** A feature named either way (the code's word or the apps' word), as the code's word; undefined when it's neither. */
const featureOf = (f: Capability | FeatureName): Capability | undefined =>
  CAPABILITIES.includes(f as Capability) ? (f as Capability) : CAPABILITIES.find((k) => FEATURE_NAMES[k] === f)

/** What the apps receive as `missingFeatures`: keyed by the apps' feature names. */
export const missingOn = (platform: OsKind, wsl?: boolean): Partial<Record<FeatureName, string>> => {
  if (platform === 'darwin') return {}
  const reasons: Partial<Record<Capability, string>> = wsl ? { ...LINUX_WHY_NOT, ...WSL_WHY_NOT } : { ...LINUX_WHY_NOT }
  const out: Partial<Record<FeatureName, string>> = {}
  for (const f of CAPABILITIES) {
    const reason = reasons[f]
    if (reason !== undefined) out[FEATURE_NAMES[f]] = reason
  }
  return out
}

export const machineWord = (platform: OsKind): string => (platform === 'darwin' ? 'Mac' : 'server')

// ---------------------------------------------------------------------------------------------------------------
// Programs

export const LINUX_PATHS: string[] = ['/usr/local/bin', '/usr/bin', '/bin', '/usr/local/sbin', '/usr/sbin', '/sbin']

const realExists = (p: string): boolean => existsSync(p)
const realReaddir = (p: string): string[] => readdirSync(p)

export function locateTool(name: string, dirs: string[] = LINUX_PATHS, exists: (p: string) => boolean = realExists): string | null {
  for (const dir of dirs) {
    const p = join(dir, name)
    if (exists(p)) return p
  }
  return null
}

/** `v24.22.0` → [24, 22, 0]; a part that isn't a number counts as 0. */
const versionParts = (entry: string): number[] => {
  const parts = entry.slice(1).split('.')
  const out: number[] = []
  for (let i = 0; i < 3; i++) {
    const s = parts[i] ?? ''
    const n = /^\d+$/.test(s) ? Number(s) : 0
    out.push(Number.isFinite(n) ? n : 0)
  }
  return out
}

const compareNewestFirst = (a: string, b: string): number => {
  const va = versionParts(a)
  const vb = versionParts(b)
  for (let i = 0; i < 3; i++) if (va[i] !== vb[i]) return vb[i]! - va[i]!
  return 0
}

export function npmBinDirs(home: string, readdir: (p: string) => string[] = realReaddir): string[] {
  const nvmRoot = join(home, '.nvm', 'versions', 'node')
  let entries: string[] = []
  try {
    entries = readdir(nvmRoot)
  } catch {
    entries = []
  }
  const nvm = entries
    .filter((e) => typeof e === 'string' && e.startsWith('v'))
    .sort(compareNewestFirst)
    .map((e) => join(nvmRoot, e, 'bin'))
  return [
    ...nvm,
    join(home, '.volta', 'bin'),
    join(home, '.npm-global', 'bin'),
    join(home, '.bun', 'bin'),
    join(home, 'Library', 'pnpm'),
    join(home, '.local', 'share', 'pnpm'),
  ]
}

/** Only builds paths: nothing here ever runs what it names. */
export function claudeSpots(platform: OsKind, home: string, readdir?: (p: string) => string[]): string[] {
  const own =
    platform === 'darwin'
      ? [join(home, '.local', 'bin', 'claude'), '/opt/homebrew/bin/claude', '/usr/local/bin/claude']
      : [join(home, '.local', 'bin', 'claude'), '/usr/local/bin/claude', '/usr/bin/claude']
  return [...own, ...npmBinDirs(home, readdir).map((d) => join(d, 'claude'))]
}

export const userShell = (platform: OsKind, exists: (p: string) => boolean = realExists): string =>
  platform === 'darwin' ? '/bin/zsh' : exists('/bin/bash') ? '/bin/bash' : '/bin/sh'

// ---------------------------------------------------------------------------------------------------------------
// The shell startup file

export type StartupFile = { kind: 'zsh' | 'bash'; path: string; name: string }

export const MAC_PATH_LINE = '[[ ":$PATH:" == *":$HOME/.local/bin:"* ]] || export PATH="$HOME/.local/bin:$PATH"'

export function startupFile(platform: OsKind, shell: string | null | undefined, env: NodeJS.ProcessEnv, home: string): StartupFile | null {
  if (typeof shell !== 'string') return null
  if (shell.endsWith('zsh')) {
    const zdot = env.ZDOTDIR
    const dir = typeof zdot === 'string' && zdot !== '' ? zdot : home
    return { kind: 'zsh', path: join(dir, '.zshrc'), name: '~/.zshrc' }
  }
  if (shell.endsWith('bash')) {
    return platform === 'linux' ? { kind: 'bash', path: join(home, '.bashrc'), name: '~/.bashrc' } : null
  }
  return null
}

// ---------------------------------------------------------------------------------------------------------------
// Public addresses and the local-network listener

/** Ranges that are never a public address, as [base, prefix length]. */
const NOT_PUBLIC: [string, number][] = [
  ['0.0.0.0', 8],
  ['10.0.0.0', 8],
  ['127.0.0.0', 8],
  ['224.0.0.0', 3], // 224.0.0.0 and everything above it
  ['172.16.0.0', 12],
  ['192.168.0.0', 16],
  ['169.254.0.0', 16],
  ['100.64.0.0', 10],
  ['198.18.0.0', 15],
  ['192.0.0.0', 24],
  ['192.0.2.0', 24],
  ['198.51.100.0', 24],
  ['203.0.113.0', 24],
]

/** The address as an unsigned 32-bit number, or null when it isn't a well-formed dotted IPv4 address. */
const ipv4Number = (ip: string): number | null => {
  if (typeof ip !== 'string') return null
  const parts = ip.split('.')
  if (parts.length !== 4) return null
  let n = 0
  for (const p of parts) {
    if (!/^\d{1,3}$/.test(p)) return null
    const v = Number(p)
    if (v > 255) return null
    n = n * 256 + v
  }
  return n
}

const RANGES: { base: number; mask: number }[] = NOT_PUBLIC.map(([base, bits]) => {
  const mask = bits === 0 ? 0 : (0xffffffff << (32 - bits)) >>> 0
  return { base: (ipv4Number(base)! & mask) >>> 0, mask }
})

export function routableIp(ip: string): boolean {
  const n = ipv4Number(ip)
  if (n === null) return false
  return !RANGES.some((r) => ((n & r.mask) >>> 0) === r.base)
}

export function localnetByDefault(
  platform: OsKind,
  ifaces: NodeJS.Dict<NetworkInterfaceInfo[]>,
  where?: { container?: boolean; cloud?: boolean; wslNat?: boolean },
): boolean {
  if (platform === 'darwin') return true
  const w = where ?? { container: containerized(), cloud: cloudHosted(), wslNat: windowsNatNow() }
  if (w.container === true || w.cloud === true || w.wslNat === true) return false
  for (const list of Object.values(ifaces)) {
    for (const a of list ?? []) {
      const family = a.family as unknown
      const v4 = family === 'IPv4' || family === 4
      if (v4 && !a.internal && routableIp(a.address)) return false
    }
  }
  return true
}

const VIRTUAL_PREFIXES = [
  'docker', 'br-', 'virbr', 'veth', 'cni', 'flannel', 'cali', 'vboxnet', 'vmnet', 'lxc', 'lxd', 'podman', 'kube', 'tun', 'tap', 'wg', 'zt',
  'tailscale', 'utun',
]

export const virtualNic = (name: string): boolean => {
  const n = String(name).toLowerCase()
  return VIRTUAL_PREFIXES.some((p) => n.startsWith(p))
}

export function containerized(env: NodeJS.ProcessEnv = process.env, exists: (p: string) => boolean = realExists): boolean {
  if (env.HYPERNOVA_CONTAINER === '1') return true
  if (env.HYPERNOVA_CONTAINER === '0') return false
  return exists('/.dockerenv') || exists('/run/.containerenv')
}

const readDmi = (name: string): string => {
  try {
    return readFileSync(join('/sys/class/dmi/id', name), 'utf8').trim()
  } catch {
    return ''
  }
}

const CLOUD_HOSTS = [
  'amazon ec2', 'google', 'digitalocean', 'hetzner', 'vultr', 'openstack', 'oracle', 'alibaba', 'linode', 'akamai', 'scaleway', 'ovh',
  'upcloud', 'exoscale', 'tencent', 'huawei cloud',
]
const AZURE_ASSET_TAG = '7783-7084-3265-9085-8269-3286-77'

export function cloudHosted(read: (f: string) => string = readDmi): boolean {
  if (process.env.HYPERNOVA_CLOUD === '1') return true
  if (process.env.HYPERNOVA_CLOUD === '0') return false
  const safe = (f: string): string => {
    try {
      const v = read(f)
      return typeof v === 'string' ? v.trim() : ''
    } catch {
      return ''
    }
  }
  const text = [safe('sys_vendor'), safe('product_name'), safe('bios_vendor')].join('\n').toLowerCase()
  if (CLOUD_HOSTS.some((v) => text.includes(v))) return true
  return safe('chassis_asset_tag') === AZURE_ASSET_TAG
}

// ---------------------------------------------------------------------------------------------------------------
// WSL

export type LinuxOnWindows = { version: 1 | 2 }

const kernelBanner = (): string => {
  try {
    return readFileSync('/proc/version', 'utf8')
  } catch {
    return ''
  }
}

/** The kernel's release: the first word after a leading `Linux version `, else the whole text. */
const kernelRelease = (text: string): string => {
  const prefix = 'Linux version '
  if (!text.startsWith(prefix)) return text
  return text.slice(prefix.length).split(/\s+/)[0] ?? ''
}

export function linuxOnWindows(env: NodeJS.ProcessEnv = process.env, read: () => string = kernelBanner): LinuxOnWindows | null {
  if (env.HYPERNOVA_WSL === '0') return null
  let text = ''
  try {
    const t = read()
    text = typeof t === 'string' ? t : ''
  } catch {
    text = ''
  }
  const release = kernelRelease(text).toLowerCase()
  if (release.includes('microsoft')) {
    return release.includes('microsoft-standard') || release.includes('wsl2') ? { version: 2 } : { version: 1 }
  }
  if (env.HYPERNOVA_WSL === '1' || !!env.WSL_DISTRO_NAME || !!env.WSL_INTEROP) return { version: 2 }
  return null
}

export const underWindows = (env?: NodeJS.ProcessEnv, read?: () => string): boolean => linuxOnWindows(env, read) !== null

export const onDriveMount = (p: string): boolean => /^\/mnt\/[A-Za-z]\//.test(p)

const netModeQuery = (): string | null => {
  const tool = ['/usr/bin/wslinfo', '/bin/wslinfo'].find((p) => existsSync(p))
  if (!tool) return null
  try {
    return execFileSync(tool, ['--networking-mode'], { encoding: 'utf8', timeout: 3000, stdio: ['ignore', 'pipe', 'ignore'] })
  } catch {
    return null
  }
}

export function windowsNetMode(env: NodeJS.ProcessEnv = process.env, ask: () => string | null = netModeQuery): string | null {
  let text: string | null | undefined = env.HYPERNOVA_WSL_NETWORKING
  if (!text) {
    try {
      text = ask()
    } catch {
      text = null
    }
  }
  const t = (typeof text === 'string' ? text : '').trim().toLowerCase()
  return /^[a-z]+$/.test(t) ? t : null
}

export const natBehindWindows = (wsl: LinuxOnWindows | null, networking: string | null): boolean =>
  wsl !== null && wsl.version === 2 && networking !== 'mirrored' && networking !== 'bridged'

let facts: { wsl: LinuxOnWindows | null; networking: string | null } | null = null

export function windowsFacts(): { wsl: LinuxOnWindows | null; networking: string | null } {
  if (facts) return facts
  const wsl = process.platform === 'linux' || process.env.HYPERNOVA_WSL === '1' ? linuxOnWindows() : null
  const networking = wsl !== null ? windowsNetMode() : null
  facts = { wsl, networking }
  return facts
}

export const windowsNatNow = (): boolean => {
  const f = windowsFacts()
  return natBehindWindows(f.wsl, f.networking)
}

// ---------------------------------------------------------------------------------------------------------------
// Root

export function bypassRefusedForRoot(uid: number | undefined = process.getuid?.(), env: NodeJS.ProcessEnv = process.env): boolean {
  return uid === 0 && env.IS_SANDBOX !== '1'
}

// ---------------------------------------------------------------------------------------------------------------
// This machine (worked out once, at import)

export const THIS_OS: OsKind = osKindOf(process.platform)
export const ON_COMPUTER: boolean = THIS_OS === 'darwin'
export const MACHINE: string = machineWord(THIS_OS)
export const MISSING_HERE: Partial<Record<FeatureName, string>> = Object.freeze(missingOn(THIS_OS, THIS_OS === 'linux' && underWindows()))

/** Whether this machine has [f]; [f] may be the code's name (`battery`) or the apps' (`power`). */
export const has = (f: Capability | FeatureName): boolean => {
  const k = featureOf(f)
  return k === undefined || !Object.prototype.hasOwnProperty.call(MISSING_HERE, FEATURE_NAMES[k])
}

/** The refusal for an unavailable feature (code `feature_missing`); its extra field carries the apps' feature name, as `capability`. */
export function missingError(f: Capability | FeatureName): Error & { status: number; code: string; extra: Record<string, unknown> } {
  const k = featureOf(f) ?? (f as Capability)
  const name = FEATURE_NAMES[k] ?? f
  const message = MISSING_HERE[name] ?? LINUX_WHY_NOT[k]
  const err = new Error(message) as Error & { status: number; code: string; extra: Record<string, unknown> }
  err.status = 501
  err.code = 'feature_missing'
  err.extra = { capability: name }
  return err
}
