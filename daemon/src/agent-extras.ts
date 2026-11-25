// An agent's plugins and skills from a paired phone (docs/PROTOCOL.md, "An agent's plugins" and "An agent's skills"; docs/DECISIONS.md, "Plugins from
// the phone" and "Skills from the phone"). Thin on purpose: each action is the agent's own command or its app-server's call,
// and what comes back is filtered to named fields, because `claude plugin list --json` carries a plugin's whole MCP setup.
//
// Installing or updating a plugin, or adding a marketplace, is someone else's code on the server, so the phone shows what's
// coming on a confirm; the server sees that claim (`confirmRun`) and refuses without it. So does Codex's update of
// a marketplace, which also updates its plugins; Claude Code's leaves what's installed alone (extras-e2e.test.ts has both).
// Enabling, disabling and uninstalling run nothing at that moment (the same test watches a plugin's hook for it).

import type { ServerResponse } from 'node:http'
import { isTable } from './agent-settings.ts'
import { claudeEnv, claudeRemove, claudeSet, claudeUndo, claudeUndoOffer, codexEnv, codexRemove, codexSet, codexUndo } from './agent-env.ts'
import { rawRead, rawSave, rawUndo } from './agent-raw.ts'
import { rulesReply } from './agent-rules.ts'
import { cliWords, McpRefused, runCli, serial } from './mcp-edit.ts'
import { codexBin, withAppServer } from './mcp-codex.ts'
import { askProcess } from './mcp-probe.ts'
import { folderPath, type McpDeps, agentOf } from './mcp-routes.ts'
import { claudeConfigFile } from './agent-settings.ts'
import { folderId, heldBack, HOME_FOLDER, knownFolders, maskText, maskUrl, readClaudeConfig } from './mcp-view.ts'
import { findClaude, HOME, log } from './util.ts'
import { MACHINE } from './platform.ts'

const PLUGIN_ID = /^[A-Za-z0-9][A-Za-z0-9._-]{0,127}(?:@[A-Za-z0-9][A-Za-z0-9._/-]{0,127})?$/
const MARKET_NAME = /^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/
const SKILL_NAME = /^[\p{L}\p{N}][\p{L}\p{N} _.:/-]{0,127}$/u
/** A marketplace's source: `owner/repo`, a URL or a path. It goes on a command line as one argument, so never anything that reads as an option. */
const SOURCE = /^[^\s\u0000-\u001f-][^\s\u0000-\u001f]{0,1023}$/ // eslint-disable-line no-control-regex
const SCOPES = ['user', 'project', 'local']
const INSTALL_MS = 180_000
const LIST_MS = 60_000
const AVAILABLE_MAX = 100
const TEXT_MAX = 1000

const clip = (s: string, max = TEXT_MAX) => (s.length > max ? `${s.slice(0, max - 1)}…` : s)
const text = (v: unknown, max = TEXT_MAX) => (typeof v === 'string' && v.trim() ? clip(maskText(v.trim()), max) : undefined)
const opt = <K extends string>(k: K, v: unknown, max = TEXT_MAX) => {
  const t = text(v, max)
  return t === undefined ? {} : ({ [k]: t } as Record<K, string>)
}

type Cli = { code: number; stdout: string; stderr: string }
let stand: ((agent: string, args: string[], cwd: string, input?: string) => Promise<Cli>) | null = null
/** Tests stand in for both binaries. */
export const useExtrasCli = (f: typeof stand) => {
  stand = f
  availableCache.clear()
}

function binOf(agent: 'claude' | 'codex'): string {
  if (agent === 'codex') return codexBin()
  const b = findClaude()
  if (!b) throw new McpRefused(409, 'claude_missing', `Claude Code isn’t installed on this ${MACHINE}.`)
  return b
}
const run = (agent: 'claude' | 'codex', args: string[], cwd: string, input?: string, timeout = LIST_MS) => (stand ? stand(agent, args, cwd, input) : runCli(binOf(agent), args, cwd, {}, input, timeout))

/** The JSON a `--json` command printed: everything, or its last line that is an object. */
function jsonOf(out: string): any {
  try {
    return JSON.parse(out)
  } catch {
    for (const line of out.split('\n').reverse()) {
      if (!line.trim().startsWith('{')) continue
      try {
        return JSON.parse(line)
      } catch {}
    }
    return null
  }
}

