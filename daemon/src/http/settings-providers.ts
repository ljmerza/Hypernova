// Providers ("backends" on the wire): saving, deleting, checking a key, reading a balance.
// The host's providers keep the store's names; they are shown in the wire's names here (settings-wire.ts).
import { Refusal, answer } from './kit.ts'
import type { Exchange } from './kit.ts'
import type { SettingsHost, Provider, BackendStored, ProviderView } from './settings.ts'
import { obj, sameHost } from './settings-util.ts'
import { providerToWire, providerBodyFromWire, balanceToWire, kindFromWire, CHECK_STATE } from './settings-wire.ts'

const ID = '[A-Za-z0-9_-]+'
const ONE = new RegExp(`^/api/backends/(${ID})$`)
const CHECK_ONE = new RegExp(`^/api/backends/(${ID})/try$`)

/**
 * What a client may see of a provider. The host's views carry no key; this drops an `apiKey` anyway,
 * so a saved key can never reach a client even if a view ever carried one.
 */
export function safeView<T>(v: T): T {
  if (v === null || typeof v !== 'object' || !('apiKey' in v)) return v
  const { apiKey: _drop, ...rest } = v as Record<string, unknown>
  return rest as T
}

/** The host's views, with the store's names (no key). */
function storeViews(host: SettingsHost): ProviderView[] {
  return host.listProviders().map((v) => safeView(v))
}

/** Every provider as the wire shows it. */
export function providerViews(host: SettingsHost): unknown[] {
  return storeViews(host).map((v) => providerToWire(v))
}

function storeEntry(host: SettingsHost, id: string): ProviderView | null {
  return storeViews(host).find((v) => v.id === id) ?? null
}

function entry(host: SettingsHost, id: string): unknown {
  const v = storeEntry(host, id)
  return v === null ? null : providerToWire(v)
}

function noProvider(host: SettingsHost): Refusal {
  return new Refusal(404, 'backend_missing', `That provider isn’t set up on this ${host.machine}.`)
}

function broadcastProviders(host: SettingsHost): void {
  host.broadcast({ topic: 'backends.changed', backends: providerViews(host) })
}

/** The verdict on a just-saved provider's key (in the wire's names), or null when there is nothing to check. */
async function verdictAfterSave(host: SettingsHost, saved: BackendStored): Promise<unknown> {
  const p = saved.provider
  if (p.builtIn === true || !(saved.keyChanged || saved.addressChanged)) return null
  if (host.hasBalance(p)) {
    await host.providerSaved(p.id, true)
    const balance = storeEntry(host, p.id)?.balance ?? null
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
    return { condition: CHECK_STATE[state], content: text, llms: null, credit: balanceToWire(balance), verifiedTime: host.now() }
  }
  if (p.kind === 'custom' && typeof p.baseUrl === 'string' && p.baseUrl !== '') {
    const check = await host.checkProvider({ kind: p.kind, name: p.name, baseUrl: p.baseUrl, apiKey: p.apiKey ?? null })
    if (check.condition === CHECK_STATE.bad_key) host.providerKeyRefused(p.id, check.content)
    return check
  }
  return null
}

async function onStored(call: Exchange, host: SettingsHost, saved: BackendStored): Promise<void> {
  const check = await verdictAfterSave(host, saved)
  broadcastProviders(host)
  answer(call.res, 200, { backend: entry(host, saved.provider.id), trial: check ?? null, keyLost: saved.keyDropped })
}

/** The saved provider's address: its own, else OpenRouter's for an OpenRouter one. */
function savedAddress(host: SettingsHost, p: Provider): string | null {
  if (typeof p.baseUrl === 'string' && p.baseUrl.trim() !== '') return p.baseUrl
  if (p.kind === 'openrouter') return host.openRouterUrl
  return null
}

