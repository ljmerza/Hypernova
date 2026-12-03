import * as fs from 'node:fs'
import * as path from 'node:path'

export type WindowHost = {
  /** The server's state folder. */
  supportDir: string
  /** The Node program running the server, and the `hn` tool's script, both absolute paths. */
  nodePath: string
  hnScript: string
  /** The server's own environment (HYPERNOVA_SUPPORT and HYPERNOVA_LOGS are read from it). */
  env: Record<string, string | undefined>
  /** Claude Code's program, or null when it isn't installed. */
  findClaude(): string | null
  /** This machine can open terminal windows (a Mac); and the error to throw when it can't. */
  canOpenWindows(): boolean
  unavailable(): Error
  /** The terminal app the person uses, as a setting (null when unknown). */
  terminalApp(): string | null
  /** Holder [termId] as the server knows it right now, or null when it doesn't. */
  holder(termId: string): { app: string | null; socket: string | null; windows: number } | null
  /** Runs [file] with [args] (never through a shell), [timeoutMs] at most; resolves with its standard output, rejects with an Error whose message is its trimmed standard error, else the failure's own message. */
  run(file: string, args: string[], timeoutMs: number): Promise<string>
  /** A path exists (used for apps and sockets: tests answer for paths they can't create). */
  exists(path: string): boolean
  /** A process with this pid is alive. */
  alive(pid: number): boolean
  /** The server's log: one line, the parts joined by spaces (an Error as its stack). */
  log(...parts: unknown[]): void
}

export type Windows = {
  /** `<supportDir>/bin/hn`. */
  hnPath: string
  writeHnBin(): void
  refreshClaudeCommands(): void
  openOnMac(termId: string): Promise<{ app: string; already: boolean }>
}

type AppKey = 'alacritty' | 'terminal' | 'iterm' | 'ghostty' | 'wezterm' | 'kitty'

const WINDOW_PROGRAMS: Record<AppKey, { name: string; bundles: string[] }> = {
  alacritty: { name: 'Alacritty', bundles: ['/Applications/Alacritty.app'] },
  terminal: {
    name: 'Terminal',
    bundles: ['/System/Applications/Utilities/Terminal.app', '/Applications/Utilities/Terminal.app'],
  },
  iterm: { name: 'iTerm', bundles: ['/Applications/iTerm.app'] },
  ghostty: { name: 'Ghostty', bundles: ['/Applications/Ghostty.app'] },
  wezterm: { name: 'WezTerm', bundles: ['/Applications/WezTerm.app'] },
  kitty: { name: 'kitty', bundles: ['/Applications/kitty.app'] },
}

/** Order and patterns used to recognise the terminal app running right now (from `ps -axo comm=`). */
const RUNNING: [AppKey, string[]][] = [
  ['alacritty', ['Alacritty.app']],
  ['iterm', ['iTerm.app', 'iTerm2.app']],
  ['ghostty', ['Ghostty.app']],
  ['wezterm', ['WezTerm.app']],
  ['kitty', ['kitty.app']],
  ['terminal', ['Terminal.app']],
]

const OPEN = '/usr/bin/open'
const PS = '/bin/ps'
const GETCONF = '/usr/bin/getconf'
const RUN_MS = 10_000
const QUICK_MS = 3_000
const HELP_MS = 15_000
const AGAIN_MS = 400
const OLD_AFTER_MS = 60_000

const HN_COMMENT = "# Hypernova's shared terminals (written by the Hypernova daemon; `hn` for help)."