/** A change's answer, in a line: a refusal says why, cleaned of anything that looks secret. */
function outcome(r: Cli, fallback: string): { message?: string; raw: any } {
  const j = jsonOf(r.stdout)
  if (r.code !== 0 || (j && typeof j.outcome === 'string' && j.outcome !== 'ok')) {
    if (j?.shownCommand) return { raw: j }
    throw new McpRefused(502, 'cli_failed', text(j?.message, 300) ?? cliWords(r) ?? fallback)
  }
  return { raw: j, ...opt('message', j?.message, 400) }
}

const scopeArg = (v: unknown) => {
  if (typeof v !== 'string' || !SCOPES.includes(v)) throw new McpRefused(400, 'bad_scope', 'That isn’t a place a plugin can go.')
  return v
}
const pluginArg = (v: unknown) => {
  if (typeof v !== 'string' || !PLUGIN_ID.test(v)) throw new McpRefused(400, 'bad_plugin', 'That isn’t a plugin’s name.')
  return v
}
const marketArg = (v: unknown) => {
  if (typeof v !== 'string' || !MARKET_NAME.test(v)) throw new McpRefused(400, 'bad_marketplace', 'That isn’t a marketplace’s name.')
  return v
}
const confirmed = (b: Record<string, unknown>, what: string) => {
  if (b.confirmRun !== true) throw new McpRefused(403, 'confirm_run', `${what} runs someone else’s code on the server. Confirm it first.`)
}

async function foldersOf(deps: McpDeps) {
  const { root } = await readClaudeConfig(claudeConfigFile())
  return [...knownFolders(root, deps.folders())].map(([id, f]) => ({ ref: id, handle: f.name }))
}

// ── Plugins: Claude Code ─────────────────────────────────────────────────

/**
 * Claude Code's own plugins (2.1.332 on) come from its `builtin` marketplace, a name no other marketplace may take.
 * They're listed, marked `shipped`, and never changed from a client (docs/DECISIONS.md, "Claude Code 2.1.332: built-in plugins shown read-only").
 */
const BUILT_IN_MARKET = 'builtin'
const isBuiltIn = (id: string) => id.split('@')[1] === BUILT_IN_MARKET

function claudePluginRow(p: any) {
  const id = typeof p?.id === 'string' ? p.id : ''
  if (!PLUGIN_ID.test(id)) return []
  const [name, marketplace] = id.split('@')
  return [{
    ref: id,
    handle: name,
    ...(isBuiltIn(id) ? { shipped: true } : {}),
    ...opt('marketplace', marketplace),
    ...opt('release', p.version, 80),
    reach: typeof p.scope === 'string' ? clip(p.scope, 32) : 'user',
    isOn: p.enabled === true,
    hasConfig: p.hasUserConfig === true,
    // Names only: its `mcpServers` carries commands and env.
    mcpServers: isTable(p.mcpServers) ? Object.keys(p.mcpServers).flatMap((n) => text(n, 128) ?? []) : [],
    ...opt('problem', p.errors?.[0]?.message ?? p.error, 300),
  }]
}

function marketRow(m: any) {
  const name = typeof m?.name === 'string' ? m.name : ''
  if (!MARKET_NAME.test(name)) return []
  const where = m.repo ?? m.url ?? m.path ?? m.root ?? m.marketplaceSource?.source
  const type = m.source ?? m.marketplaceSource?.sourceType
  return [{ handle: name, ...opt('variety', type, 40), ...(typeof where === 'string' ? { place: clip(maskUrl(where)) } : {}) }]
}

async function claudePlugins(folder: string, deps: McpDeps) {
  const list = await run('claude', ['plugin', 'list', '--json'], folder)
  if (list.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(list) ?? 'Claude Code didn’t list its plugins.')
  const markets = await run('claude', ['plugin', 'marketplace', 'list', '--json'], folder)
  const plugins = jsonOf(list.stdout)
  const m = jsonOf(markets.stdout)
  return { engine: 'claude', extensions: (Array.isArray(plugins) ? plugins : []).flatMap(claudePluginRow), marketplaces: (Array.isArray(m) ? m : []).flatMap(marketRow), scopes: SCOPES, directories: await foldersOf(deps) }
}

const AVAILABLE_FRESH = 5 * 60_000
const availableCache = new Map<string, { at: number; rows: any[] }>()

async function allAvailable(agent: 'claude' | 'codex', folder: string): Promise<any[]> {
  const hit = availableCache.get(`${agent}\0${folder}`)
  if (hit && Date.now() - hit.at < AVAILABLE_FRESH) return hit.rows
  const r = await run(agent, ['plugin', 'list', '--available', '--json'], folder, undefined, INSTALL_MS)
  if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'That list couldn’t be read.')
  const j = jsonOf(r.stdout)
  const rows = Array.isArray(j?.available) ? j.available : []
  availableCache.set(`${agent}\0${folder}`, { at: Date.now(), rows })
  return rows
}

