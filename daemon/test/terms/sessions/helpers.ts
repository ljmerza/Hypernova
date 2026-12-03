// Shared test scaffolding. Imports only Node's own modules statically: setup() sets the environment
// before anything from given/ or the module is imported.
import fs from 'node:fs'
import os from 'node:os'
import net from 'node:net'
import path from 'node:path'
import { execFile, spawn, type ChildProcess } from 'node:child_process'
import { fileURLToPath } from 'node:url'

export const sleep = (ms: number) => new Promise<void>(r => setTimeout(r, ms))

export async function until(f: () => boolean | Promise<boolean>, ms = 8000, step = 25): Promise<boolean> {
  const end = Date.now() + ms
  for (;;) {
    if (await f()) return true
    if (Date.now() >= end) return false
    await sleep(step)
  }
}

export function pidAlive(pid: number | null | undefined): boolean {
  if (!pid) return false
  try {
    process.kill(pid, 0)
    return true
  } catch (e: any) {
    return e?.code === 'EPERM'
  }
}

const HERE = path.dirname(fileURLToPath(import.meta.url))

export type Dirs = { root: string; support: string; logs: string; agent: string; home: string; work: string; bin: string }

/** The test's own folder, the variables the specification lists, then the imports. */
export async function setup(name: string) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), `hs-${name}-`))
  const dirs: Dirs = {
    root,
    support: path.join(root, 'support'),
    logs: path.join(root, 'logs'),
    agent: path.join(root, 'agent'),
    home: path.join(root, 'home'),
    work: path.join(root, 'work'),
    bin: path.join(root, 'bin'),
  }
  for (const d of Object.values(dirs)) fs.mkdirSync(d, { recursive: true, mode: 0o700 })
  for (const d of ['scn', 'rec']) fs.mkdirSync(path.join(dirs.bin, d), { recursive: true })
  process.env.HYPERNOVA_SUPPORT = dirs.support
  process.env.HYPERNOVA_LOGS = dirs.logs
  process.env.HN_TEST_SUPPORT = dirs.support
  process.env.HN_TEST_LOGS = dirs.logs
  process.env.HN_TEST_AGENT = dirs.agent
  process.env.CLAUDE_CONFIG_DIR = dirs.agent
  process.env.HOME = dirs.home
  // The stand-in for Claude Code, in the test's own folder, run by its full path.
  const agent = path.join(dirs.bin, 'fake-agent.mjs')
  fs.writeFileSync(agent, `#!${process.execPath}\n` + fs.readFileSync(path.join(HERE, 'fixtures', 'fake-agent.mjs'), 'utf8'), { mode: 0o755 })
  const wire = await import('../../../src/termkeep/wire.ts')
  const screen = await import('../../../src/termkeep/screen.ts')
  const checklist = await import('../../../src/term/checklist.ts')
  const holdersMod = await import('../../../src/terms/holders/holders.ts')
  const mod = await import('../../../src/terms/sessions/sessions.ts')
  return { dirs, agent, wire, screen, checklist, holdersMod, mod }
}

export type Env = Awaited<ReturnType<typeof setup>>

// ---------------------------------------------------------------------------
// Scenarios and records of the stand-in program.

export function scenario(dirs: Dirs, name: string, scn: Record<string, unknown>): void {
  const p = path.join(dirs.bin, 'scn', `${name}.json`)
  fs.writeFileSync(p + '.tmp', JSON.stringify({ ...scn, n: Math.random() }))
  fs.renameSync(p + '.tmp', p)
}

export type Spawned = { argv: string[]; cwd: string; env: Record<string, string | null>; sizes: string[]; keys: string; lines: string[]; picks: string[]; drawn: number }

export function rec(dirs: Dirs, termId: string): Spawned | null {
  try {
    return JSON.parse(fs.readFileSync(path.join(dirs.bin, 'rec', `${termId}.json`), 'utf8'))
  } catch {
    return null
  }
}

