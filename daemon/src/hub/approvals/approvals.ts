// The approvals waiting on the person: open, answer, settle elsewhere, time out, hand back, log.
// Starts no process, reads no file, no environment, no network: everything comes from the host.

import { randomUUID } from 'node:crypto'
import type {
  Ruling, Permit, PermitAsk, Approvals, ApprovalsHost, AwayRule, HandedBackAsk,
} from './contract.ts'

export type {
  AlwaysScope, RuleValue, AlwaysChoice, Why, Permit as Approval, PermitAsk as ApprovalAsk, AwayRule, Ruling as Answer, HandedBackAsk,
  ApprovalsHost, Approvals,
} from './contract.ts'

export const ABSENT_MS = 600_000
export const ABSENT_TEXT =
  "The user didn't respond within 10 minutes and is probably away from their phone. Don't retry or work around this. Stop here and wait until they come back."
export const CHAT_TOOLS: readonly string[] = Object.freeze(['WebFetch', 'WebSearch', 'Read', 'Glob', 'Grep', 'LS'])
export const HANDED_BACK = Object.freeze({
  terminal: 'Still waiting for your answer: the question is now in the session’s terminal. Open the terminal to answer it.',
  card: 'Still waiting for your answer below.',
})

const CODEX_PAUSED =
  'Paused: nobody answered for 10 minutes, so Hypernova said no and stopped Codex until you’re back.'
const CLAUDE_PAUSED =
  'Paused: nobody answered for 10 minutes, so Hypernova said no and asked Claude to wait for you.'

/** Looks in a row without the dialog that settle it. */
const LOOKS_GONE = 2
/** Shortest on-screen command (after a trailing ellipsis is removed) taken as a cut prefix. */
const MIN_CUT_PREFIX = 20

type By = 'phone' | 'mac' | 'terminal' | 'timeout'
/** Who settled an ask, as permit.settled's actor says it ({t:"approval.resolved"}.by rows). */
const WIRE_ACTOR: Record<By, 'handset' | 'computer' | 'tty' | 'timed_out'> = {
  phone: 'handset', mac: 'computer', terminal: 'tty', timeout: 'timed_out',
}

type Open = {
  approval: Permit
  toolUseId: string | null
  rule: AwayRule
  timer: ReturnType<typeof setTimeout> | null
  resolve: (a: Ruling) => void
  unlisten: (() => void) | null
  seenOnScreen: boolean
  looksWithout: number
}

type HandBackNotice = {
  id: string
  ts: number
  text: string
  seen: boolean
  looksWithout: number
}

const id8 = (s: string): string => s.slice(0, 8)

// The log is not the wire: it keeps the words it had before the wire's rename.
const LOG_KIND: Record<Permit['category'], string> = { call: 'tool', inquiry: 'question', proposal: 'plan' }
const LOG_DECISION: Record<Ruling['verdict'], string> = {
  allow: 'allow', refuse: 'deny', remember: 'always', chat: 'session', timed_out: 'timeout', terminal: 'terminal',
}
const norm = (s: string): string => s.replace(/\s+/g, ' ').trim()

/** Whether the terminal's dialog (null command: one showing none) is the one for this approval's input. */
export function dialogMatches(input: Record<string, unknown>, dialogCommand: string | null): boolean {
  const mine = input.command
  if (typeof mine !== 'string') return dialogCommand === null
  if (dialogCommand === null) return false
  const a = norm(mine)
  const d = norm(dialogCommand)
  if (a === d) return true
  const cut = d.endsWith('…') ? d.slice(0, -1).trimEnd() : d
  return cut.length >= MIN_CUT_PREFIX && a.startsWith(cut)
}

