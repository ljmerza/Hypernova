import { randomUUID } from 'node:crypto'
import { resolve as resolvePath } from 'node:path'
import { answer, type Exchange, type Route } from './kit.ts'
import {
  W, refuse, isRefusal, joinWarning, folderGone, noProvider, typingWords, attachmentGone, noPrompt,
  providerNoModel, codexNoEffort, confirmPaid, changeWaiting, changeNeedsAnswer, notHeldTerminal, methodWords,
} from './send-words.ts'

// ---------------------------------------------------------------- shapes

/**
 * The server's live record of a session; read fields when you need them, they change under you.
 * Change 3: the host gives it in the wire's names (the `Session` rows) and words.
 */
export type SessionRec = {
  ref: string
  condition: 'launching' | 'resting' | 'busy' | 'your_turn' | 'over' | 'error' | string
  workFolder: string
  transcriptPath: string            // no `Session` row: kept
  heading?: string | null
  llm?: string | null
  backendRef?: string | null
  askMode?: string | null
  depth?: string | null
  pid?: number | null               // no `Session` row: kept
  startedIn?: string | null         // 'this_app' when this server started it
  heldUp?: unknown                  // set while a limit or an error stopped it
  upcoming: { content: string }[]   // what Claude Code holds in its own queue
  [k: string]: unknown
}
/** The server's saved record of a session it started or took over (`sessions.json`: disk names, kept). */
export type Managed = {
  id: string; cwd: string; providerId: string; model: string | null; permissionMode: string; createdAt: number
  engine?: 'sdk' | 'term'; context?: string; effort?: string | null; [k: string]: unknown
}
export type Delivered = { id: string; queued: boolean; forked?: boolean; heldId?: string }
/** What typing into a terminal did. */
export type KeysSent = { ok: boolean; reason?: string; text?: string; queued?: boolean }
export type SwitchAsked = { title: string; warning: string[] }
/** Typing `/model …` or `/effort …` where Claude Code may ask first. */
export type AskTyped = { typed: KeysSent; asked: SwitchAsked | null; answered?: 'yes' | 'no' | null; stuck?: boolean }
/** A model choice as the models piece gives it (the `ModelOption` rows; `cost`'s fields have no rows and keep theirs). */
export type LlmChoice = { setTo: string | null; llm?: string | null; cost?: { input: number; output: number } | null; [k: string]: unknown }
/** A Codex model as the Codex piece gives it (the `CodexModel` rows). */
export type CodexLlm = { setTo: string; handle: string; isUsual: boolean; thinkingLevels: string[]; [k: string]: unknown }
/** A provider as the providers piece gives it (the `Provider` rows). */
export type Provider = { ref: string; handle: string; category: 'anthropic' | 'openrouter' | 'self_hosted'; [k: string]: unknown }

export type SendHost = {
  now(): number
  machine: string
  claudeAgentsOn(): boolean
  exists(path: string): boolean
  isDir(path: string): boolean
  // Sessions
  getSession(id: string): SessionRec | undefined
  sessionView(id: string): unknown
  upsertSession(id: string, patch: Record<string, unknown>): void
  pendingApproval(id: string): boolean
  isLiveTerminal(id: string): boolean
  isRestarting(id: string): boolean
  markRestarting(id: string, pid: number | null, ms: number): void
  clearRestarting(id: string): void
  resolveSession(id: string): void
  endSessionAgents(id: string): void
  noteEffortSet(id: string): void
  putEvent(id: string, ev: object): void
  switchedTo(id: string): string | null
  undelete(id: string): void
  isSdk(id: string): boolean
  isCodex(id: string): boolean
  getManaged(id: string): Managed | undefined
  saveManaged(m: Managed): void
  setManagedProvider(id: string, providerId: string): void
  // The SDK and the server's own runs
  needSdk(): Promise<void>
  runPrompt(id: string, text: string, clientId?: string): boolean
  createRun(o: { cwd: string; prompt?: string; forkFrom?: string; providerId?: string; model?: string | null; permissionMode?: string; effort?: string | null; title?: string; approvedMcpOnly?: boolean }): string
  runIsBusy(id: string): boolean
  setRunEffort(id: string, effort: string): 'now' | 'next_turn'
  prepareFork(id: string, cwd: string, providerId: string, title?: string | null): string
  // Shared terminals and `claude agents` jobs
  sharedTerminalsAvailable(): Promise<boolean>
  hooksInstalled(): boolean
  termOf(id: string): string | null
  attachDrifted(term: string, id: string): boolean
  agentJobOf(id: string): string | null
  attachAgentsTerm(id: string, cwd: string, job: string): Promise<string | null>
  ranAsJob(transcriptPath: string): Promise<boolean>
  createSharedTerminal(o: { cwd: string; prompt?: string; forkFrom?: string; resume?: string; providerId?: string; model?: string | null; permissionMode?: string; effort?: string | null; title?: string; extraArgs?: string[] }): string
  createAgentsJob(o: { cwd: string; prompt?: string; resume?: string; name?: string; providerId?: string; model?: string | null; permissionMode?: string; effort?: string | null; title?: string; extraArgs?: string[] }): Promise<string>
  typeInto(term: string, text: string, replace: boolean, clientId?: string): Promise<KeysSent>
  pressKeys(term: string, keys: string): void
  typeContinue(io: { type(text: string): Promise<KeysSent>; keys(d: string): void; sleep(ms: number): Promise<void> }, text: string): Promise<KeysSent>
  continueText(id: string): string
  typeAsking(term: string, kind: 'model' | 'effort', command: string, confirm: boolean): Promise<AskTyped>
  endTermAndWait(term: string): Promise<boolean>
  termChildPid(term: string): number | null
  scanTerms(): void
  // Codex
  promptCodex(id: string, text: string, clientId?: string): Promise<{ queued: boolean }>
  resumeCodex(id: string): Promise<void>
  codexModels(): Promise<CodexLlm[]>
  setCodexModel(id: string, model: string, effort?: string): 'now' | 'next_turn'
  isCodexMode(mode: unknown): boolean
  codexInstalled(): boolean
  claudeHere(): boolean
  createCodexSession(o: { cwd: string; prompt: string; clientId?: string; model: string | null; effort: string | null; mode: string; title?: string }): Promise<string>
  // Providers and models
  findProvider(id: string): Provider | null
  getProvider(id: string | null | undefined): Provider
  listModels(providerId: string): Promise<{ llms: LlmChoice[] }[]>
  isClaudeEffort(v: unknown): v is string
  bypassBlockedByRoot(): boolean
  // Folders and attachments
  allowedPath(p: string): string | null
  folderOpens(path: string): Promise<{ code: string; message: string } | null>
  /**
   * Trusts [folder] (a full path, as the folder check gave it) as the person's Yes to Claude Code's own trust question
   * would. Resolves when it's trusted (at once when it already was); throws a refusal when it won't or can't.
   */
  trustWorkspace(folder: string): Promise<void>
  createProject(name: string, git: boolean): { path: string }
  attachDir: string
  attachmentFile(path: string): boolean
  withAttachments(text: string, files: string[]): string
  // Held prompts, the queue, /clear
  hold(id: string, text: string, clientId: string | null): { id: string }
  heldCount(id: string): number
  rebuildingQueue(id: string): boolean
  kickHeld(id: string): void
  isImmediateCommand(text: string): boolean
  waitsInQueue(text: string): boolean
  splitCommand(text: string): { command: string; words: string } | null
  clearedTo(id: string): string
  noteCleared(id: string): void
  unnoteCleared(id: string): void
  wentOn(id: string): string
  noteInbound(call: { deviceId: string | null; admin: boolean }, via: unknown): void
}

