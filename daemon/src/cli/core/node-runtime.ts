import * as fs from 'node:fs'
import * as path from 'node:path'
import { createHash } from 'node:crypto'
import type { Machine, Os } from './contract.ts'

export const NODE_LINE = 24
export const NODE_SECURITY_FLOORS: Record<number, string> = { 24: 'v24.22.1', 26: 'v26.12.1' }
export const NODE_FLOOR_WORDS = '24.22.1'

function versionNumbers(v: string): [number, number, number] | null {
  const m = /^v?(\d+)(?:\.(\d+))?(?:\.(\d+))?/.exec(v.trim())
  if (!m) return null
  return [Number(m[1]), Number(m[2] ?? 0), Number(m[3] ?? 0)]
}

function compareVersions(a: [number, number, number], b: [number, number, number]): number {
  for (let i = 0; i < 3; i++) if (a[i] !== b[i]) return a[i] - b[i]
  return 0
}

export function nodeLineOf(version: string): number {
  if (typeof version !== 'string') return 0
  const m = /^v?(\d+)(?:\.|$)/.exec(version.trim())
  return m ? Number(m[1]) : 0
}

export function nodeServiceable(version: string): boolean {
  const nums = typeof version === 'string' ? versionNumbers(version) : null
  if (!nums) return false
  const major = nums[0]
  if (major < 24 || major === 25) return false
  const floor = NODE_SECURITY_FLOORS[major]
  if (floor === undefined) return true
  const f = versionNumbers(floor)!
  return compareVersions(nums, f) >= 0
}

export function nodeCpuWord(cpu: string): string | null {
  if (cpu === 'x64') return 'x64'
  if (cpu === 'arm64') return 'arm64'
  return null
}

export function chooseNodeRelease(
  index: unknown, cpu: string, major = NODE_LINE, dist = 'https://nodejs.org/dist', os: Os = 'linux',
): { version: string; file: string; url: string } | null {
  if (!Array.isArray(index)) return null
  const word = nodeCpuWord(cpu)
  if (!word) return null
  const wanted = os === 'darwin' ? `osx-${word}-tar` : `linux-${word}`
  const found: { version: string; nums: [number, number, number] }[] = []
  for (const r of index) {
    if (!r || typeof r !== 'object') continue
    const version = (r as { version?: unknown }).version
    const files = (r as { files?: unknown }).files
    if (typeof version !== 'string') continue
    if (nodeLineOf(version) !== major) continue
    if (!nodeServiceable(version)) continue
    if (!Array.isArray(files) || !files.includes(wanted)) continue
    const nums = versionNumbers(version)
    if (!nums) continue
    found.push({ version, nums })
  }
  if (found.length === 0) return null
  found.sort((a, b) => compareVersions(b.nums, a.nums))
  const version = found[0].version
  const file = `node-${version}-${os === 'darwin' ? 'darwin' : 'linux'}-${word}.tar.gz`
  return { version, file, url: `${dist}/${version}/${file}` }
}

export function checksumIn(sums: string, file: string): string | null {
  for (const raw of sums.split('\n')) {
    const parts = raw.trim().split(/\s+/)
    if (parts.length < 2) continue
    const [sum, name] = parts
    if (name === file && /^[0-9a-fA-F]{64}$/.test(sum)) return sum.toLowerCase()
  }
  return null
}

export function recordedNodePath(m: Pick<Machine, 'nodeRecord'>): string | null {
  try {
    const p = fs.readFileSync(m.nodeRecord, 'utf8').trim()
    if (p && fs.existsSync(p)) return p
  } catch { /* none */ }
  return null
}

export function recordNodePath(m: Pick<Machine, 'stateDir' | 'nodeRecord'>, node: string): void {
  fs.mkdirSync(m.stateDir, { recursive: true, mode: 0o700 })
  fs.mkdirSync(path.dirname(m.nodeRecord), { recursive: true, mode: 0o700 })
  fs.writeFileSync(m.nodeRecord, node + '\n', { mode: 0o600 })
}

export async function nodeVersionOf(m: Machine, node: string): Promise<string | null> {
  const r = await m.tools.exec(node, ['--version'], { timeoutMs: 10000 })
  if (r.code !== 0) return null
  const v = r.stdout.trim()
  return v || null
}

