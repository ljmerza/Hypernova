import * as fs from 'node:fs'
import * as path from 'node:path'
import type { Machine } from './contract.ts'
import { lastLines } from './output.ts'

export const COMPILERS = ['make', 'g++', 'python3']

export function macHint(m: Pick<Machine, 'os'>): string {
  return m.os === 'darwin'
    ? '\nOn a Mac the terminal module comes prebuilt; building it needs Apple’s Command Line Tools: xcode-select --install, then hypernova setup.'
    : ''
}

export function compilersMissingText(missing: string[]): string {
  return `Building the terminal module needs ${missing.join(', ')}. Install them with:\n  sudo apt-get install -y build-essential python3\nthen run hypernova setup again.`
}

export function holdsDaemon(dir: string): boolean {
  try {
    const pkg = JSON.parse(fs.readFileSync(path.join(dir, 'package.json'), 'utf8'))
    return Boolean(pkg && pkg.name === 'hypernova-daemon' && fs.existsSync(path.join(dir, 'src', 'main.ts')))
  } catch {
    return false
  }
}

export function findDaemonIn(from: string): string | null {
  const abs = path.resolve(from)
  if (holdsDaemon(abs)) return abs
  const inner = path.join(abs, 'daemon')
  if (holdsDaemon(inner)) return inner
  return null
}

export function installOrigin(src: string, exists: (p: string) => boolean = fs.existsSync): 'package' | 'checkout' {
  if (exists(path.join(src, '.git')) || exists(path.join(src, '..', '.git'))) return 'checkout'
  return 'package'
}

export function integrationHome(m: Pick<Machine, 'daemonDir' | 'selfDaemonDir'>, exists: (p: string) => boolean = fs.existsSync): string | null {
  for (const d of [m.daemonDir, m.selfDaemonDir]) {
    if (exists(path.join(d, 'src', 'cli', 'integration.ts')) && exists(path.join(d, 'node_modules', 'ws'))) return d
  }
  return null
}

export function buildToolsMissing(m: Machine): string[] {
  if (m.os === 'darwin') return []
  return COMPILERS.filter((t) => m.tools.locate(t) === null)
}

const PTY_PROBE = [
  "const pty = require(require('path').join(process.cwd(), 'node_modules', 'node-pty'));",
  "const p = pty.spawn('/bin/sh', ['-c', 'exit 7'], {});",
  'p.onExit((e) => process.exit(e.exitCode === 7 ? 0 : 3));',
].join(' ')

export async function terminalModuleWorks(m: Machine, node: string, dir: string): Promise<{ ok: boolean; why: string }> {
  const r = await m.tools.exec(node, ['-e', PTY_PROBE], { cwd: dir, timeoutMs: 20000 })
  const errLines = lastLines(r.stderr, 3)
  const why = errLines.length ? errLines.join(' ') : (lastLines(r.stdout, 3).join(' ') || `exit ${r.code}`)
  return { ok: r.code === 0, why }
}

export async function cleanInstall(m: Machine, node: string, dir: string): Promise<void> {
  const beside = path.join(path.dirname(node), 'npm')
  const npm = fs.existsSync(beside) ? beside : m.tools.locate('npm')
  if (!npm) {
    throw new Error('npm isn’t installed next to Node.js. Install Node.js 24 from nodejs.org (the install script does), then run hypernova setup again.')
  }
  const env = { ...m.env, PATH: m.env.PATH ? `${path.dirname(node)}:${m.env.PATH}` : path.dirname(node) }
  const r = await m.tools.exec(npm, ['ci', '--omit=dev', '--no-audit', '--no-fund', '--loglevel=error'], { cwd: dir, env, timeoutMs: 20 * 60 * 1000 })
  if (r.code !== 0) {
    const errLines = r.stderr.split('\n').filter((l) => l.trim()).slice(-12)
    const lines = errLines.length ? errLines : r.stdout.split('\n').filter((l) => l.trim()).slice(-12)
    throw new Error(`npm ci failed in ${dir}:\n${lines.join('\n')}${macHint(m)}`)
  }
}

