// Modified by Leonardo Merza, 2026. See NOTICE.
// One session's usage for the chat's strip (docs/PROTOCOL.md, "Session usage, the to-do list and Rewind"),
// under the names its callers use. Reading the transcripts, the status line and the model table is
// usage/session/, written from a description and kept as it came; this file gives it the daemon's parts.
import { join } from 'node:path'
import { SUPPORT } from './util.ts'
import { getSession, getUsage } from './hub.ts'
import { getManaged, isSubscription } from './store.ts'
import { openSessionUsage, type SessionRef, type SessionUsage } from './usage/session/session.ts'

export { callCost, contextWindow, modelInfo } from './usage/session/prices.ts'
export type { SessionTokens, SessionUsage } from './usage/session/contract.ts'

const reader = openSessionUsage({
  statusLineFolder: join(SUPPORT, 'statusline'),
  // The windows Claude Code's status lines reported, per model (docs/DECISIONS.md, "CTX from the window Claude Code reports").
  windowsFile: join(SUPPORT, 'context-windows.json'),
  usage: () => {
    const u = getUsage()
    return { shortWindow: u.shortWindow, weeklyWindow: u.weeklyWindow, comesFrom: u.comesFrom }
  },
  isSubscription: (id) => isSubscription(id),
})

export const sessionUsage = (rec: SessionRef): SessionUsage => reader.sessionUsage(rec)

const BIG_WINDOW = /\[1m\]/i

/**
 * How full an SDK-run session's context is, for its record's contextPct (Home's card). The same window rule as
 * its /usage, with the model it asked for chosen as that route chooses it, so the card and the strip agree.
 */
export function sdkContextPct(id: string, model: string | null, used: number): number {
  const own = getSession(id)?.model ?? null
  const saved = getManaged(id)?.model ?? null
  const asked = own !== null && BIG_WINDOW.test(own) ? own : saved !== null && BIG_WINDOW.test(saved) ? saved : own
  return reader.contextOf({ id, model, used, asked }).pct
}
