import * as fs from 'node:fs'
import * as path from 'node:path'
import type { CheckRow, CliHost, CodexFacts, Machine } from './contract.ts'
import { locateClaude, readClaudeLogin, readClaudeVersion } from './agents.ts'
import { codexRows } from './codex.ts'
import { daemonCall, daemonHealth } from './daemon-client.ts'
import { NODE_FLOOR_WORDS, nodeServiceable, nodeVersionOf, recordedNodePath } from './node-runtime.ts'
import { closeSpaces, tildePath } from './output.ts'
import { buildToolsMissing, holdsDaemon, terminalModuleWorks } from './program.ts'
import { lingerIsOn, userManagerAnswers, userServiceFacts } from './service.ts'
import { connects, isLoopback, listenersOnPort, ownIpv4Addresses } from './sockets.ts'
import { lanPortFor, readWslNetworking, wslBehindNatFor, wslMachineRows, wslNetworkRow } from './wsl.ts'

export function restartLine(m: Machine, host: CliHost): string {
  return m.os === 'darwin' ? host.mac.restartLine(m) : 'systemctl --user restart hypernova'
}

export function startLine(m: Machine, host: CliHost): string {
  return m.os === 'darwin' ? host.mac.startLine(m) : 'systemctl --user start hypernova'
}

function hostPort(a: string, port: number): string {
  return a.includes(':') ? `[${a}]:${port}` : `${a}:${port}`
}

