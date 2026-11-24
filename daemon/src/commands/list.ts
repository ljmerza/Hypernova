// The "/" list: the slash commands and skills Claude Code offers in a folder, asked of a quiet process
// (one that is never sent a prompt and is always ended) and cached per folder.

import type { Options, Query, SDKControlInitializeResponse, SlashCommand } from '@anthropic-ai/claude-agent-sdk'
import { withQuietProcess } from '../sdk-query.ts'
import type { Command, CommandList, CommandListHost, StatusError } from './contract.ts'
import { isHiddenCommand, isTerminalCommand } from './words.ts'

export type { Command, CommandList, CommandListHost, StatusError } from './contract.ts'

/** The most a whole ask may take. */
const ASK_LIMIT_MS = 20_000
/** How long an ask waits for MCP servers still connecting before asking for their prompts. */
const SERVERS_WAIT_MS = 3_000
/** How long an ask waits for the account answer (the plan). */
const ACCOUNT_WAIT_MS = 3_000
/** A cached list younger than this is answered without asking. */
const FRESH_MS = 5 * 60_000

const ASK_FAILED = 'Couldn’t get the commands from Claude Code. Try again in a moment.'

function statusError(message: string, status: number, cause?: unknown): StatusError {
  const error = (cause === undefined ? new Error(message) : new Error(message, { cause })) as StatusError
  error.status = status
  return error
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}

const trimmed = (value: unknown): string => (typeof value === 'string' ? value.trim() : '')

/** Descriptions Claude Code gives commands that are gone or going. */
const RETIRED = /^(?:\((?:removed|deprecated)\)|renamed\s+to\b)/i

/** Rules 7 and 8: one entry of Claude Code's answer as a phone receives it, or null when left out. */
function toCommand(entry: unknown): Command | null {
  if (!isRecord(entry) || typeof entry.name !== 'string') return null
  const name = entry.name
  const builtin = entry.builtin === true
  const description = trimmed(entry.description)
  if (name.startsWith('__')) return null
  if (builtin && isHiddenCommand(name)) return null
  if (RETIRED.test(description)) return null
  return {
    handle: name,
    about: description,
    argHint: trimmed(entry.argumentHint),
    otherNames: Array.isArray(entry.aliases) ? [...(entry.aliases as string[])] : [],
    stock: builtin,
    inTty: builtin && isTerminalCommand(name),
  }
}

/** Waits for `promise` at most `ms`; undefined when it didn't answer in time. Clears its own timer. */
async function within<T>(promise: Promise<T>, ms: number): Promise<T | undefined> {
  let timer: ReturnType<typeof setTimeout> | undefined
  const timeout = new Promise<undefined>((resolve) => {
    timer = setTimeout(() => resolve(undefined), ms)
  })
  try {
    return await Promise.race([promise, timeout])
  } finally {
    clearTimeout(timer)
  }
}

export function openCommandList(host: CommandListHost): CommandList {
  const cache = new Map<string, { list: Command[]; at: number }>()
  const asks = new Map<string, Promise<Command[]>>()
  const listeners: Array<(init: SDKControlInitializeResponse) => void> = []
  const now = (): number => (host.now ? host.now() : Date.now())

  /** Rule 5: every listener hears the answer, in order; one that throws (or rejects) is ignored. */
  function tellListeners(init: SDKControlInitializeResponse): void {
    for (const listener of [...listeners]) {
      try {
        const result: unknown = listener(init)
        if (isRecord(result) && typeof result.then === 'function') {
          Promise.resolve(result).catch(() => {})
        }
      } catch {
        // Ignored: the others still hear it and the ask goes on.
      }
    }
  }

  /** Rule 6: MCP prompts come once the servers settle; any failure leaves the list as it was. */
  async function withMcpPrompts(q: Query, entries: SlashCommand[]): Promise<SlashCommand[]> {
    try {
      const servers = await host.serversSettled(q, SERVERS_WAIT_MS)
      if (!Array.isArray(servers) || servers.length === 0) return entries
      const more = await q.supportedCommands()
      if (!Array.isArray(more)) return entries
      const names = new Set(entries.map((entry) => (isRecord(entry) ? entry.name : undefined)))
      const added: SlashCommand[] = []
      for (const entry of more) {
        if (!isRecord(entry) || names.has(entry.name)) continue
        names.add(entry.name)
        added.push(entry)
      }
      return [...entries, ...added]
    } catch {
      return entries
    }
  }

  /** Rule 10: the plan, from the account answer, if it comes within 3 s. Never fails the ask. */
  async function notePlan(q: Query): Promise<void> {
    try {
      const info = await within(Promise.resolve().then(() => q.accountInfo()), ACCOUNT_WAIT_MS)
      if (!isRecord(info)) return
      if (info.apiProvider === undefined || info.apiProvider === null || info.apiProvider === 'firstParty') {
        host.notePlan(info.subscriptionType)
      }
    } catch {
      // A failure here changes nothing: the list is still the answer.
    }
  }

  async function ask(folder: string): Promise<Command[]> {
    // Rule 1: no Claude Code, nothing else happens.
    const program = host.findClaude()
    if (program === null || program === undefined) {
      throw statusError(`Claude Code isn’t installed on this ${host.machine}.`, 409)
    }
    // Rule 2: rejections pass through untouched (a missing SDK is 409 agent_kit_absent); nothing started.
    const sdk = await host.loadSdk()
    const extraArgs = await host.guardArgs(folder)

    // Rule 3: exactly these options.
    const options: Options = {
      cwd: folder,
      settingSources: ['user', 'project', 'local'],
      extraArgs,
      persistSession: false,
      env: host.processEnv(),
      pathToClaudeCodeExecutable: program,
    }

    let finished: Command[] | null = null
    try {
      return await withQuietProcess(
        options,
        ASK_LIMIT_MS,
        async (q, init) => {
          tellListeners(init)
          const first = Array.isArray(init?.commands) ? [...init.commands] : []
          const entries = await withMcpPrompts(q, first)
          const list: Command[] = []
          for (const entry of entries) {
            const command = toCommand(entry)
            if (command !== null) list.push(command)
          }
          // Rule 9: cache, then the plan, then answer.
          cache.set(folder, { list, at: now() })
          finished = list
          await notePlan(q)
          return list
        },
        () => Promise.resolve(sdk),
      )
    } catch (error) {
      // The list was made and cached before something late failed (only the time limit can): it is
      // still the answer, as rule 10 says of the plan step.
      if (finished !== null) return finished
      host.log('listing commands failed in', folder, error)
      throw statusError(ASK_FAILED, 502, error)
    }
  }

  function refreshCommands(folder: string): Promise<Command[]> {
    const running = asks.get(folder)
    if (running) return running
    const asking = ask(folder)
    asks.set(folder, asking)
    const forget = () => {
      if (asks.get(folder) === asking) asks.delete(folder)
    }
    asking.then(forget, forget)
    return asking
  }

  async function listCommands(folder: string): Promise<Command[]> {
    const cached = cache.get(folder)
    if (cached === undefined) return refreshCommands(folder)
    if (now() - cached.at >= FRESH_MS) {
      // Stale: answer the older list at once and refresh in the background, swallowing a failure.
      refreshCommands(folder).catch(() => {})
    }
    return cached.list
  }

  function onClaudeInit(listener: (init: SDKControlInitializeResponse) => void): void {
    listeners.push(listener)
  }

  return { listCommands, refreshCommands, onClaudeInit }
}
