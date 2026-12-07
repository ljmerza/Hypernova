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

/** The system's own state folders, before any HYPERNOVA_* override. XDG variables count on Linux only. */
const systemStateDirs = (platform: OsKind, env: NodeJS.ProcessEnv, home: string): StateDirs => {
  if (platform === 'darwin') {
    const library = join(home, 'Library')
    return { support: join(library, 'Application Support', 'Hypernova'), logs: join(library, 'Logs', 'Hypernova') }
  }
  const data = xdg(env, 'XDG_DATA_HOME', join(home, '.local', 'share'))
  const state = xdg(env, 'XDG_STATE_HOME', join(home, '.local', 'state'))
  return { support: join(data, 'hypernova'), logs: join(state, 'hypernova', 'logs') }
}

export function places(platform: OsKind, env: NodeJS.ProcessEnv, home: string): StateDirs {
  const own = systemStateDirs(platform, env, home)
  // A variable that is present wins, whatever its value (even empty) and whatever XDG says.
  return {
    support: env.HYPERNOVA_SUPPORT ?? own.support,
    logs: env.HYPERNOVA_LOGS ?? own.logs,
  }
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
  battery: 'Battery level is shown only when the server is a Mac.',
  openWindow: "There's no display on this server to open a window on. Use hn attach in a terminal instead, over SSH for example.",
})

