// A folder Claude Code hasn't trusted (docs/PROTOCOL.md, "A folder Claude Code hasn't trusted"): the reading and the
// answering are trust/; this file gives it the daemon's terminals, Claude Code's own file and the folders it refuses.
import { existsSync, realpathSync } from 'node:fs'
import { locateClaude, log } from './util.ts'
import { MACHINE } from './platform.ts'
import { quietChat } from './hub.ts'
import { endTtyAndWait, ensureTty, pushKeys, ttyAlive, ttyScreen } from './terms.ts'
import { boxLines, newTermId, sessionEnv, spawnHolder } from './term-link.ts'
import { isSecretPlace, tooWide } from './files.ts'
import { folderTrusted, ownApiKeyHelper, readClaudeConfig } from './mcp-view.ts'
import { isTable, own } from './agent-settings.ts'
import { PROBE_VARS } from './usage/probe/probe.ts'
import { openFolderTrust, type FolderTrust, type TrustHost } from './trust/trust.ts'

export { TRUST_WORDS, readTrustScreen, repositoryAbove } from './trust/trust.ts'

function real(folder: string): string {
  try {
    return realpathSync(folder)
  } catch {
    return folder
  }
}

async function projectsTable(): Promise<Record<string, unknown> | null> {
  const { root } = await readClaudeConfig()
  return root
}

const host: TrustHost = {
  findClaude: () => locateClaude(),
  refusedWhy: (folder) => {
    const r = real(folder)
    if (tooWide(r)) return 'it’s the home folder or holds it, or it holds Claude Code’s or Hypernova’s own files.'
    if (isSecretPlace(r)) return 'it holds keys or passwords.'
    return null
  },
  trustedHere: async (folder) => {
    const projects = own((await projectsTable()) ?? {}, 'projects')
    const entry = isTable(projects) ? own(projects, folder) : undefined
    return isTable(entry) && own(entry, 'hasTrustDialogAccepted') === true
  },
  trusted: async (folder) => folderTrusted(await projectsTable(), folder),
  exists: (path) => existsSync(path),
  // Every hook off, no MCP server, and the user's own API key helper or none: nothing of the folder's own runs while it asks.
  guardFlags: () => ['--settings', JSON.stringify({ disableAllHooks: true, apiKeyHelper: ownApiKeyHelper() ?? '' }), '--strict-mcp-config'],
  env: () => ({ ...PROBE_VARS }),
  machine: MACHINE,
  newTerminalId: () => newTermId(),
  startTerminal: (o) =>
    spawnHolder({
      id: o.id,
      cwd: o.cwd,
      file: o.file,
      args: o.args,
      env: sessionEnv(process.env, o.id, o.extraEnv),
      cols: o.cols,
      rows: o.rows,
      origin: 'hypernova',
      sessionId: null,
      terminal: { app: null },
      waitForTty: false,
      autoTrust: false,
    }),
  linkTerminal: (id) => ensureTty(id),
  terminalScreen: (id) => ttyScreen(id),
  terminalAlive: (id, pid) => ttyAlive(id, pid),
  pressKeys: (id, keys) => void pushKeys(id, keys),
  endTerminal: (id) => endTtyAndWait(id),
  killProcess: (pid) => {
    try {
      process.kill(pid, 'SIGTERM')
    } catch {}
  },
  inputBox: (lines) => boxLines(lines),
  quiet: (id, on) => quietChat(id, on),
  log,
}

/** Tests: the daemon's own parts. */
export const trustHost: TrustHost = host

const piece: FolderTrust = openFolderTrust(host)

/**
 * The refusal for a `claude --bg` in [cwd] that printed [output], when it says the folder isn't trusted; else null.
 * Its `directory` is [cwd] as the start named it, for the client to send back; the checks read the real path, as
 * Claude Code works in it.
 */
export const untrustedStart = (output: string, cwd: string) => piece.refusalOf(output, real(cwd), cwd)
/** Trusts [folder] as the person's Yes to Claude Code's question would (POST /api/chats with `trustWorkspace`). */
export const trustWorkspace = (folder: string): Promise<void> => piece.trust(real(folder))
