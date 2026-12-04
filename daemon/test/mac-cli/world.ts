// The throwaway world the Mac tests run in: a scratch folder, a stand-in Tools that starts no process,
// a stand-in launchctl with state, and a stand-in daemon on 127.0.0.1. Not a test file itself.
import * as fs from 'node:fs'
import * as http from 'node:http'
import * as net from 'node:net'
import * as os from 'node:os'
import * as path from 'node:path'
import type { AddressInfo } from 'node:net'
import type { ExecOptions, ExecResult, Machine, Tools } from '../../src/cli/core/index.ts'
import { openMachine } from '../../src/cli/core/index.ts'
import { cliHost } from '../../src/cli/host.ts'
import { LAUNCH_LABEL, places } from '../../src/platform.ts'

// ------------------------------------------------------------------ sample data (all made up for these tests)

export const ACCOUNT = 'odalys'
export const UID = 517
export const CPU = 'arm64'
export const NODE_VERSION = 'v24.23.4'
export const CLAUDE_VERSION = '2.9.31'
export const PLAN = 'max'
export const RUNNING_PID = 61873
export const DAEMON_NAME = 'odalys-mini'
export const PAIR_LINK = 'https://192.168.31.7:47390/pair#k=Zq4vTn8LwYx2'
export const PTY_ERROR = 'Error: dlopen failed: pty.node built for a different arch (ours, made up)'
export const BOOTSTRAP_ERROR = 'Bootstrap failed: 5: Input/output error'
export const NO_DOMAIN_ERROR = `Could not find domain for user gui: ${UID}`
export const TARGET = `gui/${UID}/${LAUNCH_LABEL}`
export const DOMAIN = `gui/${UID}`

// ------------------------------------------------------------------ the stand-in launchctl

export function runningBlock(pid: number | null, state = 'running'): string {
  return [
    `${TARGET} = {`,
    '\tactive count = 1',
    `\tpath = /Users/${ACCOUNT}/Library/LaunchAgents/${LAUNCH_LABEL}.plist`,
    '\ttype = LaunchAgent',
    `\tstate = ${state}`,
    '',
    '\tprogram = /usr/local/bin/node',
    '\tendpoints = {',
    '\t\t"com.example.sample.port" = {',
    '\t\t\tport = 0x2a13',
    '\t\t\tstate = idle',
    '\t\t}',
    '\t}',
    ...(pid === null ? ['\tlast exit code = 1'] : [`\tpid = ${pid}`, '\timmediate reason = speculative']),
    '\tspawn type = interactive (4)',
    '}',
    '',
  ].join('\n')
}

export function disabledText(word: 'disabled' | 'enabled' | 'true' | 'false', label = LAUNCH_LABEL): string {
  return [
    `disabled services = {`,
    '\t"com.apple.ScreenReaderUIServer" => disabled',
    `\t"${label}" => ${word}`,
    '\t"org.sample.helper" => enabled',
    '}',
    '',
    'login item associations = {',
    '}',
    '',
  ].join('\n')
}

export class FakeLaunchd {
  /** Someone is logged in at the screen (the gui domain exists). */
  screen = true
  /** launchd has the job. */
  loaded = false
  /** What `print <target>` answers while loaded. */
  jobText = runningBlock(RUNNING_PID)
  disabled = disabledText('enabled')
  /** How many bootstrap calls fail before one succeeds (Infinity: all fail). */
  failBootstraps = 0
  bootstrapError = BOOTSTRAP_ERROR
  /** launchd keeps answering `print <target>` whatever bootout does. */
  sticky = false
  /** What `print gui/<uid>` answers when nobody is at the screen. */
  noScreen: Partial<ExecResult> = { code: 113, stderr: `${NO_DOMAIN_ERROR}\n` }

