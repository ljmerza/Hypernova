import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import { spawn } from 'node:child_process'
import * as readline from 'node:readline'
import type { CliHost, ExecOptions, ExecResult, Machine, Tools, WslFacts } from './contract.ts'

const DEFAULT_SYSTEM_BIN_DIRS = ['/usr/local/sbin', '/usr/local/bin', '/usr/sbin', '/usr/bin', '/sbin', '/bin']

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

/** An environment variable's value when it names an absolute path; anything else counts as unset. */
function absolutePathFrom(env: NodeJS.ProcessEnv, name: string): string | undefined {
  const value = env[name]
  return value !== undefined && value !== '' && path.isAbsolute(value) ? value : undefined
}

/** A port variable: `Number` of its value when it is set at all (even to junk), else the default. */
function portFrom(env: NodeJS.ProcessEnv, name: string, fallback: number): number {
  const value = env[name]
  return value === undefined ? fallback : Number(value)
}

function accountName(env: NodeJS.ProcessEnv): string {
  if (env.USER) return env.USER
  try {
    return os.userInfo().username
  } catch {
    return ''
  }
}

export function openMachine(host: CliHost, given: Partial<Machine> = {}): Machine {
  const env = given.env ?? process.env
  const home = given.home ?? env.HOME ?? os.homedir()
  const system: Machine['os'] = given.os ?? (process.platform === 'darwin' ? 'darwin' : 'linux')

  const fromHost = host.stateDirs(system, env, home)
  const stateDir = given.stateDir ?? fromHost.state
  const programDir = absolutePathFrom(env, 'HYPERNOVA_APP') ?? path.join(stateDir, 'app')
  const serviceDir = host.serviceDirFor(system, env, home)

  const built: Machine = {
    os: system,
    cpu: process.arch,
    env,
    home,
    account: accountName(env),
    uid: typeof process.getuid === 'function' ? process.getuid() : -1,
    stateDir,
    logDir: given.logDir ?? fromHost.logs,
    apiPort: portFrom(env, 'HYPERNOVA_API_PORT', 47321),
    localPort: portFrom(env, 'HYPERNOVA_LOCAL_PORT', 47322),
    programDir,
    daemonDir: path.join(programDir, 'daemon'),
    nodesDir: absolutePathFrom(env, 'HYPERNOVA_NODE_ROOT') ?? path.join(stateDir, 'node'),
    nodeRecord: absolutePathFrom(env, 'HYPERNOVA_NODE_PATH') ?? path.join(stateDir, 'node-path'),
    commandFile: absolutePathFrom(env, 'HYPERNOVA_LAUNCHER') ?? path.join(host.binDirFor(home), 'hypernova'),
    serviceDir,
    serviceFile: path.join(serviceDir, host.serviceFileName(system)),
    selfDaemonDir: host.selfDaemonDir,
    terminal: process.stdout.isTTY === true,
    wsl: system === 'linux' ? wslFactsFrom(host, env) : null,
    tools: given.tools ?? realTools(env, host.systemBinDirs),
  }
  return { ...built, ...given }
}

/** Runs one program without a shell and gathers what it says. Never rejects. */
function runProgram(program: string, args: string[], o: ExecOptions, baseEnv: NodeJS.ProcessEnv): Promise<ExecResult> {
  return new Promise<ExecResult>((resolve) => {
    const out: string[] = []
    const err: string[] = []
    let finished = false
    let timer: NodeJS.Timeout | null = null

    const finish = (code: number | null, notFound: boolean, errorText?: string): void => {
      if (finished) return
      finished = true
      if (timer !== null) clearTimeout(timer)
      const stderr = err.join('')
      resolve({ code, stdout: out.join(''), stderr: errorText !== undefined && stderr === '' ? errorText : stderr, notFound })
    }
    const missing = (e: unknown): boolean => {
      const code = (e as NodeJS.ErrnoException | null)?.code
      return code === 'ENOENT' || code === 'EACCES'
    }

    let child: ReturnType<typeof spawn>
    try {
      child = spawn(program, args, {
        cwd: o.cwd,
        env: o.env ?? baseEnv,
        stdio: o.inheritTerminal ? 'inherit' : 'pipe',
      })
    } catch (e) {
      // A spawn that throws outright (bad arguments, say) means the program couldn't be started.
      finish(null, true, e instanceof Error ? e.message : String(e))
      return
    }

    let timedOut = false
    if (typeof o.timeoutMs === 'number' && o.timeoutMs > 0) {
      timer = setTimeout(() => {
        timedOut = true
        child.kill('SIGKILL')
      }, o.timeoutMs)
    }

    if (child.stdout) {
      child.stdout.setEncoding('utf8')
      child.stdout.on('data', (chunk: string) => out.push(chunk))
    }
    if (child.stderr) {
      child.stderr.setEncoding('utf8')
      child.stderr.on('data', (chunk: string) => err.push(chunk))
    }
    if (child.stdin) {
      child.stdin.on('error', () => { /* the program may exit without reading */ })
      child.stdin.end(o.stdin ?? '')
    }

    child.once('error', (e) => finish(null, missing(e), e.message))
    // Normally the answer comes when the output streams close. After a timeout kill, children of the
    // program may still hold those streams open, so the answer comes when the program itself exits.
    child.once('exit', (code) => {
      if (!timedOut) return
      child.stdout?.destroy()
      child.stderr?.destroy()
      finish(code, false)
    })
    child.once('close', (code) => finish(code, false))
  })
}

export function realTools(env: NodeJS.ProcessEnv = process.env, systemBinDirs: string[] = DEFAULT_SYSTEM_BIN_DIRS): Tools {
  return {
    exec: (program: string, args: string[], o: ExecOptions = {}) => runProgram(program, args, o, env),
    locate(name: string): string | null {
      const searchPath = (env.PATH ?? '').split(path.delimiter).filter((dir) => dir !== '')
      for (const dir of [...searchPath, ...systemBinDirs]) {
        const candidate = path.join(dir, name)
        if (fs.existsSync(candidate)) return candidate
      }
      return null
    },
    print: (line = '') => { process.stdout.write(`${line}\n`) },
    columns: () => process.stdout.columns || undefined,
    stdinIsTerminal: () => process.stdin.isTTY === true,
    ask(question: string): Promise<string> {
      return new Promise((resolve) => {
        const rl = readline.createInterface({ input: process.stdin, output: process.stdout })
        let line: string | null = null
        rl.on('close', () => resolve(line ?? ''))
        rl.question(question, (answer) => {
          line = answer
          rl.close()
        })
      })
    },
  }
}
