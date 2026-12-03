// Carrying on after a limit or a lost login (docs/PROTOCOL.md, "Auto-continue", "After signing in
// again"), under the names the rest of the daemon uses. The tracker, Claude Code's switch and
// delivery are in resume/, written from a description and kept as they came; this file only
// connects them to the hub, the account and the terminals.
import { join } from 'node:path'
import { CLAUDE_DIR, STATE_DIR, log, loadJson, storeJson } from './util.ts'
import { agentJobOf, agentStopped, fanOut, readerFor, getChat, pendingPermits, carryOnWith, view, type Chat } from './hub.ts'
import { runsInSdk, paysByPlan, storeSettings, settings } from './store.ts'
import { getIdentity, backendStatus } from './account.ts'
import { CARRY_ON_TEXT, parseWhen } from './blockers.ts'
import { pickInDialog, attachAgentsTerm, attachDrifted, createSharedChat, pushKeys, sharedTtysReady, ttyChildPid, ttyOf, ttyScreen, enterText, type Typed } from './terms.ts'
import { deliverPrompt } from './runner.ts'
import { boxLines, boxText, isWorking, dialogOf, registryBusy } from './term-link.ts'
import { MACHINE } from './platform.ts'
import { openResumeTracker } from './resume/tracker.ts'
import { makeDelivery } from './resume/delivery.ts'
import { readLimitLines } from './resume/limit-lines.ts'
import { operateClaudeSwitch, typeOverPrefill } from './resume/switch-terminal.ts'
import type { Block, DeliveryOutcome, ResumeHost, ScreenReaders, SessionFacts, TerminalPort, TimelineItem } from './resume/contract.ts'
import { blockOf, ownState } from './own-names.ts'

export { ResumeRefusal as ResumeError } from './resume/contract.ts'
export type TtyIo = TerminalPort

const PATH = join(STATE_DIR, 'resume.json')
// The tracker reads a menu in the screen reader's own names (id, title, options' labels); term-link gives the wire's.
const findMenu = (lines: string[]) => {
  const m = dialogOf(lines)
  return m ? { id: m.ref, title: m.heading, options: m.alternatives.map((o) => ({ label: o.caption })) } : null
}
const readers: ScreenReaders = { findBox: boxLines, boxWords: boxText, looksBusy: isWorking, findMenu }

/** A session as the tracker reads it: the server's own names and words (own-names.ts); the record has the wire's. */
function factsOf(s: Chat): SessionFacts {
  return {
    id: s.ref,
    providerId: s.backendRef,
    cwd: s.workFolder,
    state: ownState(s.condition) ?? 'idle',
    term: s.tty ? { id: s.tty.ref } : null,
    menu: s.dialog,
    blocked: blockOf(s.heldUp) as Block | null,
  }
}

let clock = () => Date.now()
let dice = () => Math.random()
let courier = makeDelivery({
  terminalOf: (id) => ttyOf(id) ?? null,
  claudeAgentsOn: () => settings.claudeAgents === true,
  agentJobOf: (id) => agentJobOf(id) ?? null,
  attachDrifted,
  attachAgentsTerminal: (id, cwd, job) => attachAgentsTerm(id, cwd, job),
  typeInto: (tid, text) => enterText(tid, text),
  isSdkSession: runsInSdk,
  sendToSdk: (id, text) => void deliverPrompt(id, text),
  sharedTerminalsAvailable: sharedTtysReady,
  startNewTerminal: (o) => void createSharedChat(o),
})

function* timeline(id: string): Iterable<TimelineItem> {
  const r = getChat(id)
  if (!r) return
  const evs = readerFor(r).events
  for (let i = evs.length - 1; i >= 0; i--) {
    const ev = evs[i]!
    yield { ts: ev.ts, isUser: ev.kind === 'user', commandName: ev.kind === 'user' ? (ev.command?.name ?? null) : null }
  }
}