  answer(args: string[]): Partial<ExecResult> {
    const [verb, a, b] = args
    if (verb === 'print' && a === DOMAIN) {
      return this.screen
        ? { code: 0, stdout: `${DOMAIN} = {\n\ttype = login\n\thandle = 100017\n\tactive count = 412\n}\n` }
        : this.noScreen
    }
    if (verb === 'print' && a === TARGET) {
      return this.loaded || this.sticky
        ? { code: 0, stdout: this.jobText }
        : { code: 113, stderr: `Could not find service "${LAUNCH_LABEL}" in domain for user gui: ${UID}\n` }
    }
    if (verb === 'print-disabled' && a === DOMAIN) return { code: 0, stdout: this.disabled }
    if (verb === 'bootout' && a === TARGET) {
      this.loaded = false
      return { code: 0 }
    }
    if (verb === 'enable' && a === TARGET) return { code: 0 }
    if (verb === 'bootstrap' && a === DOMAIN && b) {
      if (this.failBootstraps > 0) {
        this.failBootstraps -= 1
        return { code: 5, stderr: `${this.bootstrapError}\n` }
      }
      this.loaded = true
      return { code: 0 }
    }
    return { code: 64, stderr: `Unrecognized subcommand: ${args.join(' ')}\n` }
  }
}

// ------------------------------------------------------------------ the stand-in Tools

export type Call = { program: string; args: string[]; options: ExecOptions | undefined }
export type Handler = (args: string[], options: ExecOptions | undefined, program: string) => Partial<ExecResult>

export type Settings = {
  /** The terminal module's probe works. */
  ptyWorks: boolean
  claudeSignedIn: boolean
  /** `xcode-select -p` answers. */
  xcodeTools: boolean
}

export class FakeTools implements Tools {
  calls: Call[] = []
  lines: string[] = []
  installed: Set<string>
  script: Record<string, Handler>

  constructor(launchd: FakeLaunchd, settings: Settings, installed: string[]) {
    this.installed = new Set(installed)
    this.script = {
      launchctl: (args) => launchd.answer(args),
      node: (args) => {
        if (args[0] === '--version') return { code: 0, stdout: `${NODE_VERSION}\n` }
        if (args[0] === '-e') return settings.ptyWorks ? { code: 0 } : { code: 1, stderr: `${PTY_ERROR}\n` }
        return { code: 1, stderr: 'stand-in node: nothing scripted for this\n' }
      },
      npm: (args) => (args[0] === 'ci' ? { code: 0, stdout: 'added 112 packages\n' } : { code: 1, stderr: 'stand-in npm\n' }),
      claude: (args) => {
        if (args[0] === '--version') return { code: 0, stdout: `${CLAUDE_VERSION} (Claude Code)\n` }
        if (args.join(' ') === 'auth status --json') {
          return { code: settings.claudeSignedIn ? 0 : 1, stdout: JSON.stringify(settings.claudeSignedIn ? { loggedIn: true, subscriptionType: PLAN } : { loggedIn: false }) }
        }
        return { code: 1, stderr: 'stand-in claude\n' }
      },
      'xcode-select': (args) => args[0] === '-p'
        ? (settings.xcodeTools ? { code: 0, stdout: '/Library/Developer/CommandLineTools\n' } : { code: 2, stderr: 'xcode-select: error: unable to get active developer directory\n' })
        : { code: 1 },
    }
  }

  async exec(program: string, args: string[], options?: ExecOptions): Promise<ExecResult> {
    this.calls.push({ program, args: [...args], options })
    const base = program === process.execPath ? 'node' : path.basename(program)
    const handler = Object.hasOwn(this.script, base) ? this.script[base] : undefined
    if (!handler) return { code: null, stdout: '', stderr: `${program}: not found (stand-in)`, notFound: true }
    const a = handler(args, options, program)
    return { code: a.code ?? 0, stdout: a.stdout ?? '', stderr: a.stderr ?? '', notFound: false }
  }
  locate(name: string): string | null {
    return this.installed.has(name) ? `/opt/homebrew/bin/${name}` : null
  }
  print(line = ''): void {
    this.lines.push(...line.split('\n'))
  }
  columns(): number | undefined {
    return undefined
  }
  stdinIsTerminal(): boolean {
    return false
  }
  async ask(_question: string): Promise<string> {
    return ''
  }

  /** The output so far, one string. */
  get text(): string {
    return this.lines.join('\n')
  }
  /** The argument lists of every /bin/launchctl call, in order. */
  launchctlCalls(): string[][] {
    return this.calls.filter((c) => c.program === '/bin/launchctl').map((c) => c.args)
  }
  ran(base: string): Call[] {
    return this.calls.filter((c) => path.basename(c.program) === base || (base === 'node' && c.program === process.execPath))
  }
}

