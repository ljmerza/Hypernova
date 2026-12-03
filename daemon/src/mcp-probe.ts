// Asking Claude Code itself about its MCP servers: a process started in a folder, with no prompt and
// hooks off (as the "/" list asks, commands.ts), answers `mcpServerStatus()`, and takes `toggleMcpServer()`
// and `reconnectMcpServer()` through its own writer. No tokens, no session anywhere.
//
// A process under the SDK treats every project server as approved (2.1.316: `non_interactive`), and would
// start a `.mcp.json` nobody has said yes to. So what isn't approved is named in its flag settings as
// rejected: Claude Code won't start it, and the phone says it's waiting (guardArgs, for the "/" list too).
//
// Nothing here reaches a running session: each session holds its own connections, and this process's are its own.

import { dbgProc } from './debug-log.ts'
import type { Query } from '@anthropic-ai/claude-agent-sdk'
import { hideSecrets } from './normalize.ts'
import { spawnEnv } from './runner.ts'
import { loadSdk } from './sdk.ts'
import { withQuietProcess } from './sdk-query.ts'
import { getBackend, providerEnv } from './store.ts'
import { locateClaude, log } from './util.ts'
import { MACHINE } from './platform.ts'
import { realpath } from 'node:fs/promises'
import { isTable, own, repoRoot } from './agent-settings.ts'
import { McpRefused } from './mcp-edit.ts'
import { heldBack, maskText, ownApiKeyHelper, readClaudeConfig, setupOf, type ServerSetup } from './mcp-view.ts'

export type LiveStatus = 'connected' | 'failed' | 'needs-auth' | 'pending' | 'disabled' | 'waiting' | 'rejected'
export type LiveTool = { name: string; readOnly?: boolean; destructive?: boolean; openWorld?: boolean }
/** One server as a process in that folder sees it. [source]: where it came from, Claude Code's word (user, project, local, plugin, managed, claudeai…). */
export type LiveServer = { name: string; status: LiveStatus; source: string; serverName?: string; version?: string; error?: string; tools: LiveTool[]; setup?: ServerSetup }

/** A server's state as a phone reads it. */
export const STANDING: Record<LiveStatus, string> = { connected: 'linked', failed: 'broke', 'needs-auth': 'needs-auth', pending: 'awaiting', disabled: 'disabled', waiting: 'queued_up', rejected: 'turned_down' }
/** A tool's name and marks, in the wire's names. */
export const toolWire = (t: LiveTool) => ({ handle: t.name, ...(t.readOnly ? { sideEffectFree: true } : {}), ...(t.destructive ? { destructive: true } : {}), ...(t.openWorld ? { openWorld: true } : {}) })
/** A running server as a phone reads it (GET /api/engines/tool-servers/health, relink), key by key in the order it was made. */
export function liveWire(s: LiveServer): Record<string, unknown> {
  const out: Record<string, unknown> = {}
  for (const [k, v] of Object.entries(s)) {
    if (k === 'name') out.handle = v
    else if (k === 'status') out.standing = STANDING[v as LiveStatus]
    else if (k === 'source') out.comesFrom = v
    else if (k === 'version') out.release = v
    else if (k === 'error') out.trouble = v
    else if (k === 'tools') out.functions = (v as LiveTool[]).map(toolWire)
    else if (k === 'setup') out.connectInfo = v
    else out[k] = v
  }
  return out
}

/** The process's calls that are used here: a test's stand-in has these. */
export type ProbeQuery = Pick<Query, 'mcpServerStatus' | 'toggleMcpServer' | 'reconnectMcpServer'>
type Runner = <T>(cwd: string, waiting: readonly string[], work: (q: ProbeQuery) => Promise<T>) => Promise<T>

const PROBE_MS = 30_000
const QUIET_MS = 12_000
const POLL_MS = 250
const ERROR_MAX = 300
const LONGEST_NAME = 128

/** A name from Claude Code's own list may be `plugin:x:y` or `claude.ai Gmail`, so it's wider than a name a person adds. */
export const LIVE_NAME = /^[\p{L}\p{N}][\p{L}\p{N} _.:@/+-]{0,127}$/u

/**
 * The flags of any process that isn't a person's session, looked up as it starts: hooks off, and no project server that isn't approved.
 * Claude Code still reads a `.mcp.json` these names can't come from (through a link, or past the size read here: measured on 2.1.316),
 * so there it's told to read none: nothing but what's approved may start, and that costs this one process the others' names.
 *
 * A folder's `.claude/settings.json` or `settings.local.json` can also name an `apiKeyHelper`, a command such a process runs as it starts,
 * trusted or not (measured on 2.1.316). Flag settings beat both, so the helper named there is the user's own, or none: nobody chose the
 * folder's by opening a list. The user's still runs as it always did. It's on this process's command line while it lives.
 */
