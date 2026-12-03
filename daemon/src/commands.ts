// The "/" list and the command words (docs/PROTOCOL.md, GET /v1/commands). The piece is in
// commands/; this file hands it the daemon's parts and keeps the names other modules import.
import { locateClaude, log } from './util.ts'
import { getBackend, providerEnv } from './store.ts'
import { spawnEnv } from './runner.ts'
import { noteSubscription } from './account.ts'
import { loadSdk } from './sdk.ts'
import { guardArgs, settled } from './mcp-probe.ts'
import { MACHINE } from './platform.ts'
import { openCommandList } from './commands/list.ts'
import type { SDKControlInitializeResponse } from '@anthropic-ai/claude-agent-sdk'
import type { Shortcut } from './commands/contract.ts'

export type { Shortcut as Command } from './commands/contract.ts'
export { isBuiltinShortcut as isBuiltinCommand, isImmediateCommand, splitCommand, waitsInQueue } from './commands/words.ts'

const piece = openCommandList({
  findClaude: () => locateClaude(),
  machine: MACHINE,
  loadSdk: () => loadSdk(),
  guardArgs: (folder) => guardArgs(folder),
  processEnv: () => spawnEnv(providerEnv(getBackend(null))) as Record<string, string>,
  serversSettled: (q, ms) => settled(q, ms),
  notePlan: (plan) => noteSubscription(plan),
  log: (...parts) => log(...parts),
})

export function listShortcuts(folder: string): Promise<Shortcut[]> {
  return piece.listCommands(folder)
}

export function refreshShortcuts(folder: string): Promise<Shortcut[]> {
  return piece.refreshCommands(folder)
}

export function whenClaudeReady(listener: (init: SDKControlInitializeResponse) => void): void {
  piece.onClaudeInit(listener)
}
