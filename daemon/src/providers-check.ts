// Checking a provider's address and key before a session needs them (docs/PROTOCOL.md, "Providers",
// ProviderCheck), under the names its callers use: providers/check.ts, written from a description and
// kept as it came, with the daemon's log and a fetch tests can replace.
import { log } from './util.ts'
import { openProviderCheck } from './providers/check.ts'
import type { CheckInput, HttpGet, BackendTrial } from './providers/contract.ts'

export { llmIds as modelIds } from './providers/keys.ts'
export type { TrialResult as CheckState, BackendTrial as ProviderCheck } from './providers/contract.ts'

let fetcher: HttpGet = (url, init) => fetch(url, init)
/** Tests answer from a stand-in instead of the network. */
export function swapCheckFetch(f: HttpGet): void {
  fetcher = f
}

const checker = openProviderCheck({ fetch: (url, init) => fetcher(url, init), log })

export const checkBackend = (o: CheckInput, now?: number): Promise<BackendTrial> => checker.checkProvider(o, now)
