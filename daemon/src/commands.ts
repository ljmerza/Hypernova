// Modified by Leonardo Merza, 2026. See NOTICE.
// The "/" list and the command words (docs/PROTOCOL.md, GET /v1/commands). The piece is in
// commands/; this file hands it the daemon's parts and keeps the names other modules import.
import { findClaude, log } from './util.ts'
import { getProvider, providerEnv } from './store.ts'
import { childEnv } from './runner.ts'
import { notePlan } from './account.ts'
import { claudeSdk } from './sdk.ts'
import { guardArgs, settled } from './mcp-probe.ts'
import { MACHINE } from './platform.ts'
import { openCommandList } from './commands/list.ts'
import type { SDKControlInitializeResponse } from '@anthropic-ai/claude-agent-sdk'
import type { Command } from './commands/contract.ts'

export type { Command } from './commands/contract.ts'
export { isBuiltinCommand, isImmediateCommand, splitCommand, waitsInQueue } from './commands/words.ts'

const piece = openCommandList({
  findClaude: () => findClaude(),
  machine: MACHINE,
  loadSdk: () => claudeSdk(),
  guardArgs: (folder) => guardArgs(folder),
  processEnv: () => childEnv(providerEnv(getProvider(null))) as Record<string, string>,
  serversSettled: (q, ms) => settled(q, ms),
  notePlan: (plan) => notePlan(plan),
  log: (...parts) => log(...parts),
})

export function listCommands(folder: string): Promise<Command[]> {
  return piece.listCommands(folder)
}

export function refreshCommands(folder: string): Promise<Command[]> {
  return piece.refreshCommands(folder)
}

export function onClaudeInit(listener: (init: SDKControlInitializeResponse) => void): void {
  piece.onClaudeInit(listener)
}
