// A session's terminal actions (events, interrupt, terminal, open, menu, mode), its menu (rename, stop,
// respawn, restart, remove from home) and restarting every outdated job.
import { answer, type Call } from './kit.ts'
import type { SessionRec, SessionsHost } from './sessions.ts'
import { asText, noSession, noTerminal, obj, refuse, sameShowing, unsupported, W } from './sessions-words.ts'

export type TermAction = 'events' | 'interrupt' | 'terminal' | 'open' | 'menu' | 'mode'
export const TERM_ACTIONS: ReadonlySet<string> = new Set(['events', 'interrupt', 'terminal', 'open', 'menu', 'mode'])

const CLAUDE_MODES: ReadonlySet<string> = new Set(['default', 'acceptEdits', 'plan', 'auto', 'bypassPermissions'])

/** Step 2: the terminal an action uses. `jobUnopened` is true when a job's terminal was asked for and didn't open. */
async function terminalFor(host: SessionsHost, rec: SessionRec, action: TermAction): Promise<{ term: string | null; jobUnopened: boolean }> {
  const id = rec.id
  const own = host.termOf(id)
  if (host.claudeAgentsOn()) {
    const wants = action === 'mode' || ((action === 'terminal' || action === 'interrupt' || action === 'menu') && host.isLiveTerminal(id))
    if (wants && (own === null || host.attachDrifted(own, id))) {
      const job = host.agentJobOf(id)
      if (job) {
        const term = await host.attachAgentsTerm(id, rec.cwd, job)
        return { term, jobUnopened: term === null }
      }
    }
  }
  return { term: own, jobUnopened: false }
}

export async function termAction(host: SessionsHost, call: Call, id: string, action: TermAction): Promise<void> {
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
        answer(call.res, 200, await host.openOnComputer(termId))
        return
      }
      // The ticket is bound to the device that asked for it.
      const ticket = host.terminalTicket(termId, call.deviceId)
      answer(call.res, 200, { termId, url: `/v1/terms/${encodeURIComponent(termId)}/ws?ticket=${encodeURIComponent(ticket)}` })
      return
    }
    case 'interrupt':
      if (codex) await host.interruptCodex(id)
      else if (term) host.pressKeys(term, '\x1b')
      else if (host.isSdk(id)) await host.interruptRun(id)
      else throw refuse(409, 'terminal_session', W.terminalSession(host.machine))
      answer(call.res, 200, { ok: true })
      return
    case 'menu':
      return menu(host, call, id, term)
    case 'mode':
      return codex ? codexMode(host, call, id) : claudeMode(host, call, rec, term, jobUnopened)
  }
}

async function events(host: SessionsHost, call: Call, id: string, codex: boolean): Promise<void> {
  if (codex) await host.ensureCodexHistory(id)
  const rec = host.getSession(id)
  if (!rec) throw noSession()
  const q = call.url.searchParams
  const rawLimit = q.get('limit')
  let limit = rawLimit === null || rawLimit.trim() === '' ? 300 : Number(rawLimit)
  if (Number.isNaN(limit)) limit = 300
  limit = Math.max(0, Math.floor(limit))
  const all = host.events(rec)
  let list = limit === 0 ? [] : all.slice(-limit)
  const rawOut = q.get('output')
  const out = rawOut === null || rawOut.trim() === '' ? NaN : Number(rawOut)
  if (Number.isFinite(out)) {
    const n = Math.min(65536, Math.max(256, Math.round(out)))
    list = list.map(e =>
      e.kind === 'tool' && typeof e.output === 'string' && e.output.length > n ? { ...e, output: host.tail(e.output, n) } : e,
    )
  }
  answer(call.res, 200, { events: list })
}

