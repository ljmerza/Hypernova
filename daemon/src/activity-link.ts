// The Activity ledger (activity/ledger.ts) opened for this daemon, and what the rest of the daemon
// tells it. docs/PROTOCOL.md, "Activity".
import { join } from 'node:path'
import { CLAUDE_DIR, STATE_DIR, log } from './util.ts'
import { openLedger, type Ledger } from './activity/ledger.ts'

let opened: Ledger | null = null

/** The daemon's one ledger, opened on first use. */
export function ledger(): Ledger {
  opened ??= openLedger({
    claudeHome: CLAUDE_DIR,
    storeFile: join(STATE_DIR, 'activity.json'),
    priorStoreFile: join(STATE_DIR, 'stats.json'),
    priorCodexFile: join(STATE_DIR, 'codex-stats.json'),
    warn: (m) => log('activity:', m),
  })
  return opened
}

/** Its periodic look, and nothing counted is lost when the daemon stops. */
export function startActivity(): void {
  ledger().start()
  process.on('exit', () => {
    try {
      ledger().flush()
    } catch {}
  })
}

/** Who sent a request: a paired device, or (no device) the local admin token. */
export type Sender = { deviceId: string | null; local: boolean }
const paired = (c: Sender) => c.deviceId != null && !c.local

/** A prompt or a new session from a client; [via] is its body's `inputMethod`, `dictation` when it was dictated (wire mapping). */
export const noteInbound = (c: Sender, via: unknown) => ledger().noteInbound({ paired: paired(c), dictated: via === 'dictation' })
/** An approval answered through a client. */
export const noteDecision = (c: Sender) => ledger().noteDecision({ paired: paired(c) })
