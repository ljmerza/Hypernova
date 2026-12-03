import * as fs from 'node:fs'
import * as path from 'node:path'
import type { CliHost, ExecResult, LingerResult, Machine, ServiceFacts } from './contract.ts'
import { sleep, timing } from './timing.ts'

export const SERVICE_NAME = 'hypernova.service'

export const CARRIED_VARS: readonly string[] = [
  'HYPERNOVA_SUPPORT', 'HYPERNOVA_LOGS', 'HYPERNOVA_API_PORT', 'HYPERNOVA_LOCAL_PORT', 'HYPERNOVA_LAN_PORT',
  'HYPERNOVA_APP', 'HYPERNOVA_NODE_ROOT', 'HYPERNOVA_NODE_PATH', 'HYPERNOVA_LAUNCHER',
]

export const COMMAND_MARKER = '# Hypernova\'s command (written by `hypernova setup`'

function carried(env: NodeJS.ProcessEnv): [string, string][] {
  const out: [string, string][] = []
  for (const name of CARRIED_VARS) {
    const v = env[name]
    if (v !== undefined && v !== '') out.push([name, v])
  }
  return out
}

function systemdQuoted(s: string): string {
  return '"' + s.replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/%/g, '%%') + '"'
}

function shellQuoted(s: string): string {
  return "'" + s.replace(/'/g, "'\\''") + "'"
}

export function servicePathValue(m: Pick<Machine, 'home'>, nodePath: string): string {
  const dirs = [path.dirname(nodePath), path.join(m.home, '.local', 'bin'), '/usr/local/sbin', '/usr/local/bin', '/usr/sbin', '/usr/bin', '/sbin', '/bin']
  return [...new Set(dirs)].join(':')
}

export function serviceUnitText(m: Pick<Machine, 'home' | 'daemonDir' | 'env'>, nodePath: string): string {
  const lines = [
    '# Written by `hypernova setup`; `hypernova uninstall` removes it.',
    '[Unit]',
    'Description=Hypernova, a control room for Claude Code',
    'After=network-online.target',
    'Wants=network-online.target',
    '',
    '[Service]',
    'Type=simple',
    `ExecStart=${systemdQuoted(nodePath)} --disable-warning=ExperimentalWarning ${systemdQuoted(path.join(m.daemonDir, 'src', 'main.ts'))}`,
    `WorkingDirectory=${m.daemonDir.replace(/%/g, '%%')}`,
    `Environment=${systemdQuoted(`PATH=${servicePathValue(m, nodePath)}`)}`,
    `Environment=${systemdQuoted('LANG=C.UTF-8')}`,
    ...carried(m.env).map(([k, v]) => `Environment=${systemdQuoted(`${k}=${v}`)}`),
    'Restart=on-failure',
    'RestartSec=5',
    '# Stopping or restarting ends the daemon alone: the holders of the shared terminals keep running.',
    'KillMode=process',
    '# The daemon keeps its own log.',
    'StandardOutput=null',
    '',
    '[Install]',
    'WantedBy=default.target',
  ]
  return lines.join('\n') + '\n'
}

export function commandFileText(m: Pick<Machine, 'daemonDir' | 'env'>, nodePath: string): string {
  const lines = [
    '#!/bin/sh',
    "# Hypernova's command (written by `hypernova setup`; `hypernova uninstall` removes it).",
    ...carried(m.env).map(([k, v]) => `export ${k}=${shellQuoted(v)}`),
    `N=${shellQuoted(nodePath)}`,
    `C=${shellQuoted(path.join(m.daemonDir, 'src', 'cli', 'hypernova.ts'))}`,
    'if [ ! -x "$N" ] || [ ! -f "$C" ]; then',
    '  echo "hypernova: its files are gone. Install it again: curl -fsSL https://ljmerza.github.io/Hypernova/get.sh | bash" >&2',
    '  exit 1',
    'fi',
    'exec "$N" --disable-warning=ExperimentalWarning "$C" "$@"',
  ]
  return lines.join('\n') + '\n'
}

export function isOurCommandFile(p: string): boolean {
  try {
    return fs.readFileSync(p, 'utf8').includes(COMMAND_MARKER)
  } catch {
    return false
  }
}

export function writeCommandFile(m: Machine, nodePath: string): void {
  fs.mkdirSync(path.dirname(m.commandFile), { recursive: true })
  fs.writeFileSync(m.commandFile, commandFileText(m, nodePath), { mode: 0o755 })
  fs.chmodSync(m.commandFile, 0o755)
}

export function userManagerEnv(m: Pick<Machine, 'env' | 'uid'>, exists: (p: string) => boolean = fs.existsSync): NodeJS.ProcessEnv {
  const env: NodeJS.ProcessEnv = { ...m.env }
  const userRun = `/run/user/${m.uid}`
  if (!env.XDG_RUNTIME_DIR && exists(userRun)) env.XDG_RUNTIME_DIR = userRun
  if (!env.DBUS_SESSION_BUS_ADDRESS) {
    const runtime = env.XDG_RUNTIME_DIR || userRun
    if (exists(`${runtime}/bus`)) env.DBUS_SESSION_BUS_ADDRESS = `unix:path=${runtime}/bus`
  }
  return env
}

function serviceCtl(m: Machine, ...args: string[]): Promise<ExecResult> {
  return m.tools.exec('systemctl', ['--user', ...args], { env: userManagerEnv(m), timeoutMs: 30000 })
}

function topLine(s: string): string {
  return s.split('\n').map((l) => l.trim()).find((l) => l.length > 0) ?? ''
}

export async function userManagerAnswers(m: Machine): Promise<{ ok: boolean; why: string }> {
  if (m.tools.locate('systemctl') === null) return { ok: false, why: 'This system has no systemd (a container?).' }
  const r = await serviceCtl(m, 'show-environment')
  if (r.code === 0) return { ok: true, why: '' }
  return { ok: false, why: topLine(r.stderr) || topLine(r.stdout) || 'systemctl --user didn’t answer.' }
}

export async function lingerIsOn(m: Machine): Promise<boolean | null> {
  if (m.tools.locate('loginctl') === null) return null
  const r = await m.tools.exec('loginctl', ['show-user', m.account, '--property=Linger', '--value'], { timeoutMs: 10000 })
  if (r.code !== 0) return null
  return r.stdout.trim() === 'yes'
}

export async function turnOnLingering(m: Machine, _host?: CliHost): Promise<LingerResult> {
  if (m.tools.locate('loginctl') === null) return 'no-loginctl'
  if ((await lingerIsOn(m)) === true) return 'already-on'
  const r = await m.tools.exec('loginctl', ['enable-linger', m.account], { timeoutMs: 15000 })
  if (r.code === 0) return 'turned-on'
  if (m.tools.locate('sudo') !== null) {
    const s = await m.tools.exec('sudo', ['-n', 'loginctl', 'enable-linger', m.account], { timeoutMs: 15000 })
    if (s.code === 0) return 'turned-on'
  }
  return 'needs-admin'
}

export async function userManagerReady(m: Machine, host: CliHost, waitMs = 15000): Promise<{ ok: boolean; why: string; linger: LingerResult }> {
  let answer = await userManagerAnswers(m)
  if (!answer.ok && m.tools.locate('systemctl') === null) return { ...answer, linger: 'no-loginctl' }
  const linger = await turnOnLingering(m, host)
  if (!answer.ok && (linger === 'turned-on' || linger === 'already-on')) {
    const deadline = Date.now() + waitMs
    while (!answer.ok && Date.now() < deadline) {
      await sleep(Math.min(timing.managerPollMs, Math.max(0, deadline - Date.now())))
      answer = await userManagerAnswers(m)
    }
  }
  return { ...answer, linger }
}

function words(r: ExecResult): string {
  return r.stderr.trim() || r.stdout.trim() || `exit ${r.code}`
}

export async function installUserService(m: Machine, nodePath: string): Promise<void> {
  fs.mkdirSync(m.serviceDir, { recursive: true })
  fs.writeFileSync(m.serviceFile, serviceUnitText(m, nodePath), { mode: 0o644 })
  fs.chmodSync(m.serviceFile, 0o644)
  for (const args of [['daemon-reload'], ['enable', SERVICE_NAME], ['restart', SERVICE_NAME]]) {
    const r = await serviceCtl(m, ...args)
    if (r.code !== 0) throw new Error(`systemctl --user ${args.join(' ')}: ${words(r)}`)
  }
}

export async function removeUserService(m: Machine): Promise<string[]> {
  const notes: string[] = []
  const answers = (await userManagerAnswers(m)).ok
  if (answers) {
    const r = await serviceCtl(m, 'disable', '--now', SERVICE_NAME)
    if (r.code !== 0 && fs.existsSync(m.serviceFile)) {
      notes.push(`systemctl --user disable --now ${SERVICE_NAME}: ${r.stderr.trim() || r.stdout.trim()}`)
    }
  }
  fs.rmSync(m.serviceFile, { force: true })
  if (answers) await serviceCtl(m, 'daemon-reload')
  return notes
}

export async function userServiceFacts(m: Machine): Promise<ServiceFacts> {
  const installed = fs.existsSync(m.serviceFile)
  if (!(await userManagerAnswers(m)).ok) return { installed, enabled: false, active: false, pid: null }
  const enabled = (await serviceCtl(m, 'is-enabled', SERVICE_NAME)).stdout.trim() === 'enabled'
  const active = (await serviceCtl(m, 'is-active', SERVICE_NAME)).stdout.trim() === 'active'
  const pidText = (await serviceCtl(m, 'show', SERVICE_NAME, '--property=MainPID', '--value')).stdout.trim()
  const n = /^\d+$/.test(pidText) ? Number(pidText) : 0
  return { installed, enabled, active, pid: n > 0 ? n : null }
}
