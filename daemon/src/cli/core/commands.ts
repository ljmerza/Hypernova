import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import type { CheckRow, CliHost, CodexFacts, CommandExtra, CommandFlags, Machine, ParsedCommand } from './contract.ts'
import { applyIntegration, claudeAgentsDefault, fetchClaude, locateClaude, readClaudeLogin, readClaudeVersion } from './agents.ts'
import { allChecks, restartLine, startLine } from './checks.ts'
import { CODEX_INSTALL_FIX, codexRows } from './codex.ts'
import { DaemonCallError, daemonCall, daemonHealth, waitUntilAnswering } from './daemon-client.ts'
import { recordedNodePath, settleNode } from './node-runtime.ts'
import { boldText, machineDisplayName, printCheckRow, printRow, tildePath } from './output.ts'
import { placeDaemonFiles } from './program.ts'
import { makeQrCode, qrTextLines } from './qr.ts'
import { SERVICE_NAME, installUserService, isOurCommandFile, lingerIsOn, removeUserService, userManagerReady, userServiceFacts, writeCommandFile } from './service.ts'
import { sleep, timing } from './timing.ts'
import { readWslNetworking, wslBehindNatFor, wslPairingHint, wslSystemdFix } from './wsl.ts'

type CliVerb = (m: Machine, host: CliHost, flags: CommandFlags, words: string[], extra?: CommandExtra) => Promise<number>

export const HELP_TEXT = `hypernova: the Hypernova server, which runs Claude Code and Codex sessions for your phone and desktop

  hypernova setup       install or repair what this server needs: Node.js 24, Claude Code,
                        the hooks, the shell integration and the service (--no-claude, --from <dir>)
  hypernova pair        print a QR code that pairs the Hypernova app with this server (--no-wait)
  hypernova status      what's running, how clients reach it, and which devices are paired (--json)
  hypernova doctor      run every check, and say how to fix each one that fails (--json)
  hypernova logs        print the daemon's log (-n <lines>, -f to follow, --terminals: the shared
                        terminals' log, --debug: the debug log)
  hypernova debug on|off|status|bundle
                        a separate, detailed log that switches itself off after 24 hours
                        (on --hours <n>); bundle: one scrubbed file to share (--out <file>)
  hypernova client-logs debug logs that phones and desktop apps sent here, newest first, with
                        their paths (--latest: only the newest one's path; --json)
  hypernova codex [on|off]
                        show what Codex support finds here, or switch it on or off
  hypernova lan on|off  let devices on the same network connect directly
  hypernova auto-update [on|off]
                        install new releases on its own (on until you turn it off)
  hypernova uninstall   remove Hypernova from this server (--purge: also forget paired phones
                        and settings; --yes)
  hypernova run         run the daemon in this terminal (for containers and debugging)

Shared terminals: \`claude\` (and \`codex\`, when it's on) started in your shell runs where your phone can see it; hn ls, hn attach.
Docs: docs/LINUX.md in https://github.com/ljmerza/Hypernova
`

function printHelp(m: Machine): void {
  // One block: the text without its final newline, which print adds.
  m.tools.print(HELP_TEXT.slice(0, -1))
}

function message(e: unknown): string {
  return e instanceof Error ? e.message : String(e)
}

function userShell(m: Machine): string | undefined {
  try {
    const s = os.userInfo().shell
    if (s) return s
  } catch { /* below */ }
  return m.env.SHELL
}

export function shellStartupFile(m: Machine, host: CliHost): string {
  return host.shellFile(m.os, userShell(m), m.env, m.home)?.name ?? '~/.bashrc'
}

function localBinOnPath(m: Machine): boolean {
  const want = path.join(m.home, '.local', 'bin')
  return (m.env.PATH ?? '').split(path.delimiter).some((d) => d === want || d === want + '/')
}

// ---------------------------------------------------------------- setup

