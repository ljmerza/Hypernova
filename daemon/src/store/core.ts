// The server's saved state: identity, secrets, paired devices, AI providers,
// settings and the sessions the server started itself.
//
// Everything reaches the disk through the host. Folders come only from the host,
// never from the environment. Nothing here logs, and nothing here runs a program.

import { createHash, randomBytes, timingSafeEqual } from 'node:crypto'
import { join } from 'node:path'
import type {
  PhoneRecord, ManagedChat, BackendBalance, ProviderInput, BackendKind, ProviderModels,
  BackendRecord, BackendStored, BackendStatus, ProviderView, Prefs, Store, StoreHost,
} from './contract.ts'

export type {
  PhoneRecord as Device, ManagedChat as ManagedSession, BackendBalance as ProviderBalance, ProviderInput,
  BackendKind as ProviderKind, ProviderModels, BackendRecord as ProviderRecord, BackendStored as ProviderSaved,
  BackendStatus as ProviderStatus, ProviderView, Prefs as Settings, Store, StoreHost,
} from './contract.ts'

// ---------------------------------------------------------------------------
// Plain exports

export const GONE_TEXT = 'Its provider was removed. Move this session to another provider.'
export const OPENROUTER_BASE = 'https://openrouter.ai/api'
export const LONGEST_NAME = 40
export const CLAUDE_EFFORTS = ['low', 'medium', 'high', 'xhigh', 'max'] as const

export function isClaudeEffort(v: unknown): v is string {
  return typeof v === 'string' && (CLAUDE_EFFORTS as readonly string[]).includes(v)
}

export class BackendError extends Error {
  status: number
  code: string
  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'ProviderError'
    this.status = status
    this.code = code
  }
}

const NO_KEY_PLACEHOLDER = 'hypernova-no-key'
const KEY_CAP = 1000
const SEEN_EVERY_MS = 60_000

// ---------------------------------------------------------------------------
// Addresses and keys

// Names whose traffic stays on this computer or a private network.
const LOOPBACK_EXACT = new Set(['localhost', 'host.docker.internal', '::1'])
const LOOPBACK_SUFFIXES = ['.localhost', '.local', '.ts.net']
// IPv6 unique-local (fcXX:, fdXX:) and link-local (fe80:).
const LOOPBACK_V6 = /^(?:f[cd][0-9a-f]{2}|fe80):/
// IPv4 private ranges as [first address, prefix length].
const LOOPBACK_V4: readonly (readonly [string, number])[] = [
  ['127.0.0.0', 8], ['10.0.0.0', 8], ['172.16.0.0', 12], ['192.168.0.0', 16], ['100.64.0.0', 10], ['169.254.0.0', 16],
]

// A dotted quad as an unsigned 32-bit number, or null.
function quadValue(text: string): number | null {
  const parts = text.split('.')
  if (parts.length !== 4) return null
  let value = 0
  for (const part of parts) {
    if (!/^\d{1,3}$/.test(part)) return null
    const n = Number(part)
    if (n > 255) return null
    value = value * 256 + n
  }
  return value
}

function inV4Range(value: number, first: string, bits: number): boolean {
  const start = quadValue(first) as number
  const size = 2 ** (32 - bits)
  return value >= start && value < start + size
}

export function loopbackHost(host: string): boolean {
  if (typeof host !== 'string') return false
  const h = host.toLowerCase().replace(/^\[/, '').replace(/\]$/, '')
  if (LOOPBACK_EXACT.has(h)) return true
  if (LOOPBACK_SUFFIXES.some(suffix => h.endsWith(suffix))) return true
  if (LOOPBACK_V6.test(h)) return true
  const value = quadValue(h)
  return value !== null && LOOPBACK_V4.some(([first, bits]) => inV4Range(value, first, bits))
}

function parseUrl(text: string): URL | null {
  try {
    return new URL(text)
  } catch {
    return null
  }
}

