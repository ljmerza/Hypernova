// What the keeper (keeper.ts), `hn` (hn.ts) and wire.ts ask of the daemon: its folders, its small
// file helpers, and how to reach Codex. Keeper and hn are processes of their own, so they can't be
// handed these at start-up: they import this file.
import { CLAUDE_DIR, JOURNAL_DIR, STATE_DIR, locateClaude, loadJson, cycleLog, storeJson } from '../util.ts'
import { ON_COMPUTER } from '../platform.ts'
import { concealedCwd } from '../term/hidden.ts'
import { join } from 'node:path'
import { terminalStart } from '../codex/commandline.ts'
import { connectToSocket } from '../codex/appserver.ts'

export const supportDir: string = STATE_DIR
export const logDir: string = JOURNAL_DIR
export const agentConfigDir: string = CLAUDE_DIR
export const isMacHost: boolean = ON_COMPUTER
export const readJsonFile: <T>(path: string, fallback: T) => T = loadJson
export const writeJsonFile: (path: string, value: unknown) => void = storeJson
export const rotateLog: (path: string) => void = cycleLog
export const findAgentBinary: () => string | null = () => locateClaude() ?? null
export const isHiddenFolder: (cwd: string) => boolean = concealedCwd
export const codexStartInfo = (args: string[]): { resume: string | null } | null => terminalStart(args)
export const codexStateFile: string = join(STATE_DIR, 'codex-state.json')
export const connectCodexSocket = (path: string) => connectToSocket(path)
/** `hn isolated <words>`: the `hypernova isolated` command with [words], on this terminal; its exit code. */
export async function isolatedCommand(words: string[]): Promise<number> {
  const { runIsolated } = await import('../cli/isolated.ts')
  const { openMachine } = await import('../cli/core/index.ts')
  const { cliHost } = await import('../cli/host.ts')
  return runIsolated(openMachine(cliHost), words)
}
