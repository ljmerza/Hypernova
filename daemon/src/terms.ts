// Modified by Leonardo Merza, 2026. See NOTICE.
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
import { CLAUDE_DIR, HOME, SUPPORT, findClaude, log } from './util.ts'
import { getManaged, getProvider, isClaudeEffort, isSdk, isSubscription, providerEnv, saveManaged, settings, saveSettings, useProvider } from './store.ts'
import * as hub from './hub.ts'
import { undelete } from './deleted.ts'
import { linkCleared } from './cleared.ts'
import { moveHeld } from './held.ts'
import { rulesInEffect } from './permission-rules.ts'
import { whyFromRules } from './why.ts'
import { maskSecrets, promptTitle, typedCommand } from './normalize.ts'
import { mcpOwnMenu } from './mcp-screen.ts'
import { trialEnded } from './blockers.ts'
import { noteTrialEnded } from './account.ts'
import { fromBeforeBoot } from './reboot.ts'
import { menuOf } from './term-link.ts'
import { CodexError, codexBinary, codexSocketPath, getThread, rpc } from './codex-link.ts'
import { isHiddenCwd } from './term/hidden.ts'
import { MACHINE, has, unavailable } from './platform.ts'
import { openHolders, type PhoneSocket, type SessionTerm } from './terms/holders/holders.ts'
import { openWindows } from './terms/window/window.ts'
import { openSessions, type LiveSession, type Managed } from './terms/sessions/sessions.ts'
import { noteScreen } from './spinner-link.ts'

export type { Typed, LoginMethod } from './terms/holders/holders.ts'
/** What a session's record says of its shared terminal (hub.ts sends it as `term`). */
export type TermView = SessionTerm

const holders = openHolders({
  claudeDir: () => CLAUDE_DIR,
  homeDir: () => HOME,
  findClaude: () => findClaude(),
  machineWord: () => MACHINE,
  terminalApp: () => settings.terminalApp ?? null,
  setTerminalApp: (app) => {
    settings.terminalApp = app
    saveSettings()
  },
  fromBeforeBoot: (at) => fromBeforeBoot(at),
  isHidden: (cwd) => isHiddenCwd(cwd),
  defaultProviderEnv: () => providerEnv(getProvider(null)),
  loadPty: () => import('node-pty'),
  getSession: (id) => hub.getSession(id) as any,
  listSessions: () => hub.listSessionRecs() as any,
  upsertSession: (id, patch) => hub.upsertSession(id, patch as any) as any,
  isSdk: (id) => isSdk(id),
  linkCleared: (from, to) => linkCleared(from, to),
  moveHeld: (from, to) => moveHeld(from, to),
  carryClearedTitle: (from, to) => hub.carryClearedTitle(from, to),
  codexBinary: () => codexBinary().path ?? null,
  codexSocket: () => codexSocketPath() ?? null,
  codexReady: async () => {
    await rpc()
  },
  codexThread: (id) => {
    const t = getThread(id)
    return t ? { cwd: t.cwd, started: !!t.started } : null
  },
  codexError: (status, code, message) => new CodexError(status, code, message),
  log: (...parts) => log(...parts),
  debugProc: (file, args, fields) => (debugOn() ? dbgProc(file, args, fields as any) : null),
  debugExit: (term, exit) => dbg('proc', 'exit', { term, exit }),
})

