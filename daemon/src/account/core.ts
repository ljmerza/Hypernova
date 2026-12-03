// The Claude account record, other providers' statuses, the status check, and signing in from the phone.

import { execFile } from 'node:child_process'
import type {
  AccountHandle, AccountHost, IdentityReason, IdentityState, AccountView, HoldUp, Obstacle, BackendsMessage, IdentityMessage,
  KeptAccount, Cap, CapAlert, Method, BackendState, BackendStatus, SignInPlace, SignInWay, SignInWhere, StatusResult, Timing,
} from './contract.ts'
import {
  answerBelowPrompt, betterAddress, countNotAccepted, findSignInPage, isNewSignIn, isRefusedAnswer, pageState, parseStatusOutput,
} from './signin-reading.ts'
import { readLoginExpiry } from './status-expiry.ts'
import { ERROR_CODE, accountView, methodFromWay, whereFromPlace, type KeptLogin } from './wire.ts'

export type * from './contract.ts'

export const DEFAULT_TIMING: Timing = {
  lookMs: 400, codeWaitMs: 8000, codeRetryMs: 250, keyGapMs: 250, signInMs: 600000,
  checkGapMs: 10000, recheckMs: 1800000, tickMs: 30000, lateOpenMs: 4000, dailyMs: 86400000,
}

const SECOND = 1000
const MINUTE = 60 * SECOND
const SIXTY_MINUTES = 60 * MINUTE
const LIMIT_UNKNOWN_RESET_MS = 6 * SIXTY_MINUTES
const OLD_NEWS_MS = 30 * MINUTE
const SAME_RESET_MS = 120 * SECOND
const REPLY_WRITE_GAP_MS = 60 * SECOND
const NOTICE_SLACK_MS = 60 * SECOND
const LOGIN_CHECK_MS = 10 * MINUTE
const BACKEND_CAP_MS = 3 * SIXTY_MINUTES
const BACKEND_DOWN_MS = 10 * MINUTE
const PROVIDER_FRESH_MS = 30 * MINUTE
const STATUS_TIMEOUT_MS = 10 * SECOND
const STATUS_MAX_BUFFER = 1024 * 1024
const RESTART_BUDGET = 3
const MAX_CODE = 2048

const CONDITIONS: readonly IdentityState[] = ['ok', 'limited', 'no_credit', 'logged_out', 'no_subscription', 'on_hold', 'unknown']

const MSG_CODE_AGAIN = 'That code didn’t work. Copy it again from the sign-in page.'
const MSG_STARTED_OVER = 'That code didn’t work, so the sign-in started over. Open the sign-in page again and copy the new code.'
const MSG_NO_LOGIN = 'No sign-in is running. Start it again.'
const MSG_BAD_CODE = 'That doesn’t look like a sign-in code. Copy it again.'
const MSG_NOT_WHOLE = 'That isn’t the whole code. Copy it again from the sign-in page.'
const MSG_OTHER_SIGNIN = 'That code is from another sign-in. Open the sign-in page again and copy the code it shows now.'
const MSG_ON_ITS_WAY = 'A code is already on its way. Wait a moment.'
const MSG_NOT_READY = 'The sign-in isn’t ready for a code yet. Try again in a moment.'
const MSG_NOT_ANSWERING = 'The sign-in isn’t answering. Start it again.'
const MSG_DIDNT_FINISH = 'The sign-in didn’t finish. Try again.'
const MSG_TIMED_OUT = 'The sign-in timed out. Try again.'
const MSG_REFUSED_AGAIN = 'That code didn’t work either. Start the sign-in again.'
const MSG_SIGNED_IN_BUT = 'Signed in, but Claude still can’t use this account.'

// The account as this piece keeps it, in memory and in the file: today's names and words (Change 5).
type IdentityNow = KeptAccount
type Spell = { state: IdentityState; reason: IdentityReason | null; limit: Cap; text: string | null; since: number | null; sessionId: string | null }
type KeptProvider = { state: BackendState; text: string; since: number; until?: number | null; resetsAt?: number | null; budget?: boolean }
type StateFile = {
  account: IdentityNow
  okAt: number
  replyAt: number
  clearedAt: number
  byCheck: boolean
  under: Spell | null
  providers: Record<string, KeptProvider>
}

