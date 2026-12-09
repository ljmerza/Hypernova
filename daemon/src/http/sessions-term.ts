// A session's terminal actions (events, interrupt, terminal, open, menu, mode), its menu (rename, stop,
// respawn, restart, remove from home) and restarting every outdated job.
import { answer, type Exchange } from './kit.ts'
import type { SessionRec, SessionsHost } from './sessions.ts'
import { asText, noSession, noTerminal, obj, refuse, sameShowing, unsupported, W } from './sessions-words.ts'

export type TermAction = 'events' | 'interrupt' | 'terminal' | 'open' | 'menu' | 'mode'

const CLAUDE_MODES: ReadonlySet<string> = new Set(['default', 'acceptEdits', 'plan', 'auto', 'bypassPermissions'])

/** Step 2: the terminal an action uses. `jobUnopened` is true when a job's terminal was asked for and didn't open. */
async function terminalFor(host: SessionsHost, rec: SessionRec, action: TermAction): Promise<{ term: string | null; jobUnopened: boolean }> {
  const id = rec.ref
  const own = host.termOf(id)
  if (host.claudeAgentsOn()) {
    const wants = action === 'mode' || ((action === 'terminal' || action === 'interrupt' || action === 'menu') && host.isLiveTerminal(id))
    if (wants && (own === null || host.attachDrifted(own, id))) {
      const job = host.agentJobOf(id)
      if (job) {
        const term = await host.attachAgentsTerm(id, rec.workFolder, job)
        return { term, jobUnopened: term === null }
      }
    }
  }
  return { term: own, jobUnopened: false }
}

export async function termAction(host: SessionsHost, call: Exchange, id: string, action: TermAction): Promise<void> {
  const rec = host.getSession(id)
  if (!rec) throw noSession()
  const codex = host.isCodex(id)
  // Codex sessions are never `claude agents` jobs: step 2 is for Claude Code sessions only.
  const { term, jobUnopened } = codex ? { term: host.termOf(id), jobUnopened: false } : await terminalFor(host, rec, action)
  if (action === 'menu' && codex) throw unsupported()

  switch (action) {
    case 'events':
      return events(host, call, id, codex)
    case 'terminal':
    case 'open': {
      const termId = codex ? await host.openCodexTerminal(id) : term
      if (!termId) throw noTerminal()
      if (action === 'open') {
        answer(call.res, 200, openAnswer(await host.openOnComputer(termId)))
        return
      }
      // The ticket is bound to the device that asked for it.
      const ticket = host.terminalTicket(termId, call.deviceId)
      answer(call.res, 200, { ttyRef: termId, link: `/api/ttys/${encodeURIComponent(termId)}/live?pass=${encodeURIComponent(ticket)}` })
      return
    }
    case 'interrupt':
      if (codex) await host.interruptCodex(id)
      else if (term) host.pressKeys(term, '\x1b')
      else if (host.isSdk(id)) await host.interruptRun(id)
      else throw refuse(409, 'tty_chat', W.terminalSession(host.machine))
      answer(call.res, 200, { success: true })
      return
    case 'menu':
      return menu(host, call, id, term)
    case 'mode':
      return codex ? codexMode(host, call, id) : claudeMode(host, call, rec, term, jobUnopened)
  }
}

/** The `open answer` rows: `app` → `program`, `already` → `beforehand`. Other keys, and an answer that isn't a
 *  plain object, pass through as the host gave them; a key the host already gives in the new name is kept. */
const OPEN_KEYS: Readonly<Record<string, string>> = { app: 'program', already: 'beforehand' }
export function openAnswer(r: unknown): unknown {
  if (r === null || typeof r !== 'object' || Array.isArray(r)) return r
  const src = r as Record<string, unknown>
  const out: Record<string, unknown> = {}
  for (const [k, v] of Object.entries(src)) {
    const to = Object.hasOwn(OPEN_KEYS, k) ? OPEN_KEYS[k]! : k
    if (to !== k && Object.hasOwn(src, to)) continue
    out[to] = v
  }
  return out
}

