// What the keeper (keeper.ts), `hn` (hn.ts) and wire.ts ask of the daemon: its folders, its small
// file helpers, and how to reach Codex. Keeper and hn are processes of their own, so they can't be
// handed these at start-up: they import this file.
import { CLAUDE_DIR, LOGS, SUPPORT, findClaude, readJson, rollLog, writeJson } from '../util.ts'
import { ON_MAC } from '../platform.ts'
import { isHiddenCwd } from '../term/hidden.ts'
import { CODEX_STATE, codexLaunch } from '../codex/launch.ts'
import { unixWebSocket } from '../codex/rpc.ts'

export const supportDir: string = SUPPORT
export const logDir: string = LOGS
export const agentConfigDir: string = CLAUDE_DIR
export const isMacHost: boolean = ON_MAC
export const readJsonFile: <T>(path: string, fallback: T) => T = readJson
export const writeJsonFile: (path: string, value: unknown) => void = writeJson
export const rotateLog: (path: string) => void = rollLog
export const findAgentBinary: () => string | null = () => findClaude() ?? null
export const isHiddenFolder: (cwd: string) => boolean = isHiddenCwd
export const codexStartInfo = (args: string[]): { resume: string | null } | null => {
  const launch = codexLaunch(args)
  return launch ? { resume: launch.resume ?? null } : null
}
export const codexStateFile: string = CODEX_STATE
export const connectCodexSocket = (path: string) => unixWebSocket(path)
