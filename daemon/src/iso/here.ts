// Isolated sessions need Docker and Linux's own isolation (docs/PROTOCOL.md, "Isolated sessions"), so they run on a
// Linux server only. On a Mac every route and command for them says so, as a Mac-only feature does on Linux: 501
// `feature_missing` with `capability: "isolated"`, never a half-made container.
import { THIS_OS, type OsKind } from '../platform.ts'
import { Refusal } from '../http/kit.ts'

export const ISOLATED_WHY_NOT = 'Isolated sessions need Docker on a Linux server. This server is a Mac.'

/** Whether isolated sessions can run on [os]. */
export const isolatedHere = (os: OsKind = THIS_OS): boolean => os === 'linux'

/** Throws the refusal where isolated sessions can't run; nothing where they can. */
export function refuseIsolatedHere(os: OsKind = THIS_OS): void {
  if (!isolatedHere(os)) throw new Refusal(501, 'feature_missing', ISOLATED_WHY_NOT, { capability: 'isolated' })
}
