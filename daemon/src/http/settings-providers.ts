// Providers: saving, deleting, checking a key, reading a balance.
import { Refusal, answer } from './kit.ts'
import type { Call } from './kit.ts'
import type { SettingsHost, Provider, ProviderSaved, ProviderView } from './settings.ts'
import { obj, sameHost } from './settings-util.ts'

const ID = '[A-Za-z0-9_-]+'
const ONE = new RegExp(`^/v1/providers/(${ID})$`)
const CHECK_ONE = new RegExp(`^/v1/providers/(${ID})/check$`)

/**
 * What a client may see of a provider. The host's views carry no key; this drops an `apiKey` anyway,
 * so a saved key can never reach a client even if a view ever carried one.
 */
export function safeView<T>(v: T): T {
  if (v === null || typeof v !== 'object' || !('apiKey' in v)) return v
  const { apiKey: _drop, ...rest } = v as Record<string, unknown>
  return rest as T
}

export function providerViews(host: SettingsHost): ProviderView[] {
  return host.listProviders().map((v) => safeView(v))
}

function entry(host: SettingsHost, id: string): ProviderView | null {
  return providerViews(host).find((v) => v.id === id) ?? null
}

function noProvider(host: SettingsHost): Refusal {
  return new Refusal(404, 'no_provider', `That provider isn’t set up on this ${host.machine}.`)
}

function broadcastProviders(host: SettingsHost): void {
  host.broadcast({ t: 'providers', providers: providerViews(host) })
}

/** The verdict on a just-saved provider's key, or null when there is nothing to check. */
async function verdictAfterSave(host: SettingsHost, saved: ProviderSaved): Promise<unknown> {
  const p = saved.provider
  if (p.builtIn === true || !(saved.keyChanged || saved.addressChanged)) return null
  if (host.hasBalance(p)) {
    await host.providerSaved(p.id, true)
    const balance = entry(host, p.id)?.balance ?? null
    const state = balance?.error === 'bad_key' ? 'bad_key' : balance && !balance.error ? 'ok' : 'unreachable'
    let text: string
    if (state === 'ok') {
      const remaining = balance?.remaining
      text = typeof remaining === 'number' && Number.isFinite(remaining) ? `Key works. $${remaining.toFixed(2)} left.` : 'Key works.'
    } else if (state === 'bad_key') {
      text = `${p.name} refused this key.`
    } else {
      text = `Saved. Couldn’t reach ${p.name} to check the key.`
    }
    return { state, text, models: null, balance, checkedAt: host.now() }
  }
  if (p.kind === 'custom' && typeof p.baseUrl === 'string' && p.baseUrl !== '') {
    const check = await host.checkProvider({ kind: p.kind, name: p.name, baseUrl: p.baseUrl, apiKey: p.apiKey ?? null })
    if (check.state === 'bad_key') host.providerKeyRefused(p.id, check.text)
    return check
  }
  return null
}

async function afterSave(call: Call, host: SettingsHost, saved: ProviderSaved): Promise<void> {
  const check = await verdictAfterSave(host, saved)
  broadcastProviders(host)
  answer(call.res, 200, { provider: entry(host, saved.provider.id), check: check ?? null, keyDropped: saved.keyDropped })
}

/** The saved provider's address: its own, else OpenRouter's for an OpenRouter one. */
function savedAddress(host: SettingsHost, p: Provider): string | null {
  if (typeof p.baseUrl === 'string' && p.baseUrl.trim() !== '') return p.baseUrl
  if (p.kind === 'openrouter') return host.openRouterUrl
  return null
}

/** POST /v1/providers/check: an address and key checked without saving. */
async function checkUnsaved(call: Call, host: SettingsHost): Promise<void> {
  const body = obj(await call.body())
  const id: string | null = typeof body.id === 'string' ? body.id : null
  const saved = id !== null ? host.findProvider(id) : null
  // 1. the kind
  const kind = typeof body.kind === 'string' ? body.kind : id !== null ? saved?.kind : undefined
  if (kind !== 'openrouter' && kind !== 'custom') throw new Refusal(400, 'bad_kind', 'Choose OpenRouter or Custom.')
  // 2. a named provider must exist
  if (id !== null && !saved) throw noProvider(host)
  // 3. the address
  let raw: string | null = null
  if (typeof body.baseUrl === 'string' && body.baseUrl.trim() !== '') raw = body.baseUrl
  else if (saved && typeof saved.baseUrl === 'string' && saved.baseUrl.trim() !== '') raw = saved.baseUrl
  else if (kind === 'openrouter') raw = host.openRouterUrl
  if (raw === null) throw new Refusal(400, 'missing_url', 'A custom provider needs a base URL.')
  const baseUrl = host.cleanBaseUrl(raw)
  // 4. the key: the body's, else the saved one only at the very same host and port
  let apiKey = host.cleanKey(body.apiKey)
  if (apiKey === null && saved && typeof saved.apiKey === 'string' && saved.apiKey !== '') {
    const at = savedAddress(host, saved)
    if (at !== null && sameHost(at, baseUrl)) apiKey = saved.apiKey
  }
  // 5. check
  const name = typeof body.name === 'string' ? body.name : (saved?.name ?? null)
  const check = await host.checkProvider({ kind, name, baseUrl, apiKey })
  answer(call.res, 200, { check })
}

export async function providerRoutes(call: Call, host: SettingsHost): Promise<boolean> {
  const { path, method } = call
  if (path === '/v1/providers') {
    if (method === 'GET') {
      answer(call.res, 200, { providers: providerViews(host) })
      return true
    }
    if (method === 'POST') {
      const saved = host.editProvider(obj(await call.body()))
      await afterSave(call, host, saved)
      return true
    }
    return false
  }
  if (path === '/v1/providers/check' && method === 'POST') {
    await checkUnsaved(call, host)
    return true
  }
  let m = CHECK_ONE.exec(path)
  if (m && method === 'POST') {
    const id = m[1]!
    if (!host.hasBalance(host.findProvider(id))) throw new Refusal(409, 'no_balance', 'This provider has no balance to read.')
    await host.checkBalance(id, true)
    answer(call.res, 200, { provider: entry(host, id) })
    return true
  }
  m = ONE.exec(path)
  if (m && method === 'PUT') {
    const id = m[1]!
    const saved = host.editProvider(obj(await call.body()), id)
    host.clearProviderStatus(id)
    await afterSave(call, host, saved)
    return true
  }
  if (m && method === 'DELETE') {
    const id = m[1]!
    if (!host.findProvider(id)) throw noProvider(host)
    if (!host.deleteProvider(id)) throw new Refusal(400, 'cannot_delete', 'This provider can’t be deleted.')
    host.clearProviderStatus(id)
    host.noteProviderRemoved(id)
    background(() => host.providerSaved(id, false))
    broadcastProviders(host)
    answer(call.res, 200, { ok: true })
    return true
  }
  return false
}

/** Runs something in the background; a failure is ignored (nobody is waiting for it). */
export function background(f: () => Promise<unknown> | unknown): void {
  Promise.resolve()
    .then(f)
    .catch(() => {})
}