type SignIn = {
  id: string
  pid: number | null
  where: SignInWhere
  method: Method
  startedAt: number
  deadline: number
  view: KeptLogin        // today's words; turned into the wire's only in view()
  restarts: number
  again: boolean
  timedOut: boolean
  cancelled: boolean
  exited: boolean
  opened: boolean
  codeBusy: boolean      // a code is being typed (enterCode is running)
  codeTyped: boolean     // a code went in and its answer is awaited or known
  answer: string | null  // what the program printed below its prompt after the code
  notAccepted: number    // "Invalid code" / "not from this sign-in" seen on the screen when the code was typed
}

export type CodedError = Error & { status: number; code: string }

// The codes clients see are the wire's (Change 5): ERROR_CODE maps today's to them.
function refusal(status: number, code: keyof typeof ERROR_CODE, message: string): CodedError {
  const e = new Error(message) as CodedError
  e.status = status
  e.code = ERROR_CODE[code]
  return e
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

function positiveOrNull(v: unknown): number | null {
  return typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : null
}

function finiteOr0(v: unknown): number {
  return typeof v === 'number' && Number.isFinite(v) ? v : 0
}

function isState(v: unknown): v is IdentityState {
  return typeof v === 'string' && (CONDITIONS as readonly string[]).includes(v)
}

function defaultAccount(): IdentityNow {
  return { state: 'ok', providerId: 'anthropic', plan: null, limit: null, reason: null, text: null, since: null, sessionId: null, checkedAt: null, loginExpiresAt: null }
}

const ACCOUNT_KEYS = Object.keys(defaultAccount()) as (keyof IdentityNow)[]

export function normalisePlan(v: unknown): string | null {
  if (typeof v !== 'string') return null
  const p = v.trim().toLowerCase()
  return /^[a-z][a-z0-9_]{0,23}$/.test(p) ? p : null
}

/** A limit is over when its reset is known and past, or unknown and more than 6 hours have passed since `since`. */
function limitEnded(limit: Cap, since: number | null, now: number): boolean {
  if (limit.resetsAt != null) return limit.resetsAt <= now
  return since != null && now - since > LIMIT_UNKNOWN_RESET_MS
}

function sameSpell(aState: IdentityState, a: Cap | null, bState: IdentityState, b: Cap | null): boolean {
  if (aState !== bState) return false
  if (!a && !b) return true
  if (!a || !b) return false
  if (a.window !== b.window) return false
  if (a.window === 'model' && a.label !== b.label) return false
  if (a.resetsAt == null || b.resetsAt == null) return true
  return Math.abs(a.resetsAt - b.resetsAt) <= SAME_RESET_MS
}

function keptUntil(p: KeptProvider): number | null {
  return typeof p.until === 'number' && Number.isFinite(p.until) && p.until > 0 ? p.until : null
}

function providerUntil(state: BackendState, at: number, resetsAt: number | null): number | null {
  if (state === 'limited') return resetsAt ?? at + BACKEND_CAP_MS
  if (state === 'down') return at + BACKEND_DOWN_MS
  return null
}

function providerEnd(p: KeptProvider): number | null {
  const until = keptUntil(p)
  if (until != null) return until
  if (p.state === 'limited') return p.since + BACKEND_CAP_MS
  if (p.state === 'down') return p.since + BACKEND_DOWN_MS
  return null
}

function errnoOf(e: unknown): string {
  if (isObject(e) && (typeof e.code === 'string' || typeof e.code === 'number')) return String(e.code)
  return 'unknown'
}

function sleep(ms: number): Promise<void> {
  return new Promise((r) => setTimeout(r, ms))
}

function readFile(host: AccountHost): StateFile {
  const raw = host.readJson<unknown>(host.stateFile, {})
  const f = isObject(raw) ? raw : {}

  let account = defaultAccount()
  if (isObject(f.account)) {
    const merged = defaultAccount() as Record<string, unknown>
    for (const k of ACCOUNT_KEYS) if (k in f.account) merged[k] = f.account[k]
    merged.providerId = 'anthropic'
    merged.loginExpiresAt = positiveOrNull(merged.loginExpiresAt)
    account = isState(merged.state) ? (merged as IdentityNow) : defaultAccount()
  }

  const under = isObject(f.under) && f.under.limit && isState(f.under.state) ? (f.under as unknown as Spell) : null

  const providers: Record<string, KeptProvider> = {}
  if (isObject(f.providers)) {
    for (const [id, p] of Object.entries(f.providers)) if (isObject(p)) providers[id] = p as unknown as KeptProvider
  }

  return {
    account,
    okAt: finiteOr0(f.okAt),
    replyAt: finiteOr0('replyAt' in f ? f.replyAt : f.okAt),
    clearedAt: finiteOr0(f.clearedAt),
    byCheck: f.byCheck === true,
    under,
    providers,
  }
}

export function openAccount(host: AccountHost, timing?: Partial<Timing>): AccountHandle {
  const T: Timing = { ...DEFAULT_TIMING, ...timing }
  const kept = readFile(host)

  let account: IdentityNow = kept.account
  let okAt = kept.okAt
  let replyAt = kept.replyAt
  let clearedAt = kept.clearedAt
  let byCheck = kept.byCheck
  let under: Spell | null = kept.under
  const providers: Record<string, KeptProvider> = kept.providers

  let signIn: SignIn | null = null
  let started = false
  let lastWriteAt = -Infinity

  // The status check
  let running: Promise<void> | null = null
  let furtherRun = false
  let afterFlag = false
  let lastCheckAt = -Infinity
  const openedAt = Date.now()   // the daily check counts from here until a check has begun

  const now = () => Date.now()

  // ---- views and publishing ----

  /** What clients see: a fresh object each call, in the wire's names (Change 5). */
  function view(): AccountView {
    return accountView(account, signIn ? signIn.view : null)
  }

  /** The account record as the file keeps it: today's names and words, whatever clients see. */
  function keptAccount(): IdentityNow {
    const a = account
    return {
      state: a.state,
      providerId: 'anthropic',
      plan: a.plan,
      limit: a.limit ? { ...a.limit } : null,
      reason: a.reason,
      text: a.text,
      since: a.since,
      sessionId: a.sessionId,
      checkedAt: a.checkedAt,
      loginExpiresAt: a.loginExpiresAt,
    }
  }

  function usageStale(): boolean {
    return account.state === 'logged_out' || account.state === 'no_subscription' || account.state === 'on_hold'
  }

  let lastSent = JSON.stringify(view())
  let lastStale = usageStale()

  function persist(): void {
    lastWriteAt = now()
    const file = { account: keptAccount(), okAt, replyAt, clearedAt, byCheck, under, providers }
    try {
      host.writeJson(host.stateFile, file)
    } catch (e) {
      host.log('account: could not write the state file', errnoOf(e))
    }
  }

  function publish(save = true): void {
    if (save) persist()
    const v = view()
    const json = JSON.stringify(v)
    if (json !== lastSent) {
      lastSent = json
      const message: IdentityMessage = { topic: 'identity.changed', identity: v }
      host.broadcast(message)
    }
    const stale = usageStale()
    if (stale !== lastStale) {
      lastStale = stale
      host.pushUsage()
    }
  }

  function fillUsage(ep: { state: IdentityState; limit: Cap | null }, observedAt: number): void {
    const l = ep.limit
    if (ep.state !== 'limited' || !l || l.resetsAt == null || l.resetsAt <= now()) return
    if (l.window === 'five_hour' || l.window === 'seven_day') host.fillWindow(l.window, l.resetsAt, observedAt)
  }

  // ---- episodes ----

  function beginEpisode(
    state: IdentityState, reason: IdentityReason | null, limit: Cap | null, text: string | null,
    sessionId: string | null, at: number, foundByCheck: boolean,
  ): void {
    if (state !== 'logged_out') {
      under = null
    } else if ((account.state === 'limited' || account.state === 'no_credit') && account.limit && !limitEnded(account.limit, account.since, now())) {
      under = { state: account.state, reason: account.reason, limit: account.limit, text: account.text, since: account.since, sessionId: account.sessionId }
    }
    account = { ...defaultAccount(), state, reason, limit, text, since: at, sessionId, plan: account.plan, checkedAt: account.checkedAt,
      loginExpiresAt: account.loginExpiresAt }
    byCheck = foundByCheck
    host.log('account:', state, reason ?? limit?.window ?? '')
    publish()
    host.reviewBlocks()
  }

  function endEpisode(at: number, how: 'reply' | 'login' | 'reset'): void {
    if (how !== 'reset') okAt = Math.max(okAt, at)
    if (account.state === 'ok') return
    const n = now()
    if (how === 'login' && account.state === 'logged_out' && under && !limitEnded(under.limit, under.since, n)) {
      const u = under
      account = {
        ...defaultAccount(), state: u.state, reason: u.reason, limit: { ...u.limit }, text: u.text, since: u.since,
        sessionId: u.sessionId, plan: account.plan, checkedAt: account.checkedAt, loginExpiresAt: account.loginExpiresAt,
      }
      fillUsage(account, u.since ?? n)
      host.log('account: signed in under a limit', u.limit.window)
    } else {
      account = { ...defaultAccount(), plan: account.plan, checkedAt: account.checkedAt, loginExpiresAt: account.loginExpiresAt }
      clearedAt = Math.max(clearedAt, Math.min(at, n))
      host.log('account: ok again')
    }
    under = null
    byCheck = false
    publish()
    host.reviewBlocks()
  }

  // ---- other providers ----

  function broadcastProviders(): void {
    const message: BackendsMessage = { topic: 'backends.changed', backends: host.listProviders() }
    host.broadcast(message)
  }

  function setProvider(id: string, state: BackendState, text: string, at: number, resetsAt: number | null = null, budget = false): void {
    const until = providerUntil(state, at, resetsAt)
    const cur = providers[id]
    if (cur && cur.state === state) {
      if (until != null && until > (keptUntil(cur) ?? 0)) {
        cur.until = until
        if (state === 'limited' && resetsAt != null) cur.resetsAt = resetsAt
        persist()
        if (state === 'limited' && resetsAt != null) {
          broadcastProviders()
          host.reviewBlocks()
        }
      }
      return
    }
    const entry: KeptProvider = { state, text, since: at, until, resetsAt: state === 'limited' ? resetsAt : null }
    if (budget) entry.budget = true
    providers[id] = entry
    host.log('provider:', id, state)
    persist()
    broadcastProviders()
    host.reviewBlocks()
    if (state === 'no_credit') host.noteNoCredit(id, budget)
  }

  function clearProvider(id: string): void {
    if (!Object.hasOwn(providers, id)) return
    delete providers[id]
    persist()
    broadcastProviders()
    host.reviewBlocks()
  }

  // ---- the status check ----

  function runStatus(): Promise<StatusResult | null> {
    const file = host.claudePath()
    if (!file) return Promise.resolve(null)
    const args = ['auth', 'status', '--json']
    return new Promise<StatusResult | null>((resolve) => {
      const trace = host.traceProcess(file, args)
      execFile(
        file, args,
        { timeout: STATUS_TIMEOUT_MS, encoding: 'utf8', maxBuffer: STATUS_MAX_BUFFER, env: host.claudeEnv() },
        (error, stdout) => {
          try {
            trace(error ?? null)
          } catch {
            // a trace is only for debugging
          }
          const out = typeof stdout === 'string' ? stdout : ''
          const r = parseStatusOutput(out)
          if (!r) host.log('account: status check failed', error ? errnoOf(error) : 'unreadable')
          resolve(r ? { ...r, loginExpiresAt: readLoginExpiry(out) } : null)
        },
      )
    })
  }

  async function runChecks(): Promise<void> {
    try {
      do {
        furtherRun = false
        const after = afterFlag
        afterFlag = false
        lastCheckAt = now()
        try {
          const r = await runStatus()
          applyCheckResult(r, after)
        } catch (e) {
          host.log('account: status check failed', errnoOf(e))
        }
      } while (furtherRun)
    } finally {
      running = null
    }
  }

  function check(afterSignIn = false): Promise<AccountView> {
    if (afterSignIn) afterFlag = true
    if (running) {
      if (afterSignIn) furtherRun = true
      return running.then(view)
    }
    if (!afterSignIn && now() - lastCheckAt < T.checkGapMs) return Promise.resolve(view())
    running = runChecks()
    return running.then(view)
  }

  function requestCheck(afterSignIn: boolean): void {
    check(afterSignIn).catch((e) => host.log('account: status check failed', errnoOf(e)))
  }

  function applyCheckResult(r: StatusResult | null, afterSignIn: boolean, n: number = now()): void {
    if (!r) {
      account.checkedAt = n
      return publish()
    }
    const firstParty = r.apiProvider == null || r.apiProvider === 'firstParty'
    // Only a check sets this: a stored claude.ai sign-in's end, else none.
    account.loginExpiresAt = r.loggedIn && firstParty && r.authMethod === 'claude.ai' ? (r.loginExpiresAt ?? null) : null
    account.checkedAt = n
    const plan = r.loggedIn && firstParty ? normalisePlan(r.subscriptionType) : null
    if (plan) account.plan = plan
    if (!r.loggedIn) {
      if (account.state === 'logged_out') return publish()
      return beginEpisode('logged_out', 'not_logged_in', null, null, null, n, true)
    }
    const noPlan = firstParty && r.authMethod === 'claude.ai' && !plan
    const suspect = afterSignIn || account.state === 'no_subscription' || (account.state === 'logged_out' && account.reason === 'rejected')
    if (noPlan && suspect) {
      if (account.state === 'no_subscription' && account.reason === 'ended') return publish()
      return beginEpisode('no_subscription', 'ended', null, null, account.sessionId, n, true)
    }
    if (!noPlan && (account.state === 'logged_out' || account.state === 'no_subscription') &&
        (byCheck || afterSignIn || account.reason === 'not_logged_in')) {
      return endEpisode(n, 'login')
    }
    publish()
  }

  // ---- signing in ----

  function startSignIn(where: SignInWhere, method: Method, again: boolean, restarts: number): void {
    const t = host.startSignInTerminal(method)
    const n = now()
    const s: SignIn = {
      id: t.id, pid: t.pid, where, method, startedAt: n, deadline: n + T.signInMs,
      view: { state: 'starting', url: null, where, method, error: restarts > 0 ? MSG_STARTED_OVER : null },
      restarts, again, timedOut: false, cancelled: false, exited: false, opened: false,
      codeBusy: false, codeTyped: false, answer: null, notAccepted: 0,
    }
    signIn = s
    host.onTerminalExit(t.id, (code, text) => {
      terminalEnded(s, code, text).catch((e) => host.log('sign-in: ending failed', errnoOf(e)))
    })
    if (restarts > 0) host.log('sign-in started again after a refused code:', t.id, where, method)
    else host.log('sign-in started:', t.id, where, method)
    publish(false)
    watch(s)
  }

  function watch(s: SignIn): void {
    const timer = setTimeout(() => {
      look(s).then(
        () => { if (signIn === s && !s.exited) watch(s) },
        (e) => {
          host.log('sign-in: look failed', errnoOf(e))
          if (signIn === s && !s.exited) watch(s)
        },
      )
    }, T.lookMs)
    timer.unref?.()
  }

  async function look(s: SignIn): Promise<void> {
    if (signIn !== s || s.exited) return
    host.ensureTerminal(s.id)
    if (!host.terminalAlive(s.id, s.pid)) {
      await terminalEnded(s, null, null)
      return
    }
    if (now() > s.deadline && !s.timedOut) {
      s.timedOut = true
      host.log('sign-in timed out:', s.id)
      host.stopTerminal(s.id, s.pid)
    }
    const screen = await host.readScreen(s.id)
    if (!screen || signIn !== s || s.exited) return
    let changed = false

    const read = findSignInPage(screen.text, screen.cols)
    const url = betterAddress(s.view.url, read?.url ?? null, read?.atLineEnd ?? true)
    if (url && url !== s.view.url) {
      const fresh = isNewSignIn(s.view.url, url)
      if (fresh) {
        s.deadline = now() + T.signInMs
        s.codeTyped = false
        s.answer = null
      }
      const first = s.view.url == null
      s.view.url = url
      if (s.view.state === 'starting' || fresh) s.view.state = 'waiting_code'
      if (fresh) s.view.error = MSG_STARTED_OVER
      changed = true
      if (first) host.log('sign-in address shown:', s.id)
      else if (fresh) host.log('sign-in address shown for a new sign-in:', s.id)
    }

    if (s.codeTyped) {
      const a = answerBelowPrompt(screen.text, true)
      if (a != null) s.answer = a
    }

    if (s.view.state === 'finishing') {
      const count = countNotAccepted(screen.text)
      if (count > s.notAccepted) {
        s.notAccepted = count
        s.codeTyped = false
        s.view.state = 'waiting_code'
        s.view.error = MSG_CODE_AGAIN
        changed = true
        host.log('sign-in code not accepted, the prompt waits for another:', s.id)
      }
    }

    if (changed) publish(false)

    if (s.where === 'mac' && !s.opened && (s.view.url || now() - s.startedAt > T.lateOpenMs)) {
      s.opened = true
      try {
        Promise.resolve(host.openWindow(s.id)).catch((e) => host.log('sign-in: could not open the window', errnoOf(e)))
      } catch (e) {
        host.log('sign-in: could not open the window', errnoOf(e))
      }
    }
  }

  async function terminalEnded(s: SignIn, code: number | null, text: string | null): Promise<void> {
    if (s.exited) return
    s.exited = true
    if (s.cancelled || signIn !== s) return

    if (text) {
      const a = answerBelowPrompt(text)
      if (a != null) s.answer = a
    }
    const answer = s.answer
    // Which kind of answer only, never its words.
    host.log(
      'sign-in ended:', s.id, `exit ${code ?? 'unknown'},`,
      answer == null ? 'answer none,'
        : answer.includes('Login successful') ? 'answer signed in,'
        : isRefusedAnswer(answer) ? 'answer login failed,'
        : 'answer other words,',
      s.codeTyped ? 'code typed yes,' : 'code typed no,',
      s.timedOut ? 'timed out yes' : 'timed out no',
    )
    const signedIn = answer != null ? answer.includes('Login successful') : text == null && code === 0 && !s.timedOut
    const failed = !signedIn && !s.timedOut && (code != null ? code !== 0 : answer != null)
    const answered = failed && (s.codeTyped || (answer != null && isRefusedAnswer(answer)))
    const refused = answered && (answer == null || isRefusedAnswer(answer))
    let turnedAway: string | null = null
    if (answered && !refused && answer != null) turnedAway = host.cleanText(answer, 300) || null

    s.view.state = 'finishing'
    s.view.error = null
    publish(false)

    if (!refused) {
      await check(signedIn)
      host.log('sign-in check after it: account', account.state, account.reason ?? 'none')
      if (signIn !== s) return
    }

    const out = account.state === 'logged_out' || account.state === 'no_subscription'
    const done = s.again ? !answered && !s.timedOut : answered ? account.state === 'ok' : !out
    if (done) {
      signIn = null
      host.log('sign-in finished:', s.id)
      publish(false)
      return
    }

    if (refused && s.restarts < RESTART_BUDGET) {
      try {
        startSignIn(s.where, s.method, s.again, s.restarts + 1)
        return
      } catch (e) {
        host.log('sign-in: could not start again', errnoOf(e))
        s.view = { ...s.view, state: 'failed', url: null, error: MSG_DIDNT_FINISH }
        publish(false)
        return
      }
    }

    let error: string
    if (s.timedOut) error = MSG_TIMED_OUT
    else if (turnedAway) error = turnedAway
    else if (refused) error = MSG_REFUSED_AGAIN
    else if (signedIn) error = MSG_SIGNED_IN_BUT
    else error = MSG_DIDNT_FINISH
    s.view = { ...s.view, state: 'failed', url: null, error }
    host.log(
      'sign-in failed:', s.id, `exit ${code ?? 'unknown'}`,
      s.timedOut ? '(timed out)'
        : turnedAway ? '(turned away)'
        : refused ? '(refused again)'
        : signedIn ? '(signed in but not usable)'
        : '(did not finish)',
    )
    publish(false)
  }

  // Takes the wire's words (Change 5); the host, the log and the sign-in itself keep today's.
  function beginSignIn(where: SignInPlace, o?: { method?: SignInWay; again?: boolean }): AccountView {
    if (signIn && signIn.view.state !== 'failed') return view()
    if (account.state === 'ok' && o?.again !== true) {
      throw refusal(409, 'not_needed', `Claude Code is already signed in on this ${host.machine}.`)
    }
    startSignIn(whereFromPlace(where), methodFromWay(o?.method), account.state === 'ok', 0)
    return view()
  }

  async function enterCode(input: unknown): Promise<void> {
    const s = signIn
    if (!s || s.exited || s.view.state === 'failed') {
      host.log('sign-in code turned away (not running):', s ? s.id : 'none')
      throw refusal(409, 'no_login', MSG_NO_LOGIN)
    }
    const code = (typeof input === 'string' ? input : input == null ? '' : String(input)).trim()
    if (code === '' || code.length > MAX_CODE || /[\s\p{Cc}]/u.test(code)) {
      host.log('sign-in code turned away (not a code):', s.id)
      throw refusal(400, 'bad_code', MSG_BAD_CODE)
    }
    const parts = code.split('#')
    const second = parts[1] ?? ''
    if (parts[0] === '' || second === '') {
      host.log('sign-in code turned away (not whole):', s.id)
      throw refusal(400, 'bad_code', MSG_NOT_WHOLE)
    }
    const shown = pageState(s.view.url)
    if (shown != null && !second.startsWith(shown)) {
      host.log('sign-in code turned away (another sign-in):', s.id)
      throw refusal(400, 'bad_code', MSG_OTHER_SIGNIN)
    }
    if (s.codeBusy || s.codeTyped) {
      host.log('sign-in code turned away (already on its way):', s.id)
      throw refusal(409, 'not_ready', MSG_ON_ITS_WAY)
    }

    s.codeBusy = true
    try {
      const began = now()
      let screen: { text: string; cols: number } | null
      for (;;) {
        if (signIn !== s || s.exited) {
          host.log('sign-in code turned away (not running):', s.id)
          throw refusal(409, 'no_login', MSG_NO_LOGIN)
        }
        if (now() - began > T.codeWaitMs) {
          host.log('sign-in code turned away (prompt not shown):', s.id)
          throw refusal(409, 'not_ready', MSG_NOT_READY)
        }
        screen = await host.readScreen(s.id)
        if (screen && screen.text.includes('Paste code here')) break
        await sleep(T.codeRetryMs)
      }
      if (signIn !== s || s.exited) {
        host.log('sign-in code turned away (not running):', s.id)
        throw refusal(409, 'no_login', MSG_NO_LOGIN)
      }
      const read = findSignInPage(screen.text, screen.cols)
      const best = betterAddress(s.view.url, read?.url ?? null, read?.atLineEnd ?? true)
      const st = pageState(best)
      if (st != null && !second.startsWith(st)) {
        host.log('sign-in code turned away (another sign-in):', s.id)
        throw refusal(400, 'bad_code', MSG_OTHER_SIGNIN)
      }

      s.notAccepted = countNotAccepted(screen.text)
      if (!host.pressKeys(s.id, code)) {
        host.log('sign-in code turned away (not answering):', s.id)
        throw refusal(409, 'no_login', MSG_NOT_ANSWERING)
      }
      await sleep(T.keyGapMs)
      if (!host.pressKeys(s.id, '\r')) {
        host.log('sign-in code turned away (not answering):', s.id)
        throw refusal(409, 'no_login', MSG_NOT_ANSWERING)
      }
      s.codeTyped = true
      s.answer = null
      s.view.state = 'finishing'
      s.view.error = null
      host.log('sign-in code typed:', s.id)
      publish(false)
    } finally {
      s.codeBusy = false
    }
  }

  function cancelSignIn(): void {
    const s = signIn
    if (!s) return
    s.cancelled = true
    signIn = null
    if (!s.exited) host.stopTerminal(s.id, s.pid)
    host.log('sign-in cancelled:', s.id)
    publish(false)
  }

  // ---- what the host tells ----

  function sawBlocker(b: Obstacle, o: { at: number; sessionId: string | null; providerId: string }): void {
    const { at, sessionId, providerId } = o
    const n = now()
    if (!host.isBuiltIn(providerId)) {
      if (host.isRemoved(providerId)) return
      if (b.provider && n - at < PROVIDER_FRESH_MS && !(b.resetsAt != null && b.resetsAt <= n)) {
        setProvider(providerId, b.provider, b.text, at, b.resetsAt, b.budget === true)
      }
      return
    }

    const acc = b.account
    if (acc && at > okAt) {
      const oldNews = acc.limit ? limitEnded(acc.limit, at, n) : n - at > OLD_NEWS_MS
      if (!oldNews) {
        if (acc.limit && account.state === 'logged_out' && account.since != null && at < account.since) {
          if (!under) {
            under = { state: acc.state, reason: acc.reason, limit: { ...acc.limit }, text: b.text || null, since: at, sessionId }
            persist()
          }
        } else if (sameSpell(account.state, account.limit, acc.state, acc.limit)) {
          if (account.limit && acc.limit) {
            const run = account.limit
            const resetsAt = run.resetsAt ?? acc.limit.resetsAt
            const usingCredits = acc.limit.usingCredits || (b.kind === null && run.usingCredits)
            if (resetsAt !== run.resetsAt || usingCredits !== run.usingCredits) {
              account.limit = { ...run, resetsAt, usingCredits }
              publish()
            }
          }
        } else {
          beginEpisode(acc.state, acc.reason, acc.limit ? { ...acc.limit } : null, b.text || null, sessionId, at, false)
        }
        fillUsage(account, at)
      }
    }
    if (b.check) requestCheck(false)
  }

  function sawReply(providerId: string, at: number, model: string): void {
    if (!host.isBuiltIn(providerId)) {
      const p = providers[providerId]
      if (p && at > p.since) clearProvider(providerId)
      return
    }
    if (at <= okAt) return
    replyAt = Math.max(replyAt, at)
    const l = account.limit
    const onCredits = account.state === 'limited' && !!l?.usingCredits
    let otherFamily = false
    if (l && l.window === 'model') {
      const m = /^([A-Za-z0-9_]+) limit$/i.exec(l.label)
      if (m) otherFamily = !model.toLowerCase().includes(m[1].toLowerCase())
    }
    if (account.state !== 'ok' && account.since != null && at > account.since && !onCredits && !otherFamily) {
      endEpisode(at, 'reply')
      return
    }
    okAt = at
    if (now() - lastWriteAt > REPLY_WRITE_GAP_MS) persist()
  }

  function sawLoginSuccess(at: number): void {
    if (account.state === 'logged_out' && account.since != null && account.since < at) endEpisode(at, 'login')
    else if (at > okAt) okAt = at
    if (now() - at < LOGIN_CHECK_MS) requestCheck(true)
  }

  function sawLimitNotice(n: CapAlert, at: number): void {
    const l = account.limit
    if (!l || (account.state !== 'limited' && account.state !== 'no_credit') || account.since == null) return
    if (at < account.since - NOTICE_SLACK_MS) return
    if (n.kind === 'reset') return endEpisode(at, 'reset')
    const resume = n.kind === 'armed' ? (n.autoResumeAt ?? l.resetsAt) : null
    if (resume !== l.autoResumeAt) {
      account.limit = { ...l, autoResumeAt: resume }
      publish()
    }
  }

  function sawTrialEnded(at: number, sessionId: string): void {
    if (account.state === 'no_subscription' && account.reason === 'trial_ended') return
    beginEpisode('no_subscription', 'trial_ended', null, 'Your Claude Code trial has ended.', sessionId, at, false)
  }

  function sawPlan(value: unknown): void {
    const plan = normalisePlan(value)
    if (plan && plan !== account.plan) {
      account.plan = plan
      publish()
    }
  }

  function blockHolds(b: HoldUp, providerId: string, at: number, n: number = now()): boolean {
    if (b.kind === 'provider') return Object.hasOwn(providers, providerId) || host.isRemoved(providerId)
    const builtIn = host.isBuiltIn(providerId)
    if (builtIn) {
      if (b.kind === 'limit' && replyAt > at) return false
      if ((b.kind === 'limit' || b.kind === 'no_credit') && account.state === 'ok' && clearedAt > at) return false
    }
    if (b.resetsAt != null) return b.resetsAt > n
    if (b.kind === 'limit' || b.kind === 'model') return n - at < LIMIT_UNKNOWN_RESET_MS
    if (!builtIn) return false
    return account.state === b.kind && at > okAt
  }

  function providerStatus(id: string): BackendStatus | null {
    if (!Object.hasOwn(providers, id)) return null
    const p = providers[id]
    return { state: p.state, text: p.text, since: p.since, resetsAt: p.resetsAt ?? null, budget: p.budget === true }
  }

  function providerDeleted(id: string, at: number = now()): void {
    delete providers[id]
    for (const s of host.sessions()) {
      if (s.providerId !== id || s.blocked) continue
      const sdk = host.isSdkSession(s.id)
      if ((sdk && s.state !== 'working') || (!sdk && s.state === 'ended')) {
        host.blockSession(s.id, { kind: 'provider', text: host.removedText, resetsAt: null, autoResumeAt: null }, at)
      }
    }
  }

  // ---- over time ----

  function tick(n: number = now()): void {
    if ((account.state === 'limited' || account.state === 'no_credit') && account.limit && limitEnded(account.limit, account.since, n)) {
      endEpisode(n, 'reset')
    }
    if (under && limitEnded(under.limit, under.since, n)) {
      under = null
      persist()
    }
    for (const id of Object.keys(providers)) {
      const end = providerEnd(providers[id])
      if (end != null && end <= n) clearProvider(id)
    }
    host.reviewBlocks()
    const exp = account.loginExpiresAt
    const recheck = account.state !== 'ok' && account.state !== 'limited' && n - lastCheckAt > T.recheckMs
    const daily = n - (lastCheckAt === -Infinity ? openedAt : lastCheckAt) > T.dailyMs
    const pastExpiry = exp != null && exp <= n && lastCheckAt < exp
    if (recheck || daily || pastExpiry) requestCheck(false)
  }

  function start(): void {
    if (started) return
    started = true
    const n = now()
    fillUsage(account, account.since ?? n)
    if (under) fillUsage(under, under.since ?? n)
    host.endLeftoverSignIns()
    requestCheck(false)
    const timer = setInterval(() => tick(), T.tickMs)
    timer.unref?.()
    tick()
  }

  return {
    view,
    usageStale,
    sawBlocker,
    sawReply,
    sawLoginSuccess,
    sawLimitNotice,
    sawTrialEnded,
    sawPlan,
    blockHolds,
    keyRefused(id: string, text: string, at: number = now()) {
      setProvider(id, 'bad_key', text, at)
    },
    clearProvider,
    providerStatus,
    providerDeleted,
    check,
    applyCheckResult,
    beginSignIn,
    enterCode,
    cancelSignIn,
    tick,
    start,
  }
}
