// Shared stand-ins for the end-to-end command tests.
import * as fs from 'node:fs'
import * as path from 'node:path'
import type { TestContext } from 'node:test'
import { timing } from '../../src/cli/core/timing.ts'
import { type Answerer, type StandInDaemon, type TestBox, combine, closedPort, makeDaemonSource, makeHome, startDaemon, systemdAnswers, testMachine } from './helpers.ts'

export const BUILD_TOOLS = ['make', 'g++', 'python3', 'npm']

export type Kit = TestBox & { d: StandInDaemon | null; repo: string; text(): string }

export type KitOptions = {
  daemon?: boolean
  status?: any
  claude?: 'present' | 'absent' | 'installs'
  claudeVersion?: string | null
  login?: { loggedIn: boolean; subscriptionType?: string } | null
  systemd?: Parameters<typeof systemdAnswers>[0] | 'none'
  locate?: string[]
  os?: 'linux' | 'darwin'
  env?: NodeJS.ProcessEnv
  extra?: Answerer
  macOver?: NonNullable<Parameters<typeof testMachine>[1]>['macOver']
  hostOver?: NonNullable<Parameters<typeof testMachine>[1]>['hostOver']
  given?: NonNullable<Parameters<typeof testMachine>[1]>['given']
  columns?: number
  stdinTerminal?: boolean
  askAnswer?: string
  integrationOut?: string
}

/** Shorter waits for tests; restored afterwards. */
export function quickTiming(t: TestContext): void {
  const saved = { ...timing }
  timing.serviceAnswerMs = 300
  timing.answerPollMs = 20
  timing.managerPollMs = 10
  timing.pairPollMs = 20
  timing.followMs = 20
  t.after(() => Object.assign(timing, saved))
}

export async function kit(t: TestContext, o: KitOptions = {}): Promise<Kit> {
  quickTiming(t)
  const home = makeHome(t)
  const d = o.daemon === false ? null : await startDaemon(t, { status: o.status ?? {} })
  const port = d ? 0 : await closedPort()
  const repo = path.join(home, 'repo')
  makeDaemonSource(repo)
  const claudePath = path.join(home, '.local', 'bin', 'claude')
  if (o.claude === 'present' || o.claude === undefined) {
    fs.mkdirSync(path.dirname(claudePath), { recursive: true })
    fs.writeFileSync(claudePath, '#!/bin/sh\n', { mode: 0o755 })
  }
  const login = o.login === undefined ? { loggedIn: true, subscriptionType: 'max' } : o.login
  const base: Answerer = (c) => {
    if (c.base === 'claude') {
      if (c.args[0] === '--version') return o.claudeVersion === null ? { code: 1 } : { stdout: `${o.claudeVersion ?? '2.1.7'} (Claude Code)\n` }
      if (c.args[0] === 'auth' && c.args[1] === 'status') return login ? { code: login.loggedIn ? 0 : 1, stdout: JSON.stringify({ ...login, email: 'ada@example.invalid' }) } : { code: 1, stdout: '' }
      throw new Error(`guard: claude ${c.args.join(' ')} isn’t allowed`)
    }
    if (c.base === 'bash' && o.claude === 'installs') {
      fs.mkdirSync(path.dirname(claudePath), { recursive: true })
      fs.writeFileSync(claudePath, '#!/bin/sh\n', { mode: 0o755 })
      return { code: 0 }
    }
    if (c.base === 'bash') return { code: 1 }
    if (c.base === 'npm') {
      fs.mkdirSync(path.join(c.opts!.cwd!, 'node_modules', 'node-pty'), { recursive: true })
      fs.mkdirSync(path.join(c.opts!.cwd!, 'node_modules', 'ws'), { recursive: true })
      return { code: 0 }
    }
    if (c.args[0] === '--version') return { stdout: 'v24.22.2\n' }
    if (c.args[0] === '-e') return fs.existsSync(path.join(c.opts!.cwd!, 'node_modules', 'node-pty')) ? { code: 0 } : { code: 1, stderr: 'Cannot find module node-pty' }
    if (c.args.some((a) => a.endsWith('integration.ts'))) {
      return { stdout: o.integrationOut ?? JSON.stringify({ hooks: { installed: true }, statusLine: { installed: true, supported: true }, shell: { installed: true, supported: true } }) + '\n' }
    }
    if (c.base === 'openssl' || c.base === 'xcode-select') return { code: 0 }
    return undefined
  }
  const systemd = o.systemd === 'none' ? undefined : systemdAnswers(o.systemd ?? {})
  const locate = o.locate ?? [...BUILD_TOOLS, 'openssl', ...(o.systemd === 'none' ? [] : ['systemctl', 'loginctl'])]
  const box = testMachine(t, {
    home,
    os: o.os,
    env: o.env,
    apiPort: d?.apiPort ?? port,
    localPort: d?.localPort ?? port,
    answer: combine(o.extra, base, systemd),
    locate,
    given: o.given,
    hostOver: o.hostOver,
    macOver: o.macOver,
    columns: o.columns,
    stdinTerminal: o.stdinTerminal,
    askAnswer: o.askAnswer,
  })
  return { ...box, d, repo, text: () => box.tools.lines.join('\n') }
}
