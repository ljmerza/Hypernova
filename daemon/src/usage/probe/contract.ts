// Types only: what the probe needs from its host, and what it offers.
import type { LlmWeek, PlanBucket, AllowanceScreen } from './screen.ts'

export type { LlmWeek as ModelWeek, PlanBucket as PlanWindow, MeterRow as ScreenRow, AllowanceScreen as UsageScreen } from './screen.ts'

export type ScreenText = { text: string }
export type MenuSeen = { title: string | null; options: { label: string }[] }
export type KeysSent = { ok: true } | { ok: false; reason: string }
export type SdkLook =
  | { ok: true; fiveHour: PlanBucket | null; sevenDay: PlanBucket | null; noFive: boolean; models: LlmWeek[]; at: number }
  | { ok: false; why: string }
/** The account in the protocol's names (Change 2): `condition` (`capped` = at a limit), `cap.bucket` (`short_window`, `weekly_window`, …), `cap.refillTime`, `beganTime`. */
export type AccountNow = { condition: string; cap?: { bucket?: string | null; refillTime?: number | null } | null; beganTime?: number | null }

export type ProbeHost = {
  /** The probe's own folder (`<state>/usage-probe`). */
  folder: string
  /** Where status-line files are kept (`<state>/statusline`). */
  statusLineFolder: string
  /** Claude Code's configuration folder. */
  claudeConfigDir: string
  /** The Claude Code program to start, or null when there is none. */
  findClaude(): string | null
  /** Makes [dir] exist, marked hidden (never listed as a session), and returns it. Safe to call often. */
  hideFolder(dir: string): string
  /** The project folders under [configDir] where Claude Code would write a transcript for a session in [cwd]. */
  transcriptFolders(configDir: string, cwd: string): string[]
  /** Deletes exactly that session's transcript, and a project folder that didn't exist before ([existed]: folder → existed) once empty. */
  deleteTranscript(configDir: string, cwd: string, sessionId: string, existed: Record<string, boolean>): boolean

  /** A new terminal's id. */
  newTerminalId(): string
  /**
   * Starts a hidden shared terminal running [file] with [args] in [cwd], [cols] × [rows], with the owner's
   * environment plus [extraEnv], as session [sessionId]. It answers Claude Code's folder-trust question
   * itself (yes: it is the probe's own folder). Returns the process id, or null. May throw.
   */
  startTerminal(o: { id: string; cwd: string; file: string; args: string[]; extraEnv: Record<string, string>; cols: number; rows: number; sessionId: string }): number | null
  /** Makes sure the server is connected to that terminal (cheap; call it while waiting for the start). */
  linkTerminal(id: string): void
  /** The terminal's screen now, as text; null when it can't be read (yet, or any more). */
  terminalScreen(id: string): Promise<ScreenText | null>
  /** Whether the terminal (or its process [pid]) is still there. */
  terminalAlive(id: string, pid: number | null): boolean
  /** Types [text] into Claude Code's input box and submits it. */
  typeInto(id: string, text: string): Promise<KeysSent>
  /** Sends raw keys to the terminal. */
  pressKeys(id: string, keys: string): void
  /** Ends the terminal and waits for it to go; false when it didn't. */
  endTerminal(id: string): Promise<boolean>
  /** SIGTERM to [pid] (the host's; never throws). */
  killProcess(pid: number): void
  /** Claude Code's input box, if these screen lines show it (non-null: it's there). */
  inputBox(lines: string[]): unknown
  /** The dialog these screen lines show, if any. */
  menuOn(lines: string[]): MenuSeen | null

  /** The host's quick way: Claude Code's usage asked through its SDK, with no terminal. Never throws. */
  askSdk(folder: string, env: Record<string, string>): Promise<SdkLook>

  /** The server's usage state. */
  offerPlanWindows(fiveHour: PlanBucket | null, sevenDay: PlanBucket | null, at: number, noFive: boolean): void
  offerModelWeeks(models: LlmWeek[], at?: number): void
  markModelWeeksStale(): void
  setProbeHealth(ok: boolean, since: number | null): void
  /** The usage as the server has it now (opaque here: refreshUsage returns it). */
  usage(): unknown
  /** Whether the usage can't be read at all now (signed out, no plan, on hold). */
  usageStale(): boolean
  account(): AccountNow
  /** A session on the subscription works or its agents run. */
  anythingWorking(): boolean
  /** Clients connected (any kind), and phones among them. */
  clientCount(): number
  phoneCount(): number
  /** Calls [f] with every message the server sends its clients. */
  onBroadcast(f: (msg: unknown) => void): void

  log(...parts: unknown[]): void
  /** The debug log's two lines (fixed words; the fields as given here). */
  debugStart(fields: { reason: string }): void
  debugEnd(fields: { reason: string; ok: boolean; read: string; ms: number }): void
}

export type ProbeOutcome = { ok: boolean; why: string; screen: AllowanceScreen | null; text: string | null; at?: number | null }

export type RunProbeOptions = { file?: string | null; cols?: number; rows?: number; configDir?: string }

export type UsageProbe = {
  runProbe(o?: RunProbeOptions): Promise<ProbeOutcome>
  probeUsage(why: string): Promise<boolean>
  refreshUsage(): Promise<unknown>
  waitMs(working?: boolean, watched?: boolean): number
  timedLookDue(now?: number): string | null
  sweepStatusLines(dir?: string, now?: number): number
  start(): void
}

/**
 * The probe's sense of time. The default is the real clock with real timers; tests give their own
 * (a second, optional argument to `openUsageProbe`), so no test waits for real seconds.
 */
export type ProbeClock = {
  now(): number
  /** Resolves after [ms]. Used inside a look, so it must not be dropped while the look runs. */
  sleep(ms: number): Promise<void>
  /** Calls [f] every [ms]; must never keep the process alive. */
  every(ms: number, f: () => void): void
  /** Calls [f] once after [ms]; must never keep the process alive. */
  after(ms: number, f: () => void): void
}