export function openApprovals(host: ApprovalsHost): Approvals {
  const open = new Map<string, Open>() // insertion order = the order they opened
  const allowedTools = new Map<string, Set<string>>()
  const alwaysRules = new Map<string, Set<string>>()
  const handedBack = new Map<string, HandedBackAsk[]>()
  const notices = new Map<string, HandBackNotice>()

  const isCodex = (sessionId: string): boolean => host.getSession(sessionId)?.engine === 'codex'
  const openOf = (sessionId: string): Open[] => [...open.values()].filter(o => o.approval.chatRef === sessionId)

  const addTo = (m: Map<string, Set<string>>, s: string, values: Iterable<string>): void => {
    let set = m.get(s)
    if (!set) { set = new Set(); m.set(s, set) }
    for (const v of values) set.add(v)
  }

  // ---- the hand-back notice -------------------------------------------------

  const putNotice = (sessionId: string, n: HandBackNotice): void => {
    host.putEvent(sessionId, { id: n.id, kind: 'notice', ts: n.ts, text: n.text, tone: 'info' })
  }

  const dropNotice = (sessionId: string): void => {
    const n = notices.get(sessionId)
    handedBack.delete(sessionId)
    if (!n) return
    notices.delete(sessionId)
    host.dropEvent(sessionId, n.id)
  }

  const handBack = (sessionId: string, ask: HandedBackAsk): void => {
    const list = handedBack.get(sessionId) ?? []
    list.push(ask)
    handedBack.set(sessionId, list)
    let n = notices.get(sessionId)
    if (!n) {
      n = { id: `n:${randomUUID()}`, ts: Date.now(), text: HANDED_BACK.terminal, seen: false, looksWithout: 0 }
      notices.set(sessionId, n)
    }
    putNotice(sessionId, n)
  }

  /** Drop the session's handed-back asks `settled` picks; the notice goes when none are left. */
  const settleAsks = (sessionId: string, settled: (a: HandedBackAsk) => boolean): void => {
    const list = handedBack.get(sessionId)
    if (!list) return
    const left = list.filter(a => !settled(a))
    if (left.length === list.length) return
    if (left.length === 0) dropNotice(sessionId)
    else handedBack.set(sessionId, left)
  }

  // ---- the one close ---------------------------------------------------------

  const close = (id: string, ans: Ruling, by: By, how?: string): boolean => {
    const o = open.get(id)
    if (!o) return false
    const a = o.approval
    const s = a.chatRef
    const now = Date.now()

    // 1. no longer open
    open.delete(id)
    if (o.timer !== null) clearTimeout(o.timer)
    if (o.unlisten) o.unlisten()

    // 2. the log line: codes only
    const logHow = how ?? (by === 'timeout' ? (o.rule === 'deny' ? 'timeout_denied' : 'timeout_handed_back') : by)
    const logDecision = by === 'terminal' ? 'unknown' : (LOG_DECISION[ans.verdict] ?? 'unknown')
    host.log(`approval closed ${id8(id)} in ${id8(s)}: ${logHow}, ${logDecision}, after ${Math.round((now - a.madeTime) / 1000)}s`)

    // 3. the tool's clock starts now
    if (o.toolUseId !== null) {
      const tev = host.eventOf(s, o.toolUseId)
      if (tev && tev.kind === 'tool') tev.ts = now
    }

    // 4. the event's resolution and the broadcast
    // wire words: {t:"approval.resolved"}.decision rows allow -> grant, deny -> refuse (Change 3), unknown -> unclear (Change 4);
    // events keep the transcript reader's names inside the server (Change 2): allow, deny, timeout, terminal
    let decision: 'grant' | 'refuse' | 'unclear'
    let resolution: 'allow' | 'deny' | 'terminal' | 'timeout'
    if (by === 'timeout') {
      if (o.rule === 'deny') { decision = 'refuse'; resolution = 'timeout' }
      else { decision = 'unclear'; resolution = 'terminal' }
    } else if (by === 'terminal') {
      decision = 'unclear'; resolution = 'terminal'
    } else if (ans.verdict === 'allow' || ans.verdict === 'remember' || ans.verdict === 'chat') {
      decision = 'grant'; resolution = 'allow'
    } else if (ans.verdict === 'refuse') {
      decision = 'refuse'; resolution = 'deny'
    } else {
      // a person's answer that is neither yes nor no ("terminal"/"timed_out"): never an allow
      decision = 'unclear'; resolution = 'terminal'
    }
    const evId = `a:${id}`
    const ev = host.eventOf(s, evId)
    if (ev) {
      ev.resolution = resolution
      host.emitEvent(s, evId)
    }
    // {t:"approval.resolved"}.by rows: phone -> handset, mac -> computer, terminal -> tty, timeout -> timed_out (Change 4)
    host.broadcast({ topic: 'permit.settled', ref: id, chatRef: s, verdict: decision, actor: WIRE_ACTOR[by] })

    // 5. what a timeout does
    if (by === 'timeout') {
      if (o.rule === 'deny') {
        if (a.category === 'call') host.noteBlocked(s, { tool: a.function, input: a.toolArgs, reason: 'away', toolUseId: o.toolUseId })
        host.upsertSession(s, { pausedAway: true })
        host.notice(s, isCodex(s) ? CODEX_PAUSED : CLAUDE_PAUSED, 'warn')
      } else {
        handBack(s, { toolUseId: o.toolUseId, agentId: a.workerRef })
      }
    }

    // 6. the session's state
    const others = openOf(s).length
    if (others > 0) {
      host.upsertSession(s, {})
    } else {
      const sess = host.getSession(s)
      if (sess) {
        if (sess.condition === 'your_turn') {
          const idle = host.mainIdle(s) && host.backgroundRunning(s)
          host.setState(s, idle ? 'resting' : 'busy', sess.busyWith)
        } else {
          host.upsertSession(s, {})
        }
      }
    }

    // 7. the promise
    try {
      o.resolve(ans)
    } catch (err) {
      host.log('approval resolve failed', err)
    }
    return true
  }

  const settledElsewhere = (id: string, how: string): boolean => close(id, { verdict: 'terminal' }, 'terminal', how)

  // ---- opening ---------------------------------------------------------------

  const requestApproval = (ask: PermitAsk, toolUseId: string | null, signal?: AbortSignal, away?: AwayRule): Promise<Ruling> => {
    const s = ask.chatRef
    if (ask.category === 'call' && allowedTools.get(s)?.has(ask.function)) {
      host.log(`approval not asked in ${id8(s)}: ${ask.function} allowed for the session`)
      return Promise.resolve({ verdict: 'chat' })
    }
    if (ask.category === 'call' && host.takeRetryGrant(s, ask.function, ask.toolArgs)) {
      host.log(`approval not asked in ${id8(s)}: ${ask.function} allowed by Allow & retry`)
      return Promise.resolve({ verdict: 'allow' })
    }

    const rule: AwayRule = away ?? (isCodex(s) ? 'deny' : 'terminal')
    const now = Date.now()
    const approval: Permit = {
      ref: randomUUID(),
      chatRef: s,
      madeTime: now,
      lapseTime: rule === 'never' ? null : now + ABSENT_MS,
      autoDeny: rule === 'deny',
      category: ask.category,
      function: ask.function,
      gist: ask.gist,
      toolArgs: ask.toolArgs,
      cause: ask.cause,
      canRemember: ask.canRemember,
      alwaysRules: ask.canRemember ? [...(ask.alwaysRules ?? [])] : [],
      alwaysScope: ask.canRemember ? (ask.alwaysScope ?? null) : null,
      because: ask.category === 'call' ? (ask.because ?? null) : null,
      canForChat: ask.category === 'call' && CHAT_TOOLS.includes(ask.function),
      inquiries: ask.inquiries,
      proposal: ask.proposal,
      workerRef: ask.workerRef ?? null,
      workerCaption: ask.workerCaption ?? null,
    }
    const id = approval.ref

    let resolveFn!: (a: Ruling) => void
    const promise = new Promise<Ruling>(r => { resolveFn = r })
    const o: Open = {
      approval, toolUseId, rule, timer: null, resolve: resolveFn, unlisten: null, seenOnScreen: false, looksWithout: 0,
    }

    // 1. the timer
    if (rule !== 'never') o.timer = setTimeout(() => { close(id, { verdict: 'timed_out' }, 'timeout') }, ABSENT_MS)
    // 2. held as open, and the log line
    open.set(id, o)
    const what = approval.category === 'call' ? `tool ${approval.function}` : LOG_KIND[approval.category]
    const who = approval.workerRef !== null ? 'an agent' : 'main agent'
    host.log(`approval opened ${id8(id)} in ${id8(s)}: ${what}, ${who}, call ${toolUseId !== null ? 'paired' : 'not paired'}`)
    // 3. its event
    host.putEvent(s, { id: `a:${id}`, kind: 'approval', ts: now, approvalId: id, summary: approval.gist, resolution: null })
    // 4. the session needs the person
    host.setState(s, 'your_turn', approval.gist)
    // 5. the phones
    host.broadcast({ topic: 'permit.opened', permit: approval })
    // 6. a hang-up
    if (signal) {
      if (signal.aborted) {
        settledElsewhere(id, 'hung_up')
      } else if (open.has(id)) {
        const onAbort = (): void => { settledElsewhere(id, 'hung_up') }
        signal.addEventListener('abort', onAbort, { once: true })
        o.unlisten = () => signal.removeEventListener('abort', onAbort)
      }
    }
    return promise
  }

  // ---- answering -------------------------------------------------------------

  const answerApproval = (id: string, ans: Ruling, by: 'phone' | 'mac'): boolean => {
    const o = open.get(id)
    if (ans.verdict === 'chat') {
      if (!o || !o.approval.canForChat) return close(id, { ...ans, verdict: 'allow' }, by)
      const { chatRef: s, function: toolName } = o.approval
      addTo(allowedTools, s, [toolName])
      const first = close(id, ans, by)
      for (const other of openOf(s)) {
        if (other.approval.category === 'call' && other.approval.function === toolName) close(other.approval.ref, ans, by)
      }
      return first
    }
    if (ans.verdict === 'remember' && ans.always?.scope === 'session' && o) {
      const given = ans.always.rules
      const rules = given && given.length > 0 ? given.map(r => host.ruleString(r)) : o.approval.alwaysRules
      addTo(alwaysRules, o.approval.chatRef, rules)
    }
    return close(id, ans, by)
  }

  const allowSeveral = (sessionId: string, ids: string[], by: 'phone' | 'mac'): { allowed: string[]; gone: string[] } | null => {
    for (const id of ids) {
      const o = open.get(id)
      if (o && (o.approval.chatRef !== sessionId || o.approval.category !== 'call')) return null
    }
    const allowed: string[] = []
    const gone: string[] = []
    for (const id of new Set(ids)) {
      if (close(id, { verdict: 'allow' }, by)) allowed.push(id)
      else gone.push(id)
    }
    return { allowed, gone }
  }

  // ---- settled elsewhere -----------------------------------------------------

  const resolveSession = (sessionId: string, mainOnly = false, why = 'moved_on'): void => {
    for (const o of openOf(sessionId)) {
      if (mainOnly && o.approval.workerRef !== null) continue
      settledElsewhere(o.approval.ref, why)
    }
    settleAsks(sessionId, a => !mainOnly || a.agentId === null)
  }

  const resolveByToolUse = (toolUseId: string): void => {
    for (const o of [...open.values()]) {
      if (o.toolUseId === toolUseId) settledElsewhere(o.approval.ref, 'tool_ran')
    }
    for (const s of [...handedBack.keys()]) settleAsks(s, a => a.toolUseId === toolUseId)
  }

  const noteDialogOnScreen = (sessionId: string, dialog: { command: string | null } | null): void => {
    for (const o of openOf(sessionId)) {
      if (o.approval.category !== 'call') continue
      if (dialog && dialogMatches(o.approval.toolArgs, dialog.command)) {
        o.seenOnScreen = true
        o.looksWithout = 0
      } else if (o.seenOnScreen) {
        o.looksWithout++
        if (o.looksWithout >= LOOKS_GONE) settledElsewhere(o.approval.ref, 'dialog_closed')
      }
    }
  }

  const noteTermDialog = (sessionId: string, dialog: boolean, card: boolean): void => {
    const n = notices.get(sessionId)
    if (!n) return
    if (dialog) {
      n.seen = true
      n.looksWithout = 0
      if (card && n.text !== HANDED_BACK.card) {
        n.text = HANDED_BACK.card
        putNotice(sessionId, n)
      }
    } else if (n.seen) {
      n.looksWithout++
      if (n.looksWithout >= LOOKS_GONE) dropNotice(sessionId)
    }
  }

  const settleHandBack = (sessionId: string, answered: (a: HandedBackAsk) => boolean): void => {
    if (!notices.has(sessionId) && !handedBack.has(sessionId)) return
    const left = (handedBack.get(sessionId) ?? []).filter(a => !answered(a))
    if (left.length === 0) dropNotice(sessionId)
    else handedBack.set(sessionId, left)
  }

  // ---- allowed for the session ----------------------------------------------

  const forgetSessionAllowed = (sessionId: string): void => {
    allowedTools.delete(sessionId)
    alwaysRules.delete(sessionId)
  }

  return {
    requestApproval,
    answerApproval,
    allowSeveral,
    pendingApprovals: () => [...open.values()].map(o => ({ ...o.approval })),
    pendingIdsOf: (s) => openOf(s).map(o => o.approval.ref),
    hasPending: (s) => openOf(s).length > 0,
    hasPairedDevice: () => host.deviceCount() > 0,
    resolveSession,
    resolveByToolUse,
    noteDialogOnScreen,
    noteTermDialog,
    settleHandBack,
    sessionEnded: (s) => dropNotice(s),
    allowedForSession: (s, tool) => allowedTools.get(s)?.has(tool) ?? false,
    sessionAllowedTools: (s) => [...(allowedTools.get(s) ?? [])],
    sessionAlwaysRules: (s) => [...(alwaysRules.get(s) ?? [])],
    forgetSessionAllowed,
    carryAllowed: (from, to) => {
      const tools = allowedTools.get(from)
      const rules = alwaysRules.get(from)
      if (tools && tools.size > 0) addTo(allowedTools, to, tools)
      if (rules && rules.size > 0) addTo(alwaysRules, to, rules)
      if (from !== to) forgetSessionAllowed(from)
    },
    sessionRule: (tool) => [{ type: 'addRules', rules: [{ toolName: tool }], behavior: 'allow', destination: 'session' }],
  }
}
