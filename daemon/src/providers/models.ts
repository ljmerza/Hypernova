// Which models each provider can start a session on, for the phone's new-session sheet.
import type { ModelList, ModelOption, Models, ModelsHost, ModelSlot, ProviderRecord, SetDefault } from './contract.ts'
import { discard, errorName, getInit, readJson } from './http.ts'

export type { Models, ModelsHost } from './contract.ts'

export const CLAUDE_FRESH_MS = 60 * 60_000
export const CLAUDE_WAIT_MS = 15_000
export const CATALOGUE_RETRY_MS = 5 * 60_000
export const CATALOGUE_FRESH_MS = 6 * 60 * 60_000
export const MAX_VALUE_LENGTH = 120
const SLOTS: readonly ModelSlot[] = ['default', 'opus', 'sonnet', 'haiku']

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

function nonBlank(v: unknown): string | null {
  if (typeof v !== 'string') return null
  const t = v.trim()
  return t === '' ? null : t
}

/** A row, its keys always in the wire order (`handle` last). */
function option(o: Partial<ModelOption> & { handle: string }): ModelOption {
  return {
    setTo: o.setTo ?? null, llm: o.llm ?? null, about: o.about ?? null, windowTokens: o.windowTokens ?? null,
    cost: o.cost ? { promptRate: o.cost.promptRate, replyRate: o.cost.replyRate } : null, earlierVersions: o.earlierVersions ?? false,
    seat: o.seat ?? null, handle: o.handle,
  }
}

function copy(o: ModelOption): ModelOption {
  return option(o)
}

function afterSlash(id: string): string {
  const i = id.indexOf('/')
  const rest = i >= 0 ? id.slice(i + 1) : ''
  return rest !== '' ? rest : id
}

/** The subscription's list while Claude Code hasn't answered. */
export const CLAUDE_BUILTIN: readonly ModelOption[] = Object.freeze([
  option({ setTo: null, llm: 'claude-opus-5-5', about: 'Claude Code’s own choice', windowTokens: 1_000_000, handle: 'Default' }),
  option({ setTo: 'opus', llm: 'claude-opus-5-5', about: 'For complex work and everyday tasks', windowTokens: 1_000_000, handle: 'Opus 5.5' }),
  option({ setTo: 'fable', llm: 'claude-fable-5-1', about: 'For your toughest challenges', windowTokens: 1_000_000, handle: 'Fable 5.1' }),
  option({ setTo: 'sonnet', llm: 'claude-sonnet-5-5', about: 'Most efficient for simpler tasks', windowTokens: 1_000_000, handle: 'Sonnet 5.5' }),
  option({ setTo: 'haiku', llm: 'claude-haiku-5-5', about: 'Fastest for quick answers', windowTokens: 1_000_000, handle: 'Haiku 5.5' }),
].map(o => Object.freeze(o)))

/** A Claude Code description without the default's model name in front of it. */
export function plainDescription(d: unknown): string | null {
  if (nonBlank(d) === null) return null
  const parts = (d as string).split(/\s*·\s*/)
  return nonBlank(parts[parts.length - 1])
}

function perMillion(v: unknown): number | null {
  let n: number
  if (typeof v === 'number') n = v
  else if (typeof v === 'string' && v.trim() !== '') n = Number(v)
  else return null
  if (!Number.isFinite(n) || n < 0) return null
  const r = Math.round(n * 1e6 * 1e4) / 1e4
  return Object.is(r, -0) ? 0 : r
}

