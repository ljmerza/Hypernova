// Modified by Leonardo Merza, 2026. See NOTICE.
// The server's entry point (`node main.ts`): starts every module, in order, and keeps them ticking.
import { startAccount } from './account.ts'
import { startActivity } from './activity-link.ts'
import { pollAgents } from './agents.ts'
import { reapAttachments } from './attachments.ts'
import { startBattery } from './battery.ts'
import { pollClaudeAgents } from './claude-agents.ts'
import { reapClientLogs } from './client-logs.ts'
import { restoreCodex, startCodex, tickCodex } from './codex-link.ts'
import { dbg, dbgError } from './debug-log.ts'
import { startDeferred, waitingAttachments } from './deferred-link.ts'
import { ensureProjectsRoot } from './files.ts'
import { refreshHooks, refreshShell } from './hooks.ts'
import { announceApp, appInfo, sendClaudeStartMode, startServers } from './http.ts'
import { broadcast, discover, discoverOlder, pollRegistry, pollTranscripts, tickUsage } from './hub.ts'
import { has, PLATFORM } from './platform.ts'
import { startReleaseCheck } from './releases.ts'
import { serverUpdateHook, startServerUpdate, updateView } from './server-update.ts'
import { pollStatusLine } from './services.ts'
import { attachWaitingJobs, refreshClaudeCommands, scanTerms, watchMenus, writeHnBin } from './terms.ts'
import { startUsageProbe } from './usage-probe.ts'
import { API_PORT, LOCAL_PORT, log, VERSION } from './util.ts'

// 1. Before anything else
log(`hypernova ${VERSION} starting on ${PLATFORM} as pid ${process.pid}, api ${API_PORT}, local ${LOCAL_PORT}`)
process.on('uncaughtException', (e) => {
  log('uncaught', e)
  dbgError('error', 'uncaught', e)
})
process.on('unhandledRejection', (e) => {
  log('unhandled rejection', e)
  dbgError('error', 'unhandled-rejection', e)
})
dbg('debug', 'daemon-start', { version: VERSION, platform: PLATFORM, pid: process.pid })

// 2. Starting, in this order
try {
  ensureProjectsRoot()
} catch (e) {
  log('cannot check or create the folder for new projects, continuing anyway', e)
}
writeHnBin()
refreshShell()
refreshHooks()
refreshClaudeCommands()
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
restoreCodex()
scanTerms()
pollRegistry()
pollClaudeAgents()
pollStatusLine()
startServers()
startCodex()
startAccount()
if (has('battery')) startBattery()
reapAttachments(waitingAttachments())
reapClientLogs()
startActivity()
startUsageProbe()
const justUpdated = startServerUpdate({ changed: () => broadcast({ topic: 'upgrade.changed', upgrade: updateView() }) })
startReleaseCheck(
  { offered: () => appInfo()?.versionCode ?? null, published: announceApp, server: serverUpdateHook },
  justUpdated ? 5000 : undefined,
)

// 3. Then, on timers (periods in ms): one timer per function, called with no arguments.
const SIX_HOURS = 6 * 60 * 60 * 1000
const every = (ms: number, tick: () => unknown): void => {
  setInterval(() => tick(), ms)
}
every(700, pollTranscripts)
every(800, watchMenus) // a rejection is left to the unhandled-rejection handler
every(1500, scanTerms)
every(2000, pollRegistry)
every(2000, pollAgents)
every(3000, pollStatusLine)
every(3000, tickUsage)
every(3000, tickCodex)
every(3000, sendClaudeStartMode)
every(5000, pollClaudeAgents)
every(SIX_HOURS, () => reapAttachments(waitingAttachments()))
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