export async function cmdSetup(m: Machine, host: CliHost, flags: CommandFlags, _words: string[] = []): Promise<number> {
  const p = (s?: string) => m.tools.print(s)
  const mac = m.os === 'darwin'
  const doing = (s: string) => printRow(m, 'doing', s)
  let failed = false

  p(boldText(m, `Hypernova setup on ${m.account}@${machineDisplayName()}`))
  p()

  // 1. Node.js.
  let node: string
  try {
    const r = await settleNode(m, doing)
    node = r.node
    printRow(m, 'ok', `Node.js ${r.version}${r.downloaded ? ' (downloaded from nodejs.org, checksum verified)' : ''} · ${tildePath(m, r.node)}`)
  } catch (e) {
    printRow(m, 'fail', 'Node.js 24 isn’t available.', message(e))
    return 1
  }

  // 2. The daemon's files and the command.
  const from = typeof flags.from === 'string' ? path.resolve(flags.from) : m.selfDaemonDir
  try {
    const placed = await placeDaemonFiles(m, node, from, doing)
    printRow(m, 'ok', `The daemon${placed.copied ? ' installed' : ''} in ${tildePath(m, m.daemonDir)} · shared terminals ready${placed.built ? ' (terminal module built)' : ''}`)
  } catch (e) {
    printRow(m, 'fail', 'The daemon couldn’t be installed.', message(e))
    return 1
  }
  writeCommandFile(m, node)
  if (localBinOnPath(m)) {
    printRow(m, 'ok', `The hypernova command · ${tildePath(m, m.commandFile)}`)
  } else {
    printRow(m, 'warn', `The hypernova command · ${tildePath(m, m.commandFile)}`, mac
      ? 'Not on your PATH yet: open a new terminal (the block setup adds to ~/.zshrc puts ~/.local/bin there; with another shell, add it yourself), or run it by its full path.'
      : 'Not on your PATH yet: log in again (Ubuntu adds ~/.local/bin at login), or run it by its full path.')
  }

  // 3. Claude Code.
  let claude = locateClaude(m, host)
  if (!claude && flags['no-claude']) {
    printRow(m, 'warn', 'Claude Code isn’t installed (skipped).', 'curl -fsSL https://claude.ai/install.sh | bash')
  } else if (!claude) {
    doing('Installing Claude Code with Anthropic’s installer (claude.ai/install.sh)…')
    try {
      claude = await fetchClaude(m, host)
    } catch (e) {
      printRow(m, 'fail', 'Claude Code couldn’t be installed.', message(e))
      failed = true
    }
  }
  if (claude) {
    const version = await readClaudeVersion(m, claude)
    printRow(m, 'ok', `Claude Code ${version ? version + ' ' : ''}· ${tildePath(m, claude)}`)
  }
  let agents: 'set' | 'kept' | null = null
  try {
    agents = claudeAgentsDefault(m)
    if (agents === 'set') {
      printRow(m, 'ok', 'Sessions run in claude agents (Claude Code’s background sessions). To turn it off: Settings → Agents & providers in the app.')
    }
  } catch (e) {
    printRow(m, 'warn', 'Couldn’t turn on sessions in claude agents.', message(e))
  }

  // 4. The service.
  let running = false
  if (flags['no-service']) {
    printRow(m, 'info', 'The service: skipped (--no-service).')
  } else if (mac) {
    const screen = await host.mac.screenSession(m)
    if (!screen.ok) {
      printRow(m, 'warn', `Nobody is logged in at this Mac’s screen, so there’s no service yet: ${screen.why}`,
        'Log in at the screen (System Settings → Users & Groups → Automatic login, for a Mac that should come back by itself after a restart), then run hypernova setup again.\nUntil then: hypernova run, in a terminal you keep open.')
    } else {
      const label = host.mac.label
      try {
        await host.mac.install(m, node)
        if (await waitUntilAnswering(m, timing.serviceAnswerMs)) {
          running = true
          printRow(m, 'ok', `The service: ${label}, running, starts when you log in`)
        } else {
          printRow(m, 'fail', `${label} started but doesn’t answer.`, `hypernova logs shows why, and ${tildePath(m, host.mac.errorLog(m))} what the daemon couldn’t log.`)
          failed = true
        }
      } catch (e) {
        printRow(m, 'fail', 'The service couldn’t be installed.',
          `${message(e)}\nIf macOS turned it off: System Settings → General → Login Items & Extensions, under Allow in the Background. Over ssh, run hypernova setup in a terminal at the screen instead.`)
        failed = true
      }
    }
  } else {
    const wsl = m.wsl
    const wslNoSystemd = Boolean(wsl && !wsl.container && wsl.version === 2 && !wsl.systemdRunning)
    if (wsl && wslNoSystemd) {
      printRow(m, 'warn', 'WSL doesn’t run systemd here, so there’s no service yet: Hypernova would stop with the terminal it runs in.',
        `${wslSystemdFix(wsl)}\nUntil then: hypernova run, in a terminal you keep open.`)
    } else {
      const ready = await userManagerReady(m, host)
      if (!ready.ok && m.tools.locate('systemctl') === null) {
        printRow(m, 'warn', `No systemd user service here: ${ready.why}`, 'Start the daemon with: hypernova run   (a container’s command does this)')
      } else if (!ready.ok) {
        printRow(m, 'warn', `systemd’s user manager isn’t running for ${m.account}: ${ready.why}`,
          `Turn on lingering, which starts it: sudo loginctl enable-linger ${m.account}\nor log in as ${m.account} over ssh; then run hypernova setup again.`)
      } else {
        if (ready.linger === 'needs-admin') {
          printRow(m, 'warn', 'Lingering is off: the service would stop when you log out.', `Turn it on: sudo loginctl enable-linger ${m.account}`)
        }
        try {
          await installUserService(m, node)
          if (await waitUntilAnswering(m, timing.serviceAnswerMs)) {
            running = true
            const lingering = ready.linger === 'already-on' || ready.linger === 'turned-on'
            printRow(m, 'ok', `The service: ${SERVICE_NAME}, running, starts at boot${lingering ? ' with nobody logged in' : ''}`)
          } else {
            printRow(m, 'fail', `${SERVICE_NAME} started but doesn’t answer.`, 'hypernova logs shows why.')
            failed = true
          }
        } catch (e) {
          printRow(m, 'fail', 'The service couldn’t be installed.', message(e))
          failed = true
        }
      }
    }
  }
  if (!running) running = (await daemonHealth(m.localPort, 1500)) !== null
  if (agents === 'set' && running) {
    try { await daemonCall(m, 'POST', '/local/settings', { claudeAgents: true }) } catch { /* ignored */ }
  }

  // 5. The integration.
  if (flags['no-integration']) {
    printRow(m, 'info', 'The integration: left for the first start (--no-integration).')
  } else {
    try {
      const state = await applyIntegration(m, true)
      const supported = Boolean(state?.shell?.supported)
      const text = `Hooks and the status line in Claude Code’s settings${supported ? `; the claude function in ${shellStartupFile(m, host)}` : ''}`
      printRow(m, state?.hooks?.installed ? 'ok' : 'warn', text,
        supported ? undefined : 'Your login shell isn’t bash or zsh, so `claude` stays plain; sessions from the phone are shared all the same.')
    } catch (e) {
      printRow(m, 'fail', 'The integration couldn’t be installed.', message(e))
      failed = true
    }
  }

  // 6. Codex.
  let cx: CodexFacts | null | undefined
  if (running) {
    try {
      const st = await daemonCall(m, 'GET', '/local/status', undefined, 15000)
      cx = st && typeof st === 'object' ? st.codex : undefined
    } catch { cx = undefined }
  }
  if (cx === null) {
    printRow(m, claude ? 'info' : 'warn', claude ? 'Codex isn’t installed (optional).' : 'Neither Claude Code nor Codex is installed.', `For Codex: ${CODEX_INSTALL_FIX}`)
  } else if (cx && typeof cx === 'object') {
    for (const row of codexRows(cx, !claude)) printCheckRow(m, row)
  }

  // 7. What's left.
  p()
  const auth = claude ? await readClaudeLogin(m, claude) : null
  const items: string[] = []
  if (auth?.loggedIn === false) items.push(`Sign in to Claude: run \`claude\` once on this ${host.machineNoun(m.os)} and follow its steps.`)
  if (cx?.present && !cx.isOn) items.push('Use Codex too: hypernova codex on')
  if (m.wsl && !m.wsl.container) {
    items.push('Keep WSL running for the phone: instanceIdleTimeout=-1 under [general] in %UserProfile%\\.wslconfig on Windows (docs/INSTALL.md, “Windows (experimental)”).')
  }
  items.push(m.wsl ? 'Pair your phone: hypernova pair (WSL keeps this PC off the Wi‑Fi unless its networking is mirrored)' : 'Pair your phone: hypernova pair')
  items.push('Check everything: hypernova doctor')
  p(boldText(m, failed ? 'Setup finished with problems (above). Then:' : 'Done. Next:'))
  items.forEach((t, i) => p(`  ${i + 1}. ${t}`))
  return failed ? 1 : 0
}