/** Where a plugin comes from, as words for the confirm: a path, a repository, a package, whatever kind its marketplace names. */
function sourceWords(s: unknown): string | undefined {
  if (typeof s === 'string') return clip(maskUrl(s))
  if (!isTable(s)) return undefined
  const parts = ['source', 'type', 'repo', 'url', 'path', 'package', 'ref', 'version'].flatMap((k) => (typeof s[k] === 'string' ? [maskUrl(s[k] as string)] : []))
  return parts.length ? clip(parts.join(' · ')) : undefined
}

async function availablePlugins(agent: 'claude' | 'codex', folder: string, q: string, market: string | null) {
  const rows = await allAvailable(agent, folder)
  const needle = q.trim().toLowerCase()
  const hits = rows.filter((p) => (!market || p.marketplaceName === market) && (!needle || `${p.pluginId ?? ''} ${p.description ?? ''} ${p.interface?.shortDescription ?? ''}`.toLowerCase().includes(needle)))
  return {
    engine: agent,
    count: hits.length,
    extensions: hits.slice(0, AVAILABLE_MAX).flatMap((p) => {
      const id = typeof p?.pluginId === 'string' ? p.pluginId : typeof p?.id === 'string' ? p.id : ''
      if (!PLUGIN_ID.test(id)) return []
      return [{ ref: id, ...opt('about', p.description ?? p.interface?.shortDescription, 400), ...opt('marketplace', p.marketplaceName ?? id.split('@')[1]), ...opt('release', p.version ?? p.localVersion, 80), ...(sourceWords(p.source) ? { comesFrom: sourceWords(p.source) } : {}), ...(sourceWords(p.marketplaceSource) ? { marketplaceSource: sourceWords(p.marketplaceSource) } : {}) }]
    }),
  }
}

/** `claude plugin details` is text: its inventory lines read into lists, under the names a phone reads. */
export function parseDetails(out: string) {
  const parts: Record<string, string[]> = { abilities: [], workers: [], scriptCount: [], mcpServers: [], lspServers: [], shortcuts: [] }
  const keys: Record<string, string> = { Skills: 'abilities', Agents: 'workers', Hooks: 'scriptCount', 'MCP servers': 'mcpServers', 'LSP servers': 'lspServers', Commands: 'shortcuts' }
  let tokens: number | undefined
  let description: string | undefined
  for (const raw of out.split('\n')) {
    const line = raw.trim()
    const m = /^(Skills|Agents|Hooks|MCP servers|LSP servers|Commands)\s*\((\d+)\)\s*(.*)$/.exec(line)
    if (m) parts[keys[m[1]!]!] = m[3]!.replace(/\s{2,}\(.*\)\s*$/, '').split(',').flatMap((n) => text(n, 128) ?? [])
    const t = /^Always-on:\s*~?(\d+)\s*tok/.exec(line)
    if (t) tokens = Number(t[1])
    const d = /^Description:\s*(.+)$/.exec(line)
    if (d) description = text(d[1], 600)
  }
  return { ...parts, ...(tokens === undefined ? {} : { alwaysOnTokens: tokens }), ...(description ? { about: description } : {}) }
}

/** A plugin's options: a sensitive one is write-only, and says only that it's set. */
function optionsOf(j: any) {
  const schema = isTable(j?.schema) ? j.schema : {}
  const configured = new Set(Array.isArray(j?.configured) ? j.configured : [])
  return Object.entries(schema).flatMap(([key, raw]) => {
    if (!/^[A-Za-z0-9_.-]{1,128}$/.test(key) || !isTable(raw)) return []
    const sensitive = raw.sensitive === true
    const value = !sensitive && isTable(j?.inputs) ? j.inputs[key] : undefined
    return [{ field: key, sensitive, applied: configured.has(key), ...opt('heading', raw.title, 120), ...opt('description', raw.description, 400), ...(typeof value === 'string' && value ? opt('setTo', value) : {}) }]
  })
}

async function claudeDetail(id: string, folder: string) {
  const d = await run('claude', ['plugin', 'details', id], folder)
  if (d.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(d) ?? 'Claude Code didn’t say what that plugin brings.')
  const c = await run('claude', ['plugin', 'configure', id, '--json'], folder)
  return { engine: 'claude', ref: id, ...parseDetails(d.stdout), alternatives: c.code === 0 ? optionsOf(jsonOf(c.stdout)) : [] }
}

