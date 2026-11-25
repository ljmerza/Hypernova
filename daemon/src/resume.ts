// Modified by Leonardo Merza, 2026. See NOTICE.
// Carrying on after a limit or a lost login (docs/PROTOCOL.md, "Auto-continue", "After signing in
// again"), under the names the rest of the daemon uses. The tracker, Claude Code's switch and
// delivery are in resume/, written from a description and kept as they came; this file only
// connects them to the hub, the account and the terminals.
import { join } from 'node:path'
import { CLAUDE_DIR, SUPPORT, log, readJson, writeJson } from './util.ts'
import { agentJobOf, agentStopped, broadcast, ensureParsed, getSession, pendingApprovals, resumeWith, view, type Session } from './hub.ts'
import { isSdk, isSubscription, saveSettings, settings } from './store.ts'
import { getAccount, providerStatus } from './account.ts'
import { CONTINUE_TEXT, parseWhen } from './blockers.ts'
import { answerMenu, attachAgentsTerm, attachDrifted, createSharedSession, pressKeys, sharedTerminalsAvailable, termChildPid, termOf, termScreen, typeInto, type Typed } from './terms.ts'
import { sendPrompt } from './runner.ts'
import { boxLines, boxText, isWorking, menuOf, registryBusy } from './term-link.ts'
import { MACHINE } from './platform.ts'
import { openResumeTracker } from './resume/tracker.ts'
import { makeDelivery } from './resume/delivery.ts'
import { readLimitLines } from './resume/limit-lines.ts'
import { operateClaudeSwitch, typeOverPrefill } from './resume/switch-terminal.ts'
import type { Block, DeliveryOutcome, ResumeHost, ScreenReaders, SessionFacts, TerminalPort, TimelineItem } from './resume/contract.ts'
import { blockOf, ownState } from './own-names.ts'

export { ResumeRefusal as ResumeError } from './resume/contract.ts'
export type TermIO = TerminalPort

const PATH = join(SUPPORT, 'resume.json')
// The tracker reads a menu in the screen reader's own names (id, title, options' labels); term-link gives the wire's.
const findMenu = (lines: string[]) => {
  const m = menuOf(lines)
  return m ? { id: m.ref, title: m.heading, options: m.alternatives.map((o) => ({ label: o.caption })) } : null
}
const readers: ScreenReaders = { findBox: boxLines, boxWords: boxText, looksBusy: isWorking, findMenu }

/** A session as the tracker reads it: the server's own names and words (own-names.ts); the record has the wire's. */
function factsOf(s: Session): SessionFacts {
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
let deliverer = makeDelivery({
  terminalOf: (id) => termOf(id) ?? null,
  claudeAgentsOn: () => settings.claudeAgents === true,
  agentJobOf: (id) => agentJobOf(id) ?? null,
  attachDrifted,
  attachAgentsTerminal: (id, cwd, job) => attachAgentsTerm(id, cwd, job),
  typeInto: (tid, text) => typeInto(tid, text),
  isSdkSession: isSdk,
  sendToSdk: (id, text) => void sendPrompt(id, text),
  sharedTerminalsAvailable,
  startNewTerminal: (o) => void createSharedSession(o),
})

function* timeline(id: string): Iterable<TimelineItem> {
  const r = getSession(id)
  if (!r) return
  const evs = ensureParsed(r).events
  for (let i = evs.length - 1; i >= 0; i--) {
    const ev = evs[i]!
    yield { ts: ev.ts, isUser: ev.kind === 'user', commandName: ev.kind === 'user' ? (ev.command?.name ?? null) : null }
  }
}

function terminal(tid: string): TerminalPort {
  return {
    screen: async () => (await termScreen(tid))?.text ?? null,
    press: (d) => void pressKeys(tid, d),
    type: (t) => typeInto(tid, t),
    choose: async (menuId, index) => (await answerMenu(tid, menuId, { choice: index })).ok,
    sleep: (ms) => new Promise((r) => setTimeout(r, ms)),
    agentBusy: () => registryBusy(termChildPid(tid)),
  }
}

const unref = (t: NodeJS.Timeout) => (t.unref(), { cancel: () => clearTimeout(t) })

const host: ResumeHost = {
  now: () => clock(),
  random: () => dice(),
  setTimer: (fn, ms) => unref(setTimeout(fn, ms)),
  every: (fn, ms) => unref(setInterval(fn, ms)),
  loadStored: () => readJson<unknown>(PATH, []),
  saveStored: (entries) => writeJson(PATH, entries),
  session: (id) => {
    const r = getSession(id)
    return r ? factsOf(view(r)) : null
  },
  publish: (id) => {
    const r = getSession(id)
    if (r) broadcast({ topic: 'chat.changed', chat: view(r) })
  },
  jobStopped: agentStopped,
  hasOpenApproval: (id) => pendingApprovals().some((a) => a.chatRef === id),
  timeline,
  isSdkSession: isSdk,
  isSubscription,
  account: getAccount,
  providerTrouble: providerStatus,
  claudeSettingsPath: join(CLAUDE_DIR, 'settings.json'),
  loginContinue: () => settings.loginContinue !== false,
  storeLoginContinue: (on) => {
    settings.loginContinue = on
    saveSettings()
  },
  words: { afterSubscription: CONTINUE_TEXT.claude, afterProvider: CONTINUE_TEXT.provider, afterLogin: CONTINUE_TEXT.login, manual: CONTINUE_TEXT.manual, manualAfterLogin: CONTINUE_TEXT.loginManual },
  machineWord: MACHINE,
  parseClockPhrase: parseWhen,
  deliver: (s, text) => deliverer(s, text),
  terminal,
  terminalOf: (id) => termOf(id) ?? null,
  readers,
  log: (...parts) => log('resume', ...parts),
}

const tracker = openResumeTracker(host)
resumeWith({
  blocked: (id, held, at) => tracker.onBlockChange(id, blockOf(held) as Block | null, at),
  replied: tracker.onReply,
  noticed: tracker.onNotice,
  view: (s) => tracker.blockForClients(factsOf(s)),
})
tracker.start()

export const setAutoContinue = tracker.setAutoContinue
export const setLoginContinue = tracker.setLoginContinue
export const continueText = tracker.continueWords
export const tick = tracker.check
export const resumeFor = tracker.resumeFor
export const resetResume = tracker.forgetAll
export const armedOnScreen = (lines: string[]) => readLimitLines(lines, readers)
export const drive = (io: TerminalPort, on: boolean, confirmed: () => boolean) => operateClaudeSwitch(io, readers, on, confirmed)
export const typeContinue = (io: { type(text: string): Promise<Typed>; keys(d: string): void; sleep(ms: number): Promise<void> }, text: string) =>
  typeOverPrefill({ type: io.type, press: io.keys, sleep: io.sleep }, text) as Promise<Typed>

/** Tests set the time and the dice. */
export function useClock(now: () => number, random: () => number = Math.random): void {
  clock = now
  dice = random
}

const OUTCOME = { ok: 'sent', retry: 'later', typing: 'owner_text', no: 'nowhere' } as const
/** Tests take the continuation themselves instead of typing it anywhere. */
export function useDeliver(f: (s: SessionFacts, text: string) => Promise<keyof typeof OUTCOME>): void {
  deliverer = async (s, text) => OUTCOME[await f(s, text)]
}
