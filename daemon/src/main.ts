// Modified by Leonardo Merza, 2026. See NOTICE.
// Hypernova daemon entry point.
import { log, VERSION, API_PORT, LOCAL_PORT } from './util.ts'
import { broadcast, discover, discoverOlder, pollRegistry, pollTranscripts, tickUsage } from './hub.ts'
import { pollStatusLine } from './services.ts'
import { ensureProjectsRoot } from './files.ts'
import { announceApp, appInfo, sendClaudeStartMode, startServers } from './http.ts'
import { startReleaseCheck } from './releases.ts'
import { serverUpdateHook, startServerUpdate, updateView } from './server-update.ts'
import { refreshClaudeCommands, scanTerms, attachWaitingJobs, watchMenus, writeHnBin } from './terms.ts'
import { refreshHooks, refreshShell } from './hooks.ts'
import { startAccount } from './account.ts'
import { reapAttachments } from './attachments.ts'
import { reapClientLogs } from './client-logs.ts'
import { pollAgents } from './agents.ts'
import { pollClaudeAgents } from './claude-agents.ts'
import { cleanSpeechTemp } from './speech.ts'
import { startActivity } from './activity-link.ts'
import { startDeferred, waitingAttachments } from './deferred-link.ts'
import { startBattery } from './battery.ts'
import { startAwake } from './awake.ts'
import { startAutomations } from './automations.ts'
import { startUsageProbe } from './usage-probe.ts'
import { PLATFORM, has } from './platform.ts'
import { startCodex } from './codex/client.ts'
import { tickCodex } from './codex/account.ts'
import { restoreCodex } from './codex/sessions.ts'
import { dbg, dbgError } from './debug-log.ts'

log(`hypernova daemon ${VERSION} starting on ${PLATFORM} (pid ${process.pid}, api ${API_PORT}, local ${LOCAL_PORT})`)
process.on('uncaughtException', (e) => {
  log('uncaught', e)
  dbgError('error', 'uncaught', e)
})
process.on('unhandledRejection', (e) => {
  log('unhandled rejection', e)
  dbgError('error', 'unhandled-rejection', e)
})
dbg('debug', 'daemon-start', { version: VERSION, platform: PLATFORM, pid: process.pid })

// The folder new projects go in, on first run where the owner keeps code (files.ts).
try {
  ensureProjectsRoot()
} catch (e) {
  log('projects folder not checked', e)
}
writeHnBin()
refreshShell()
refreshHooks()
refreshClaudeCommands()
discover()
// The rest of what /resume would offer, for History, without holding the start up.
// Deferred messages start after it: an item must never find its session missing because it isn't read yet.
void discoverOlder().then((n) => n && log('history: read', n, 'older conversations')).catch((e) => log('history: reading older conversations failed', e)).finally(startDeferred)
// Codex's threads Hypernova knows (codex/sessions.ts), before the terminals link to them.
restoreCodex()
scanTerms()
pollRegistry()
pollClaudeAgents()
pollStatusLine()
startServers()
// Codex's shared app-server, only when the owner uses Codex (codex/client.ts).
startCodex()
startAccount()
// The Mac's battery and Stay awake (pmset, caffeinate): nothing to read or hold on Linux.
if (has('battery')) startBattery()
startAwake()
reapAttachments(waitingAttachments())
reapClientLogs()
cleanSpeechTemp()
startActivity()
// The per-model weeks (Fable, Sonnet) only Claude Code's /usage screen shows, and readings of the
// 5-hour window and the week for the pace: while a client is connected, every 2 minutes while
// something works, else every 15, and after a limit.
startUsageProbe()
// After the servers, the account, the battery and Stay awake: automations fire off all of them.
void startAutomations()
// The server updating itself (server-update.ts, settings.autoUpdate, on unless turned off): an
// update this start is the result of is said now.
const justUpdated = startServerUpdate({
  changed: () => broadcast({ t: 'update', update: updateView() }),
})
// The app's GitHub releases (releases.ts): a newer one's APK is fetched, checked and offered to the
// phones, 30 s after start (5 s right after the server updated itself, so the phones are offered
// the release's app at once) and every 6 hours, while settings.releaseCheck isn't off; then the
// release goes to the server's own update.
startReleaseCheck({ offered: () => appInfo()?.versionCode ?? null, published: announceApp, server: serverUpdateHook }, justUpdated ? 5000 : undefined)

setInterval(pollRegistry, 2000)
setInterval(pollTranscripts, 700)
setInterval(pollAgents, 2000)
setInterval(pollClaudeAgents, 5000) // settings.claudeAgents: the whole `claude agents` list, finished jobs too
setInterval(pollStatusLine, 3000)
setInterval(tickUsage, 3000) // a window that resets with nothing running is announced then
setInterval(tickCodex, 3000) // and Codex's
setInterval(sendClaudeStartMode, 3000) // a terminal's /config or a hand edit: what forms open on (Codex's comes with its tick)
setInterval(scanTerms, 1500)
setInterval(watchMenus, 800)
// A `claude agents` job's ask this restart handed back to its own dialog: the phone gets it as a card
// (terms.ts). A second look for a job the first poll of `claude agents` hadn't found yet.
setTimeout(attachWaitingJobs, 4000)
setTimeout(attachWaitingJobs, 20_000)
setInterval(() => reapAttachments(waitingAttachments()), 6 * 3600_000)
setInterval(reapClientLogs, 6 * 3600_000)

for (const sig of ['SIGTERM', 'SIGINT'] as const) {
  process.on(sig, () => {
    log(`stopping (${sig})`)
    dbg('debug', 'daemon-stop', { signal: sig })
    process.exit(0)
  })
}
