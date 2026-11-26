// The names clients see (Changes 5 and 7, from wire-names.tsv). Inside this piece, in the state file and in
// everything the host gives or gets, today's names and words stay; only here are they turned into the
// wire's. Pure tables and functions, no state, no I/O.

import type {
  AccountCause, AccountCondition, AccountReason, AccountState, AccountView, CapBucket, CapView, KeptAccount, Limit,
  LimitWindow, LoginView, Method, SignInCondition, SignInPlace, SignInWay, SignInWhere,
} from './contract.ts'

/** Today's sign-in view, as this piece keeps it while a sign-in runs. */
export type SignInState = 'starting' | 'waiting_code' | 'finishing' | 'failed'
export type KeptLogin = { state: SignInState; url: string | null; where: SignInWhere; method: Method; error: string | null }

// `Record<Old, New>` over every old word: the type checker makes sure no word is left out.
export const CONDITION: Record<AccountState, AccountCondition> = {
  ok: 'fine', limited: 'capped', no_credit: 'credit_out', logged_out: 'signed_out',
  no_subscription: 'plan_absent', on_hold: 'paused_now', unknown: 'unclear',
}

export const CAUSE: Record<AccountReason, AccountCause> = {
  expired: 'lapsed', revoked: 'withdrawn', not_logged_in: 'signed_out', rejected: 'turned_down',
  ended: 'over', trial_ended: 'trial_over', downgraded: 'lowered',
  org_disabled: 'org_blocked', out_of_credits: 'credit_spent', spend_cap: 'spend_limit', api_credit: 'prepaid_credit',
}

export const BUCKET: Record<LimitWindow, CapBucket> = {
  five_hour: 'short_window', seven_day: 'weekly_window', model: 'llm_window', credits: 'prepaid',
}

export const SIGNIN_CONDITION: Record<SignInState, SignInCondition> = {
  starting: 'launching', waiting_code: 'code_awaited', finishing: 'wrapping_up', failed: 'broke',
}

export const PLACE: Record<SignInWhere, SignInPlace> = { phone: 'handset', mac: 'computer' }
export const WAY: Record<Method, SignInWay> = { subscription: 'plan_signin', console: 'console' }

/** The `error.code` rows: the codes of the refusals this piece throws. Status numbers and sentences stay. */
export const ERROR_CODE = {
  no_login: 'signin_missing',
  bad_code: 'passcode_wrong',
  not_ready: 'unprepared',
  not_needed: 'needless',
} as const

// A word with no row stays as it is (a file or a host giving a word this table doesn't know).
function word<K extends string, V extends string>(table: Record<K, V>, w: K): V {
  return Object.hasOwn(table, w) ? table[w] : (w as unknown as V)
}

export function capView(l: Limit): CapView {
  return {
    bucket: word(BUCKET, l.window),
    caption: l.label,
    refillTime: l.resetsAt,
    wakeTime: l.autoResumeAt,
    onCredits: l.usingCredits,
  }
}

export function loginView(l: KeptLogin): LoginView {
  return {
    condition: word(SIGNIN_CONDITION, l.state),
    link: l.url,
    place: word(PLACE, l.where),
    signinWay: word(WAY, l.method),
    trouble: l.error,
  }
}

/** The account as clients see it: the same fields, in the same order, under the wire's names. */
export function accountView(a: KeptAccount, login: KeptLogin | null): AccountView {
  return {
    condition: word(CONDITION, a.state),
    backendRef: 'anthropic',
    tier: a.plan,
    cap: a.limit ? capView(a.limit) : null,
    cause: a.reason == null ? null : word(CAUSE, a.reason),
    content: a.text,
    beganTime: a.since,
    chatRef: a.sessionId,
    verifiedTime: a.checkedAt,
    accessLapseTime: a.loginExpiresAt,
    signinFlow: login ? loginView(login) : null,
  }
}

/** beginSignIn's words, back to today's: what the host and the log get. */
export function whereFromPlace(place: SignInPlace): SignInWhere {
  return place === 'computer' ? 'mac' : 'phone'
}

export function methodFromWay(way: SignInWay | undefined): Method {
  return way === 'console' ? 'console' : 'subscription'
}
