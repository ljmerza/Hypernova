// The phone's MCP routes (docs/PROTOCOL.md, "Routes: agents' MCP servers"). A paired phone only, each of them.

import type { ServerResponse } from 'node:http'
import { claudeConfigFile, isTable, own, repoRoot } from './agent-settings.ts'
import { TalkFailed, talkTo, type TalkTrouble } from './mcp-client.ts'
import { factsOf, type ServerFacts } from './mcp-tools.ts'
import { codexAdd, codexEdit, codexList, codexLogin, codexLogout, codexReconnect, codexRemove, codexServer, codexStatus, codexToggle, codexTools, codexUndo } from './mcp-codex.ts'
import { addServer, editServer, loginCancel, loginFinish, loginStart, logout, McpRefused, removeServer, resetChoices, scopeOf, setApproval, undoLast, undoOffer } from './mcp-edit.ts'
import { forgetLive, LIVE_NAME, liveServers, liveWire, reconnectServer, toggleServer, type LiveServer } from './mcp-probe.ts'
import { approvalOf, claudeServers, configHash, findConfig, folderId, heldBack, HOME_FOLDER, knownFolders, permitWord, readClaudeConfig, scopeIn, scopeOut, setupOf, whereOf, type Scope } from './mcp-view.ts'
import { dirname } from 'node:path'

export { McpRefused }

export type McpDeps = { folders: () => string[]; body: () => Promise<any>; changed: (agent: 'claude' | 'codex') => void }

/** The MCP servers' routes (`/v1/agents/mcp` before the wire rename). */
const MCP = '/api/engines/tool-servers'

const SCOPES: readonly string[] = ['user', 'local', 'project', 'settings']
const LIVE_SCOPES: readonly string[] = ['plugin', 'managed', 'enterprise', 'claudeai', 'dynamic', 'agent', 'unknown']

export function engineOf(v: string | null | undefined): 'claude' | 'codex' {
  if (v === 'claude' || v === 'codex') return v
  throw new McpRefused(400, 'unknown_engine', 'That isn’t an agent with MCP servers here.')
}

/** A folder's path from its id: one the daemon knows, or a parent of one (a session's `.mcp.json` can sit above it). */
export async function folderPath(id: string | null | undefined, deps: McpDeps): Promise<string> {
  const { root } = await readClaudeConfig(claudeConfigFile())
  const known = knownFolders(root, deps.folders())
  const want = id || HOME_FOLDER
  const hit = known.get(want)
  if (hit) return hit.path
  for (const { path } of known.values()) {
    for (let d = dirname(path), i = 0; i < 64 && dirname(d) !== d; d = dirname(d), i++) if (folderId(d) === want) return d
  }
  throw new McpRefused(404, 'folder_missing', 'That folder isn’t one this server knows.')
}