export async function cmdIntegrate(m: Machine, _host: CliHost, _flags: CommandFlags, _words: string[] = []): Promise<number> {
  try {
    await applyIntegration(m, true)
    return 0
  } catch (e) {
    m.tools.print(`hypernova: ${message(e)}`)
    return 1
  }
}

// ---------------------------------------------------------------- pair

function toMillis(v: unknown): number {
  if (typeof v === 'number') return v
  if (typeof v === 'string') {
    const n = Date.parse(v)
    if (!Number.isNaN(n)) return n
    if (/^\d+$/.test(v)) return Number(v)
  }
  return NaN
}

function deviceIds(answer: any): string[] {
  const list = answer && Array.isArray(answer.devices) ? answer.devices : []
  return list.map((d: any) => String(d?.id))
}

export async function cmdPair(m: Machine, host: CliHost, flags: CommandFlags, _words: string[] = []): Promise<number> {
  const p = (s?: string) => m.tools.print(s)
  if (!(await daemonHealth(m.localPort, 2000))) {
    printRow(m, 'fail', 'The daemon isn’t running.', `${startLine(m, host)}   (or hypernova run), then hypernova pair`)
    return 1
  }
  let baseline: Set<string>
  let answer: any
  try {
    baseline = new Set(deviceIds(await daemonCall(m, 'GET', '/local/devices')))
    answer = await daemonCall(m, 'POST', '/local/pair/start', {})
  } catch (e) {
    printRow(m, 'fail', 'The daemon couldn’t make a pairing code.', message(e))
    return 1
  }
  const link = String(answer?.link ?? '')
  let lan: string | null = null
  try {
    if (typeof answer?.appLink === 'string') lan = new URL(answer.appLink).searchParams.get('lan') || null
  } catch { lan = null }
  p()

  // The way in.
  const hint = m.wsl ? wslPairingHint(m, host, m.wsl, await readWslNetworking(m)) : null
  if (hint?.mark === 'warn' || !lan) {
    if (hint && hint.mark === 'warn') printRow(m, 'warn', hint.text, hint.fix)
    else printRow(m, 'warn', 'The local network route is off, so a phone has no way in yet.', 'hypernova lan on   (only on a network you trust)')
    p()
  } else if (hint) {
    printRow(m, hint.mark, hint.text, hint.fix)
    p()
  }

  // The app.
  if (answer?.download) {
    const download = String(answer.download)
    let st: any = undefined
    try { st = await daemonCall(m, 'GET', '/local/status', undefined, 15000) } catch { st = undefined }
    if (st && typeof st === 'object' && 'apk' in st && st.apk === null) {
      p(`The app, if the phone doesn’t have it yet: hypernova-client-<tag>-android.apk from ${host.releasesUrl}`)
      p()
    } else if (!download.includes('//10.0.2.2:') && !download.includes('//10.0.2.2/')) {
      p(`The app, if the phone doesn’t have it yet: ${download}`)
      p()
    }
  }

  // The code.
  let drawn = false
  if (!flags['no-qr']) {
    const code = makeQrCode(link, 'M')
    const cols = m.tools.columns()
    const need = code.size + 6
    if (m.terminal && cols !== undefined && cols < need) {
      p(`This window is ${cols} columns wide; the code needs ${need}. Widen it (or zoom out) to scan it, or paste the link below.`)
      p()
    } else {
      for (const line of qrTextLines(code, { quiet: 2, ansi: m.terminal })) p(`  ${line}`)
      p()
      drawn = true
    }
  }
  if (drawn) {
    p('On the phone, open Hypernova and tap Scan, on this network or over your VPN into it.')
    if (link.startsWith('https://')) {
      p('Or use the phone’s own camera: the browser warns once about this server’s certificate (Advanced, then Proceed), and the page opens Hypernova, which asks first.')
    }
  }
  p('To paste instead, in Hypernova (Paste pairing link) or on a computer:')
  p(`  ${link}`)
  const expiresAt = toMillis(answer?.expiresAt)
  const minutes = Math.max(1, Math.round((expiresAt - Date.now()) / 60000) || 1)
  const until = new Date(expiresAt)
  const hhmm = Number.isNaN(until.getTime()) ? '--:--' : `${String(until.getHours()).padStart(2, '0')}:${String(until.getMinutes()).padStart(2, '0')}`
  p(`It works once, for ${minutes} minutes (until ${hhmm}).`)

  if (flags['no-wait'] || flags['no-wait-phone']) return 0
  p()
  p('Waiting for the phone… (Ctrl+C to stop; the code stays good until it runs out)')
  while (Date.now() < expiresAt) {
    await sleep(Math.max(0, Math.min(timing.pairPollMs, expiresAt - Date.now())))
    try {
      const now = await daemonCall(m, 'GET', '/local/devices')
      const list = now && Array.isArray(now.devices) ? now.devices : []
      const fresh = list.find((d: any) => !baseline.has(String(d?.id)))
      if (fresh) {
        printRow(m, 'ok', `Paired with ${fresh.name}${fresh.model ? ` (${fresh.model})` : ''}.`)
        return 0
      }
    } catch { /* ignored while polling */ }
  }
  printRow(m, 'warn', 'The code ran out before a phone used it.', 'hypernova pair makes a new one.')
  return 1
}

