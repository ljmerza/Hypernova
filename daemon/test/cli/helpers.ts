// Stand-ins for everything outside this piece. Nothing here runs a real systemctl, loginctl,
// sudo, launchctl or Claude Code: the stand-in tools refuse to.
import * as fs from 'node:fs'
import * as http from 'node:http'
import * as net from 'node:net'
import * as os from 'node:os'
import * as path from 'node:path'
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import type { TestContext } from 'node:test'
import type { CliHost, ExecOptions, ExecResult, Machine, ServiceFacts, Tools } from '../../src/cli/core/contract.ts'
import { openMachine, realTools } from '../../src/cli/core/machine.ts'

export const GUARDED = new Set(['systemctl', 'loginctl', 'sudo', 'launchctl'])
export const REAL = 'real' as const

export type Recorded = { program: string; base: string; args: string[]; opts: ExecOptions | undefined }
export type Scripted = Partial<ExecResult> | typeof REAL | undefined
export type Answerer = (c: Recorded) => Scripted

export type StandIn = Tools & {
  calls: Recorded[]
  lines: string[]
  asked: string[]
  located: Map<string, string>
}

const tempRoot = fs.realpathSync(os.tmpdir())

/** Whether a path is under the system temp folder. */
export function underTemp(p: string): boolean {
  const rel = path.relative(tempRoot, fs.realpathSync(p))
  return rel !== '' && !rel.startsWith('..') && !path.isAbsolute(rel)
}

export function standInTools(o: {
  answer?: Answerer
  locate?: Record<string, string> | string[]
  columns?: number
  stdinTerminal?: boolean
  askAnswer?: string
  allowRealUnder?: string
} = {}): StandIn {
  const calls: Recorded[] = []
  const lines: string[] = []
  const asked: string[] = []
  const located = new Map<string, string>()
  if (Array.isArray(o.locate)) for (const n of o.locate) located.set(n, `/stand-in/bin/${n}`)
  else if (o.locate) for (const [k, v] of Object.entries(o.locate)) located.set(k, v)
  const real = realTools({ PATH: '/usr/bin:/bin' }, [])

  return {
    calls, lines, asked, located,
    async exec(program: string, args: string[], opts?: ExecOptions): Promise<ExecResult> {
      const base = path.basename(program)
      const call = { program, base, args, opts }
      calls.push(call)
      if (program === '/opt/claude' || program.startsWith('/opt/claude/')) {
        throw new Error(`guard: a test asked to run ${program}`)
      }
      const a = o.answer?.(call)
      const guarded = GUARDED.has(base) || base === 'claude'
      if (a === REAL) {
        const harmless = base === 'tar' || base === 'sh' || program === '/bin/sh'
          || (program === process.execPath && o.allowRealUnder !== undefined && args.some((x) => x.startsWith(o.allowRealUnder!)))
        if (guarded || !harmless) throw new Error(`guard: a test asked to really run ${program}`)
        return real.exec(program, args, opts)
      }
      if (a === undefined && guarded) throw new Error(`guard: ${base} ${args.join(' ')} has no stand-in answer`)
      return { code: 0, stdout: '', stderr: '', notFound: false, ...(a ?? {}) }
    },
    locate(name: string): string | null {
      return located.get(name) ?? null
    },
    print(line = ''): void {
      lines.push(line)
    },
    columns(): number | undefined {
      return o.columns
    },
    stdinIsTerminal(): boolean {
      return o.stdinTerminal ?? false
    },
    async ask(question: string): Promise<string> {
      asked.push(question)
      return o.askAnswer ?? ''
    },
  }
}

export type MacRecord = { installs: string[]; removes: number }

