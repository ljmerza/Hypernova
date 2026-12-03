// Types only: every shape and host of the battery and restarts modules.

// ---- The battery ----

/** The computer's battery as the apps receive it (wire names: see wire/mapping.tsv, context `Battery`). */
export type Power = {
  /** The percentage, 0–100 (was `percent`). */
  charge: number
  /** Charging (was `charging`). */
  plugged: boolean
  /** On the power adapter, charging or not; false on the battery itself (was `onAC`). */
  onMains: boolean
  /** Minutes: discharging, until empty; charging, until full; else, or while unknown, null (was `minutesLeft`). */
  runtimeLeft: number | null
}

/** The battery's own estimates, minutes. */
export type PowerTimes = { toEmpty: number | null; toFull: number | null }

export type Forecast = { at: number; charging: boolean; percent: number; minutes: number }

/** What the two programs printed (null: couldn't say this time). */
export type PowerRead = { pmset: string | null; ioreg: string | null }

/** The live-feed message (was `{ t: 'battery'; battery }`). */
export type BatteryMessage = { topic: 'power.changed'; power: Power | null }

export type BatteryHost = {
  broadcast(msg: BatteryMessage): void
  log(...parts: unknown[]): void
  /** The two programs; tests point them elsewhere. Default '/usr/bin/pmset' and '/usr/sbin/ioreg'. */
  pmsetPath?: string
  ioregPath?: string
}

export type BatteryReader = {
  steadyBattery(b: Power | null, fromBattery: boolean, now: number): Power | null
  getBattery(): Power | null
  noteBattery(next: Power | null): void
  readBattery(read?: () => Promise<PowerRead>): Promise<void>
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

export type OpenDocument = { at: number; open: string[]; cut: Record<string, number> }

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