export const WSL_WHY_NOT: Partial<Record<Capability, string>> = Object.freeze({
  openWindow: 'Only a Mac server can open a window. On Windows, use hn attach in a WSL terminal instead.',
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

/** Where the other package managers put global commands, under home, in the order they're tried. */
const MANAGER_BIN_DIRS: string[][] = [
  ['.volta', 'bin'],
  ['.npm-global', 'bin'],
  ['.bun', 'bin'],
  ['Library', 'pnpm'],
  ['.local', 'share', 'pnpm'],
]

/** A version part as a number: digits only, else 0 (so `x`, `` and `1rc` are all 0). */
const versionNumber = (part: string | undefined): number => {
  if (part === undefined || !/^\d+$/.test(part)) return 0
  const n = Number(part)
  return Number.isFinite(n) ? n : 0
}

/** Major, minor, patch of an nvm folder name like `v24.22.0`. */
const nodeVersion = (entry: string): [number, number, number] => {
  const [major, minor, patch] = entry.slice(1).split('.')
  return [versionNumber(major), versionNumber(minor), versionNumber(patch)]
}

/** The listing of [dir], or nothing when it can't be listed. */
const listOrNothing = (readdir: (p: string) => string[], dir: string): string[] => {
  try {
    return readdir(dir)
  } catch {
    return []
  }
}

export function npmBinDirs(home: string, readdir: (p: string) => string[] = realReaddir): string[] {
  const nvmRoot = join(home, '.nvm', 'versions', 'node')
  const installed = listOrNothing(readdir, nvmRoot)
    .filter((entry) => typeof entry === 'string' && entry.startsWith('v'))
    .map((entry) => ({ entry, version: nodeVersion(entry) }))
  // Newest first; Array.prototype.sort is stable, so equal versions keep the listing's order.
  installed.sort((a, b) => b.version[0] - a.version[0] || b.version[1] - a.version[1] || b.version[2] - a.version[2])
  const nvmBins = installed.map(({ entry }) => join(nvmRoot, entry, 'bin'))
  return [...nvmBins, ...MANAGER_BIN_DIRS.map((parts) => join(home, ...parts))]
}

/** Only builds paths: nothing here ever runs what it names. */
export function claudeSpots(platform: OsKind, home: string, readdir?: (p: string) => string[]): string[] {
  const own =
    platform === 'darwin'
      ? [join(home, '.local', 'bin', 'claude'), '/opt/homebrew/bin/claude', '/usr/local/bin/claude']
      : [join(home, '.local', 'bin', 'claude'), '/usr/local/bin/claude', '/usr/bin/claude']
  return [...own, ...npmBinDirs(home, readdir).map((d) => join(d, 'claude'))]
}

export const userShell = (platform: OsKind, exists: (p: string) => boolean = realExists): string => {
  if (platform === 'darwin') return '/bin/zsh'
  // Linux: bash when the machine has it, else the POSIX shell every Linux has.
  return exists('/bin/bash') ? '/bin/bash' : '/bin/sh'
}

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

/** Facts about where this machine runs that keep the listener off; a missing one counts as false. */
type Surroundings = { container?: boolean; cloud?: boolean; wslNat?: boolean }

/** This process's own surroundings, asked only when the caller gave none. */
const surroundingsHere = (): Surroundings => ({ container: containerized(), cloud: cloudHosted(), wslNat: windowsNatNow() })

/** An address Node reports as IPv4 (older Node gave the family as the number 4). */
const isIPv4 = (a: NetworkInterfaceInfo): boolean => {
  const family: unknown = a.family
  return family === 'IPv4' || family === 4
}

export function localnetByDefault(platform: OsKind, ifaces: NodeJS.Dict<NetworkInterfaceInfo[]>, where?: Surroundings): boolean {
  if (platform === 'darwin') return true
  const { container, cloud, wslNat } = where ?? surroundingsHere()
  if (container === true || cloud === true || wslNat === true) return false
  const addresses = Object.values(ifaces).flatMap((list) => list ?? [])
  const facesInternet = addresses.some((a) => isIPv4(a) && !a.internal && routableIp(a.address))
  return !facesInternet
}

const VIRTUAL_PREFIXES = [
  'docker', 'br-', 'virbr', 'veth', 'cni', 'flannel', 'cali', 'vboxnet', 'vmnet', 'lxc', 'lxd', 'podman', 'kube', 'tun', 'tap', 'wg', 'zt',
  'tailscale', 'utun',
]

export const virtualNic = (name: string): boolean => {
  const n = String(name).toLowerCase()
  return VIRTUAL_PREFIXES.some((p) => n.startsWith(p))
}

/** Files a container runtime leaves at the root: Docker's, then Podman's. */
const CONTAINER_MARKERS = ['/.dockerenv', '/run/.containerenv']

export function containerized(env: NodeJS.ProcessEnv = process.env, exists: (p: string) => boolean = realExists): boolean {
  switch (env.HYPERNOVA_CONTAINER) {
    case '1':
      return true
    case '0':
      return false
    default:
      return CONTAINER_MARKERS.some((marker) => exists(marker))
  }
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

/** The DMI fields that name the machine's maker. */
const IDENTITY_FIELDS = ['sys_vendor', 'product_name', 'bios_vendor']

export function cloudHosted(read: (f: string) => string = readDmi): boolean {
  const told = process.env.HYPERNOVA_CLOUD
  if (told === '1' || told === '0') return told === '1'
  // A reader that throws or gives something other than text counts as an unreadable field.
  const field = (name: string): string => {
    let value: unknown
    try {
      value = read(name)
    } catch {
      return ''
    }
    return typeof value === 'string' ? value.trim() : ''
  }
  // One line per field, so a word can't be made from the end of one field and the start of the next.
  const identity = IDENTITY_FIELDS.map(field).join('\n').toLowerCase()
  return CLOUD_HOSTS.some((host) => identity.includes(host)) || field('chassis_asset_tag') === AZURE_ASSET_TAG
}

// ---------------------------------------------------------------------------------------------------------------
// WSL

export type LinuxOnWindows = { version: 1 | 2 }

/** The kernel's version text (`/proc/version`), or '' when this machine has none or it can't be read. */
function kernelBanner(): string {
  let text = ''
  try {
    text = readFileSync('/proc/version', 'utf8')
  } catch {
    // Not Linux, or no /proc: nothing to go on.
  }
  return text
}

/** The kernel's release: the first word after a leading `Linux version `, else the whole text. */
const kernelRelease = (text: string): string => {
  const prefix = 'Linux version '
  if (!text.startsWith(prefix)) return text
  return text.slice(prefix.length).split(/\s+/)[0] ?? ''
}

export function linuxOnWindows(env: NodeJS.ProcessEnv = process.env, read: () => string = kernelBanner): LinuxOnWindows | null {
  if (env.HYPERNOVA_WSL === '0') return null
  let banner: unknown
  try {
    banner = read()
  } catch {
    banner = ''
  }
  // Only the release counts: a builder's host name elsewhere on the line says nothing.
  const release = kernelRelease(typeof banner === 'string' ? banner : '').toLowerCase()
  if (release.includes('microsoft')) {
    const second = release.includes('microsoft-standard') || release.includes('wsl2')
    return { version: second ? 2 : 1 }
  }
  const saidSo = env.HYPERNOVA_WSL === '1' || Boolean(env.WSL_DISTRO_NAME) || Boolean(env.WSL_INTEROP)
  return saidSo ? { version: 2 } : null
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
  if (uid !== 0) return false
  // Claude Code refuses to skip its permission prompts as root, unless it's told it runs in a sandbox.
  const sandboxed = env.IS_SANDBOX === '1'
  return !sandboxed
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