export function standInHost(home: string, over: Partial<CliHost> = {}, macOver: Partial<CliHost['mac']> = {}): CliHost & { record: { mac: MacRecord; daemonRuns: number; debug: unknown[] } } {
  const record = { mac: { installs: [] as string[], removes: 0 }, daemonRuns: 0, debug: [] as unknown[] }
  const macState: ServiceFacts = { installed: true, enabled: true, active: true, pid: 4242 }
  const host: CliHost = {
    version: '0.28.99',
    selfDaemonDir: path.join(home, 'nowhere', 'daemon'),
    systemBinDirs: [],
    stateDirs: (_os, _env, h) => ({ state: path.join(h, '.local', 'share', 'hypernova'), logs: path.join(h, '.local', 'state', 'hypernova') }),
    binDirFor: (h) => path.join(h, '.local', 'bin'),
    serviceDirFor: (o, _env, h) => (o === 'darwin' ? path.join(h, 'Library', 'LaunchAgents') : path.join(h, '.config', 'systemd', 'user')),
    serviceFileName: (o) => (o === 'darwin' ? 'dev.hypernova.daemon.plist' : 'hypernova.service'),
    machineNoun: (o) => (o === 'darwin' ? 'Mac' : 'server'),
    shellFile: () => ({ name: '~/.bashrc' }),
    claudeLocations: (_o, h) => [path.join(h, '.local', 'bin', 'claude')],
    isPublicIpv4: (a) => !/^(10\.|127\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.)/.test(a),
    wslBehindRouter: (version, networking) => version === 2 && networking !== 'mirrored',
    isWindowsPath: (p) => /^\/mnt\/[a-z]\//.test(p),
    wslFromKernel: () => null,
    runningInContainer: () => false,
    releasesUrl: 'https://example.invalid/releases',
    sdkInfo: () => ({ installed: true, version: '0.2.1' }),
    mac: {
      label: 'the LaunchAgent',
      startLine: () => 'launchctl kickstart gui/501/dev.hypernova.daemon',
      restartLine: () => 'launchctl kickstart -k gui/501/dev.hypernova.daemon',
      enableLine: () => 'launchctl enable gui/501/dev.hypernova.daemon',
      errorLog: (m) => path.join(m.logDir, 'launchd.err'),
      screenSession: async () => ({ ok: true, why: '' }),
      install: async (_m, node) => { record.mac.installs.push(node) },
      remove: async () => { record.mac.removes++; return [] },
      state: async () => macState,
      ...macOver,
    },
    runDaemon: async () => { record.daemonRuns++ },
    runDebugCommand: async (_m, flags, words) => { record.debug.push({ flags, words }); return 7 },
    clientLogs: {
      list: () => [],
      lines: (rows) => rows.map((r) => r.path),
    },
    ...over,
  }
  return Object.assign(host, { record })
}

/** A throwaway home under the system temp folder, removed after the test. */
export function makeHome(t: TestContext): string {
  const home = fs.mkdtempSync(path.join(tempRoot, 'hn-test-'))
  t.after(() => fs.rmSync(home, { recursive: true, force: true }))
  fs.mkdirSync(path.join(home, 'fakebin'), { recursive: true })
  return home
}

export type TestBox = {
  home: string
  m: Machine
  tools: StandIn
  host: ReturnType<typeof standInHost>
}

export function testMachine(t: TestContext, o: {
  home?: string
  os?: 'linux' | 'darwin'
  env?: NodeJS.ProcessEnv
  apiPort?: number
  localPort?: number
  answer?: Answerer
  locate?: Record<string, string> | string[]
  columns?: number
  stdinTerminal?: boolean
  askAnswer?: string
  given?: Partial<Machine>
  hostOver?: Partial<CliHost>
  macOver?: Partial<CliHost['mac']>
} = {}): TestBox {
  const home = o.home ?? makeHome(t)
  const tools = standInTools({
    answer: o.answer, locate: o.locate, columns: o.columns, stdinTerminal: o.stdinTerminal, askAnswer: o.askAnswer, allowRealUnder: home,
  })
  const host = standInHost(home, o.hostOver, o.macOver)
  const env: NodeJS.ProcessEnv = { HOME: home, PATH: `${path.join(home, 'fakebin')}:/usr/bin:/bin`, USER: 'ada', ...o.env }
  const m = openMachine(host, {
    os: o.os ?? 'linux',
    home,
    env,
    stateDir: path.join(home, '.local', 'share', 'hypernova'),
    logDir: path.join(home, '.local', 'state', 'hypernova'),
    account: 'ada',
    uid: 1000,
    terminal: false,
    wsl: null,
    apiPort: o.apiPort ?? 1,
    localPort: o.localPort ?? 1,
    tools,
    ...o.given,
  })
  if (!underTemp(m.home) || !underTemp(m.env.HOME!)) throw new Error('guard: a test machine’s HOME is not under the temp folder')
  return { home, m, tools, host }
}

// ------------------------------------------------------------------ stand-in daemon

export type DaemonRequest = { port: 'api' | 'local'; method: string; url: string; body: any; headers: http.IncomingHttpHeaders }

export type StandInDaemon = {
  apiPort: number
  localPort: number
  requests: DaemonRequest[]
  status: any
  devices: { id: string; name: string; model?: string }[]
  pairAnswer: any
  integration: any
  fail: Map<string, { status: number; body?: any }>
  health: boolean
  close(): Promise<void>
}

