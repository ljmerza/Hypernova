// providers/check.ts (sealed, kept as written) wired to the daemon's log and to a fetch the tests swap,
// under its callers' names. docs/PROTOCOL.md, "Providers", ProviderCheck.
import { log } from './util.ts'
import { openProviderCheck } from './providers/check.ts'
import type { CheckInput, HttpGet, BackendTrial } from './providers/contract.ts'

export { llmIds as modelIds } from './providers/keys.ts'
export type { TrialResult as CheckState, BackendTrial as ProviderCheck } from './providers/contract.ts'

let fetcher: HttpGet = (url, init) => fetch(url, init)
export function swapCheckFetch(f: HttpGet): void {
  fetcher = f
}

const checker = openProviderCheck({ fetch: (url, init) => fetcher(url, init), log })

export const checkBackend = (o: CheckInput, now?: number): Promise<BackendTrial> => checker.checkProvider(o, now)
