// The provider editor's "Check" button.
import type { CheckHost, CheckInput, CheckState, ProviderBalance, ProviderCheck, ProviderChecker } from './contract.ts'
import { discard, errorName, getInit, readJson } from './http.ts'
import { modelIds, parseKey } from './keys.ts'

export type { CheckHost, CheckInput, ProviderChecker } from './contract.ts'

/**
 * `{baseUrl}{suffix}`: the base address's path with the suffix added, its query and fragment dropped.
 * Null for an address that isn't a URL, isn't http(s), or carries a user name or password: such an address is never asked.
 */
export function checkUrl(baseUrl: string, suffix: '/v1/key' | '/v1/models'): URL | null {
  let url: URL
  try {
    url = new URL(baseUrl)
  } catch {
    return null
  }
  if (url.protocol !== 'http:' && url.protocol !== 'https:') return null
  if (url.username !== '' || url.password !== '') return null
  url.search = ''
  url.hash = ''
  url.pathname = url.pathname.replace(/\/+$/, '') + suffix
  return url
}

function textFor(state: CheckState, name: string, models: string[] | null, balance: ProviderBalance | null): string {
  switch (state) {
    case 'ok':
      if (balance && balance.remaining !== null) return `Key works. $${balance.remaining.toFixed(2)} left.`
      if (models && models.length === 1) return 'Key works. 1 model.'
      if (models && models.length > 1) return `Key works. ${models.length} models.`
      return 'Key works.'
    case 'bad_key': return `${name} refused this key.`
    case 'no_credit': return `${name} is out of credits.`
    case 'limited': return `${name} is rate limiting this key. Try again in a minute.`
    case 'not_found': return 'Something answers there, but not as an Anthropic-compatible API. Check the address.'
    case 'unreachable': return 'Nothing answers at this address.'
  }
}

function stateOf(status: number): CheckState | null {
  if (status === 401 || status === 403) return 'bad_key'
  if (status === 402) return 'no_credit'
  if (status === 429) return 'limited'
  if (status === 404 || status === 405) return 'not_found'
  return null
}

export function openProviderCheck(host: CheckHost): ProviderChecker {
  async function run(o: CheckInput, now: number): Promise<ProviderCheck> {
    const trimmed = typeof o.name === 'string' ? o.name.trim() : ''
    const name = trimmed || (o.kind === 'openrouter' ? 'OpenRouter' : 'The provider')
    const key = typeof o.apiKey === 'string' && o.apiKey.trim() !== '' ? o.apiKey : null
    const answer = (state: CheckState, models: string[] | null = null, balance: ProviderBalance | null = null): ProviderCheck =>
      ({ state, text: textFor(state, name, models, balance), models, balance, checkedAt: now })

    const openRouter = o.kind === 'openrouter'
    if (openRouter && key === null) return answer('bad_key')

    const url = checkUrl(typeof o.baseUrl === 'string' ? o.baseUrl : '', openRouter ? '/v1/key' : '/v1/models')
    if (!url) return answer('unreachable')

    const headers: Record<string, string> = { accept: 'application/json' }
    if (key !== null) {
      headers.authorization = `Bearer ${key}`
      if (!openRouter) {
        headers['x-api-key'] = key
        headers['anthropic-version'] = '2023-06-01'
      }
    }

    let res: Response
    try {
      res = await host.fetch(url, getInit(headers))
    } catch (e) {
      host.log(`provider check: unreachable ${errorName(e)}`)
      return answer('unreachable')
    }

    if (res.status < 200 || res.status > 299) {
      discard(res)
      const state = stateOf(res.status)
      if (state) return answer(state)
      host.log(`provider check: answered ${res.status}`)
      return answer('unreachable')
    }

    const body = await readJson(res)
    if (openRouter) {
      const balance = parseKey(body, now)
      return balance ? answer('ok', null, balance) : answer('not_found')
    }
    return answer('ok', modelIds(body))
  }

  async function checkProvider(o: CheckInput, now: number = Date.now()): Promise<ProviderCheck> {
    try {
      return await run(o, now)
    } catch (e) {
      // Never throws: anything unexpected reads as nothing answering.
      try { host.log(`provider check: unreachable ${errorName(e)}`) } catch { /* the log itself failed */ }
      return { state: 'unreachable', text: textFor('unreachable', '', null, null), models: null, balance: null, checkedAt: now }
    }
  }

  return { checkProvider }
}