async function menu(host: SessionsHost, call: Call, id: string, term: string | null): Promise<void> {
  if (!term) throw noTerminal()
  const body = obj(await call.body())
  const move = body.move ?? undefined
  const step = body.step ?? undefined
  if (move !== undefined && move !== -1 && move !== 1) throw refuse(400, 'bad_step', W.badStep)
  if (step !== undefined && !(Number.isInteger(step) && step >= 0 && step <= 20)) throw refuse(400, 'bad_step', W.badStep)
  const menuId = asText(body.menuId)
  // A notification names the showing it was for: any other showing (or none) is refused before a key is pressed.
  if (body.shownAt !== undefined) {
    const shown = host.getSession(id)?.menu
    if (!shown || asText(shown.id) !== menuId || !sameShowing(shown.shownAt, body.shownAt)) {
      throw refuse(409, 'menu_gone', W.menuGone)
    }
  }
  const pick: { choice?: number; alt: boolean; cancel: boolean; move?: -1 | 1; step?: number } = {
    alt: body.alt === true,
    cancel: body.cancel === true,
  }
  if (Number.isInteger(body.choice)) pick.choice = body.choice
  if (move !== undefined) pick.move = move
  if (step !== undefined) pick.step = step
  const r = await host.answerMenu(term, menuId, pick)
  if (!r.ok) {
    if (r.reason === 'menu_gone') throw refuse(409, 'menu_gone', W.menuGone)
    throw refuse(409, 'menu_moved', W.menuMoved)
  }
  answer(call.res, 200, { ok: true })
}

async function codexMode(host: SessionsHost, call: Call, id: string): Promise<void> {
  const body = obj(await call.body())
  const mode = body.permissionMode
  if (!host.isCodexMode(mode)) throw refuse(400, 'bad_mode', W.badCodexMode)
  const applies = host.setCodexMode(id, mode as string)
  answer(call.res, 200, { session: host.sessionView(id), applies })
}

async function claudeMode(host: SessionsHost, call: Call, rec: SessionRec, term: string | null, jobUnopened: boolean): Promise<void> {
  const id = rec.id
  const body = obj(await call.body())
  const mode = body.permissionMode == null ? 'default' : asText(body.permissionMode)
  if (!CLAUDE_MODES.has(mode)) throw refuse(400, 'bad_mode', W.badMode)
  const refused = (code: string, words: string) => {
    // Only the id's start, the mode (one of five words) and the code: never any words of the session's.
    host.log('mode change refused', id.slice(0, 8), mode, code)
    return refuse(409, code, words)
  }
  const bypass = mode === 'bypassPermissions'
  if (jobUnopened) throw refused('terminal_busy', W.jobUnopened)
  if (term) {
    // Never press keys into a terminal that shows another session.
    if (host.attachDrifted(term, id)) throw refused('terminal_busy', W.drifted)
    if (bypass && host.getSession(id)?.bypassAvailable === false) throw refused('mode_unavailable', W.noBypass)
    const r = await host.switchTermMode(term, mode)
    if (!r.ok) {
      if (r.reason === 'no_input') throw refused('waiting', W.waitingMode)
      if (r.reason === 'unavailable') throw refused('mode_unavailable', bypass ? W.noBypass : W.modeUnavailable)
      throw refused('terminal_busy', W.terminalBusy)
    }
    host.upsertSession(id, { permissionMode: typeof r.mode === 'string' && r.mode !== '' ? r.mode : mode })
    answer(call.res, 200, { session: host.sessionView(id) })
    return
  }
  if (!host.isSdk(id)) throw refused('terminal_mode', W.terminalMode)
  const applies = await host.setRunMode(id, mode)
  answer(call.res, 200, { session: host.sessionView(id), applies })
}

// ---- The session menu ----

export type MenuVerb = 'rename' | 'stop' | 'respawn' | 'restart' | 'delete'

const AT_REST: ReadonlySet<string> = new Set(['idle', 'ended', 'error'])

