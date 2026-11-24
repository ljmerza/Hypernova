// Claude Code's own `/status` for the clients (docs/PROTOCOL.md, "Claude Code's status"): the reading is
// claude-status/, and this file gives it the daemon's terminals and folders, and answers the two routes.
import { join } from 'node:path'
import { dbg } from './debug-log.ts'
import { CLAUDE_DIR, findClaude, log } from './util.ts'
import { endTermAndWait, ensureTerm, pressKeys, termAlive, termScreen, typeInto } from './terms.ts'
import { boxLines, menuOf, newTermId, sessionEnv, spawnHolder } from './term-link.ts'
import { deleteHiddenTranscript, transcriptDirs } from './term/hidden.ts'
import { PROBES_ROOT, readyProbeFolder } from './probe-place.ts'
import { PROBE_ENV } from './usage/probe/probe.ts'
import { Refusal, answer, type Call } from './http/kit.ts'
import { openStatusProbe, type StatusHost, type StatusProbe } from './claude-status/probe.ts'

export type { ClaudeStatus } from './claude-status/probe.ts'

/** The probe's own folder, outside the home (probe-place.ts). */
export const STATUS_DIR = join(PROBES_ROOT, 'status-probe')

/**
 * The reading's own flags: hooks off, nothing else. Unlike the probes that open a project's folder (mcp-probe.ts
 * guardArgs), it names no `apiKeyHelper`: its folder is its own, empty, outside the home, so no project's helper can
 * be there, and Claude Code 2.1.329 reads even an empty one as "an API key helper" and says Code Mode is off when the
 * owner's sessions have it (owner, 2026-11-19).
 */
export const STATUS_FLAGS: readonly string[] = ['--settings', JSON.stringify({ disableAllHooks: true })]

/** The probes' variables less DISABLE_TELEMETRY, so `/status` lists the features the owner's sessions have. */
export const STATUS_ENV: Record<string, string> = Object.fromEntries(Object.entries(PROBE_ENV).filter(([name]) => name !== 'DISABLE_TELEMETRY'))

const host: StatusHost = {
  folder: STATUS_DIR,
  claudeConfigDir: CLAUDE_DIR,
  findClaude: () => findClaude(),
  hideFolder: (dir) => readyProbeFolder(dir),
  transcriptFolders: (configDir, cwd) => transcriptDirs(configDir, cwd),
  deleteTranscript: (configDir, cwd, sessionId, existed) => deleteHiddenTranscript(configDir, cwd, sessionId, existed),
  guardFlags: async () => [...STATUS_FLAGS],
  env: STATUS_ENV,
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
    // The piece reads a menu in the screen reader's own names; term-link gives the wire's.
    return m ? { title: m.heading ?? null, options: m.alternatives.map((o) => ({ label: o.caption })) } : null
  },
  log,
  // The debug log's fixed words (debug-scrub.ts, EVENTS): a status read is a probe's end, with `reason: status`.
  debug: (_event, fields) => dbg('proc', 'probe-end', { reason: 'status', ...fields }),
}

/** Tests: the daemon's own parts, to read with another folder or other flags. */
export const statusHost: StatusHost = host

let probe: StatusProbe = openStatusProbe(host)

/** The probe the routes answer from. */
export const statusProbe = (): StatusProbe => probe
/** Tests: answer from another probe (one over a stand-in terminal); null puts the real one back. */
export const useStatusProbe = (p: StatusProbe | null): void => {
  probe = p ?? openStatusProbe(host)
}

const READ_WORDS = 'Only a paired phone can read these.'

function agentOf(v: unknown): 'claude' {
  if (v === 'claude' || v === undefined || v === null) return 'claude'
  throw new Refusal(400, 'unknown_engine', 'Only Claude Code has a status page.')
}

/** `GET /api/engines/health-report` and `POST /api/engines/health-report/refresh`: a paired client only. */
export async function statusRoute(call: Call): Promise<boolean> {
  const { path, method, res } = call
  if (path !== '/api/engines/health-report' && path !== '/api/engines/health-report/refresh') return false
  if (typeof call.deviceId !== 'string' || call.deviceId === '') throw new Refusal(401, 'not_signed', READ_WORDS)
  if (path === '/api/engines/health-report' && method === 'GET') {
    agentOf(call.url.searchParams.get('engine'))
    answer(res, 200, await probe.get())
    return true
  }
  if (path === '/api/engines/health-report/refresh' && method === 'POST') {
    const body = await call.body()
    agentOf(body?.engine)
    answer(res, 200, await probe.refresh())
    return true
  }
  return false
}