export type Sending = {
  routes: Route
  promptSession(id: string, text: string, o?: { afterLimit?: boolean; replace?: boolean; clientId?: string; noFork?: boolean; typeOnly?: boolean }): Promise<{ id: string; queued: boolean; forked?: boolean }>
  promptOrHold(id: string, text: string, clientId?: string): Promise<Delivered>
  heldReady(id: string, prompt?: string): 'ready' | 'wait' | 'ended'
  dedupSend<T extends { id: string; queued: boolean; forked?: boolean }>(sessionId: string, clientId: string | undefined, send: () => Promise<T>, now?: () => number): Promise<T>
  moveSession(id: string, providerId: string): Promise<{ id: string; forked: boolean }>
  setSessionModel(id: string, body: any, term?: string | null, agentsJob?: boolean): Promise<{ model: string | null; session: unknown; applies: 'now' | 'next_turn' }>
  restartShared(id: string): Promise<void>
  checkScheduledStart(ns: any, confirmed: boolean): any
  attachedFiles(body: any, known?: readonly string[]): string[]
  continuesIn(id: string): string
  tooLate(id: string): void
  sharedTerminals(): Promise<boolean>
  heldOps: { ready(id: string, prompt?: string): 'ready' | 'wait' | 'ended'; send(id: string, prompt: string, clientId: string | null): Promise<void>; changed(id: string): void; unsent(id: string, u: { reason: string; text: string; prompts: unknown[] }): void }
  deferredOps: { current(id: string): string; send(id: string, text: string): Promise<unknown>; start(o: { agent: string; folder: string; permissionMode: string; prompt: string; title: string | null; mcpArgs?: string[] }): Promise<string> }
  onBroadcast(msg: any): void
}

export const RESEND_GUARD_MS = 10 * 60 * 1000

/** Internal knobs for tests; the server calls `openSending(host)` alone. */
export type SendingOptions = { sleep?: (ms: number) => Promise<void> }

// ---------------------------------------------------------------- constants

/** The modes a restarted or resumed terminal may be given back (never Bypass). */
const GIVEN_BACK_MODES: readonly string[] = ['default', 'manual', 'acceptEdits', 'auto', 'plan', 'dontAsk']
/** The modes a scheduled Claude Code start may ask for. */
const SCHEDULED_CLAUDE_MODES: readonly string[] = ['default', 'acceptEdits', 'plan', 'auto', 'bypassPermissions']
const CLEARS: ReadonlySet<string> = new Set(['/clear', '/reset', '/new'])
const CLIENT_ID = /^[A-Za-z0-9_-]{1,64}$/
/** Change 3: the routes' new paths (kind `route` rows). The old `/v1/…` paths are another piece's now. */
const NEW_CHAT_PATH = '/api/chats'
const ROUTE = /^\/api\/chats\/([A-Za-z0-9_-]+)\/(say|proceed|llm|depth|backend|pick-up)$/
const CLEAR_LOOKS = 80
const CLEAR_LOOK_MS = 100

/** The `Session.state` words the host now gives (renamed `condition`). */
const ENDED = 'over'
const IDLE = 'resting'
const WORKING = 'busy'
const STARTING = 'launching'
const NEEDS_YOU = 'your_turn'
/** The `Session.origin` word for a session this server started (renamed `startedIn`). */
const OURS = 'this_app'
/** `applies` words on the wire (`now` from its answer rows, `next_turn` from its code-only row). */
const WIRE_APPLIES: Record<'now' | 'next_turn', string> = { now: 'immediately', next_turn: 'following_round' }
/** `Unsent.reason` words on the wire; a reason without a row keeps its word. */
const WIRE_UNSENT_REASON: Record<string, string> = { returned: 'handed_back', dropped: 'discarded' }
/**
 * An `occupied` refusal's `obstacle` words (Change 4 and Change 5, the `Error.reason` rows).
 */
const OBSTACLE: Record<string, string> = { waiting: 'dialog_open', terminal_busy: 'tty_occupied', typing: 'unsent_text', starting: 'still_launching', needs_answer: 'permit_open' }

type PromptOpts = { afterLimit?: boolean; replace?: boolean; clientId?: string; noFork?: boolean; typeOnly?: boolean }
type Applies = 'now' | 'next_turn'
/** A new session's body in the wire's names (the `NewSession` rows). */
type StartIn = { engine?: unknown; workspacePath?: unknown; createWorkspace?: unknown; askMode?: unknown; prompt?: unknown; llm?: unknown; depth?: unknown; backendRef?: unknown; sendRef?: unknown; trustWorkspace?: unknown; confirmRun?: unknown }
type StartExtra = { title?: string | null; mcpArgs?: string[]; scheduled?: boolean }

function validClientId(v: unknown): string | undefined {
  return typeof v === 'string' && CLIENT_ID.test(v) ? v : undefined
}
function asObject(v: unknown): Record<string, any> {
  return v !== null && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, any>) : {}
}
/** One prompt of the held line's report, under the `Unsent.prompts` rows' names (other fields as they are). */
function wireDraft(p: unknown): unknown {
  if (p === null || typeof p !== 'object' || Array.isArray(p)) return p
  const { text, clientId, ...rest } = p as Record<string, unknown>
  const out: Record<string, unknown> = { ...rest }
  if (text !== undefined) out.content = text
  if (clientId !== undefined) out.sendRef = clientId
  return out
}
function noneOrAnthropic(p: unknown): boolean {
  return p === undefined || p === null || p === '' || p === 'anthropic'
}
function defaultSleep(ms: number): Promise<void> {
  return new Promise(r => setTimeout(r, ms))
}

// ---------------------------------------------------------------- the piece

