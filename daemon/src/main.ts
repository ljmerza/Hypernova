// The server's entry point (`node main.ts`): starts every module, in order, and keeps them ticking.
import { startIdentity } from './account.ts'
import { startActivity } from './activity-link.ts'
import { pollWorkers } from './agents.ts'
import { reapEnclosures } from './attachments.ts'
import { startPower } from './battery.ts'
import { pollClaudeAgents } from './claude-agents.ts'
import { reapClientLogs } from './client-logs.ts'
import { reviveCodex, beginCodex, codexHeartbeat } from './codex-link.ts'
import { dbg, dbgError } from './debug-log.ts'
import { startDeferred, waitingAttachments } from './deferred-link.ts'
import { ensureWorkspacesRoot } from './files.ts'
import { renewHooks, rewriteShellBlock } from './hooks.ts'
import { announceApp, appFacts, sendClaudeStartMode, openListeners } from './http.ts'
import { fanOut, discover, discoverOlder, scanRegistry, scanTranscripts, tickAllowance } from './hub.ts'
import { has, THIS_OS } from './platform.ts'
import { startReleaseCheck } from './releases.ts'
import { serverUpdateHook, startServerUpdate, updateView } from './server-update.ts'
import { readStatusLine } from './services.ts'
import { attachWaitingJobs, refreshClaudeShortcuts, scanTtys, watchDialogs, writeHnLauncher } from './terms.ts'
import { startAllowanceProbe } from './usage-probe.ts'
import { LOOPBACK_PORT, CLI_PORT, log, APP_RELEASE } from './util.ts'

// 1. Before anything else
log(`hypernova ${APP_RELEASE} starting on ${THIS_OS} as pid ${process.pid}, api ${LOOPBACK_PORT}, local ${CLI_PORT}`)
process.on('uncaughtException', (e) => {
  log('uncaught', e)
  dbgError('error', 'uncaught', e)
})
process.on('unhandledRejection', (e) => {
  log('unhandled rejection', e)
  dbgError('error', 'unhandled-rejection', e)
})
dbg('debug', 'daemon-start', { version: APP_RELEASE, platform: THIS_OS, pid: process.pid })

// 2. Starting, in this order
try {
  ensureWorkspacesRoot()
} catch (e) {
  log('cannot check or create the folder for new projects, continuing anyway', e)
}
writeHnLauncher()
rewriteShellBlock()
renewHooks()
refreshClaudeShortcuts()
discover()
// The rest of the history is read in the background; the deferred work starts once it has settled.
discoverOlder()
  .then(
    (n) => {
      if (n > 0) log(`loaded ${n} older conversations from the history`)
    },
    (e: unknown) => log('failed to load the older conversations from the history', e),
  )
  .then(() => startDeferred())
reviveCodex()
scanTtys()
scanRegistry()
pollClaudeAgents()
readStatusLine()
openListeners()
beginCodex()
startIdentity()
if (has('battery')) startPower()
reapEnclosures(waitingAttachments())
reapClientLogs()
startActivity()
startAllowanceProbe()
const justUpdated = startServerUpdate({ changed: () => fanOut({ topic: 'upgrade.changed', upgrade: updateView() }) })
startReleaseCheck(
  { offered: () => appFacts()?.versionCode ?? null, published: announceApp, server: serverUpdateHook },
  justUpdated ? 5000 : undefined,
)

// 3. Then, on timers (periods in ms): one timer per function, called with no arguments.
const SIX_HOURS = 6 * 60 * 60 * 1000
const every = (ms: number, tick: () => unknown): void => {
  setInterval(() => tick(), ms)
}
every(700, scanTranscripts)
every(800, watchDialogs) // a rejection is left to the unhandled-rejection handler
every(1500, scanTtys)
every(2000, scanRegistry)
every(2000, pollWorkers)
every(3000, readStatusLine)
every(3000, tickAllowance)
every(3000, codexHeartbeat)
every(3000, sendClaudeStartMode)
every(5000, pollClaudeAgents)
every(SIX_HOURS, () => reapEnclosures(waitingAttachments()))
every(SIX_HOURS, reapClientLogs)
setTimeout(() => attachWaitingJobs(), 4000)
setTimeout(() => attachWaitingJobs(), 20_000)

// 4. Stopping
const stop = (signal: 'SIGTERM' | 'SIGINT'): void => {
  log(`server shutting down, received ${signal}`)
  dbg('debug', 'daemon-stop', { signal })
  process.exit(0)
}
process.on('SIGTERM', () => stop('SIGTERM'))
process.on('SIGINT', () => stop('SIGINT'))