export async function startDaemon(t?: TestContext, o: { status?: any; pairAnswer?: any } = {}): Promise<StandInDaemon> {
  const d: StandInDaemon = {
    apiPort: 0,
    localPort: 0,
    requests: [],
    status: o.status ?? {},
    devices: [],
    pairAnswer: o.pairAnswer ?? null,
    integration: { hooks: { installed: true }, statusLine: { installed: true, supported: true }, shell: { installed: true, supported: true } },
    fail: new Map(),
    health: true,
    close: async () => {},
  }
  const handler = (which: 'api' | 'local') => (req: http.IncomingMessage, res: http.ServerResponse) => {
    let raw = ''
    req.setEncoding('utf8')
    req.on('data', (c: string) => { raw += c })
    req.on('end', () => {
      let body: any = undefined
      if (raw) { try { body = JSON.parse(raw) } catch { body = raw } }
      d.requests.push({ port: which, method: req.method ?? '', url: req.url ?? '', body, headers: req.headers })
      const send = (status: number, obj: any) => {
        const text = obj === undefined ? '' : JSON.stringify(obj)
        res.writeHead(status, { 'content-type': 'application/json', connection: 'close' })
        res.end(text)
      }
      const key = `${req.method} ${req.url}`
      const failing = d.fail.get(key)
      if (failing) return send(failing.status, failing.body)
      if (req.url === '/v1/health') return d.health ? send(200, { ok: true, protocol: 1, name: 'box' }) : send(503, { ok: false })
      if (req.method === 'GET' && req.url?.startsWith('/local/status')) return send(200, typeof d.status === 'function' ? d.status() : d.status)
      if (req.method === 'GET' && req.url === '/local/devices') return send(200, { devices: d.devices })
      if (req.method === 'POST' && req.url === '/local/pair/start') return send(200, d.pairAnswer)
      if (req.method === 'POST' && req.url === '/local/settings') return send(200, { ok: true })
      if (req.method === 'POST' && req.url === '/local/integration/install') return send(200, d.integration)
      if (req.method === 'POST' && req.url === '/local/integration/uninstall') {
        return send(200, { hooks: { installed: false }, statusLine: { installed: false, supported: true }, shell: { installed: false, supported: true } })
      }
      if (req.url?.startsWith('/api/')) {
        // The apps' routes: without `Protocol: 2` the server refuses with 426; errors come as `refusal`.
        if (req.headers.protocol !== '2') return send(426, { refusal: { cause: 'app_too_old', sentence: 'Update the app.' } })
        if (req.method === 'POST' && req.url === '/api/codex-engine/recheck') return send(200, {})
        return send(404, { refusal: { cause: 'nothing_there', sentence: 'No such route.' } })
      }
      return send(404, { error: { code: 'not_found', message: 'No such route.' } })
    })
  }
  const servers = [http.createServer(handler('api')), http.createServer(handler('local'))]
  const ports: number[] = []
  for (const s of servers) {
    await new Promise<void>((r) => s.listen(0, '127.0.0.1', () => r()))
    ports.push((s.address() as net.AddressInfo).port)
  }
  d.apiPort = ports[0]
  d.localPort = ports[1]
  d.close = async () => {
    for (const s of servers) {
      s.closeAllConnections()
      await new Promise<void>((r) => s.close(() => r()))
    }
  }
  if (t) t.after(() => d.close())
  return d
}

/** A port that was just opened and released: nothing answers there. */
export async function closedPort(): Promise<number> {
  const s = net.createServer()
  await new Promise<void>((r) => s.listen(0, '127.0.0.1', () => r()))
  const port = (s.address() as net.AddressInfo).port
  await new Promise<void>((r) => s.close(() => r()))
  return port
}

// ------------------------------------------------------------------ stand-in download site

export type NodeSite = { url: string; version: string; file: string; requests: string[]; close(): Promise<void>; corrupt: boolean; index: unknown }