function terminal(tid: string): TerminalPort {
  return {
    screen: async () => (await ttyScreen(tid))?.text ?? null,
    press: (d) => void pushKeys(tid, d),
    type: (t) => enterText(tid, t),
    choose: async (menuId, index) => (await pickInDialog(tid, menuId, { choice: index })).ok,
    sleep: (ms) => new Promise((r) => setTimeout(r, ms)),
    agentBusy: () => registryBusy(ttyChildPid(tid)),
  }
}

const unref = (t: NodeJS.Timeout) => (t.unref(), { cancel: () => clearTimeout(t) })

const host: ResumeHost = {
  now: () => clock(),
  random: () => dice(),
  setTimer: (fn, ms) => unref(setTimeout(fn, ms)),
  every: (fn, ms) => unref(setInterval(fn, ms)),
  loadStored: () => loadJson<unknown>(PATH, []),
  saveStored: (entries) => storeJson(PATH, entries),
  session: (id) => {
    const r = getChat(id)
    return r ? factsOf(view(r)) : null
  },
  publish: (id) => {
    const r = getChat(id)
    if (r) fanOut({ topic: 'chat.changed', chat: view(r) })
  },
  jobStopped: agentStopped,
  hasOpenApproval: (id) => pendingPermits().some((a) => a.chatRef === id),
  timeline,
  isSdkSession: runsInSdk,
  isSubscription: paysByPlan,
  account: getIdentity,
  providerTrouble: backendStatus,
  claudeSettingsPath: join(CLAUDE_DIR, 'settings.json'),
  loginContinue: () => settings.loginContinue !== false,
  storeLoginContinue: (on) => {
    settings.loginContinue = on
    storeSettings()
  },
  words: { afterSubscription: CARRY_ON_TEXT.claude, afterProvider: CARRY_ON_TEXT.provider, afterLogin: CARRY_ON_TEXT.login, manual: CARRY_ON_TEXT.manual, manualAfterLogin: CARRY_ON_TEXT.loginManual },
  machineWord: MACHINE,
  parseClockPhrase: parseWhen,
  deliver: (s, text) => courier(s, text),
  terminal,
  terminalOf: (id) => ttyOf(id) ?? null,
  readers,
  log: (...parts) => log('resume', ...parts),
}

const tracker = openResumeTracker(host)
carryOnWith({
  blocked: (id, held, at) => tracker.onBlockChange(id, blockOf(held) as Block | null, at),
  replied: tracker.onReply,
  noticed: tracker.onNotice,
  view: (s) => tracker.blockForClients(factsOf(s)),
})
tracker.start()

export const setKeepGoing = tracker.setAutoContinue
export const setLoginContinue = tracker.setLoginContinue
export const continueText = tracker.continueWords
export const tick = tracker.check
export const carryOnFor = tracker.resumeFor
export const forgetCarryOn = tracker.forgetAll
export const waitArmed = (lines: string[]) => readLimitLines(lines, readers)
export const drive = (io: TerminalPort, on: boolean, confirmed: () => boolean) => operateClaudeSwitch(io, readers, on, confirmed)
export const typeCarryOn = (io: { type(text: string): Promise<Typed>; keys(d: string): void; sleep(ms: number): Promise<void> }, text: string) =>
  typeOverPrefill({ type: io.type, press: io.keys, sleep: io.sleep }, text) as Promise<Typed>

/** Tests set the time and the dice. */
export function swapClock(now: () => number, random: () => number = Math.random): void {
  clock = now
  dice = random
}

const OUTCOME = { ok: 'sent', retry: 'later', typing: 'owner_text', no: 'nowhere' } as const
/** Tests take the continuation themselves instead of typing it anywhere. */
export function swapDelivery(f: (s: SessionFacts, text: string) => Promise<keyof typeof OUTCOME>): void {
  courier = async (s, text) => OUTCOME[await f(s, text)]
}