// ── Plugins: Codex ───────────────────────────────────────────────────────

async function codexPlugins(deps: McpDeps) {
  const list = await run('codex', ['plugin', 'list', '--json'], HOME)
  if (list.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(list) ?? 'Codex didn’t list its plugins.')
  const markets = await run('codex', ['plugin', 'marketplace', 'list', '--json'], HOME)
  const j = jsonOf(list.stdout)
  const m = jsonOf(markets.stdout)
  void deps
  return {
    engine: 'codex',
    extensions: (Array.isArray(j?.installed) ? j.installed : []).flatMap((p: any) => {
      const id = typeof p?.pluginId === 'string' ? p.pluginId : ''
      if (!PLUGIN_ID.test(id)) return []
      return [{ ref: id, handle: text(p.name, 128) ?? id, ...opt('marketplace', p.marketplaceName), ...opt('release', p.version, 80), reach: 'user', isOn: p.enabled === true, hasConfig: false, mcpServers: [], ...(sourceWords(p.source) ? { comesFrom: sourceWords(p.source) } : {}) }]
    }),
    marketplaces: (Array.isArray(m?.marketplaces) ? m.marketplaces : []).flatMap(marketRow),
    scopes: ['user'],
    directories: [{ ref: HOME_FOLDER, handle: '~' }],
  }
}

async function codexDetail(id: string) {
  const [pluginName, marketplace] = id.split('@')
  return withAppServer(async (req) => {
    const list = await req('plugin/list', {})
    const market = (Array.isArray(list?.marketplaces) ? list.marketplaces : []).find((x: any) => x?.name === marketplace)
    if (!market?.path) throw new McpRefused(404, 'no_plugin', 'That plugin isn’t there any more.')
    const r = await req('plugin/read', { marketplacePath: market.path, pluginName })
    const p = r?.plugin ?? r ?? {}
    const names = (v: unknown, k = 'name') => (Array.isArray(v) ? v.flatMap((x) => text(typeof x === 'string' ? x : isTable(x) ? x[k] : null, 128) ?? []) : [])
    return { engine: 'codex', ref: id, abilities: names(p.skills), workers: [], scriptCount: names(p.hooks, 'eventName'), mcpServers: names(p.mcpServers), lspServers: [], shortcuts: [], programCount: names(p.apps), ...opt('about', p.description ?? p.summary?.interface?.shortDescription, 600), alternatives: [] }
  })
}

// ── Changes ──────────────────────────────────────────────────────────────

/** A plugin that installs by running a command needs that command shown and accepted: Claude Code reports it, and takes its hash back. Only reasoned about: no such plugin was to hand. */
const needsAccept = (j: any) => {
  const c = j?.shownCommand
  if (!c) return null
  return { success: false, needsAccept: { invocation: text(c.command ?? c.text ?? '', 2000) ?? '', sha256: typeof c.sha256 === 'string' ? c.sha256 : '' } }
}
const acceptArgs = (b: Record<string, unknown>) => {
  if (b.acceptCommand === undefined) return []
  if (typeof b.acceptCommand !== 'string' || !/^[0-9a-f]{64}$/.test(b.acceptCommand)) throw new McpRefused(400, 'bad_accept', 'That isn’t the hash of a command it showed.')
  return ['--accept-command', b.acceptCommand]
}

type Route = (b: Record<string, unknown>, deps: McpDeps) => Promise<unknown>

const whereFor = async (b: Record<string, unknown>, deps: McpDeps) => (b.reach === 'user' ? HOME : folderPath(typeof b.directory === 'string' ? b.directory : null, deps))