/** GET /api/engines/tool-servers/one for Claude Code: where it's defined, how it's set up. Never a secret. In the wire's names. */
export async function claudeServer(name: string, scope: string, folderIdValue: string | null, deps: McpDeps) {
  if (!LIVE_NAME.test(name)) throw new McpRefused(400, 'handle_wrong', 'That isn’t a server’s name.')
  if (LIVE_SCOPES.includes(scope)) {
    const folder = await folderPath(folderIdValue, deps)
    const held = await heldBack(folder)
    const live = (await liveServers(folder, held.waiting, held.rejected)).find((s) => s.name === name)
    if (!live) throw new McpRefused(404, 'no_server', 'That server isn’t there any more.')
    const setup = live.setup ?? setupOf(null)
    return { engine: 'claude', handle: name, reach: scope, directory: folderIdValue ?? HOME_FOLDER, ...setup, comesFrom: live.source, editable: false }
  }
  if (!SCOPES.includes(scope)) throw new McpRefused(400, 'bad_scope', 'That isn’t a place a server is kept.')
  const needsFolder = scope === 'local' || scope === 'project'
  const folder = needsFolder ? await folderPath(folderIdValue, deps) : null
  const found = await findConfig(name, scope as Scope, folder)
  if (!found) throw new McpRefused(404, 'no_server', 'That server isn’t there any more.')
  const { root } = await readClaudeConfig(claudeConfigFile())
  const project = folder === null ? undefined : (knownFolders(root, [...deps.folders(), folder]).get(folderId(folder))?.name ?? undefined)
  const setup = setupOf(found.config)
  return {
    engine: 'claude',
    handle: name,
    reach: scopeOut(scope as Scope),
    ...(needsFolder ? { directory: folderIdValue ?? HOME_FOLDER, ...(project ? { workspace: project } : {}) } : {}),
    place: whereOf(scope as Scope, project),
    ...setup,
    ...(scope === 'project' && folder ? { permit: permitWord(approvalOf(name, folder, root)) } : {}),
    digest: configHash(found.config),
    // settings.json's servers are in a file Claude Code's own commands don't change.
    editable: scope !== 'settings' && setup.connectVia !== null && setup.connectVia !== 'ws',
  }
}

/** Whether Claude Code has [name] switched off in [folder]: its project entry's `disabledMcpServers`. */
export async function isDisabled(root: Record<string, unknown> | null, folder: string, name: string): Promise<boolean> {
  const projects = root ? own(root, 'projects') : undefined
  if (!isTable(projects)) return false
  for (const key of [folder, await repoRoot(folder).catch(() => null)]) {
    const entry = key ? own(projects, key) : undefined
    const list = isTable(entry) ? own(entry, 'disabledMcpServers') : undefined
    if (Array.isArray(list) && list.includes(name)) return true
  }
  return false
}
/** Why a server's tools weren't read, as a phone reads it. */
const WHY_NOT: Record<string, string> = { approval: 'permit', failed: 'broke' }
type ToolsWhyNot = 'approval' | 'disabled' | 'no_direct' | TalkTrouble
const TOOLS_FRESH_MS = 60_000
const toolsCache = new Map<string, { at: number; facts: ServerFacts }>()
/** Tests start from nothing. */
export const forgetTools = () => toolsCache.clear()

/**
 * GET /api/engines/tool-servers/tool-list for Claude Code: a server's tools in full, from the server (mcp-client.ts). Never for one
 * that's off or that nobody approved: seeing its tools isn't a way round that. A plugin's or an organization's isn't
 * reachable from here (its env isn't in any file this reads), so the status's names are all there is.
 */
export async function claudeTools(name: string, scope: string, id: string | null, deps: McpDeps): Promise<{ engine: 'claude'; handle: string; whyNot?: string } & Partial<ServerFacts>> {
  const none = (why: ToolsWhyNot) => ({ engine: 'claude' as const, handle: name, whyNot: WHY_NOT[why] ?? why, functions: [], drafts: [], resources: [], moreTools: 0 })
  if (!LIVE_NAME.test(name)) throw new McpRefused(400, 'handle_wrong', 'That isn’t a server’s name.')
  if (LIVE_SCOPES.includes(scope)) return none('no_direct')
  if (!SCOPES.includes(scope)) throw new McpRefused(400, 'bad_scope', 'That isn’t a place a server is kept.')
  const folder = await folderPath(id, deps)
  const found = await findConfig(name, scope as Scope, scope === 'local' || scope === 'project' ? folder : null)
  if (!found) throw new McpRefused(404, 'no_server', 'That server isn’t there any more.')
  const { root } = await readClaudeConfig(claudeConfigFile())
  if (scope === 'project' && approvalOf(name, folder, root) !== 'approved') return none('approval')
  if (await isDisabled(root, folder, name)) return none('disabled')
  if (!isTable(found.config)) return none('no_direct')
  const key = `${name}\0${folder}\0${configHash(found.config)}`
  const hit = toolsCache.get(key)
  if (hit && Date.now() - hit.at < TOOLS_FRESH_MS) return { engine: 'claude', handle: name, ...hit.facts }
  try {
    const facts = factsOf(await talkTo(found.config, folder))
    toolsCache.set(key, { at: Date.now(), facts })
    return { engine: 'claude', handle: name, ...facts }
  } catch (e) {
    return none(e instanceof TalkFailed ? e.why : 'failed')
  }
}

