// Types only: every shape and host of the battery and restarts modules.

// ---- The battery ----

export type Battery = {
  percent: number
  charging: boolean
  /** On the power adapter, charging or not; false on the battery itself. */
  onAC: boolean
  /** Discharging: until empty; charging: until full; else, or while unknown, null. */
  minutesLeft: number | null
}

/** The battery's own estimates, minutes. */
export type BatteryTimes = { toEmpty: number | null; toFull: number | null }

export type Estimate = { at: number; charging: boolean; percent: number; minutes: number }

/** What the two programs printed (null: couldn't say this time). */
export type BatteryRead = { pmset: string | null; ioreg: string | null }

export type BatteryMessage = { t: 'battery'; battery: Battery | null }

export type BatteryHost = {
  broadcast(msg: BatteryMessage): void
  log(...parts: unknown[]): void
  /** The two programs; tests point them elsewhere. Default '/usr/bin/pmset' and '/usr/sbin/ioreg'. */
  pmsetPath?: string
  ioregPath?: string
}

export type BatteryReader = {
  steadyBattery(b: Battery | null, fromBattery: boolean, now: number): Battery | null
  getBattery(): Battery | null
  noteBattery(next: Battery | null): void
  readBattery(read?: () => Promise<BatteryRead>): Promise<void>
  startBattery(): void
}

/**
 * Optional clock and timer for `openBattery` (an addition of this implementation: tests use it to
 * drive the minute timer by a fake wall clock). Defaults: `Date.now`, `setInterval`, `clearInterval`.
 */
export type BatteryClock = {
  now?: () => number
  setInterval?: (fn: () => void, ms: number) => unknown
  clearInterval?: (handle: unknown) => void
}

// ---- Restarts ----

export type OpenFile = { at: number; open: string[]; cut: Record<string, number> }

export type RestartHost = {
  /** The file: `<state>/open-sessions.json`. */
  file: string
  /** Writes [value] as JSON to [path] (the server's own writer). May throw. */
  writeJson(path: string, value: unknown): void
  log(...parts: unknown[]): void
  /** The machine's own boot time by its uptime (epoch ms). */
  hostBootedAt(): number
  /** A boot time given for tests and test servers (the HYPERNOVA_BOOTED_AT variable), or undefined. */
  bootedAtOverride: string | undefined
  /** Whether the server runs in a container. */
  inContainer(): boolean
  /** Reads a file as text (the container check reads /proc/1/stat). */
  readText(path: string): string
}

export type Restarts = {
  bootedAt(): number
  fromBeforeBoot(startedAt: unknown): boolean
  startAfterBoot(
    lastActivity: (id: string) => number | undefined,
    phoneSessions?: () => string[],
    now?: number,
  ): string[]
  noteOpen(ids: Iterable<string>, now?: number): string[]
  runsAgain(id: string): void
  cutByRestart(id: string, now?: number): boolean
}
