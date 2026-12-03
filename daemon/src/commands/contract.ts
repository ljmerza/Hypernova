// Types only: the "/" list's contract with the rest of the daemon and with phones.

import type { Query, SDKControlInitializeResponse } from '@anthropic-ai/claude-agent-sdk'
import type { AgentSdk } from '../sdk.ts'

/** One entry of the "/" list, as phones receive it (GET /api/shortcuts). Field names are the wire's. */
export type Shortcut = {
  /** The command's name, without the "/". */
  handle: string
  /** Its description, trimmed. */
  about: string
  /** Its argument hint, trimmed. */
  argHint: string
  /** Its aliases. */
  otherNames: string[]
  /** One of Claude Code's own. */
  stock: boolean
  /** One of Claude Code's own that opens a screen of its own in the terminal. */
  inTty: boolean
  /** Only on a skill that an MCP server offers (Change 3), or on a prompt of an MCP server when exactly one
   *  connected server matches its name (Change 4): that server's own name, exactly as the server list gives
   *  it (not the prefix Claude Code writes into the command's name). On every other command the key is absent. */
  connector?: string
  /** Only on a command that has `connector` because it is an MCP server's prompt (Change 4): the prompt's own
   *  name, the part of the command's name after `<server>:` (in `<server>:<prompt> (MCP)`, without the
   *  ` (MCP)`) or after `mcp__<prefix>__`. Absent as a key on every other command, skills included. */
  connectorPrompt?: string
}

export type CommandListHost = {
  /** Claude Code's program path, or null when it isn't installed. */
  findClaude(): string | null
  /** The word for this machine in "Claude Code isn’t installed on this …." ("server", "Mac"). */
  machine: string
  /** The SDK. Rejects with the loader's SdkMissingError while it isn't there. */
  loadSdk(): Promise<Pick<AgentSdk, 'query'>>
  /** The extra command-line flags for a process that isn't a person's session in [folder] (its hooks
   *  off, and no project MCP server nobody has approved). The list passes them on untouched. */
  guardArgs(folder: string): Promise<Record<string, string | null>>
  /** The environment for the process (the daemon's own, with the default provider's settings). */
  processEnv(): Record<string, string>
  /** Waits up to [ms] for MCP servers still connecting in [q], and answers their status list. */
  serversSettled(q: Query, ms: number): Promise<unknown[]>
  /** The account's plan, as the process's account answer names it. */
  notePlan(subscriptionType: unknown): void
  /** The daemon's everyday log: one line made of the parts. */
  log(...parts: unknown[]): void
  /** The clock for the cache (default Date.now). */
  now?(): number
}

export type CommandList = {
  listCommands(folder: string): Promise<Shortcut[]>
  refreshCommands(folder: string): Promise<Shortcut[]>
  onClaudeInit(listener: (init: SDKControlInitializeResponse) => void): void
}

/** The refusals the list rejects with: an Error carrying the HTTP status a phone receives. */
export type StatusError = Error & { status: number }