export function openSending(host: SendHost, options: SendingOptions = {}): Sending {
  const sleep = options.sleep ?? defaultSleep
  /** Remembered models, by session id: chosen while the session had ended, used by its next run. */
  const remembered = new Map<string, string | null>()
  /** Sends in flight or done recently, by session and clientId. */
  const dedup = new Map<string, { at: number; p: Promise<unknown> }>()
  /** Resumes with no message under way, by session id. */
  const resuming = new Map<string, Promise<{ id: string; forked: boolean }>>()

  const machine = () => host.machine
  const ended = (s: SessionRec) => s.condition === ENDED
  const queueOf = (s: SessionRec): { content: string }[] => (Array.isArray(s.upcoming) ? s.upcoming : [])
  const folderIsGone = (s: SessionRec) => !host.exists(s.workFolder)

  function mustSession(id: string): SessionRec {
    const s = host.getSession(id)
    if (!s) throw refuse(404, 'chat_missing', W.noSession)
    return s
  }

  function rememberedModel(id: string): string | null | undefined {
    return remembered.has(id) ? remembered.get(id) : undefined
  }
  function givenBackMode(s: SessionRec): string | undefined {
    const m = s.askMode
    return typeof m === 'string' && GIVEN_BACK_MODES.includes(m) ? m : undefined
  }
  /** The mode a session comes back in (Change 2): its given-back mode, else `default`. Always named, never Bypass. */
  function comeBackMode(s: SessionRec): string {
    return givenBackMode(s) ?? 'default'
  }
  /**
   * The server's own session, ended, coming back: before anything else, its saved record and the
   * session take the mode it comes back in, so a Bypass run that ended doesn't come back in Bypass.
   */
  function settleSdkMode(id: string, s: SessionRec): void {
    const mode = comeBackMode(s)
    const m = host.getManaged(id)
    if (m && m.permissionMode !== mode) host.saveManaged({ ...m, permissionMode: mode })
    if (s.askMode !== mode) host.upsertSession(id, { askMode: mode })
  }
  function claudeEffortOf(s: SessionRec): string | undefined {
    return host.isClaudeEffort(s.depth) ? s.depth : undefined
  }

  /** Takes over an ended terminal session so the server can continue it itself. */
  function takeOver(id: string, s: SessionRec, model: string | null): void {
    if (host.getManaged(id)) return
    const m: Managed = { id, cwd: s.workFolder, providerId: 'anthropic', model, permissionMode: comeBackMode(s), createdAt: host.now() }
    const effort = claudeEffortOf(s)
    if (effort !== undefined) m.effort = effort
    host.saveManaged(m)
    host.upsertSession(id, { startedIn: OURS })
  }

  /** Running as a `claude agents` job is allowed (subscription only, no switch context, transcript present). */
  function jobAllowed(id: string, s: SessionRec): boolean {
    if (!host.claudeAgentsOn()) return false
    const m = host.getManaged(id)
    const provider = m ? m.providerId : s.backendRef
    if (!noneOrAnthropic(provider)) return false
    if (m && m.context !== undefined && m.context !== null && m.context !== '') return false
    return typeof s.transcriptPath === 'string' && s.transcriptPath !== '' && host.exists(s.transcriptPath)
  }

  /** Resumes it as a `claude agents` job; resolves the session it runs as. */
  async function resumeAsJob(id: string, s: SessionRec): Promise<string> {
    const o: Parameters<SendHost['createAgentsJob']>[0] = { cwd: s.workFolder, resume: id }
    const title = typeof s.heading === 'string' ? s.heading.trim() : ''
    if (title !== '' && title !== 'New session') o.name = s.heading as string
    const model = rememberedModel(id) ?? host.getManaged(id)?.model ?? null
    if (model) o.model = model
    o.permissionMode = comeBackMode(s)
    const effort = claudeEffortOf(s)
    if (effort) o.effort = effort
    const runsAs = await host.createAgentsJob(o)
    remembered.delete(id)
    return typeof runsAs === 'string' && runsAs !== '' ? runsAs : id
  }

  async function sharedTerminals(): Promise<boolean> {
    return (await host.sharedTerminalsAvailable()) && host.hooksInstalled()
  }

  function typingRefusal(typed: KeysSent) {
    switch (typed.reason) {
      case 'no_input': return refuse(409, 'dialog_open', W.waiting)
      case 'busy_input': return refuse(409, 'unsent_text', typingWords(machine()), typeof typed.text === 'string' ? { unsentText: typed.text } : undefined)
      case 'not_started': return refuse(409, 'still_launching', W.starting)
      case 'not_seen': return refuse(409, 'unnoticed', W.notSeen)
      case 'not_sent': return refuse(409, 'undelivered', W.notSent)
      default: return refuse(409, 'tty_occupied', W.termDidntAnswer)
    }
  }

  // ------------------------------------------------------------ promptSession

  async function promptSession(id: string, text: string, o: PromptOpts = {}): Promise<{ id: string; queued: boolean; forked?: boolean }> {
    // 1.
    let s = mustSession(id)
    const to = host.switchedTo(id)
    if (to) throw refuse(409, 'moved_on', W.switched, { nowIn: to })
    const codex = host.isCodex(id)
    if (!codex && ended(s) && folderIsGone(s)) throw refuse(409, 'folder_gone', folderGone(machine(), s.workFolder))
    host.undelete(id)

    // 2. Codex.
    if (codex) {
      host.upsertSession(id, { pausedAway: false })
      const r = await host.promptCodex(id, text, o.clientId)
      return { id, queued: r?.queued === true }
    }

    // 3. A `claude agents` job.
    let term = host.termOf(id)
    let drifted = false
    if (term && host.attachDrifted(term, id)) { drifted = true; term = null }
    let job: string | null = null
    if (!term && host.claudeAgentsOn()) {
      job = host.agentJobOf(id)
      if (!job && !drifted && !o.typeOnly && ended(s) && !host.isSdk(id) && jobAllowed(id, s)
        && await sharedTerminals() && await host.ranAsJob(s.transcriptPath)) {
        const runsAs = await resumeAsJob(id, s)
        if (runsAs !== id) {
          const r = await promptSession(runsAs, text, o)
          return { ...r, forked: true }
        }
        job = host.agentJobOf(id)
        // Resumed but its job can't be found: never start it a second time.
        if (!job) throw refuse(409, 'tty_occupied', W.bgDidntOpen)
      }
    }
    // A terminal now showing another session is never typed into.
    if (drifted && !job) throw refuse(409, 'tty_occupied', W.termShowsOther)

    // 4. With a job.
    if (job) {
      if (host.pendingApproval(id)) throw refuse(409, 'permit_open', W.needsAnswer)
      term = await host.attachAgentsTerm(id, s.workFolder, job)
      if (!term) throw refuse(409, 'tty_occupied', W.bgDidntOpen)
    }

    // 5. A terminal.
    if (term) {
      if (host.pendingApproval(id)) throw refuse(409, 'permit_open', W.needsAnswer)
      const t = term
      const replace = o.replace === true
      const typed = o.afterLimit
        ? await host.typeContinue({
          type: (x: string) => host.typeInto(t, x, replace, o.clientId),
          keys: (d: string) => host.pressKeys(t, d),
          sleep,
        }, text)
        : await host.typeInto(t, text, replace, o.clientId)
      if (!typed || !typed.ok) throw typingRefusal(typed ?? { ok: false })
      host.upsertSession(id, { pausedAway: false })
      return { id, queued: typed.queued === true }
    }

    // 6. The server's own run.
    if (host.isSdk(id)) {
      if (ended(s)) settleSdkMode(id, s)
      await host.needSdk()
      host.upsertSession(id, { pausedAway: false })
      return { id, queued: host.runPrompt(id, text, o.clientId) === true }
    }

    // 7. A held prompt never forks or resumes.
    if (o.typeOnly) throw refuse(409, 'tty_missing', W.heldNoTerminal)

    // 8. Open in a terminal the server doesn't hold, and told not to fork.
    const openElsewhere = host.isLiveTerminal(id)
    if (openElsewhere && o.noFork) throw refuse(409, 'tty_missing', W.liveNoTerminal)

    // 9. Fork or resume in place.
    const shared = await sharedTerminals()
    if (!shared) await host.needSdk()
    host.upsertSession(id, { pausedAway: false })
    s = host.getSession(id) ?? s
    if (openElsewhere) {
      const newId = shared
        ? host.createSharedTerminal({ cwd: s.workFolder, prompt: text, forkFrom: id, permissionMode: comeBackMode(s) })
        : host.createRun({ cwd: s.workFolder, prompt: text, forkFrom: id, permissionMode: comeBackMode(s) })
      return { id: newId, queued: false, forked: true }
    }
    const model = rememberedModel(id)
    let runsAs = id
    if (shared) {
      const opts: Parameters<SendHost['createSharedTerminal']>[0] = { cwd: s.workFolder, prompt: text, resume: id }
      if (model) opts.model = model
      opts.permissionMode = comeBackMode(s)
      runsAs = host.createSharedTerminal(opts) || id
    } else {
      takeOver(id, s, model ?? null)
      host.runPrompt(id, text, o.clientId)
    }
    remembered.delete(id)
    return { id: runsAs, queued: false, forked: false }
  }

  // ------------------------------------------------------------ holding

  /** The text can't go into Claude Code's queue now. */
  function cantQueueNow(s: SessionRec, text: string): boolean {
    const q = queueOf(s)
    if (q.some(x => x && typeof x.content === 'string' && host.waitsInQueue(x.content))) return true
    return host.waitsInQueue(text) && (s.condition === WORKING || q.length > 0)
  }

  function heldReady(id: string, prompt?: string): 'ready' | 'wait' | 'ended' {
    const s = host.getSession(id)
    if (!s || ended(s)) return 'ended'
    if (host.pendingApproval(id)) return 'wait'
    if (s.dialog || (s.condition === NEEDS_YOU && !s.inquiry) || s.condition === STARTING) return 'wait'
    if (host.isCodex(id) || host.isSdk(id)) return 'ready'
    if (!host.termOf(id) && !(host.claudeAgentsOn() && host.agentJobOf(id))) return 'wait'
    if (host.rebuildingQueue(id)) return 'wait'
    if (prompt !== undefined && cantQueueNow(s, prompt)) return 'wait'
    return 'ready'
  }

  function held(id: string, text: string, clientId: string | null | undefined): Delivered {
    const h = host.hold(id, text, clientId ?? null)
    return { id, queued: true, heldId: h.id }
  }

  async function promptOrHold(id: string, text: string, clientId?: string): Promise<Delivered> {
    if (host.isImmediateCommand(text)) return promptSession(id, text, { clientId })
    if (host.rebuildingQueue(id) || (host.heldCount(id) > 0 && heldReady(id) !== 'ended')) return held(id, text, clientId)
    const s = host.getSession(id)
    if (s && !ended(s) && !host.isCodex(id) && !host.isSdk(id) && cantQueueNow(s, text)) return held(id, text, clientId)
    try {
      return await promptSession(id, text, { clientId })
    } catch (e) {
      if (isRefusal(e) && (e.code === 'permit_open' || e.code === 'dialog_open')) return held(id, text, clientId)
      throw e
    }
  }

  // ------------------------------------------------------------ dedup

  function dedupSend<T extends { id: string; queued: boolean; forked?: boolean }>(sessionId: string, clientId: string | undefined, send: () => Promise<T>, now: () => number = Date.now): Promise<T> {
    if (!clientId) return send()
    const t = now()
    for (const [k, v] of dedup) if (t - v.at >= RESEND_GUARD_MS) dedup.delete(k)
    const key = JSON.stringify([sessionId, clientId])
    const kept = dedup.get(key)
    if (kept) return kept.p as Promise<T>
    const p = (async () => send())()
    dedup.set(key, { at: t, p })
    p.catch(() => { if (dedup.get(key)?.p === p) dedup.delete(key) })
    return p
  }

  // ------------------------------------------------------------ attachments, folders

  function attachedFiles(body: any, known: readonly string[] = []): string[] {
    return filesOf(body === null || body === undefined ? undefined : body.uploads, known)
  }

  /** The files a message carries, checked; `list` is the body's list under whatever name its route reads. */
  function filesOf(list: unknown, known: readonly string[] = []): string[] {
    if (list === undefined || list === null) return []
    if (!Array.isArray(list) || list.length > 10) throw refuse(400, 'upload_list_wrong', W.badAttachments)
    const dir = resolvePath(host.attachDir)
    const under = dir.endsWith('/') ? dir : dir + '/'
    const out: string[] = []
    for (const x of list) {
      if (typeof x !== 'string' || x === '') throw refuse(400, 'upload_list_wrong', W.badAttachments)
      const p = resolvePath(x)
      const ok = known.includes(p) || known.includes(x) || (p.startsWith(under) && p.length > under.length && host.attachmentFile(p))
      if (!ok) throw refuse(410, 'upload_missing', attachmentGone(machine()))
      out.push(p)
    }
    return out
  }

  /** The folder check: resolves the folder's full path or refuses. */
  function checkFolder(folder: unknown): string {
    if (typeof folder !== 'string' || folder === '') throw refuse(400, 'workspace_not_given', W.noProject)
    const full = host.allowedPath(folder) ?? (host.exists(folder) ? folder : null)
    if (!full || !host.isDir(full)) throw refuse(400, 'workspace_missing', W.badProject)
    return full
  }

  /** Change 9: the folder check run on [folder] gives exactly [full]; a folder it refuses is another folder. */
  function sameFolder(folder: unknown, full: string): boolean {
    if (typeof folder !== 'string' || folder === '') return false
    try {
      return checkFolder(folder) === full
    } catch (e) {
      if (isRefusal(e)) return false
      throw e
    }
  }

  // ------------------------------------------------------------ starting

  async function startSession(b: StartIn, files: string[], x: StartExtra): Promise<string> {
    // 1.
    const agent = b.engine
    const given = agent !== undefined && agent !== null
    if (given && agent !== 'claude' && agent !== 'codex') throw refuse(400, 'unknown_engine', W.badAgent)
    const codex = agent === 'codex' || (!given && !host.claudeHere() && host.codexInstalled())
    // 2.
    const prompt = b.prompt === undefined || b.prompt === null ? '' : String(b.prompt)
    if (prompt.trim() === '' && files.length === 0) throw refuse(400, 'words_missing', noPrompt(codex))
    // 3.
    let folder: unknown = b.workspacePath
    const np = asObject(b.createWorkspace)
    if (np.handle !== undefined && np.handle !== null && String(np.handle) !== '') {
      folder = host.createProject(String(np.handle), np.isRepo !== false).path
    }
    const full = checkFolder(folder)
    // 4.
    const guard = await host.folderOpens(full)
    if (guard) throw refuse(409, guard.code, guard.message)
    // Change 9: trusting the folder first, only with the client's confirm and only the session's own folder.
    if (b.trustWorkspace !== undefined && b.trustWorkspace !== null) {
      if (codex) throw refuse(409, 'engine_cannot', W.trustCodex)
      if (b.confirmRun !== true) throw refuse(403, 'confirm_run', W.trustConfirm)
      if (!sameFolder(b.trustWorkspace, full)) throw refuse(400, 'trust_elsewhere', W.trustElsewhere)
      await host.trustWorkspace(full)
    }
    const title = typeof x.title === 'string' ? x.title : undefined
    // 5. Codex.
    if (codex) {
      const mode = b.askMode === undefined || b.askMode === null ? 'read-only' : b.askMode
      if (!host.isCodexMode(mode)) throw refuse(400, 'ask_mode_wrong', W.badCodexMode)
      const text = (v: unknown) => (typeof v === 'string' && v.trim() !== '' ? v.trim() : null)
      const o: Parameters<SendHost['createCodexSession']>[0] = {
        cwd: full, prompt: host.withAttachments(prompt, files), model: text(b.llm), effort: text(b.depth), mode: String(mode),
      }
      const clientId = validClientId(b.sendRef)
      if (clientId) o.clientId = clientId
      if (title !== undefined) o.title = title
      return host.createCodexSession(o)
    }
    // 6. Claude Code.
    if (b.askMode === 'bypassPermissions' && host.bypassBlockedByRoot()) throw refuse(409, 'skip_asking_as_root', W.bypassRoot)
    let effort: string | null = null
    if (b.depth !== undefined && b.depth !== null && b.depth !== '') {
      if (!host.isClaudeEffort(b.depth)) throw refuse(400, 'depth_unknown', W.unknownEffort)
      effort = b.depth
    }
    // 7.
    const opts: Parameters<SendHost['createSharedTerminal']>[0] = {
      cwd: full,
      providerId: b.backendRef as string | undefined,
      model: b.llm as string | null | undefined,
      permissionMode: b.askMode as string | undefined,
      effort,
      prompt: host.withAttachments(prompt, files),
    }
    if (title !== undefined) opts.title = title
    if (await sharedTerminals()) {
      const withArgs = x.mcpArgs ? { ...opts, extraArgs: x.mcpArgs } : opts
      // Another provider's environment is the terminal's to give: only the subscription runs as a job.
      if (host.claudeAgentsOn() && noneOrAnthropic(b.backendRef)) return host.createAgentsJob(withArgs)
      return host.createSharedTerminal(withArgs)
    }
    await host.needSdk()
    return host.createRun(x.scheduled ? { ...opts, approvedMcpOnly: true } : opts)
  }

  // ------------------------------------------------------------ Claude Code's question

  function checkAsked(at: AskTyped, kind: 'model' | 'effort', confirmed: boolean): void {
    if (!at.asked) return
    const about = kind === 'model' ? 'switching models' : 'changing the effort level'
    const before = kind === 'model' ? 'switching' : 'changing the effort'
    if (at.stuck) throw refuse(409, 'occupied', `Claude Code’s question about ${about} didn’t close. Answer it in the terminal.`, { obstacle: OBSTACLE.waiting })
    if (at.answered === null || at.answered === undefined) {
      throw refuse(409, 'occupied', `Claude Code’s question about ${about} was answered in the terminal first. The ${kind} shows what it did in a moment.`, { obstacle: OBSTACLE.terminal_busy })
    }
    if (at.answered === 'no') {
      if (confirmed) throw refuse(409, 'occupied', `Claude Code’s question about ${about} didn’t take Yes, so the ${kind} stays as it was. Try again in a moment.`, { obstacle: OBSTACLE.terminal_busy })
      const title = typeof at.asked.title === 'string' ? at.asked.title : ''
      const warning = Array.isArray(at.asked.warning) ? at.asked.warning : []
      const words = [title.trim(), joinWarning(warning)].filter(w => w !== '').join(' ')
      throw refuse(409, 'confirm_switch', `Claude Code asked before ${before}, and the ${kind} stays as it was: ${words}`, { heading: title, caution: warning })
    }
  }

  /** The `occupied` refusal: what held the change back goes under `obstacle`, in its `Error.reason` row's word. */
  function busy(reason: string, message: string, more?: Record<string, unknown>) {
    return refuse(409, 'occupied', message, { obstacle: OBSTACLE[reason] ?? reason, ...more })
  }

  function askTypingRefusal(typed: KeysSent, kind: 'model' | 'effort') {
    switch (typed.reason) {
      case 'no_input': return busy('waiting', changeWaiting(kind))
      case 'busy_input': return busy('typing', typingWords(machine()), typeof typed.text === 'string' ? { unsentText: typed.text } : undefined)
      case 'not_started': return busy('starting', W.starting)
      default: return busy('terminal_busy', W.termDidntAnswer)
    }
  }

  /** The terminal steps shared by the model and the effort; resolves when Claude Code took the change. */
  async function typeChange(id: string, term: string, kind: 'model' | 'effort', command: string, confirmed: boolean): Promise<void> {
    if (host.pendingApproval(id)) throw busy('needs_answer', changeNeedsAnswer(kind))
    const at = await host.typeAsking(term, kind, command, confirmed)
    const typed = at?.typed
    if (!typed || !typed.ok) throw askTypingRefusal(typed ?? { ok: false }, kind)
    checkAsked(at, kind, confirmed)
  }

  function guardTerm(id: string, term: string | null | undefined, agentsJob: boolean): void {
    if (agentsJob && !term) throw busy('terminal_busy', W.bgDidntOpen)
    if (term && host.attachDrifted(term, id)) throw busy('terminal_busy', W.termShowsOther)
  }

  function appliesByState(id: string): Applies {
    const st = host.getSession(id)?.condition
    return st === WORKING || st === STARTING ? 'next_turn' : 'now'
  }

  // ------------------------------------------------------------ the model

  async function setSessionModel(id: string, body: any, term?: string | null, agentsJob: boolean = false): Promise<{ model: string | null; session: unknown; applies: Applies }> {
    const s = mustSession(id)
    if (term === undefined) term = host.termOf(id)
    const b = asObject(body)
    // 1.
    const raw = b.llm
    let wanted: string | null
    if (raw === null) wanted = null
    else if (typeof raw === 'string' && raw.trim() !== '') wanted = raw.trim() === 'default' ? null : raw.trim()
    else throw refuse(400, 'llm_unknown', W.unknownModel)

    // 2. Codex.
    if (host.isCodex(id)) {
      const models = (await host.codexModels()) ?? []
      const m = wanted === null ? models.find(x => x.isUsual) : models.find(x => x.setTo === wanted)
      if (!m) throw refuse(400, 'llm_unknown', W.codexNoModel)
      let effort: string | undefined
      if (typeof b.depth === 'string' && b.depth !== '') {
        if (!Array.isArray(m.thinkingLevels) || !m.thinkingLevels.includes(b.depth)) throw refuse(400, 'depth_unknown', codexNoEffort(m.handle))
        effort = b.depth
      }
      const applies = effort === undefined ? host.setCodexModel(id, m.setTo) : host.setCodexModel(id, m.setTo, effort)
      return { model: m.setTo, session: host.sessionView(id), applies }
    }

    // 3. Claude Code.
    const provider = host.getProvider(s.backendRef)
    const lists = (await host.listModels(provider.ref)) ?? []
    const options = lists[0]?.llms ?? []
    const opt = wanted === null
      ? options.find(x => x.setTo === null)
      : options.find(x => x.setTo === wanted || x.llm === wanted)
    if (!opt) throw refuse(400, 'llm_unknown', providerNoModel(provider.handle))
    const free = !!opt.cost && opt.cost.input === 0 && opt.cost.output === 0
    // `okToPay` is the model body's row for `confirmPaid`, and since Change 7 for `paid` too: the one yes.
    if (provider.ref !== 'anthropic' && !free && b.okToPay !== true) {
      throw refuse(409, 'paid_needs_ok', confirmPaid(provider.handle))
    }
    // 4.
    const value: string | null = opt.setTo ?? null
    const shown: string | null = opt.llm ?? opt.setTo ?? null
    const keep = () => {
      const m = host.getManaged(id)
      if (m && m.model !== value) host.saveManaged({ ...m, model: value })
    }

    // 5. Where it goes.
    let applies: Applies
    guardTerm(id, term, agentsJob)
    if (term) {
      await typeChange(id, term, 'model', `/model ${value ?? 'default'}`, b.okToSwitch === true)
      keep()
      applies = appliesByState(id)
    } else if (host.isSdk(id)) {
      keep()
      applies = host.runIsBusy(id) ? 'next_turn' : 'now'
    } else if (host.isLiveTerminal(id)) {
      throw refuse(409, 'tty_llm', notHeldTerminal('/model', machine()))
    } else {
      // Ended (or nothing runs it): its next run uses it.
      keep()
      remembered.set(id, value)
      applies = 'next_turn'
    }
    // 6.
    host.upsertSession(id, { llm: shown })
    return { model: shown, session: host.sessionView(id), applies }
  }

  // ------------------------------------------------------------ the effort

  async function setEffort(id: string, effort: unknown, confirmed: boolean, term: string | null, agentsJob: boolean): Promise<{ effort: string; session: unknown; applies: Applies }> {
    mustSession(id)
    if (!host.isClaudeEffort(effort)) throw refuse(400, 'depth_unknown', W.unknownEffort)
    let applies: Applies
    guardTerm(id, term, agentsJob)
    if (term) {
      await typeChange(id, term, 'effort', `/effort ${effort}`, confirmed)
      const m = host.getManaged(id)
      if (m && m.effort !== effort) host.saveManaged({ ...m, effort })
      applies = appliesByState(id)
      host.upsertSession(id, { depth: effort })
    } else if (host.isSdk(id)) {
      applies = host.setRunEffort(id, effort)
    } else if (host.isLiveTerminal(id)) {
      throw refuse(409, 'tty_depth', notHeldTerminal('/effort', machine()))
    } else {
      throw refuse(409, 'not_open', W.notOpenEffort)
    }
    host.noteEffortSet(id)
    return { effort, session: host.sessionView(id), applies }
  }

  // ------------------------------------------------------------ restarts and moves

  /** Restarts a terminal: closes it (its going away is on purpose) and starts the new one. */
  async function restartTerminal(id: string, s: SessionRec, term: string, start: () => string | Promise<string>): Promise<string> {
    const pid = (typeof s.pid === 'number' ? s.pid : null) ?? host.termChildPid(term) ?? null
    const pidBefore = s.pid
    host.markRestarting(id, pid, 60000)
    host.upsertSession(id, { pid: null })
    let closed: boolean
    try {
      closed = await host.endTermAndWait(term)
    } catch (e) {
      host.clearRestarting(id)
      host.upsertSession(id, { pid: pidBefore ?? null })
      throw e
    }
    if (!closed) {
      host.clearRestarting(id)
      host.upsertSession(id, { pid: pidBefore ?? null })
      throw refuse(409, 'tty_occupied', W.termDidntClose)
    }
    host.endSessionAgents(id)
    let started: string
    try {
      started = await start()
    } catch (e) {
      host.clearRestarting(id)
      host.upsertSession(id, { condition: ENDED, busyWith: null })
      throw e
    }
    host.markRestarting(id, pid, 15000)
    return started
  }

  /** The terminal the server holds for this session, unless it now shows another one. */
  function heldTerm(id: string): string | null {
    const t = host.termOf(id)
    return t && !host.attachDrifted(t, id) ? t : null
  }

  async function moveSession(id: string, providerId: string): Promise<{ id: string; forked: boolean }> {
    const s = mustSession(id)
    if (host.isCodex(id)) throw refuse(409, 'engine_cannot', W.unsupported)
    if (typeof providerId !== 'string' || providerId === '' || !host.findProvider(providerId)) throw refuse(404, 'backend_missing', noProvider(machine()))
    if (host.isRestarting(id)) throw refuse(409, 'occupied', W.moving)
    const m = host.getManaged(id)
    const current = m?.providerId || s.backendRef || 'anthropic'
    if (current === providerId) throw refuse(409, 'backend_unchanged', W.sameProvider)
    const st = s.condition
    const isBusy = st === WORKING || st === STARTING || host.runIsBusy(id)
      || (st === NEEDS_YOU && !(s.heldUp !== undefined && s.heldUp !== null && s.heldUp !== false && !host.pendingApproval(id)))
    if (isBusy) throw refuse(409, 'occupied', W.stillWorking)

    if (host.isSdk(id)) {
      host.setManagedProvider(id, providerId)
      host.upsertSession(id, { backendRef: providerId, llm: null, heldUp: null })
      return { id, forked: false }
    }
    const term = heldTerm(id)
    if (term && s.startedIn === OURS && m?.engine === 'term') {
      const started = await restartTerminal(id, s, term, () => host.createSharedTerminal({ cwd: s.workFolder, resume: id, providerId, permissionMode: comeBackMode(s) }))
      return { id: started, forked: false }
    }
    const shared = await sharedTerminals()
    if (term || (!ended(s) && host.isLiveTerminal(id))) {
      let newId: string
      if (shared) {
        const o: Parameters<SendHost['createSharedTerminal']>[0] = { cwd: s.workFolder, forkFrom: id, providerId, permissionMode: comeBackMode(s) }
        if (typeof s.heading === 'string') o.title = s.heading
        newId = host.createSharedTerminal(o)
      } else {
        newId = host.prepareFork(id, s.workFolder, providerId, s.heading ?? null)
      }
      return { id: newId, forked: true }
    }
    if (shared) {
      const it = host.createSharedTerminal({ cwd: s.workFolder, resume: id, providerId, permissionMode: comeBackMode(s) })
      return { id: it || id, forked: false }
    }
    takeOver(id, s, null)
    host.setManagedProvider(id, providerId)
    host.upsertSession(id, { backendRef: providerId, llm: null, heldUp: null })
    return { id, forked: false }
  }

  async function restartShared(id: string): Promise<void> {
    const s = mustSession(id)
    if (host.isCodex(id)) throw refuse(409, 'not_job_mode', W.notAgents)
    if (host.isRestarting(id)) throw refuse(409, 'occupied', W.restarting)
    const term = heldTerm(id)
    if (!term) {
      if (host.isLiveTerminal(id)) throw refuse(409, 'tty_showing', W.termOpen)
      throw refuse(409, 'not_open', W.notOpenRestart)
    }
    host.resolveSession(id)
    const o: Parameters<SendHost['createSharedTerminal']>[0] = { cwd: s.workFolder, resume: id }
    o.permissionMode = comeBackMode(s)
    const model = rememberedModel(id) ?? host.getManaged(id)?.model ?? null
    if (model) o.model = model
    await restartTerminal(id, s, term, () => host.createSharedTerminal(o))
    remembered.delete(id)
  }

  // ------------------------------------------------------------ resume with no message

  /** One resume at a time per session: a second call while one is under way waits for it and shares its outcome. */
  function resume(id: string): Promise<{ id: string; forked: boolean }> {
    const going = resuming.get(id)
    if (going) return going
    const p = resumeOnce(id).finally(() => { if (resuming.get(id) === p) resuming.delete(id) })
    resuming.set(id, p)
    return p
  }

  async function resumeOnce(id: string): Promise<{ id: string; forked: boolean }> {
    const s = mustSession(id)
    if (host.switchedTo(id)) return { id, forked: false }
    if (host.isCodex(id)) { await host.resumeCodex(id); return { id, forked: false } }
    if (!ended(s)) { host.undelete(id); return { id, forked: false } }
    const idle = () => host.upsertSession(id, { condition: IDLE, busyWith: null, recentTime: host.now() })
    if (host.isSdk(id)) { settleSdkMode(id, s); host.undelete(id); idle(); return { id, forked: false } }
    if (folderIsGone(s)) throw refuse(409, 'folder_gone', folderGone(machine(), s.workFolder))
    if (!(await sharedTerminals())) {
      host.undelete(id)
      await host.needSdk()
      takeOver(id, s, rememberedModel(id) ?? null)
      remembered.delete(id)
      idle()
      return { id, forked: false }
    }
    if (jobAllowed(id, s) && await host.ranAsJob(s.transcriptPath)) {
      host.undelete(id)
      const runsAs = await resumeAsJob(id, s)
      return { id: runsAs, forked: runsAs !== id }
    }
    host.undelete(id)
    const o: Parameters<SendHost['createSharedTerminal']>[0] = { cwd: s.workFolder, resume: id }
    const model = rememberedModel(id) ?? host.getManaged(id)?.model ?? null
    if (model) o.model = model
    o.permissionMode = comeBackMode(s)
    const runsAs = host.createSharedTerminal(o) || id
    remembered.delete(id)
    return { id: runsAs, forked: runsAs !== id }
  }

  // ------------------------------------------------------------ scheduled starts

  /** `ns` is a scheduled message's new session in the wire's names (the `DeferredItem.newSession` rows). */
  function checkScheduledStart(ns: any, confirmed: boolean): any {
    if (ns === null || typeof ns !== 'object' || typeof ns.directory !== 'string') return ns
    const pm = ns.askMode
    if (pm !== undefined && pm !== null) {
      const ok = ns.engine === 'codex' ? host.isCodexMode(pm) : typeof pm === 'string' && SCHEDULED_CLAUDE_MODES.includes(pm)
      if (!ok) throw refuse(400, 'ask_mode_wrong', W.badMode)
      if (ns.engine !== 'codex' && pm === 'bypassPermissions') {
        if (confirmed !== true) throw refuse(403, 'confirm_run', W.confirmRun)
        if (host.bypassBlockedByRoot()) throw refuse(409, 'skip_asking_as_root', W.bypassRoot)
      }
    }
    const full = checkFolder(ns.directory)
    return { ...ns, directory: full }
  }

  // ------------------------------------------------------------ small ones

  function continuesIn(id: string): string {
    const to = host.clearedTo(id)
    if (to && to !== id) {
      const there = host.getSession(to)
      const here = host.getSession(id)
      if (there && !ended(there) && here && ended(here)) return to
    }
    return id
  }

  function tooLate(id: string): void {
    host.putEvent(id, { ref: 'n:' + randomUUID(), category: 'heads_up', stamp: host.now(), content: W.tooLate, mood: 'plain' })
  }

  // ------------------------------------------------------------ /clear and commands with words

  /** Looks (80 × 100 ms, scanning the terminals each time) until clearedTo(id) moves; true when it did. */
  async function waitForClear(id: string): Promise<boolean> {
    for (let i = 0; i < CLEAR_LOOKS; i++) {
      if (i > 0) await sleep(CLEAR_LOOK_MS)
      host.scanTerms()
      const to = host.clearedTo(id)
      if (to && to !== id) return true
    }
    return false
  }

  async function clearThenFollow(id: string, command: string, clientId?: string): Promise<Delivered> {
    host.noteCleared(id)
    let r: Delivered
    try {
      r = await promptOrHold(id, command, clientId)
    } catch (e) {
      host.unnoteCleared(id)
      throw e
    }
    if (r.queued || r.heldId) return r
    host.noteCleared(r.id)
    await waitForClear(r.id)
    return { ...r, id: host.clearedTo(r.id) || r.id }
  }

  async function commandThenWords(id: string, split: { command: string; words: string }, replace: boolean, clientId?: string): Promise<Delivered> {
    const { command, words } = split
    const cr: Delivered = replace ? await promptSession(id, command, { replace: true }) : await promptOrHold(id, command)
    const withFork = (r: Delivered): Delivered => (cr.forked ? { ...r, forked: true } : r)
    if (cr.heldId) return held(id, words, clientId)
    let there = cr.id
    if (CLEARS.has(command.trim())) {
      host.noteCleared(cr.id)
      const moved = await waitForClear(cr.id)
      if (!moved && !host.termOf(cr.id)) return withFork(held(cr.id, words, clientId))
      there = host.clearedTo(cr.id) || cr.id
    }
    try {
      return withFork(await promptOrHold(there, words, clientId))
    } catch (e) {
      // The command has run: its words are never handed back to be sent with it again.
      if (isRefusal(e) && e.code !== 'moved_on') return withFork(held(there, words, clientId))
      throw e
    }
  }

  // ------------------------------------------------------------ routes

  async function routeNew(call: Exchange): Promise<void> {
    const body = asObject(await call.body())
    const files = filesOf(body.uploads)
    const id = await startSession(body, files, {})
    // The dictation mark's key is `inputMethod` (Change 6); its value is passed as it came.
    host.noteInbound({ deviceId: call.deviceId, admin: call.admin }, body.inputMethod)
    answer(call.res, 200, { chat: host.sessionView(id) })
  }

  async function routePrompt(call: Exchange, id: string, kind: 'prompt' | 'continue'): Promise<void> {
    mustSession(id)
    const body = asObject(await call.body())
    let raw: string
    let files: string[] = []
    let afterLimit = false
    if (kind === 'continue') {
      afterLimit = body.cause === 'cap_hit'
      if (afterLimit && host.isCodex(id)) throw refuse(409, 'engine_cannot', W.unsupported)
      raw = afterLimit ? host.continueText(id) : W.continueText
    } else {
      raw = typeof body.content === 'string' ? body.content : ''
      files = attachedFiles(body)
    }
    if (raw.trim() === '' && files.length === 0) throw refuse(400, 'nothing_given', W.empty)
    const text = host.withAttachments(raw.trim(), files)
    // Both bodies name the send `sendRef` (the say body since Change 4, the proceed body since Change 7).
    const clientId = validClientId(body.sendRef)
    const replace = body.overwrite === true
    const hold = body.park === true
    const r: Delivered = await dedupSend<Delivered>(id, clientId, async () => {
      if (kind === 'continue') return promptSession(id, text, { afterLimit, clientId })
      const at = continuesIn(id)
      const split = files.length === 0 ? host.splitCommand(text) : null
      if (split && typeof split.command === 'string' && typeof split.words === 'string' && split.words.trim() !== '') {
        return commandThenWords(at, split, replace, clientId)
      }
      if (hold && !replace && CLEARS.has(text)) return clearThenFollow(at, text, clientId)
      if (hold && !replace) return promptOrHold(at, text, clientId)
      return promptSession(at, text, { replace, clientId })
    })
    if (kind === 'prompt') host.noteInbound({ deviceId: call.deviceId, admin: call.admin }, body.inputMethod)
    const out: Record<string, unknown> = { chat: host.sessionView(r.id) }
    if (r.forked !== undefined) out.branchedOff = r.forked
    out.addedToUpcoming = r.queued
    if (r.heldId) { out.wasParked = true; out.parkedRef = r.heldId }
    answer(call.res, 200, out)
  }

  async function routeChange(call: Exchange, id: string, kind: 'model' | 'effort' | 'provider'): Promise<void> {
    const s = mustSession(id)
    const codex = host.isCodex(id)
    if (kind === 'provider' && codex) throw refuse(409, 'engine_cannot', W.unsupported)
    if (call.method !== 'POST') throw refuse(405, 'wrong_verb', methodWords[kind]!)
    if (kind === 'effort' && codex) throw refuse(409, 'engine_cannot', W.unsupported)
    const body = asObject(await call.body())
    if (kind === 'provider') {
      const r = await moveSession(id, typeof body.backendRef === 'string' ? body.backendRef : '')
      answer(call.res, 200, { chat: host.sessionView(r.id), branchedOff: r.forked })
      return
    }
    let term = host.termOf(id)
    let job = false
    if (host.claudeAgentsOn() && (!term || host.attachDrifted(term, id))) {
      const j = host.agentJobOf(id)
      if (j) {
        job = true
        term = await host.attachAgentsTerm(id, s.workFolder, j)
      }
    }
    if (kind === 'model') {
      const r = await setSessionModel(id, body, term ?? null, job)
      answer(call.res, 200, { llm: r.model, chat: r.session, takesEffect: WIRE_APPLIES[r.applies] ?? r.applies })
      return
    }
    // The effort body's yes to Claude Code's question is `okToSwitch` (Change 7).
    const r = await setEffort(id, body.depth, body.okToSwitch === true, term ?? null, job)
    answer(call.res, 200, { depth: r.effort, chat: r.session, takesEffect: WIRE_APPLIES[r.applies] ?? r.applies })
  }

  const routes: Route = async (call: Exchange) => {
    const path = call.path
    if (path === NEW_CHAT_PATH) {
      if (call.method !== 'POST') return false
      await routeNew(call)
      return true
    }
    const m = ROUTE.exec(path)
    if (!m) return false
    const id = m[1]!
    const what = m[2]!
    switch (what) {
      case 'say':
        await routePrompt(call, id, 'prompt')
        return true
      case 'proceed':
        await routePrompt(call, id, 'continue')
        return true
      case 'llm':
        await routeChange(call, id, 'model')
        return true
      case 'depth':
        await routeChange(call, id, 'effort')
        return true
      case 'backend':
        await routeChange(call, id, 'provider')
        return true
      case 'pick-up': {
        if (call.method !== 'POST') return false
        const r = await resume(id)
        answer(call.res, 200, { chat: host.sessionView(r.id), branchedOff: r.forked })
        return true
      }
    }
    return false
  }

  // ------------------------------------------------------------ lent

  const heldOps: Sending['heldOps'] = {
    ready: heldReady,
    async send(id, prompt, clientId) {
      await promptSession(id, prompt, { clientId: clientId ?? undefined, noFork: true, typeOnly: true })
    },
    changed(id) {
      if (host.getSession(id)) host.upsertSession(id, {})
    },
    unsent(id, u) {
      // The held line's report keeps the host's names; the notice carries it under the `Unsent` rows.
      host.putEvent(id, {
        ref: 'n:' + randomUUID(), category: 'heads_up', stamp: host.now(), content: u.text,
        mood: u.reason === 'returned' ? 'alert' : 'plain',
        notDelivered: { cause: WIRE_UNSENT_REASON[u.reason] ?? u.reason, drafts: (Array.isArray(u.prompts) ? u.prompts : []).map(wireDraft) },
      })
    },
  }

  const deferredOps: Sending['deferredOps'] = {
    current: (id) => continuesIn(host.wentOn(id)),
    send: (id, text) => promptSession(deferredOps.current(id), text, { noFork: true }),
    start: (o) => startSession(
      { engine: o.agent, workspacePath: o.folder, askMode: o.permissionMode, prompt: o.prompt },
      [],
      { title: o.title, scheduled: true, ...(o.mcpArgs ? { mcpArgs: o.mcpArgs } : {}) },
    ),
  }

  function onBroadcast(msg: any): void {
    if (!msg || typeof msg !== 'object') return
    if (msg.topic === 'permit.settled' && typeof msg.chatRef === 'string') host.kickHeld(msg.chatRef)
    else if (msg.topic === 'chat.changed' && msg.chat && typeof msg.chat.ref === 'string') host.kickHeld(msg.chat.ref)
  }

  return {
    routes,
    promptSession,
    promptOrHold,
    heldReady,
    dedupSend,
    moveSession,
    setSessionModel,
    restartShared,
    checkScheduledStart,
    attachedFiles,
    continuesIn,
    tooLate,
    sharedTerminals,
    heldOps,
    deferredOps,
    onBroadcast,
  }
}
