// The Claude account, other providers' status and signing in again (account/core.ts) connected to
// this daemon, under the names its callers use. docs/PROTOCOL.md, "Account".
import { join } from 'node:path'
import { dbgProc, exitOf } from './debug-log.ts'
import { STATE_DIR, locateClaude, log, loadJson, storeJson } from './util.ts'
import { REMOVED_TEXT, getBackend, runsInSdk, paysByPlan, listBackends, providerEnv, backendRemoved, backendStatusSource, type ProviderStatus } from './store.ts'
import { fanOut, forceAllowance, listChatRecs, reviewHoldUps, announceAllowance, setHoldUp } from './hub.ts'
import { spawnEnv } from './runner.ts'
import { endSigninTtys, ensureTty, onTtyExit, openOnComputer, pushKeys, startSigninTty, stopTty, ttyAlive, ttyScreen } from './terms.ts'
import { cleanText, type Blocked, type Blocker, type LimitNotice } from './blockers.ts'
import { noteCreditOut } from './balance.ts'
import { MACHINE } from './platform.ts'
import { openAccount } from './account/core.ts'
import type { AccountView, LoginView, SignInPlace, SignInWay, StatusResult } from './account/contract.ts'
import { blockOf, heldUpOf, ownState, type OwnBlock } from './own-names.ts'
import { providerToWire } from './http/settings-wire.ts'

export { parseStatusOutput as readAuthStatus, findSignInPage as readSignIn, pageAddress as signInUrl, pageState as signInState, betterAddress as keptSignInUrl, answerBelowPrompt as afterCode } from './account/signin-reading.ts'

export type Signin = LoginView
export type IdentityNow = AccountView
export type SigninCheck = StatusResult
export type { ProviderStatus }

const account = openAccount({
  stateFile: join(STATE_DIR, 'account.json'),
  readJson: loadJson,
  writeJson: (path, value) => storeJson(path, value),
  log,
  get machine() {
    return MACHINE
  },
  cleanText,
  broadcast: (m) => fanOut(m),
  pushUsage: () => announceAllowance(),
  fillWindow: (w, resetsAt, observedAt) => forceAllowance(w, resetsAt, observedAt),
  reviewBlocks: () => reviewHoldUps(),
  // The account keeps the server's own names and words for a session and its block; the record has the wire's.
  sessions: () => listChatRecs().map((r) => ({ id: r.ref, providerId: r.backendRef, blocked: blockOf(r.heldUp), state: ownState(r.condition) ?? r.condition })),
  blockSession: (id, blocked, at) => setHoldUp(id, heldUpOf(blocked as Blocked), at),
  isBuiltIn: (id) => paysByPlan(id),
  isRemoved: (id) => backendRemoved(id),
  get removedText() {
    return REMOVED_TEXT
  },
  isSdkSession: (id) => runsInSdk(id),
  // What the backends message carries: the providers in the wire's names (the store's views keep their own).
  listProviders: () => listBackends().map(providerToWire),
  noteNoCredit: (id, budget) => noteCreditOut(id, budget),
  claudePath: () => locateClaude(),
  claudeEnv: () => spawnEnv(providerEnv(getBackend(null))),
  traceProcess: (file, args) => {
    const stop = dbgProc(file, args)
    return (e) => stop(exitOf(e))
  },
  startSignInTerminal: (method) => {
    const { termId, pid } = startSigninTty(method)
    return { id: termId, pid }
  },
  onTerminalExit: (id, f) => onTtyExit(id, f),
  ensureTerminal: (id) => ensureTty(id),
  terminalAlive: (id, pid) => ttyAlive(id, pid),
  stopTerminal: (id, pid) => stopTty(id, pid),
  readScreen: (id) => ttyScreen(id),
  pressKeys: (id, data) => pushKeys(id, data),
  openWindow: (id) => openOnComputer(id),
  endLeftoverSignIns: () => endSigninTtys(),
})

/** Other providers' trouble shows on their cards. The built-in one's is the account's. */
backendStatusSource((id) => account.providerStatus(id))

export function getIdentity(): IdentityNow {
  return account.view()
}
export function allowanceStale(): boolean {
  return account.usageStale()
}
export function noteObstacle(b: Blocker, o: { at: number; sessionId: string | null; providerId: string }): void {
  account.sawBlocker(b, o)
}
export function noteBackendFine(providerId: string, at: number, model: string): void {
  account.sawReply(providerId, at, model)
}
export function noteSignin(at: number): void {
  account.sawLoginSuccess(at)
}
export function noteCapAlert(n: LimitNotice, at: number): void {
  account.sawLimitNotice(n, at)
}
export function noteTrialOver(at: number, sessionId: string): void {
  account.sawTrialEnded(at, sessionId)
}
export function noteSubscription(subscriptionType: unknown): void {
  account.sawPlan(subscriptionType)
}
export function stillObstructs(b: OwnBlock, providerId: string, at: number, now?: number): boolean {
  return account.blockHolds(b, providerId, at, now)
}
export function backendKeyRefused(id: string, text: string, at?: number): void {
  account.keyRefused(id, text, at)
}
export function clearBackendStatus(id: string): void {
  account.clearProvider(id)
}
export function backendStatus(id: string): ProviderStatus | null {
  return account.providerStatus(id)
}
export function noteBackendRemoved(id: string, at?: number): void {
  account.providerDeleted(id, at)
}
export function applySigninCheck(r: SigninCheck | null, afterLogin: boolean, now?: number): void {
  account.applyCheckResult(r, afterLogin, now)
}
export function askSigninCheck(afterLogin = false): Promise<IdentityNow> {
  return account.check(afterLogin)
}
export function startSignin(where: SignInPlace, o?: { method?: SignInWay; again?: boolean }): IdentityNow {
  return account.beginSignIn(where, o)
}
export function submitSigninCode(code: unknown): Promise<void> {
  return account.enterCode(code)
}
export function cancelSignin(): void {
  account.cancelSignIn()
}
export function tickIdentity(now?: number): void {
  account.tick(now)
}
export function startIdentity(): void {
  account.start()
}