/** POST /api/backends/try: an address and key checked without saving. The body is in the wire's names. */
async function checkUnsaved(call: Exchange, host: SettingsHost): Promise<void> {
  const body = obj(await call.body())
  const id: string | null = typeof body.ref === 'string' ? body.ref : null
  const saved = id !== null ? host.findProvider(id) : null
  // 1. the kind: the wire's word (`openrouter`, `self_hosted`) made the store's
  //    (only the wire's words count: the store's `custom` sent by an app is no kind)
  const said = typeof body.category === 'string' ? body.category : null
  const kind = said !== null ? (said === 'openrouter' || said === 'self_hosted' ? kindFromWire(said) : null) : id !== null ? saved?.kind : undefined
  if (kind !== 'openrouter' && kind !== 'custom') throw new Refusal(400, 'unknown_category', 'Choose OpenRouter or Custom.')
  // 2. a named provider must exist
  if (id !== null && !saved) throw noProvider(host)
  // 3. the address
  let raw: string | null = null
  if (typeof body.endpoint === 'string' && body.endpoint.trim() !== '') raw = body.endpoint
  else if (saved && typeof saved.baseUrl === 'string' && saved.baseUrl.trim() !== '') raw = saved.baseUrl
  else if (kind === 'openrouter') raw = host.openRouterUrl
  if (raw === null) throw new Refusal(400, 'endpoint_missing', 'A custom provider needs a base URL.')
  const baseUrl = host.cleanBaseUrl(raw)
  // 4. the key: the body's, else the saved one only at the very same host and port
  let apiKey = host.cleanKey(body.secretKey)
  if (apiKey === null && saved && typeof saved.apiKey === 'string' && saved.apiKey !== '') {
    const at = savedAddress(host, saved)
    if (at !== null && sameHost(at, baseUrl)) apiKey = saved.apiKey
  }
  // 5. check
  const name = typeof body.handle === 'string' ? body.handle : (saved?.name ?? null)
  const check = await host.checkProvider({ kind, name, baseUrl, apiKey })
  answer(call.res, 200, { trial: check })
}

export async function providerRoutes(call: Exchange, host: SettingsHost): Promise<boolean> {
  const { path, method } = call
  if (path === '/api/backends') {
    if (method === 'GET') {
      answer(call.res, 200, { backends: providerViews(host) })
      return true
    }
    if (method === 'POST') {
      const saved = host.editProvider(providerBodyFromWire(obj(await call.body())))
      await onStored(call, host, saved)
      return true
    }
    return false
  }
  if (path === '/api/backends/try' && method === 'POST') {
    await checkUnsaved(call, host)
    return true
  }
  let m = CHECK_ONE.exec(path)
  if (m && method === 'POST') {
    const id = m[1]!
    if (!host.hasBalance(host.findProvider(id))) throw new Refusal(409, 'credit_unknown', 'This provider has no balance to read.')
    await host.checkBalance(id, true)
    answer(call.res, 200, { backend: entry(host, id) })
    return true
  }
  m = ONE.exec(path)
  if (m && method === 'PUT') {
    const id = m[1]!
    const saved = host.editProvider(providerBodyFromWire(obj(await call.body())), id)
    host.clearProviderStatus(id)
    await onStored(call, host, saved)
    return true
  }
  if (m && method === 'DELETE') {
    const id = m[1]!
    if (!host.findProvider(id)) throw noProvider(host)
    if (!host.deleteProvider(id)) throw new Refusal(400, 'built_in_stays', 'This provider can’t be deleted.')
    host.clearProviderStatus(id)
    host.noteProviderRemoved(id)
    runDetached(() => host.providerSaved(id, false))
    broadcastProviders(host)
    answer(call.res, 200, { success: true })
    return true
  }
  return false
}

/** Runs something in the background; a failure is ignored (nobody is waiting for it). */
export function runDetached(f: () => Promise<unknown> | unknown): void {
  Promise.resolve()
    .then(f)
    .catch(() => {})
}