// ---------------------------------------------------------------- status

// The account's state arrives under the wire's new words (the `Account.state` rows of the rename); the
// status line keeps printing the words it always printed.
const ACCOUNT_STATE_WORDS: Record<string, string> = {
  fine: 'ok', wrapping_up: 'finishing', capped: 'limited', signed_out: 'logged_out', credit_out: 'no_credit',
  plan_absent: 'no_subscription', paused_now: 'on_hold', unclear: 'unknown',
}

function accountStateWord(word: unknown): string {
  const w = String(word)
  return Object.hasOwn(ACCOUNT_STATE_WORDS, w) ? ACCOUNT_STATE_WORDS[w] : w
}

function statusRow(m: Machine, key: string, value: string): void {
  m.tools.print(`  ${key.padEnd(12)} ${value}`)
}

export async function cmdStatus(m: Machine, host: CliHost, flags: CommandFlags, _words: string[] = []): Promise<number> {
  const mac = m.os === 'darwin'
  const facts = mac ? await host.mac.state(m) : await userServiceFacts(m)
  const up = await daemonHealth(m.localPort, 2000)
  let st: any = null
  if (up) {
    try { st = await daemonCall(m, 'GET', '/local/status', undefined, 15000) } catch { st = null }
  }
  const claude = locateClaude(m, host)
  const auth = claude ? await readClaudeLogin(m, claude) : null
  const logFile = path.join(m.logDir, 'daemon.log')

  if (flags.json) {
    m.tools.print(JSON.stringify({
      running: Boolean(up),
      name: up?.name ?? null,
      service: facts,
      status: st,
      claude: claude ? { path: claude, signedIn: auth?.loggedIn ?? null, plan: auth?.plan ?? null } : null,
      logs: logFile,
    }, null, 2))
    return up ? 0 : 1
  }

  m.tools.print(boldText(m, `Hypernova${st?.daemonVersion ? ` ${st.daemonVersion}` : ''} on ${up?.name ?? machineDisplayName()}`))
  const label = mac ? host.mac.label : SERVICE_NAME
  let svcText: string
  if (!facts.installed) svcText = ', no service installed'
  else svcText = `, ${label} ${facts.active ? 'active' : 'stopped'}${facts.enabled ? (mac ? ', starts when you log in' : ', starts at boot') : ''}`
  if (!up) {
    statusRow(m, 'Daemon', `not running${svcText}`)
    m.tools.print()
    m.tools.print(`  Start it: ${startLine(m, host)} (or hypernova run). Why it stopped: hypernova logs`)
    return 1
  }
  statusRow(m, 'Daemon', `running${facts.pid ? ` (pid ${facts.pid})` : ''}${svcText}`)
  statusRow(m, 'Phone API', `127.0.0.1:${m.apiPort}`)
  if (st?.lan) {
    const addrs: string[] = Array.isArray(st.lan.ips) ? st.lan.ips : []
    statusRow(m, 'Local route', `port ${st.lan.listenOn}${addrs.length ? ` on ${addrs.join(', ')}` : ''}`)
  } else {
    statusRow(m, 'Local route', 'off')
  }
  if (!claude) {
    statusRow(m, 'Claude Code', 'not installed (hypernova setup)')
  } else {
    const version = st?.claude?.version || (await readClaudeVersion(m, claude)) || '?'
    let text = version
    if (auth) {
      if (auth.loggedIn) text += `, signed in${auth.plan ? ` (${auth.plan})` : ''}`
      else text += ', not signed in: run claude once'
    }
    statusRow(m, 'Claude Code', text)
  }
  if (st) {
    const c: CodexFacts | null | undefined = st.codex
    let codexText: string
    if (!c) codexText = 'not installed (optional: hypernova codex)'
    else if (!c.present) codexText = `${c.release ?? '?'}, too old: needs ${c.lower} (codex update)`
    else if (!c.isOn) codexText = `${c.release}, off for Hypernova (hypernova codex on)`
    else {
      codexText = `${c.release}, on`
      if (c.identity?.loggedIn === false) codexText += ', not signed in: codex login --device-auth'
      else if (c.identity?.loggedIn === true) codexText += ', signed in'
      if (c.issue) codexText += `; ${c.issue}`
    }
    statusRow(m, 'Codex', codexText)
    const parts: string[] = []
    if (st.hooks?.installed) parts.push('hooks')
    if (st.statusLine?.installed) parts.push('status line')
    if (st.shell?.installed) parts.push('claude function')
    statusRow(m, 'Integration', parts.length ? parts.join(', ') : 'not installed (hypernova setup)')
    const devices: any[] = Array.isArray(st.devices) ? st.devices : []
    statusRow(m, 'Devices', devices.length ? `${devices.length} paired (${devices.map((d) => d?.name).join(', ')})` : 'none yet (hypernova pair)')
    const sessions: any[] = Array.isArray(st.sessions) ? st.sessions : []
    if (sessions.length) {
      const count = (state: string) => sessions.filter((s) => s?.condition === state).length
      const groups: string[] = []
      for (const [n, words] of [[count('busy'), 'working'], [count('your_turn'), 'need you'], [count('resting'), 'idle']] as [number, string][]) {
        if (n > 0) groups.push(`${n} ${words}`)
      }
      const shared = sessions.filter((s) => s?.tty).length
      statusRow(m, 'Sessions', `${groups.length ? groups.join(', ') : `${sessions.length} open`}; ${shared} in shared terminals`)
    } else {
      statusRow(m, 'Sessions', 'none open')
    }
    if (st.account && st.account.condition !== 'fine') {
      statusRow(m, 'Account', `${accountStateWord(st.account.condition)}${st.account.content ? `: ${st.account.content}` : ''}`)
    }
  }
  statusRow(m, 'Log', tildePath(m, logFile))
  return 0
}