export async function startNodeSite(t: TestContext, work: string, o: { version?: string; cpu?: string; index?: unknown } = {}): Promise<NodeSite> {
  const version = o.version ?? 'v24.23.0'
  const cpu = o.cpu ?? (process.arch === 'arm64' ? 'arm64' : 'x64')
  const top = `node-${version}-linux-${cpu}`
  const build = path.join(work, 'site-build')
  fs.mkdirSync(path.join(build, top, 'bin'), { recursive: true })
  fs.writeFileSync(path.join(build, top, 'bin', 'node'), `#!/bin/sh\necho ${version}\n`, { mode: 0o755 })
  const file = `${top}.tar.gz`
  const tarball = path.join(work, file)
  execFileSync('tar', ['-czf', tarball, '-C', build, top])
  const data = fs.readFileSync(tarball)
  const sum = createHash('sha256').update(data).digest('hex')
  const site: NodeSite = {
    url: '', version, file, requests: [], corrupt: false,
    index: o.index ?? [
      { version: 'v24.1.0', files: [`linux-${cpu}`] },
      { version, files: [`linux-${cpu}`, `osx-${cpu}-tar`] },
      { version: 'v22.9.0', files: [`linux-${cpu}`] },
    ],
    close: async () => {},
  }
  const server = http.createServer((req, res) => {
    site.requests.push(req.url ?? '')
    res.setHeader('connection', 'close')
    if (req.url === '/index.json') { res.end(JSON.stringify(site.index)); return }
    if (req.url === `/${version}/SHASUMS256.txt`) { res.end(`${'0'.repeat(64)}  other.tar.gz\n${sum}  ${file}\n`); return }
    if (req.url === `/${version}/${file}`) { res.end(site.corrupt ? Buffer.concat([data, Buffer.from('x')]) : data); return }
    res.writeHead(404); res.end('no')
  })
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', () => r()))
  site.url = `http://127.0.0.1:${(server.address() as net.AddressInfo).port}`
  site.close = async () => { server.closeAllConnections(); await new Promise<void>((r) => server.close(() => r())) }
  t.after(() => site.close())
  return site
}

// ------------------------------------------------------------------ files

export function writeFile(p: string, text: string, mode?: number): void {
  fs.mkdirSync(path.dirname(p), { recursive: true })
  fs.writeFileSync(p, text, mode !== undefined ? { mode } : undefined)
}

/** A daemon source folder of the shape setup copies from. */
export function makeDaemonSource(root: string, o: { version?: string; lock?: string } = {}): string {
  const dir = path.join(root, 'daemon')
  writeFile(path.join(dir, 'package.json'), JSON.stringify({ name: 'hypernova-daemon', version: o.version ?? '0.28.99' }))
  writeFile(path.join(dir, 'package-lock.json'), o.lock ?? '{"lockfileVersion":3}\n')
  writeFile(path.join(dir, 'src', 'main.ts'), '// the daemon\n')
  writeFile(path.join(dir, 'src', 'cli', 'hypernova.ts'), '// the command\n')
  writeFile(path.join(dir, 'src', 'cli', 'integration.ts'), '// the integration\n')
  return dir
}

/** systemctl / loginctl answers for a healthy user manager. */
export function systemdAnswers(o: { linger?: 'yes' | 'no'; managerUp?: boolean; enableLinger?: number; sudoLinger?: number; failOn?: string; failText?: string } = {}): Answerer {
  return (c) => {
    if (c.base === 'systemctl') {
      const words = c.args.slice(1).join(' ')
      if (o.failOn && words.startsWith(o.failOn)) return { code: 1, stderr: o.failText ?? `Failed: ${o.failOn}` }
      if (words === 'show-environment') return (o.managerUp ?? true) ? { code: 0, stdout: 'PATH=/usr/bin\n' } : { code: 1, stderr: 'Failed to connect to bus: No medium found\n' }
      if (words.startsWith('is-enabled')) return { code: 0, stdout: 'enabled\n' }
      if (words.startsWith('is-active')) return { code: 0, stdout: 'active\n' }
      if (words.startsWith('show ')) return { code: 0, stdout: '4321\n' }
      return { code: 0 }
    }
    if (c.base === 'loginctl') {
      if (c.args[0] === 'show-user') return { code: 0, stdout: `${o.linger ?? 'yes'}\n` }
      if (c.args[0] === 'enable-linger') return { code: o.enableLinger ?? 0 }
      throw new Error(`guard: loginctl ${c.args.join(' ')} isn’t allowed`)
    }
    if (c.base === 'sudo') return { code: o.sudoLinger ?? 1, stderr: 'sudo: a password is required\n' }
    return undefined
  }
}

export function combine(...fns: (Answerer | undefined)[]): Answerer {
  return (c) => {
    for (const f of fns) {
      if (!f) continue
      const a = f(c)
      if (a !== undefined) return a
    }
    return undefined
  }
}