export function tidyBaseUrl(raw: unknown): string {
  const text = typeof raw === 'string' ? raw.trim() : ''
  const url = text === '' ? null : parseUrl(text)
  if (!url) throw new BackendError(400, 'bad_url', 'That isn’t a web address, like https://example.com/api.')
  if (url.protocol !== 'https:' && url.protocol !== 'http:') {
    throw new BackendError(400, 'bad_url', 'The address starts with https://.')
  }
  if (url.username !== '' || url.password !== '') {
    throw new BackendError(400, 'bad_url', 'Put the key in its own field, not in the address.')
  }
  if (url.protocol === 'http:' && !loopbackHost(url.hostname)) {
    throw new BackendError(400, 'insecure_url', 'The key would travel unencrypted. Use the https:// address.')
  }
  let path = url.pathname
  path = path.replace(/\/+$/, '')
  path = path.replace(/\/v1\/messages$/i, '')
  path = path.replace(/\/messages$/i, '')
  path = path.replace(/\/+$/, '')
  path = path.replace(/\/v1$/i, '')
  path = path.replace(/\/+$/, '')
  return `${url.protocol}//${url.host}${path}`
}

export function tidyKey(raw: unknown): string | null {
  if (raw === null || raw === undefined) return null
  const key = String(raw).trim()
  if (key === '') return null
  if (key.length > KEY_CAP || !/^[\x21-\x7e]+$/.test(key)) {
    throw new BackendError(400, 'bad_key_format', 'That key has characters a key can’t have. Copy it again.')
  }
  return key
}

export function backendUrl(baseUrl: string, path: 'key' | 'models'): URL | null {
  if (typeof baseUrl !== 'string') return null
  const url = parseUrl(baseUrl)
  if (!url) return null
  if (url.protocol !== 'https:' && url.protocol !== 'http:') return null
  if (url.username !== '' || url.password !== '') return null
  url.pathname = `${url.pathname.replace(/\/+$/, '')}/v1/${path}`
  url.search = ''
  url.hash = ''
  return url
}

function nonEmpty(v: unknown): v is string {
  return typeof v === 'string' && v !== ''
}

export function backendEnv(p: BackendRecord): Record<string, string> {
  const env: Record<string, string> = {}
  const models: ProviderModels = p.models && typeof p.models === 'object' ? p.models : {}
  if (p.kind === 'anthropic') {
    if (nonEmpty(models.default)) env.ANTHROPIC_MODEL = models.default
    return env
  }
  env.ANTHROPIC_API_KEY = ''
  if (nonEmpty(p.baseUrl)) env.ANTHROPIC_BASE_URL = p.baseUrl
  // Without a token of its own Claude Code would sign the request with the
  // person's Claude login: a keyless gateway always gets a placeholder.
  env.ANTHROPIC_AUTH_TOKEN = nonEmpty(p.apiKey) ? p.apiKey : NO_KEY_PLACEHOLDER
  if (nonEmpty(models.default)) env.ANTHROPIC_MODEL = models.default
  if (nonEmpty(models.opus)) env.ANTHROPIC_DEFAULT_OPUS_MODEL = models.opus
  if (nonEmpty(models.sonnet)) env.ANTHROPIC_DEFAULT_SONNET_MODEL = models.sonnet
  if (nonEmpty(models.haiku)) {
    env.ANTHROPIC_DEFAULT_HAIKU_MODEL = models.haiku
    env.ANTHROPIC_SMALL_FAST_MODEL = models.haiku
  }
  return env
}

// ---------------------------------------------------------------------------
// Helpers

function freshToken(bytes: number): string {
  return randomBytes(bytes).toString('base64url')
}