// ---------------------------------------------------------------- doctor

export async function cmdDoctor(m: Machine, host: CliHost, flags: CommandFlags, _words: string[] = [], extra?: CommandExtra): Promise<number> {
  const rows: CheckRow[] = await allChecks(m, host, { listenersOn: extra?.listenersOn })
  const bad = rows.filter((r) => r.mark === 'fail').length
  const warn = rows.filter((r) => r.mark === 'warn').length
  if (flags.json) {
    m.tools.print(JSON.stringify(rows, null, 2))
    return bad ? 1 : 0
  }
  m.tools.print(boldText(m, 'Hypernova doctor'))
  for (const r of rows) printCheckRow(m, r)
  m.tools.print()
  if (bad) m.tools.print(`${bad} problem${bad === 1 ? '' : 's'} to fix${warn ? `, ${warn} worth a look` : ''}.`)
  else if (warn) m.tools.print(`Working; ${warn} thing${warn === 1 ? '' : 's'} worth a look.`)
  else m.tools.print('All good.')
  return bad ? 1 : 0
}

// ---------------------------------------------------------------- logs

const TAIL_LIMIT = 4 * 1024 * 1024

function lastBytes(file: string): { text: string; size: number } {
  const fd = fs.openSync(file, 'r')
  try {
    const size = fs.fstatSync(fd).size
    const start = Math.max(0, size - TAIL_LIMIT)
    const buf = Buffer.alloc(size - start)
    let off = 0
    while (off < buf.length) {
      const n = fs.readSync(fd, buf, off, buf.length - off, start + off)
      if (n <= 0) break
      off += n
    }
    let text = buf.subarray(0, off).toString('utf8')
    if (start > 0) {
      // The first line read is likely cut; drop it.
      const nl = text.indexOf('\n')
      text = nl >= 0 ? text.slice(nl + 1) : ''
    }
    return { text, size: start + off }
  } finally {
    fs.closeSync(fd)
  }
}