async function getOrThrow(url: string, timeoutMs: number): Promise<Response> {
  const res = await fetch(url, { signal: AbortSignal.timeout(timeoutMs) })
  if (!res.ok) {
    const u = new URL(url)
    const last = u.pathname.split('/').filter(Boolean).pop() ?? u.pathname
    await res.body?.cancel().catch(() => {})
    throw new AnsweredError(`${u.host} answered ${res.status} for ${last}.`)
  }
  return res
}

class AnsweredError extends Error {}

export async function fetchNode(m: Machine, say: (s: string) => void = () => {}): Promise<string> {
  const dist = (m.env.HYPERNOVA_NODE_DIST || 'https://nodejs.org/dist').replace(/\/$/, '')
  const distHost = new URL(dist).host
  let index: unknown
  try {
    const res = await getOrThrow(`${dist}/index.json`, 30000)
    index = JSON.parse(await res.text())
  } catch (e) {
    if (e instanceof AnsweredError) throw new Error(e.message)
    throw new Error(`Couldn’t read Node.js’s release list (${(e as Error).message}). Check this server’s internet connection.`)
  }
  const release = chooseNodeRelease(index, m.cpu, NODE_LINE, dist, m.os)
  if (!release) throw new Error(`nodejs.org has no Node.js ${NODE_LINE} for ${m.os === 'darwin' ? 'macOS' : 'Linux'} on ${m.cpu}.`)

  const sumsRes = await getOrThrow(`${dist}/${release.version}/SHASUMS256.txt`, 30000)
  const expected = checksumIn(await sumsRes.text(), release.file)
  if (!expected) throw new Error(`nodejs.org’s checksum list has no entry for ${release.file}.`)

  say(`Downloading Node.js ${release.version} from ${distHost}…`)
  const tarRes = await getOrThrow(release.url, 10 * 60 * 1000)
  const data = Buffer.from(await tarRes.arrayBuffer())
  const actual = createHash('sha256').update(data).digest('hex')
  if (actual !== expected) {
    throw new Error('The Node.js download didn’t match nodejs.org’s checksum, so Hypernova threw it away. Try again; if it keeps happening, something on the network is changing downloads.')
  }

  fs.mkdirSync(m.nodesDir, { recursive: true, mode: 0o700 })
  const staging = path.join(m.nodesDir, `.staging-${process.pid}`)
  const tarball = path.join(m.nodesDir, `.${release.file}.${process.pid}`)
  const final = path.join(m.nodesDir, release.version)
  try {
    fs.rmSync(staging, { recursive: true, force: true })
    fs.mkdirSync(staging, { recursive: true, mode: 0o700 })
    fs.writeFileSync(tarball, data, { mode: 0o600 })
    const r = await m.tools.exec('tar', ['-xzf', tarball, '-C', staging, '--strip-components=1', '--no-same-owner'], { timeoutMs: 5 * 60 * 1000 })
    if (r.code !== 0) {
      throw new Error(`Couldn’t unpack Node.js: ${r.stderr.trim() || `tar exited ${r.code}`}`)
    }
    fs.rmSync(tarball, { force: true })
    fs.rmSync(final, { recursive: true, force: true })
    fs.renameSync(staging, final)
  } finally {
    fs.rmSync(staging, { recursive: true, force: true })
    fs.rmSync(tarball, { force: true })
  }
  return path.join(final, 'bin', 'node')
}

export async function settleNode(m: Machine, say: (s: string) => void = () => {}): Promise<{ node: string; version: string; downloaded: boolean }> {
  for (const candidate of [recordedNodePath(m), process.execPath]) {
    if (!candidate || !fs.existsSync(candidate)) continue
    const version = await nodeVersionOf(m, candidate)
    if (!version || !nodeServiceable(version)) continue
    recordNodePath(m, candidate)
    return { node: candidate, version, downloaded: false }
  }
  const node = await fetchNode(m, say)
  const version = (await nodeVersionOf(m, node)) ?? '?'
  recordNodePath(m, node)
  return { node, version, downloaded: true }
}