async function events(host: SessionsHost, call: Exchange, id: string, codex: boolean): Promise<void> {
  if (codex) await host.ensureCodexHistory(id)
  const rec = host.getSession(id)
  if (!rec) throw noSession()
  const q = call.url.searchParams
  const rawLimit = q.get('most')
  let limit = rawLimit === null || rawLimit.trim() === '' ? 300 : Number(rawLimit)
  if (Number.isNaN(limit)) limit = 300
  limit = Math.max(0, Math.floor(limit))
  const all = host.events(rec)
  let list = limit === 0 ? [] : all.slice(-limit)
  const rawOut = q.get('tail')
  const out = rawOut === null || rawOut.trim() === '' ? NaN : Number(rawOut)
  if (Number.isFinite(out)) {
    const n = Math.min(65536, Math.max(256, Math.round(out)))
    list = list.map(e =>
      e.category === 'call' && typeof e.printout === 'string' && e.printout.length > n ? { ...e, printout: host.tail(e.printout, n) } : e,
    )
  }
  answer(call.res, 200, { posts: list })
}

async function menu(host: SessionsHost, call: Exchange, id: string, term: string | null): Promise<void> {
  if (!term) throw noTerminal()
  const body = obj(await call.body())
  // The wire's `shift` and `page` (the `menu body` rows); the pick handed to `answerMenu` keeps `move`/`step`.
  const move = body.shift ?? undefined
  const step = body.page ?? undefined
  if (move !== undefined && move !== -1 && move !== 1) throw refuse(400, 'step_mismatch', W.badStep)
  if (step !== undefined && !(Number.isInteger(step) && step >= 0 && step <= 20)) throw refuse(400, 'step_mismatch', W.badStep)
  const menuId = asText(body.dialogRef)
  // A notification names the showing it was for: any other showing (or none) is refused before a key is pressed.
  // The body's `appearTime` (was `shownAt`, Change 4), the same word as the session's `dialog.appearTime`.
  if (body.appearTime !== undefined) {
    const shown = host.getSession(id)?.dialog
    if (!shown || asText(shown.ref) !== menuId || !sameShowing(shown.appearTime, body.appearTime)) {
      throw refuse(409, 'dialog_closed', W.menuGone)
    }
  }
  const pick: { choice?: number; alt: boolean; cancel: boolean; move?: -1 | 1; step?: number } = {
    alt: body.alternate === true,
    cancel: body.backOut === true,
  }
  if (Number.isInteger(body.selection)) pick.choice = body.selection
  if (move !== undefined) pick.move = move
  if (step !== undefined) pick.step = step
  const r = await host.answerMenu(term, menuId, pick)
  if (!r.ok) {
    if (r.reason === 'menu_gone') throw refuse(409, 'dialog_closed', W.menuGone)
    throw refuse(409, 'dialog_changed', W.menuMoved)
  }
  answer(call.res, 200, { success: true })
}

async function codexMode(host: SessionsHost, call: Exchange, id: string): Promise<void> {
  const body = obj(await call.body())
  const mode = body.askMode
  if (!host.isCodexMode(mode)) throw refuse(400, 'ask_mode_wrong', W.badCodexMode)
  const applies = host.setCodexMode(id, mode as string)
  answer(call.res, 200, { chat: host.sessionView(id), takesEffect: applies })
}