export function lastLogLines(text: string, n: number): string[] {
  const lines = text.split('\n')
  if (lines.length && lines[lines.length - 1] === '') lines.pop()
  return lines.slice(-n)
}

/** Prints what's added to `file` from `from` on, until `signal` (if any) aborts. */
export async function followLog(m: Machine, file: string, from: number, o: { intervalMs?: number; signal?: AbortSignal } = {}): Promise<void> {
  let pos = from
  let partial = ''
  while (!o.signal?.aborted) {
    await sleep(o.intervalMs ?? timing.followMs)
    if (o.signal?.aborted) break
    let size: number
    try { size = fs.statSync(file).size } catch { continue }
    if (size < pos) { pos = 0; partial = '' }
    if (size === pos) continue
    const fd = fs.openSync(file, 'r')
    try {
      const buf = Buffer.alloc(size - pos)
      const n = fs.readSync(fd, buf, 0, buf.length, pos)
      pos += n
      partial += buf.subarray(0, n).toString('utf8')
    } finally {
      fs.closeSync(fd)
    }
    const lines = partial.split('\n')
    partial = lines.pop() ?? ''
    for (const line of lines) m.tools.print(line)
  }
}

export async function cmdLogs(m: Machine, _host: CliHost, flags: CommandFlags, _words: string[] = []): Promise<number> {
  const debug = Boolean(flags.debug)
  const file = path.join(m.logDir, debug ? 'debug.log' : flags.terminals ? 'terminals.log' : 'daemon.log')
  if (!fs.existsSync(file)) {
    m.tools.print(debug
      ? `No debug log yet at ${tildePath(m, file)}: hypernova debug on starts one.`
      : `No log yet at ${tildePath(m, file)}: the daemon hasn’t run here.`)
    return 1
  }
  const given = flags.n ?? flags.lines
  const asNumber = typeof given === 'string' ? Number(given) : NaN
  const n = Number.isFinite(asNumber) && asNumber !== 0 ? Math.max(1, Math.floor(asNumber)) : 100
  const { text, size } = lastBytes(file)
  for (const line of lastLogLines(text, n)) m.tools.print(line)
  if (flags.f || flags.follow) {
    await followLog(m, file, size, { signal: timing.followSignal })
  }
  return 0
}

// ---------------------------------------------------------------- client-logs

export async function cmdClientLogs(m: Machine, host: CliHost, flags: CommandFlags, _words: string[] = []): Promise<number> {
  const rows = host.clientLogs.list(m.stateDir)
  if (flags.json) {
    m.tools.print(JSON.stringify(rows, null, 2))
    return 0
  }
  if (flags.latest) {
    if (!rows.length) return 1
    m.tools.print(rows[0].path)
    return 0
  }
  for (const line of host.clientLogs.lines(rows, m.stateDir)) m.tools.print(line)
  return 0
}

// ---------------------------------------------------------------- lan, auto-update, codex