export async function guardArgs(cwd: string, also: readonly string[] = []): Promise<Record<string, string | null>> {
  const held = await heldBack(cwd)
  const names = [...new Set([...also, ...held.waiting, ...held.rejected])]
  return {
    settings: JSON.stringify({ disableAllHooks: true, apiKeyHelper: ownApiKeyHelper() ?? '', ...(names.length ? { disabledMcpjsonServers: names } : {}) }),
    ...(held.unread ? { 'strict-mcp-config': null } : {}),
  }
}

const realRunner: Runner = async (cwd, waiting, work) => {
  const claude = locateClaude()
  if (!claude) throw Object.assign(new Error(`Claude Code isn’t installed on this ${MACHINE}.`), { status: 409, code: 'claude_missing' })
  const sdk = await loadSdk()
  const started = dbgProc(claude, [], { via: 'sdk-probe' })
  try {
    const options = {
      cwd,
      settingSources: ['user', 'project', 'local'] as ('user' | 'project' | 'local')[],
      extraArgs: await guardArgs(cwd, waiting),
      persistSession: false,
      env: spawnEnv(providerEnv(getBackend(null))),
      pathToClaudeCodeExecutable: claude,
    }
    return await withQuietProcess(options, PROBE_MS, (q) => work(q), async () => sdk)
  } finally {
    started(0)
  }
}

let runner: Runner = realRunner
/** Tests put a stand-in here. */
export const useProbe = (r: Runner | null) => {
  runner = r ?? realRunner
  cache.clear()
}

const clip = (s: string, max: number) => (s.length > max ? `${s.slice(0, max - 1)}…` : s)

export function runningServer(raw: any): LiveServer | null {
  const name = typeof raw?.name === 'string' ? raw.name : ''
  if (!LIVE_NAME.test(name) || hideSecrets(name) !== name) return null
  const known: LiveStatus[] = ['connected', 'failed', 'needs-auth', 'pending', 'disabled']
  const status: LiveStatus = known.includes(raw.status) ? raw.status : 'failed'
  const tools: LiveTool[] = (Array.isArray(raw.tools) ? raw.tools : []).flatMap((t: any) => {
    const n = typeof t?.name === 'string' ? t.name : ''
    if (!n) return []
    const a = t.annotations ?? {}
    return [{ name: clip(hideSecrets(n), LONGEST_NAME), ...(a.readOnly ? { readOnly: true } : {}), ...(a.destructive ? { destructive: true } : {}), ...(a.openWorld ? { openWorld: true } : {}) }]
  })
  const source = typeof raw.source === 'string' ? raw.source : typeof raw.scope === 'string' ? raw.scope : 'unknown'
  const info = raw.serverInfo ?? {}
  return {
    name,
    status,
    source: clip(source, 32),
    ...(typeof info.name === 'string' ? { serverName: clip(hideSecrets(info.name), LONGEST_NAME) } : {}),
    ...(typeof info.version === 'string' ? { version: clip(hideSecrets(info.version), LONGEST_NAME) } : {}),
    // A connection's error can quote its URL or command.
    ...(typeof raw.error === 'string' && raw.error ? { error: clip(maskText(raw.error), ERROR_MAX) } : {}),
    tools,
    // Only for what the files here don't describe (a plugin's, an organization's): command, args and URL, masked. No env or headers come in this answer.
    ...(raw.config && !['user', 'project', 'local'].includes(source) ? { setup: setupOf(raw.config) } : {}),
  }
}

/** Waits out a server that's still connecting, for as long as a phone will. */
export async function settled(q: Pick<ProbeQuery, 'mcpServerStatus'>, ms: number = QUIET_MS): Promise<any[]> {
  const end = Date.now() + ms
  for (;;) {
    const s: any[] = await q.mcpServerStatus()
    if (!s.some((x) => x?.status === 'pending') || Date.now() >= end) return s
    await new Promise((r) => setTimeout(r, POLL_MS))
  }
}

const STALE_AFTER_MS = 20_000
const cache = new Map<string, { at: number; servers: LiveServer[]; waiting: string }>()
const inflight = new Map<string, Promise<LiveServer[]>>()

/**
 * What a process in [folder] sees: every server, from wherever. [waiting] and [rejected]: the folder's project
 * servers not to start, listed by their state. Kept a moment per folder, since each ask starts them all.
 */
export async function liveServers(folder: string, waiting: readonly string[], rejected: readonly string[], fresh = false): Promise<LiveServer[]> {
  const key = [...waiting].sort().join('\0')
  const hit = cache.get(folder)
  if (!fresh && hit && hit.waiting === key && Date.now() - hit.at < STALE_AFTER_MS) return withHeld(hit.servers, waiting, rejected)
  const asking =
    inflight.get(folder) ??
    runner(folder, waiting, async (q) => (await settled(q)).flatMap((raw) => runningServer(raw) ?? []))
      .then((servers) => {
        cache.set(folder, { at: Date.now(), servers, waiting: key })
        return servers
      })
      .finally(() => inflight.delete(folder))
  inflight.set(folder, asking)
  return withHeld(await asking, waiting, rejected)
}