/** OpenRouter's model catalogue as options, newest first. */
export function parseCatalogue(body: unknown, max: number = 800): ModelOption[] {
  if (!isObject(body) || !Array.isArray(body.data)) return []
  const seen = new Set<string>()
  const found: { option: ModelOption; created: number; id: string }[] = []
  for (const entry of body.data) {
    if (!isObject(entry)) continue
    const id = nonBlank(entry.id)
    if (id === null || id.length > MAX_VALUE_LENGTH || /\s/.test(id) || /:batch$/i.test(id) || seen.has(id)) continue
    const supported = entry.supported_parameters
    if (Array.isArray(supported) && !supported.includes('tools')) continue
    seen.add(id)
    const given = nonBlank(entry.name)
    const name = given !== null ? nonBlank(given.replace(/^[^:]{1,40}: /, '')) ?? afterSlash(id) : afterSlash(id)
    const ctx = entry.context_length
    const context = typeof ctx === 'number' && Number.isFinite(ctx) && ctx > 0 ? Math.floor(ctx) : null
    const pricing = entry.pricing
    const input = isObject(pricing) ? perMillion(pricing.prompt) : null
    const output = isObject(pricing) ? perMillion(pricing.completion) : null
    const price = input !== null && output !== null ? { promptRate: input, replyRate: output } : null
    const created = typeof entry.created === 'number' && Number.isFinite(entry.created) ? entry.created : 0
    found.push({ option: option({ setTo: id, llm: id, windowTokens: context, cost: price, handle: name }), created, id })
  }
  found.sort((a, b) => b.created - a.created || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
  const limit = Number.isFinite(max) && max >= 0 ? Math.floor(max) : 800
  return found.slice(0, limit).map(f => f.option)
}

/** The models a provider's own settings name, `default` always first. */
export function settingsModels(
  p: { id: string; kind: string; baseUrl: string | null; models: ProviderRecord['models'] },
  known: ModelOption[] = [],
): ModelOption[] {
  const set: Record<string, unknown> = isObject(p?.models) ? p.models : {}
  const out: ModelOption[] = []
  for (const slot of SLOTS) {
    const id = nonBlank(set[slot])
    if (id === null && slot !== 'default') continue
    const k = id === null ? undefined : known.find(o => o.llm === id)
    out.push(option({
      setTo: slot === 'default' ? null : slot,
      llm: id,
      windowTokens: k ? k.windowTokens : null,
      cost: k && k.cost ? { ...k.cost } : null,
      seat: slot,
      handle: k ? k.handle : id !== null ? afterSlash(id) : 'Default',
    }))
  }
  return out
}

/** `own`, then the catalogue's options whose model none of `own` names. */
export function mergeLists(own: ModelOption[], catalogue: ModelOption[]): ModelOption[] {
  const named = new Set(own.map(o => o.llm).filter((m): m is string => m !== null))
  return [...own, ...catalogue.filter(o => o.llm === null || !named.has(o.llm))]
}

type Catalogue = {
  good: { models: ModelOption[]; at: number } | null
  failedAt: number | null
  reading: Promise<void> | null
}

export function openModels(host: ModelsHost): Models {
  let claude: { models: ModelOption[]; at: number } | null = null
  let asking: Promise<void> | null = null
  const catalogues = new Map<string, Catalogue>()

  function safeLog(line: string): void {
    try { host.log(line) } catch { /* never breaks a list */ }
  }

  function info(model: string | null): { name: string; window: number } | null {
    if (model === null) return null
    try {
      const i = host.modelInfo(model)
      return i && typeof i.name === 'string' ? i : null
    } catch {
      return null
    }
  }

  function fromClaude(list: unknown): ModelOption[] {
    if (!Array.isArray(list)) return []
    const out: ModelOption[] = []
    const seen = new Set<string>()
    for (const entry of list) {
      if (!isObject(entry)) continue
      const value = nonBlank(entry.value)
      if (value === null || value.length > MAX_VALUE_LENGTH || seen.has(value)) continue
      seen.add(value)
      const isDefault = value === 'default'
      const model = nonBlank(entry.resolvedModel) ?? (isDefault ? null : value)
      const known = info(model)
      const window = known && typeof known.window === 'number' && Number.isFinite(known.window) ? known.window : null
      out.push(option({
        setTo: isDefault ? null : value,
        llm: model,
        about: plainDescription(entry.description),
        windowTokens: window,
        earlierVersions: /^claude-/i.test(value),
        handle: isDefault ? 'Default' : nonBlank(entry.displayName) ?? nonBlank(known?.name) ?? value,
      }))
    }
    return out
  }

  function noteClaudeModels(list: unknown, now: number = Date.now()): void {
    const models = fromClaude(list)
    if (models.length > 0) claude = { models, at: now }
  }

  function ask(): Promise<void> {
    if (asking) return asking
    const p: Promise<void> = Promise.resolve()
      .then(() => host.askClaude())
      .then(() => undefined, (e: unknown) => {
        const message = e instanceof Error ? e.message : String(e)
        safeLog(`model list: Claude Code didn’t answer ${message.slice(0, 200)}`)
      })
      .finally(() => { if (asking === p) asking = null })
    asking = p
    return p
  }

  function claudeDue(): boolean {
    return claude === null || Date.now() - claude.at >= CLAUDE_FRESH_MS
  }

  function claudeNow(): readonly ModelOption[] {
    if (claudeDue()) void ask()
    return claude ? claude.models : CLAUDE_BUILTIN
  }

  function claudeModelsNow(): { model: string; name: string }[] {
    const list = claudeNow()
    const out: { model: string; name: string }[] = []
    const seen = new Set<string>()
    for (const o of [...list.filter(o => o.setTo !== null), ...list.filter(o => o.setTo === null)]) {
      if (o.llm === null || seen.has(o.llm)) continue
      seen.add(o.llm)
      out.push({ model: o.llm, name: o.handle })
    }
    return out
  }

  function claudeChoicesNow(): { value: string; name: string }[] {
    const out: { value: string; name: string }[] = []
    const seen = new Set<string>()
    for (const o of claudeNow()) {
      if (o.setTo === null || seen.has(o.setTo)) continue
      seen.add(o.setTo)
      out.push({ value: o.setTo, name: o.handle })
    }
    return out
  }

  function claudeSetDefault(list: readonly ModelOption[]): SetDefault | null {
    let saved: unknown
    try { saved = host.savedClaudeModel() } catch { return null }
    if (typeof saved !== 'string' || saved.trim() === '') return null
    const value = saved
    const hit = list.find(o => o.setTo === value) ?? list.find(o => o.setTo !== null && o.llm === value)
    if (hit) return { setTo: value, llm: hit.llm, handle: hit.handle }
    return { setTo: value, llm: /^claude-/i.test(value) ? value : null, handle: nonBlank(info(value)?.name) ?? value }
  }

  function catalogueUrl(baseUrl: string): URL | null {
    return host.providerUrl(baseUrl, 'models')
  }

  function forgetModelLists(): void {
    claude = null
    catalogues.clear()
  }

  async function subscriptionList(p: ProviderRecord): Promise<ModelList> {
    if (claude === null) {
      let timer: ReturnType<typeof setTimeout> | undefined
      const waited = new Promise<void>(resolve => {
        timer = setTimeout(resolve, CLAUDE_WAIT_MS)
        const t = timer as { unref?: () => unknown }
        if (typeof t.unref === 'function') t.unref()
      })
      await Promise.race([ask(), waited])
      clearTimeout(timer)
    } else if (claudeDue()) {
      void ask()
    }
    if (claude !== null) {
      const models = claude.models.map(copy)
      return { backendRef: p.id, comesFrom: 'claude', llms: models, verifiedTime: claude.at, trouble: null, setDefault: claudeSetDefault(models) }
    }
    const models = CLAUDE_BUILTIN.map(copy)
    return { backendRef: p.id, comesFrom: 'stock', llms: models, verifiedTime: null, trouble: 'no_route', setDefault: claudeSetDefault(models) }
  }

  async function readCatalogue(url: URL, c: Catalogue): Promise<void> {
    let models: ModelOption[] = []
    try {
      // The catalogue is public: asked with no key at all.
      const res = await host.fetch(url, getInit({ accept: 'application/json' }))
      if (res.status < 200 || res.status > 299) {
        discard(res)
        safeLog(`model list: catalogue answered ${res.status}`)
      } else {
        models = parseCatalogue(await readJson(res))
      }
    } catch (e) {
      safeLog(`model list: catalogue unreachable ${errorName(e)}`)
    }
    if (models.length > 0) {
      c.good = { models, at: Date.now() }
      c.failedAt = null
    } else {
      c.failedAt = Date.now()
    }
  }

  async function openRouterList(p: ProviderRecord): Promise<ModelList> {
    const url = typeof p.baseUrl === 'string' && p.baseUrl !== '' ? catalogueUrl(p.baseUrl) : null
    if (!url) return { backendRef: p.id, comesFrom: 'config_file', llms: settingsModels(p), verifiedTime: null, trouble: 'no_route' }
    let c = catalogues.get(url.href)
    if (!c) {
      c = { good: null, failedAt: null, reading: null }
      catalogues.set(url.href, c)
    }
    const now = Date.now()
    const due = c.failedAt !== null
      ? now - c.failedAt > CATALOGUE_RETRY_MS
      : c.good === null || now - c.good.at > CATALOGUE_FRESH_MS
    if (c.reading) await c.reading
    else if (due) {
      const entry = c
      const reading = readCatalogue(url, entry).finally(() => { if (entry.reading === reading) entry.reading = null })
      entry.reading = reading
      await reading
    }
    const catalogue = c.good ? c.good.models.map(copy) : []
    return {
      backendRef: p.id,
      comesFrom: 'openrouter',
      llms: mergeLists(settingsModels(p, catalogue), catalogue),
      verifiedTime: c.good ? c.good.at : null,
      trouble: c.failedAt !== null ? 'no_route' : null,
    }
  }

  async function listFor(p: ProviderRecord): Promise<ModelList> {
    try {
      if (p.builtIn) return await subscriptionList(p)
      if (p.kind === 'openrouter') return await openRouterList(p)
    } catch (e) {
      safeLog(`model list: provider ${p.id} failed ${errorName(e)}`)
      if (p.builtIn) {
        const models = CLAUDE_BUILTIN.map(copy)
        return { backendRef: p.id, comesFrom: 'stock', llms: models, verifiedTime: null, trouble: 'no_route', setDefault: claudeSetDefault(models) }
      }
      return { backendRef: p.id, comesFrom: 'config_file', llms: settingsModels(p), verifiedTime: null, trouble: 'no_route' }
    }
    return { backendRef: p.id, comesFrom: 'config_file', llms: settingsModels(p), verifiedTime: null, trouble: null }
  }

  async function listModels(only?: string | null): Promise<ModelList[]> {
    const all = host.listProviders()
    const chosen = only === undefined || only === null ? all : all.filter(p => p.id === only)
    return Promise.all(chosen.map(listFor))
  }

  return { listModels, noteClaudeModels, claudeModelsNow, claudeChoicesNow, claudeSetDefault, catalogueUrl, forgetModelLists, fromClaude }
}