function daemonFailure(m: Machine, e: unknown): void {
  if (e instanceof DaemonCallError && e.status === 0) printRow(m, 'fail', 'The daemon isn’t running.')
  else printRow(m, 'fail', message(e))
}

export async function cmdLan(m: Machine, host: CliHost, _flags: CommandFlags, words: string[] = []): Promise<number> {
  const word = words[0]
  if (word !== 'on' && word !== 'off') {
    m.tools.print('hypernova lan on|off: the phone’s direct route on the same network (device certificates, private addresses only).')
    return 2
  }
  try {
    await daemonCall(m, 'POST', '/local/settings', { lanAccess: word === 'on' })
    const st = await daemonCall(m, 'GET', '/local/status')
    if (st?.lan) {
      const addrs: string[] = Array.isArray(st.lan.ips) ? st.lan.ips : []
      printRow(m, 'ok', `Local route on, port ${st.lan.listenOn}${addrs.length ? ` on ${addrs.join(', ')}` : ''}.`)
      if (m.wsl) {
        const networking = await readWslNetworking(m)
        if (wslBehindNatFor(host, m.wsl, networking)) {
          const container = m.wsl.container
          printRow(m, 'warn',
            `Behind ${container ? 'the container’s network' : 'WSL’s NAT network'} no phone can reach this port, and pairing links leave its addresses out.`,
            container
              ? 'hypernova lan off turns the route off again.'
              : 'Mirrored networking makes it reachable (docs/INSTALL.md, “Windows (experimental)”); hypernova lan off turns it off again.')
        }
      }
    } else {
      printRow(m, 'ok', 'Local route off.')
    }
    return 0
  } catch (e) {
    daemonFailure(m, e)
    return 1
  }
}

export async function cmdAutoUpdate(m: Machine, _host: CliHost, _flags: CommandFlags, words: string[] = []): Promise<number> {
  const word = words[0]
  if (word !== undefined && word !== 'on' && word !== 'off') {
    m.tools.print('hypernova auto-update [on|off]: this server installs newer Hypernova releases by itself; sessions keep running through its restart.')
    return 2
  }
  try {
    if (word !== undefined) await daemonCall(m, 'POST', '/local/settings', { autoUpdate: word === 'on' })
    const st = await daemonCall(m, 'GET', '/local/status')
    const u = st?.update
    if (!u) {
      printRow(m, 'fail', 'This daemon is too old to update itself.')
      return 1
    }
    if (u.automatic) printRow(m, 'ok', 'Auto-update is on: newer releases install themselves; sessions keep running through the restart.')
    else printRow(m, 'info', 'Auto-update is off.', 'hypernova auto-update on turns it on.')
    if (!u.present) printRow(m, u.automatic ? 'warn' : 'info', `Auto-update isn’t available here: ${u.cause}`)
    if (u.condition === 'setting_up' && u.aim) printRow(m, 'doing', `Installing ${u.aim}…`)
    if (u.failure) {
      const f = u.failure
      printRow(m, 'warn', `Updating to ${f.marker} failed${f.because ? `: ${f.because}` : ''}.`,
        f.remedy === null || f.remedy === undefined
          ? 'It won’t try that release again until auto-update is turned off and on.'
          : `It tries again after ${new Date(f.remedy).toLocaleString()}.`)
    }
    if (u.previous) printRow(m, 'info', `Last updated itself from ${u.previous.startPoint} to ${u.previous.toward}, ${new Date(u.previous.moment).toLocaleString()}.`)
    return 0
  } catch (e) {
    daemonFailure(m, e)
    return 1
  }
}

export async function cmdCodex(m: Machine, host: CliHost, _flags: CommandFlags, words: string[] = []): Promise<number> {
  const word = words[0]
  if (word !== undefined && word !== 'on' && word !== 'off') {
    m.tools.print('hypernova codex [on|off]: OpenAI’s Codex for Hypernova: what’s found here, or turn it on or off.')
    return 2
  }
  try {
    let st = await daemonCall(m, 'GET', '/local/status', undefined, 15000)
    const alone = !st?.claude?.path
    if (word === 'on' && !st?.codex?.present) {
      for (const row of codexRows(st?.codex, alone)) printRow(m, 'fail', row.text, row.fix)
      return 1
    }
    if (word !== undefined) {
      await daemonCall(m, 'POST', '/local/settings', { codex: word === 'on' }, 15000)
      if (word === 'on') {
        try { await daemonCall(m, 'POST', '/api/codex-engine/recheck', undefined, 20000) } catch { /* ignored */ }
      }
      st = await daemonCall(m, 'GET', '/local/status', undefined, 15000)
    }
    for (const row of codexRows(st?.codex, alone)) printCheckRow(m, row)
    if (word === 'on' && st?.shell?.installed) {
      printRow(m, 'info', `\`codex\` in a new terminal runs in a shared terminal your phone can see (${shellStartupFile(m, host)}).`)
    }
    return 0
  } catch (e) {
    if (e instanceof DaemonCallError && e.status === 0) printRow(m, 'fail', 'The daemon isn’t running.', `${startLine(m, host)}   (or: hypernova run)`)
    else printRow(m, 'fail', message(e))
    return 1
  }
}