const claudeRoutes: Record<string, Route> = {
  '/add': async (b, deps) => {
    const id = pluginArg(b.extension)
    const scope = scopeArg(b.reach)
    confirmed(b, 'Installing a plugin')
    const r = await run('claude', ['plugin', 'install', '--json', '--scope', scope, ...acceptArgs(b), id], await whereFor(b, deps), undefined, INSTALL_MS)
    const o = outcome(r, 'Claude Code didn’t install that plugin.')
    log(`plugins: installed ${id} (${scope})`)
    return needsAccept(o.raw) ?? { success: true, ref: id, ...(o.message ? { sentence: o.message } : {}) }
  },
  '/drop': async (b, deps) => {
    const id = pluginArg(b.extension)
    const scope = scopeArg(b.reach)
    const r = await run('claude', ['plugin', 'uninstall', '--json', '--scope', scope, ...(b.keepData === true ? ['--keep-data'] : []), id], await whereFor(b, deps), undefined, INSTALL_MS)
    const o = outcome(r, 'Claude Code didn’t uninstall that plugin.')
    log(`plugins: uninstalled ${id} (${scope})`)
    return { success: true, ref: id, ...(o.message ? { sentence: o.message } : {}) }
  },
  '/switch-on-off': async (b, deps) => {
    const id = pluginArg(b.extension)
    const scope = scopeArg(b.reach)
    if (typeof b.isOn !== 'boolean') throw new McpRefused(400, 'malformed_request', 'Say on or off.')
    const o = outcome(await run('claude', ['plugin', b.isOn ? 'enable' : 'disable', '--json', '--scope', scope, id], await whereFor(b, deps)), 'Claude Code didn’t change that plugin.')
    return { success: true, ref: id, isOn: b.isOn, ...(o.message ? { sentence: o.message } : {}) }
  },
  '/upgrade': async (b, deps) => {
    const id = pluginArg(b.extension)
    const scope = typeof b.reach === 'string' ? scopeArg(b.reach) : 'user'
    confirmed(b, 'Updating a plugin')
    const o = outcome(await run('claude', ['plugin', 'update', '--json', '--scope', scope, ...acceptArgs(b), id], await whereFor({ ...b, reach: scope }, deps), undefined, INSTALL_MS), 'Claude Code didn’t update that plugin.')
    log(`plugins: updated ${id}`)
    return needsAccept(o.raw) ?? { success: true, ref: id, ...(o.message ? { sentence: o.message } : {}), ...opt('newVersion', o.raw?.newVersion, 80) }
  },
  '/options': async (b, deps) => {
    const id = pluginArg(b.extension)
    if (!isTable(b.readings) || !Object.keys(b.readings).length) throw new McpRefused(400, 'bad_values', 'Say which options to set.')
    for (const [k, v] of Object.entries(b.readings)) {
      // eslint-disable-next-line no-control-regex
      if (!/^[A-Za-z0-9_.-]{1,128}$/.test(k) || typeof v !== 'string' || v.length > 8192 || /[\u0000-\u001f\u007f]/.test(v)) throw new McpRefused(400, 'bad_values', 'An option’s value has to be one line of text.')
    }
    const r = await run('claude', ['plugin', 'configure', id, '--values-stdin', '--json'], await whereFor({ ...b, reach: 'project' }, deps), JSON.stringify(b.readings))
    if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r, Object.values(b.readings) as string[]) ?? 'Claude Code didn’t save those options.')
    return { success: true, ref: id }
  },
  '/tidy': async (b, deps) => {
    const scope = scopeArg(b.reach)
    const r = await run('claude', ['plugin', 'prune', '--scope', scope, '--yes'], await whereFor(b, deps))
    if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'Claude Code didn’t tidy them up.')
    return { success: true, ...opt('sentence', r.stdout.trim().split('\n').at(-1), 300) }
  },
  '/stores/new': async (b, deps) => {
    if (typeof b.comesFrom !== 'string' || !SOURCE.test(b.comesFrom.trim())) throw new McpRefused(400, 'origin_wrong', 'A source is owner/repo, a URL or a path.')
    const scope = typeof b.reach === 'string' ? scopeArg(b.reach) : 'user'
    confirmed(b, 'Adding a marketplace')
    const o = outcome(await run('claude', ['plugin', 'marketplace', 'add', '--json', '--scope', scope, b.comesFrom.trim()], await whereFor({ ...b, reach: scope }, deps), undefined, INSTALL_MS), 'Claude Code didn’t add that marketplace.')
    availableCache.clear()
    log(`plugins: added a marketplace (${scope})`)
    return { success: true, ...opt('handle', o.raw?.marketplace, 128), ...(o.message ? { sentence: o.message } : {}) }
  },
  '/stores/drop': async (b, deps) => {
    const name = marketArg(b.handle)
    const o = outcome(await run('claude', ['plugin', 'marketplace', 'remove', '--json', name], await whereFor({ ...b, reach: b.directory ? 'project' : 'user' }, deps)), 'Claude Code didn’t remove that marketplace.')
    availableCache.clear()
    return { success: true, handle: name, ...(o.message ? { sentence: o.message } : {}) }
  },
  '/stores/refresh': async (b, deps) => {
    const name = b.handle === undefined || b.handle === null ? null : marketArg(b.handle)
    const r = await run('claude', ['plugin', 'marketplace', 'update', ...(name ? ['--json', name] : [])], await whereFor({ ...b, reach: b.directory ? 'project' : 'user' }, deps), undefined, INSTALL_MS)
    if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'Claude Code didn’t update that marketplace.')
    availableCache.clear()
    return { success: true }
  },
}

