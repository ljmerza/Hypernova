// The usage probe: now and then, a look at the subscription's usage. The host's SDK call first; when that
// gives nothing, Claude Code in a hidden terminal, `/usage` typed, the screen read, Esc, the terminal ended
// and its transcript deleted.
//
// The rules this file keeps (each is tested in test/probe-safety.test.ts):
//   1. The only text typed is `/usage`; the only key pressed is one Esc, at the end. No dialog is answered.
//   2. Every terminal started is ended before the look returns, and its transcript deleted.
//   3. Two looks never run at once.

import { randomUUID } from 'node:crypto'
import { existsSync, readdirSync, statSync, unlinkSync } from 'node:fs'
import { join } from 'node:path'
import { llmWeeks, planBuckets, readAllowanceScreen } from './screen.ts'
import type { LlmWeek, PlanBucket, AllowanceScreen } from './screen.ts'
import type { ProbeClock, ProbeHost, ProbeOutcome, RunProbeOptions, UsageProbe } from './contract.ts'

export type * from './contract.ts'

export const PROBE_FLAGS = ['--settings', '{"disableAllHooks":true}', '--strict-mcp-config']
export const PROBE_VARS: Record<string, string> = { DISABLE_AUTOUPDATER: '1', DISABLE_TELEMETRY: '1', DISABLE_ERROR_REPORTING: '1', LANG: 'en_US.UTF-8', LC_ALL: 'en_US.UTF-8' }

/** The only text the probe ever types, and the only key it ever presses. */
const USAGE_COMMAND = '/usage'
const ESC = '\x1b'

const SECOND = 1000
const MINUTE = 60 * SECOND
const SIXTY_MINUTES = 60 * MINUTE

/** Waiting for the input box. */
const BOX_WAIT_MS = 30 * SECOND
const BOX_LOOK_MS = 300
/** Claude Code draws its box a moment before it takes keys. */
const BEFORE_TYPING_MS = 700
/** Waiting for the rows. */
const ROWS_WAIT_MS = 20 * SECOND
const ROWS_LOOK_MS = 400
/** How long the last numbers under "Refreshing…" are waited on before they are taken as they are. */
const REFRESHING_MS = 8 * SECOND
/** After the Esc: how long, and how often, the screen is watched for the usage rows to go. */
const ESC_WAIT_MS = 3 * SECOND
const ESC_LOOK_MS = 100

const WAIT_WORKING_MS = 2 * MINUTE
const WAIT_WATCHED_MS = 15 * MINUTE
const WAIT_IDLE_MS = 60 * MINUTE
const LONGEST_WAIT_MS = 4 * SIXTY_MINUTES
const WAIT_SOON_MS = 2 * MINUTE
/** A client's ask makes a look only when the last one started longer ago than this. */
const ASK_SPACING_MS = 30 * SECOND

const BEAT_MS = 15 * SECOND
const SWEEP_EVERY_MS = 6 * SIXTY_MINUTES
const STATUS_LINE_AGE_MS = 7 * 24 * SIXTY_MINUTES
const LIMIT_LOOK_DELAY_MS = 5 * SECOND

/** At this many failed looks in a row the probe's health is reported bad. */
const FAILURES_UNHEALTHY = 3

const realClock: ProbeClock = {
  now: () => Date.now(),
  // Not unref'd: a look's own waits are short and bounded, and the look must get to end its terminal.
  sleep: ms => new Promise(resolve => setTimeout(resolve, ms)),
  every: (ms, f) => { setInterval(f, ms).unref() },
  after: (ms, f) => { setTimeout(f, ms).unref() },
}

type Outcome =
  | { kind: 'read'; at: number | null }
  | { kind: 'fail'; why: string }

const pctText = (pct: number): string => `${pct}%`

/** What a look found, in words: `5-hour 23%, week 62%[, Fable 41%]`. */
function saidOf(fiveHour: PlanBucket | null, sevenDay: PlanBucket | null, noFive: boolean, models: LlmWeek[]): string {
  const parts: string[] = []
  if (fiveHour) parts.push(`5-hour ${pctText(fiveHour.pct)}`)
  else if (sevenDay && noFive) parts.push('no 5-hour window')
  if (sevenDay) parts.push(`week ${pctText(sevenDay.pct)}`)
  for (const m of models) parts.push(`${m.label} ${pctText(m.pct)}`)
  return parts.join(', ')
}

/** The last 4 non-blank lines of a screen, trimmed, joined by " / ", cut to 300 characters. */
function screenTail(text: string | null): string {
  if (!text) return ''
  const lines = text.split('\n').map(l => l.trim()).filter(l => l !== '')
  return lines.slice(-4).join(' / ').slice(0, 300)
}

function messageOf(e: unknown): string {
  return e instanceof Error ? e.message : String(e)
}

