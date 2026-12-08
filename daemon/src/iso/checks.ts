// An isolated session's end checks for the apps (docs/PROTOCOL.md, "Isolated sessions", "The end check"): what the
// check moved, put back, stripped and found, as the wire names it (GET /api/chats/{chat}/isolated-checks), Restore of a
// quarantined file once the owner confirms (POST …/{check}/restore {directory, location, sure}), and the one notice
// an end check that found anything raises. The server's own quarantine folders never leave it.
import type { Exchange, Route } from '../http/kit.ts'
import { Refusal, answer } from '../http/kit.ts'
import { loadJson, storeJson } from '../util.ts'
import { CHECKS_FILE } from './paths.ts'
import { restoreQuarantined, type FolderResult } from './endcheck.ts'

export type CheckFolder = FolderResult & { quarantine: string; restoredTimes?: Record<string, number> }
export type CheckRecord = { ref: string; sessionIds: string[]; endedTime: number; why: string; folders: CheckFolder[] }

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const REF = /^[A-Za-z0-9_-]{1,64}$/
const KEPT = 500

export function endChecks(): CheckRecord[] {
  const v = loadJson<CheckRecord[]>(CHECKS_FILE, [])
  return Array.isArray(v) ? v : []
}

export function addEndCheck(rec: CheckRecord): void {
  storeJson(CHECKS_FILE, [...endChecks(), rec].slice(-KEPT))
}

/** The wire's word for why a session ended: `closed` for an ordinary end, the server's code otherwise. */
const causeOf = (why: string): string => (why === 'ended' ? 'closed' : why)

const edits = (list: { path: string; what: string }[] | undefined) => (list ?? []).map((c) => ({ location: c.path, edit: c.what }))

/** One end check as the wire has it. */
export function wireCheck(c: CheckRecord): Record<string, unknown> {
  return {
    ref: c.ref,
    endedTime: c.endedTime,
    cause: causeOf(c.why),
    directories: c.folders.map((f) => ({
      location: f.path,
      quarantined: f.quarantined.map((q) => ({ location: q.path, edit: q.what, restoredTime: f.restoredTimes?.[q.path] ?? null })),
      putBack: f.restored,
      stripped: f.stripped,
      outsideLinks: f.outsideLinks,
      specials: f.specials,
      watchedChanges: edits(f.watchedChanges),
      claudeMdChanges: edits(f.claudeMdChanges),
      isCut: f.cut,
    })),
  }
}

/** Session [id]'s end checks, oldest first. */
export function checksFor(id: string): Record<string, unknown>[] {
  return endChecks().filter((c) => c.sessionIds.includes(id)).map(wireCheck)
}

/** How much an end check found that the owner should hear of; 0 for nothing. */
export function foundIn(folders: CheckFolder[]): number {
  return folders.reduce((n, f) => n + f.quarantined.length + f.stripped.length + f.outsideLinks.length + f.specials.length + f.watchedChanges.length +
    (f.claudeMdChanges?.length ?? 0), 0)
}

/** The notice's words for an end check that found anything. */
export function noticeWords(folders: CheckFolder[], heading: string | null): string {
  const n = (k: (f: CheckFolder) => number) => folders.reduce((s, f) => s + k(f), 0)
  const parts: string[] = []
  const q = n((f) => f.quarantined.length)
  if (q > 0) parts.push(`${q} file${q === 1 ? '' : 's'} that could run code set aside`)
  const s = n((f) => f.stripped.length)
  if (s > 0) parts.push(`setuid bits taken off ${s} file${s === 1 ? '' : 's'}`)
  const c = n((f) => f.claudeMdChanges?.length ?? 0)
  if (c > 0) parts.push(`${c} CLAUDE.md change${c === 1 ? '' : 's'}`)
  const o = n((f) => f.outsideLinks.length + f.specials.length + f.watchedChanges.length)
  if (o > 0) parts.push(`${o} other thing${o === 1 ? '' : 's'} to look at`)
  const what = heading ? `“${heading.slice(0, 60)}”` : 'An isolated session'
  return `${what} ended: ${parts.join(', ')}. Open the session to see them and restore what you want back.`
}

function refused(why: string): never {
  throw new Refusal(409, 'restore_refused', why)
}

/**
 * Puts one quarantined file of check [ref] (of session [id]) back into [directory]; the owner's confirm first. False
 * when the check isn't there for that session.
 */
export function restoreFor(id: string, ref: string, b: Record<string, unknown>, running: (id: string) => boolean): CheckRecord[] | null {
  const all = endChecks()
  const c = all.find((x) => x.ref === ref && x.sessionIds.includes(id))
  if (!c) return null
  if (running(id)) throw new Refusal(409, 'isolated_running', 'The session is running again. Restore once it has ended.')
  const f = c.folders.find((x) => x.path === b.directory)
  if (!f) refused('That folder wasn’t checked at this session’s end.')
  const rel = b.location
  const q = typeof rel === 'string' ? f.quarantined.find((x) => x.path === rel) : undefined
  if (!q) refused('That file wasn’t set aside by this check.')
  if (f.restoredTimes?.[q.path]) refused('That file is already back.')
  if (b.sure !== true) {
    throw new Refusal(403, 'confirm_needed', `Puts ${q.path} back into ${f.path}. Your own tools may run code from it the next time they open the folder.`)
  }
  if (!restoreQuarantined(f.quarantine, f.path, q.path)) refused('The set-aside copy is gone, or the way back into the folder isn’t a plain folder.')
  f.restoredTimes = { ...f.restoredTimes, [q.path]: Date.now() }
  storeJson(CHECKS_FILE, all)
  return all.filter((x) => x.sessionIds.includes(id))
}

const CHECKS_PATH = /^\/api\/chats\/([0-9a-f-]{36})\/isolated-checks(?:\/([^/]+)\/restore)?$/

/** The routes, for a paired device; [running] says whether a session's container runs now. */
export function isolatedChecksRoute(o: { running: (id: string) => boolean }): Route {
  return async (call: Exchange) => {
    const m = CHECKS_PATH.exec(call.path)
    if (!m || !UUID.test(m[1])) return false
    const id = m[1]
    if (!m[2]) {
      if (call.method !== 'GET') return false
      answer(call.res, 200, { checks: checksFor(id) })
      return true
    }
    if (call.method !== 'POST') return false
    const ref = decodeURIComponent(m[2])
    if (!REF.test(ref)) throw new Refusal(404, 'check_missing', 'There’s no such end check for this session.')
    const body = await call.body()
    const b = typeof body === 'object' && body !== null && !Array.isArray(body) ? (body as Record<string, unknown>) : {}
    const left = restoreFor(id, ref, b, o.running)
    if (!left) throw new Refusal(404, 'check_missing', 'There’s no such end check for this session.')
    answer(call.res, 200, { checks: left.map(wireCheck) })
    return true
  }
}