/** Single-quotes [s] for POSIX sh: every byte comes through as it is, nothing is expanded. */
export function shQuote(s: string): string {
  return "'" + s.replace(/'/g, "'\\''") + "'"
}

/** The `hn` command file's text for the given paths and environment. */
export function hnScriptText(nodePath: string, hnScript: string, env: Record<string, string | undefined>): string {
  const lines = ['#!/bin/sh', HN_COMMENT]
  for (const name of ['HYPERNOVA_SUPPORT', 'HYPERNOVA_LOGS']) {
    const value = env[name]
    if (value !== undefined && value !== '') lines.push(`export ${name}=${shQuote(value)}`)
  }
  lines.push(
    `hn_node=${shQuote(nodePath)}`,
    `hn_script=${shQuote(hnScript)}`,
    'if [ ! -x "$hn_node" ] || [ ! -f "$hn_script" ]; then',
    '  exit 97',
    'fi',
    'exec "$hn_node" --disable-warning=ExperimentalWarning "$hn_script" "$@"',
  )
  return lines.join('\n') + '\n'
}

/** Subcommand names from Claude Code's `--help` text, in order, without repeats. */
export function parseClaudeCommands(help: string): string[] {
  const lines = help.split(/\r?\n/)
  const start = lines.findIndex((line) => line.startsWith('Commands:'))
  if (start < 0) return []
  const names: string[] = []
  for (const line of lines.slice(start + 1)) {
    const m = /^  ([a-z][a-z0-9_|-]*)/.exec(line)
    if (!m) continue
    for (const name of m[1].split('|')) {
      if (name !== '' && !names.includes(name)) names.push(name)
    }
  }
  return names
}

/** The `.command` file's text: clear the screen, then become [argv]. */
export function commandFileText(argv: string[]): string {
  return '#!/bin/sh\n' + "printf '\\033[3J\\033[H\\033[2J'\n" + 'exec ' + argv.map(shQuote).join(' ') + '\n'
}

/** Writes [text] to [file] with [mode], replacing it atomically (a shell may be running the old one). */
function writeReplacing(file: string, text: string, mode: number): void {
  const tmp = `${file}.tmp-${process.pid}-${Math.random().toString(36).slice(2)}`
  try {
    fs.writeFileSync(tmp, text, { mode })
    fs.chmodSync(tmp, mode)
    fs.renameSync(tmp, file)
  } catch (err) {
    try {
      fs.rmSync(tmp, { force: true })
    } catch {}
    throw err
  }
}

function httpError(message: string, status: number): Error & { status: number } {
  return Object.assign(new Error(message), { status })
}

const sleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms))

function knownKey(value: string | null | undefined): AppKey | null {
  if (typeof value !== 'string') return null
  const key = value.trim().toLowerCase()
  return Object.hasOwn(WINDOW_PROGRAMS, key) ? (key as AppKey) : null
}