const windows = openWindows({
  supportDir: SUPPORT,
  nodePath: process.execPath,
  hnScript: join(dirname(fileURLToPath(import.meta.url)), 'termkeep', 'hn.ts'),
  env: process.env,
  findClaude: () => findClaude(),
  canOpenWindows: () => has('openWindow'),
  unavailable: () => unavailable('openWindow'),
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

const sessions = openSessions({
  // Every screen the sessions piece reads also gives the session its spinner's word (spinner-link.ts).
  holders: {
    ...holders,
    screen: async (id: string) => {
      const text = await holders.screen(id)
      if (text != null) noteScreen(id, text, (sessionId) => sessions.attachDrifted(id, sessionId))
      return text
    },
  },
  getSession: (id) => hub.getSession(id) as LiveSession | undefined,
  listSessions: () => hub.listSessionRecs() as LiveSession[],
  upsertSession: (id, patch) => hub.upsertSession(id, patch as any) as LiveSession,
  ensureParsed: (s) => void hub.ensureParsed(s as any),
  pendingApprovals: (s) => hub.view(s as any).openPermitRefs.length,
  isCodex: (s) => hub.isCodexRec(s as any),
  agentJobOf: (id) => hub.agentJobOf(id),
  sessionOfAgentJob: (job) => hub.sessionOfAgentJob(job),
  agentJobState: (job) => hub.agentJobState(job),
  noteAgentJob: (id, job) => hub.noteAgentJob(id, job),
  claudeAgentsOn: () => settings.claudeAgents === true,
  notePaste: (term, client, text) => hub.notePaste(term, client, text),
  forgetPaste: (term, client, ms) => hub.forgetPaste(term, client, ms),
  keepTyped: (term, client, ms) => hub.keepTyped(term, client, ms),
  typedCommand: (text) => typedCommand(text, () => null),
  promptTitle: (prompt) => promptTitle(prompt),
  // A person's own /mcp (its list, a server's page, its tools) isn't a menu for the phones: it's not a question Claude asks, and a
  // page prints a server's whole command line (docs/DECISIONS.md, "Terminal menus never carry a secret to the phone").
  readMenu: (lines) => {
    const m = menuOf(lines)
    return mcpOwnMenu(m, lines) ? null : (m as any)
  },
  maskText: (text) => maskSecrets(text),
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
  isSubscription: (id) => isSubscription(id),
  noteTrialEnded: (at, id) => noteTrialEnded(at, id),
  findClaude: () => findClaude(),
  runClaude: (file, args, cwd) =>
    new Promise((resolve) => {
      const ended = dbgProc(file, args)
      execFile(file, args, { cwd, timeout: 30_000 }, (e, out, err) => {
        ended(exitOf(e))
        resolve(`${out}\n${err}`)
      })
    }),
  getManaged: (id) => getManaged(id) as Managed | undefined,
  saveManaged: (m) => saveManaged(m as any),
  useProvider: (id) => useProvider(id) as any,
  providerEnv: (p) => providerEnv(p as any),
  isClaudeEffort: (e): e is string => isClaudeEffort(e),
  undelete: (id) => undelete(id),
  log: (...parts) => log(...parts),
})

// ── Holders ──────────────────────────────────────────────────────────────
export const scanTerms = (): void => holders.scan()
export const ensureTerm = (id: string): void => holders.ensure(id)
export const waitForTerm = (id: string, ms?: number): Promise<boolean> => holders.waitFor(id, ms)
export const onTermExit = (id: string, f: (code: number | null, text: string | null) => void): void => holders.onExit(id, f)
export const termAlive = (id: string, pid: number | null): boolean => holders.alive(id, pid)
export const termOf = (sessionId: string): string | null => holders.termOf(sessionId)
export const termChildPid = (id: string): number | null => holders.childPid(id)
export const bypassAllowed = (args: string[] | undefined): boolean => holders.bypassAllowed(args)
export const useCodexHolders = (h: { follow: (id: string, cwd: string, origin: 'terminal' | 'hypernova') => Promise<boolean> }): void => holders.useCodexFollower(h)
export const termScreen = (id: string) => holders.termScreen(id)
export const pressKeys = (id: string, data: string): boolean => holders.pressKeys(id, data)
/** A `claude attach` holder's agent made to draw for [size] (default its own): another client may have drawn it last. */
export const redrawAttach = (id: string, size?: { cols: number; rows: number }): Promise<boolean> => holders.redrawFor(id, size)
export const endTerm = (id: string): boolean => holders.endTerm(id)
export const moveTerm = (from: string, to: string | null, text?: string): boolean => holders.moveTerm(from, to, text)
export const stopTerm = (id: string, pid: number | null): void => holders.stopTerm(id, pid)
export const endTermAndWait = (id: string, ms?: number): Promise<boolean> => holders.endTermAndWait(id, ms)
export const startTermSession = (o: { sessionId: string; cwd: string; args: string[]; env: Record<string, string>; origin: 'terminal' | 'hypernova' }): string => holders.startTermSession(o)
export const startLoginTerm = (method: 'subscription' | 'console') => holders.startLoginTerm(method)
export const endLoginTerms = (): void => holders.endLoginTerms()
export const startCodexTerm = (o: { sessionId: string | null; cwd: string; args: string[]; origin: 'terminal' | 'hypernova'; autoTrust: boolean; env?: Record<string, string> }): string => holders.startCodexTerm(o)
export const openCodexTerminal = (id: string): Promise<string> => holders.openCodexTerminal(id)
export const sharedTerminalsAvailable = (): Promise<boolean> => holders.sharedTerminalsAvailable()
export const terminalTicket = (termId: string, device: string | null): string => holders.terminalTicket(termId, device)
export const redeemTicket = (ticket: string) => holders.redeemTicket(ticket)
export const relayPhone = (termId: string, ws: WebSocket, cols: number, rows: number): void => holders.relayPhone(termId, ws as unknown as PhoneSocket, cols, rows)
export const isScroll = (data: unknown): data is string => holders.isScroll(data)

// ── The `hn` file, Claude Code's subcommands, a window on the Mac ────────
export const HN_BIN = windows.hnPath
export const writeHnBin = (): void => windows.writeHnBin()
export const refreshClaudeCommands = (): void => windows.refreshClaudeCommands()
export const openOnMac = (termId: string): Promise<{ app: string; already: boolean }> => windows.openOnMac(termId)

// ── Sessions in shared terminals ─────────────────────────────────────────
export const typeInto = (id: string, text: string, replace = false, clientId?: string) => sessions.typeInto(id, text, replace, clientId)
export const unqueue = (id: string) => sessions.unqueue(id)
export const switchTermMode = (id: string, mode: string) => sessions.switchTermMode(id, mode)
export const drawnForTyping = (id: string): Promise<void> => sessions.drawnForTyping(id)
export const watchMenus = (): Promise<void> => sessions.watchMenus()
export const menusQuiet: Set<string> = sessions.menusQuiet
// The routes and carrying on name a pick in the server's words; the terminals piece takes the menu body's (selection, alternate, backOut).
export const answerMenu = (id: string, menuId: string, pick: { choice?: number; alt?: boolean; cancel?: boolean; move?: -1 | 1; step?: number }) =>
  sessions.answerMenu(id, menuId, {
    ...(pick.choice !== undefined ? { selection: pick.choice } : {}),
    ...(pick.alt !== undefined ? { alternate: pick.alt } : {}),
    ...(pick.cancel !== undefined ? { backOut: pick.cancel } : {}),
    ...(pick.move !== undefined ? { move: pick.move } : {}),
    ...(pick.step !== undefined ? { step: pick.step } : {}),
  })
export const attachDrifted = (termId: string, sessionId: string): boolean => sessions.attachDrifted(termId, sessionId)
export const attachAgentsTerm = (sessionId: string, cwd: string, job: string, ms?: number): Promise<string | null> => sessions.attachAgentsTerm(sessionId, cwd, job, ms)
export const watchHandedBack = (sessionId: string): Promise<void> => sessions.watchHandedBack(sessionId)
export const attachWaitingJobs = (): void => sessions.attachWaitingJobs()
export const createAgentsSession = (o: Parameters<typeof sessions.createAgentsSession>[0]): Promise<string> => sessions.createAgentsSession(o)
export const createSharedSession = (o: Parameters<typeof sessions.createSharedSession>[0]): string => sessions.createSharedSession(o)
export const startedTerm = (sessionId: string): string | null => sessions.startedTerm(sessionId)