// ------------------------------------------------------------------ the stand-in daemon

export type DaemonRequest = { port: number; method: string; path: string; body: string }

export type FakeDaemon = {
  apiPort: number
  localPort: number
  requests: DaemonRequest[]
  status: Record<string, unknown>
  close(): Promise<void>
}

export function sampleStatus(): Record<string, unknown> {
  return {
    daemonVersion: '0.31.2',
    lan: null,
    codex: null,
    hooks: { installed: true },
    statusLine: { installed: true, supported: true },
    shell: { installed: true, supported: true },
    devices: [],
    sessions: [],
  }
}

function listen(server: http.Server): Promise<number> {
  return new Promise((resolve, reject) => {
    server.once('error', reject)
    server.listen(0, '127.0.0.1', () => resolve((server.address() as AddressInfo).port))
  })
}

/** Starts the stand-in daemon; `status` is what `GET /local/status` answers (sampleStatus() when not given). */
export async function startDaemon(status: Record<string, unknown> = sampleStatus()): Promise<FakeDaemon> {
  const requests: DaemonRequest[] = []
  const integration = { hooks: { installed: true }, statusLine: { installed: true, supported: true }, shell: { installed: true, supported: true } }
  const daemon: FakeDaemon = { apiPort: 0, localPort: 0, requests, status, close: async () => {} }
  const make = (which: 'api' | 'local') => http.createServer((req, res) => {
    const chunks: Buffer[] = []
    req.on('data', (c: Buffer) => chunks.push(c))
    req.on('end', () => {
      const port = which === 'api' ? daemon.apiPort : daemon.localPort
      const url = req.url ?? '/'
      requests.push({ port, method: req.method ?? '', path: url, body: Buffer.concat(chunks).toString('utf8') })
      const send = (code: number, body: unknown) => {
        res.writeHead(code, { 'content-type': 'application/json', connection: 'close' })
        res.end(JSON.stringify(body))
      }
      const route = `${req.method} ${url.split('?')[0]}`
      if (route === 'GET /v1/health') return send(200, { ok: true, protocol: 2, name: DAEMON_NAME })
      if (which === 'api') return send(404, { refusal: { cause: 'not_found', sentence: 'No such route.' } })
      switch (route) {
        case 'GET /local/status': return send(200, daemon.status)
        case 'GET /local/devices': return send(200, { devices: [] })
        case 'POST /local/pair/start':
          return send(200, { link: PAIR_LINK, appLink: 'hypernova://pair?lan=192.168.31.7%3A47390', expiresAt: Date.now() + 10 * 60000 })
        case 'POST /local/settings': return send(200, { ok: true })
        case 'POST /local/integration/install': return send(200, integration)
        case 'POST /local/integration/uninstall':
          return send(200, { hooks: { installed: false }, statusLine: { installed: false, supported: true }, shell: { installed: false, supported: true } })
        default: return send(404, { error: { code: 'not_found', message: `No route ${route}` } })
      }
    })
  })
  const api = make('api')
  const local = make('local')
  daemon.apiPort = await listen(api)
  daemon.localPort = await listen(local)
  daemon.close = async () => {
    for (const s of [api, local]) {
      s.closeAllConnections()
      await new Promise<void>((r) => s.close(() => r()))
    }
  }
  return daemon
}

/** A port nothing listens on: opened by the system, then closed. */
export async function closedPort(): Promise<number> {
  const s = net.createServer()
  await new Promise<void>((r) => s.listen(0, '127.0.0.1', () => r()))
  const port = (s.address() as AddressInfo).port
  await new Promise<void>((r) => s.close(() => r()))
  return port
}

// ------------------------------------------------------------------ the world

export type World = {
  scratch: string
  home: string
  env: NodeJS.ProcessEnv
  launchd: FakeLaunchd
  settings: Settings
  tools: FakeTools
  m: Machine
  /** Claude Code's path in this world (a plain file; nothing runs it). */
  claude: string
  dispose(): void
}

