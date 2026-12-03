import * as fs from 'node:fs'
import * as path from 'node:path'
import type { ClaudeLogin, CliHost, IntegrationState, Machine } from './contract.ts'
import { daemonCall, daemonHealth } from './daemon-client.ts'
import { recordedNodePath } from './node-runtime.ts'
import { integrationHome } from './program.ts'
import { lastLines } from './output.ts'

export function locateClaude(m: Machine, host: CliHost): string | null {
  let found: string | null = null
  const given = m.env.CLAUDE_BIN
  if (given && fs.existsSync(given)) found = given
  if (!found) found = host.claudeLocations(m.os, m.home).find((p) => fs.existsSync(p)) ?? null
  if (!found) found = m.tools.locate('claude')
  if (found && m.wsl && host.isWindowsPath(found)) return null
  return found
}

export async function readClaudeVersion(m: Machine, bin: string): Promise<string | null> {
  const r = await m.tools.exec(bin, ['--version'], { timeoutMs: 15000 })
  if (r.code !== 0) return null
  const word = r.stdout.trim().split(/\s+/)[0]
  return word || null
}

export async function readClaudeLogin(m: Machine, bin: string): Promise<ClaudeLogin | null> {
  const r = await m.tools.exec(bin, ['auth', 'status', '--json'], { timeoutMs: 15000 })
  let parsed: unknown
  try { parsed = JSON.parse(r.stdout) } catch { return null }
  if (!parsed || typeof parsed !== 'object') return null
  const o = parsed as { loggedIn?: unknown; subscriptionType?: unknown }
  if (typeof o.loggedIn !== 'boolean') return null
  return { loggedIn: o.loggedIn, plan: typeof o.subscriptionType === 'string' ? o.subscriptionType : null }
}

export async function fetchClaude(m: Machine, host: CliHost): Promise<string> {
  const bash = m.tools.locate('bash') ?? '/bin/bash'
  let args: string[]
  const installer = m.env.HYPERNOVA_CLAUDE_INSTALLER
  if (installer) {
    args = [installer]
  } else {
    if (m.tools.locate('curl') === null) throw new Error('Installing Claude Code needs curl: sudo apt-get install -y curl')
    args = ['-c', 'set -o pipefail; curl -fsSL https://claude.ai/install.sh | bash']
  }
  const r = await m.tools.exec(bash, args, { inheritTerminal: true, timeoutMs: 15 * 60 * 1000 })
  if (r.code !== 0) {
    throw new Error(`Claude Code’s installer stopped (exit ${r.code}). Run it yourself to see why: curl -fsSL https://claude.ai/install.sh | bash`)
  }
  const found = locateClaude(m, host)
  if (!found) throw new Error('Claude Code’s installer finished, but there’s no claude in ~/.local/bin.')
  return found
}

export function claudeAgentsDefault(m: Pick<Machine, 'stateDir'>): 'set' | 'kept' {
  const file = path.join(m.stateDir, 'settings.json')
  let settings: Record<string, unknown> = {}
  if (fs.existsSync(file)) {
    let parsed: unknown
    try { parsed = JSON.parse(fs.readFileSync(file, 'utf8')) } catch { return 'kept' }
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return 'kept'
    settings = parsed as Record<string, unknown>
    if (typeof settings.claudeAgents === 'boolean') return 'kept'
  }
  fs.mkdirSync(m.stateDir, { recursive: true, mode: 0o700 })
  const tmp = `${file}.${process.pid}.tmp`
  fs.writeFileSync(tmp, JSON.stringify({ ...settings, claudeAgents: true }, null, 2) + '\n', { mode: 0o600 })
  fs.chmodSync(tmp, 0o600)
  fs.renameSync(tmp, file)
  return 'set'
}

export async function applyIntegration(m: Machine, on: boolean): Promise<IntegrationState> {
  const word = on ? 'install' : 'uninstall'
  if (await daemonHealth(m.localPort, 2000)) {
    return await daemonCall(m, 'POST', `/local/integration/${word}`)
  }
  const dir = integrationHome(m)
  if (!dir) throw new Error('The daemon isn’t installed, so nothing knows its hooks. Run hypernova setup first.')
  const node = recordedNodePath(m) ?? process.execPath
  const r = await m.tools.exec(node, ['--disable-warning=ExperimentalWarning', path.join(dir, 'src', 'cli', 'integration.ts'), word], { cwd: dir, timeoutMs: 60000 })
  if (r.code !== 0) {
    const errLines = lastLines(r.stderr, 3)
    const words = errLines.length ? errLines.join(' ') : lastLines(r.stdout, 3).join(' ')
    throw new Error(words || `exit ${r.code}`)
  }
  const last = r.stdout.split('\n').map((l) => l.trim()).filter(Boolean).pop() ?? ''
  try {
    const parsed = JSON.parse(last)
    if (parsed && typeof parsed === 'object') return parsed as IntegrationState
  } catch { /* below */ }
  throw new Error(`The integration step said something unexpected: ${r.stdout.trim().slice(0, 200)}`)
}
