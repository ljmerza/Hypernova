// Modified by Leonardo Merza, 2026. See NOTICE.
// What's left to spend on an OpenRouter key (docs/PROTOCOL.md, "Providers", Balance), under the names its
// callers use. Reading it, when, and what it says about the provider's status is providers/balance.ts,
// written from a description and kept as it came; this file gives it the daemon's parts and starts it.
import { log } from './util.ts'
import { findProvider, listProviders, providerBalanceSource, providerUrl, type ProviderRecord } from './store.ts'
import { broadcast, listSessions } from './hub.ts'
import { ownState } from './own-names.ts'
import { providerToWire } from './http/settings-wire.ts'
import type { ProviderBalance as StoreBalance } from './store/contract.ts'
import { clearProviderStatus, providerKeyRefused, providerStatus } from './account.ts'
import { openBalances } from './providers/balance.ts'
import type { Fetch, ProviderBalance } from './providers/contract.ts'

export { parseKey } from './providers/keys.ts'

let fetcher: Fetch = (url, init) => fetch(url, init)
/** Tests read balances from a stand-in instead of the network. */
export function useFetch(f: Fetch): void {
  fetcher = f
}

const balances = openBalances({
  findProvider: (id) => findProvider(id),
  listProviders: () => listProviders(),
  providerUrl: (base, path) => providerUrl(base, path),
  // The piece reads a session's state and provider in the server's own names and words.
  listSessions: () => listSessions().map((s) => ({ state: ownState(s.condition) ?? s.condition, providerId: s.backendRef })),
  providerStatus: (id) => providerStatus(id),
  clearProviderStatus: (id) => clearProviderStatus(id),
  providerKeyRefused: (id, text, at) => providerKeyRefused(id, text, at),
  publishProviders: () => broadcast({ topic: 'backends.changed', backends: listProviders().map(providerToWire) }),
  fetch: (url, init) => fetcher(url, init),
  log,
})
/**
 * A balance as the providers piece makes it (the wire's names), in the store's own names: the store's views keep
 * them, as the hypernova command reads them, and the wire's are given where a view is sent (http/settings-wire.ts).
 */
function storeBalance(b: ProviderBalance | null): StoreBalance | null {
  if (!b) return null
  const error = b.trouble === 'key_refused' ? 'bad_key' : b.trouble === 'no_route' ? 'unreachable' : null
  return { remaining: b.leftOver, usedToday: b.spentToday, freeLeft: b.freeRemaining, freeLimit: b.freeCap, checkedAt: b.verifiedTime, error }
}
providerBalanceSource((id) => storeBalance(balances.balanceOf(id)))
balances.start()

export const hasBalance = (p: ProviderRecord | null | undefined): p is ProviderRecord & { apiKey: string; baseUrl: string } => balances.hasBalance(p)
export const keyUrl = balances.keyUrl
export const checkBalance = (id: string, asked?: boolean, now?: number): Promise<ProviderBalance | null> => balances.checkBalance(id, asked, now)
export const noteNoCredit = (id: string, budget?: boolean): void => balances.noteNoCredit(id, budget)
export const providerSaved = (id: string, newKey: boolean): Promise<void> => balances.providerSaved(id, newKey)
