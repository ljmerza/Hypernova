// What's left to spend on an OpenRouter key (docs/PROTOCOL.md, "Providers", Balance), under the names its
// callers use. Reading it, when, and what it says about the provider's status is providers/balance.ts,
// written from a description and kept as it came; this file gives it the daemon's parts and starts it.
import { log } from './util.ts'
import { findBackend, listBackends, backendBalanceSource, providerUrl, type ProviderRecord } from './store.ts'
import { fanOut, listChats } from './hub.ts'
import { ownState } from './own-names.ts'
import { providerToWire } from './http/settings-wire.ts'
import type { BackendBalance as StoreBalance } from './store/contract.ts'
import { clearBackendStatus, backendKeyRefused, backendStatus } from './account.ts'
import { openBalances } from './providers/balance.ts'
import type { HttpGet, BackendBalance } from './providers/contract.ts'

export { readKeyInfo as parseKey } from './providers/keys.ts'

let fetcher: HttpGet = (url, init) => fetch(url, init)
/** Tests read balances from a stand-in instead of the network. */
export function swapFetch(f: HttpGet): void {
  fetcher = f
}

const balances = openBalances({
  findProvider: (id) => findBackend(id),
  listProviders: () => listBackends(),
  providerUrl: (base, path) => providerUrl(base, path),
  // The piece reads a session's state and provider in the server's own names and words.
  listSessions: () => listChats().map((s) => ({ state: ownState(s.condition) ?? s.condition, providerId: s.backendRef })),
  providerStatus: (id) => backendStatus(id),
  clearProviderStatus: (id) => clearBackendStatus(id),
  providerKeyRefused: (id, text, at) => backendKeyRefused(id, text, at),
  publishProviders: () => fanOut({ topic: 'backends.changed', backends: listBackends().map(providerToWire) }),
  fetch: (url, init) => fetcher(url, init),
  log,
})
/**
 * A balance as the providers piece makes it (the wire's names), in the store's own names: the store's views keep
 * them, as the hypernova command reads them, and the wire's are given where a view is sent (http/settings-wire.ts).
 */
function storeBalance(b: BackendBalance | null): StoreBalance | null {
  if (!b) return null
  const error = b.trouble === 'key_refused' ? 'bad_key' : b.trouble === 'no_route' ? 'unreachable' : null
  return { remaining: b.leftOver, usedToday: b.spentToday, freeLeft: b.freeRemaining, freeLimit: b.freeCap, checkedAt: b.verifiedTime, error }
}
backendBalanceSource((id) => storeBalance(balances.balanceOf(id)))
balances.start()

export const canAskCredit = (p: ProviderRecord | null | undefined): p is ProviderRecord & { apiKey: string; baseUrl: string } => balances.hasBalance(p)
export const keyAddress = balances.keyUrl
export const askBalance = (id: string, asked?: boolean, now?: number): Promise<BackendBalance | null> => balances.checkBalance(id, asked, now)
export const noteCreditOut = (id: string, budget?: boolean): void => balances.noteNoCredit(id, budget)
export const backendSaved = (id: string, newKey: boolean): Promise<void> => balances.providerSaved(id, newKey)