export function writeRegistry(dirs: Dirs, pid: number, entry: Record<string, unknown>): void {
  fs.mkdirSync(path.join(dirs.agent, 'sessions'), { recursive: true })
  fs.writeFileSync(path.join(dirs.agent, 'sessions', `${pid}.json`), JSON.stringify({ pid, ...entry }))
}

export function removeRegistry(dirs: Dirs, pid: number): void {
  try { fs.unlinkSync(path.join(dirs.agent, 'sessions', `${pid}.json`)) } catch {}
}

// ---------------------------------------------------------------------------
// The stand-in host: the holders' host and the sessions' host over one set of sessions.

export type Calls = Record<string, unknown[][]>

export function makeHost(env: Env, over: Record<string, any> = {}) {
  const { dirs } = env
  const sessions = new Map<string, any>()
  const calls: Calls = {}
  const note = (name: string, ...a: unknown[]) => { (calls[name] ??= []).push(a) }
  const cfg: Record<string, any> = {
    claude: env.agent as string | null,
    approvals: new Map<string, number>(),
    codex: new Set<string>(),
    agentsOn: true,
    jobs: new Map<string, string>(),
    managed: new Map<string, any>(),
    providers: new Map<string, any>([
      ['anthropic', { id: 'anthropic', builtIn: true }],
      ['subscription', { id: 'subscription', builtIn: true }],
      ['other', { id: 'other', builtIn: false }],
    ]),
    deleted: new Set<string>(),
    why: (_s: any, command: string) => `why of ${command}`,
    /** The host's masking rule; changes nothing unless a test sets it (Change 5). */
    mask: (text: string) => text,
    ...over,
  }
  const holdersHost = {
    claudeDir: () => dirs.agent,
    homeDir: () => dirs.home,
    findClaude: () => cfg.claude,
    machineWord: () => 'computer',
    terminalApp: () => null,
    setTerminalApp: () => {},
    fromBeforeBoot: () => false,
    isHidden: (cwd: string) => path.basename(cwd).startsWith('.'),
    defaultProviderEnv: () => ({}),
    loadPty: async () => ({}),
    getSession: (id: string) => sessions.get(id),
    listSessions: () => [...sessions.values()],
    upsertSession: (id: string, patch: Record<string, unknown>) => upsert(id, patch),
    isSdk: () => false,
    linkCleared: () => false,
    moveHeld: () => {},
    carryClearedTitle: () => {},
    codexBinary: () => null,
    codexSocket: () => null,
    codexReady: async () => {},
    codexThread: () => null,
    codexError: (status: number, code: string, message: string) => Object.assign(new Error(message), { status, code }),
    log: (...parts: unknown[]) => note('holdersLog', ...parts),
    debugProc: () => null,
    debugExit: () => {},
  }
  function upsert(id: string, patch: Record<string, unknown>) {
    note('upsert', id, patch)
    const rec = sessions.get(id) ?? { ref: id, tty: null }
    Object.assign(rec, patch)
    sessions.set(id, rec)
    return rec
  }
  const holders = env.holdersMod.openHolders(holdersHost as any)
  const host = {
    holders,
    getSession: (id: string) => sessions.get(id),
    listSessions: () => [...sessions.values()],
    upsertSession: (id: string, patch: Record<string, unknown>) => upsert(id, patch),
    ensureParsed: (s: any) => note('ensureParsed', s.ref),
    pendingApprovals: (s: any) => cfg.approvals.get(s.ref) ?? 0,
    isCodex: (s: any) => cfg.codex.has(s.ref),
    agentJobOf: (sid: string) => cfg.jobs.get(sid) ?? null,
    sessionOfAgentJob: (job: string) => {
      let names: string[] = []
      try { names = fs.readdirSync(path.join(dirs.agent, 'sessions')) } catch {}
      for (const n of names) {
        try {
          const j = JSON.parse(fs.readFileSync(path.join(dirs.agent, 'sessions', n), 'utf8'))
          if (j.kind === 'bg' && j.jobId === job && typeof j.sessionId === 'string') return j.sessionId
        } catch {}
      }
      return null
    },
    agentJobState: (job: string) => {
      try {
        const j = JSON.parse(fs.readFileSync(path.join(dirs.agent, 'jobs', job, 'state.json'), 'utf8'))
        return { state: typeof j.state === 'string' ? j.state : null, sessionId: typeof j.sessionId === 'string' ? j.sessionId : null }
      } catch {
        return null
      }
    },
    noteAgentJob: (sid: string, job: string) => { note('noteAgentJob', sid, job); cfg.jobs.set(sid, job) },
    claudeAgentsOn: () => cfg.agentsOn,
    notePaste: (t: string, c: string, text: string) => note('notePaste', t, c, text),
    forgetPaste: (t: string, c: string, ms: number) => note('forgetPaste', t, c, ms),
    keepTyped: (t: string, c: string, ms: number) => note('keepTyped', t, c, ms),
    typedCommand: (text: string) => (text.startsWith('!') ? { kind: 'bash' } : text.startsWith('/') ? { kind: 'slash' } : null),
    promptTitle: (p: string) => {
      const t = p.trim().split('\n')[0]
      return t ? t : null
    },
    // The host turns the screen reader's reading into a menu in the wire's names (change 7).
    readMenu: (lines: string[]) => {
      const c = env.checklist.readChecklist(lines)
      if (c) return wireMenu(c)
      const m = env.screen.readMenu(lines)
      return m ? wireMenu({ ...m, submit: null }) : null
    },
    noteScreenTokens: (sid: string, tokens: number, seconds: number | null) => note('noteScreenTokens', sid, tokens, seconds),
    noteDialogOnScreen: (sid: string, d: any) => note('noteDialogOnScreen', sid, d),
    noteTermDialog: (sid: string, dialog: boolean, card: boolean) => note('noteTermDialog', sid, dialog, card),
    whyOfCommand: (s: any, command: string) => { note('whyOfCommand', s.ref, command); return cfg.why(s, command) },
    maskText: (text: string) => cfg.mask(text),
    trialEnded: (title: string | null) => title === 'Your trial has ended',
    isSubscription: (p: string) => p === 'subscription',
    noteTrialEnded: (at: number, sid: string) => note('noteTrialEnded', at, sid),
    findClaude: () => cfg.claude,
    runClaude: (file: string, args: string[], cwd: string) => {
      note('runClaude', file, args, cwd)
      return new Promise<string>(resolve => {
        execFile(file, args, { cwd, timeout: 30_000, env: process.env }, (_err, stdout, stderr) => resolve(`${stdout}\n${stderr}`))
      })
    },
    getManaged: (id: string) => cfg.managed.get(id),
    saveManaged: (m: any) => { note('saveManaged', m); cfg.managed.set(m.id, m) },
    useProvider: (id: string | undefined) => {
      const k = id ?? 'anthropic'
      if (cfg.deleted.has(k) || !cfg.providers.has(k)) throw Object.assign(new Error('That provider no longer exists.'), { status: 404 })
      return cfg.providers.get(k)
    },
    providerEnv: (p: any) => ({ PROVIDER_ONLY: p.id }),
    isClaudeEffort: (e: unknown): e is string => typeof e === 'string' && ['low', 'medium', 'high', 'xhigh', 'max'].includes(e),
    undelete: (id: string) => note('undelete', id),
    log: (...parts: unknown[]) => note('log', ...parts),
  }
  const sessionsApi = env.mod.openSessions(host as any)
  return { host, holders, sessions, calls, cfg, sessionsApi, upsert }
}