async function claudeMode(host: SessionsHost, call: Exchange, rec: SessionRec, term: string | null, jobUnopened: boolean): Promise<void> {
  const id = rec.ref
  const body = obj(await call.body())
  const mode = body.askMode == null ? 'default' : asText(body.askMode)
  if (!CLAUDE_MODES.has(mode)) throw refuse(400, 'ask_mode_wrong', W.badMode)
  const refused = (code: string, words: string) => {
    // Only the id's start, the mode (one of five words) and the code: never any words of the session's.
    host.log('mode change refused', id.slice(0, 8), mode, code)
    return refuse(409, code, words)
  }
  const bypass = mode === 'bypassPermissions'
  // `mode_unavailable` → `ask_mode_not_offered` and `terminal_mode` → `runs_in_tty` (batch wire-last, Change 5).
  if (jobUnopened) throw refused('tty_occupied', W.jobUnopened)
  if (term) {
    // Never press keys into a terminal that shows another session.
    if (host.attachDrifted(term, id)) throw refused('tty_occupied', W.drifted)
    if (bypass && host.getSession(id)?.canSkipAsking === false) throw refused('ask_mode_not_offered', W.noBypass)
    const r = await host.switchTermMode(term, mode)
    if (!r.ok) {
      if (r.reason === 'no_input') throw refused('dialog_open', W.waitingMode)
      if (r.reason === 'unavailable') throw refused('ask_mode_not_offered', bypass ? W.noBypass : W.modeUnavailable)
      throw refused('tty_occupied', W.terminalBusy)
    }
    host.upsertSession(id, { askMode: typeof r.mode === 'string' && r.mode !== '' ? r.mode : mode })
    answer(call.res, 200, { chat: host.sessionView(id) })
    return
  }
  if (!host.isSdk(id)) throw refused('runs_in_tty', W.terminalMode)
  const applies = await host.setRunMode(id, mode)
  answer(call.res, 200, { chat: host.sessionView(id), takesEffect: applies })
}

// ---- The session menu ----

export type MenuVerb = 'rename' | 'stop' | 'respawn' | 'restart' | 'delete'

/** At rest, in the wire's `Session.state` words (idle → resting, ended → over, error → broke). */
const AT_REST: ReadonlySet<string> = new Set(['resting', 'over', 'broke'])

export async function sessionMenu(host: SessionsHost, call: Exchange, id: string, verb: MenuVerb): Promise<void> {
  const rec = host.getSession(id)
  if (!rec) throw noSession()
  const job = host.claudeAgentsOn() ? host.agentJobOf(id) : null
  const codex = host.isCodex(id)

  if (verb === 'rename') return rename(host, call, rec, job, codex)

  if (codex && verb === 'stop') {
    await host.interruptCodex(id)
    answer(call.res, 200, { chat: host.sessionView(id) })
    return
  }
  if (codex && verb === 'delete') {
    const term = host.termOf(id)
    if (term) await host.endTermAndWait(term)
    await host.removeCodex(id)
    answer(call.res, 200, { success: true, chat: host.sessionView(id) })
    return
  }

  if (!job) {
    if (verb === 'delete') return removeAtRest(host, call, rec)
    if (verb === 'restart') {
      await host.restartShared(id)
      answer(call.res, 200, { chat: host.sessionView(id) })
      return
    }
    throw refuse(409, 'not_job_mode', W.notAgents)
  }

  // A job: its terminal is only a watcher, closed first whatever it answers.
  const pidBefore = rec.pid ?? null
  const term = host.termOf(id)
  if (term) await host.endTermAndWait(term)
  const r = await host.agentJobCommand(verb === 'stop' ? 'stop' : verb === 'delete' ? 'rm' : 'respawn', job)
  if (!r.ok) throw refuse(409, 'jobs_refused', typeof r.said === 'string' && r.said.trim() !== '' ? r.said : W.agentsRefused)
  if (verb === 'respawn' || verb === 'restart') host.upsertSession(id, { engineOutdated: undefined })
  if (verb === 'delete') {
    host.removeFromHome(id, pidBefore)
    answer(call.res, 200, { success: true, chat: host.sessionView(id) })
    return
  }
  answer(call.res, 200, { chat: host.sessionView(id) })
}

