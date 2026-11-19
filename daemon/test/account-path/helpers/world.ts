// A throwaway world for one test file: the environment SPEC.md asks for, set before any product module is
// imported, and its removal at the end. Imports nothing of the product (only the e2e helper, which reads
// nothing at import).
import { chmodSync, copyFileSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { clearAgentEnv, scratchDir, sleep, throwawayEnv, usePorts } from '../../helpers/e2e.ts'

export type World = {
  /** The scratch folder everything lives in. */
  scratch: string
  /** Claude Code's own folder (CLAUDE_CONFIG_DIR). */
  configDir: string
  /** The stand-in Claude Code's state folder (FAKE_CLAUDE_STATE). */
  stateDir: string
  /** The copy of the stand-in Claude Code (CLAUDE_BIN). */
  claudeBin: string
}

/**
 * Sets the environment, in SPEC.md's order: clearAgentEnv, a scratch folder, free ports, then throwawayEnv
 * with CLAUDE_CONFIG_DIR, FAKE_CLAUDE_STATE and CLAUDE_BIN inside the scratch folder. [fakeClaude] is the path
 * of fixtures/fake-claude.sh, as the calling test file finds it. Call it before any `await import` of the product.
 */
export async function makeWorld(prefix: string, fakeClaude: string): Promise<World> {
  clearAgentEnv()
  const scratch = scratchDir(prefix)
  await usePorts()

  const configDir = join(scratch, 'claude-config')
  const stateDir = join(scratch, 'fake-claude-state')
  const binDir = join(scratch, 'bin')
  mkdirSync(configDir, { recursive: true })
  mkdirSync(stateDir, { recursive: true })
  writeFileSync(join(stateDir, 'signed-in'), '')
  mkdirSync(binDir, { recursive: true })
  const claudeBin = join(binDir, 'fake-claude.sh')
  copyFileSync(fakeClaude, claudeBin)
  chmodSync(claudeBin, 0o755)

  throwawayEnv(scratch, {
    CLAUDE_CONFIG_DIR: configDir,
    FAKE_CLAUDE_STATE: stateDir,
    CLAUDE_BIN: claudeBin,
  })
  for (const name of ['HOME', 'ZDOTDIR', 'TMPDIR'] as const) {
    const dir = process.env[name]
    if (!dir || !dir.startsWith(scratch)) throw new Error(`${name} isn't inside the scratch folder: ${dir}`)
    mkdirSync(dir, { recursive: true })
  }
  return { scratch, configDir, stateDir, claudeBin }
}

/** The end of a test file: the account's cancelLogin, about 300 ms, then the scratch folder removed. */
export async function endWorld(world: World, cancelLogin: () => void): Promise<void> {
  try {
    cancelLogin()
  } finally {
    await sleep(300)
    rmSync(world.scratch, { recursive: true, force: true })
  }
}

/** A plain view of a value the stand-ins type as `unknown` (an event, a record, a blocker, a note, a provider). */
export const view = (x: unknown): Record<string, any> => x as Record<string, any>

/** The value's fields without `ts` (to compare a whole event, setting its time aside). */
export function withoutTs(x: unknown): Record<string, any> {
  const { ts: _ts, ...rest } = view(x)
  return rest
}