const param = (url: URL, k: string) => url.searchParams.get(k)

const send = (res: ServerResponse, json: (res: ServerResponse, status: number, body: unknown) => void, body: unknown) => json(res, 200, body)

/** Handles [path] if it's one of these. A refusal is thrown; http.ts answers it as its own. */
export async function mcpRoute(path: string, m: string, url: URL, res: ServerResponse, json: (res: ServerResponse, status: number, body: unknown) => void, deps: McpDeps): Promise<boolean> {
  if (path === '/api/engines/tool-servers' && m === 'GET') {
    const agent = engineOf(param(url, 'engine'))
    if (agent === 'codex') {
      send(res, json, await codexList())
      return true
    }
    const list = await claudeServers(deps.folders())
    const { root } = await readClaudeConfig(claudeConfigFile())
    const ids = (p: string | null) => (p === null ? null : folderId(p))
    void root
    send(res, json, { ...list, scopes: ['user', 'project', 'local'], undo: await undoOffer(ids) })
    return true
  }
  if (path === '/api/engines/tool-servers/health' && m === 'GET') {
    const agent = engineOf(param(url, 'engine'))
    if (agent === 'codex') {
      send(res, json, await codexStatus(param(url, 'recheck') === '1'))
      return true
    }
    const id = param(url, 'directory') || HOME_FOLDER
    const folder = await folderPath(id, deps)
    const held = await heldBack(folder)
    const servers: LiveServer[] = await liveServers(folder, held.waiting, held.rejected, param(url, 'recheck') === '1')
    send(res, json, { engine: agent, directory: id, connectors: servers.map(liveWire) })
    return true
  }
  if (path === '/api/engines/tool-servers/one' && m === 'GET') {
    const agent = engineOf(param(url, 'engine'))
    if (agent === 'codex') {
      send(res, json, await codexServer(param(url, 'handle') ?? ''))
      return true
    }
    send(res, json, await claudeServer(param(url, 'handle') ?? '', scopeIn(param(url, 'reach')) ?? '', param(url, 'directory'), deps))
    return true
  }
  if (path === '/api/engines/tool-servers/tool-list' && m === 'GET') {
    const agent = engineOf(param(url, 'engine'))
    if (agent === 'codex') {
      send(res, json, await codexTools(param(url, 'handle') ?? ''))
      return true
    }
    send(res, json, await claudeTools(param(url, 'handle') ?? '', scopeIn(param(url, 'reach')) ?? '', param(url, 'directory'), deps))
    return true
  }
  return writeRoute(path, m, res, json, deps)
}

