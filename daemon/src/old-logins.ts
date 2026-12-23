// Versions 1.12 to 2.0.1 kept copies of Claude Code's and Codex's sign-ins (saved accounts). Nebrio keeps none: Anthropic's terms for
// Claude Code say that a program of somebody else's may not store them. What an earlier version left is removed at the start, unread. The
// sign-in in use is the agent's own file and stays; another account is signed in to again with the agent itself.
import { lstatSync, rmSync } from 'node:fs'

/** Removes [dir], the folder of the copies, and says whether there was one. A link there goes, not what it leads to. */
export function dropKeptLogins(dir: string, log: (...parts: unknown[]) => void): boolean {
  try {
    lstatSync(dir)
  } catch {
    return false
  }
  try {
    rmSync(dir, { recursive: true, force: true })
    log('accounts: the copies of sign-ins an earlier version kept are removed')
    return true
  } catch (e) {
    log('accounts: the copies of sign-ins an earlier version kept could not be removed', (e as NodeJS.ErrnoException).code ?? '')
    return false
  }
}