// ---------------------------------------------------------------- uninstall

function isUnder(child: string, parent: string): boolean {
  const rel = path.relative(path.resolve(parent), path.resolve(child))
  return rel !== '' && !rel.startsWith('..') && !path.isAbsolute(rel)
}

export async function cmdUninstall(m: Machine, host: CliHost, flags: CommandFlags, _words: string[] = []): Promise<number> {
  const mac = m.os === 'darwin'
  const purge = Boolean(flags.purge)
  if (!flags.yes) {
    if (!m.tools.stdinIsTerminal()) {
      m.tools.print('Uninstall asks first, and there is no terminal to ask in. Run it with --yes to remove Hypernova without asking (add --purge for the paired phones and settings too).')
      return 1
    }
    const what = purge ? 'Hypernova, its paired phones and settings' : 'Hypernova (its paired phones and settings stay)'
    const answer = (await m.tools.ask(`Remove ${what} from this ${host.machineNoun(m.os)}? [y/N] `)).trim().toLowerCase()
    if (answer !== 'y' && answer !== 'yes') {
      m.tools.print('Nothing removed.')
      return 1
    }
  }
  const notes: string[] = []

  try {
    await applyIntegration(m, false)
    printRow(m, 'ok', 'Hooks, status line and the claude function removed')
  } catch (e) {
    notes.push(`The integration couldn’t be removed (${message(e)}). Its hooks point at Hypernova’s local port, so they do nothing once it’s gone.`)
  }

  notes.push(...(mac ? await host.mac.remove(m) : await removeUserService(m)))
  printRow(m, 'ok', `${mac ? host.mac.label : SERVICE_NAME} stopped and removed`)

  if (isOurCommandFile(m.commandFile)) fs.rmSync(m.commandFile, { force: true })
  const recorded = recordedNodePath(m)
  fs.rmSync(m.programDir, { recursive: true, force: true })
  fs.rmSync(m.nodesDir, { recursive: true, force: true })
  fs.rmSync(m.nodeRecord, { force: true })
  fs.rmSync(path.join(m.stateDir, 'bin'), { recursive: true, force: true })
  const ownNode = recorded !== null && isUnder(recorded, m.nodesDir)
  printRow(m, 'ok', `The command, the daemon${ownNode ? ' and its Node.js' : ''} removed`)

  if (purge) {
    fs.rmSync(m.stateDir, { recursive: true, force: true })
    fs.rmSync(m.logDir, { recursive: true, force: true })
    printRow(m, 'ok', 'Paired phones, settings and logs removed')
  } else {
    printRow(m, 'info', `Kept: paired phones and settings in ${tildePath(m, m.stateDir)} (hypernova uninstall --purge removes them; reinstalling picks them up).`)
  }
  printRow(m, 'info', 'Claude Code and its sign-in stay, and so do Codex and its own. Shared sessions still open keep running until you close them.')
  if (!mac && (await lingerIsOn(m)) === true) {
    printRow(m, 'info', `Lingering stays on for ${m.account} (other services of yours may use it). To turn it off: sudo loginctl disable-linger ${m.account}`)
  }
  for (const n of notes) printRow(m, 'warn', n)
  return 0
}

// ---------------------------------------------------------------- dispatch

const TABLE: Record<string, CliVerb> = {
  setup: cmdSetup,
  install: cmdSetup,
  integrate: cmdIntegrate,
  pair: cmdPair,
  status: cmdStatus,
  doctor: cmdDoctor,
  logs: cmdLogs,
  log: cmdLogs,
  'client-logs': cmdClientLogs,
  lan: cmdLan,
  codex: cmdCodex,
  'auto-update': cmdAutoUpdate,
  autoupdate: cmdAutoUpdate,
  uninstall: cmdUninstall,
}

export async function runCommand(m: Machine, host: CliHost, parsed: ParsedCommand, extra?: CommandExtra): Promise<number> {
  const { command, flags, words } = parsed
  const fn = Object.hasOwn(TABLE, command) ? TABLE[command] : undefined
  if (fn) return fn(m, host, flags, words, extra)
  switch (command) {
    case 'debug':
      return host.runDebugCommand(m, flags, words)
    case 'run':
      m.env.HYPERNOVA_LOG_STDOUT ??= '1'
      await host.runDaemon()
      return 0
    case 'version':
      m.tools.print(`hypernova ${host.version}`)
      return 0
    case 'help':
      printHelp(m)
      return 0
    default:
      m.tools.print(`hypernova: no command “${command}”.`)
      m.tools.print()
      printHelp(m)
      return 2
  }
}
