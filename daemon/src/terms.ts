// Shared terminals, daemon side (docs/PROTOCOL.md, "Shared terminals"). The work is done by three pieces written
// from descriptions and kept as they came: terms/holders/ (finding the holders, their control connections, which
// session each runs, typing and keys, starting them, a phone's view), terms/window/ (the `hn` file, Claude Code's
// subcommands, a window on the Mac) and terms/sessions/ (typing prompts, menus, `claude agents` jobs, new sessions).
// This file hands them the daemon and exports them under the names the rest of the daemon uses.
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import { execFile } from 'node:child_process'
import { existsSync } from 'node:fs'
import type { WebSocket } from 'ws'
import { dbg, dbgProc, debugOn, exitOf } from './debug-log.ts'
import { CLAUDE_DIR, HOME, STATE_DIR, locateClaude, log } from './util.ts'
import { managedFor, getBackend, isClaudeEffort, runsInSdk, paysByPlan, providerEnv, storeManaged, settings, storeSettings, useBackend } from './store.ts'
import * as hub from './hub.ts'
import { undelete } from './deleted.ts'
import { moveHeld } from './held.ts'
import { rulesInEffect } from './permission-rules.ts'
import { whyFromRules } from './why.ts'
import { hideSecrets, titleFromPrompt, typedShortcut } from './normalize.ts'
import { mcpOwnMenu } from './mcp-screen.ts'
import { trialEnded } from './blockers.ts'
import { noteTrialOver } from './account.ts'
import { predatesBoot } from './reboot.ts'
import { dialogOf } from './term-link.ts'
import { autoCheckPick } from './term/auto-check.ts'
import { CodexError, codexExecutable, codexPipe, codexRecordOf, rpc } from './codex-link.ts'
import { concealedCwd } from './term/hidden.ts'
import { MACHINE, has, missingError } from './platform.ts'
import { openHolders, type PhoneSocket, type SessionTerm } from './terms/holders/holders.ts'
import { openWindows } from './terms/window/window.ts'
import { openSessions, type LiveSession, type Managed } from './terms/sessions/sessions.ts'
import { noteScreen } from './spinner-link.ts'
import { untrustedStart } from './folder-trust.ts'
import { isIsolated, isoStart, startArmed } from './iso/sessions.ts'

export type { KeysSent as Typed, LoginMethod } from './terms/holders/holders.ts'
/** What a session's record says of its shared terminal (hub.ts sends it as `term`). */
export type TtyView = SessionTerm

const holders = openHolders({
  claudeDir: () => CLAUDE_DIR,
  homeDir: () => HOME,
  findClaude: () => locateClaude(),
  machineWord: () => MACHINE,
  terminalApp: () => settings.terminalApp ?? null,
  setTerminalApp: (app) => {
    settings.terminalApp = app
    storeSettings()
  },
  fromBeforeBoot: (at) => predatesBoot(at),
  isHidden: (cwd) => concealedCwd(cwd),
  defaultProviderEnv: () => providerEnv(getBackend(null)),
  loadPty: () => import('node-pty'),
  getSession: (id) => hub.getChat(id) as any,
  listSessions: () => hub.listChatRecs() as any,
  // The server's own one-off run in a person's folder (folder-trust.ts) is never made a session.
  upsertSession: (id, patch) => (hub.isQuietChat(id) ? ({ ref: id, ...patch } as any) : (hub.upsertChat(id, patch as any) as any)),
  isSdk: (id) => runsInSdk(id),
  linkCleared: (from, to) => hub.goesOnAs(from, to),
  moveHeld: (from, to) => moveHeld(from, to),
  carryClearedTitle: (from, to) => hub.carryClearedTitle(from, to),
  codexBinary: () => codexExecutable().path ?? null,
  codexSocket: () => codexPipe() ?? null,
  codexReady: async () => {
    await rpc()
  },
  codexThread: (id) => {
    const t = codexRecordOf(id)
    return t ? { cwd: t.cwd, started: !!t.started } : null
  },
  codexError: (status, code, message) => new CodexError(status, code, message),
  log: (...parts) => log(...parts),
  debugProc: (file, args, fields) => (debugOn() ? dbgProc(file, args, fields as any) : null),
  debugExit: (term, exit) => dbg('proc', 'exit', { term, exit }),
})