export async function allChecks(m: Machine, host: CliHost, o: { listenersOn?: (port: number) => string[] | null } = {}): Promise<CheckRow[]> {
  const rows: CheckRow[] = []
  const mac = m.os === 'darwin'

  // 1. The system.
  const goodCpu = m.cpu === 'x64' || m.cpu === 'arm64'
  rows.push(goodCpu
    ? { name: 'system', mark: 'ok', text: `${mac ? 'macOS' : 'Linux'} on ${m.cpu}` }
    : { name: 'system', mark: 'warn', text: `${mac ? 'macOS' : 'Linux'} on ${m.cpu}`, fix: 'Hypernova is built and tested on x86_64 and arm64 only.' })

  // 2. The Mac's Command Line Tools.
  if (mac) {
    const r = await m.tools.exec('xcode-select', ['-p'], { timeoutMs: 10000 })
    if (r.code !== 0 && !fs.existsSync('/opt/homebrew/bin/git') && !fs.existsSync('/usr/local/bin/git')) {
      rows.push({ name: 'xcode', mark: 'warn', text: 'Apple’s Command Line Tools aren’t installed, so there’s no git: Claude Code and the app’s git views need it.', fix: 'xcode-select --install' })
    }
  }

  // 3. WSL.
  let networking: string | null = null
  let behindNat = false
  if (m.wsl) {
    rows.push(...wslMachineRows(m.wsl))
    networking = await readWslNetworking(m)
    behindNat = wslBehindNatFor(host, m.wsl, networking)
  }

  // 4. Root.
  if (m.uid === 0) {
    rows.push({
      name: 'user', mark: 'warn',
      text: 'Running as root: Claude Code’s sessions would have the whole server, and Claude Code refuses to skip permissions as root, so phone sessions run without the Bypass mode.',
      fix: 'Safer: adduser claude; loginctl enable-linger claude; su - claude, and run hypernova setup there.',
    })
  }

  // 5. Node.js.
  const node = recordedNodePath(m)
  const nodeVersion = node ? await nodeVersionOf(m, node) : null
  if (!node || !nodeVersion) {
    rows.push({ name: 'node', mark: 'fail', text: 'No Node.js recorded for the service.', fix: 'Run hypernova setup (it downloads Node.js 24 from nodejs.org).' })
  } else if (!nodeServiceable(nodeVersion)) {
    rows.push({
      name: 'node', mark: 'fail',
      text: `Node.js ${nodeVersion} is too old or lacks the October 2026 security fixes: Hypernova needs ${NODE_FLOOR_WORDS} or newer.`,
      fix: 'Run hypernova setup: it downloads the newest Node.js 24 into Hypernova’s own folder.',
    })
  } else {
    rows.push({ name: 'node', mark: 'ok', text: `Node.js ${nodeVersion} (${tildePath(m, node)})` })
  }

  // 6. The daemon.
  const installed = holdsDaemon(m.daemonDir)
  rows.push(installed
    ? { name: 'daemon', mark: 'ok', text: `The daemon in ${tildePath(m, m.daemonDir)}` }
    : { name: 'daemon', mark: 'fail', text: 'The daemon isn’t installed.', fix: `Run scripts/install-${mac ? 'macos' : 'linux'}.sh, or hypernova setup from the repository.` })

  // 7. The terminal module.
  if (installed && node) {
    const pty = await terminalModuleWorks(m, node, m.daemonDir)
    if (pty.ok) {
      rows.push({ name: 'pty', mark: 'ok', text: 'Shared terminals: node-pty works' })
    } else {
      let fix: string
      if (mac) fix = 'Run hypernova setup to install it again (if it has to be built: xcode-select --install first).'
      else if (buildToolsMissing(m).length) fix = 'sudo apt-get install -y build-essential python3, then hypernova setup'
      else fix = 'Run hypernova setup to build it again.'
      rows.push({ name: 'pty', mark: 'fail', text: `Shared terminals can’t start: node-pty doesn’t load (${pty.why.slice(0, 160)}).`, fix })
    }
  } else if (!installed && !mac) {
    const missing = buildToolsMissing(m)
    if (missing.length) {
      rows.push({ name: 'build', mark: 'warn', text: `Missing build tools: ${missing.join(', ')} (the terminal module is built from source on Linux).`, fix: 'sudo apt-get install -y build-essential python3' })
    }
  }

  // 8. openssl.
  if (m.tools.locate('openssl') === null) {
    rows.push({ name: 'openssl', mark: 'warn', text: 'No openssl: the local network route has no certificates.', fix: 'sudo apt-get install -y openssl' })
  }

  // 9. The service.
  if (mac) {
    const screen = await host.mac.screenSession(m)
    if (!screen.ok) {
      rows.push({
        name: 'service', mark: 'warn',
        text: `Nobody is logged in at this Mac’s screen, so the service has no session to run in: ${screen.why}`,
        fix: 'Log in at the screen (System Settings → Users & Groups → Automatic login, for a Mac that should come back by itself after a restart), then hypernova setup. Until then: hypernova run.',
      })
    } else {
      const label = host.mac.label
      const facts = await host.mac.state(m)
      if (!facts.installed) {
        rows.push({ name: 'service', mark: 'fail', text: `${label} isn’t installed.`, fix: 'Run hypernova setup.' })
      } else if (!facts.active) {
        rows.push({ name: 'service', mark: 'fail', text: `${label} isn’t running.`, fix: `${host.mac.restartLine(m)}, or hypernova setup; hypernova logs and ${tildePath(m, host.mac.errorLog(m))} say why it stopped.` })
      } else {
        const text = `${label} running${facts.pid ? ` (pid ${facts.pid})` : ''}${facts.enabled ? ', starts when you log in' : ', but disabled for the next login'}`
        rows.push(facts.enabled ? { name: 'service', mark: 'ok', text } : { name: 'service', mark: 'warn', text, fix: host.mac.enableLine(m) })
      }
    }
    rows.push({ name: 'autostart', mark: 'info', text: 'A Mac starts its LaunchAgent at login, not at boot: after a restart the server waits for someone to log in, unless Automatic login is on (FileVault keeps that off).' })
  } else {
    const manager = await userManagerAnswers(m)
    if (!manager.ok) {
      const wslNoSystemd = Boolean(m.wsl && !m.wsl.container && !m.wsl.systemdRunning)
      rows.push({
        name: 'service', mark: 'warn', text: `No systemd user service here: ${manager.why}`,
        fix: wslNoSystemd
          ? 'Turn on systemd for WSL (above), then hypernova setup. Until then: hypernova run, in a terminal you keep open.'
          : 'Start the daemon yourself with hypernova run (a container’s command does), or log in as this user directly (ssh) so systemd starts your user manager.',
      })
    } else {
      const facts = await userServiceFacts(m)
      if (!facts.installed) {
        rows.push({ name: 'service', mark: 'fail', text: 'hypernova.service isn’t installed.', fix: 'Run hypernova setup.' })
      } else if (!facts.active) {
        rows.push({ name: 'service', mark: 'fail', text: 'hypernova.service isn’t running.', fix: 'systemctl --user restart hypernova, then hypernova logs to see why it stopped.' })
      } else {
        const text = `hypernova.service running${facts.pid ? ` (pid ${facts.pid})` : ''}${facts.enabled ? ', starts at boot' : ', but not enabled at boot'}`
        rows.push(facts.enabled ? { name: 'service', mark: 'ok', text } : { name: 'service', mark: 'warn', text, fix: 'systemctl --user enable hypernova' })
      }
      const linger = await lingerIsOn(m)
      if (linger === false) {
        rows.push({ name: 'linger', mark: 'warn', text: 'Lingering is off: the service stops when you log out and waits for a login after a reboot.', fix: `sudo loginctl enable-linger ${m.account}` })
      } else if (linger === true) {
        rows.push({ name: 'linger', mark: 'ok', text: 'Lingering on: runs with nobody logged in' })
      }
    }
  }

  // 10. Health.
  const [api, local] = await Promise.all([daemonHealth(m.apiPort), daemonHealth(m.localPort)])
  if (!api || !local) {
    rows.push({ name: 'health', mark: 'fail', text: `The daemon doesn’t answer on 127.0.0.1:${m.apiPort} and :${m.localPort}.`, fix: `hypernova logs shows why; ${restartLine(m, host)} starts it again.` })
  } else {
    rows.push({ name: 'health', mark: 'ok', text: `Daemon answering as “${api.name}” on 127.0.0.1:${m.apiPort} (phone API) and :${m.localPort} (local)` })
  }

  // 11. Exposure.
  const who = o.listenersOn ?? ((port: number) => listenersOnPort(port))
  const exposed: string[] = []
  for (const port of [m.apiPort, m.localPort]) {
    const list = who(port)
    if (list) {
      for (const a of list) if (!isLoopback(a)) exposed.push(hostPort(a, port))
    } else {
      for (const ip of ownIpv4Addresses()) {
        if (await connects(ip, port, 800)) exposed.push(`${ip}:${port}`)
      }
    }
  }
  if (exposed.length) {
    rows.push({
      name: 'exposure', mark: 'fail', text: `Something listens on ${exposed.join(', ')}: Hypernova’s ports must be on loopback only.`,
      fix: 'Another program (a proxy, a port forward) exposes them. Stop it; the phone reaches the daemon through the local network route.',
    })
  } else if (api) {
    rows.push({ name: 'exposure', mark: 'ok', text: 'Phone API and local API on loopback only' })
  }

  // 12. The daemon's own view.
  let st: any = null
  if (local) {
    try { st = await daemonCall(m, 'GET', '/local/status?fresh=1', undefined, 15000) } catch { st = null }
  }

  // 13. The local network route.
  if (st?.lan && behindNat) {
    const container = Boolean(m.wsl?.container)
    rows.push({
      name: 'lan', mark: 'warn',
      text: `Local network route on port ${st.lan.listenOn}, but behind ${container ? 'the container’s' : 'WSL’s NAT'} network no phone can reach it`,
      fix: `hypernova lan off${container ? '' : '   (or mirrored networking, below)'}`,
    })
  } else if (st?.lan) {
    const publicOnes = ownIpv4Addresses().filter((a) => host.isPublicIpv4(a))
    const text = `Local network route on port ${st.lan.listenOn}${publicOnes.length ? ` (${publicOnes.join(', ')})` : ''}, device certificates required`
    rows.push(publicOnes.length
      ? { name: 'lan', mark: 'warn', text, fix: `This server has a public address (${publicOnes.join(', ')}): turn the local route off unless the phone shares its network:\n  hypernova lan off` }
      : { name: 'lan', mark: 'ok', text })
  } else if (st) {
    rows.push({ name: 'lan', mark: 'warn', text: 'Local network route off: it is the phone’s only way in, so no phone can reach this server.', fix: 'hypernova lan on   (only on a network you trust)' })
  }

  // 14. Claude Code.
  const claude = locateClaude(m, host)
  const codex: CodexFacts | null | undefined = st?.codex
  const codexAlone = !claude && Boolean(codex?.present)
  if (codexAlone) {
    rows.push({ name: 'claude', mark: 'info', text: 'Claude Code isn’t installed: Hypernova works with Codex here.', fix: 'To add it: hypernova setup (Anthropic’s installer)' })
  } else if (!claude) {
    rows.push({
      name: 'claude', mark: 'fail', text: 'Claude Code isn’t installed, and neither is Codex: there’s no agent to work with.',
      fix: 'hypernova setup installs Claude Code with Anthropic’s installer (or: curl -fsSL https://claude.ai/install.sh | bash).\nOr Codex: npm i -g @openai/codex, then codex login --device-auth and hypernova codex on',
    })
  }
  if (claude) {
    const version = await readClaudeVersion(m, claude)
    if (version) {
      rows.push({ name: 'claude', mark: 'ok', text: `Claude Code ${version} (${tildePath(m, claude)})` })
      const auth = await readClaudeLogin(m, claude)
      if (auth?.loggedIn === true) {
        rows.push({ name: 'login', mark: 'ok', text: `Claude Code signed in${auth.plan ? ` (${auth.plan})` : ''}` })
      } else if (auth?.loggedIn === false) {
        rows.push({ name: 'login', mark: 'fail', text: 'Claude Code isn’t signed in.', fix: `Run claude once on this ${host.machineNoun(m.os)} and follow its sign-in.` })
      }
    } else {
      rows.push({ name: 'claude', mark: 'fail', text: `Claude Code at ${tildePath(m, claude)} doesn’t run.`, fix: 'Install it again: curl -fsSL https://claude.ai/install.sh | bash' })
    }
  }
  if (installed) {
    const sdk = host.sdkInfo(m.daemonDir)
    rows.push(sdk.installed
      ? { name: 'sdk', mark: 'ok', text: closeSpaces(`Claude Code’s SDK ${sdk.version ?? ''} in the daemon’s packages`) }
      : {
          name: 'sdk', mark: 'warn', text: 'Claude Code’s SDK isn’t in the daemon’s packages: the “/” list, Rewind and the sessions the daemon runs itself won’t work.',
          fix: 'hypernova setup (it installs the daemon’s packages with npm)',
        })
  }

  // 15. The integration.
  if (st && !codexAlone) {
    rows.push(st.hooks?.installed
      ? { name: 'integration', mark: 'ok', text: 'Hooks and the status line in Claude Code’s settings' }
      : { name: 'integration', mark: 'fail', text: 'Claude Code’s hooks aren’t installed: the phone won’t see approvals.', fix: 'hypernova setup' })
    if (st.shell?.supported) {
      rows.push(st.shell.installed
        ? { name: 'shell', mark: 'ok', text: '`claude` in your shell starts a shared terminal' }
        : { name: 'shell', mark: 'warn', text: 'The `claude` shell function isn’t installed: sessions typed in a terminal aren’t shared with the phone.', fix: 'hypernova setup' })
    } else {
      rows.push({ name: 'shell', mark: 'info', text: 'Your login shell isn’t bash or zsh: `claude` stays plain (phone sessions still share their terminals).' })
    }
  }

  // 16. Codex.
  if (st) rows.push(...codexRows(codex, !claude))

  // 17. WSL's network.
  if (m.wsl) rows.push(wslNetworkRow(host, m.wsl, networking, lanPortFor(m)))

  // 18. The log.
  const log = path.join(m.logDir, 'daemon.log')
  rows.push({ name: 'logs', mark: 'info', text: `Log: ${tildePath(m, log)}${fs.existsSync(log) ? '' : ' (not written yet)'}` })
  return rows
}