/** The routes that change something. Each answers once it's done, and tells the other phones. */
async function writeRoute(path: string, m: string, res: ServerResponse, json: (res: ServerResponse, status: number, body: unknown) => void, deps: McpDeps): Promise<boolean> {
  const routes: Record<string, (b: Record<string, unknown>) => Promise<unknown>> = {
    [`POST ${MCP}`]: async (b) => addServer(b, scopeOf(scopeIn(b.reach)), await folderOf(b, deps)),
    [`PUT ${MCP}`]: async (b) => editServer(b, scopeOf(scopeIn(b.reach)), await folderOf(b, deps)),
    [`POST ${MCP}/drop`]: async (b) => removeServer(b, scopeOf(scopeIn(b.reach)), await folderOf(b, deps)),
    [`POST ${MCP}/revert`]: (b) => undoLast(b),
    [`POST ${MCP}/switch-on-off`]: async (b) => {
      const name = liveName(b)
      if (typeof b.isOn !== 'boolean') throw new McpRefused(400, 'malformed_request', 'Say on or off.')
      const folder = await folderPath(b.directory as string | undefined, deps)
      const held = await heldBack(folder)
      if (held.waiting.includes(name) || held.rejected.includes(name)) throw new McpRefused(409, 'permit_needed', 'Approve this one first: it isn’t running to switch off or on.')
      await toggleServer(folder, held.waiting, name, b.isOn)
      return { success: true, handle: name, isOn: b.isOn }
    },
    [`POST ${MCP}/relink`]: async (b) => {
      const name = liveName(b)
      const folder = await folderPath(b.directory as string | undefined, deps)
      const held = await heldBack(folder)
      if (held.waiting.includes(name) || held.rejected.includes(name)) throw new McpRefused(409, 'permit_needed', 'Approve this one first.')
      const server = await reconnectServer(folder, held.waiting, name)
      return { success: true, connector: server ? liveWire(server) : null }
    },
    [`POST ${MCP}/trust`]: async (b) => setApproval(b, await folderPath(b.directory as string | undefined, deps)),
    [`POST ${MCP}/forget-trust`]: async (b) => resetChoices(await folderPath(b.directory as string | undefined, deps)),
    [`POST ${MCP}/signin`]: async (b) => loginStart(liveName(b), await folderPath(b.directory as string | undefined, deps)),
    [`POST ${MCP}/signin/complete`]: (b) => loginFinish(b),
    [`POST ${MCP}/signin/abandon`]: async (b) => loginCancel(b),
    [`POST ${MCP}/signout`]: async (b) => logout(liveName(b), await folderPath(b.directory as string | undefined, deps)),
  }
  const route = routes[`${m} ${path}`]
  if (!route) return false
  const b = await deps.body()
  if (!isTable(b)) throw new McpRefused(400, 'malformed_request', 'Send what to change.')
  const agent = engineOf(typeof b.engine === 'string' ? b.engine : null)
  const out = agent === 'codex' ? await codexRoute(path, m, b) : await route(b)
  forgetLive()
  forgetTools()
  deps.changed(agent)
  json(res, 200, out)
  return true
}

/** The same routes for Codex: one scope, no folders, no approvals. */
async function codexRoute(path: string, m: string, b: Record<string, unknown>): Promise<unknown> {
  switch (`${m} ${path}`) {
    case `POST ${MCP}`:
      return codexAdd(b)
    case `PUT ${MCP}`:
      return codexEdit(b)
    case `POST ${MCP}/drop`:
      return codexRemove(b)
    case `POST ${MCP}/revert`:
      return codexUndo(b)
    case `POST ${MCP}/switch-on-off`:
      if (typeof b.isOn !== 'boolean') throw new McpRefused(400, 'malformed_request', 'Say on or off.')
      return codexToggle(liveName(b), b.isOn)
    case `POST ${MCP}/relink`:
      return codexReconnect(liveName(b))
    case `POST ${MCP}/signin`:
      return codexLogin(liveName(b))
    case `POST ${MCP}/signin/complete`:
      return loginFinish(b)
    case `POST ${MCP}/signin/abandon`:
      return loginCancel(b)
    case `POST ${MCP}/signout`:
      return codexLogout(liveName(b))
    default:
      throw new McpRefused(409, 'not_for_codex', 'Codex has no such thing: its servers have no approvals, and no folders.')
  }
}

const liveName = (b: Record<string, unknown>) => {
  if (typeof b.handle !== 'string' || !LIVE_NAME.test(b.handle)) throw new McpRefused(400, 'handle_wrong', 'That isn’t a server’s name.')
  return b.handle
}
const folderOf = async (b: Record<string, unknown>, deps: McpDeps) => (b.reach === 'user' ? null : folderPath(typeof b.directory === 'string' ? b.directory : null, deps))

