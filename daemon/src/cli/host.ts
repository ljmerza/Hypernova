// What the `hypernova` command (core/, written from a description in nebrio-clean/cli-server) needs from the
// rest of the daemon: the platform's rules (platform.ts), the Mac's LaunchAgent (launchd.ts), the debug command
// (debug.ts), the client logs (client-logs.ts), the SDK's state and the daemon itself for `hypernova run`.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { LAUNCH_LABEL, LINUX_BIN_DIRS, RELEASES, claudeCandidates, inContainer, launchAgentsDir, machineWord, onWindowsDrive, places, publicIPv4, shellRc, systemdUserDir, userBinDir, wslBehindNat, wslOf } from '../platform.ts'
import { sdkAt } from '../sdk.ts'
import { clientLogLines, listClientLogs } from './client-logs.ts'
import type { CliHost } from './core/index.ts'
import { agentState, agentTarget, guiSession, installAgent, removeAgent, restartHint, startHint, stderrLog } from './launchd.ts'

/** The daemon folder this command runs from: src/cli is two levels below it. */
const DAEMON_DIR = join(import.meta.dirname, '..', '..')

export const cliHost: CliHost = {
  // Read only when asked: `hypernova version`, a pairing hint. The release build stamps package.json.
  get version(): string {
    try {
      const v = JSON.parse(readFileSync(join(DAEMON_DIR, 'package.json'), 'utf8')).version
      return typeof v === 'string' && v ? v : '0.0.0'
    } catch {
      return '0.0.0'
    }
  },
  selfDaemonDir: DAEMON_DIR,
  systemBinDirs: LINUX_BIN_DIRS,
  stateDirs: (os, env, home) => {
    const p = places(os, env, home)
    return { state: p.support, logs: p.logs }
  },
  binDirFor: userBinDir,
  serviceDirFor: (os, env, home) => (os === 'darwin' ? launchAgentsDir(home) : systemdUserDir(env, home)),
  serviceFileName: (os) => (os === 'darwin' ? `${LAUNCH_LABEL}.plist` : 'hypernova.service'),
  machineNoun: machineWord,
  shellFile: shellRc,
  claudeLocations: (os, home) => claudeCandidates(os, home),
  isPublicIpv4: publicIPv4,
  wslBehindRouter: (version, networking) => wslBehindNat({ version }, networking),
  isWindowsPath: onWindowsDrive,
  wslFromKernel: (env, read) => wslOf(env, read),
  runningInContainer: inContainer,
  releasesUrl: RELEASES,
  sdkInfo: (dir) => sdkAt(dir),
  mac: {
    label: LAUNCH_LABEL,
    startLine: startHint,
    restartLine: restartHint,
    enableLine: (m) => `launchctl enable ${agentTarget(m)}`,
    errorLog: stderrLog,
    screenSession: guiSession,
    install: (m, node) => installAgent(m, node),
    remove: (m) => removeAgent(m),
    state: agentState,
  },
  async runDaemon() {
    await import('../main.ts')
    await new Promise<never>(() => {})
  },
  async runDebugCommand(m, flags, words) {
    const { debug } = await import('./debug.ts')
    return debug(m, flags, words)
  },
  clientLogs: { list: listClientLogs, lines: clientLogLines },
}