export async function sessionMenu(host: SessionsHost, call: Call, id: string, verb: MenuVerb): Promise<void> {
  const rec = host.getSession(id)
  if (!rec) throw noSession()
  const job = host.claudeAgentsOn() ? host.agentJobOf(id) : null
  const codex = host.isCodex(id)

  if (verb === 'rename') return rename(host, call, rec, job, codex)

  if (codex && verb === 'stop') {
    await host.interruptCodex(id)
    answer(call.res, 200, { session: host.sessionView(id) })
    return
  }
  if (codex && verb === 'delete') {
    const term = host.termOf(id)
    if (term) await host.endTermAndWait(term)
    await host.removeCodex(id)
    answer(call.res, 200, { ok: true, session: host.sessionView(id) })
    return
  }

  if (!job) {
    if (verb === 'delete') return removeAtRest(host, call, rec)
    if (verb === 'restart') {
      await host.restartShared(id)
      answer(call.res, 200, { session: host.sessionView(id) })
      return
    }
    throw refuse(409, 'not_agents', W.notAgents)
  }

  // A job: its terminal is only a watcher, closed first whatever it answers.
  const pidBefore = rec.pid ?? null
  const term = host.termOf(id)
  if (term) await host.endTermAndWait(term)
  const r = await host.agentJobCommand(verb === 'stop' ? 'stop' : verb === 'delete' ? 'rm' : 'respawn', job)
  if (!r.ok) throw refuse(409, 'agents_refused', typeof r.said === 'string' && r.said.trim() !== '' ? r.said : W.agentsRefused)
  if (verb === 'respawn' || verb === 'restart') host.upsertSession(id, { agentOutdated: undefined })
  if (verb === 'delete') {
    host.removeFromHome(id, pidBefore)
    answer(call.res, 200, { ok: true, session: host.sessionView(id) })
    return
  }
  answer(call.res, 200, { session: host.sessionView(id) })
}

/** The name as given: white space runs as one space, trimmed, cut to 80 characters (code points). */
export function cleanName(v: unknown): string {
  const once = asText(v).replace(/\s+/g, ' ').trim()
  return Array.from(once).slice(0, 80).join('').trim()
}

async function rename(host: SessionsHost, call: Call, rec: SessionRec, job: string | null, codex: boolean): Promise<void> {
  const id = rec.id
  const body = obj(await call.body())
  const name = cleanName(body.name)
  if (name === '') throw refuse(400, 'bad_name', W.badName)
  if (codex) {
    const kept = await host.renameCodex(id, name)
    answer(call.res, 200, { session: host.sessionView(id), kept })
    return
  }
  if (host.isSdk(id)) throw refuse(409, 'no_terminal', W.renameNoTerminal)
  // An ended session would be resumed just to be renamed.
  if (!job && !host.termOf(id) && !host.isLiveTerminal(id)) throw refuse(409, 'not_open', W.notOpen)
  // Never a fork: a session open in a terminal the server doesn't hold is the sending piece's 409.
  await host.promptSession(id, `/rename ${name}`, { noFork: true })
  host.upsertSession(id, { title: name })
  answer(call.res, 200, { session: host.sessionView(id) })
}

async function removeAtRest(host: SessionsHost, call: Call, rec: SessionRec): Promise<void> {
  const id = rec.id
  const monitors = typeof rec.monitorsRunning === 'number' ? rec.monitorsRunning : 0
  if (!AT_REST.has(rec.state) || host.backgroundRunning(id) || monitors > 0) throw refuse(409, 'at_work', W.atWork)
  const pidBefore = rec.pid ?? null
  const term = host.termOf(id)
  if (term) {
    const closed = await host.endTermAndWait(term)
    if (!closed) throw refuse(409, 'terminal_open', W.terminalOpen)
  }
  // A terminal the server doesn't hold is left open and its process untouched.
  const leaveOpen = term === null && host.isLiveTerminal(id)
  host.removeFromHome(id, pidBefore, leaveOpen)
  answer(call.res, 200, { ok: true, session: host.sessionView(id) })
}

/** POST /v1/jobs/respawn: every job on an older Claude Code restarted, one after another. */
export async function respawnAll(host: SessionsHost, call: Call): Promise<void> {
  if (!host.claudeAgentsOn()) throw refuse(409, 'not_agents', W.noAgentsHere)
  const body = obj(await call.body())
  const limit = Array.isArray(body.ids) ? new Set(body.ids.filter((x: unknown): x is string => typeof x === 'string')) : null
  const results: { id: string; job: string; ok: boolean; said: string }[] = []
  for (const rec of host.listSessions()) {
    if (!rec.agentOutdated) continue
    if (limit && !limit.has(rec.id)) continue
    const job = host.agentJobOf(rec.id)
    if (!job) continue
    const term = host.termOf(rec.id)
    if (term) await host.endTermAndWait(term)
    const r = await host.agentJobCommand('respawn', job)
    if (r.ok) host.upsertSession(rec.id, { agentOutdated: undefined })
    results.push({ id: rec.id, job, ok: r.ok, said: r.said })
  }
  answer(call.res, 200, { results })
}
