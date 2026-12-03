// The usage probe (docs/PROTOCOL.md, "Per-model weeks (the usage probe)"), under the names its callers use. Looking at
// Claude Code's /usage (the SDK's usage call first, a hidden terminal after), and when, is
// usage/probe/, written from a description and kept as it came; this file gives it the daemon's parts.
import { join } from 'node:path'
import { dbg } from './debug-log.ts'
import { CLAUDE_DIR, STATE_DIR, locateClaude, log } from './util.ts'
import { anyBusy, audienceSize, getAllowance, markLlmAllowanceStale, offerLlmAllowance, offerScreenAllowance, handsetsLinked, setProbeOk, tapFanOut, type Allowance } from './hub.ts'
import { getIdentity, allowanceStale } from './account.ts'
import { endTtyAndWait, ensureTty, pushKeys, ttyAlive, ttyScreen, enterText } from './terms.ts'
import { boxLines, dialogOf, newTermId, sessionEnv, spawnHolder } from './term-link.ts'
import { dropConcealedLog, transcriptFolders } from './term/hidden.ts'
import { PROBES_ROOT, readyProbeFolder } from './probe-place.ts'
import { readUsageApi } from './usage-api.ts'
import { openUsageProbe, type ProbeHost } from './usage/probe/probe.ts'

export { PROBE_FLAGS as PROBE_ARGS, PROBE_VARS as PROBE_ENV } from './usage/probe/probe.ts'
export type { ProbeOutcome as ProbeResult } from './usage/probe/contract.ts'

/** The probe's own folder, outside the home (probe-place.ts). */
export const PROBE_HOME = join(PROBES_ROOT, 'usage-probe')

const host: ProbeHost = {
  folder: PROBE_HOME,
  statusLineFolder: join(STATE_DIR, 'statusline'),
  claudeConfigDir: CLAUDE_DIR,
  findClaude: () => locateClaude(),
  hideFolder: (dir) => readyProbeFolder(dir),
  transcriptFolders: (configDir, cwd) => transcriptFolders(configDir, cwd),
  deleteTranscript: (configDir, cwd, sessionId, existed) => dropConcealedLog(configDir, cwd, sessionId, existed),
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
  linkTerminal: (id) => ensureTty(id),
  terminalScreen: (id) => ttyScreen(id),
  terminalAlive: (id, pid) => ttyAlive(id, pid),
  typeInto: async (id, text) => {
    const r = await enterText(id, text)
    return r.ok ? { ok: true } : { ok: false, reason: String(r.reason) }
  },
  pressKeys: (id, keys) => void pushKeys(id, keys),
  endTerminal: (id) => endTtyAndWait(id),
  killProcess: (pid) => {
    try {
      process.kill(pid, 'SIGTERM')
    } catch {}
  },
  inputBox: (lines) => boxLines(lines),
  menuOn: (lines) => {
    const m = dialogOf(lines)
    // The piece reads a menu in the screen reader's own names; term-link gives the wire's.
    return m ? { title: m.heading ?? null, options: m.alternatives.map((o) => ({ label: o.caption })) } : null
  },
  askSdk: (folder, env) => readUsageApi(folder, env),
  offerPlanWindows: (five, seven, at, noFive) => offerScreenAllowance(five, seven, at, noFive),
  // The screen reader keeps its own names for a model's week; the meter has the wire's (the ModelWindow rows).
  offerModelWeeks: (weeks, at) => {
    const models = weeks.map((w) => ({ caption: w.label, percentUsed: w.pct, refillTime: w.resetsAt }))
    return at === undefined ? offerLlmAllowance(models) : offerLlmAllowance(models, at)
  },
  markModelWeeksStale: () => markLlmAllowanceStale(),
  setProbeHealth: (ok, since) => setProbeOk(ok, since),
  usage: () => getAllowance(),
  usageStale: () => allowanceStale(),
  account: () => getIdentity(),
  anythingWorking: () => anyBusy(),
  clientCount: () => audienceSize(),
  phoneCount: () => handsetsLinked(),
  onBroadcast: (f) => tapFanOut(f),
  log,
  debugStart: (fields) => dbg('usage', 'probe-start', fields),
  debugEnd: (fields) => dbg('usage', 'probe-end', fields),
}

const probe = openUsageProbe(host)

export const takeReading = probe.runProbe
export const probeAllowance = probe.probeUsage
export const refreshAllowance = (): Promise<Allowance> => probe.refreshUsage() as Promise<Allowance>
export const pauseFor = probe.waitMs
export const scheduledLookDue = probe.timedLookDue
export const clearStatusLines = probe.sweepStatusLines
export const startAllowanceProbe = (): void => probe.start()