export type WorldOptions = {
  ports?: { apiPort: number; localPort: number }
  env?: NodeJS.ProcessEnv
  installed?: string[]
  settings?: Partial<Settings>
  /** Leave Claude Code out of this world (no CLAUDE_BIN, no file). */
  noClaude?: boolean
  /** Put Claude Code in its usual place, `<home>/.local/bin/claude`, instead of naming it with CLAUDE_BIN. */
  claudeInHome?: boolean
  /** The env holds only HOME and PATH (and CLAUDE_BIN when Claude Code is named that way): no USER, no LANG. */
  bareEnv?: boolean
}

export const SYSTEM_PATH = '/usr/bin:/bin:/usr/sbin:/sbin'

export function makeWorld(o: WorldOptions = {}): World {
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'hn-mac-cli-'))
  const home = path.join(scratch, 'Users', ACCOUNT)
  fs.mkdirSync(home, { recursive: true })
  const claude = o.claudeInHome ? path.join(home, '.local', 'bin', 'claude') : path.join(scratch, 'claude-code', 'bin', 'claude')
  const env: NodeJS.ProcessEnv = o.bareEnv
    ? { HOME: home, PATH: SYSTEM_PATH, ...o.env }
    : { HOME: home, PATH: SYSTEM_PATH, USER: ACCOUNT, LANG: 'en_US.UTF-8', ...o.env }
  if (!o.noClaude) {
    fs.mkdirSync(path.dirname(claude), { recursive: true })
    fs.writeFileSync(claude, '# a stand-in file: nothing runs it\n')
    if (!o.claudeInHome) env.CLAUDE_BIN = claude
  }
  const launchd = new FakeLaunchd()
  const settings: Settings = { ptyWorks: true, claudeSignedIn: true, xcodeTools: true, ...o.settings }
  const tools = new FakeTools(launchd, settings, o.installed ?? ['npm', 'openssl', 'git'])
  const dirs = places('darwin', env, home)
  const m = openMachine(cliHost, {
    os: 'darwin', cpu: CPU, home, env, stateDir: dirs.support, logDir: dirs.logs, account: ACCOUNT, uid: UID,
    terminal: false, wsl: null, tools, apiPort: o.ports?.apiPort ?? 1, localPort: o.ports?.localPort ?? 1,
  })
  return { scratch, home, env, launchd, settings, tools, m, claude, dispose: () => fs.rmSync(scratch, { recursive: true, force: true }) }
}

/** A daemon folder `findDaemonIn` accepts, to install from. */
export function makeDaemonSource(w: World, version = '0.31.2'): string {
  const dir = path.join(w.scratch, 'source', 'hypernova-daemon-pkg')
  fs.mkdirSync(path.join(dir, 'src', 'cli'), { recursive: true })
  fs.writeFileSync(path.join(dir, 'package.json'), JSON.stringify({ name: 'hypernova-daemon', version, type: 'module' }, null, 2))
  fs.writeFileSync(path.join(dir, 'package-lock.json'), JSON.stringify({ name: 'hypernova-daemon', lockfileVersion: 3 }))
  fs.writeFileSync(path.join(dir, 'src', 'main.ts'), '// the stand-in daemon entry; nothing runs it\n')
  fs.writeFileSync(path.join(dir, 'src', 'cli', 'hypernova.ts'), '// the stand-in command entry; nothing runs it\n')
  return dir
}

/**
 * A checkout to install from: a folder holding a `.git` folder, the daemon in its `daemon` folder, and a font at
 * `Fonts/JetBrainsMono.ttf` with the given bytes. Returns the checkout folder and the daemon folder in it.
 */