const codexRoutes: Record<string, Route> = {
  '/add': async (b) => {
    const id = pluginArg(b.extension)
    if (!id.includes('@')) throw new McpRefused(400, 'bad_plugin', 'Codex needs plugin@marketplace.')
    confirmed(b, 'Installing a plugin')
    const r = await run('codex', ['plugin', 'add', id, '--json'], HOME, undefined, INSTALL_MS)
    if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'Codex didn’t install that plugin.')
    log(`plugins: installed ${id} in codex`)
    return { success: true, ref: id }
  },
  '/drop': async (b) => {
    const id = pluginArg(b.extension)
    const r = await run('codex', ['plugin', 'remove', id, '--json'], HOME, undefined, INSTALL_MS)
    if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'Codex didn’t remove that plugin.')
    return { success: true, ref: id }
  },
  '/switch-on-off': async (b) => {
    const id = pluginArg(b.extension)
    if (typeof b.isOn !== 'boolean') throw new McpRefused(400, 'malformed_request', 'Say on or off.')
    if (id.includes('.')) throw new McpRefused(409, 'not_for_codex', 'That name can’t be switched from here.')
    await withAppServer((req) => req('config/value/write', { keyPath: `plugins.${id}.enabled`, value: b.isOn, mergeStrategy: 'upsert' }))
    return { success: true, ref: id, isOn: b.isOn }
  },
  '/stores/new': async (b) => {
    if (typeof b.comesFrom !== 'string' || !SOURCE.test(b.comesFrom.trim())) throw new McpRefused(400, 'origin_wrong', 'A source is owner/repo, a URL or a path.')
    confirmed(b, 'Adding a marketplace')
    const r = await run('codex', ['plugin', 'marketplace', 'add', b.comesFrom.trim()], HOME, undefined, INSTALL_MS)
    if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'Codex didn’t add that marketplace.')
    availableCache.clear()
    log('plugins: added a marketplace to codex')
    return { success: true }
  },
  '/stores/drop': async (b) => {
    const name = marketArg(b.handle)
    const r = await run('codex', ['plugin', 'marketplace', 'remove', name], HOME)
    if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'Codex didn’t remove that marketplace.')
    availableCache.clear()
    return { success: true, handle: name }
  },
  '/stores/refresh': async (b) => {
    const name = b.handle === undefined || b.handle === null ? null : marketArg(b.handle)
    // Unlike Claude Code's, this moves what's installed from it to the new version: Codex has no other update of a plugin.
    confirmed(b, 'Updating a Codex marketplace updates its plugins too, which')
    const r = await run('codex', ['plugin', 'marketplace', 'upgrade', ...(name ? [name] : [])], HOME, undefined, INSTALL_MS)
    if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'Codex didn’t refresh that marketplace.')
    availableCache.clear()
    return { success: true }
  },
}

// ── Skills ───────────────────────────────────────────────────────────────

export const SKILL_STATES = ['on', 'name-only', 'user-invocable-only', 'off'] as const
/** A skill's state as a phone says it: Claude Code's `on` and `off` have the wire's own words; the others are Claude Code's. */
const SKILL_WIRE: Record<string, string> = { on: 'enabled', off: 'inactive' }
const wireSkill = (s: string) => SKILL_WIRE[s] ?? s
const ownSkill = (s: unknown) => (s === 'enabled' ? 'on' : s === 'inactive' ? 'off' : s)

/** The rows of Claude Code's own `/skills` menu, from a process in that folder. It says what it says of a host drawing that menu; the request isn't in the SDK's types, so a missing answer is a state, not a crash. */
async function claudeSkills(folder: string, deps: McpDeps) {
  const held = await heldBack(folder)
  const r: any = await askProcess(folder, held.waiting, async (q) => (q as unknown as { request(r: unknown): Promise<any> }).request({ subtype: 'get_skills_dialog' }))
  const rows: any[] = r?.response?.skills ?? r?.skills ?? []
  return {
    engine: 'claude',
    directory: folderId(folder),
    conditions: SKILL_STATES.map(wireSkill),
    directories: await foldersOf(deps),
    abilities: rows.flatMap((s) => {
      const name = typeof s?.name === 'string' ? s.name : ''
      if (!SKILL_NAME.test(name)) return []
      return [{ handle: name, ...opt('shownName', s.display_name, 128), ...opt('about', s.description), ...opt('comesFrom', s.source, 40), condition: wireSkill(SKILL_STATES.includes(s.state) ? s.state : 'on'), ...(typeof s.tokens === 'number' ? { units: s.tokens } : {}), ...opt('lockedBy', s.locked_by, 40) }]
    }),
  }
}