export function openUsageProbe(host: ProbeHost, clock: ProbeClock = realClock): UsageProbe {
  /** The look under way (SDK and screen), if any. */
  let look: Promise<boolean> | null = null
  /** The terminal look under way, if any. */
  let terminal: Promise<ProbeOutcome> | null = null
  let lastLookStart: number | null = null
  let failures = 0
  let soon = false
  let failingSince: number | null = null
  let started = false
  let lastEpisode: string | null = null

  // -------------------------------------------------------------------------
  // One look at the screen

  async function lookAtScreen(o: RunProbeOptions): Promise<ProbeOutcome> {
    let text: string | null = null
    let screen: AllowanceScreen | null = null
    // Set once a terminal start has been attempted: from then on, it must be ended and its transcript deleted.
    let term: { id: string; sessionId: string; pid: number | null; folder: string; configDir: string; existed: Record<string, boolean> } | null = null
    let outcome: Outcome

    try {
      const file = o.file === undefined ? host.findClaude() : o.file
      if (file === null || file === undefined) return { ok: false, why: 'no_claude', screen: null, text: null }
      const cols = o.cols ?? 100
      const rows = o.rows ?? 50
      const configDir = o.configDir ?? host.claudeConfigDir

      // 1. The probe's folder, hidden; which transcript folders exist before anything starts.
      const folder = host.hideFolder(host.folder)
      const existed: Record<string, boolean> = {}
      for (const dir of host.transcriptFolders(configDir, folder)) existed[dir] = existsSync(dir)

      // 2. The terminal.
      const id = host.newTerminalId()
      const sessionId = randomUUID()
      term = { id, sessionId, pid: null, folder, configDir, existed }
      term.pid = host.startTerminal({
        id, cwd: folder, file,
        args: [...PROBE_FLAGS, '--session-id', sessionId],
        extraEnv: PROBE_VARS,
        cols, rows, sessionId,
      })
      const pid = term.pid

      // 3. The input box.
      const box = await waitForBox(id, pid, t => { text = t })
      if (box !== null) {
        outcome = box
      } else {
        // 4. Typing.
        await clock.sleep(BEFORE_TYPING_MS)
        const typed = await host.typeInto(id, USAGE_COMMAND)
        if (!typed.ok) {
          outcome = { kind: 'fail', why: `not_typed: ${typed.reason}` }
        } else {
          // 5. The rows.
          outcome = await waitForRows(id, pid, (t, s) => { text = t; screen = s })
        }
      }
    } catch (e) {
      host.log('usage probe failed', e)
      outcome = { kind: 'fail', why: 'failed' }
    } finally {
      // 6. Whatever happened: Esc once, the terminal ended (killed if it won't go), the transcript deleted.
      if (term) await endAndClean(term, (screen as AllowanceScreen | null)?.ok === true)
    }

    if (outcome.kind === 'read') return { ok: true, why: 'read', screen, text, at: outcome.at }
    return { ok: false, why: outcome.why, screen, text }
  }

  /** Null when the box is there; else how the wait ended. */
  async function waitForBox(id: string, pid: number | null, seen: (text: string) => void): Promise<Outcome | null> {
    const deadline = clock.now() + BOX_WAIT_MS
    for (;;) {
      host.linkTerminal(id)
      const shot = await host.terminalScreen(id)
      if (shot === null) {
        if (!host.terminalAlive(id, pid)) return { kind: 'fail', why: 'ended' }
      } else {
        seen(shot.text)
        // The trust question: the terminal answers it itself; the probe never does.
        if (!/trust this folder/i.test(shot.text)) {
          const lines = shot.text.split('\n')
          if (host.inputBox(lines) != null) return null
          const menu = host.menuOn(lines)
          if (menu != null) {
            const name = menu.title || menu.options[0]?.label || 'a dialog'
            return { kind: 'fail', why: `blocked: ${name}` }
          }
        }
      }
      if (clock.now() >= deadline) return { kind: 'fail', why: 'no_input' }
      await clock.sleep(BOX_LOOK_MS)
    }
  }

  async function waitForRows(id: string, pid: number | null, seen: (text: string, screen: AllowanceScreen) => void): Promise<Outcome> {
    const deadline = clock.now() + ROWS_WAIT_MS
    let refreshingSince: number | null = null
    let lastOk = false
    for (;;) {
      const shot = await host.terminalScreen(id)
      if (shot === null) {
        if (!host.terminalAlive(id, pid)) return { kind: 'fail', why: 'ended' }
      } else {
        const at = clock.now()
        const read = readAllowanceScreen(shot.text, at)
        seen(shot.text, read)
        lastOk = read.ok
        if (read.error !== null && !read.ok) return { kind: 'fail', why: `error: ${read.error}` }
        if (read.ok && !read.loading) return { kind: 'read', at }
        if (read.ok) {
          refreshingSince ??= at
          if (at - refreshingSince > REFRESHING_MS) return { kind: 'read', at: null }
        }
      }
      if (clock.now() >= deadline) {
        // The rows are there, only "Refreshing…" over them: Claude Code's last numbers, not fresh.
        return lastOk ? { kind: 'read', at: null } : { kind: 'fail', why: 'no_screen' }
      }
      await clock.sleep(ROWS_LOOK_MS)
    }
  }

  /**
   * After the Esc, while the screen still reads as the usage screen: Claude Code must read its Esc before it is
   * hung up. Stops when the rows are gone, the terminal is gone, or the time is up.
   */
  async function waitForEsc(id: string, pid: number | null): Promise<void> {
    const deadline = clock.now() + ESC_WAIT_MS
    try {
      for (;;) {
        await clock.sleep(ESC_LOOK_MS)
        const shot = await host.terminalScreen(id)
        if (shot === null) {
          if (!host.terminalAlive(id, pid)) return
        } else if (!readAllowanceScreen(shot.text, clock.now()).ok) {
          return
        }
        if (clock.now() >= deadline) return
      }
    } catch (e) {
      host.log('usage probe: waiting for the Esc failed', e)
    }
  }

  /** [usageShown]: the last screen the look read was the usage screen, so the Esc has something to close. */
  async function endAndClean(term: { id: string; sessionId: string; pid: number | null; folder: string; configDir: string; existed: Record<string, boolean> }, usageShown: boolean): Promise<void> {
    let escSent = false
    try {
      host.pressKeys(term.id, ESC)
      escSent = true
    } catch (e) {
      host.log('usage probe: Esc failed', e)
    }
    if (escSent && usageShown) await waitForEsc(term.id, term.pid)
    let ended = false
    try {
      ended = await host.endTerminal(term.id)
    } catch (e) {
      host.log('usage probe: ending the terminal failed', e)
    }
    if (!ended && term.pid !== null) {
      try {
        host.killProcess(term.pid)
      } catch (e) {
        host.log('usage probe: kill failed', e)
      }
    }
    try {
      host.deleteTranscript(term.configDir, term.folder, term.sessionId, term.existed)
    } catch (e) {
      host.log('usage probe: deleting the transcript failed', e)
    }
  }

  /** One terminal at a time: a call while one runs gets that one's answer. */
  function runProbe(o: RunProbeOptions = {}): Promise<ProbeOutcome> {
    if (terminal) return terminal
    const p = lookAtScreen(o ?? {}).catch((e: unknown): ProbeOutcome => {
      host.log('usage probe failed', e)
      return { ok: false, why: 'failed', screen: null, text: null }
    })
    terminal = p
    void p.finally(() => { if (terminal === p) terminal = null })
    return p
  }

  // -------------------------------------------------------------------------
  // A look, and what it does to the usage

  async function doLook(why: string): Promise<boolean> {
    const start = clock.now()
    lastLookStart = start
    host.debugStart({ reason: why })

    let sdk
    try {
      sdk = await host.askSdk(host.hideFolder(host.folder), PROBE_VARS)
    } catch (e) {
      sdk = { ok: false as const, why: `threw: ${messageOf(e)}` }
    }
    if (sdk.ok) {
      const noFive = sdk.noFive && sdk.fiveHour === null && sdk.sevenDay !== null
      host.offerPlanWindows(sdk.fiveHour, sdk.sevenDay, sdk.at, noFive)
      host.offerModelWeeks(sdk.models, sdk.at)
      failures = 0
      soon = false
      failingSince = null
      host.setProbeHealth(true, null)
      host.log(`usage probe (${why}), by the SDK: ${saidOf(sdk.fiveHour, sdk.sevenDay, noFive, sdk.models)}`)
      host.debugEnd({ reason: why, ok: true, read: 'sdk', ms: clock.now() - start })
      return true
    }

    host.log(`usage probe (${why}): the SDK's usage call gave nothing (${sdk.why}), so reading the screen`)
    const r = await runProbe()
    host.debugEnd({ reason: why, ok: r.ok, read: r.why, ms: clock.now() - start })

    if (r.ok && r.screen) {
      const rows = r.screen.rows
      const pw = planBuckets(rows)
      const noFive = pw.fiveHour === null && pw.sevenDay !== null
      let said = ''
      if (typeof r.at === 'number') {
        host.offerPlanWindows(pw.fiveHour, pw.sevenDay, r.at, noFive)
        said = saidOf(pw.fiveHour, pw.sevenDay, noFive, [])
      }
      failingSince = null
      host.setProbeHealth(true, null)
      failures = 0
      if (r.screen.partial !== null) {
        soon = true
        host.markModelWeeksStale()
        host.log(`usage probe (${why}):${said ? ` ${said};` : ''} per-model weeks unavailable (${r.screen.partial}); keeping the last ones, again in 2 minutes`)
      } else {
        soon = false
        const weeks = llmWeeks(rows)
        host.offerModelWeeks(weeks)
        const listed = weeks.length ? weeks.map(w => `${w.label} ${pctText(w.pct)}`).join(', ') : 'no per-model weeks'
        host.log(`usage probe (${why}): ${said ? `${said}; ` : ''}${listed}`)
      }
      return true
    }

    failures += 1
    soon = false
    failingSince ??= start
    if (failures >= FAILURES_UNHEALTHY) host.setProbeHealth(false, failingSince)
    const tail = screenTail(r.text)
    host.log(`usage probe (${why}) couldn't read /usage: ${r.why}${tail ? ` [${tail}]` : ''}`)
    return false
  }

  /** A call while a look is under way joins it. */
  function probeUsage(why: string): Promise<boolean> {
    if (look) return look
    const p = doLook(why).catch((e: unknown) => {
      host.log('usage probe failed', e)
      return false
    })
    look = p
    void p.finally(() => { if (look === p) look = null })
    return p
  }

  // -------------------------------------------------------------------------
  // When

  function waitMs(working = false, watched = true): number {
    const usual = working ? WAIT_WORKING_MS : watched ? WAIT_WATCHED_MS : WAIT_IDLE_MS
    if (failures > 0) return Math.min(usual * 2 ** failures, LONGEST_WAIT_MS)
    if (soon) return Math.min(usual, WAIT_SOON_MS)
    return usual
  }

  function timedLookDue(now: number = clock.now()): string | null {
    if (host.clientCount() <= 0) return null
    if (look || terminal) return null
    if (host.usageStale()) return null
    const account = host.account()
    const bucket = account?.cap?.bucket
    const atLimit = account?.condition === 'capped' && (bucket === 'short_window' || bucket === 'weekly_window')
    const working = host.anythingWorking() && !atLimit
    const watched = host.phoneCount() > 0
    if (lastLookStart !== null && now - lastLookStart < waitMs(working, watched)) return null
    if (working) return 'while working'
    if (soon) return 'again after an unavailable breakdown'
    if (watched) return 'every 15 minutes'
    return 'hourly'
  }

  async function refreshUsage(): Promise<unknown> {
    if (look) {
      await look
    } else if ((lastLookStart === null || clock.now() - lastLookStart > ASK_SPACING_MS) && !host.usageStale()) {
      await probeUsage('asked')
    }
    return host.usage()
  }

  function sweepStatusLines(dir: string = host.statusLineFolder, now: number = clock.now()): number {
    let names: string[]
    try {
      names = readdirSync(dir)
    } catch {
      return 0
    }
    let gone = 0
    for (const name of names) {
      if (!name.endsWith('.json')) continue
      const path = join(dir, name)
      try {
        const st = statSync(path)
        if (!st.isFile() || now - st.mtimeMs <= STATUS_LINE_AGE_MS) continue
        unlinkSync(path)
        gone += 1
      } catch {
        // Can't be read or deleted: skipped.
      }
    }
    return gone
  }

  function onAccount(msg: unknown): void {
    if (!msg || typeof msg !== 'object') return
    const m = msg as { topic?: unknown; identity?: unknown }
    if (m.topic !== 'identity.changed' || !m.identity || typeof m.identity !== 'object') return
    const account = m.identity as { condition?: unknown; cap?: { bucket?: unknown; refillTime?: unknown } | null; beganTime?: unknown }
    if (account.condition !== 'capped') {
      lastEpisode = null
      return
    }
    const episode = JSON.stringify([account.cap?.bucket ?? null, account.cap?.refillTime ?? null, account.beganTime ?? null])
    if (episode === lastEpisode) return
    lastEpisode = episode
    clock.after(LIMIT_LOOK_DELAY_MS, () => { void probeUsage('a limit was hit') })
  }

  function start(): void {
    if (started) return
    started = true
    clock.every(BEAT_MS, () => {
      try {
        const due: string | null = timedLookDue()
        if (typeof due === 'string' && due.length > 0) void probeUsage(due)
      } catch (e) {
        host.log('usage probe: timed look failed', e)
      }
    })
    const sweep = (): void => {
      try {
        sweepStatusLines()
      } catch (e) {
        host.log('usage probe: status line sweep failed', e)
      }
    }
    sweep()
    clock.every(SWEEP_EVERY_MS, sweep)
    host.onBroadcast(onAccount)
  }

  return { runProbe, probeUsage, refreshUsage, waitMs, timedLookDue, sweepStatusLines, start }
}