const windows = openWindows({
  supportDir: STATE_DIR,
  nodePath: process.execPath,
  hnScript: join(dirname(fileURLToPath(import.meta.url)), 'termkeep', 'hn.ts'),
  env: process.env,
  findClaude: () => locateClaude(),
  canOpenWindows: () => has('openWindow'),
  unavailable: () => missingError('openWindow'),
  terminalApp: () => settings.terminalApp ?? null,
  holder: (id) => {
    const t = holders.info(id)
    return t ? { app: t.meta.terminal?.app ?? null, socket: t.meta.terminal?.socket ?? null, windows: t.state?.tty ?? t.meta.tty ?? 0 } : null
  },
  run: (file, args, timeout) =>
    new Promise((resolve, reject) => execFile(file, args, { timeout }, (e, out, err) => (e ? reject(new Error(String(err ?? '').trim() || e.message)) : resolve(String(out))))),
  exists: existsSync,
  alive: (pid) => {
    try {
      process.kill(pid, 0)
      return true
    } catch {
      return false
    }
  },
  log: (...parts) => log(...parts),
})

/**
 * Every Claude Code start in a shared terminal passes here: one that must run isolated (a client's isolated start, or
 * any start of a session that ran isolated, resumed or forked) runs its container's relay instead (iso/sessions.ts).
 */
function startClaudeTerm(o: { sessionId: string; cwd: string; args: string[]; env?: Record<string, string>; origin: 'terminal' | 'hypernova' }): string {
  const iso = isoStart(o)
  if (!iso) return holders.startTermSession(o)
  const env = { ...(o.env ?? {}), HN_ISO_ENV_NAMES: iso.envNames.join(',') }
  const { id } = holders.startHolder({ file: iso.file, cwd: o.cwd, args: iso.args, env, cols: 100, rows: 34, origin: o.origin, sessionId: o.sessionId, autoTrust: false })
  log('started isolated terminal', id, 'for', o.sessionId.slice(0, 8), 'in', o.cwd)
  return id
}

const menuOn = (lines: string[]) => {
  const m = dialogOf(lines)
  return mcpOwnMenu(m, lines) ? null : m
}

