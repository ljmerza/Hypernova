// Modified by Leonardo Merza, 2026. See NOTICE.
// The Claude account, other providers' status and signing in again (account/core.ts) connected to
// this daemon, under the names its callers use. docs/PROTOCOL.md, "Account".
import { join } from 'node:path'
import { dbgProc, exitOf } from './debug-log.ts'
import { SUPPORT, findClaude, log, readJson, writeJson } from './util.ts'
import { REMOVED_TEXT, getProvider, isSdk, isSubscription, listProviders, providerEnv, providerRemoved, providerStatusSource, type ProviderStatus } from './store.ts'
import { broadcast, forceUsage, listSessionRecs, reviewBlocked, sendUsage, setBlocked } from './hub.ts'
import { childEnv } from './runner.ts'
import { endLoginTerms, ensureTerm, onTermExit, openOnMac, pressKeys, startLoginTerm, stopTerm, termAlive, termScreen } from './terms.ts'
import { cleanText, type Blocked, type Blocker, type LimitNotice } from './blockers.ts'
import { noteNoCredit } from './balance.ts'
import { MACHINE } from './platform.ts'
import { openAccount } from './account/core.ts'
import type { AccountView, LoginView, SignInPlace, SignInWay, StatusResult } from './account/contract.ts'
import { blockOf, heldUpOf, ownState, type OwnBlock } from './own-names.ts'
import { providerToWire } from './http/settings-wire.ts'

export { parseStatusOutput as readAuthStatus, findSignInPage as readSignIn, pageAddress as signInUrl, pageState as signInState, betterAddress as keptSignInUrl, answerBelowPrompt as afterCode } from './account/signin-reading.ts'

export type Login = LoginView
export type Account = AccountView
export type AuthStatus = StatusResult
export type { ProviderStatus }

const account = openAccount({
  stateFile: join(SUPPORT, 'account.json'),
  readJson,
  writeJson: (path, value) => writeJson(path, value),
  log,
  get machine() {
    return MACHINE
  },
  cleanText,
  broadcast: (m) => broadcast(m),
  pushUsage: () => sendUsage(),
  fillWindow: (w, resetsAt, observedAt) => forceUsage(w, resetsAt, observedAt),
  reviewBlocks: () => reviewBlocked(),
  // The account keeps the server's own names and words for a session and its block; the record has the wire's.
  sessions: () => listSessionRecs().map((r) => ({ id: r.ref, providerId: r.backendRef, blocked: blockOf(r.heldUp), state: ownState(r.condition) ?? r.condition })),
  blockSession: (id, blocked, at) => setBlocked(id, heldUpOf(blocked as Blocked), at),
  isBuiltIn: (id) => isSubscription(id),
  isRemoved: (id) => providerRemoved(id),
  get removedText() {
    return REMOVED_TEXT
  },
  isSdkSession: (id) => isSdk(id),
  // What the backends message carries: the providers in the wire's names (the store's views keep their own).
  listProviders: () => listProviders().map(providerToWire),
  noteNoCredit: (id, budget) => noteNoCredit(id, budget),
  claudePath: () => findClaude(),
  claudeEnv: () => childEnv(providerEnv(getProvider(null))),
  traceProcess: (file, args) => {
    const stop = dbgProc(file, args)
    return (e) => stop(exitOf(e))
  },
  startSignInTerminal: (method) => {
    const { termId, pid } = startLoginTerm(method)
    return { id: termId, pid }
  },
  onTerminalExit: (id, f) => onTermExit(id, f),
  ensureTerminal: (id) => ensureTerm(id),
  terminalAlive: (id, pid) => termAlive(id, pid),
  stopTerminal: (id, pid) => stopTerm(id, pid),
  readScreen: (id) => termScreen(id),
  pressKeys: (id, data) => pressKeys(id, data),
  openWindow: (id) => openOnMac(id),
  endLeftoverSignIns: () => endLoginTerms(),
})

/** Other providers' trouble shows on their cards. The built-in one's is the account's. */
providerStatusSource((id) => account.providerStatus(id))

export function getAccount(): Account {
  return account.view()
}
export function usageStale(): boolean {
  return account.usageStale()
}
export function noteBlocker(b: Blocker, o: { at: number; sessionId: string | null; providerId: string }): void {
  account.sawBlocker(b, o)
}
export function noteHealthy(providerId: string, at: number, model: string): void {
  account.sawReply(providerId, at, model)
}
export function noteLogin(at: number): void {
  account.sawLoginSuccess(at)
}
export function noteLimitNotice(n: LimitNotice, at: number): void {
  account.sawLimitNotice(n, at)
}
export function noteTrialEnded(at: number, sessionId: string): void {
  account.sawTrialEnded(at, sessionId)
}
export function notePlan(subscriptionType: unknown): void {
  account.sawPlan(subscriptionType)
}
export function stillBlocks(b: OwnBlock, providerId: string, at: number, now?: number): boolean {
  return account.blockHolds(b, providerId, at, now)
}
export function providerKeyRefused(id: string, text: string, at?: number): void {
  account.keyRefused(id, text, at)
}
export function clearProviderStatus(id: string): void {
  account.clearProvider(id)
}
export function providerStatus(id: string): ProviderStatus | null {
  return account.providerStatus(id)
}
export function noteProviderRemoved(id: string, at?: number): void {
  account.providerDeleted(id, at)
}
export function applyCheck(r: AuthStatus | null, afterLogin: boolean, now?: number): void {
  account.applyCheckResult(r, afterLogin, now)
}
export function requestCheck(afterLogin = false): Promise<Account> {
  return account.check(afterLogin)
}
export function startLogin(where: SignInPlace, o?: { method?: SignInWay; again?: boolean }): Account {
  return account.beginSignIn(where, o)
}
export function sendLoginCode(code: unknown): Promise<void> {
  return account.enterCode(code)
}
export function cancelLogin(): void {
  account.cancelSignIn()
}
export function tickAccount(now?: number): void {
  account.tick(now)
}
export function startAccount(): void {
  account.start()
}
