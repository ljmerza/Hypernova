// Modified by Leonardo Merza, 2026. See NOTICE.
// The usage probe (docs/PROTOCOL.md, "Per-model weeks (the usage probe)"), under the names its callers use. Looking at
// Claude Code's /usage (the SDK's usage call first, a hidden terminal after), and when, is
// usage/probe/, written from a description and kept as it came; this file gives it the daemon's parts.
import { join } from 'node:path'
import { dbg } from './debug-log.ts'
import { CLAUDE_DIR, SUPPORT, findClaude, log } from './util.ts'
import { anythingWorking, clientCount, getUsage, markModelUsageStale, offerModelUsage, offerScreenUsage, phoneCount, setProbeHealth, tapBroadcast, type Usage } from './hub.ts'
import { getAccount, usageStale } from './account.ts'
import { endTermAndWait, ensureTerm, pressKeys, termAlive, termScreen, typeInto } from './terms.ts'
import { boxLines, menuOf, newTermId, sessionEnv, spawnHolder } from './term-link.ts'
import { deleteHiddenTranscript, transcriptDirs } from './term/hidden.ts'
import { PROBES_ROOT, readyProbeFolder } from './probe-place.ts'
import { readUsageApi } from './usage-api.ts'
import { openUsageProbe, type ProbeHost } from './usage/probe/probe.ts'

export { PROBE_ARGS, PROBE_ENV } from './usage/probe/probe.ts'
export type { ProbeResult } from './usage/probe/contract.ts'

/** The probe's own folder, outside the home (probe-place.ts). */
export const PROBE_DIR = join(PROBES_ROOT, 'usage-probe')

const host: ProbeHost = {
  folder: PROBE_DIR,
  statusLineFolder: join(SUPPORT, 'statusline'),
  claudeConfigDir: CLAUDE_DIR,
  findClaude: () => findClaude(),
  hideFolder: (dir) => readyProbeFolder(dir),
  transcriptFolders: (configDir, cwd) => transcriptDirs(configDir, cwd),
  deleteTranscript: (configDir, cwd, sessionId, existed) => deleteHiddenTranscript(configDir, cwd, sessionId, existed),
  newTerminalId: () => newTermId(),
  startTerminal: (o) =>
    spawnHolder({
      id: o.id,
      cwd: o.cwd,
      file: o.file,
      args: o.args,
      env: sessionEnv(process.env, o.id, o.extraEnv),
      cols: o.cols,
      rows: o.rows,
      origin: 'hypernova',
      sessionId: o.sessionId,
      terminal: { app: null },
      waitForTty: false,
      autoTrust: true,
    }),
  linkTerminal: (id) => ensureTerm(id),
  terminalScreen: (id) => termScreen(id),
  terminalAlive: (id, pid) => termAlive(id, pid),
  typeInto: async (id, text) => {
    const r = await typeInto(id, text)
    return r.ok ? { ok: true } : { ok: false, reason: String(r.reason) }
  },
  pressKeys: (id, keys) => void pressKeys(id, keys),
  endTerminal: (id) => endTermAndWait(id),
  killProcess: (pid) => {
    try {
      process.kill(pid, 'SIGTERM')
    } catch {}
  },
  inputBox: (lines) => boxLines(lines),
  menuOn: (lines) => {
    const m = menuOf(lines)
    return m ? { title: m.title ?? null, options: m.options.map((o) => ({ label: o.label })) } : null
  },
  askSdk: (folder, env) => readUsageApi(folder, env),
  offerPlanWindows: (five, seven, at, noFive) => offerScreenUsage(five, seven, at, noFive),
  offerModelWeeks: (models, at) => (at === undefined ? offerModelUsage(models) : offerModelUsage(models, at)),
  markModelWeeksStale: () => markModelUsageStale(),
  setProbeHealth: (ok, since) => setProbeHealth(ok, since),
  usage: () => getUsage(),
  usageStale: () => usageStale(),
  account: () => getAccount(),
  anythingWorking: () => anythingWorking(),
  clientCount: () => clientCount(),
  phoneCount: () => phoneCount(),
  onBroadcast: (f) => tapBroadcast(f),
  log,
  debugStart: (fields) => dbg('usage', 'probe-start', fields),
  debugEnd: (fields) => dbg('usage', 'probe-end', fields),
}

const probe = openUsageProbe(host)

export const runProbe = probe.runProbe
export const probeUsage = probe.probeUsage
export const refreshUsage = (): Promise<Usage> => probe.refreshUsage() as Promise<Usage>
export const waitMs = probe.waitMs
export const timedLookDue = probe.timedLookDue
export const sweepStatusLines = probe.sweepStatusLines
export const startUsageProbe = (): void => probe.start()
