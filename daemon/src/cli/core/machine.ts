import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import { spawn } from 'node:child_process'
import * as readline from 'node:readline'
import type { CliHost, ExecOptions, ExecResult, Machine, Tools, WslFacts } from './contract.ts'

const DEFAULT_SYSTEM_BIN_DIRS = ['/usr/local/sbin', '/usr/local/bin', '/usr/sbin', '/usr/bin', '/sbin', '/bin']

function absoluteOrNull(v: string | undefined): string | null {
  return v && path.isAbsolute(v) ? v : null
}

export function wslFactsFrom(
  host: Pick<CliHost, 'wslFromKernel' | 'runningInContainer'>,
  env: NodeJS.ProcessEnv,
  exists: (p: string) => boolean = fs.existsSync,
  readKernelVersion?: () => string,
): WslFacts | null {
  const k = host.wslFromKernel(env, readKernelVersion)
  if (!k) return null
  return {
    version: k.version,
    systemdRunning: exists('/run/systemd/system'),
    container: host.runningInContainer(env, exists),
    distroName: env.WSL_DISTRO_NAME || null,
  }
}

export function openMachine(host: CliHost, given: Partial<Machine> = {}): Machine {
  const env = given.env ?? process.env
  const home = given.home ?? env.HOME ?? os.homedir()
  const osName = given.os ?? (process.platform === 'darwin' ? 'darwin' : 'linux')
  const dirs = host.stateDirs(osName, env, home)
  const stateDir = given.stateDir ?? dirs.state
  const logDir = given.logDir ?? dirs.logs
  const programDir = absoluteOrNull(env.HYPERNOVA_APP) ?? path.join(stateDir, 'app')
  const serviceDir = host.serviceDirFor(osName, env, home)
  let account = env.USER ?? ''
  if (!account) {
    try { account = os.userInfo().username } catch { account = '' }
  }
  const m: Machine = {
    os: osName,
    cpu: process.arch,
    env,
    home,
    account,
    uid: process.getuid?.() ?? -1,
    stateDir,
    logDir,
    apiPort: Number(env.HYPERNOVA_API_PORT ?? 47321),
    localPort: Number(env.HYPERNOVA_LOCAL_PORT ?? 47322),
    programDir,
    daemonDir: path.join(programDir, 'daemon'),
    nodesDir: absoluteOrNull(env.HYPERNOVA_NODE_ROOT) ?? path.join(stateDir, 'node'),
    nodeRecord: absoluteOrNull(env.HYPERNOVA_NODE_PATH) ?? path.join(stateDir, 'node-path'),
    commandFile: absoluteOrNull(env.HYPERNOVA_LAUNCHER) ?? path.join(host.binDirFor(home), 'hypernova'),
    serviceDir,
    serviceFile: path.join(serviceDir, host.serviceFileName(osName)),
    selfDaemonDir: host.selfDaemonDir,
    terminal: Boolean(process.stdout.isTTY),
    wsl: osName === 'linux' ? wslFactsFrom(host, env) : null,
    tools: given.tools ?? realTools(env, host.systemBinDirs),
  }
  return { ...m, ...given }
}

export function realTools(env: NodeJS.ProcessEnv = process.env, systemBinDirs: string[] = DEFAULT_SYSTEM_BIN_DIRS): Tools {
  return {
    exec(program: string, args: string[], o: ExecOptions = {}): Promise<ExecResult> {
      return new Promise((resolve) => {
        let settled = false
        const done = (r: ExecResult) => { if (!settled) { settled = true; resolve(r) } }
        let child
        try {
          child = spawn(program, args, {
            env: o.env ?? env,
            cwd: o.cwd,
            stdio: o.inheritTerminal ? 'inherit' : ['pipe', 'pipe', 'pipe'],
          })
        } catch (e) {
          done({ code: null, stdout: '', stderr: (e as Error).message, notFound: true })
          return
        }
        let stdout = ''
        let stderr = ''
        child.stdout?.setEncoding('utf8')
        child.stderr?.setEncoding('utf8')
        child.stdout?.on('data', (d: string) => { stdout += d })
        child.stderr?.on('data', (d: string) => { stderr += d })
        let timer: NodeJS.Timeout | undefined
        let killed = false
        if (o.timeoutMs !== undefined && o.timeoutMs > 0) {
          timer = setTimeout(() => { killed = true; child.kill('SIGKILL') }, o.timeoutMs)
        }
        child.on('exit', (code) => {
          // A killed program's own children may hold its output open; don't wait for them.
          if (!killed) return
          child.stdout?.destroy()
          child.stderr?.destroy()
          done({ code, stdout, stderr, notFound: false })
        })
        child.on('error', (e: NodeJS.ErrnoException) => {
          if (timer) clearTimeout(timer)
          const notFound = e.code === 'ENOENT' || e.code === 'EACCES'
          done({ code: null, stdout, stderr: stderr || e.message, notFound })
        })
        child.on('close', (code) => {
          if (timer) clearTimeout(timer)
          done({ code, stdout, stderr, notFound: false })
        })
        if (child.stdin) {
          child.stdin.on('error', () => {})
          child.stdin.end(o.stdin ?? '')
        }
      })
    },
    locate(name: string): string | null {
      const dirs = [...(env.PATH ?? '').split(path.delimiter).filter(Boolean), ...systemBinDirs]
      for (const d of dirs) {
        const p = path.join(d, name)
        if (fs.existsSync(p)) return p
      }
      return null
    },
    print(line = ''): void {
      process.stdout.write(line + '\n')
    },
    columns(): number | undefined {
      return process.stdout.columns || undefined
    },
    stdinIsTerminal(): boolean {
      return Boolean(process.stdin.isTTY)
    },
    ask(question: string): Promise<string> {
      return new Promise((resolve) => {
        const rl = readline.createInterface({ input: process.stdin, output: process.stdout })
        let answered = false
        rl.question(question, (a) => { answered = true; rl.close(); resolve(a) })
        rl.on('close', () => { if (!answered) resolve('') })
      })
    },
  }
}