function textHash(text: string): string {
  return createHash('sha256').update(text, 'utf8').digest('hex')
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

function objectsOf(v: unknown): Record<string, unknown>[] {
  return Array.isArray(v) ? v.filter(isObject) : []
}

function cleanModels(raw: unknown): ProviderModels {
  const out: ProviderModels = {}
  if (!isObject(raw)) return out
  for (const k of ['default', 'opus', 'sonnet', 'haiku'] as const) {
    const v = raw[k]
    if (typeof v === 'string' && v.trim() !== '') out[k] = v.trim()
  }
  return out
}

function hostPart(address: unknown): string | null {
  if (typeof address !== 'string') return null
  const url = parseUrl(address)
  return url ? url.host.toLowerCase() : null
}

function chars(s: string): string[] {
  return Array.from(s)
}

function isSubscriptionId(id: string | undefined | null): boolean {
  return id === null || id === undefined || id === '' || id === 'anthropic'
}

function builtInProvider(): BackendRecord {
  return { id: 'anthropic', name: 'Claude (your subscription)', kind: 'anthropic', baseUrl: null, apiKey: null, models: {}, builtIn: true }
}

// ---------------------------------------------------------------------------
// The store

export function openStore(host: StoreHost): Store {
  const now = (): number => host.now?.() ?? Date.now()
  const file = (name: string): string => join(host.dir, name)
  const DAEMON = file('daemon.json')
  const ADMIN = file('admin-token')
  const HOOK = file('hook-secret')
  const DEVICES = file('devices.json')
  const PROVIDERS = file('providers.json')
  const SETTINGS = file('settings.json')
  const SESSIONS = file('sessions.json')

  // 1. Identity
  const daemonRaw = host.readJson<unknown>(DAEMON, null)
  const identity = (isObject(daemonRaw) ? daemonRaw : {}) as { id: string } & Record<string, unknown>
  if (!nonEmpty(identity.id)) {
    identity.id = freshToken(12)
    host.writeJson(DAEMON, identity)
  }

  // 2. Secrets
  const secret = (path: string): string => {
    const text = host.readText(path)
    const found = typeof text === 'string' ? text.trim() : ''
    if (found !== '') return found
    const made = freshToken(32)
    host.writeText(path, `${made}\n`)
    return made
  }
  const adminToken = secret(ADMIN)
  const hookSecret = secret(HOOK)

  // 3. Lists and settings
  let devices = objectsOf(host.readJson<unknown>(DEVICES, null)) as unknown as PhoneRecord[]

  let providers = objectsOf(host.readJson<unknown>(PROVIDERS, null)) as unknown as BackendRecord[]
  for (const p of providers) delete p.removed
  if (!providers.some(p => p.id === 'anthropic')) providers = [builtInProvider(), ...providers]

  const settingsRaw = host.readJson<unknown>(SETTINGS, null)
  let settings = (isObject(settingsRaw) ? settingsRaw : {}) as Prefs & Record<string, unknown>
  if (!nonEmpty(settings.projectsRoot)) {
    const programming = join(host.home, 'Programming')
    settings.projectsRoot = host.exists(programming) ? programming : join(host.home, 'Projects')
    host.writeJson(SETTINGS, settings)
  }
  if (Object.prototype.hasOwnProperty.call(settings, 'startModes')) {
    delete settings.startModes
    host.writeJson(SETTINGS, settings)
  }

  let sessions = objectsOf(host.readJson<unknown>(SESSIONS, null)) as unknown as ManagedChat[]

  let statusSource: (id: string) => BackendStatus | null = () => null
  let balanceSource: (id: string) => BackendBalance | null = () => null

  // Writers. Lists are built new, written, then made current, so a failed write
  // leaves memory matching the disk.
  const writeDevices = (next: PhoneRecord[]): void => {
    host.writeJson(DEVICES, next)
    devices = next
  }
  const writeProviders = (next: BackendRecord[]): void => {
    host.writeJson(PROVIDERS, next.map(p => {
      const { removed: _removed, ...rest } = p
      return rest
    }))
    providers = next
  }
  const writeSessions = (next: ManagedChat[]): void => {
    host.writeJson(SESSIONS, next)
    sessions = next
  }
  // Changes fields of a stored record in place, undoing them if the write fails.
  const patch = <T extends object>(record: T, fields: Partial<T>, write: () => void): void => {
    const had: Partial<T> = {}
    const absent: (keyof T)[] = []
    for (const k of Object.keys(fields) as (keyof T)[]) {
      if (Object.prototype.hasOwnProperty.call(record, k)) had[k] = record[k]
      else absent.push(k)
    }
    Object.assign(record, fields)
    try {
      write()
    } catch (err) {
      Object.assign(record, had)
      for (const k of absent) delete record[k]
      throw err
    }
  }

  // --- devices

  const listDevices = (): Omit<PhoneRecord, 'tokenHash'>[] =>
    devices.map(d => {
      const { tokenHash: _hash, ...rest } = structuredClone(d)
      return rest
    })

  const addDevice = (d: Omit<PhoneRecord, 'tokenHash'>, token: string): PhoneRecord => {
    const record = { ...d, tokenHash: textHash(String(token)) } as PhoneRecord
    writeDevices([...devices.filter(x => x.id !== record.id), record])
    return record
  }

  const deviceForToken = (token: string): PhoneRecord | null => {
    if (typeof token !== 'string') return null
    const wanted = Buffer.from(textHash(token), 'utf8')
    let found: PhoneRecord | null = null
    for (const d of devices) {
      if (typeof d.tokenHash !== 'string') continue
      const have = Buffer.from(d.tokenHash, 'utf8')
      if (have.length !== wanted.length) continue
      if (timingSafeEqual(have, wanted) && !found) found = d
    }
    if (!found) return null
    const t = now()
    if (!(typeof found.lastSeenAt === 'number' && t - found.lastSeenAt <= SEEN_EVERY_MS)) {
      patch(found, { lastSeenAt: t }, () => writeDevices(devices))
    }
    return found
  }

  const getDevice = (id: string): PhoneRecord | null => devices.find(d => d.id === id) ?? null

  const deviceForCert = (fingerprint: string): PhoneRecord | null => {
    if (!nonEmpty(fingerprint)) return null
    return devices.find(d => d.certFingerprint === fingerprint) ?? null
  }

  const setDeviceCert = (id: string, fingerprint: string, expiresAt: number): boolean => {
    const d = devices.find(x => x.id === id)
    if (!d) return false
    patch(d, { certFingerprint: fingerprint, certExpiresAt: expiresAt }, () => writeDevices(devices))
    return true
  }

  const hasDeviceCert = (d: PhoneRecord | null): boolean =>
    d !== null && typeof d === 'object' && nonEmpty(d.certFingerprint) &&
    typeof d.certExpiresAt === 'number' && d.certExpiresAt > now()

  const removeDevice = (id: string): boolean => {
    const next = devices.filter(d => d.id !== id)
    if (next.length === devices.length) return false
    writeDevices(next)
    return true
  }

  // --- providers

  const findProvider = (id: string): BackendRecord | null => providers.find(p => p.id === id) ?? null

  const getProvider = (id: string | undefined | null): BackendRecord => {
    if (isSubscriptionId(id)) {
      return findProvider('anthropic') ?? builtInProvider()
    }
    return findProvider(id as string) ?? {
      id: id as string, name: 'Removed provider', kind: 'custom', baseUrl: null, apiKey: null, models: {}, builtIn: false, removed: true,
    }
  }

  const isSubscription = (id: string | undefined | null): boolean => getProvider(id).kind === 'anthropic'

  const providerRemoved = (id: string | undefined | null): boolean =>
    !isSubscriptionId(id) && findProvider(id as string) === null

  const useProvider = (id: string | undefined | null): BackendRecord => {
    const p = getProvider(id)
    if (p.removed) throw new BackendError(404, 'no_provider', 'That provider was removed. Pick another one.')
    return p
  }

  const providerStatusSource = (f: (id: string) => BackendStatus | null): void => { statusSource = f }
  const providerBalanceSource = (f: (id: string) => BackendBalance | null): void => { balanceSource = f }

  const listProviders = (): ProviderView[] =>
    providers.map(p => {
      const { apiKey, ...rest } = structuredClone(p) as BackendRecord & { paid?: unknown }
      delete rest.paid
      const builtIn = p.builtIn === true
      return {
        ...rest,
        hasKey: nonEmpty(apiKey),
        status: builtIn ? null : (statusSource(p.id) ?? null),
        balance: builtIn ? null : (balanceSource(p.id) ?? null),
      }
    })

  const uniqueName = (raw: unknown, selfId: string | null): string => {
    let name = (typeof raw === 'string' ? raw : '').trim().replace(/\s+/g, ' ')
    if (name === '') name = 'Provider'
    if (chars(name).length > LONGEST_NAME) throw new BackendError(400, 'bad_name', 'A name of 40 characters at most.')
    const others = providers
      .filter(p => p.id !== selfId)
      .map(p => (typeof p.name === 'string' ? p.name.toLowerCase() : null))
    const taken = (n: string): boolean => others.includes(n.toLowerCase())
    if (!taken(name)) return name
    for (let n = 2; ; n++) {
      const digits = String(n).length
      const candidate = `${chars(name).slice(0, LONGEST_NAME - digits - 1).join('')} ${n}`
      if (!taken(candidate)) return candidate
    }
  }

  // The address an edit starts from, before cleaning: the given one if it isn't
  // blank, else what the kind and the existing record allow.
  const rawAddress = (given: unknown, kind: 'openrouter' | 'custom', before: BackendRecord | null): string => {
    if (typeof given === 'string' && given.trim() !== '') return given
    const kept = before !== null && nonEmpty(before.baseUrl) ? before.baseUrl : null
    if (kind === 'openrouter') return before?.kind === 'openrouter' && kept !== null ? kept : OPENROUTER_BASE
    if (kept !== null) return kept
    throw new BackendError(400, 'missing_url', 'A custom provider needs a base URL.')
  }

  const editProvider = (input: ProviderInput, id?: string): BackendStored => {
    const given: ProviderInput = isObject(input) ? input : {}
    const modelsGiven = given.models !== undefined

    // 1. The record must exist.
    let before: BackendRecord | null = null
    if (id !== undefined) {
      before = findProvider(id)
      if (before === null) {
        throw new BackendError(404, 'no_provider', `That provider isn’t set up on this ${host.machine}.`)
      }
    }

    // 2. The built-in record: only its models.
    if (before !== null && before.builtIn === true) {
      const builtInRecord = before
      if (modelsGiven) patch(builtInRecord, { models: cleanModels(given.models) }, () => writeProviders(providers))
      else writeProviders(providers)
      return { provider: builtInRecord, keyDropped: false, addressChanged: false, keyChanged: false }
    }

    // 3. Kind.
    const kind = given.kind !== undefined ? given.kind : before?.kind
    if (kind !== 'openrouter' && kind !== 'custom') {
      throw new BackendError(400, 'bad_kind', 'Choose OpenRouter or Custom.')
    }

    // 4. Address.
    const baseUrl = tidyBaseUrl(rawAddress(given.baseUrl, kind, before))

    // 5. Key.
    const freshKey = tidyKey(given.apiKey)

    // 6. Name.
    const name = uniqueName(given.name !== undefined ? given.name : before?.name, before?.id ?? null)

    let record: BackendRecord
    let keyDropped = false
    if (before === null) {
      record = {
        id: freshToken(6), name, kind, baseUrl, apiKey: freshKey,
        models: modelsGiven ? cleanModels(given.models) : {}, builtIn: false,
      }
    } else {
      const heldKey = nonEmpty(before.apiKey) ? before.apiKey : null
      const moved = hostPart(before.baseUrl) !== hostPart(baseUrl)
      keyDropped = freshKey === null && moved && heldKey !== null
      let apiKey: string | null = freshKey
      if (apiKey === null && !keyDropped) apiKey = heldKey
      let models: BackendRecord['models'] = {}
      if (modelsGiven) models = cleanModels(given.models)
      else if (isObject(before.models)) models = before.models
      record = { id: before.id, name, kind, baseUrl, apiKey, models, builtIn: false }
    }

    const others = providers.filter(p => p.id !== record.id)
    writeProviders([...others, record])
    return {
      provider: record,
      keyDropped,
      addressChanged: before === null || before.baseUrl !== baseUrl,
      keyChanged: freshKey !== null && (before === null || before.apiKey !== freshKey),
    }
  }

  const saveProvider = (input: ProviderInput, id?: string): BackendRecord => editProvider(input, id).provider

  const deleteProvider = (id: string): boolean => {
    const at = providers.findIndex(p => p.id === id)
    if (at === -1) return false
    const target = providers[at] as BackendRecord
    // The subscription record never goes, whatever its flag says.
    if (target.builtIn === true || target.id === 'anthropic') return false
    writeProviders(providers.filter((_, i) => i !== at))
    return true
  }

  // --- settings

  const saveSettings = (): void => {
    host.writeJson(SETTINGS, settings)
  }

  // --- managed sessions

  const managedSessions = (): ManagedChat[] => sessions
  const getManaged = (id: string): ManagedChat | undefined => sessions.find(s => s.id === id)
  const isSdk = (id: string): boolean => {
    const s = getManaged(id)
    return s !== undefined && s.engine !== 'term'
  }
  const saveManaged = (m: ManagedChat): void => {
    writeSessions([...sessions.filter(s => s.id !== m.id), m])
  }
  const setManagedProvider = (id: string, providerId: string): ManagedChat | null => {
    const old = getManaged(id)
    if (!old) return null
    const next: ManagedChat = { ...old, providerId, model: null, providerAt: now(), providerFrom: old.providerId }
    saveManaged(next)
    return next
  }

  const store: Store = {
    identity,
    adminToken,
    hookSecret,
    listDevices, addDevice, deviceForToken, getDevice, deviceForCert, setDeviceCert, hasDeviceCert, removeDevice,
    getProvider, findProvider, isSubscription, providerRemoved, useProvider,
    providerStatusSource, providerBalanceSource, listProviders, editProvider, saveProvider, deleteProvider,
    get settings(): Prefs { return settings },
    set settings(next: Prefs) { settings = next as Prefs & Record<string, unknown> },
    saveSettings,
    managedSessions, isSdk, getManaged, saveManaged, setManagedProvider,
  }
  return store
}