function copyFont(m: Machine, src: string): void {
  const candidates = [
    path.join(src, '..', 'Fonts', 'JetBrainsMono.ttf'),
    path.join(src, '..', 'android', 'app', 'src', 'main', 'res', 'font', 'jetbrains_mono.ttf'),
  ]
  const found = candidates.find((c) => fs.existsSync(c))
  if (!found) return
  const target = path.join(m.programDir, 'Fonts', 'JetBrainsMono.ttf')
  if (path.resolve(found) === path.resolve(target)) return
  try {
    if (fs.existsSync(target) && fs.realpathSync(found) === fs.realpathSync(target)) return
  } catch { /* copy anyway */ }
  fs.mkdirSync(path.dirname(target), { recursive: true })
  fs.copyFileSync(found, target)
}

function sameDir(a: string, b: string): boolean {
  if (path.resolve(a) === path.resolve(b)) return true
  try { return fs.realpathSync(a) === fs.realpathSync(b) } catch { return false }
}

function filesEqual(a: string, b: string): boolean {
  try { return fs.readFileSync(a).equals(fs.readFileSync(b)) } catch { return false }
}

const BUILDING = 'Installing the daemon’s packages and building its terminal module (a minute or two)…'

export async function placeDaemonFiles(m: Machine, nodePath: string, from: string, say: (s: string) => void = () => {}): Promise<{ copied: boolean; built: boolean }> {
  const src = findDaemonIn(from)
  if (!src) throw new Error(`${from} doesn’t hold Hypernova’s daemon (no daemon/package.json there).`)
  fs.mkdirSync(m.programDir, { recursive: true, mode: 0o700 })
  copyFont(m, src)

  if (sameDir(src, m.daemonDir)) {
    if ((await terminalModuleWorks(m, nodePath, m.daemonDir)).ok) return { copied: false, built: false }
    const missing = buildToolsMissing(m)
    if (missing.length) throw new Error(compilersMissingText(missing))
    say(BUILDING)
    await cleanInstall(m, nodePath, m.daemonDir)
    const check = await terminalModuleWorks(m, nodePath, m.daemonDir)
    if (!check.ok) throw new Error(`The terminal module (node-pty) doesn’t work after building: ${check.why}${macHint(m)}`)
    return { copied: false, built: true }
  }

  const fresh = path.join(m.programDir, 'daemon.new')
  const old = path.join(m.programDir, 'daemon.old')
  fs.rmSync(fresh, { recursive: true, force: true })
  fs.mkdirSync(fresh, { recursive: true, mode: 0o700 })
  if (fs.existsSync(path.join(src, 'src'))) fs.cpSync(path.join(src, 'src'), path.join(fresh, 'src'), { recursive: true })
  for (const f of ['package.json', 'package-lock.json']) {
    if (fs.existsSync(path.join(src, f))) fs.copyFileSync(path.join(src, f), path.join(fresh, f))
  }
  let version = ''
  try {
    const v = JSON.parse(fs.readFileSync(path.join(src, 'package.json'), 'utf8')).version
    if (typeof v === 'string') version = v
  } catch { /* "" */ }
  const record = { source: installOrigin(src), version, at: Date.now() }
  fs.writeFileSync(path.join(fresh, 'install.json'), JSON.stringify(record) + '\n', { mode: 0o600 })

  let built = false
  const reuse = filesEqual(path.join(fresh, 'package-lock.json'), path.join(m.daemonDir, 'package-lock.json'))
    && fs.existsSync(path.join(m.daemonDir, 'node_modules'))
    && (await terminalModuleWorks(m, nodePath, m.daemonDir)).ok
  if (reuse) {
    fs.cpSync(path.join(m.daemonDir, 'node_modules'), path.join(fresh, 'node_modules'), { recursive: true, verbatimSymlinks: true })
  } else {
    const missing = buildToolsMissing(m)
    if (missing.length) {
      fs.rmSync(fresh, { recursive: true, force: true })
      throw new Error(compilersMissingText(missing))
    }
    say(BUILDING)
    try {
      await cleanInstall(m, nodePath, fresh)
    } catch (e) {
      fs.rmSync(fresh, { recursive: true, force: true })
      throw e
    }
    built = true
  }

  const check = await terminalModuleWorks(m, nodePath, fresh)
  if (!check.ok) {
    fs.rmSync(fresh, { recursive: true, force: true })
    throw new Error(`The terminal module (node-pty) doesn’t work after building: ${check.why}${macHint(m)}`)
  }

  fs.rmSync(old, { recursive: true, force: true })
  if (fs.existsSync(m.daemonDir)) fs.renameSync(m.daemonDir, old)
  fs.renameSync(fresh, m.daemonDir)
  fs.rmSync(old, { recursive: true, force: true })
  return { copied: true, built }
}
