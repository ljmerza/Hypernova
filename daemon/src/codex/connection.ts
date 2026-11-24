// The one connection to the app-server: asking for it, retrying, turning Codex on and off,
// and the codex-state.json file. Used by core.ts.
import path from 'node:path'
import { AppServerLink, type WireMessage } from './appserver.ts'
import { FLOOR_VERSION, type Install } from './install.ts'
import type { CodexHost } from './contract.ts'

export type CodexRefusal = Error & { status: number; code: string }

export class CodexRefused extends Error {
  status: number
  code: string
  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'CodexRefused'
    this.status = status
    this.code = code
  }
}

export const NO_CODEX_WORDS = 'Codex isn’t installed on this computer, or it’s too old for Hypernova.'

export const messageOf = (e: unknown): string => (e instanceof Error ? e.message : String(e))

export type ConnectionTiming = { retryBaseMs?: number; retryMaxMs?: number }

export type Connection = ReturnType<typeof openConnection>

export function openConnection(
  host: CodexHost,
  install: Install,
  handlers: { notification(link: AppServerLink, m: WireMessage): void; serverRequest(link: AppServerLink, m: WireMessage): void },
  timing: ConnectionTiming = {},
) {
  const base = timing.retryBaseMs ?? 1000
  const max = timing.retryMaxMs ?? 60_000
  const stateFile = path.join(host.stateDir, 'codex-state.json')

  let link: AppServerLink | null = null
  let attempt: Promise<AppServerLink> | null = null
  let problem: string | null = null
  let socket: string | null = null
  let backoff = base
  let retryTimer: ReturnType<typeof setTimeout> | null = null

  const changeListeners: (() => void)[] = []
  const connectListeners: (() => void)[] = []
  const turnedOnListeners: (() => void)[] = []

  function runAll(list: (() => void)[]): void {
    for (const f of list) {
      try { f() } catch (e) { host.log('codex: listener failed', messageOf(e)) }
    }
  }

  function writeState(ok: boolean): void {
    try {
      if (ok) {
        const c = install.check()
        host.writeJsonFile(stateFile, { ok: true, socket, binary: c.path, version: c.version })
      } else {
        host.writeJsonFile(stateFile, { ok: false, socket: null, binary: null, version: null })
      }
    } catch { /* a state file that can't be written is not fatal */ }
  }

  function scheduleRetry(): void {
    if (!host.isCodexOn() || retryTimer) return
    const wait = backoff
    backoff = Math.min(backoff * 2, max)
    retryTimer = setTimeout(() => {
      retryTimer = null
      needLink().catch(() => {})
    }, wait)
    retryTimer.unref?.()
  }

  function cancelRetry(): void {
    if (retryTimer) clearTimeout(retryTimer)
    retryTimer = null
  }

  async function tryConnect(): Promise<AppServerLink> {
    const c = install.check()
    if (!c.path) throw new CodexRefused(409, 'codex_missing', 'Codex isn’t installed on this computer.')
    if (!c.ok) {
      throw new CodexRefused(409, 'codex_outdated', `Hypernova needs Codex ${FLOOR_VERSION} or later (this one is ${c.version ?? 'unknown'}). Run \`codex update\`.`)
    }
    const l = new AppServerLink()
    l.onNotification = (m) => {
      try { handlers.notification(l, m) } catch (e) { host.log('codex: notification failed', m.method, messageOf(e)) }
    }
    l.onServerRequest = (m) => {
      try { handlers.serverRequest(l, m) } catch (e) { host.log('codex: request failed', m.method, messageOf(e)) }
    }
    l.onClosed = () => {
      if (link !== l) return
      link = null
      host.log('codex: disconnected')
      host.trace('proc', 'codex-disconnected')
      writeState(false)
      runAll(changeListeners)
      scheduleRetry()
    }
    let sock: string
    try {
      sock = await install.sharedSocket(c.path)
      await l.connect(sock, host.appVersion)
    } catch (e) {
      l.close()
      if (!host.isCodexOn()) throw new CodexRefused(409, 'codex_disabled', 'Codex is turned off for Hypernova.')
      const p = `Couldn’t reach Codex: ${messageOf(e)}`
      if (p !== problem) {
        problem = p
        host.log(`codex: ${p}`)
        runAll(changeListeners)
      }
      scheduleRetry()
      throw new CodexRefused(503, 'codex_unreachable', p)
    }
    if (!host.isCodexOn()) {
      l.close()
      throw new CodexRefused(409, 'codex_disabled', 'Codex is turned off for Hypernova.')
    }
    link = l
    socket = sock
    backoff = base
    problem = null
    host.log(`codex: connected ${c.version} ${sock}`)
    host.trace('proc', 'codex-connected', { version: c.version })
    writeState(true)
    runAll(connectListeners)
    runAll(changeListeners)
    return l
  }

  function needLink(): Promise<AppServerLink> {
    if (link?.isOpen) return Promise.resolve(link)
    if (!host.isCodexOn()) {
      return Promise.reject(new CodexRefused(409, 'codex_disabled', 'Codex is turned off for Hypernova. On your computer, run hypernova codex on.'))
    }
    if (attempt) return attempt
    const a = tryConnect().finally(() => { if (attempt === a) attempt = null })
    attempt = a
    return a
  }

  function setEnabled(on: boolean): void {
    if (on === host.isCodexOn()) return
    host.setCodexOn(on)
    if (on) {
      backoff = base
      needLink().catch(() => {})
      runAll(turnedOnListeners)
    } else {
      cancelRetry()
      const l = link
      link = null
      l?.close()
      problem = null
      writeState(false)
    }
    runAll(changeListeners)
  }

  function startLink(): void {
    if (host.isCodexOn()) needLink().catch(() => {})
    else writeState(false)
  }

  return {
    needLink,
    setEnabled,
    startLink,
    isEnabled: () => host.isCodexOn(),
    liveLink: (): AppServerLink | null => (link?.isOpen ? link : null),
    isLinked: () => !!link?.isOpen,
    socketInUse: () => socket,
    problem: () => problem,
    onConnectionChange: (f: () => void) => { changeListeners.push(f) },
    onConnect: (f: () => void) => { connectListeners.push(f) },
    onTurnedOn: (f: () => void) => { turnedOnListeners.push(f) },
    dropLink(): void {
      const l = link
      link = null
      l?.close()
    },
  }
}