const sessions = openSessions({
  // Every screen the sessions piece reads also gives the session its spinner's word (spinner-link.ts).
  holders: {
    ...holders,
    startTermSession: (o) => startClaudeTerm(o),
    screen: async (id: string) => {
      const text = await holders.screen(id)
      if (text != null) noteScreen(id, text, (sessionId) => sessions.attachDrifted(id, sessionId))
      return text
    },
  },
  getSession: (id) => hub.getChat(id) as LiveSession | undefined,
  listSessions: () => hub.listChatRecs() as LiveSession[],
  upsertSession: (id, patch) => hub.upsertChat(id, patch as any) as LiveSession,
  ensureParsed: (s) => void hub.readerFor(s as any),
  pendingApprovals: (s) => hub.view(s as any).openPermitRefs.length,
  isCodex: (s) => hub.isCodexChat(s as any),
  agentJobOf: (id) => hub.agentJobOf(id),
  sessionOfAgentJob: (job) => hub.sessionOfAgentJob(job),
  agentJobState: (job) => hub.agentJobState(job),
  noteAgentJob: (id, job) => hub.noteAgentJob(id, job),
  claudeAgentsOn: () => settings.claudeAgents === true,
  notePaste: (term, client, text) => hub.rememberPaste(term, client, text),
  forgetPaste: (term, client, ms) => hub.dropPaste(term, client, ms),
  keepTyped: (term, client, ms) => hub.keepTyped(term, client, ms),
  typedCommand: (text) => typedShortcut(text, () => null),
  promptTitle: (prompt) => titleFromPrompt(prompt),
  // A person's own /mcp (its list, a server's page, its tools) isn't a menu for the phones: it's not a question Claude asks, and a
  // page prints a server's whole command line.
  readMenu: (lines) => menuOn(lines) as any,
  maskText: (text) => hideSecrets(text),
  noteScreenTokens: (id, tokens, seconds) => hub.noteScreenTokens(id, tokens, seconds),
  noteDialogOnScreen: (id, dialog) => hub.noteDialogOnScreen(id, dialog),
  noteTermDialog: (id, dialog, card) => hub.noteTermDialog(id, dialog, card),
  whyOfCommand: (s, command) => {
    try {
      const allow = [...new Set([...hub.sessionAllowedTools(s.ref), ...hub.sessionAlwaysRules(s.ref)])]
      return whyFromRules('Bash', { command }, s.askMode ?? null, s.workFolder, rulesInEffect(s.workFolder, { allow }), HOME)
    } catch {
      return null
    }
  },
  trialEnded: (title) => !!title && trialEnded(title),
  isSubscription: (id) => paysByPlan(id),
  noteTrialEnded: (at, id) => noteTrialOver(at, id),
  findClaude: () => locateClaude(),
  // A folder Claude Code hasn't trusted: the start is refused with Claude Code's question for the client to ask (folder-trust.ts).
  runClaude: (file, args, cwd) =>
    new Promise((resolve, reject) => {
      const ended = dbgProc(file, args)
      execFile(file, args, { cwd, timeout: 30_000 }, (e, out, err) => {
        ended(exitOf(e))
        const said = `${out}\n${err}`
        const untrusted = untrustedStart(said, cwd)
        if (!untrusted) return resolve(said)
        log('claude --bg refused an untrusted folder:', cwd, untrusted.code)
        reject(untrusted)
      })
    }),
  getManaged: (id) => managedFor(id) as Managed | undefined,
  saveManaged: (m) => storeManaged(m as any),
  useProvider: (id) => useBackend(id) as any,
  providerEnv: (p) => providerEnv(p as any),
  isClaudeEffort: (e): e is string => isClaudeEffort(e),
  undelete: (id) => undelete(id),
  log: (...parts) => log(...parts),
})

// ── Holders ──────────────────────────────────────────────────────────────
export const scanTtys = (): void => holders.scan()
export const ensureTty = (id: string): void => holders.ensure(id)
export const awaitTty = (id: string, ms?: number): Promise<boolean> => holders.waitFor(id, ms)
export const onTtyExit = (id: string, f: (code: number | null, text: string | null) => void): void => holders.onExit(id, f)
export const ttyAlive = (id: string, pid: number | null): boolean => holders.alive(id, pid)
export const ttyOf = (sessionId: string): string | null => holders.termOf(sessionId)
export const ttyChildPid = (id: string): number | null => holders.childPid(id)
export const bypassOk = (args: string[] | undefined): boolean => holders.bypassAllowed(args)
export const swapCodexHolders = (h: { follow: (id: string, cwd: string, origin: 'terminal' | 'hypernova') => Promise<boolean> }): void => holders.useCodexFollower(h)
export const ttyScreen = (id: string) => holders.termScreen(id)
export const pushKeys = (id: string, data: string): boolean => holders.pressKeys(id, data)
/** A `claude attach` holder's agent made to draw for [size] (default its own): another client may have drawn it last. */
export const redrawAttach = (id: string, size?: { cols: number; rows: number }): Promise<boolean> => holders.redrawFor(id, size)
export const endTty = (id: string): boolean => holders.endTerm(id)
export const moveTty = (from: string, to: string | null, text?: string): boolean => holders.moveTerm(from, to, text)
export const stopTty = (id: string, pid: number | null): void => holders.stopTerm(id, pid)
export const endTtyAndWait = (id: string, ms?: number): Promise<boolean> => holders.endTermAndWait(id, ms)
export const startTtyChat = (o: { sessionId: string; cwd: string; args: string[]; env: Record<string, string>; origin: 'terminal' | 'hypernova' }): string => startClaudeTerm(o)
export const startSigninTty = (method: 'subscription' | 'console') => holders.startLoginTerm(method)
export const endSigninTtys = (): void => holders.endLoginTerms()
export const startCodexTty = (o: { sessionId: string | null; cwd: string; args: string[]; origin: 'terminal' | 'hypernova'; autoTrust: boolean; env?: Record<string, string> }): string => holders.startCodexTerm(o)
export const openCodexTty = (id: string): Promise<string> => holders.openCodexTerminal(id)
export const sharedTtysReady = (): Promise<boolean> => holders.sharedTerminalsAvailable()
export const ttyTicket = (termId: string, device: string | null): string => holders.terminalTicket(termId, device)
export const cashTicket = (ticket: string) => holders.redeemTicket(ticket)
export const bridgePhone = (termId: string, ws: WebSocket, cols: number, rows: number): void => holders.relayPhone(termId, ws as unknown as PhoneSocket, cols, rows)
export const isScroll = (data: unknown): data is string => holders.isScroll(data)