export function openWindows(host: WindowHost): Windows {
  const hnPath = path.join(host.supportDir, 'bin', 'hn')

  function writeHnBin(): void {
    fs.mkdirSync(path.dirname(hnPath), { recursive: true })
    writeReplacing(hnPath, hnScriptText(host.nodePath, host.hnScript, host.env), 0o755)
  }

  function refreshClaudeCommands(): void {
    const claude = host.findClaude()
    if (!claude) return
    let pending: Promise<string>
    try {
      pending = host.run(claude, ['--help'], HELP_MS)
    } catch {
      return
    }
    pending.then(
      (help) => {
        const names = parseClaudeCommands(String(help))
        if (names.length === 0) return
        try {
          writeReplacing(path.join(host.supportDir, 'claude-commands.json'), JSON.stringify(names) + '\n', 0o644)
        } catch {
          // Nothing to do: the previous list (if any) stays.
        }
      },
      () => {},
    )
  }

  function installedBundle(key: AppKey): string | null {
    for (const bundle of WINDOW_PROGRAMS[key].bundles) if (host.exists(bundle)) return bundle
    return null
  }

  async function runningApp(): Promise<AppKey | null> {
    let out: string
    try {
      out = String(await host.run(PS, ['-axo', 'comm='], QUICK_MS))
    } catch {
      return null
    }
    for (const [key, patterns] of RUNNING) if (patterns.some((p) => out.includes(p))) return key
    return null
  }

  async function chooseApp(holderApp: string | null): Promise<{ key: AppKey; bundle: string }> {
    const candidates: (() => Promise<string | null> | string | null)[] = [
      () => holderApp,
      () => host.terminalApp(),
      () => runningApp(),
    ]
    for (const candidate of candidates) {
      const key = knownKey(await candidate())
      if (!key) continue
      const bundle = installedBundle(key)
      if (bundle) return { key, bundle }
    }
    return { key: 'terminal', bundle: installedBundle('terminal') ?? WINDOW_PROGRAMS.terminal.bundles[0] }
  }

  async function bringForward(bundle: string): Promise<void> {
    try {
      await host.run(OPEN, ['-a', bundle], RUN_MS)
    } catch {}
  }

  async function findAlacrittySocket(holderSocket: string | null): Promise<string | null> {
    if (holderSocket && host.exists(holderSocket)) return holderSocket
    let dir: string
    try {
      dir = String(await host.run(GETCONF, ['DARWIN_USER_TEMP_DIR'], QUICK_MS)).trim()
    } catch {
      return null
    }
    if (!dir) return null
    let entries: string[]
    try {
      entries = fs.readdirSync(dir)
    } catch {
      return null
    }
    const found = entries
      .map((name) => ({ name, m: /^Alacritty-(\d+)\.sock$/.exec(name) }))
      .filter((e) => e.m !== null)
      .map((e) => ({ name: e.name, pid: Number(e.m![1]) }))
      .filter((e) => Number.isSafeInteger(e.pid) && e.pid > 0)
      .sort((a, b) => b.pid - a.pid)
    for (const e of found) if (host.alive(e.pid)) return path.join(dir, e.name)
    return null
  }

  function writeCommandFile(termId: string, argv: string[]): string {
    const dir = path.join(host.supportDir, 'run')
    if (!fs.existsSync(dir)) {
      fs.mkdirSync(dir, { recursive: true, mode: 0o700 })
      fs.chmodSync(dir, 0o700)
    }
    try {
      const now = Date.now()
      for (const name of fs.readdirSync(dir)) {
        const file = path.join(dir, name)
        try {
          const st = fs.lstatSync(file)
          if (!st.isDirectory() && now - st.mtimeMs > OLD_AFTER_MS) fs.unlinkSync(file)
        } catch {}
      }
    } catch {}
    const safeId = termId.replace(/[^A-Za-z0-9._-]/g, '_')
    const file = path.join(dir, `attach-${safeId}.command`)
    writeReplacing(file, commandFileText(argv), 0o700)
    return file
  }

  async function openWith(
    key: AppKey,
    bundle: string,
    termId: string,
    holderSocket: string | null,
  ): Promise<void> {
    const argv = [hnPath, 'attach', termId]
    switch (key) {
      case 'alacritty': {
        const socket = await findAlacrittySocket(holderSocket)
        if (socket) {
          const bin = path.join(bundle, 'Contents', 'MacOS', 'alacritty')
          const args = ['msg', '--socket', socket, 'create-window', '-e', ...argv]
          try {
            await host.run(bin, args, RUN_MS)
          } catch {
            await sleep(AGAIN_MS)
            await host.run(bin, args, RUN_MS)
          }
        } else {
          await host.run(OPEN, ['-na', bundle, '--args', '-e', ...argv], RUN_MS)
        }
        await bringForward(bundle)
        return
      }
      case 'ghostty':
      case 'kitty':
        await host.run(OPEN, ['-na', bundle, '--args', '-e', ...argv], RUN_MS)
        return
      case 'wezterm':
        await host.run(OPEN, ['-na', bundle, '--args', 'start', '--', ...argv], RUN_MS)
        return
      case 'terminal':
      case 'iterm': {
        const file = writeCommandFile(termId, argv)
        await host.run(OPEN, ['-a', bundle, file], RUN_MS)
        return
      }
    }
  }

  async function openOnMac(termId: string): Promise<{ app: string; already: boolean }> {
    if (!host.canOpenWindows()) throw host.unavailable()
    const holder = host.holder(termId)
    if (!holder) throw httpError('That session isn’t running in a shared terminal any more.', 404)

    const { key, bundle } = await chooseApp(holder.app)

    if (holder.windows > 0) {
      await bringForward(bundle)
      return { app: WINDOW_PROGRAMS[key].name, already: true }
    }

    let used: AppKey = key
    try {
      await openWith(key, bundle, termId, holder.socket)
    } catch (err) {
      host.log('open on mac failed with', key, err)
      if (key === 'terminal') throw httpError('Couldn’t open a terminal window on the Mac.', 500)
      used = 'terminal'
      const terminalBundle = installedBundle('terminal') ?? WINDOW_PROGRAMS.terminal.bundles[0]
      await openWith('terminal', terminalBundle, termId, holder.socket)
    }
    host.log('opened shared terminal', termId, 'in', used)
    return { app: WINDOW_PROGRAMS[used].name, already: false }
  }

  return { hnPath, writeHnBin, refreshClaudeCommands, openOnMac }
}
