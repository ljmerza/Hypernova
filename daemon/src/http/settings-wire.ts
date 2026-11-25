// The wire's names for what this piece makes from host data that keeps the old names on purpose:
// the providers (the store's views and records, named as the providers file on disk is) and the app offer
// (the release note's versionCode/versionName). Everything is renamed field by field in its own context
// (wire/mapping.tsv); a name with no row keeps its name.

type Names = Record<string, string>

/** `Provider` rows. */
const PROVIDER: Names = {
  balance: 'credit',
  baseUrl: 'endpoint',
  budget: 'spendCap',
  builtIn: 'shipped',
  checkedAt: 'verifiedTime',
  error: 'trouble',
  hasKey: 'secretStored',
  id: 'ref',
  kind: 'category',
  models: 'llms',
  name: 'handle',
  providerId: 'backendRef',
  resetsAt: 'refillTime',
  source: 'comesFrom',
  state: 'condition',
  status: 'standing',
}
/** `Provider.models` rows. */
const PROVIDER_MODELS: Names = {
  context: 'windowTokens',
  default: 'main',
  description: 'about',
  model: 'llm',
  name: 'handle',
  older: 'earlierVersions',
  price: 'cost',
  slot: 'seat',
  value: 'setTo',
}
/** `Provider.setDefault` rows. */
const PROVIDER_SET_DEFAULT: Names = { model: 'llm', name: 'handle', value: 'setTo' }
/** `Balance` rows. */
const BALANCE: Names = {
  checkedAt: 'verifiedTime',
  error: 'trouble',
  freeLeft: 'freeRemaining',
  freeLimit: 'freeCap',
  remaining: 'leftOver',
  usedToday: 'spentToday',
}
/** `Provider.kind` values. */
const KIND: Names = { custom: 'self_hosted' }
/** `Provider.state` values. */
const PROVIDER_STATE: Names = { bad_key: 'key_refused', down: 'unreachable_now', limited: 'capped', no_credit: 'credit_out' }
/** `Provider.status` rows. */
const PROVIDER_STATUS: Names = {
  state: 'condition',
  text: 'content',
  since: 'beganTime',
  resetsAt: 'refillTime',
  budget: 'spendCap',
}
/** `Provider.status.state` values. */
const PROVIDER_STATUS_STATE: Names = { bad_key: 'key_refused', down: 'unreachable_now', limited: 'capped', no_credit: 'credit_out' }
/** `Balance.error` values (also `ProviderCheck.state`). */
const BALANCE_ERROR: Names = { bad_key: 'key_refused', unreachable: 'no_route' }
/** `ProviderCheck.state` values. */
export const CHECK_STATE: Names = {
  bad_key: 'key_refused',
  limited: 'capped',
  no_credit: 'credit_out',
  not_found: 'nothing_there',
  ok: 'fine',
  unreachable: 'no_route',
}

function invert(n: Names): Names {
  return Object.fromEntries(Object.entries(n).map(([a, b]) => [b, a]))
}

function isObject(v: unknown): v is Record<string, unknown> {
  return v !== null && typeof v === 'object' && !Array.isArray(v)
}

/** The object's keys renamed by `names`; the values given by `inner` for a key (by its old name) converted too. */
function rename(o: Record<string, unknown>, names: Names, inner: (key: string, v: unknown) => unknown = (_k, v) => v): Record<string, unknown> {
  const out: Record<string, unknown> = {}
  for (const [k, v] of Object.entries(o)) out[names[k] ?? k] = inner(k, v)
  return out
}

function word(v: unknown, values: Names): unknown {
  return typeof v === 'string' && Object.hasOwn(values, v) ? values[v] : v
}

function each(v: unknown, f: (o: Record<string, unknown>) => unknown): unknown {
  if (Array.isArray(v)) return v.map((x) => (isObject(x) ? f(x) : x))
  return isObject(v) ? f(v) : v
}

/** A balance in the wire's names. */
export function balanceToWire(b: unknown): unknown {
  return each(b, (o) => rename(o, BALANCE, (k, v) => (k === 'error' ? word(v, BALANCE_ERROR) : v)))
}

function modelsToWire(m: unknown): unknown {
  return each(m, (o) => rename(o, PROVIDER_MODELS))
}

/** A provider's status (what went wrong last), by the `Provider.status` rows; a field with no row keeps its name. */
function statusToWire(s: unknown): unknown {
  return each(s, (o) => rename(o, PROVIDER_STATUS, (k, v) => (k === 'state' ? word(v, PROVIDER_STATUS_STATE) : v)))
}

/**
 * A provider as the wire shows it, from the store's view. Any `apiKey` is dropped first: a saved key never
 * reaches a client.
 */
export function providerToWire(view: unknown): unknown {
  if (!isObject(view)) return view
  const { apiKey: _drop, ...rest } = view
  return rename(rest, PROVIDER, (k, v) => {
    switch (k) {
      case 'kind':
        return word(v, KIND)
      case 'state':
        return word(v, PROVIDER_STATE)
      case 'balance':
        return balanceToWire(v)
      case 'models':
        return modelsToWire(v)
      case 'status':
        return statusToWire(v)
      case 'setDefault':
        return each(v, (o) => rename(o, PROVIDER_SET_DEFAULT))
      default:
        return v
    }
  })
}

const FROM_PROVIDER: Names = { ...invert(PROVIDER), secretKey: 'apiKey' }
const FROM_MODELS = invert(PROVIDER_MODELS)
const FROM_SET_DEFAULT = invert(PROVIDER_SET_DEFAULT)
const FROM_KIND = invert(KIND)

/** A provider kind as the store says it, from the wire's word (`self_hosted` → `custom`). */
export function kindFromWire(v: unknown): unknown {
  return word(v, FROM_KIND)
}

/**
 * A body that adds or changes a provider, read with the wire's names and given to the host with the
 * store's names (`ref` → `id`, `handle` → `name`, `category` → `kind`, `endpoint` → `baseUrl`,
 * `secretKey` → `apiKey`, `llms` → `models` with its slots, …).
 */
export function providerBodyFromWire(body: Record<string, unknown>): Record<string, unknown> {
  return rename(body, FROM_PROVIDER, (k, v) => {
    switch (k) {
      case 'category':
        return kindFromWire(v)
      case 'llms':
        return each(v, (o) => rename(o, FROM_MODELS))
      case 'setDefault':
        return each(v, (o) => rename(o, FROM_SET_DEFAULT))
      default:
        return v
    }
  })
}

/** The app offer: the release note's `{versionCode, versionName}` on the wire as `{build, release}`. */
export function appOfferToWire(app: unknown): unknown {
  return each(app, (o) => rename(o, { versionCode: 'build', versionName: 'release' }))
}