// ── The `hn` file, Claude Code's subcommands, a window on the Mac ────────
export const HN_PATH = windows.hnPath
export const writeHnLauncher = (): void => windows.writeHnBin()
export const refreshClaudeShortcuts = (): void => windows.refreshClaudeCommands()
export const openOnComputer = (termId: string): Promise<{ app: string; already: boolean }> => windows.openOnMac(termId)

// ── Sessions in shared terminals ─────────────────────────────────────────
export const enterText = (id: string, text: string, replace = false, clientId?: string) => sessions.typeInto(id, text, replace, clientId)
export const unqueue = (id: string) => sessions.unqueue(id)
export const changeTtyMode = (id: string, mode: string) => sessions.switchTermMode(id, mode)
export const drawnForTyping = (id: string): Promise<void> => sessions.drawnForTyping(id)
/** The menu on terminal [id]'s screen now, also one an open ask keeps off its session; null when there's none. */
export async function menuShown(id: string): Promise<ReturnType<typeof menuOn>> {
  const text = await holders.screen(id)
  return text == null ? null : menuOn(text.split('\n'))
}
export const watchDialogs = (): Promise<void> => sessions.watchMenus()
export const menusQuiet: Set<string> = sessions.menusQuiet
/** The callers' pick (choice, alt, cancel) in the terminal piece's words (selection, alternate, backOut). */
export const pickInDialog = (id: string, menuId: string, pick: { choice?: number; alt?: boolean; cancel?: boolean; move?: -1 | 1; step?: number }) =>
  sessions.answerMenu(id, menuId, autoCheckPick(menuId, {
    ...(pick.choice !== undefined ? { selection: pick.choice } : {}),
    ...(pick.alt !== undefined ? { alternate: pick.alt } : {}),
    ...(pick.cancel !== undefined ? { backOut: pick.cancel } : {}),
    ...(pick.move !== undefined ? { move: pick.move } : {}),
    ...(pick.step !== undefined ? { step: pick.step } : {}),
  }))
export const attachDrifted = (termId: string, sessionId: string): boolean => sessions.attachDrifted(termId, sessionId)
export const attachAgentsTerm = (sessionId: string, cwd: string, job: string, ms?: number): Promise<string | null> => sessions.attachAgentsTerm(sessionId, cwd, job, ms)
export const watchHandedBack = (sessionId: string): Promise<void> => sessions.watchHandedBack(sessionId)
export const attachWaitingJobs = (): void => sessions.attachWaitingJobs()
// An isolated session never runs as a `claude agents` job on the server: it comes back in its container instead.
export const createAgentsSession = (o: Parameters<typeof sessions.createAgentsSession>[0]): Promise<string> =>
  startArmed() || isIsolated(o.resume)
    ? Promise.resolve(sessions.createSharedSession({ cwd: o.cwd, prompt: o.prompt, resume: o.resume, model: o.model, permissionMode: o.permissionMode, effort: o.effort }))
    : sessions.createAgentsSession(o)
export const createSharedChat = (o: Parameters<typeof sessions.createSharedSession>[0]): string => sessions.createSharedSession(o)
export const startedTty = (sessionId: string): string | null => sessions.startedTerm(sessionId)
