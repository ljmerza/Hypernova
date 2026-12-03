// Sessions a restart of the Mac cut short (docs/PROTOCOL.md, "After a restart of the Mac"), under the
// names their callers use. The file of open sessions, the boot time and the marks are machine/reboot.ts,
// written from a description and kept as it came; this file gives it the daemon's file, writer and clock.
import { readFileSync } from 'node:fs'
import { uptime } from 'node:os'
import { join } from 'node:path'
import { containerized } from './platform.ts'
import { STATE_DIR, log, storeJson } from './util.ts'
import { openRestarts } from './machine/reboot.ts'

export { HALTED_RETAIN_MS as CUT_KEEP_MS, HALTED_CAP as CUT_MAX, HALTED_RECENT_MS as CUT_RECENT_MS, OPEN_SLACK_MS as OPEN_GRACE_MS, containerBootTime as containerStartedAt, stoppedEarly as cutShort } from './machine/reboot.ts'
export type { OpenDocument as OpenFile } from './machine/contract.ts'

const restarts = openRestarts({
  file: join(STATE_DIR, 'open-sessions.json'),
  writeJson: (path, value) => storeJson(path, value),
  log,
  hostBootedAt: () => Math.round(Date.now() - uptime() * 1000),
  bootedAtOverride: process.env.HYPERNOVA_BOOTED_AT,
  inContainer: () => containerized(),
  readText: (path) => readFileSync(path, 'utf8'),
})

export const systemStart = restarts.bootedAt
export const predatesBoot = restarts.fromBeforeBoot
export const beginAfterBoot = restarts.startAfterBoot
export const rememberOpen = restarts.noteOpen
export const restartsOnBoot = restarts.runsAgain
export const endedByRestart = restarts.cutByRestart
