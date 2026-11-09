// Types only: the contract between this piece and the rest of the product.

export type Os = 'linux' | 'darwin'

export type WslFacts = { version: 1 | 2; systemdRunning: boolean; container: boolean; distroName: string | null }

export type ExecResult = { code: number | null; stdout: string; stderr: string; notFound: boolean }
export type ExecOptions = { env?: NodeJS.ProcessEnv; cwd?: string; stdin?: string; timeoutMs?: number; inheritTerminal?: boolean }

/** How the program touches the system. Real in production; a stand-in in tests. */
export type Tools = {
  exec(program: string, args: string[], o?: ExecOptions): Promise<ExecResult>
  locate(name: string): string | null
  print(line?: string): void
  columns(): number | undefined
  stdinIsTerminal(): boolean
  ask(question: string): Promise<string>
}

export type Machine = {
  os: Os
  cpu: string
  env: NodeJS.ProcessEnv
  home: string
  account: string
  uid: number
  stateDir: string
  logDir: string
  apiPort: number
  localPort: number
  programDir: string
  daemonDir: string
  nodesDir: string
  nodeRecord: string
  commandFile: string
  serviceDir: string
  serviceFile: string
  selfDaemonDir: string
  terminal: boolean
  wsl: WslFacts | null
  tools: Tools
}

/** The Mac's service: the piece is told how to use it, and never touches launchd itself. */
export type MacService = {
  label: string
  startLine(m: Machine): string
  restartLine(m: Machine): string
  enableLine(m: Machine): string
  errorLog(m: Machine): string
  screenSession(m: Machine): Promise<{ ok: boolean; why: string }>
  install(m: Machine, nodePath: string): Promise<void>
  remove(m: Machine): Promise<string[]>
  state(m: Machine): Promise<ServiceFacts>
}

export type ServiceFacts = { installed: boolean; enabled: boolean; active: boolean; pid: number | null }

export type CliHost = {
  version: string
  selfDaemonDir: string
  systemBinDirs: string[]
  stateDirs(os: Os, env: NodeJS.ProcessEnv, home: string): { state: string; logs: string }
  binDirFor(home: string): string
  serviceDirFor(os: Os, env: NodeJS.ProcessEnv, home: string): string
  serviceFileName(os: Os): string
  machineNoun(os: Os): string
  shellFile(os: Os, loginShell: string | undefined, env: NodeJS.ProcessEnv, home: string): { name: string } | null
  claudeLocations(os: Os, home: string): string[]
  isPublicIpv4(address: string): boolean
  wslBehindRouter(version: 1 | 2, networking: string | null): boolean
  isWindowsPath(path: string): boolean
  wslFromKernel(env: NodeJS.ProcessEnv, readKernelVersion?: () => string): { version: 1 | 2 } | null
  runningInContainer(env: NodeJS.ProcessEnv, exists: (p: string) => boolean): boolean
  releasesUrl: string
  sdkInfo(daemonDir: string): { installed: boolean; version: string | null }
  mac: MacService
  runDaemon(): Promise<void>
  runDebugCommand(m: Machine, flags: CommandFlags, words: string[]): Promise<number>
  clientLogs: { list(stateDir: string): ClientLogRow[]; lines(rows: ClientLogRow[], stateDir: string): string[] }
}

export type ClientLogRow = { device: string; deviceName: string | null; path: string; name: string; size: number; at: number }
export type CommandFlags = Record<string, string | boolean>
export type CheckRow = { name: string; mark: 'ok' | 'warn' | 'fail' | 'info'; text: string; fix?: string }

export type Mark = CheckRow['mark'] | 'doing'

export type ParsedCommand = { command: string; flags: CommandFlags; words: string[] }

export type CommandExtra = { listenersOn?: (port: number) => string[] | null }

export type LingerResult = 'already-on' | 'turned-on' | 'needs-admin' | 'no-loginctl'

export type IntegrationState = {
  hooks: { installed: boolean }
  statusLine: { installed: boolean; supported: boolean }
  shell: { installed: boolean; supported: boolean }
}

export type QrLevel = 'L' | 'M' | 'Q' | 'H'
export type QrCode = { version: number; size: number; level: QrLevel; mask: number; dark: boolean[][] }

export type CodexFacts = {
  available: boolean; enabled: boolean; connected: boolean; version: string | null; min: string; path: string | null
  problem: string | null; account: { signedIn: boolean; type: string | null; planType: string | null } | null
}

export type ClaudeLogin = { loggedIn: boolean; plan: string | null }