const codexScope = (s: unknown) => (s === 'repo' ? 'project' : s === 'system' ? 'built-in' : s === 'admin' ? 'managed' : 'user')

async function codexSkills() {
  const r = await withAppServer((req) => req('skills/list', { cwds: [HOME], forceReload: true }))
  const rows: any[] = r?.data?.[0]?.skills ?? []
  return {
    engine: 'codex',
    directory: HOME_FOLDER,
    conditions: ['on', 'off'].map(wireSkill),
    directories: [{ ref: HOME_FOLDER, handle: '~' }],
    abilities: rows.flatMap((s) => {
      const name = typeof s?.name === 'string' ? s.name : ''
      if (!SKILL_NAME.test(name)) return []
      const source = s.pluginId ? 'plugin' : codexScope(s.scope)
      return [{ handle: name, ...opt('shownName', s.interface?.displayName, 128), ...opt('about', s.shortDescription ?? s.interface?.shortDescription ?? s.description), comesFrom: source, condition: wireSkill(s.enabled === false ? 'off' : 'on') }]
    }),
  }
}

async function setSkill(agent: 'claude' | 'codex', b: Record<string, unknown>, deps: McpDeps) {
  const name = b.handle
  const state = ownSkill(b.condition)
  if (typeof name !== 'string' || !SKILL_NAME.test(name)) throw new McpRefused(400, 'bad_skill', 'That isn’t a skill’s name.')
  if (agent === 'codex') {
    if (state !== 'on' && state !== 'off') throw new McpRefused(400, 'bad_state', 'For Codex a skill is on or off.')
    const r = await withAppServer((req) => req('skills/config/write', { name, enabled: state === 'on' }))
    if (r?.effectiveEnabled !== (state === 'on')) throw new McpRefused(409, 'not_saved', 'Codex says that skill is still as it was. Something over its config decides it.')
    return { success: true, handle: name, condition: wireSkill(state) }
  }
  if (!SKILL_STATES.includes(state as never)) throw new McpRefused(400, 'bad_state', 'That isn’t a state for a skill.')
  const folder = await folderPath(typeof b.directory === 'string' ? b.directory : null, deps)
  const r = await run('claude', ['edit-skill-overrides', '--json'], folder, JSON.stringify({ name, state }))
  if (r.code !== 0) throw new McpRefused(502, 'cli_failed', cliWords(r) ?? 'Claude Code didn’t change that skill.')
  if (jsonOf(r.stdout)?.ok !== true) throw new McpRefused(502, 'not_saved', 'Claude Code didn’t say that was saved. Try again.')
  return { success: true, handle: name, condition: wireSkill(state as string) }
}

// ── Routes ───────────────────────────────────────────────────────────────

const param = (url: URL, k: string) => url.searchParams.get(k)

/** GET /api/engines/env-vars: the rows, the files they come from, and what Undo would do. */
async function envList(agent: 'claude' | 'codex', id: string | null, deps: McpDeps) {
  if (agent === 'codex') return { ...(await codexEnv()), directory: HOME_FOLDER, directories: [{ ref: HOME_FOLDER, handle: '~' }] }
  const folder = await folderPath(id, deps)
  const folders = await foldersOf(deps)
  const label = folders.find((f) => f.ref === folderId(folder))?.handle ?? '~'
  return { ...(await claudeEnv(folder, label)), directory: folderId(folder), directories: folders, undo: claudeUndoOffer((p) => (p === null ? null : folderId(p))) }
}

