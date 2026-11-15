// Modified by Leonardo Merza, 2026. See NOTICE.
// Checking a provider's address and key before a session needs them (docs/PROTOCOL.md, "Providers",
// ProviderCheck), under the names its callers use: providers/check.ts, written from a description and
// kept as it came, with the daemon's log and a fetch tests can replace.
import { log } from './util.ts'
import { openProviderCheck } from './providers/check.ts'
import type { CheckInput, Fetch, ProviderCheck } from './providers/contract.ts'

export { modelIds } from './providers/keys.ts'
export type { CheckState, ProviderCheck } from './providers/contract.ts'

let fetcher: Fetch = (url, init) => fetch(url, init)
/** Tests answer from a stand-in instead of the network. */
export function useCheckFetch(f: Fetch): void {
  fetcher = f
}

const checker = openProviderCheck({ fetch: (url, init) => fetcher(url, init), log })

export const checkProvider = (o: CheckInput, now?: number): Promise<ProviderCheck> => checker.checkProvider(o, now)