export type Rig = ReturnType<typeof makeHost>

/** A full session record, as the server keeps it (the wire's names, change 7). */
export function addSession(rig: Rig, dirs: Dirs, id: string, over: Record<string, unknown> = {}) {
  const transcript = path.join(dirs.work, `${id}.jsonl`)
  fs.writeFileSync(transcript, '{}\n')
  return rig.upsert(id, {
    workFolder: dirs.work, condition: 'resting', startedIn: 'this_app', tty: null, pid: null, dialog: null, backendRef: 'anthropic',
    askMode: 'default', heading: 'A session', madeTime: Date.now(), transcriptPath: transcript, ...over,
  })
}

/** A terminal under the session's `tty` names. */
export function ttyOf(termId: string): { ref: string; computerCols: number; handsetCols: number } {
  return { ref: termId, computerCols: 0, handsetCols: 0 }
}

/**
 * A menu as the screen reader (or readChecklist) reads it, in the wire's names (the `Session.menu` rows):
 * what the server's host does before it gives a menu to this module. `alt`'s inside takes its Change 8 names (`submitKey`, `field`, `caption`).
 */
export function wireMenu(m: any): any {
  if (!m) return m
  const out: any = {
    ref: m.id,
    heading: m.title,
    mainText: m.body,
    alternatives: (m.options ?? []).map((o: any) => {
      const w: any = { caption: o.label, subline: o.detail, selected: o.current }
      if (o.checked !== undefined) w.ticked = o.checked
      return w
    }),
    caret: m.cursor,
    beyondShown: m.more,
    backOut: m.cancel,
    alternate: m.alt ? { submitKey: m.alt.enter, field: m.alt.key, caption: m.alt.label } : null,
    permission: m.permission
      ? { function: m.permission.tool, invocation: m.permission.command, inquiry: m.permission.question, because: m.permission.why ?? null }
      : null,
    pages: m.steps ? { captions: m.steps.labels, repliedTo: m.steps.answered } : null,
    submit: m.submit ?? null,
  }
  if (m.shownAt !== undefined) out.appearTime = m.shownAt
  return out
}

