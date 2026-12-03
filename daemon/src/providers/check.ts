// The provider editor's "Check" button: does this address answer as an Anthropic-compatible API, and does this key work?
import type { BackendBalance, BackendTrial, CheckHost, CheckInput, ProviderChecker, TrialResult } from './contract.ts'
import { discard, errorName, getInit, loadJson } from './http.ts'
import { llmIds, readKeyInfo } from './keys.ts'

export type { CheckHost, CheckInput, ProviderChecker } from './contract.ts'

type Suffix = '/v1/key' | '/v1/models'

/**
 * The address a check asks: the base address's path with `suffix` added, its query and fragment dropped.
 * Null (never asked) when the base isn't a URL, isn't http: or https:, or carries a user name or password.
 */
export function checkUrl(baseUrl: string, suffix: Suffix): URL | null {
  if (typeof baseUrl !== 'string' || !URL.canParse(baseUrl)) return null
  const base = new URL(baseUrl)
  const webScheme = base.protocol === 'https:' || base.protocol === 'http:'
  const credentials = base.username.length > 0 || base.password.length > 0
  if (!webScheme || credentials) return null
  const target = new URL(base.origin)
  target.pathname = base.pathname.replace(/\/+$/, '') + suffix
  return target
}

/** The states a non-2xx answer names; any other non-2xx status means nothing usable answers. */
const BY_STATUS: ReadonlyMap<number, TrialResult> = new Map<number, TrialResult>([
  [401, 'key_refused'], [403, 'key_refused'],
  [402, 'credit_out'],
  [429, 'capped'],
  [404, 'nothing_there'], [405, 'nothing_there'],
])

const NOT_AN_API = 'Something answers there, but not as an Anthropic-compatible API. Check the address.'
const NO_ANSWER = 'Nothing answers at this address.'

/** What a check carries besides its state. */
type CheckDetails = { llms?: string[]; credit?: BackendBalance }

function words(result: TrialResult, who: string, found: CheckDetails): string {
  if (result === 'fine') {
    const left = found.credit?.leftOver
    if (typeof left === 'number') return `Key works. $${left.toFixed(2)} left.`
    const n = found.llms?.length ?? 0
    if (n === 1) return 'Key works. 1 model.'
    if (n > 1) return `Key works. ${n} models.`
    return 'Key works.'
  }
  if (result === 'key_refused') return `${who} refused this key.`
  if (result === 'credit_out') return `${who} is out of credits.`
  if (result === 'capped') return `${who} is rate limiting this key. Try again in a minute.`
  if (result === 'nothing_there') return NOT_AN_API
  return NO_ANSWER
}

function trial(result: TrialResult, who: string, now: number, found: CheckDetails = {}): BackendTrial {
  return {
    condition: result,
    content: words(result, who, found),
    llms: found.llms ?? null,
    credit: found.credit ?? null,
    verifiedTime: now,
  }
}

/** `o.name` trimmed, else what the kind is called. */
function displayName(o: CheckInput): string {
  const given = typeof o.name === 'string' ? o.name.trim() : ''
  if (given) return given
  return o.kind === 'openrouter' ? 'OpenRouter' : 'The provider'
}

/** The key, or null when there is none worth sending (missing or blank). */
function usableKey(apiKey: unknown): string | null {
  return typeof apiKey === 'string' && apiKey.trim().length > 0 ? apiKey : null
}

/** OpenRouter: the key's own record. Any other kind: the free model list, the key given both ways gateways take it. */
function plan(viaOpenRouter: boolean, key: string | null): { suffix: Suffix; headers: Record<string, string> } {
  const headers: Record<string, string> = { accept: 'application/json' }
  if (viaOpenRouter) {
    if (key !== null) headers.authorization = `Bearer ${key}`
    return { suffix: '/v1/key', headers }
  }
  if (key !== null) {
    headers.authorization = `Bearer ${key}`
    headers['x-api-key'] = key
    headers['anthropic-version'] = '2023-06-01'
  }
  return { suffix: '/v1/models', headers }
}

export function openProviderCheck(host: CheckHost): ProviderChecker {
  const say = (line: string): void => {
    try {
      host.log(line)
    } catch {
      // a failing log never fails the check
    }
  }

  async function ask(o: CheckInput, now: number): Promise<BackendTrial> {
    const who = displayName(o)
    const viaOpenRouter = o.kind === 'openrouter'
    const key = usableKey(o.apiKey)
    if (viaOpenRouter && key === null) return trial('key_refused', who, now)

    const { suffix, headers } = plan(viaOpenRouter, key)
    const url = checkUrl(o.baseUrl, suffix)
    if (url === null) return trial('no_route', who, now)

    let res: Response
    try {
      res = await host.fetch(url, getInit(headers))
    } catch (e) {
      say(`provider check: unreachable ${errorName(e)}`)
      return trial('no_route', who, now)
    }

    if (!res.ok) {
      discard(res)
      const named = BY_STATUS.get(res.status)
      if (named !== undefined) return trial(named, who, now)
      say(`provider check: answered ${res.status}`)
      return trial('no_route', who, now)
    }

    const body = await loadJson(res)
    if (!viaOpenRouter) return trial('fine', who, now, { llms: llmIds(body) })
    const credit = readKeyInfo(body, now)
    return credit === null ? trial('nothing_there', who, now) : trial('fine', who, now, { credit })
  }

  async function checkProvider(o: CheckInput, now: number = Date.now()): Promise<BackendTrial> {
    try {
      return await ask(o, now)
    } catch (e) {
      // Never throws: anything unexpected reads as nothing answering.
      say(`provider check: unreachable ${errorName(e)}`)
      return trial('no_route', '', now)
    }
  }

  return { checkProvider }
}