/** The servers not started, with their reason: Claude Code's list doesn't have them. */
function withHeld(servers: LiveServer[], waiting: readonly string[], rejected: readonly string[]): LiveServer[] {
  const held = new Set([...waiting, ...rejected])
  const out = servers.filter((s) => !held.has(s.name))
  for (const name of waiting) out.push({ name, status: 'waiting', source: 'project', tools: [] })
  for (const name of rejected) out.push({ name, status: 'rejected', source: 'project', tools: [] })
  return out
}

/** Any other question for a process in [folder], under the same care. */
export const askProcess = <T>(folder: string, waiting: readonly string[], work: (q: ProbeQuery) => Promise<T>) => runner(folder, waiting, work)

/** Whether to read them again next time: something changed that a process would see. */
export const forgetLive = (folder?: string) => (folder ? cache.delete(folder) : cache.clear())

/** How long a process stays up for its write to reach the file, and how many processes get to try. */
let SAVE_WAIT_MS = 8000
/** Tests needn't wait out the bound. */
export const useSaveWait = (ms: number) => {
  SAVE_WAIT_MS = ms
}
const SAVE_POLL_MS = 50
const SAVE_TRIES = 2

/** The lists Claude Code keeps for a folder, under the key it files that folder by (2.1.316's `projectPathForConfig`: the repository's root, else the folder itself). */
async function toggleLists(folder: string): Promise<{ disabled: unknown[]; enabled: unknown[] }> {
  const real = await realpath(folder).catch(() => folder)
  const key = (await repoRoot(real).catch(() => null)) ?? real
  const { root } = await readClaudeConfig()
  const projects = root ? own(root, 'projects') : undefined
  const entry = isTable(projects) ? own(projects, key) : undefined
  const list = (k: string) => {
    const l = isTable(entry) ? own(entry, k) : undefined
    return Array.isArray(l) ? l : []
  }
  return { disabled: list('disabledMcpServers'), enabled: list('enabledMcpServers') }
}

/**
 * Switch [name] on or off for [folder], through Claude Code's own writer: `disabledMcpServers` of that project's entry, or
 * `enabledMcpServers` for its few built-in servers that start off. Answers only once the file says so.
 *
 * `toggleMcpServer()` resolves before that write happens (2.1.316 starts it and doesn't wait: measured, 12 of 30 under load
 * weren't in the file yet when it resolved, each there within 400 ms). So the process stays up until the file agrees, and if
 * it never does, a new process tries once. A process's in-memory copy already has the change, so asking the same one again writes nothing.
 */
export async function toggleServer(folder: string, waiting: readonly string[], name: string, enabled: boolean, waitMs = 8000): Promise<void> {
  const holds = async (hadEnabled: boolean) => {
    const now = await toggleLists(folder)
    if (enabled) return now.enabled.includes(name) || !now.disabled.includes(name)
    return now.disabled.includes(name) || (hadEnabled && !now.enabled.includes(name))
  }
  for (let attempt = 1; attempt <= SAVE_TRIES; attempt++) {
    const hadEnabled = (await toggleLists(folder)).enabled.includes(name)
    const saved = await runner(folder, waiting, async (q) => {
      await settled(q, 3000)
      // A busy machine can answer this before the new process has taken the server in, so a server
      // it doesn't know yet gets a few more tries; one that's really gone still fails after them.
      const until = Date.now() + waitMs
      for (;;) {
        try {
          await q.toggleMcpServer(name, enabled)
          break
        } catch (e) {
          if (!/server not found/i.test(String((e as Error)?.message ?? e)) || Date.now() >= until) throw e
          await new Promise((r) => setTimeout(r, 250))
        }
      }
      const end = Date.now() + SAVE_WAIT_MS
      for (;;) {
        if (await holds(hadEnabled)) return true
        if (Date.now() >= end) return false
        await new Promise((r) => setTimeout(r, SAVE_POLL_MS))
      }
    })
    cache.delete(folder)
    if (saved) return
    log(`mcp toggle: ${name} wasn't in the file after try ${attempt}`)
  }
  throw new McpRefused(502, 'not_saved', `Claude Code didn’t save that, so ${name} is still ${enabled ? 'off' : 'on'} here. Try again.`)
}

/** A fresh connection to [name] from a new process: whether it works now, and its state. Running sessions keep their own. */
export async function reconnectServer(folder: string, waiting: readonly string[], name: string): Promise<LiveServer | null> {
  const r = await runner(folder, waiting, async (q) => {
    await settled(q)
    try {
      await q.reconnectMcpServer(name)
    } catch (e) {
      log('mcp reconnect: did not connect', name)
      void e
    }
    return (await settled(q)).flatMap((raw) => runningServer(raw) ?? [])
  })
  cache.delete(folder)
  return r.find((s) => s.name === name) ?? null
}