let uuidN = 0
export function sid(): string {
  uuidN++
  const hex = (Date.now().toString(16) + uuidN.toString(16).padStart(4, '0') + Math.floor(Math.random() * 1e9).toString(16)).padEnd(32, '0').slice(0, 32)
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`
}

// ---------------------------------------------------------------------------
// Real holders over the stand-in.

export type Started = { id: string; pid: number | null }

export async function startReal(env: Env, rig: Rig, started: Started[], o: {
  args?: string[]; sessionId?: string | null; cols?: number; rows?: number; scn?: Record<string, unknown>; origin?: 'terminal' | 'hypernova'
}): Promise<string> {
  const s = rig.holders.startHolder({
    file: env.agent, cwd: env.dirs.work, args: o.args ?? [], env: {}, cols: o.cols ?? 100, rows: o.rows ?? 34,
    origin: o.origin ?? 'hypernova', sessionId: o.sessionId ?? null, autoTrust: false,
  })
  started.push(s)
  if (o.scn) scenario(env.dirs, s.id, o.scn)
  if (!(await rig.holders.waitFor(s.id, 8000))) throw new Error('holder did not come up')
  // Its agent has drawn once (the record exists and says so).
  await until(() => (rec(env.dirs, s.id)?.drawn ?? 0) > 0, 8000)
  rig.holders.link()
  return s.id
}

/** Waits until the holder's screen satisfies [f]. */
export async function screenWhere(rig: Rig, termId: string, f: (text: string) => boolean, ms = 6000): Promise<boolean> {
  return until(async () => {
    const t = await rig.holders.screen(termId)
    return t !== null && f(t)
  }, ms, 40)
}

/** Shows a scenario on a holder and waits for its screen to show [needle]. */
export async function show(env: Env, rig: Rig, termId: string, scn: Record<string, unknown>, needle: string | ((t: string) => boolean)): Promise<void> {
  scenario(env.dirs, termId, scn)
  const f = typeof needle === 'string' ? (t: string) => t.includes(needle) : needle
  if (!(await screenWhere(rig, termId, f))) throw new Error(`screen never showed ${String(needle)}`)
}

/** Ends every holder a test started: through endTermAndWait, else by its pid. */
export async function endAll(rig: { holders: any }, started: Started[]) {
  for (const s of started) {
    let ok = false
    try { ok = await rig.holders.endTermAndWait(s.id, 6000) } catch {}
    if (s.pid && pidAlive(s.pid)) {
      await until(() => !pidAlive(s.pid), ok ? 3000 : 500)
      if (pidAlive(s.pid)) try { process.kill(s.pid, 'SIGKILL') } catch {}
    }
  }
}

// ---------------------------------------------------------------------------
// A stand-in holder of an older version: a socket server at the holder's own path, a meta file and a live
// process of the test's own (a `sleep`) for its pid. Its hello carries no caps. It answers `screen` with
// whatever the test sets, `paste` with the answers the test queues, and records every frame.

export async function olderHolder(env: Env, opts: { meta?: Record<string, unknown>; caps?: string[] } = {}) {
  const { wire } = env
  const id: string = wire.freshKeeperId()
  const sleeper: ChildProcess = spawn('/bin/sleep', ['600'], { stdio: 'ignore' })
  await new Promise(r => sleeper.once('spawn', r))
  const frames: any[] = []
  const socks = new Set<net.Socket>()
  const state = {
    screen: '' as string | (() => string),
    answers: [] as Record<string, unknown>[],
    keys: '',
  }
  const server = net.createServer(sock => {
    socks.add(sock)
    sock.on('error', () => {})
    sock.on('close', () => socks.delete(sock))
    const reader = new wire.FrameReader((type: number, payload: Buffer) => {
      if (type !== wire.FRAME_JSON) return
      const m = JSON.parse(payload.toString('utf8'))
      frames.push(m)
      if (m.t === 'hello') sock.write(wire.packJson({ t: 'hello', v: 1, cols: 100, rows: 34, title: '', childPid: null, tty: 0, phone: 0, started: true, ...(opts.caps ? { caps: opts.caps } : {}) }))
      if (m.t === 'screen') {
        const text = typeof state.screen === 'function' ? state.screen() : state.screen
        sock.write(wire.packJson({ t: 'screen', text, title: '' }))
      }
      if (m.t === 'keys') state.keys += m.data
      if (m.t === 'paste' || m.t === 'unqueue' || m.t === 'mode') {
        const a = state.answers.shift()
        if (a) sock.write(wire.packJson({ t: m.t === 'mode' ? 'moded' : 'pasted', id: m.id, ...a }))
      }
      if (m.t === 'kill') {
        for (const s of socks) s.destroy()
      }
    })
    sock.on('data', (c: Buffer) => { try { reader.push(c) } catch {} })
  })
  const sockPath = wire.socketPathOf(id)
  await new Promise<void>(r => server.listen(sockPath, () => r()))
  const meta = {
    v: 1, id, pid: sleeper.pid, childPid: null, cwd: env.dirs.work, args: [], origin: 'hypernova', sessionId: null,
    createdAt: Date.now(), terminal: { app: null }, title: '', tty: 0, phone: 0, ...(opts.meta ?? {}),
  }
  fs.writeFileSync(wire.metaPathOf(id), JSON.stringify(meta))
  return {
    id, pid: sleeper.pid!, frames, state,
    pastes: () => frames.filter(f => f.t === 'paste'),
    async stop() {
      for (const s of socks) s.destroy()
      await new Promise<void>(r => server.close(() => r()))
      try { fs.unlinkSync(sockPath) } catch {}
      try { fs.unlinkSync(wire.metaPathOf(id)) } catch {}
      if (sleeper.exitCode === null && sleeper.signalCode === null) {
        sleeper.kill('SIGKILL')
        await new Promise(r => sleeper.once('exit', r))
      }
    },
  }
}

/** Screen text with Claude Code's input box (its words [text]) and [above] over it. */
export function boxScreen(text: string, above: string[] = ['● Ready.'], o: { busy?: boolean; mode?: string } = {}): string {
  const rule = '─'.repeat(100)
  const modeWords: Record<string, string> = { default: '⏸ manual mode on', acceptEdits: '⏵⏵ accept edits on (shift+tab to cycle)', plan: '⏸ plan mode on (shift+tab to cycle)' }
  return [...above, '', o.busy ? '✢ Moonwalking… (8m 16s · ↓ 2.9k tokens)' : '', rule, `❯ ${text}`, rule, '  ' + (modeWords[o.mode ?? 'default'] ?? '')].join('\n')
}

export function dataScreen(rel: string): string[] {
  return fs.readFileSync(path.join(HERE, 'fixtures', 'screens', rel), 'utf8').split('\n')
}
