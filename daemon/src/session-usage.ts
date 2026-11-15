// Modified by Leonardo Merza, 2026. See NOTICE.
// One session's usage for the chat's strip (docs/PROTOCOL.md, "Session usage, the to-do list and Rewind"),
// under the names its callers use. Reading the transcripts, the status line and the model table is
// usage/session/, written from a description and kept as it came; this file gives it the daemon's parts.
import { join } from 'node:path'
import { SUPPORT } from './util.ts'
import { getUsage } from './hub.ts'
import { isSubscription } from './store.ts'
import { openSessionUsage, type SessionRef, type SessionUsage } from './usage/session/session.ts'

export { callCost, contextWindow, modelInfo } from './usage/session/prices.ts'
export type { SessionTokens, SessionUsage } from './usage/session/contract.ts'

const reader = openSessionUsage({
  statusLineFolder: join(SUPPORT, 'statusline'),
  usage: () => {
    const u = getUsage()
    return { fiveHour: u.fiveHour, sevenDay: u.sevenDay, source: u.source }
  },
  isSubscription: (id) => isSubscription(id),
})

export const sessionUsage = (rec: SessionRef): SessionUsage => reader.sessionUsage(rec)