export function makeCheckoutSource(w: World, font: Buffer, version = '0.32.0-dev'): { checkout: string; daemonDir: string } {
  const checkout = path.join(w.scratch, 'src-checkout', 'hypernova')
  fs.mkdirSync(path.join(checkout, '.git', 'refs'), { recursive: true })
  fs.writeFileSync(path.join(checkout, '.git', 'HEAD'), 'ref: refs/heads/sample-branch\n')
  fs.mkdirSync(path.join(checkout, 'Fonts'), { recursive: true })
  fs.writeFileSync(path.join(checkout, 'Fonts', 'JetBrainsMono.ttf'), font)
  const daemonDir = path.join(checkout, 'daemon')
  fs.mkdirSync(path.join(daemonDir, 'src', 'cli'), { recursive: true })
  fs.writeFileSync(path.join(daemonDir, 'package.json'), JSON.stringify({ name: 'hypernova-daemon', version, type: 'module' }, null, 2))
  fs.writeFileSync(path.join(daemonDir, 'package-lock.json'), JSON.stringify({ name: 'hypernova-daemon', lockfileVersion: 3, sample: 'checkout' }))
  fs.writeFileSync(path.join(daemonDir, 'src', 'main.ts'), '// the checkout’s daemon entry; nothing runs it\n')
  fs.writeFileSync(path.join(daemonDir, 'src', 'cli', 'hypernova.ts'), '// the checkout’s command entry; nothing runs it\n')
  return { checkout, daemonDir }
}

/** An installed Mac: daemon files, a recorded Node, the agent's file, launchd running it. */
export function makeInstalled(w: World): { node: string } {
  const d = w.m.daemonDir
  fs.mkdirSync(path.join(d, 'src'), { recursive: true })
  fs.writeFileSync(path.join(d, 'package.json'), JSON.stringify({ name: 'hypernova-daemon', version: '0.31.2' }))
  fs.writeFileSync(path.join(d, 'src', 'main.ts'), '// stand-in\n')
  const node = path.join(w.scratch, 'node-runtime', 'bin', 'node')
  fs.mkdirSync(path.dirname(node), { recursive: true })
  fs.writeFileSync(node, '# a stand-in file: nothing runs it\n')
  fs.mkdirSync(path.dirname(w.m.nodeRecord), { recursive: true })
  fs.writeFileSync(w.m.nodeRecord, node + '\n')
  fs.mkdirSync(w.m.serviceDir, { recursive: true })
  fs.writeFileSync(w.m.serviceFile, '<?xml version="1.0" encoding="UTF-8"?>\n<plist version="1.0"><dict/></plist>\n')
  w.launchd.loaded = true
  w.launchd.jobText = runningBlock(RUNNING_PID)
  w.launchd.disabled = disabledText('enabled')
  return { node }
}

/** Every line of the output that is a mark row: two spaces, the mark, a space. */
export function rowsMarked(lines: string[], mark: '✓' | '!' | '✗' | '·' | '→'): string[] {
  return lines.filter((l) => l.startsWith(`  ${mark} `))
}

/** Checks an XML text is well formed enough for a property list: every element opened is closed, in order. */
export function xmlBalanced(text: string): { ok: boolean; why: string } {
  const body = text.replace(/<!--[\s\S]*?-->/g, '')
  const stack: string[] = []
  const tag = /<(\/?)([A-Za-z_][\w.-]*)([^<>]*?)(\/?)>|<\?[^<>]*\?>|<!DOCTYPE[^<>]*>/g
  let at = 0
  for (let m = tag.exec(body); m; m = tag.exec(body)) {
    const between = body.slice(at, m.index)
    if (/[<>]/.test(between)) return { ok: false, why: `stray < or > before ${m[0]}` }
    at = m.index + m[0].length
    if (!m[2]) continue
    if (m[1]) {
      const open = stack.pop()
      if (open !== m[2]) return { ok: false, why: `</${m[2]}> closes <${open}>` }
    } else if (!m[4]) {
      stack.push(m[2])
    }
  }
  if (/[<>]/.test(body.slice(at))) return { ok: false, why: 'stray < or > at the end' }
  return stack.length ? { ok: false, why: `unclosed ${stack.join(', ')}` } : { ok: true, why: '' }
}

/** The string values written under `<key>name</key>` in a dict (the first one). */
export function plistValue(text: string, key: string): string | null {
  const m = new RegExp(`<key>${key}</key>\\s*<string>([^<]*)</string>`).exec(text)
  return m ? m[1] : null
}

export function disposeAfter(t: { after(fn: () => void | Promise<void>): void }, w: World): World {
  t.after(() => w.dispose())
  return w
}