export async function extrasRoute(path: string, m: string, url: URL, res: ServerResponse, json: (res: ServerResponse, status: number, body: unknown) => void, deps: McpDeps): Promise<boolean> {
  const folderParam = async () => folderPath(param(url, 'directory'), deps)
  if (path === '/api/engines/settings-file' && m === 'GET') {
    if (agentOf(param(url, 'engine')) === 'codex') throw new McpRefused(409, 'not_for_codex', 'Codex’s file isn’t offered as raw text: its inline tables can’t be masked safely.')
    const folder = await folderPath(param(url, 'directory'), deps)
    const folders = await foldersOf(deps)
    const label = folders.find((f) => f.ref === folderId(folder))?.handle ?? '~'
    json(res, 200, { ...rawRead(param(url, 'reach'), folder, label, folderId), directory: folderId(folder), directories: folders })
    return true
  }
  if (path === '/api/engines/settings-file' || path === '/api/engines/settings-file/revert') {
    if (m !== 'POST') return false
    const b = await deps.body()
    if (!isTable(b)) throw new McpRefused(400, 'malformed_request', 'Send what to change.')
    if (agentOf(typeof b.engine === 'string' ? b.engine : null) === 'codex') throw new McpRefused(409, 'not_for_codex', 'Codex’s file isn’t offered as raw text.')
    const out = path === '/api/engines/settings-file' ? await rawSave(b, await folderPath(typeof b.directory === 'string' ? b.directory : null, deps)) : await rawUndo(b)
    deps.changed('claude')
    json(res, 200, out)
    return true
  }
  if (path === '/api/engines/rule-lists' && m === 'GET') {
    json(res, 200, await rulesReply(agentOf(param(url, 'engine'))))
    return true
  }
  if (path === '/api/engines/env-vars' && m === 'GET') {
    json(res, 200, await envList(agentOf(param(url, 'engine')), param(url, 'directory'), deps))
    return true
  }
  if (path === '/api/engines/env-vars' || path === '/api/engines/env-vars/drop' || path === '/api/engines/env-vars/revert') {
    if (m !== 'POST') return false
    const b = await deps.body()
    if (!isTable(b)) throw new McpRefused(400, 'malformed_request', 'Send what to change.')
    const agent = agentOf(typeof b.engine === 'string' ? b.engine : null)
    const folder = agent === 'claude' && path !== '/api/engines/env-vars/revert' ? await folderPath(typeof b.directory === 'string' ? b.directory : null, deps) : HOME
    let out: unknown
    if (path === '/api/engines/env-vars') out = agent === 'codex' ? await codexSet(b) : await claudeSet(b, folder)
    else if (path === '/api/engines/env-vars/drop') out = agent === 'codex' ? await codexRemove(b) : await claudeRemove(b, folder)
    else out = agent === 'codex' ? await codexUndo(b) : await claudeUndo(b)
    deps.changed(agent)
    json(res, 200, out)
    return true
  }
  if (m === 'GET') {
    const agent = agentOf(param(url, 'engine'))
    let body: unknown
    if (path === '/api/engines/extensions') body = agent === 'codex' ? await codexPlugins(deps) : await claudePlugins(await folderParam(), deps)
    else if (path === '/api/engines/extensions/catalogue') body = await availablePlugins(agent, agent === 'codex' ? HOME : await folderParam(), param(url, 'find') ?? '', param(url, 'marketplace'))
    else if (path === '/api/engines/extensions/one') {
      const id = pluginArg(param(url, 'extension'))
      body = agent === 'codex' ? await codexDetail(id) : await claudeDetail(id, await folderParam())
    } else if (path === '/api/engines/abilities') body = agent === 'codex' ? await codexSkills() : await claudeSkills(await folderParam(), deps)
    else return false
    json(res, 200, body)
    return true
  }
  if (m !== 'POST') return false
  const isSkill = path === '/api/engines/abilities'
  const sub = path.startsWith('/api/engines/extensions/') ? path.slice('/api/engines/extensions'.length) : null
  if (!isSkill && !sub) return false
  const b = await deps.body()
  if (!isTable(b)) throw new McpRefused(400, 'malformed_request', 'Send what to change.')
  const agent = agentOf(typeof b.engine === 'string' ? b.engine : null)
  let out: unknown
  if (isSkill) out = await serial(() => setSkill(agent, b, deps))
  else {
    const route = (agent === 'codex' ? codexRoutes : claudeRoutes)[sub!]
    if (!route) throw new McpRefused(agent === 'codex' && claudeRoutes[sub!] ? 409 : 404, agent === 'codex' && claudeRoutes[sub!] ? 'not_for_codex' : 'nothing_there', agent === 'codex' && claudeRoutes[sub!] ? 'Codex has no such thing.' : 'Unknown endpoint.')
    // Every change here names its plugin in `extension`; Claude Code's own are shown, not changed.
    if (agent === 'claude' && typeof b.extension === 'string' && isBuiltIn(b.extension)) throw new McpRefused(400, 'built_in_stays', 'That plugin comes with Claude Code, so it can’t be changed here.')
    out = await serial(() => route(b, deps))
  }
  deps.changed(agent)
  json(res, 200, out)
  return true
}