/** The name as given: white space runs as one space, trimmed, cut to 80 characters (code points). */
export function cleanName(v: unknown): string {
  const once = asText(v).replace(/\s+/g, ' ').trim()
  return Array.from(once).slice(0, 80).join('').trim()
}

async function rename(host: SessionsHost, call: Exchange, rec: SessionRec, job: string | null, codex: boolean): Promise<void> {
  const id = rec.ref
  const body = obj(await call.body())
  const name = cleanName(body.handle)
  if (name === '') throw refuse(400, 'handle_wrong', W.badName)
  if (codex) {
    // Whether Codex saved the new name: `kept` → `persisted` (batch wire-last, Change 5).
    const persisted = await host.renameCodex(id, name)
    answer(call.res, 200, { chat: host.sessionView(id), persisted })
    return
  }
  if (host.isSdk(id)) throw refuse(409, 'tty_missing', W.renameNoTerminal)
  // An ended session would be resumed just to be renamed.
  if (!job && !host.termOf(id) && !host.isLiveTerminal(id)) throw refuse(409, 'not_open', W.notOpen)
  // Change 8: while an approval, a question or a menu is open (or the held line has something ahead), the rename
  // waits; the host types it once the prompt is free. The view is read after the host call.
  const hold = () => {
    host.holdRename(id, name)
    answer(call.res, 200, { chat: host.sessionView(id), pending: true })
  }
  if (host.renameWaits(id)) return hold()
  try {
    // Never a fork: a session open in a terminal the server doesn't hold is the sending piece's 409.
    await host.promptSession(id, `/rename ${name}`, { noFork: true })
  } catch (e) {
    // Something opened in the meantime: kept waiting as above. Any other refusal passes through.
    const code = (e as { code?: unknown } | null)?.code
    if (code === 'permit_open' || code === 'dialog_open') return hold()
    throw e
  }
  host.renamed(id, name)
  answer(call.res, 200, { chat: host.sessionView(id) })
}

async function removeAtRest(host: SessionsHost, call: Exchange, rec: SessionRec): Promise<void> {
  const id = rec.ref
  const monitors = typeof rec.monitorsRunning === 'number' ? rec.monitorsRunning : 0
  if (!AT_REST.has(rec.condition) || host.backgroundRunning(id) || monitors > 0) throw refuse(409, 'mid_round', W.atWork)
  const pidBefore = rec.pid ?? null
  const term = host.termOf(id)
  if (term) {
    const closed = await host.endTermAndWait(term)
    if (!closed) throw refuse(409, 'tty_showing', W.terminalOpen)
  }
  // A terminal the server doesn't hold is left open and its process untouched.
  const leaveOpen = term === null && host.isLiveTerminal(id)
  host.removeFromHome(id, pidBefore, leaveOpen)
  answer(call.res, 200, { success: true, chat: host.sessionView(id) })
}

/** POST /api/background-jobs/relaunch: every job on an older Claude Code restarted, one after another. */
export async function respawnAll(host: SessionsHost, call: Exchange): Promise<void> {
  if (!host.claudeAgentsOn()) throw refuse(409, 'not_job_mode', W.noAgentsHere)
  const body = obj(await call.body())
  const limit = Array.isArray(body.refs) ? new Set(body.refs.filter((x: unknown): x is string => typeof x === 'string')) : null
  const hits: { ref: string; chore: string; success: boolean; spokenText: string }[] = []
  for (const rec of host.listSessions()) {
    if (!rec.engineOutdated) continue
    if (limit && !limit.has(rec.ref)) continue
    const job = host.agentJobOf(rec.ref)
    if (!job) continue
    const term = host.termOf(rec.ref)
    if (term) await host.endTermAndWait(term)
    const r = await host.agentJobCommand('respawn', job)
    if (r.ok) host.upsertSession(rec.ref, { engineOutdated: undefined })
    hits.push({ ref: rec.ref, chore: job, success: r.ok, spokenText: r.said })
  }
  answer(call.res, 200, { hits })
}
