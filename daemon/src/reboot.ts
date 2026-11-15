// Modified by Leonardo Merza, 2026. See NOTICE.
// Sessions a restart of the Mac cut short (docs/PROTOCOL.md, "After a restart of the Mac"), under the
// names their callers use. The file of open sessions, the boot time and the marks are machine/reboot.ts,
// written from a description and kept as it came; this file gives it the daemon's file, writer and clock.
import { readFileSync } from 'node:fs'
import { uptime } from 'node:os'
import { join } from 'node:path'
import { inContainer } from './platform.ts'
import { SUPPORT, log, writeJson } from './util.ts'
import { openRestarts } from './machine/reboot.ts'

export { CUT_KEEP_MS, CUT_MAX, CUT_RECENT_MS, OPEN_GRACE_MS, containerStartedAt, cutShort } from './machine/reboot.ts'
export type { OpenFile } from './machine/contract.ts'

const restarts = openRestarts({
  file: join(SUPPORT, 'open-sessions.json'),
  writeJson: (path, value) => writeJson(path, value),
  log,
  hostBootedAt: () => Math.round(Date.now() - uptime() * 1000),
  bootedAtOverride: process.env.HYPERNOVA_BOOTED_AT,
  inContainer: () => inContainer(),
  readText: (path) => readFileSync(path, 'utf8'),
})

export const bootedAt = restarts.bootedAt
export const fromBeforeBoot = restarts.fromBeforeBoot
export const startAfterBoot = restarts.startAfterBoot
export const noteOpen = restarts.noteOpen
export const runsAgain = restarts.runsAgain
export const cutByRestart = restarts.cutByRestart
